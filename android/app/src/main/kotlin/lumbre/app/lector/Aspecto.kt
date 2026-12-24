package lumbre.app.lector

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import lumbre.app.ui.*
import lumbre.nucleo.*
import java.util.Locale
import java.util.UUID

// Hoja «Aspecto»: temas, tipografía y página (app/js/reader/appearance.js). También se usa en Ajustes.

fun Lector.appearance() = s.sheet("Aspecto") {
    s.prefs.version.intValue; Column(Modifier.padding(horizontal = 18.dp)) {
        var v by remember { mutableFloatStateOf(s.prefs.localNum("brightness", -1.0).toFloat()) }
        Row(verticalAlignment = Alignment.CenterVertically) { Text("Brillo"); Slider(if (v < 0) .5f else v, { v = it; setBrightness(activity, s, it) }, Modifier.weight(1f).padding(horizontal = 14.dp).semantics { contentDescription = "Brillo" }, valueRange = .01f..1f); if (v >= 0) TextButton({ v = -1f; setBrightness(activity, s, -1f) }) { Text("Automático") } }
        ReadingControls(s, fixed = motor.fixed, all = false)
    }
}

@Composable
fun ReadingControls(s: Estado, fixed: Boolean = false, all: Boolean = false) {
    s.prefs.version.intValue; val p = s.prefs.of("reading"); fun set(k: String, v: JsonElement) = s.prefs.save("reading", k to v)
    ThemeGrid(s)
    if (!fixed || all) {
        val fonts = FONTS.map { it.first to it.second } + s.db.fonts().keys.map { val n = it.replace(Regex("[\"\\\\]"), ""); "user:$n" to n }
        Select(s, "Fuente", fonts, p.str("font") ?: "") { set("font", j(it)) }
        Step(p, "Tamaño", "size", 10, 48, 1.0, { "${it.toInt()} px" }, ::set); Step(p, "Grosor", "weight", 300, 800, 100.0, { "${it.toInt()}" }, ::set)
        Step(p, "Interlineado", "line", 1, 2.6, .1, ::one, ::set); Step(p, "Espacio entre párrafos", "para", 0, 2, .2, ::one, ::set); Step(p, "Sangría", "indent", 0, 3, .3, ::one, ::set); Step(p, "Márgenes", "margin", 1, 20, 1.0, { "${it.toInt()} %" }, ::set)
        Labeled("Alineación") { Segment(listOf("justify" to "Justificada", "start" to "Izquierda"), p.str("align")) { set("align", j(it)) } }
        Labeled("Paso de página") { Segment(listOf("paginated" to "Horizontal", "scrolled" to "Vertical"), p.str("flow")) { set("flow", j(it)) } }
        Labeled("Columnas en horizontal") { Segment(listOf(1L to "Una", 2L to "Dos"), p.long("columns")) { set("columns", j(it)) } }
        Toggle("Separar palabras con guion", p.yes("hyphens")) { set("hyphens", j(it)) }
        Toggle("Usar mi espaciado en vez del diseño del libro", p.yes("override")) { set("override", j(it)) }
    }
    if (fixed || all) {
        Labeled("Páginas en horizontal") { Segment(listOf("none" to "Una", "auto" to "Dos"), p.str("fxSpread")) { set("fxSpread", j(it)) } }
        Labeled("Páginas dobles") { Segment(listOf("" to "Enteras", "split" to "Partidas", "turn" to "Giradas"), if (p.yes("split")) "split" else if (p.yes("wideTurn")) "turn" else "") { s.prefs.save("reading", "split" to j(it == "split"), "wideTurn" to j(it == "turn")) } }
        if (p.yes("split")) Toggle("Las mitades salen al revés", p.yes("wideSwap")) { set("wideSwap", j(it)) }
        if (p.yes("wideTurn")) Small("Con la pantalla en vertical, la doble se gira para llenarla. En los PDF no se gira.")
        Toggle("Recortar márgenes en PDF", p.yes("crop")) { set("crop", j(it)) }
        Toggle("Aplicar el tema a PDF y DJVU", p.yes("invertPages")) { set("invertPages", j(it)) }
    }
    Toggle("Animar el paso de página", p.yes("animate")) { set("animate", j(it)) }
    Toggle("Mostrar progreso al pie", p.yes("footer")) { set("footer", j(it)) }
}
private fun one(x: Double) = String.format(Locale("es"), "%.1f", x)
@Composable
private fun Step(p: JsonObject, text: String, k: String, min: Number, max: Number, step: Double, fmt: (Double) -> String, set: (String, JsonElement) -> Unit) = Labeled(text) {
    val v = p.num(k) ?: 0.0
    // redondeado, para que sumar 0,1 varias veces no acabe en 1,7000000000000002
    fun go(d: Int) { val n = (Math.round((v + d * step) * 100) / 100.0).coerceIn(min.toDouble(), max.toDouble()); set(k, if (n % 1.0 == 0.0) j(n.toLong()) else j(n)) }
    Row(verticalAlignment = Alignment.CenterVertically) { FilledTonalIconButton({ go(-1) }, enabled = v > min.toDouble(), modifier = Modifier.semantics { contentDescription = "Menos: $text" }) { Text("−", fontSize = 20.sp) }; Text(fmt(v), Modifier.widthIn(min = 62.dp), textAlign = androidx.compose.ui.text.style.TextAlign.Center); FilledTonalIconButton({ go(1) }, enabled = v < max.toDouble(), modifier = Modifier.semantics { contentDescription = "Más: $text" }) { Text("+", fontSize = 20.sp) } }
}

