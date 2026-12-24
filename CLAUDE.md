# Lumbre: guía para modificarla

Lector de libros para Android, Windows y Linux (x64 y ARM64), inspirado en ReadEra Premium. Interfaz en español.
Tauri 2 (`src-tauri/`, Rust mínimo) + JavaScript sin framework ni paso de compilación (`app/`): se edita y se recarga.

La app de Android es nativa, en Kotlin, en `android/`: leer `android/LEEME.md`. Se prueba con `.github/workflows/nativa.yml` y `nativa-emulador.yml`.
La versión de Tauri para Android (`src-tauri/mihon/android`, `src-tauri/almacenamiento`) solo queda para comparar con ella.

## Probar
- `python tools/dev.py` → app en http://localhost:1420 y WebDAV de pruebas en :1421 (`prueba`/`prueba`).
- `python tools/make_samples.py [archivo.djvu]` crea un libro de cada formato en `tests/samples/`.
- Pruebas: abrir http://localhost:1420/tests/index.html (el título dice «Todo bien»; detalle en `window.results`).
  Con la pestaña oculta el navegador frena los PDF y tardan mucho. `?parte=1`, `2` o `3` pasa solo un tercio, para lanzarlas a la vez.
- Navegadores: `.github/workflows/navegador.yml` pasa las pruebas y abre libros en Chrome 113 y en el actual (`tools/browser_test.py`).
  `tools/cdp.py` es el cliente de DevTools que comparten las pruebas.
- Archivos del dispositivo: `cargo test --manifest-path src-tauri/Cargo.toml`.
- Motor de manga del ordenador: `.github/workflows/motor-pc.yml` lo descarga, enciende, usa y cierra de golpe en Windows y Linux, x64 y ARM64
  (se lanza solo al cambiar `motor.rs`). En el navegador se prueba con `tests/fake-motor.js`.
- Android: `.github/workflows/android-test.yml` lo prueba en un emulador (`tools/android_test.py`) y guarda capturas.
  Si solo cambia la prueba, `-f apk=<ejecución>` reutiliza el APK ya compilado.
- Manga: `.github/workflows/suwayomi.yml` prueba el cliente con un Suwayomi auténtico; la prueba de Android instala la extensión de
  `src-tauri/mihon/prueba/`. Las dos leen de `tools/manga_repo.py`, una web de mentira. No probar con webs de terceros.
- App nativa: `cargo run --manifest-path src-tauri/Cargo.toml --features tauri/custom-protocol`.
- Instaladores: `.github/workflows/build.yml` (manual o al subir una etiqueta `v*`).

## Dónde se cambia cada cosa
| Quiero… | Archivo |
| --- | --- |
| Añadir o cambiar temas, tramas, fuentes, colores de cita, vistas o valores por defecto | `app/js/config.js` |
| Añadir una sección al menú o un orden de lista | `app/js/library/sections.js` |
| Tarjetas y vistas de la biblioteca | `app/js/library/library.js` (`LAYOUTS`) |
| Menú de un libro, ficha, colecciones | `app/js/library/bookmenu.js` |
| Controles de la hoja «Aspecto» y de Ajustes → Lectura | `app/js/reader/appearance.js` (`readingControls`) |
| CSS que se inyecta en los libros | `app/js/themes.js` (`bookCSS`) |
| Gestos, teclado y barras del lector | `app/js/reader/reader.js` (`tap`, `onKey`, `gestures`) |
| Barra de selección y citas | `app/js/reader/selection.js`, `highlights.js` |
| Descargas, explorador y búsqueda de libros | `app/js/library/explorer.js`; operaciones en `app/js/files.js` y `src-tauri/src/files.rs` |
| Permiso de archivos en Android | `src-tauri/almacenamiento/` (Kotlin); tipos de «Abrir con» en `src-tauri/tauri.android.conf.json` |
| Categorías de manga | `app/js/manga/cats.js`; ocultas y PIN, en `manga/hide.js` |
| Capítulos que encuentra otro dispositivo | `arrived` en `manga/update.js`; archivo de novedades, `newsFile` en `sync/engine.js`; aviso con la app cerrada, `fromCloud` en `Vigilante.kt` |
| Pasar un manga a otra fuente; emparejar capítulos | `app/js/manga/migrate.js` |
| Filtros de búsqueda y ajustes de cada fuente | `app/js/manga/filters.js`; forma de los datos en `engine.js` |
| Manga: lista, fuentes, extensiones, capítulos | `app/js/manga/view.js`; lo que debe ofrecer un motor, en `manga/engine.js` |
| Búsqueda automática de capítulos y avisos | `app/js/manga/update.js`; ritmo y previsión en `schedule.js`; Android con la app cerrada, `Vigilante.kt` |
| Dónde está cada libro y moverlo entre dispositivo y nube | `app/js/sync/cloud.js` (operaciones), `app/js/library/places.js` (pantalla) |
| Restaurar copias de Mihon | `app/js/manga/mihon.js` (formato: `data/backup/models` de Mihon) |
| Progreso en AniList | `app/js/manga/anilist.js` (guía para el usuario en `docs/anilist.md`) |
| Bandeja del sistema y arranque oculto | `src-tauri/src/background.rs` |
| Manga en Windows y Linux | Cliente, `app/js/manga/suwayomi.js`; cuándo se enciende y se apaga el motor, `manga/motor.js`; sus pantallas, `motorview.js`; descarga, versiones fijadas y proceso, `src-tauri/src/motor.rs` |
| Manga en Android (extensiones de Mihon) | `src-tauri/mihon/motor/` (`Motor.kt`); versión de Mihon en `src-tauri/mihon/compilar.sh` |
| Miniaturas de páginas | `app/js/reader/contents.js` (páginas fijas), `strips.js` (texto fluido) |
| Admitir un formato | `app/js/formats.js` (`detect`, `openBook`), `convert.js` si se pasa a HTML; listas de extensiones en `library/books.js`, `files.rs` y `tauri.android.conf.json` |
| Word antiguo y ayuda de Windows | `app/js/doc.js`, `app/js/chm.js` |
| Voz | `app/js/reader/tts.js` |
| Diccionarios e idiomas | `app/js/dictionary.js` (`LANGS`) |
| Otro servicio de sincronización | clase con la interfaz de `app/js/sync/engine.js` + `DRIVERS` en `sync/view.js` |
| Iconos y piezas de interfaz | `app/js/ui.js`; estilos en `app/css/app.css` |
| Permisos nativos y HTTP | `src-tauri/capabilities/`, `src-tauri/src/lib.rs` |

