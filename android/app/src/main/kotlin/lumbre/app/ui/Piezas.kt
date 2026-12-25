package lumbre.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CompletableDeferred
import java.text.DateFormat
import java.util.Date
import java.util.Locale

// ---- Colores e iconos ----

fun color(hex: String?): Color = runCatching { Color(android.graphics.Color.parseColor(hex)) }.getOrDefault(Color.Gray)
/** Los colores de app/css/app.css. */
@Immutable class Palette(val bar: Color, val bg: Color, val card: Color, val fg: Color, val mut: Color, val line: Color, val amber: Color, val acc: Color, val bad: Color, val dark: Boolean)
fun palette(mode: String, system: Boolean, bar: Color): Palette = when {
    mode == "oled" -> Palette(bar, Color.Black, Color(0xFF0B0C0D), Color(0xFFDFE2E4), Color(0xFF8D979E), Color(0xFF22272A), Color(0xFFF0A445), Color(0xFF86BDD0), Color(0xFFFF8A80), true)
    mode == "dark" || mode == "system" && system -> Palette(bar, Color(0xFF0B1C23), Color(0xFF12282F), Color(0xFFE6EDEF), Color(0xFF95AAB2), Color(0xFF21404A), Color(0xFFF0A445), Color(0xFF86BDD0), Color(0xFFFF8A80), true)
    else -> Palette(bar, Color(0xFFEEF0F1), Color.White, Color(0xFF20262A), Color(0xFF65707A), Color(0xFFDFE3E6), Color(0xFFC8720C), bar, Color(0xFFB3261E), false)
}
val LocalPalette = staticCompositionLocalOf { palette("light", false, Color.Black) }
val pal: Palette @Composable @ReadOnlyComposable get() = LocalPalette.current

private val made = HashMap<String, ImageVector>()
fun iconOf(name: String, fill: Boolean = false): ImageVector = made.getOrPut("$name$fill") {
    ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).addPath(PathParser().parsePathString(if (name.startsWith("s:")) SYMBOLS.getValue(name.drop(2)).path else ICONS.getValue(name)).toNodes(), stroke = SolidColor(Color.Black), strokeLineWidth = 1.7f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round, fill = if (fill) SolidColor(Color.Black) else null).build()
}
@Composable fun Ico(name: String, modifier: Modifier = Modifier, tint: Color = LocalContentColor.current, fill: Boolean = false) = Icon(iconOf(name, fill), null, modifier, tint)
@Composable fun IconBtn(name: String, label: String, on: Boolean = false, tint: Color = LocalContentColor.current, fill: Boolean = false, onClick: () -> Unit) =
    IconButton(onClick, Modifier.semantics { contentDescription = label }) { Ico(name, tint = if (on) pal.amber else tint, fill = fill) }

// ---- Textos ----

fun size(n: Long): String = if (n < 1_000_000) "${maxOf(1, n / 1000)} KB" else if (n < 1_000_000_000) String.format(Locale("es"), "%.1f MB", n / 1e6) else String.format(Locale("es"), "%.2f GB", n / 1e9)
fun pct(p: Float): String = "${(p * 100).toInt()} %"
fun date(t: Long): String = DateFormat.getDateInstance(DateFormat.MEDIUM, Locale("es")).format(Date(t))
@Composable fun Small(text: String, modifier: Modifier = Modifier, color: Color = pal.mut, lines: Int = Int.MAX_VALUE) = Text(text, modifier, color, fontSize = 13.sp, maxLines = lines, overflow = TextOverflow.Ellipsis, lineHeight = 18.sp)

// ---- Botones y controles ----

@Composable fun Main(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, danger: Boolean = false, onClick: () -> Unit) =
    Button(onClick, modifier, enabled, shape = MaterialTheme.shapes.small, colors = ButtonDefaults.buttonColors(if (danger) Color(0xFFB3261E) else pal.bar, Color.White)) { Text(text) }