@Composable
private fun ThemeGrid(s: Estado) {
    val now = themeOf(s.prefs); val own = ownThemes(s.prefs)
    @Composable fun tile(bg: Color, fg: Color, name: String, on: Boolean, long: (() -> Unit)?, f: () -> Unit) = Column(Modifier.size(96.dp, 62.dp).clip(MaterialTheme.shapes.small).background(bg).border(if (on) 3.dp else 1.dp, if (on) pal.amber else pal.line, MaterialTheme.shapes.small).combinedClickable(onLongClick = long, onClick = f).semantics { selected = on }.padding(8.dp, 6.dp), Arrangement.SpaceBetween) { Text("Aa", color = fg, fontSize = 17.sp); Text(name, color = fg, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }
    @OptIn(ExperimentalLayoutApi::class)
    FlowRow(Modifier.padding(vertical = 8.dp), Arrangement.spacedBy(8.dp), Arrangement.spacedBy(8.dp)) {
        for (t in allThemes(s.prefs)) tile(color(t.bg), color(t.fg), t.name, t.id == now.id, if (t in own) { { s.themeEditor(t) } } else null) { setTheme(s.prefs, t) }
        tile(pal.card, pal.fg, "Crear tema", false, null) { s.themeEditor(null) }; if (now in own) tile(pal.card, pal.fg, "Editar este tema", false, null) { s.themeEditor(now) }
    }
}
private fun Estado.themeEditor(old: ReadTheme?) {
    var t by mutableStateOf(old ?: themeOf(prefs).copy(id = "u-${UUID.randomUUID().toString().take(8)}", name = "Mi tema")); val list = { prefs.of("themes").objs("list").filter { it.id != t.id } }
    sheet(if (old == null) "Nuevo tema" else "Editar tema", actions = { close ->
        if (old != null) Line("Eliminar") { task { if (confirm("Eliminar tema", "Se eliminará «${t.name}».", "Eliminar", true)) { prefs.save("themes", "list" to JsonArray(list())); if (prefs.of("reading").str("theme") == t.id) setTheme(prefs, THEMES[0]); close() } } }
        Main("Guardar tema") { val n = t.copy(name = t.name.trim().ifEmpty { "Mi tema" }, ink = t.ink ?: "#8fa9c0"); prefs.save("themes", "list" to JsonArray(list() + JsonObject(mapOf("id" to j(n.id), "name" to j(n.name), "bg" to j(n.bg), "fg" to j(n.fg), "link" to j(n.link), "pattern" to j(n.pattern), "ink" to j(n.ink))))); setTheme(prefs, n); close() }
    }) { Column(Modifier.padding(horizontal = 18.dp), Arrangement.spacedBy(8.dp)) {
        Column(Modifier.fillMaxWidth().background(color(t.bg)).border(1.dp, pal.line).padding(20.dp)) { Text("En un lugar de la Mancha, de cuyo nombre no quiero acordarme.", color = color(t.fg), fontSize = 17.sp); Text("Enlace", color = color(t.link), textDecoration = TextDecoration.Underline) }
        OutlinedTextField(t.name, { t = t.copy(name = it) }, Modifier.fillMaxWidth(), label = { Text("Nombre del tema") }, singleLine = true)
        Tint("Fondo", t.bg) { t = t.copy(bg = it) }; Tint("Texto", t.fg) { t = t.copy(fg = it) }; Tint("Enlaces", t.link) { t = t.copy(link = it) }
        Segment(PATTERNS.toList(), t.pattern) { t = t.copy(pattern = it) }; if (t.pattern != "none") Tint("Color de la trama", t.ink ?: "#8fa9c0") { t = t.copy(ink = it) }
    } }
}
/** Elige un color por tono, viveza y luz. */
@Composable
private fun Tint(name: String, hex: String, set: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    // se guarda aparte: un gris no tiene tono y al pasar por él se perdería
    val hsv = remember { FloatArray(3).also { android.graphics.Color.colorToHSV(android.graphics.Color.parseColor(hex), it) }.toList().toMutableStateList() }
    Labeled(name) { Box(Modifier.size(52.dp, 34.dp).clip(MaterialTheme.shapes.small).background(color(hex)).border(1.dp, pal.mut, MaterialTheme.shapes.small).combinedClickable { open = !open }.semantics { contentDescription = "$name: $hex" }) }
    if (open) listOf("Tono" to 360f, "Viveza" to 1f, "Luz" to 1f).forEachIndexed { i, (n, max) -> Row(verticalAlignment = Alignment.CenterVertically) { Small(n, Modifier.width(54.dp)); Slider(hsv[i], { hsv[i] = it; set("#%06x".format(android.graphics.Color.HSVToColor(hsv.toFloatArray()) and 0xFFFFFF)) }, Modifier.semantics { contentDescription = "$name: $n" }, valueRange = 0f..max) } }
}

@Composable
fun VoicePicker(s: Estado) {
    val v = s.prefs.of("reading").str("ttsVoice") ?: ""
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) { Text("Voz para leer en alto", Modifier.weight(1f)); TextButton({ s.task {
        // la voz solo se enciende al pedir la lista: tenerla lista «por si acaso» gasta memoria
        val h = Habla.start(s.app); val list = try { h.voices() } finally { h.close() }
        s.menu("Voz para leer en alto", listOf(Option("check".takeIf { v.isEmpty() }, "Automática") { s.prefs.save("reading", "ttsVoice" to j("")) }) + list.map { x -> Option("check".takeIf { x.name == v }, "${x.locale.getDisplayName(Locale("es"))} · ${x.name}") { s.prefs.save("reading", "ttsVoice" to j(x.name)) } })
    } }) { Text(if (v.isEmpty()) "Automática" else v, maxLines = 1) } }
}