## Reglas que conviene no romper
- Un ajuste nuevo: valor en `DEFAULTS` y su control. Se guarda y sincroniza solo.
- Una tabla nueva: añadirla a `STORES` en `db.js` y subir la versión de `indexedDB.open`.
- El motor de manga es un APK aparte que la app carga en un cargador de clases aislado: usa versiones de Kotlin y librerías que chocarían
  con las de Tauri. Solo cruza la frontera texto JSON. `motor.apk` no está en el repositorio: lo crea `compilar.sh` (JDK 21).
- El usuario quiere una sola app: nada de lo que necesite Lumbre se instala aparte. Para actualizar Suwayomi o Java, cambiar dirección, tamaño y
  huella en `motor.rs`; nunca descargar «la última» sin huella fijada. El motor solo escucha en 127.0.0.1 y con contraseña nueva cada vez.
- Lumbre no incluye ni sugiere repositorios de manga; cada extensión se instala solo si la firma es la de su repositorio.
- Los registros de `books`, `annotations`, `words`, `mangas` y `prefs` se guardan con `db.put` (marca `u`) y se borran con
  `db.tombstone`; con `db.del` el borrado no llegaría a los otros dispositivos. La posición usa `savePosition` (marca `pu`).
- Lo que trae la fuente de un manga (capítulos, `fresh`, `news`) se guarda con `saveSource` (marca `cu`), no con `db.put`:
  si no, un ordenador que busca capítulos pisaría lo leído en el móvil.
- Toda pantalla que enseñe mangas o libros los pasa por `shown` o `shownBooks` (`manga/hide.js`); un aviso del sistema nunca
  dice el título de un manga oculto.
- El contenido de un libro se pide siempre con `blobOf`/`fileOf`: la tabla `files` puede guardar solo `{ path, size }`.
- En la nube solo se sube lo elegido (`cloud: true` en el libro) o todo con `uploadAll`. No borrar una copia sin comprobar la otra (`cloud.js`).
- Tras mover, renombrar o borrar un archivo del dispositivo hay que llamar a `relocate`.
- `files.rs` solo deja tocar libros y carpetas vacías dentro de `storage_roots`, y nunca sobrescribe. Mantenerlo así.
- El id de un libro es el SHA-256 de su archivo.
- Los números de capítulo se comparan siempre con `numberOf` (`migrate.js`): cada motor los redondea distinto.
- Los APK se firman en local con `tools/firmar.py`; la clave no va al repositorio ni a GitHub. Si cambia, nadie podría actualizar sin desinstalar.
- El repositorio es público: ni nombres, correos, rutas del ordenador ni títulos de la biblioteca de nadie, tampoco en los mensajes de commit.
- La CSP de `tauri.conf.json` es lo que impide que un libro ejecute código. No añadir `unsafe-inline` ni `blob:` a `script-src`.
- Todo lo que cierra con «atrás» pasa por `pushLayer`/`sheet`.
- Texto que venga de libros o de la red: siempre como nodo de texto (`h()`), nunca `innerHTML`.
- Debe funcionar en un WebView de 2023: una función de JavaScript más nueva va en `app/js/compat.js`. Se prueba con `/tests/index.html?viejo`.
- `app/vendor/` es código ajeno; los cambios propios se anotan en `app/vendor/README.md`.
- foliate-js no dibuja citas en páginas fijas (PDF, DJVU): de eso se ocupa `highlights.js`.
- El fondo del libro es transparente y la trama se pinta en `#reader`; `color-scheme` debe coincidir o la tapa.

