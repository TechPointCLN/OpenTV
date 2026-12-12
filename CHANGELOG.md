# Cambios

## 4.0.3 — Mantenimiento (2026-12-12)

- Aplicación pausada temporalmente en PC y Android.
- Pantalla de aviso: la app dejó de funcionar mientras se corrigen problemas.
- Se publicará una nueva versión cuando esté estable.

## 4.0.2 — Navegación TV y carga de canales (2026-12-12)

### Android TV / Fire TV / Android
- **Navegación entre filas:** ↑/↓ explícito, sin saltarse filas y manteniendo la misma columna.
- **Primer póster visible:** al volver desde la derecha ya no queda recortado bajo el riel.
- **Seguir viendo:** conserva una posición lógica al moverse o borrar tarjetas.
- **Modo Ligero y Normal:** misma navegación; Ligero solo acorta animaciones.
- **Xuper TV:** caché de canales de 3 minutos; “Actualizar” fuerza recarga.
- **TV en vivo:** lista perezosa, EPG limitado y un WebView a la vez en poca RAM.

### Windows PC
- Actualización de versión con las correcciones compartidas.

## 4.0.0 — Modos, primera ejecución y TV en vivo (2026-12-10)

### Android TV / Fire TV / Android
- **Modo Ligero y Modo Normal:** misma interfaz; Ligero reduce animaciones, precarga, caché y trabajo de imágenes.
- **Ligero por defecto en TV.**
- **Optimizando aplicación:** asistente de primer inicio que detecta el modo, instala Xuper TV y deja FuentesTV, Anime TV y Torrentio.
- **Reparar/Optimizar** en Ayuda, sin borrar perfiles, listas, historial ni ajustes.
- **Caché limpia en cada APK nuevo.**
- **TV en vivo a pantalla completa:** botón visible para salir.
- **Buscar, Mi lista y perfil** circulares y del mismo tamaño.
- Perfiles con sus colores originales y botones principales más redondeados.
- Xuper TV se reconoce en TV en vivo aunque su metadata antigua no tenga `hasLive`.

### Windows PC
- Modo Normal por defecto; Ligero automático en equipos de gama baja.
- El Modo Ligero conserva hero, fondos, episodios y miniaturas.
- Optimización de primera ejecución y Reparar/Optimizar en Ayuda.
- Xuper TV se instala como fuente recomendada.
- Botones Buscar/Mi lista redondos, perfiles con colores originales y botones más redondeados.

### Correcciones
- Eliminado el duplicado de TMDB de Fool Night.
- Caché de catálogo renovada por versión.
- Eliminado el aviso de fuentes al iniciar.

## 3.0.9 — Foco al borrar y fondos en HD (2026-12-10)

### Android TV / Fire TV
- **Borrar en Seguir viendo:** si quedan elementos, el foco pasa al siguiente o anterior y se reintenta durante la animación; el póster principal solo recupera el foco cuando la fila queda vacía.
- **Fondo de la ficha en HD:** el backdrop de Android TV/Fire TV usa la rendición de 1920 px de TMDB.
- **Pantalla de carga en HD:** la imagen de fondo del reproductor y la pantalla de preparación usan 1920 px.

### Windows PC
- **Fondo de la ficha en HD:** el arte lateral de la ficha usa 1920 px.
- **Pantalla de carga en HD:** la imagen de fondo del reproductor usa 1920 px.

## 3.0.8 — La ficha normal empieza desde el principio (2026-12-10)

### Android TV / Fire TV
- **Ficha normal:** abre siempre en **Temporada 1, Episodio 1**, con la fila de episodios desde el inicio y el foco en **Reproducir**. Ya no salta a la temporada/episodio guardado por tener progreso.
- **Quizás te guste:** cada ficha nueva reinicia la fila de recomendaciones en el primer póster.
- **Seguir viendo:** única ruta que selecciona la temporada guardada y enfoca el episodio correspondiente.
- Se conserva el arreglo de recorte de pósters y la navegación D-pad de 3.0.7.

## 3.0.7 — Recorte de pósters en TV corregido (2026-12-10)

### Android TV / Fire TV
- **Primer póster:** al ir hasta la derecha y volver a la izquierda, la fila ya no se detiene debajo de la barra lateral; el primer póster queda completo.
- **Póster enfocado:** la fila reserva 10 dp arriba y abajo para absorber el zoom del foco (1.08×), así el marco blanco no se recorta.
- **Borrar en Seguir viendo:** el foco pasa al siguiente o anterior elemento restante; solo va al póster principal cuando la fila queda vacía.
- **Navegación:** se mantiene el desplazamiento solo cuando el póster o la fila salen de la zona visible; sin saltos de 2–3 pósters.

