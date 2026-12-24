# Cómo se ha hecho Lumbre

Lumbre es *vibe coding*, y se dice abiertamente: **casi todo el código lo ha escrito una IA**, Claude, de Anthropic, a través de Claude Code.
Quien lleva el proyecto decide qué debe hacer, la usa en su tableta, cuenta qué falla y elige entre las opciones.

## Qué significa para ti
- Nadie ha revisado el código línea por línea. Puede tener fallos que ni el autor ni la IA hayan visto.
- Está probada sobre todo en **una** tableta (Xiaomi Pad 6, Android 14) y en emuladores. En otros aparatos puede fallar.
- Está en desarrollo: habrá cambios grandes y cosas a medias. La versión de Windows y Linux va por detrás de la de Android.
- No la uses como único sitio donde guardas tus libros.

## Cómo se comprueba
- Pruebas automáticas del núcleo, de la app y de los navegadores.
- Un guion que maneja la app en emuladores de Android: girar a media lectura, cortar la red, abrir archivos dañados, cerrarla a la fuerza y actualizar desde una versión antigua.
- Una web de manga de mentira (`tools/manga_repo.py`), para no probar contra webs de nadie.

Que las pruebas pasen no demuestra que no haya errores. Los resultados están en la pestaña **Actions**.

## De dónde sale
- El aspecto y las funciones se inspiran en ReadEra; no contiene código suyo.
- El motor de manga de Android se compila a partir del código de [Mihon](https://github.com/mihonapp/mihon) (Apache-2.0), adaptado
  ([licencia](../src-tauri/mihon/LICENSE-MIHON)). En Windows y Linux usa [Suwayomi](https://github.com/Suwayomi/Suwayomi-Server), que se descarga aparte.
- Los libros de texto se muestran con [foliate-js](https://github.com/johnfactotum/foliate-js). El resto de librerías y sus licencias, en
  [app/vendor/README.md](../app/vendor/README.md).
- [CLAUDE.md](../CLAUDE.md) y [android/LEEME.md](../android/LEEME.md) son las instrucciones que sigue la IA al modificarla.

El historial público empieza en la 0.6.0: el anterior contenía datos personales y no se ha publicado.