@Composable fun Line(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) = OutlinedButton(onClick, modifier, enabled, shape = MaterialTheme.shapes.small) { Text(text) }
@Composable fun Chip(text: String, on: Boolean = false, icon: String? = null, onClick: () -> Unit) =
    FilterChip(on, onClick, { Text(text) }, leadingIcon = icon?.let { { Ico(it, Modifier.size(18.dp)) } }, colors = FilterChipDefaults.filterChipColors(selectedContainerColor = pal.bar, selectedLabelColor = Color.White, selectedLeadingIconColor = Color.White))
@Composable fun Toggle(text: String, on: Boolean, modifier: Modifier = Modifier, onChange: (Boolean) -> Unit) =
    Row(modifier.fillMaxWidth().clickable(role = Role.Switch) { onChange(!on) }.padding(vertical = 6.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) { Text(text, Modifier.weight(1f)); Switch(on, null) }
@Composable fun Labeled(text: String, content: @Composable () -> Unit) = Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) { Text(text, Modifier.weight(1f)); content() }
/** Una lista larga de opciones: se abre como menú. */
@Composable fun Select(s: Estado, text: String, options: List<Pair<String, String>>, value: String, onPick: (String) -> Unit) =
    Row(Modifier.fillMaxWidth().clickable { s.menu(text, options.map { (id, n) -> Option("check".takeIf { id == value }, n) { onPick(id) } }) }.padding(vertical = 12.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Text(text, Modifier.weight(1f)); Text(options.firstOrNull { it.first == value }?.second ?: value, color = pal.acc, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 200.dp)); Ico("down", Modifier.size(18.dp), pal.mut)
    }
@Composable fun <T> Segment(options: List<Pair<T, String>>, value: T, onPick: (T) -> Unit) = SingleChoiceSegmentedButtonRow {
    options.forEachIndexed { i, (id, n) -> SegmentedButton(id == value, { onPick(id) }, SegmentedButtonDefaults.itemShape(i, options.size), icon = {}, contentPadding = PaddingValues(horizontal = 8.dp)) { Text(n, fontSize = 13.sp, maxLines = 1) } }
}
@Composable fun Dots(colors: List<String>, value: String, onPick: (String) -> Unit) = Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
    for (c in colors) Box(Modifier.size(34.dp).clip(CircleShape).background(if (c == value) pal.fg else Color.Transparent).padding(3.dp).clip(CircleShape).background(color(c)).clickable(role = Role.RadioButton) { onPick(c) }.semantics { contentDescription = "Color ${COLOR_NAMES.entries.firstOrNull { COLORS[it.key] == c }?.value ?: c}" })
}
@Composable fun Section(title: String, content: @Composable ColumnScope.() -> Unit) = Column(Modifier.fillMaxWidth().padding(16.dp, 10.dp), Arrangement.spacedBy(4.dp)) {
    Text(title, Modifier.padding(bottom = 4.dp).semantics { heading() }, pal.acc, fontWeight = FontWeight.SemiBold); content(); HorizontalDivider(Modifier.padding(top = 12.dp), color = pal.line)
}
@Composable fun Empty(icon: String, title: String, text: String, modifier: Modifier = Modifier, button: (@Composable () -> Unit)? = null) =
    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp, 80.dp), Arrangement.spacedBy(14.dp), Alignment.CenterHorizontally) {
        Ico(icon, Modifier.size(60.dp), pal.mut); Text(title, fontSize = 19.sp, fontWeight = FontWeight.SemiBold); Text(text, Modifier.widthIn(max = 460.dp), pal.mut, textAlign = TextAlign.Center); button?.invoke()
    }
@Composable fun Bar(value: Float, modifier: Modifier = Modifier, height: Dp = 3.dp) = Box(modifier.fillMaxWidth().height(height).clip(CircleShape).background(pal.line)) { Box(Modifier.fillMaxWidth(value.coerceIn(0f, 1f)).fillMaxHeight().background(pal.amber)) }

// ---- Hojas, menús y preguntas: se apilan en Estado y «atrás» cierra la última ----