## Pendiente
- **Sin descargas públicas todavía** (decidido el 2026-12-24): se publicarán versiones cuando la de PC iguale a la de Android y las dos sean estables.
- **Plan para Android aprobado por el usuario el 2026-12-24**, tras comparar con Mihon (detalles de cada punto, más abajo):
  - **0.6.3:** que lo oculto no asome en ningún sitio, y ocultar libros y documentos.
  - **0.7, «Mi lista»:** vistas compacta, amplia, solo portadas, lista y la completa de libros; títulos por fila (también en libros); sobre la portada, por leer (de fábrica), descargados e idioma;
    botón de seguir leyendo, apagado de fábrica. Filtros de tres estados (incluir, excluir, nada): descargados, por leer, empezados y «Publicación terminada», con «Filtrado: n de m» a la vista y
    un botón para quitarlo. Orden: añadir capítulos restantes, capítulo más reciente e invertir; «Sorpréndeme» abre uno sin empezar.
  - **0.8:** tareas largas en segundo plano con su cola, historial, modo incógnito (sin rastro y con aviso visible) y almacenamiento (cuánto ocupa cada manga, borrar lo leído).
  - **Después:** estadísticas, con libros y sin lo oculto; el tiempo ya leído viene en la copia de Mihon (`history`, campo 104 del manga: 1 dirección, 2 última lectura, 3 duración).
  - **Descartado:** última comprobación, fecha de obtención y número de capítulos como orden, filtro de favoritos, interruptor «Solo descargados» y «Apóyanos».
- **Idea investigada el 2026-12-24 y sin decidir:** aprender idiomas (solo Android). Guardar la frase de cada palabra y enviarla a AnkiDroid (su API, opcional);
  repaso propio con FSRS solo si se echa en falta. Japonés en manga: tocar un bocadillo, leerlo y buscarlo. Partir de Yomihon (Apache 2.0:
  `FastOcrEngine`, `JapaneseDeinflector`, diccionarios Yomitan) con los modelos `mocr_2025` de `bluolightning/manga-ocr-tflite` (unos 80 MB, descarga aparte con huella fijada).
  Antes de nada, medir aciertos, tiempo y batería en la tablet. JMdict en español es mucho más pequeño que en inglés.
- **Idea investigada el 2026-12-24, sin decidir y sin empezar:** ayuda para elegir extensiones. No existe un top fiable de extensiones, solo de webs, y enlazar uno de fábrica
  rompería la regla de no sugerir fuentes (Mihon tampoco lo hace). Propuesto: un enlace que ponga cada usuario en Ajustes, vacío de fábrica, y ordenar las fuentes instaladas
  por lo que se usan, tardan y fallan, medido solo en el dispositivo.
- **Pedido por el usuario el 2026-12-24, sin empezar (Android, próxima versión):** elegir cómo se ve «Mi lista» de manga, con las mismas vistas que los libros (`VIEWS`:
  completa, breve, miniaturas y cuadrícula); hoy solo hay cuadrícula (`Cell` y `Grid` en `ui/MangaUi.kt`). En la misma hoja que el orden (`mangaOrder`), con ajuste propio, aparte del de los libros.
  Mantener la selección (`pick`), la barra lateral y el orden en las cuatro.
- **Pedido por el usuario el 2026-12-24, sin empezar (Android, próxima versión):** que las búsquedas largas sigan al salir de su pantalla, con una notificación que diga por dónde van
  y un botón para pararlas. Hoy `complete` (`ui/Completar.kt`, autores y series) se cancela al cerrar la hoja y pierde lo encontrado; hay que guardarlo según llega, poder seguir donde
  iba y revisarlo después: nada se cambia sin que lo acepte el usuario. Lo mismo para buscar capítulos en toda la lista, descargar y AniList (`manga.step`), que ya siguen dentro de la app
  pero sin notificación, y para cambiar de fuente varios (`ui/ComparaUi.kt`). Un solo sitio para todas: trabajo de WorkManager en primer plano (`setForeground`, tipo `dataSync` y sus permisos).
  La notificación nunca dice un título oculto; sin permiso de avisos, el progreso se ve dentro de la app.
