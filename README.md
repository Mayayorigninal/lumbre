# Lumbre

Lector de libros para Android, Windows y Linux, también en ARM64. Lee EPUB, PDF, MOBI, AZW3, FB2, DJVU, CBZ, CBR, CB7, CBT,
DOCX, DOC (Word 97 a 2003), ODT, RTF, CHM, TXT, Markdown y HTML (sin DRM). La interfaz está en español.

> **En desarrollo y hecha con IA.** Casi todo el código lo ha escrito Claude, de Anthropic, y ninguna persona lo ha auditado.
> Lee [cómo se ha hecho](docs/como-se-hizo.md) y [qué riesgos tiene](SECURITY.md) antes de instalarla, y guarda copia de tus libros.
> Todavía no hay versiones publicadas para descargar.

Busca los libros del dispositivo, muestra las descargas y organiza archivos y carpetas. En Android los abre desde «Abrir con».

La app de Android es nativa, en Kotlin. La de Windows y Linux, en Tauri y JavaScript, va por detrás: aún no tiene todo lo de la 0.6 de Android.

Sección de manga compatible con los repositorios de extensiones de Mihon. Todo funciona dentro de Lumbre: en Windows y Linux
descarga la primera vez el motor de [Suwayomi](https://github.com/Suwayomi/Suwayomi-Server) y lo enciende solo cuando hace falta. Tiene categorías, búsqueda en todas las fuentes, filtros y cambio
de fuente sin perder lo leído. El ordenador puede buscar los capítulos nuevos y avisar al móvil por la nube, y las categorías se
pueden ocultar con un PIN. No incluye ningún repositorio: los añade cada persona.

Temas propios y tramas de cuadrícula, citas y notas de colores, señaladores, diccionario, lectura en voz alta y sincronización
del catálogo completo por WebDAV o Google Drive.

- Seguridad y privacidad: [SECURITY.md](SECURITY.md)
- Cómo se ha hecho: [docs/como-se-hizo.md](docs/como-se-hizo.md)
- Desarrollo: [CLAUDE.md](CLAUDE.md) y [android/LEEME.md](android/LEEME.md)
- Conectar Google Drive: [docs/google-drive.md](docs/google-drive.md)
- Elegir nube y pasar libros: [docs/nube.md](docs/nube.md)
- Copias de Mihon (`.tachibk`): **Manga → Mi lista → Copia de Mihon**
- Conectar AniList: [docs/anilist.md](docs/anilist.md)
- Librerías incluidas: [app/vendor/README.md](app/vendor/README.md)

El motor de manga de Android usa código de [Mihon](https://github.com/mihonapp/mihon) (Apache-2.0); ver
[src-tauri/mihon/LICENSE-MIHON](src-tauri/mihon/LICENSE-MIHON).

Licencia GPL-3.0 o posterior. No tiene relación con ReadEra, Mihon, Kotatsu ni Suwayomi.
Este repositorio no contiene mangas ni enlaces a ellos: respeta los derechos de autor de lo que leas.