## 3.0.6 — Navegación TV estable, subtítulos de torrents y panel único en PC (2026-12-10)

### Android TV / Fire TV
- **Subtítulos de torrents:** se elimina el bucle que alternaba entre las dos pistas incrustadas y reiniciaba el track selector de ExoPlayer. Ya no parpadean ni provocan cortes de buffering; probado con un 1080p Dual-Lat de 2.59 GB y 113 seeders.
- **Navegación D-pad:** las filas horizontales solo se desplazan cuando el póster enfocado va a salir de la zona visible; la página vertical solo se mueve si la fila no está completa en pantalla. Se acabaron los saltos de 2–3 pósters y de filas enteras.
- **Audio:** se mantiene la elección automática de español/latino y el respaldo en inglés.
- **Fuentes:** se conserva la prioridad de Xuper, FuentesTV como respaldo y Torrentio para torrents.

### Windows PC
- **Panel único de Ajustes:** un solo engranaje reemplaza los botones separados del reproductor. Incluye velocidad, repetir video, temporizador de apagado, repetición A-B, aspecto, filtros de imagen, audio, subtítulos, modo noche, episodios, fuentes, PiP y pantalla completa.
- **Diseño neutro:** el panel usa blanco, negro y grises de la app; no usa el color de acento ni rojo.
- **Subtítulos incrustados más rápidos:** en archivos locales y torrents el análisis de pistas arranca de inmediato, sin esperar al primer frame. En fuentes remotas se mantiene la espera para no competir por la única conexión.
- **Subtítulos desde el panel:** selección, traducción, archivo local, estilos, tamaño y ajuste de delay sin salir del reproductor.
- **Título de ventana:** iconos de maximizar/minimizar actualizados.

### Web
- Botón **Descargar Windows** en blanco, igual que el de APK.
- Enlace visible al **repositorio** desde la sección de descargas.
- Aviso de copyright y licencia **source-available** (no open source).

## 3.0.5 — Subtítulos TSDB, prioridad incrustada y audio latino (2026-12-10)

- **Subtítulos incrustados y archivos locales con prioridad absoluta** sobre cualquier subtítulo online.
- **The Subtitle Database (TSDB)** como fuente nueva, gratuita y sin clave de API.
- **Máximo 3 subtítulos por idioma** (latino, español e inglés), con mejor coincidencia por release, FPS real y duración.
- **Subtítulos propios de Xuper** (`Español (Xuper)` / `Inglés (Xuper)`) con prioridad y autoselección.
- **Audio latino/español automático** cuando el archivo trae `es-419`, `es-MX`, `spa` o `lat`; inglés como respaldo.
- **Rendimiento:** ranking de fuentes en segundo plano, caché de pósters liberada al reproducir y buffer reducido para equipos de 1 GB.
- **Fuentes:** caché de código refrescada una vez por versión; botón **Actualizar** disponible.
- **Interfaz:** Buscar y Mi lista solo con icono; aviso **«Revisa tus fuentes»** al actualizar; auto-sincronización de subtítulos retirada (quedan los controles manuales de delay).

## 2.1.2 — Fuentes Stremio en PC sin bloqueo CORS, Historial primero y pulido TV (2026-11-30)

- **PC:** respaldo automático por el núcleo Rust (`pluginFetch`) cuando una fuente compatible con Stremio (como DeepFlix) falla por CORS en el WebView, igualando el comportamiento de Fire TV y Android.
- **Mi lista (PC, Android y TV):** **Historial** ahora aparece primero y seleccionado por defecto antes de Mi lista y Favoritos.
- **Seguir viendo (PC, Android y TV):** eliminada por completo la función de «Nuevos episodios» y la etiqueta «Nuevo».
- **Android TV:** al marcar Favoritos o Mi lista en la vista previa solo cambia el icono a relleno, sin borde blanco.

## 2.1.1 — Pulido de reproductor TV/Android, subtítulos PC y pantalla de actualización (2026-11-30)