- **Error visto por el usuario el 2026-12-24, lo primero de la próxima versión (Android):** en «Formatos» sale lo que se ocultó. Leído en el código, sin reproducir todavía:
  1) `formats` y `folders` (`SECTIONS` en `ui/App.kt`; igual en `sections.js` del PC) no quitan capítulos de manga ni documentos, como sí hacen `authors` y `series`.
  2) Lo oculto se filtra en `shown` (`ui/Estado.kt`) por el manga de cada libro, y hay huecos: `unfollow` llama a `here.leave` antes de `keepHidden`, así que los capítulos del
  dispositivo de un manga oculto cambian de dueño sin la marca `priv`; en `settle` pasa igual con los que no encuentran su capítulo.
  El usuario confirma que lo que ve es lo oculto (caso 2). Arreglo: `keepHidden` antes de `leave`, y que `shown` mire también `hiddenSeries()`, no solo el manga del libro.
  Descargas y Explorar archivos enseñan los nombres de todos los archivos sin mirar qué está oculto: quitarlos ahí también mientras las ocultas estén cerradas.
  Añadir una prueba que oculte y recorra todas las secciones, Citas y el buscador incluidos.
- **Pedido por el usuario el 2026-12-24, sin empezar (Android, próxima versión):** ocultar libros y documentos, uno o varios, con el mismo PIN que los mangas. Ya hay marca (`priv`, se sincroniza)
  y `shown` la respeta, pero solo si hay alguna categoría de manga oculta (`hidden.isEmpty()` sale antes; igual en `shownBooks` del PC): sin eso, un libro oculto se vería.
  Falta: «Ocultar» en el menú del libro, en la selección y en Documentos, con «Deshacer» y `offerPin`; una entrada «Ocultos» para verlos y devolverlos; y comprobar «Leyendo ahora», Citas,
  diccionario, Dispositivo y nube, Modo niños y notificaciones. Decir al usuario que el archivo sigue en el dispositivo y otras apps lo ven.
- DOC: imágenes flotantes, WMF/EMF y Word 6/95.
- Miniaturas de texto fluido en libros de derecha a izquierda o verticales.
- **PC, para igualar a Android 0.6** (sin prisa): documentos aparte, carátulas propias (`cov`, `lock` y `covers/<clave>~<cov>.jpg`, que hoy conserva pero no enseña), autores y series
  (`nucleo/Fichas.kt`), marcar varios libros o mangas a la vez (`ui/Elegir.kt`), orden de la lista de manga que no cambie al leer (`sortMangas`), «Actualizaciones» con carátulas y ofrecer el PIN al ocultar, leer capítulos sin descargarlos (los registros `online: true` no tienen archivo: ahora no se pueden abrir allí), páginas dobles partidas o giradas, comparar fuentes y,
  de la 0.5, ocultar un manga desde su ficha (`hide` y `unhide` en `manga/Manga.kt`), conservar `disp` y `nodisp` al cambiar de fuente y al sincronizar
  (`nucleo/Unir.kt`; sin comprobar en `migrate.js`), barra lateral para recorrer listas largas (`ui/Barra.kt`), orden por fecha del archivo y
  al revés (`time` en `SORTS`, `flip` en los ajustes `app`), ordenar descargas y explorador, no tomar por libros los capítulos de Mihon y Kotatsu
  (`nucleo/Ajenos.kt`; en el PC es `scan` de `files.rs`), leer copias de Kotatsu y decir «Sincronización y copias». En el PC los mangas de fuente
  `disp` (descargados en un móvil) y `kotatsu:…` se ven, pero no se buscan sus capítulos (`asks` en `manga/update.js`).
- **Pedido por el usuario:** reescribir en un lenguaje más rápido lo que en Android sigue en JavaScript: el motor de EPUB y demás texto
  (`MotorWeb`, `app/js/nativa.js`) por CREngine-ng (C++, GPL 2 o posterior), y DJVU por una biblioteca nativa. Las citas y la posición deben seguir
  coincidiendo con el PC. Medir antes y después con `-f partes=motores`. Lo que ya está en Kotlin no hace falta tocarlo; el PC, tampoco.
  **Medido el 2026-12-23 en una Xiaomi Pad 6 (144 Hz) con el mismo EPUB:** pasar página cuesta 590 ms de procesador con animación y 69 sin ella; KOReader
  (CREngine, sin animación), 75. Abrir: 0,5 s en frío, 0,3 después. El gasto era la animación de `paginator.js`, que cambiaba `scrollLeft` en cada
  fotograma. En la 0.5.1 la mueve el compositor: 280 con un toque; arrastrando, 535 (antes 750; un PDF, 365). El motor ya no es lo que gasta. Memoria: 300–355 MB frente a unos 200. Aparcado: ahí ya va bien.
