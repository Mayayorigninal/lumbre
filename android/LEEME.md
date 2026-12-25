# Lumbre para Android, nativa

Decidido el 2026-12-23: la app de Android se reescribe entera en Kotlin; Windows y Linux siguen con Tauri (`app/`, `src-tauri/`).
Objetivo: que gaste lo mínimo en un móvil ARM modesto (debe ir en Android 8 con un WebView antiguo; el aparato de referencia es una Xiaomi Pad 6 con Android 14).

## Piezas
- `nucleo/`: Kotlin puro, sin Android. Datos, mezcla, sincronización, WebDAV y Drive, copias, manga, AniList, copias de Mihon.
  `Fichas.kt`: qué se cree del título y el autor de un archivo, series por el nombre, qué es un documento (`PAPER`) y Open Library. `Caratulas.kt`: carátulas propias. `Comparar.kt`: parecido de títulos entre fuentes.
  `tools/paridad.mjs` crea casos al azar con el JavaScript del PC y las pruebas exigen el mismo resultado: si cambia uno, cambia el otro.
- `app/`: la app (Jetpack Compose), en `app/src/main/kotlin/lumbre/app`:
  | Carpeta | Qué hay |
  | --- | --- |
  | (raíz) | `Lumbre` (arranque y actividad), `Tareas` (lo que tarda: sigue en segundo plano, con notificación) |
  | `datos/` | `Base` (SQLite: una fila por registro con el JSON entero, y tablas aparte para listar), `Ajustes`, `Biblioteca` (añadir libros), `Archivos` (explorador), `Nube`, `Copias` (copia automática), `Traslado` (datos de la 0.3) |
  | `lector/` | `Lector` (estado), `LectorUi` (barras y paneles), `MotorFijo` (PDF y cómic, nativo; recibe las páginas de una clase de `Paginas.kt`), `Enlinea` (capítulo que se lee de su web, página a página), `MotorWeb` (lo demás), `Voz` |
  | `manga/` | `Motor` (carga `motor.apk` aislado), `Manga` (lista, descargas, avisos, PIN), `Cola` (descargas pendientes, guardadas), `Hojas` (páginas sueltas y su caché), `Comparar` (buscar un manga en otras fuentes), `Novedades` (extensiones por actualizar o abandonadas), `Vigilante` (con la app cerrada), `Dispositivo` (lo descargado con Mihon y Kotatsu, como una fuente más: `HERE`) |
  | `ui/` | `Estado` (qué se ve), `App` (menú y biblioteca), `Ficha`, `Aspecto`, `Palabras`, `ArchivosUi`, `MangaUi`, `MiLista` (vistas, filtros y orden de la lista), `Rastro` (historial, estadísticas, almacenamiento, incógnito, cola y franja de tareas), `MangaHojas`, `ComparaUi` (cambiar de fuente, uno o varios), `Elegir` (marcar varios y su barra), `Completar` (carátulas, series y Open Library), `WebUi` (abrir la web de una fuente), `NubeUi`, `Piezas` (botones, hojas, colores), `Barra` (barra lateral rápida) |
- `ui/Generado.kt` (temas, iconos, ajustes de fábrica) lo escribe `tools/nativa.mjs` a partir de `app/js/config.js`, `symbols.js` y `ui.js`: no tocarlo a mano.
- `MotorWeb` usa foliate-js y `app/js/formats.js` a través de `app/js/nativa.js` (órdenes `Lector.*`, respuestas por `Nativa`): una app nativa
  también lo necesita para mostrar HTML. El WebView solo existe mientras se lee uno de esos libros.

## Reglas
- El formato de los registros, de `state/*.json` y de las copias es el del PC. Nunca quitar campos desconocidos de un registro.
- Nada en segundo plano por reloj con la app abierta: sincronizar al abrir, al salir y cuando cambie algo. Mientras se lee, nada.
  Con la app cerrada, solo WorkManager.
