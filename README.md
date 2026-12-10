# OpenTV

Reproductor de streaming multiplataforma **sin contenido propio**. Las películas, series y anime vienen de **plugins compatibles con Stremio** y de **plugins comunitarios JS** (`kino-plugin.json`) que corren aislados. La TV en vivo viene de **listas M3U** con guía EPG.

> Esta es la **v3.0.9** (Tauri + Kotlin nativo + núcleo Rust). La v1 queda en la rama [`legacy`](../../tree/legacy) y en la etiqueta `v1-legacy`.

| PC (Windows) | Android TV / Fire TV |
|---|---|
| ![Inicio en PC](docs/screenshots/v2/pc-inicio.jpg) | ![Inicio en TV](docs/screenshots/v2/tv-inicio.jpg) |
| ![Ficha en TV](docs/screenshots/v2/tv-ficha.jpg) | ![Fuentes en TV](docs/screenshots/v2/tv-fuentes.jpg) |
| ![Audio y subtítulos en TV](docs/screenshots/v2/tv-reproductor-audio-subtitulos.jpg) | ![TV en vivo en PC](docs/screenshots/v2/pc-tv-en-vivo.jpg) |

Más capturas en [`docs/screenshots/v2/`](docs/screenshots/v2/).

## Novedades 3.0.9

- **Borrar en Seguir viendo:** el foco pasa al siguiente o anterior elemento restante, con reintento durante la animación; solo va al póster principal si la fila queda vacía.
- **Fondos en alta definición:** la imagen de fondo de la ficha y la pantalla de carga usan la versión **1920 px** en Android TV/Fire TV y PC, en lugar de 1280 px.

## Novedades 3.0.8

- **Ficha abierta normalmente:** siempre empieza en **Temporada 1, Episodio 1**, con la fila de episodios y **Quizás te guste** desde el primer elemento. El foco queda en **Reproducir**.
- **Seguir viendo:** es la única entrada que salta a la temporada del episodio guardado y enfoca ese episodio.
- **Sin desplazamientos heredados:** al abrir otra película o serie, las filas de episodios y recomendaciones vuelven al inicio.

## Novedades 3.0.7

- **Android TV / Fire TV:** corregido el recorte del póster enfocado y del primer póster al volver desde la derecha. La fila deja espacio para el zoom del foco y ya no se mete debajo de la barra lateral.
- **Android TV / Fire TV:** al borrar un elemento de **Seguir viendo**, el foco pasa al siguiente (o anterior) elemento que quede; solo va al póster principal si la fila queda vacía.
- **Android TV / Fire TV:** navegación D-pad más predecible: las filas solo se desplazan cuando hace falta y el foco ya no salta 2–3 pósters ni filas enteras.

## Novedades 3.0.6

- **Android TV / Fire TV:** corregido el bucle que alternaba entre dos subtítulos incrustados en torrents. Ya no parpadea ni provoca cortes de buffering; el 1080p se reproduce estable.
- **Android TV / Fire TV:** navegación D-pad más predecible. Las filas solo se desplazan cuando hace falta y el foco ya no salta 2–3 pósters ni filas enteras.
- **PC:** nuevo **panel único de Ajustes** con un solo botón de engranaje, en blanco y negro. Reúne velocidad, repetir, temporizador, A-B, aspecto, filtro de imagen, audio, subtítulos, modo noche, episodios, fuentes, PiP y pantalla completa.
- **PC:** los subtítulos incrustados de archivos locales y torrents se detectan al instante, sin esperar al primer frame del video.
- **PC:** los subtítulos se pueden cambiar, traducir y ajustar desde el mismo panel, con vista previa y estilos.
- **Web:** botón de Windows blanco y enlace al repositorio desde la página oficial.

## Qué hace