- **Android / Android TV:** reproductor limpio sin info técnica de torrent, pares ni calidad al cargar o pausar; título arriba como en PC; flechas de Episodios y Audio/subtítulos más grandes y visibles; botón Atrás oculta el menú sin contar para los 2 toques de salida; «Siguiente episodio» sin «(OK)»; prioridad 1080p en TV con respaldo 720p.
- **Episodios y vista previa:** respaldo automático con el fondo de la serie cuando un episodio no trae foto o falla al cargar (PC, Android y TV); lista de episodios en Android TV sin descripciones ni recorte a la derecha; botones de vista previa en Android unificados con el color de Reproducir.
- **Seguir viendo:** corregido el bug que marcaba el último capítulo visto o en progreso como «Nuevo» (PC y Android).
- **PC:** subtítulos más grandes (Normal ahora es el antiguo Grande, y Grande sube un nivel más) y textos/iconos ligeramente más grandes para mejor lectura.
- **Pantalla de actualización:** rediseño minimalista y limpio en PC y Android/TV, corrigiendo el recorte superior en pantalla completa en PC.

## 2.1.0 — Catálogo dinámico, mejoras del reproductor y filtros de búsqueda (2026-11-30)

### Catálogo y Seguir viendo (PC, Android y TV)
- **Nuevos episodios en Seguir viendo:** los capítulos recién estrenados de tus series y anime seguidos aparecen al principio de "Seguir viendo" con la etiqueta **Nuevo**, sin filas extra ni duplicados.
- **Filas con rotación cada 3 días:** las filas principales de arriba se mantienen fijas y las 2 filas de abajo rotan cada 3 días con más categorías (Joyas ocultas, Clásicas de los 90, Nostalgia de los 2000, Doramas, Documentales, Docuseries, Fantasía, Bélicas, Romance y Misterio anime, entre otras).
- **Buscador con filtros:** ahora puedes filtrar resultados por duración (≤ 90 min, ≤ 2 h, Miniseries) y por género tanto en PC como en Android y TV.
- **Quizás te guste en Anime:** corregido para que siempre muestre títulos relacionados.

### Reproductor (PC, Android y TV)
- **Sincronización de subtítulos en 1 toque:** botón "El diálogo sonó ahora" para ajustar el desfase al instante.
- **Modo noche (voces claras):** compresor de audio para escuchar diálogos más claros sin sobresaltos de volumen, ubicado dentro del panel de Audio/Opciones.
- **Precarga del siguiente episodio:** empieza a buscar fuentes 2 minutos antes del final para pasar al siguiente capítulo más rápido.

### Fuentes y TV en vivo (PC, Android y TV)
- **Listas de TV activables/desactivables:** ahora puedes encender o apagar cada fuente de TV en vivo sin borrarla.
- **Interfaz más clara:** todos los textos ahora usan "Fuentes" y el selector en la ficha dice "Cambiar fuentes".

## 2.0.2 — PC: OpenTV en los controles multimedia de Windows (2026-11-25)

- PC: el recuadro de controles multimedia de Windows (el que sale al subir el volumen) ahora muestra el título, "OpenTV" y la carátula, y la app aparece como `opentv.localhost` en lugar de `tauri.localhost`.
- PC: por ese cambio, la app arranca una vez como recién instalada: hay que volver a crear perfiles, agregar plugins y elegir ajustes.
- Android, Android TV y Fire TV: sin cambios de funciones; solo sube el número de versión.

## 2.0.1 — Correcciones (2026-11-25)

### Plugins y fuentes
- PC: los plugins JS (películas y series) vuelven a funcionar. Se negaban a cargar y siempre decían "no hay fuentes".
- Los plugins encuentran títulos que el sitio publica con el año en el nombre, como "Superman (2025)" (PC, Android y TV).
- La mejor fuente toma en cuenta tu internet: un torrent demasiado pesado para tu conexión baja en la lista, sin pasar nunca por encima de tu idioma preferido (PC, Android y TV).
- Si una fuente falla, solo esa baja en la lista; las demás del mismo plugin conservan su lugar (PC, Android y TV).

### Seguir viendo
- Cada serie aparece una sola vez, con el último episodio que viste (PC, Android y TV).

## 2.0.0 — Primera versión estable de la v2 (2026-11-25)

### Contenido
- **Kids:** solo títulos para todo público. Películas con clasificación mexicana AA/A (y G/PG de EE. UU. con género familiar como respaldo), series del género infantil sin animación para adultos y sin títulos sin traducir. Filas: "Películas para todos", "Series infantiles", "Animadas para niños" y "Las favoritas de los niños".
- **Anime:** "Tendencias de la temporada" con lo más seguido de la temporada actual (Kitsu). Los banners de Kids y Anime rotan cada día.

