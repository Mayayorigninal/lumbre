// Creado por tools/nativa.mjs a partir de app/js/config.js y app/js/ui.js. No editar a mano.
package lumbre.app.ui

data class ReadTheme(val id: String, val name: String, val bg: String, val fg: String, val link: String, val pattern: String = "none", val ink: String? = null)
val THEMES = listOf(
    ReadTheme("day", "Día", "#ffffff", "#1d1d1f", "#0b6286", "none", null),
    ReadTheme("night", "Noche", "#1e2124", "#b9bdc1", "#7fb6cc", "none", null),
    ReadTheme("sepia", "Sepia", "#f4e8d0", "#4a3826", "#8a4b14", "none", null),
    ReadTheme("twilight", "Crepúsculo", "#3b3f4a", "#dcd5c8", "#e3b577", "none", null),
    ReadTheme("console", "Consola", "#0a0f0a", "#6fdc6f", "#c9f29b", "none", null),
    ReadTheme("oled", "OLED", "#000000", "#a8a8a8", "#7fb6cc", "none", null),
    ReadTheme("contrast", "Alto contraste", "#000000", "#ffffff", "#ffe600", "none", null),
    ReadTheme("contrast-day", "Contraste claro", "#ffffff", "#000000", "#0000c8", "none", null),
    ReadTheme("grid", "Cuadrícula", "#fdfcf6", "#22304a", "#0b6286", "grid", "#c3d5e7"),
    ReadTheme("grid-night", "Cuadrícula noche", "#17212b", "#c8d3dc", "#8cc4de", "grid", "#2c4152"),
    ReadTheme("lines", "Cuaderno", "#fffdf3", "#26324a", "#0b6286", "lines", "#c0d2e4"),
    ReadTheme("dots", "Puntos", "#f7f5f0", "#2b2b2b", "#0b6286", "dots", "#a29d90"),
)
val PATTERNS = linkedMapOf("none" to "Liso", "grid" to "Cuadrícula", "lines" to "Rayas", "dots" to "Puntos")
val ACCENTS = listOf("#075d76", "#1d3f4a", "#2f5d3a", "#6b3f69", "#8c3b2e", "#1c4fa0")
val COLORS = linkedMapOf("gray" to "#8d8d8d", "red" to "#f04a4a", "yellow" to "#ffb81c", "green" to "#6fc400", "blue" to "#16a5e0", "pink" to "#e8589b", "purple" to "#9a63d8")
val COLOR_NAMES = linkedMapOf("gray" to "Gris", "red" to "Rojo", "yellow" to "Ámbar", "green" to "Verde", "blue" to "Azul", "pink" to "Rosa", "purple" to "Morado")
val VIEWS = linkedMapOf("full" to "Completa", "brief" to "Breve", "thumbs" to "Miniaturas", "grid" to "Cuadrícula")
/** id, nombre y familia CSS. */
val FONTS = listOf(Triple("book", "La del libro", ""), Triple("literata", "Literata", "Literata"), Triple("atkinson", "Atkinson Hyperlegible", "Atkinson Hyperlegible"), Triple("dyslexic", "OpenDyslexic", "OpenDyslexic"), Triple("serif", "Serif del sistema", "serif"), Triple("sans", "Sans del sistema", "system-ui"), Triple("mono", "Monoespaciada", "monospace"))
val DEFAULTS = mapOf(
    "reading" to "{\"theme\":\"day\",\"dayTheme\":\"day\",\"nightTheme\":\"night\",\"font\":\"literata\",\"size\":19,\"weight\":400,\"line\":1.5,\"para\":0.6,\"indent\":1.2,\"margin\":7,\"align\":\"justify\",\"hyphens\":true,\"override\":true,\"flow\":\"paginated\",\"columns\":2,\"animate\":true,\"fxSpread\":\"auto\",\"crop\":false,\"split\":false,\"wideTurn\":false,\"wideSwap\":false,\"footer\":true,\"invertPages\":true,\"ttsRate\":1,\"ttsVoice\":\"\"}",
    "app" to "{\"mode\":\"system\",\"accent\":\"#075d76\",\"view\":\"full\",\"sort\":\"opened\",\"dictLang\":\"es\",\"transLang\":\"es\"}",
    "themes" to "{\"list\":[]}",
    "manga" to "{\"cats\":[],\"hidden\":[],\"pin\":null}",
)
internal val ICONS = mapOf(
    "menu" to "M4 6h16M4 12h16M4 18h16",
    "back" to "M20 12H5M11 5l-7 7 7 7",
    "close" to "M6 6l12 12M18 6L6 18",
    "search" to "M10.5 4a6.5 6.5 0 1 0 0 13 6.5 6.5 0 0 0 0 -13zM15.5 15.5L21 21",
    "more" to "M12 5.5v.01M12 12v.01M12 18.5v.01",
    "add" to "M12 5v14M5 12h14",
    "star" to "M12 3.5l2.6 5.5 6 .8-4.400 4.200 1.100 6L12 17l-5.300 3 1.100-6L3.400 9.800l6-.8z",
    "clock" to "M12 3.500a8.500 8.500 0 1 0 0 17 8.500 8.500 0 0 0 0 -17zM12 7.500V12l3 2",
    "check" to "M4.500 12.500l5 5L19.500 7",
    "book" to "M12 6.500C10 5 7 4.500 3.500 4.500v13.500c3.500 0 6.500.5 8.500 2 2-1.500 5-2 8.500-2V4.500C17 4.500 14 5 12 6.500zM12 6.500V20",
    "books" to "M5 4h4v16H5zM9 4h4v16H9zM14 5.500l3.800-1 4 15-3.800 1z",
    "user" to "M12 4a4 4 0 1 0 0 8 4 4 0 0 0 0 -8zM4.500 20.500c.5-4 3.500-6 7.500-6s7 2 7.500 6",
    "lock" to "M6 11h12v9H6zM8.500 11V8a3.500 3.500 0 0 1 7 0v3",
    "layers" to "M12 3.500l9 5-9 5-9-5zM3 13l9 5 9-5",
    "folder" to "M3 6h6l2 2.500h10V19H3z",
    "file" to "M6 3h8l4.500 4.500V21H6zM14 3v5h4.500",
    "quote" to "M5 17c2.500-1 4-3 4-6V7H4v5h3M15 17c2.500-1 4-3 4-6V7h-5v5h3",
    "dict" to "M5 4h13v16H6.500A1.500 1.500 0 0 1 5 18.500zM5 18.500A1.500 1.500 0 0 1 6.500 17H18M9 12.500l2.500-5.500 2.500 5.500M9.800 11h3.400",
    "trash" to "M4 6.500h16M9 6.500V4h6v2.500M6 6.500l1 14h10l1-14M10 10.500v6M14 10.500v6",
    "sync" to "M20 11a8 8 0 0 0 -14.500 -3.500L3.500 10M3.500 5v5h5M4 13a8 8 0 0 0 14.500 3.500l2-2.500M20.500 19v-5h-5",
    "cloudok" to "M7 18.500a4 4 0 0 1 -.5 -8 6 6 0 0 1 11.500 1.200 3.500 3.500 0 0 1 -.5 6.800zM9.300 13.500l2.200 2.200 3.700-3.900",
    "cloudup" to "M7 18.500a4 4 0 0 1 -.5 -8 6 6 0 0 1 11.500 1.200 3.500 3.500 0 0 1 -.5 6.800zM12 16.500v-5M9.800 13.500l2.200-2.200 2.200 2.200",
    "device" to "M7 3h10v18H7zM11 18h2",
    "cloud" to "M7 18.500a4 4 0 0 1 -.5 -8 6 6 0 0 1 11.500 1.200 3.500 3.500 0 0 1 -.5 6.800zM12 11v5M9.800 14l2.200 2.200 2.200-2.200",
    "gear" to "M12 8.500a3.500 3.500 0 1 0 0 7 3.500 3.500 0 0 0 0 -7zM12 2.500v3M12 18.500v3M2.500 12h3M18.500 12h3M5.300 5.300l2.100 2.100M16.600 16.600l2.100 2.100M18.700 5.300l-2.100 2.100M7.400 16.600l-2.100 2.100",
    "list" to "M4 5h4v5H4zM4 14h4v5H4zM11 7.500h9M11 16.500h9",
    "grid" to "M4 4h7v7H4zM13 4h7v7h-7zM4 13h7v7H4zM13 13h7v7h-7z",
    "sort" to "M7 5v14M3.500 15.500L7 19l3.500-3.500M13 6h8M13 12h6M13 18h4",
    "mark" to "M6.500 3.500h11V21L12 16.500 6.500 21z",
    "text" to "M3 19L8.500 5 14 19M5 14.500h7M14.500 19l3.200-8 3.300 8M15.500 16.500h4.500",
    "toc" to "M8.500 6H20M8.500 12H20M8.500 18H20M4 6v.01M4 12v.01M4 18v.01",
    "copy" to "M8 8h12v12H8zM16 8V4H4v12h4",
    "note" to "M4 4h16v11l-5 5H4zM15 20v-5h5M8 9h8M8 13h4",
    "underline" to "M7 4v7a5 5 0 0 0 10 0V4M5 20h14",
    "up" to "M5 15l7-7 7 7",
    "down" to "M5 9l7 7 7-7",
    "prev" to "M15 5l-7 7 7 7",
    "next" to "M9 5l7 7-7 7",
    "edit" to "M4 20l1-4.500L16 4.500 19.500 8 8.500 19z",
    "save" to "M12 4v11M7.500 11L12 15.500 16.500 11M4 19.500h16",
    "play" to "M8 5l11 7-11 7z",
    "pause" to "M8 5v14M16 5v14",
    "sound" to "M4 9.500v5h4l5 4v-13l-5 4zM16.500 9a4 4 0 0 1 0 6M19 6.500a8 8 0 0 1 0 11",
    "sun" to "M12 8a4 4 0 1 0 0 8 4 4 0 0 0 0 -8zM12 2.500v2.500M12 19v2.500M2.500 12H5M19 12h2.500M5.300 5.300L7 7M17 17l1.700 1.700M18.700 5.300L17 7M7 17l-1.700 1.700",
    "undo" to "M4 9h11a5 5 0 0 1 0 10H8M4 9l4.500-4.500M4 9l4.500 4.500",
    "history" to "M4 12a8.200 8.200 0 1 0 2.600 -6L4 8.300M4 4v4.300h4.300M12 7.500V12l3.200 2",
    "mask" to "M3 11.500h18M6.500 11.500L8 5l4 1.500L16 5l1.500 6.500M7.300 14a2.700 2.700 0 1 0 0 5.400 2.700 2.700 0 0 0 0 -5.400zM16.700 14a2.700 2.700 0 1 0 0 5.400 2.700 2.700 0 0 0 0 -5.400zM10 16.200c1.300-.8 2.700-.8 4 0",
    "chart" to "M4 20.500h16M6.500 17v-5M11 17V5M15.500 17V9M20 17v-3",
    "dice" to "M5 5h14v14H5zM9 9v.01M15 9v.01M12 12v.01M9 15v.01M15 15v.01",
    "disk" to "M4 6c0-3 16-3 16 0v12c0 3-16 3-16 0zM4 6c0 3 16 3 16 0M4 12c0 3 16 3 16 0",
    "turn" to "M7 3h7a2 2 0 0 1 2 2v5M4 8v11a2 2 0 0 0 2 2h7M20 12v7a2 2 0 0 1 -2 2h-1M13 7l3 3 3-3M10 14l-3-3-3 3",
    "pages" to "M12 5v15M12 5c-2-1.5-5-2-9-2v15c4 0 7 .5 9 2 2-1.5 5-2 9-2V3c-4 0-7 .5-9 2z",
    "turnlock" to "M4 9V5a2 2 0 0 1 2 -2h7a2 2 0 0 1 2 2v3M4 9v10a2 2 0 0 0 2 2h4M13 14h8v7h-8zM15 14v-1.5a2 2 0 0 1 4 0V14",
    "palette" to "M12 3.500a8.500 8.500 0 1 0 0 17c1.500 0 2-1 1.500-2-.7-1.500.3-3 2-3H18a2.500 2.500 0 0 0 2.500 -2.500c0-5-3.500-9.500-8.500-9.500zM8 11v.01M11 7.500v.01M15.500 8.500v.01",
)