- **Películas, series, anime y Kids** con catálogos de Cinemeta y Anime Kitsu, más los catálogos de tus plugins. Títulos y sinopsis en español (TMDB es-MX, luego es-ES y al final el original).
- **Fuentes de varios orígenes:** torrents (Torrentio y otros compatibles con Stremio) y fuentes directas HLS/MP4 de plugins JS (Pelispedia, Cuevana Pro, FrameXTV +…).
- **Elige sola la mejor fuente para tu equipo.** Primero el idioma (latino, castellano…). Luego la calidad que aguantan tu equipo y tu red: Full HD en una PC capaz con buena red y HD en equipos modestos o en el Fire TV Stick de 1 GB. En TV prefiere las fuentes directas sobre los torrents.
- **Carga dentro del reproductor** con estados claros ("Buscando la mejor fuente…", "Consultando Pelispedia…", "Cargando video…"). Si una fuente falla o su servidor la rechaza (403/429), prueba sola la siguiente, empezando por otro servidor.
- **Reproduce casi cualquier formato:** MP4, MKV, WebM, HLS, DASH, HEVC, 10-bit y audio AC3/E-AC3/DTS. En PC, lo que WebView2 no decodifica se convierte al vuelo con FFmpeg.
- **Subtítulos** de OpenSubtitles v3 y The Subtitle Database (TSDB), incrustados en el archivo (prioridad absoluta) o cargados desde un `.srt`/`.vtt`/`.ass` local, con detección de codificación (UTF-8, UTF-16, Windows-1252) y selección por release/FPS.
- **TV en vivo** con listas M3U (Pluto TV y otras), guía "Ahora · Después" y programación de 12 h.
- **Perfiles** con avatares, perfil Kids (solo género Family) y bloqueo con PIN parental.
- **Seguir viendo, Mi lista, Favoritos e Historial**, más copia de seguridad local.
- **Interfaz para el control remoto** en Android TV y Fire TV: foco estable, desplazamiento por filas sin saltos, regreso al menú activo y letras grandes.

## Arquitectura

| Plataforma | Tecnología | Carpeta |
|---|---|---|
| **Windows PC** | **Tauri v2** + **React 19 + TypeScript + Vite 6 + Tailwind v4 + Zustand**, con `opentv-core` embebido y FFmpeg | `apps/desktop/` |
| **Android, Android TV y Fire TV** | **Kotlin 2.1** + Jetpack Compose / Compose for TV + Media3 ExoPlayer + JNI Rust | `apps/android/` |
| **Núcleo compartido** | **Rust** (`opentv-core`): torrents `librqbit`, proxy HLS/HTTP/2, M3U, EPG, TMDB, NetGuard, descargas, subtítulos y `/img` | `core/` |

```text
OpenTV/
├── core/                 # Núcleo Rust (opentv-core, opentv-android [JNI], opentv-service [pruebas HTTP])
├── apps/
│   ├── desktop/          # PC: frontend/ (React + TS) y src-tauri/ (Tauri v2)
│   └── android/          # Android, Android TV y Fire TV (Kotlin + Compose)
├── scripts/              # Compilación de PC, Android y Rust
├── tests/                # Contrato HTTP del núcleo y E2E de la interfaz de PC
├── docs/                 # Arquitectura y capturas
└── licenses/             # Licencias de terceros
```

Detalles técnicos en [docs/PLATAFORMAS.md](docs/PLATAFORMAS.md). Historial de cambios en [CHANGELOG.md](CHANGELOG.md).

## Desarrollo

Requisitos: Node 20+, Rust estable, WebView2 (Windows) y, para Android, JDK 17, Android SDK/NDK y `cargo-ndk`.

```bash
npm install                 # Dependencias de la raíz (Tauri CLI)
npm run dev                 # PC en desarrollo (Vite HMR + Tauri v2)
npm test                    # Vitest (PC) + cargo test (Rust) + contrato HTTP del núcleo
npm run test:android        # Pruebas JUnit de Kotlin
npm run build:ui            # Verifica TypeScript y compila la interfaz de PC
npm run build:rust:android  # libopentv_service.so (arm64-v8a + armeabi-v7a)
npm run build:pc            # Instalador NSIS → dist/OpenTV-Setup-<ver>.exe
npm run build:android       # APK release (R8) → dist/
```

Para probar la app de TV usa un **emulador de Android TV** (AVD de 1080p con poca RAM, que imita al Fire TV Stick de 1 GB).

### Secretos (nunca se suben)

- `config/tmdb.json`: clave de TMDB. En PC se embebe ofuscada al compilar; en Android va cifrada en `tmdb.bin`.
- `apps/android/keystore.properties` y `*.jks`: firma de Android.
- `apps/android/local.properties`.

## Seguridad

- El núcleo Rust escucha solo en `127.0.0.1` con token por sesión.
- Los plugins JS corren aislados (iframe `sandbox="allow-scripts"` sin `allow-same-origin` en PC, WebView sin red propia en Android). Toda su red pasa por **NetGuard** en Rust, que bloquea direcciones locales y prefiere IPv4 cuando la red no tiene salida IPv6.

## Licencia

OpenTV se publica como **source-available**, no como open source: el código puede
verse y revisarse, pero **no** se puede copiar, modificar, reutilizar, distribuir
ni vender sin permiso previo y por escrito de TECHPOINT Software™. Todos los
derechos están reservados.

Ver [LICENSE](LICENSE) y [licenses/](licenses/).

Repositorio: https://github.com/TechPointCLN/OpenTV
