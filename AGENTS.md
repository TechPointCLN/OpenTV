# AGENTS.md — OpenTV v2

Guía técnica para trabajar en `OpenTV-v2`.

## Arquitectura

OpenTV v2 comparte un solo núcleo en **Rust** (`core/crates/opentv-core`) y entrega una app nativa optimizada por plataforma:

| Plataforma | Envoltorio / UI | Carpeta |
|---|---|---|
| **Windows PC** | **Tauri v2** + **React 19 + TypeScript + Vite 6 + Tailwind v4 + Zustand** + `opentv-core` embebido | `apps/desktop/` (`frontend/` + `src-tauri/`) |
| **Android, Android TV y Fire TV** | **Kotlin 2.1** + Jetpack Compose / Compose for TV + Media3 ExoPlayer + JNI `libopentv_service.so` | `apps/android/` |
| **Núcleo compartido** | Rust (`librqbit`, proxy HTTP/2, M3U, EPG, TMDB, NetGuard, descargas, subtítulos, `/img`) | `core/` |

## Prioridad: fluidez en la tele y paridad visual

- El aparato de referencia es un **Fire TV Stick de 1 GB** (`armeabi-v7a` / Fire OS 6–8, `minSdk 23`).
- En `apps/android/` la UI es **100 % nativa en Jetpack Compose** (cero WebView para UI), con `RGB_565` en Coil 3, `SurfaceView` directo en Media3, sin `blur` costoso en TV y `callRpcNative` por JNI directo.
- En `apps/desktop/frontend/` la UI de PC usa **React 19 + TypeScript estricto + Vite 6 + Tailwind CSS v4 + Zustand**, compilando a `apps/desktop/dist-ui/` con CSP estricta en producción (`strictCspPlugin`) y división de chunks (`vendor-react`, `vendor-icons`, `vendor-hls`).
- Ambas interfaces (PC Tauri y Android/TV Kotlin) mantienen **paridad visual 1:1**: tema oscuro monocromo `#0E0E11` por defecto y tema claro (tokens CSS `--ot-*` en PC, `OpenTvPalette` en Android), los 6 acentos, texto +12 % global y margen TV. El reproductor siempre es oscuro.

## Comandos

```bash
npm run dev                # PC en desarrollo (Vite React HMR + Tauri v2)
npm run preview:pc         # PC con la velocidad real del instalado (núcleo release + React de producción), sin instalador
npm run build:ui           # Verifica TypeScript (tsc --noEmit) + compila Vite → apps/desktop/dist-ui/
npm run build:pc           # Compila React/TS + instalador NSIS PC → dist/OpenTV-Setup-<ver>.exe
npm run build:android      # JUnit + APKs Release (R8) → dist/OpenTV-<ver>.apk (universal), -firetv-armv7.apk, -arm64.apk
npm run build:rust:android # Compila libopentv_service.so (arm64-v8a + armeabi-v7a)
npm test                   # Vitest + cargo test + contrato HTTP Rust
npm run test:frontend      # Pruebas unitarias Vitest (apps/desktop/frontend/)
npm run test:rust          # cargo test en core/
npm run test:android       # Pruebas JUnit Kotlin
```

## Reglas clave