- Una lista no lee registros enteros: `Base.items()` para libros y `summaries()` para mangas.
- Es el mismo id que la app anterior (`io.github.mayayorigninal.lumbre`): la actualiza. Subir `versionCode` en cada entrega.
- El manifiesto conserva la actividad `…lumbre.MainActivity` (un alias): si desaparece, el icono de la pantalla de inicio se pierde al actualizar.
- Un objeto con `mutableStateOf` que lea la pantalla se crea en el hilo principal antes de dibujar (`Principal.onCreate`), nunca con el primer uso desde otro hilo.
- Lo que anime (pasar página, avisos) se lanza desde `Estado.scope`, que lleva el reloj de fotogramas.
- Usar algo posterior a Android 8 sin mirar `SDK_INT` no compila (`NewApi`).
- Una lista que pueda ser larga va dentro de `Quick` o `QuickGrid` (`ui/Barra.kt`); `label` cuenta también las cabeceras.
- Qué archivos de Mihon y Kotatsu usa un manga de la lista se decide en `nucleo/Unir.kt`: Mihon acaba el nombre con el MD5 de la dirección del capítulo,
  así que ahí no hay duda; el resto lo confirma el usuario (`disp` y `nodisp` en el manga). Sus libros pasan al manga en `Dispositivo.settle`.
- Ocultar una serie del dispositivo (`Manga.hideSeries`) la añade a la lista en una categoría oculta: así vale lo mismo que para el resto.
- Las carpetas de Mihon y Kotatsu se reconocen en `nucleo/Ajenos.kt`. Son de otra app: nunca copiar, mover ni borrar nada allí.
- Mantener pulsado marca (`Modifier.pick`, `ui/Elegir.kt`); nunca abre un menú en una lista de libros o mangas. Lo que se hace con lo marcado, en `BookActions`, `MangaActions`, `HereActions` y `SourceActions`.
  La pantalla que se deja marcar dice qué enseña en `picked.all`.
  Dentro de una serie, además, el libro pulsado se arrastra a su sitio (`Orden`): si se suelta sin moverlo, queda marcado. Los números salen de `numbersFor` (`nucleo/Fichas.kt`).
- Ocultar desde una ficha se pregunta, y lo que quita algo de la vista ofrece deshacerlo (`undo`): en la 0.6.0 dos toques seguidos en la lista caían en «Ocultar» y el manga «desaparecía».
- El orden de fábrica de «Mi lista» (`sortMangas`) no puede depender de nada que cambie al leer, y un manga seguido conserva su título aunque la web lo cambie (`refreshed`): si no, se mueve de sitio y parece que se ha perdido.
- «Actualizaciones» (`NewsTab`) sigue a la de Mihon: `news` de cada manga por días. Buscar sigue siendo cosa del usuario, salvo los mangas vigilados.
- **Lo oculto:** quién lo está lo decide solo `Manga.hiddenOf` (el manga, si está en la lista; si no, `priv` en el libro o su serie). `Estado.items` ya llega filtrado y `Estado.veiled` dice cuáles son:
  lo que lea la base por su cuenta (archivos, espacio, estadísticas, avisos) tiene que pasar por `hiddenOf`, `hiddenPaths` o `isHidden`. Al dejar de seguir un manga se marcan sus capítulos **antes** de soltarlos (`unfollow`).
  Si se añade una sección o una pantalla con títulos, añadirla a `lo oculto no asoma en ninguna seccion` (`BaseTest`) y a `walk` en la parte `oculto`.
- `ui/Marcas.kt`: listas de series, colecciones, autores, formatos y carpetas (`Groups`), con vista y orden propios de cada una y de este dispositivo (`view:…`, `sort:…`). Símbolo, color y foto van en `prefs` con id `mark:<clase>:<nombre>`
  (`nucleo/Caratulas.kt`) y se sincronizan; al cambiar un nombre, siempre con `renameGroup`, que se los lleva. Los símbolos salen de `app/js/symbols.js`.
- Autores (`nucleo/Autores.kt`): los archivos dan varias personas separadas con «;», nunca con comas; `people` quita fechas y da la vuelta a «Apellido, Nombre». `circles` agrupa las formas de una misma persona y `learn` recuerda lo que juntó el usuario
  (registros `alias:<nombre>` de `prefs`). Si se limpia mejor, subir `CLEANED` en `Biblioteca.kt` para repasar los libros que ya estaban.