class Option(val icon: String?, val text: String, val on: Boolean = false, val act: () -> Unit)
class Sheet(val title: String, val dialog: Boolean, val onClose: () -> Unit, val actions: (@Composable RowScope.(close: () -> Unit) -> Unit)?, /** El contenido trae su propia lista: no se envuelve en otra que se desliza. */ val lazy: Boolean = false, val body: @Composable (close: () -> Unit) -> Unit)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Sheets(s: Estado) {
    for (x in s.sheets) key(x) {
        val close = { s.close(x) }
        if (x.dialog) AlertDialog(close, title = { Text(x.title, fontSize = 20.sp) }, text = { Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(10.dp)) { x.body(close) } },
            confirmButton = { Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { x.actions?.invoke(this, close) ?: TextButton(close) { Text("Cerrar") } } }, containerColor = pal.card)
        else ModalBottomSheet(close, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = x.actions != null) /* a media altura, sus botones quedarían fuera de la pantalla */, containerColor = pal.card, dragHandle = null) {
            Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 6.dp, top = 6.dp), verticalAlignment = Alignment.CenterVertically) { Text(x.title, Modifier.weight(1f).semantics { heading() }, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis); IconBtn("close", "Cerrar", onClick = close) }
            Column(Modifier.weight(1f, false).then(if (x.lazy) Modifier else Modifier.verticalScroll(rememberScrollState()).padding(bottom = 16.dp))) { x.body(close) }
            x.actions?.let { a -> Row(Modifier.fillMaxWidth().padding(16.dp, 8.dp), Arrangement.spacedBy(8.dp, Alignment.End)) { a(this, close) } }
        }
    }
}

fun Estado.menu(title: String, options: List<Option?>) = sheet(title) { close ->
    for (o in options.filterNotNull()) Row(Modifier.fillMaxWidth().clickable { close(); o.act() }.heightIn(min = 50.dp).padding(20.dp, 10.dp), Arrangement.spacedBy(18.dp), Alignment.CenterVertically) {
        if (o.icon != null) Ico(o.icon, tint = if (o.on) pal.amber else pal.mut) else Spacer(Modifier.size(24.dp))
        Text(o.text, Modifier.weight(1f), if (o.on) pal.amber else pal.fg)
        if (o.on) Ico("check", tint = pal.amber)
    }
}
suspend fun Estado.confirm(title: String, text: String, yes: String = "Aceptar", danger: Boolean = false, no: String = "Cancelar"): Boolean {
    val r = CompletableDeferred<Boolean>()
    sheet(title, dialog = true, onClose = { r.complete(false) }, actions = { close -> TextButton(close) { Text(no) }; Main(yes, danger = danger) { r.complete(true); close() } }) { Text(text) }
    return r.await()
}
/** Pide un texto; null si se cancela. `check` devuelve un mensaje de error si no vale. */
suspend fun Estado.prompt(title: String, value: String = "", yes: String = "Guardar", label: String? = null, text: String? = null, area: Boolean = false, pin: Boolean = false, extra: (@Composable (() -> Unit) -> Unit)? = null, check: suspend (String) -> String? = { null }): String? {
    val r = CompletableDeferred<String?>(); val v = mutableStateOf(value); val bad = mutableStateOf<String?>(null)
    sheet(title, dialog = true, onClose = { r.complete(null) }, actions = { close -> TextButton(close) { Text("Cancelar") }; Main(yes) { task { val t = v.value.trim(); bad.value = check(t); if (bad.value == null) { r.complete(t); close() } } } }) { close ->
        val focus = remember { FocusRequester() }
        text?.let { Small(it) }
        OutlinedTextField(v.value, { v.value = if (area) it else lumbre.nucleo.oneLine(it) }, Modifier.fillMaxWidth().focusRequester(focus), label = label?.let { { Text(it) } }, singleLine = !area, minLines = if (area) 4 else 1, isError = bad.value != null, supportingText = bad.value?.let { { Text(it) } },
            visualTransformation = if (pin) PasswordVisualTransformation() else VisualTransformation.None, keyboardOptions = if (pin) KeyboardOptions(keyboardType = KeyboardType.NumberPassword) else KeyboardOptions.Default)
        extra?.invoke(close)
        LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    }
    return r.await()
}