- **Textos visibles en español** (siempre decir **"fuente" / "Fuentes"**, nunca "addon" ni "plugin"; mencionar "Stremio" solo como *"compatible con Stremio"*). Comentarios en inglés.
- **Catálogo:** TMDB (vía el núcleo: listas `cat:*`, `anime:*`, `kids-*`, `find:`, `detail:`, `episodes:`) es la fuente principal de filas, fichas, episodios y buscador. Cinemeta y Kitsu son solo respaldo interno.
- **3 plugins de sistema, ocultos e inborrables:** Cinemeta, Anime Kitsu y OpenSubtitles v3. No se muestran en Plugins pero siguen funcionando (respaldo de catálogo, ids `kitsu:` antiguos y subtítulos).
- **Subtítulos:** incrustados (prioridad absoluta) → OpenSubtitles v3 → The Subtitle Database (TSDB, gratuita y sin clave); se muestran como máximo 3 por idioma (latino, español, inglés) y se elige por release/FPS/duración, no por orden de llegada.
- **Secciones:** `anime` solo va a Anime (TMDB: animación japonesa; la primera fila es la temporada actual; las filas `cat:*` excluyen el anime; nunca se mezcla anime en Películas/Series/Kids). `Kids` (y el perfil infantil) solo muestra títulos aptos para todo público vía TMDB en el núcleo Rust (`tmdb.rs`): películas con clasificación de México `AA`/`A` (respaldo EE. UU. `G`/`PG` + género Familia, nunca `PG-13`/`B`), series con género Kids (10762) sin animación para adultos; sin clave TMDB, respaldo al género `Family` de Cinemeta (nunca `Animation` general). El hero de Kids y Anime rota una vez al día (`sectionContent.ts` / `SectionContent.kt`).
- **Seguridad:** el servicio Rust escucha solo en `127.0.0.1` con token por sesión. Los plugins JS (`kino-plugin.json`) corren siempre aislados (`public/plugin-sandbox.html` con `sandbox="allow-scripts"` sin `allow-same-origin` en PC; WebView bajo demanda sin red propia en Android) y pasan por `NetGuard` en Rust.
- **Secretos:** `config/tmdb.json`, `config/subdl.json`, `apps/android/keystore.properties` y `*.jks` están ignorados por git; nunca subirlos ni copiarlos.
- **Pruebas en TV:** usar un emulador de Android TV (AVD 1080p con poca RAM). El Fire TV real del dueño solo se usa (instalar o controlar) cuando el dueño lo autoriza para esa tarea; sin borrar datos y desconectando al terminar.
- **Git:** no hacer `commit` ni `push` sin petición explícita del dueño. La v1 vive en la rama `legacy` (etiqueta `v1-legacy`).

## Publicación a producción (GitHub Releases)

Solo ejecutar cuando el dueño pida explícitamente subir una nueva versión a producción:

1. **Subir versión (`<ver>` y `versionCode` + 1)** en los 5 manifiestos:
   - `package.json` (`version`)
   - `apps/desktop/frontend/package.json` (`version`)
   - `apps/desktop/src-tauri/Cargo.toml` (`version`)
   - `apps/desktop/src-tauri/tauri.conf.json` (`version`)
   - `apps/android/app/build.gradle.kts` (`versionCode` +1 y `versionName`)
2. **Limpiar artefactos anteriores en `dist/`** (`.exe`, `.apk`, `SHA256SUMS.txt`, `SHA256SUMS.txt.sig`) para que `write-checksums.cjs` no mezcle versiones viejas.
3. **Compilar PC y Android Release** (si se tocó `core/` para Android, correr antes `npm run build:rust:android`):
   ```bash
   npm run build:pc       # Genera dist/OpenTV-Setup-<ver>.exe y actualiza dist/SHA256SUMS.txt
   npm run build:android  # Corre JUnit + genera dist/OpenTV-<ver>-FireTV-AndroidTV-Mobile.apk, dist/OpenTV.apk y actualiza dist/SHA256SUMS.txt
   ```
4. **Firmar `dist/SHA256SUMS.txt` con la llave Ed25519 de TECHPOINT** (obligatorio: sin `.sig`, el actualizador de PC cancela la actualización por seguridad):
   ```bash
   node scripts/sign-release.cjs dist/SHA256SUMS.txt
   ```
   Requiere la llave privada en `%USERPROFILE%\.opentv\release-signing\opentv-release-private.pem` (o `OPENTV_RELEASE_KEY`) y verifica contra `scripts/release-public-key.txt`, generando `dist/SHA256SUMS.txt.sig`.
5. **Commit y push a `main`** con la nueva versión.
6. **Crear el Release en GitHub como `latest` subiendo los 5 archivos obligatorios:**
   ```bash
   gh release create v<ver> ^
     "dist\OpenTV-Setup-<ver>.exe" ^
     "dist\OpenTV-<ver>-FireTV-AndroidTV-Mobile.apk" ^
     "dist\OpenTV.apk" ^
     "dist\SHA256SUMS.txt" ^
     "dist\SHA256SUMS.txt.sig" ^
     --title "v<ver>" --notes-file "dist\RELEASE_NOTES_<ver>.md" --latest
   ```