### Fuentes, plugins y ajustes (PC, Android y TV)
- Selector de fuentes más simple: fila con calidad, idioma en español claro ("Latino", "Subtitulado"…), "Directo" o "Torrent" y tamaño. La mejor opción va arriba como "Recomendada". Los filtros (Calidad, Idioma, Tipo) son listas desplegables.
- Ya no se listan torrents con menos de 5 semillas, ni CAM/TS/TC/screener, ni torrents repetidos.
- Plugins igual en PC y TV: "Instalados" (Mis plugins, dividido en Películas y series / TV en vivo) y "Comunidad". Los plugins de sistema no se muestran.
- Android: el panel "Audio y subtítulos" del reproductor es una sola pantalla con columnas (Audio, Subtítulos, Opciones) y mejor navegación con el control. Ajustes sin textos explicativos y Ayuda sin la sección de atajos.

### Apariencia (PC, Android y TV)
- Tema Oscuro (por defecto) o Claro en Ajustes → Apariencia. En claro, el acento "Blanco" pasa a negro. El reproductor y el video de TV en vivo siempre quedan oscuros.
- "Texto aumentado" escala toda la interfaz, Ajustes incluidos (zoom de la ventana en PC, escala de letra global en Android), sin reiniciar.

### Reproductor: final de episodio e intros (PC, Android y TV)
- Al llegar a los créditos aparece un botón "Siguiente episodio", igual al de "Omitir intro" (en PC se rellena durante la cuenta regresiva si está activo el siguiente automático). Al terminar el video: "Siguiente episodio", "Salir" o "Volver a ver"; en el último capítulo, "Has llegado al final". Pasa también a la siguiente temporada.
- "Omitir intro" / "Omitir resumen" con tiempos reales: AniSkip (anime), IntroDB y TheIntroDB (series), y en PC los capítulos del archivo. Sin datos reales no aparece el botón. Nueva opción "Omitir intro automáticamente" (apagada por defecto).

### Catálogo con TMDB (PC, Android y TV)
- Inicio, Películas, Series, Kids y Anime salen de TMDB a través del núcleo: títulos, sinopsis y episodios en español, mejores carátulas y fondos. Cada fila usa Cinemeta o Kitsu solo si TMDB falla.
- Fichas desde TMDB: reparto, director, duración, temporadas y recomendadas. Los episodios se cargan por temporada (con foto) y la siguiente se precarga.
- Anime desde TMDB: "Tendencias de la temporada", "En emisión", "Más populares", "Mejor valorados" y "Películas de anime". Lo guardado con ids de Kitsu sigue abriendo.
- Las filas y las recomendadas solo muestran títulos ya estrenados (fecha de estreno o primera emisión hasta hoy).
- Cinemeta, Anime Kitsu y OpenSubtitles ya no aparecen en Plugins: son parte del sistema.
- Subtítulos: incrustados, OpenSubtitles, SubDL (cuando hay clave en `config/subdl.json`) y SubtitleCat, con el español latino primero.

### TV en vivo (nuevo diseño, PC, Android y TV)
- TV a la izquierda, lista de canales a la derecha (desplegables de grupo y de lista, buscador, canal actual marcado "VIENDO") y la programación del canal abajo en tarjetas: Ahora (con progreso), Después y las dos siguientes.

### Buscador y reproductor
- El buscador usa TMDB a través del núcleo: títulos en español con carátula real y solo resultados con público e ID de IMDb, así que todos abren y encuentran fuentes. Cinemeta queda como respaldo (sin los resultados sin carátula). El anime sigue saliendo de Kitsu, solo si el título coincide.
- Orden de resultados: primero los que coinciden mejor con lo escrito (título igual, empieza igual, lo contiene) y, dentro de cada grupo, los más nuevos primero.
- Android/TV: se corrigió el cierre de la app al abrir títulos cuyo `director` viene vacío en Cinemeta (p. ej. Rick y Morty).
- El reproductor ya no dice a qué plugin o servidor se conecta ni la calidad mientras carga: solo "Buscando la mejor fuente…" / "Cargando…".

### Modo ligero (PC, Android y TV)
- Pensado para equipos modestos e internet lento: pósters a ~60 % del tamaño, fichas con el póster en lugar de la imagen de fondo, banner de Inicio sin imagen, episodios en la misma fila de tarjetas horizontales con un diseño sin imagen (etiqueta "Episodio N", título y sinopsis), sin animaciones ni desenfoques, sin precarga de menús ni de imágenes y calidad objetivo HD.