- Nada de `Regex` en lo que se compara de todos con todos: en Android cada una ocupa memoria nativa que tarda en soltarse. En la 0.7.2 juntar autores llegó a 6 GB y el sistema cerró la app. Lo que se recalcula al cambiar un libro pasa por `calm` (uno a la vez).
- Lo que tarde más de unos segundos se lanza con `app.tareas.run(clase, nombre)`: se ve arriba y en la notificación, se para con un botón y no muere al salir. Su texto nunca dice un título oculto.
  Lo que encuentre se guarda según llega (`Fichas`, `Cola`, `buscando`) y se retoma en `Tareas.resume`. Nada cambia en los libros sin que el usuario lo acepte.
- Cambiar de fuente es `Lista.move` (`nucleo/Manga.kt`): devuelve un `Pase` con `undo`. Lo que se añada a un manga y sea del usuario tiene que pasar al nuevo. Lo descargado que no está allí queda en `rest` y sigue en su ficha.
  El manga de antes deja un borrado con `to`: `Lista.follow` lleva al nuevo lo que se leyera en otro dispositivo sin sincronizar.
- Un número de capítulo no dice qué manga es ni basta para emparejar: hay temporadas que empiezan de nuevo, capítulos partidos y extras (`nucleo/Numeros.kt`). Lo que no está claro se queda **sin leer** y se dice.
- Si dos mangas son el mismo lo decide `judge` (`nucleo/Comparar.kt`): dos pruebas entre nombre, otro nombre, autor, capítulos y portada. Nunca dar por seguro algo por el título solo. Lo que confirma o descarta el usuario va en `same` y `nosame`.
  A una web que responde 429, 403 o 503 se la deja quince minutos (`Manga.rest`). A AniList solo se le preguntan otros nombres si hacen falta, con interruptor y nunca por un manga oculto.
- Próximos capítulos: `foresee` (`nucleo/Previsto.kt`). Solo da un día (y entra en el calendario) si los anteriores de ese manga se habrían acertado; si no, un margen o cada cuánto sale. No subir la seguridad de lo que se dice sin medirlo con fechas de verdad.
  `pace` es lo que corrige el usuario. `forecast` y `due` de `Ritmo.kt` siguen solo para comprobar que el PC calcula igual.
- Modo incógnito (`app.incognito`): no se guarda posición, leídos, tiempo ni AniList, y lo que no estaba en la base se lee con una ficha suelta (`Estado.Open.book`). Lo nuevo que apunte algo al leer debe mirarlo.
- `summary` lleva `left` (sin leer). Si cambia lo que lleva, subir `SUMMARY`: los guardados se rehacen solos (`Base.renew`). Un capítulo terminado como libro se apunta también en el manga (`readIn`).
- El tiempo de lectura (tabla `diario`) es de cada dispositivo: ni se sincroniza ni va en la copia. El de Mihon entra con `setTime`, que no suma dos veces.
- Ocultar sin PIN no protege nada: se ofrece ponerlo al ocultar y al cerrar (`offerPin`).
- Lo oculto, aunque esté abierto, solo se ve en «Ocultos», en su categoría de «Mi lista» y al buscar allí: nunca en las secciones de libros, en «Todos» ni en «En este dispositivo».
- `Base.batch` avisa de los cambios cuando ya están guardados. Avisar antes hacía que la pantalla releyera lo viejo y se quedara con ello. Lo que se recuerde de los mangas se mira con `stamp`, no con `mangas`.
- Todo lo que se busca pasa por `Buscado` y todo campo de una línea por `oneLine` (`nucleo/Buscar.kt`): lo pegado trae saltos de línea que no se ven. A una web se le pregunta otra vez con `simpler` si los signos estorban.
- La ficha de un manga se enseña antes que sus capítulos: nada de ella puede contar con que `chapters` esté.
- Añadir una sección al menú: `SECTIONS` en `ui/App.kt`. Una pantalla dentro de «Manga»: una clase `Pantalla` en `MangaUi.kt`.

- Un capítulo que se lee sin descargar es un registro de `books` con `online: true` y sin archivo. Es la única excepción a «el id es la huella del archivo»: sale del manga y la
  dirección del capítulo. Al descargarlo, `takeOver` pasa la posición, las citas y los señaladores al registro del archivo.
