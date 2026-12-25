# Librerías incluidas

Los textos de las licencias están en `licencias/` o dentro de la carpeta de cada librería.

| Carpeta / archivo | Proyecto | Versión | Licencia |
| --- | --- | --- | --- |
| `foliate-js/` | johnfactotum/foliate-js | commit 78914ae | MIT (incluye PDF.js, Apache-2.0; zip.js, BSD-3-Clause; fflate, MIT) |
| `libarchive/` | nika-begiashvili/libarchivejs | 2.0.2 | MIT |
| `mammoth.browser.min.js` | mwilliamson/mammoth.js | 1.13.1 | BSD-2-Clause |
| `marked.esm.js` | markedjs/marked | 18.4.4 | MIT |
| `fflate.js` | 101arrowz/fflate | 0.8.4 | MIT |
| `djvu.js` | RussCoder/djvujs | 0.5.4 | GPL-2.0-or-later |
| `../js/symbols.js` | Lucide (dibujos de los símbolos; algunos, de Feather) | 1.96.0 | ISC (y MIT) |
| `../fonts/` | Literata, Atkinson Hyperlegible, OpenDyslexic (Fontsource) | 5.3.1 | OFL-1.1 |

Cambio propio en `foliate-js/pdf.js`: los índices con destinos rotos ya no impiden
abrir el documento, cada página ofrece `getText()` (búsqueda) y `getThumb()`
(miniaturas), y `makePDF` admite `{ crop, split }` para recortar márgenes.

`foliate-js/vendor/pdfjs/` lleva la edición `legacy` de pdfjs-dist 5.5.207 en vez de la normal, para que los PDF
se abran en un WebView de Android sin actualizar.

Cambio propio en `foliate-js/paginator.js`: el paso de página se anima con una transformación (`slide`), no cambiando
`scrollLeft` en cada fotograma: así no se redibuja el texto y gasta mucho menos.

Cambio propio en `foliate-js/fixed-layout.js`: con el atributo `split`, las páginas
apaisadas se muestran por mitades (`half`, `halved`, `reveal(x)`).