### Rendimiento (escritorio)
- Las filas aparecen a medida que llegan. Los catálogos se guardan y se refrescan en segundo plano, y las demás pestañas y pantallas se precargan. Películas y Series abren en menos de 0,1 s y reabrir la app tarda unos 0,26 s.
- En el reproductor, la revisión del servidor y la resolución del enlace van en paralelo, y hay un solo análisis de FFmpeg por URL.
- Las carátulas de TMDB, Cinemeta y Kitsu se cargan directo de su CDN, como en la v1, en lugar de pasar por el redimensionador local. Al pasar el cursor por un póster se precarga su imagen grande, y la ficha ya no deja ver la imagen del título anterior. La barra superior ya no usa desenfoque.
- `npm run dev` compila el núcleo y sus dependencias optimizados, y el núcleo de PC usa `opt-level = 3`. Nuevo `npm run preview:pc` para probar la velocidad real de la app instalada sin generar instalador.
- Mientras se reproduce, los mensajes salen solo dentro del reproductor y nunca como aviso negro global.

### Seguridad
- Cada plugin JS corre aislado en su propio sandbox (un iframe por plugin en PC, un WebView por plugin en Android). La identidad se toma del marco que envía el mensaje, los ids de llamada son aleatorios y las cookies y el almacenamiento van por plugin.
- Los plugins auxiliares solo se cargan desde una lista aprobada (Kino Resolver), sin acceso a la red local y con fijación por commit o SHA-256 cuando el manifiesto la declara. Los plugins solo pueden hacer consultas de lectura a TMDB.
- FFmpeg solo lee a través del proxy local, con `-protocol_whitelist`, y cada salto pasa por NetGuard. Se quitó el reintento sin verificar TLS.
- NetGuard cubre NAT64, 6to4, direcciones compatibles con IPv4, rangos reservados y metadatos de nube.
- El servidor local exige que la cabecera `Host` sea la suya y tiene orígenes permitidos por plataforma.
- Imágenes con límite de tamaño (contra imágenes bomba), `/img` sin tipos de contenido ajenos y `nosniff`.
- Nombres reservados de Windows en descargas, rutas de red solo si se eligen en el selector, trackers de torrent filtrados y UPnP apagado por defecto.
- FFmpeg y libmpv solo se buscan en las carpetas de la app.
- Actualizador de PC: el `SHA256SUMS` de cada release se verifica con una firma Ed25519 (`scripts/sign-release.cjs`, llave pública en `scripts/release-public-key.txt`) y el instalador se vuelve a comprobar justo antes de ejecutarse.

### Correcciones
- Siguiente automático: la cuenta regresiva solo corre con tiempos reales de créditos; sin ellos el botón aparece sin cuenta y el capítulo pasa al terminar, sin cortar el final.
- TV en vivo: los logos de letras conservan los números ("Canal 10" → C10) y son iguales en PC y TV. En la TV, el botón "Buscar" del teclado solo se rellena cuando tiene el foco.
- TV en vivo: cuando la guía de un canal no existe o solo trae relleno (p. ej. "Azteca UNO -1" con "TBD" en Pluto TV), se usa la guía pública epgshare01 del país, con coincidencia segura por nombre y ajuste de horario para señales "-1 hora"/"-2 horas".
- Si una fuente directa de un episodio dura muy distinto de lo que indica TMDB (más de 4 min y del 18 %), se toma como otra versión u otra serie y se pasa sola a otra fuente (p. ej. DeepFlix entregaba "La Oficina" mexicana en la T1 de The Office).
- Torrents en español/latino se aceptan desde 1 semilla (el latino es escaso); los demás siguen pidiendo 5.
- Plugins JS: una serie con el mismo título pero de otra época ya no se toma por la que abriste ("La oficina" de México en lugar de "The Office").
- Los logos con fondo transparente (p. ej. ADN) ya no salen como cuadros blancos: el redimensionador los guarda en PNG.
- Plugins JS: al abrir una película de una saga (p. ej. "Los juegos del hambre") ya no se mezclan fuentes de otra película de la misma saga ("En llamas"). Si el sitio tiene el título exacto, solo se usa ese; un título que contiene al otro solo cuenta con el mismo año.
- Escritorio: la lista de temporadas tiene altura máxima con scroll y abre en la temporada elegida.
- Escritorio: Atrás (y Esc) sigue el historial real. Desde la ficha regresa a donde se abrió (Inicio, la sección, Mi lista o Buscar) aunque se hayan abierto varios recomendados. Desde Ajustes, Plugins, Buscar o el reproductor regresa a la pantalla anterior.
- Android: la guía de TV en vivo ("Ahora · Después" y programación) no funcionaba porque la app y el núcleo usaban nombres de campos distintos.
- La guía EPG y la conversión con FFmpeg respetan el permiso de red local de cada lista o plugin.