- En `MotorFijo` nunca se divide por una proporción sin comprobar: hasta que una página se mide vale la de las demás. Todo lo que dependa de una hoja va en `key(...)`.
- Lo que se cuenta o se pone sin que lo pida el usuario (`pages` en un libro) se guarda con `putRaw`, sin marca de cambio: si no, pisaría lo de otro dispositivo.
- `kind` (`book` o `doc`) lo pone el usuario y manda siempre sobre el número de páginas. `own`: editado a mano, no se corrige solo.
- Carátulas: `cov` dice cuándo se puso la propia (0, la original) y viaja como `covers/<clave>~<cov>.jpg`; `lock` en un manga impide que la fuente la cambie.
- Las extensiones de Mihon se copian (`adopt` en `Motor.kt`), nunca se usan desde la suya. Ni esas ni las demás se actualizan solas desde un repositorio; las copiadas siguen a Mihon.
- Open Library: solo cuando lo pide el usuario, sin documentos ni ocultos, sin correo en la cabecera y a una petición por segundo.

## Probar
- En un PC modesto (Windows ARM64, 8 GB) se compila con las herramientas de `~/.lumbre-herramientas` (JDK 21, Gradle, SDK):
  `JAVA_HOME`, `ANDROID_HOME` y `GRADLE_USER_HOME=…/cache` apuntando ahí, `-Xmx1800m` y `--max-workers=4`. Antes, `node tools/paridad.mjs android/paridad.json`.
  Sin Node: `ELECTRON_RUN_AS_NODE=1 "…/Microsoft VS Code/Code.exe" tools/nativa.mjs` hace de Node.
  `:nucleo:test` tarda segundos y `:app:compileDebugKotlin` un minuto: usarlo antes de subir. `:app:testDebugUnitTest` no va en Windows ARM (Robolectric): solo en GitHub. Los APK de GitHub salen sin firmar; los firma `tools/firmar.py` en local.
- No hace falta Android Studio: `.github/workflows/nativa.yml` compila y pasa las pruebas con cada cambio.
- `gh workflow run nativa-emulador.yml --ref <rama> [-f partes="lectura manga"]` (`tools/nativa_test.py`) instala la 0.3, la llena, pone la nueva encima y
  comprueba traslado, lectura, formatos, manga, nube y avisos, y Android 8.1. Pruebas duras: `giros` (girar en todo), `enlinea` (web lenta, rota o sin red; cierre a la fuerza), `rotos` (archivos dañados);
  `comunes` (los fallos de los que más se quejan en Mihon, Kotatsu y otros lectores);
  además `extensiones` (actualizar, comparar, cambiar de fuente y deshacerlo, abandonadas, traer de Mihon) y `fichas` (documentos, series, carátulas), `seleccion` (marcar varios mangas y no ocultar sin querer) `series` (marcar libros y ordenar una serie arrastrando), `lista` (vistas, filtros, incógnito, historial, estadísticas y espacio), `simbolos` (símbolos, fotos y vistas de colecciones y autores), `autores` (fechas, nombres partidos y formas de un autor, con cientos de ellos y mirando la memoria), `proximos` (agenda, calendario y corregir el ritmo), `anadir` (añadir sin leer, extensión que falla, autor, signos y ocultar al momento), `oculto` (oculta un manga, un libro y un documento y recorre todas las secciones) y `tareas` (segundo plano, cola y notificación); mide las dos y guarda capturas. Usa el último APK compilado.
  Mirar siempre las capturas.
- Cuánto tarda en abrirse cada libro: `adb logcat -s Lumbre`. Para leer la traza de un cierre: artefacto `mapa-r8` de la misma compilación.
- `-f partes=perfil` dice en qué se va el procesador al arrancar y al deslizar. En el emulador, más del 90 % es su tarjeta gráfica simulada
  (`goldfish_pipe`): los tirones y los milisegundos de allí no valen para juzgar la app; la memoria y el reposo, sí.
- Los capítulos se cargan como `blob:` en un marco: `shouldOverrideUrlLoading` debe dejarlos pasar o el libro se queda cargando.