## 2.0.0-alpha.1 — v2 pasa a ser el proyecto principal (2026-11-23)

La v2 reemplaza a la v1 (Electron), que queda en la rama `legacy` y en la etiqueta `v1-legacy`.

### Estructura
- `service-rs/` → `core/` y `platforms/` → `apps/` (`platforms/tauri/` → `apps/desktop/`).

### Plugins y fuentes (PC y TV)
- Pelispedia y Cuevana Pro vuelven a dar fuentes: el host de plugins JS ahora ofrece `kino.plugins.call` (plugin auxiliar Kino Resolver), un `globalThis.kino` por plugin, cookies y `Accept-Language` por dominio, y tiempos de espera realistas (búsqueda 16 s, resolución 65 s).
- Android ejecuta el mismo runtime JS que la PC (antes fallaba con cualquier plugin ESM).
- **Núcleo:** NetGuard y `pluginFetch` prefieren IPv4 y prueban la siguiente IP si una no responde. Esto arregla redes con IPv6 sin salida, como la del Fire TV, donde ningún plugin JS se podía instalar.
- La reproducción automática espera a las fuentes directas de los plugins JS y las prefiere sobre los torrents del mismo idioma.
- Antes de reproducir una fuente directa se revisa que el servidor no la rechace (403/429). Si falla, se pasa a otra fuente, empezando por otro servidor, con hasta 8 intentos.
- Selección automática de calidad según el equipo y la red: Full HD en PC capaz con buena red, HD en equipos modestos y en el Fire TV Stick de 1 GB.
- Las fuentes de calidad desconocida se muestran como "Auto".
- Comunidad se divide en "Recomendados", "Películas y series" y "TV en vivo". El botón de encendido muestra un icono distinto cuando el plugin está apagado.

### Escritorio
- Subtítulos: la lista ya no se duplica cada 10 s y el subtítulo elegido corresponde a su idioma. Lee Latin-1/Windows-1252, UTF-16 y gzip, y carga archivos `.ass`/`.ssa`. Los idiomas llevan su nombre en español.
- Sinopsis y títulos en español (TMDB es-MX) en Inicio, Ficha y episodios.
- Sin color azul en ventana pequeña: borde de ventana oscuro, foco y barras de desplazamiento del tema. Se desactivó la barra de estado de WebView2 (la que mostraba "localhost").
- Formatos: HLS sin `.m3u8`, recuperación de errores de hls.js, conversión automática cuando no hay imagen (HEVC sin extensión), WebM nativo y mensajes de error claros.
- La carga ocurre dentro del reproductor. "Seguir viendo" abre la ficha con "Reanudar · 38:09" o "Reanudar · T1·E3".
- TV en vivo con caché: volver a entrar es instantáneo. El buscador busca mientras escribes.
- "Bloqueo y modo Kids" dentro de Mi cuenta y "Borrar caché" en Ayuda.

### Android TV y Fire TV
- Rendimiento: catálogos en caché en memoria y en disco, filas que aparecen a medida que llegan y precarga de Películas y Series.
- Navegación con el control: el foco de las filas queda centrado y se puede volver al primer póster, la izquierda lleva siempre al menú activo, Atrás tiene un comportamiento coherente y hay confirmación para salir.
- Se corrigió un cierre de la app al cambiar de pestaña (`focusRestorer` de Compose 1.7).
- Los campos de texto ya no atrapan el foco y el teclado solo se abre al pulsar OK.
- Avatares iguales a los de PC. Ficha con Reproducir/fuentes, Idioma y subtítulos, Favoritos y Mi lista, sin el botón de descarga en TV. El foco de los botones es más discreto.
- TV en vivo rediseñada. Mi cuenta, Mi lista (con Historial) y Acerca de con el diseño de PC. Las letras de Ajustes son un 25 % más grandes en TV.
- La carga ocurre dentro del reproductor, se puede cancelar con Atrás y "Seguir viendo" abre la ficha con "Reanudar".
- Se quitó el aviso "Perfil: …".
