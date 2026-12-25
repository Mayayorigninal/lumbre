package lumbre.app.lector

import android.app.Activity
import android.content.pm.ActivityInfo
import android.view.KeyEvent
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import lumbre.app.ui.*
import lumbre.nucleo.*
import kotlin.math.roundToInt

/** Pantalla de lectura. */
@Composable
fun Reader(s: Estado, open: Estado.Open) {
    val activity = LocalActivity.current!!; var l by remember { mutableStateOf<Lector?>(null) }
    var asking by remember { mutableStateOf(false) }; var bad by remember { mutableStateOf<Throwable?>(null) }; var turn by remember { mutableIntStateOf(0) }; var from by remember { mutableStateOf<Pair<Rec, String>?>(null) }
    LaunchedEffect(open, turn) {
        if (s.app.incognito && turn == 0) s.toast("Modo incógnito: no se guardará por dónde vas")
        val b = open.book ?: s.io { s.db.get("books", open.id)?.takeIf { !it.deleted } }; var f = s.io { s.db.file(open.id) }
        if (b != null && f == null && b.str("manga") != null && b.id !in s.remote) {
            val m = s.io { s.manga.lista.live(b.str("manga")!!) } ?: open.manga; val c = m?.objs("chapters")?.firstOrNull { it.str("url") == b.str("chapter") }
            if (m != null && c != null) {
                asking = true; from = m to c.str("url")!!; bad = null
                try {
                    s.io { s.manga.ready(m, c) }?.takeIf { it != b.id }?.let { s.open(it, open.at ?: b.str("cfi")); return@LaunchedEffect }
                    val h = s.manga.sheets(m, c); val n = h.count(again = turn > 0)
                    val pages = Enlinea(h, n, s.manga, s.scope, { p -> s.cover(b.id, p) }) { s.openWeb(m, c.str("url")) }
                    l = Lector(s, activity, b.with("dir" to (m["dir"] ?: j("rtl"))), null, open.at ?: b.str("cfi"), pages, open.book != null)
                } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { android.util.Log.w("Lumbre", "Capítulo", e); bad = e }
                asking = false; return@LaunchedEffect
            }
        }
        // si está en la nube, se descarga y se abre
        if (b != null && f == null && s.nube.ready) try { if (s.io { s.nube.fetch(b) }) f = s.io { s.db.file(open.id) } } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { s.leave(); s.toast("No se pudo descargar: ${e.message}", true); return@LaunchedEffect }
        if (b == null || f == null) { s.leave(); if (b != null) s.away(b); return@LaunchedEffect }
        try { l = Lector(s, activity, b, f, open.at ?: b.str("cfi")) } catch (e: Exception) { android.util.Log.e("Lumbre", "Libro", e); s.leave(); s.toast("No se pudo abrir el libro: ${e.message}", true) }
    }
    val t = themeOf(s.prefs)
    BackHandler { s.leave() }
    Box(Modifier.fillMaxSize().background(color(t.bg))) { l?.let { Page(it, activity) } ?: bad?.let { e -> Box(Modifier.fillMaxSize().safeDrawingPadding()) { CompositionLocalProvider(LocalContentColor provides color(t.fg)) { Empty("cloud", "No se pudo abrir el capítulo", remember(e) { s.manga.why(e) }) { Column(Modifier.width(IntrinsicSize.Max), Arrangement.spacedBy(8.dp)) {
        Main("Reintentar", Modifier.fillMaxWidth()) { bad = null; turn++ }; from?.let { (m, c) -> Line("Abrir la web", Modifier.fillMaxWidth()) { s.openWeb(m, c) { bad = null; turn++ } } }; TextButton({ s.leave() }, Modifier.fillMaxWidth()) { Text("Volver", color = color(t.fg)) }
    } } } } } ?: Column(Modifier.align(Alignment.Center), Arrangement.spacedBy(14.dp), Alignment.CenterHorizontally) { CircularProgressIndicator(color = color(t.fg)); if (asking) Text("Preguntando a la fuente…", color = color(t.fg)) } }
    DisposableEffect(open) { onDispose { l?.let { x -> x.tick(false); x.s.scope.launch(start = CoroutineStart.UNDISPATCHED) { x.persist() }; if (x.loose) open.manga?.let { m -> m.objs("chapters").firstOrNull { it.str("url") == x.book.str("chapter") }?.let { c -> s.app.scope.launch { s.manga.sheets(m, c).drop() } } }; if (x.book.str("manga") != null && x.loc?.last == true && !s.app.incognito) s.manga.aniSync(3000); x.close() } } }
    // con el final a la vista, se empieza a traer el capítulo siguiente
    l?.takeIf { it.book.str("manga") != null }?.let { x -> LaunchedEffect(x) { snapshotFlow { x.loc?.let { it.index >= it.total - 5 } == true }.first { it }; val m = s.io { s.manga.lista.live(x.book.str("manga")!!) }; if (m != null) s.manga.ahead(m, x.book.str("chapter")) } }
}

/** Trama del tema, alineada con la del libro. */
private fun Modifier.paper(t: ReadTheme, at: () -> Offset) = drawBehind {
    val ink = color(t.ink ?: if (t.dark) "#30ffffff" else "#25000000"); val o = at(); val one = 1.dp.toPx()
    fun lines(step: Float, down: Boolean) { var k = (if (down) o.y else o.x) % step; val end = if (down) size.height else size.width; while (k < end) { if (down) drawRect(ink, Offset(0f, k), androidx.compose.ui.geometry.Size(size.width, one)) else drawRect(ink, Offset(k, 0f), androidx.compose.ui.geometry.Size(one, size.height)); k += step } }
    when (t.pattern) {
        "grid" -> { lines(24.dp.toPx(), true); lines(24.dp.toPx(), false) }
        "lines" -> lines(30.dp.toPx(), true)
        "dots" -> { val k = 22.dp.toPx(); val p = ArrayList<Offset>(); var y = o.y % k + k / 2; while (y < size.height) { var x = o.x % k + k / 2; while (x < size.width) { p += Offset(x, y); x += k }; y += k }; drawPoints(p, androidx.compose.ui.graphics.PointMode.Points, ink, 2.8.dp.toPx(), androidx.compose.ui.graphics.StrokeCap.Round) }
    }
}

@Composable
private fun Page(l: Lector, activity: Activity) {
    val s = l.s; s.prefs.version.intValue; val p = s.prefs.of("reading"); val t = themeOf(s.prefs); val fg = color(t.fg)
    // citas: las de otro dispositivo o las que se editan en un panel llegan por aquí
    val notes by s.db.notes.collectAsState()
    LaunchedEffect(notes) { l.setNotes(s.io { s.db.notesOf(l.book.id) }) }
    LaunchedEffect(Unit) { snapshotFlow { s.prefs.version.intValue; s.prefs.of("reading") to s.prefs.of("themes")["list"] }.drop(1).collectLatest { kotlinx.coroutines.delay(60); if (!l.loading) l.motor.restyle() } }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { l.tick(false); s.task { l.persist() } }; LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { l.tick() }
    Turning(activity, s)
    Immersive(activity, l.ui || l.panel != null || s.sheets.isNotEmpty(), t, s)
    DisposableEffect(l) {
        s.onKey = { k -> when (k) {
            KeyEvent.KEYCODE_VOLUME_DOWN -> s.prefs.local("volumeKeys") && !l.voice.open && run { l.motor.next(); true }
            KeyEvent.KEYCODE_VOLUME_UP -> s.prefs.local("volumeKeys") && !l.voice.open && run { l.motor.prev(); true }
            KeyEvent.KEYCODE_PAGE_DOWN, KeyEvent.KEYCODE_SPACE -> { l.motor.next(); true }
            KeyEvent.KEYCODE_PAGE_UP -> { l.motor.prev(); true }
            KeyEvent.KEYCODE_DPAD_LEFT -> { l.motor.left(); true }
            KeyEvent.KEYCODE_DPAD_RIGHT -> { l.motor.right(); true }
            else -> false
        } }
        onDispose { s.onKey = null }
    }
    l.error?.let { m -> Box(Modifier.fillMaxSize().safeDrawingPadding()) { CompositionLocalProvider(LocalContentColor provides fg) { Empty("file", "No se pudo abrir el libro", m) { Main("Volver a la biblioteca") { s.leave() } } } }; return }
    var corner by remember { mutableStateOf(Offset.Zero) }
    Box(Modifier.fillMaxSize().paper(t) { corner }.brightness(l, activity)) {
        val foot = p.yes("footer")
        Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.displayCutout).padding(bottom = if (foot) 24.dp else 0.dp).onGloballyPositioned { corner = it.positionInWindow(); l.origin = corner }) {
            l.motor.Content(Modifier.fillMaxSize())
            l.sel?.takeIf { l.panel == null }?.let { SelectionBar(l, it) }
        }
        if (l.loading) CircularProgressIndicator(Modifier.align(Alignment.Center), fg)
        if (foot && !l.loading) Row(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(24.dp).padding(horizontal = 18.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
            Text(l.loc?.chapter ?: "", Modifier.weight(1f), fg.copy(alpha = .72f), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis); Text(l.place(), color = fg.copy(alpha = .72f), fontSize = 12.sp)
        }
        l.markHere()?.let { androidx.compose.foundation.Canvas(Modifier.align(Alignment.TopEnd).padding(end = 16.dp).size(22.dp, 38.dp).semantics { contentDescription = "Señalador" }) { drawPath(Path().apply { moveTo(0f, 0f); lineTo(size.width, 0f); lineTo(size.width, size.height); lineTo(size.width / 2, size.height * .76f); lineTo(0f, size.height); close() }, Color(0xFFF0A445)) } }
        if (l.ui) Bars(l)
        Column(Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = if (l.ui) 150.dp else 30.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            if (l.voice.open) VoiceBar(l); if (l.hits.isNotEmpty() && l.panel == null) HitBar(l)
            SnackbarHost(s.snack)
        }
        l.panel?.let { when (it) { "search" -> SearchPanel(l); "strips" -> StripsPanel(l); else -> ContentsPanel(l, it) } }
    }
}
/** Dónde se está, para el pie y la barra. */
private fun Lector.place(): String { val x = loc ?: return ""; return if (motor.fixed) "${x.index + 1}${x.half?.let { " (${it + 1}/2)" } ?: ""} de ${x.total}" else "${(x.fraction * 100).roundToInt()} %" }

/** Pantalla encendida, sin barras del sistema mientras se lee, y brillo propio. */
@Composable
private fun Immersive(a: Activity, bars: Boolean, t: ReadTheme, s: Estado) {
    DisposableEffect(Unit) {
        val w = a.window; val notch = android.os.Build.VERSION.SDK_INT >= 28; val old = if (notch) w.attributes.layoutInDisplayCutoutMode else 0; val bright = s.prefs.localNum("brightness", -1.0).toFloat()
        w.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); w.attributes = w.attributes.apply { if (notch) layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES; screenBrightness = bright }
        onDispose { w.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); w.attributes = w.attributes.apply { if (notch) layoutInDisplayCutoutMode = old; screenBrightness = -1f }; WindowCompat.getInsetsController(w, w.decorView).show(WindowInsetsCompat.Type.systemBars()) }
    }
    LaunchedEffect(bars, t) { WindowCompat.getInsetsController(a.window, a.window.decorView).run { systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE; if (bars) show(WindowInsetsCompat.Type.systemBars()) else hide(WindowInsetsCompat.Type.systemBars()) } }
}
fun setBrightness(a: Activity, s: Estado, v: Float) { a.window.attributes = a.window.attributes.apply { screenBrightness = v }; s.prefs.saveLocal("brightness" to j(v)) }
/** Deslizar por el borde izquierdo cambia el brillo. Va por delante del libro, que si no lo tomaría como un paso de página. */
private fun Modifier.brightness(l: Lector, a: Activity) = pointerInput(l) {
    awaitEachGesture {
        val d = awaitFirstDown(false, PointerEventPass.Initial); if (d.position.x > 24.dp.toPx() || l.ui || l.panel != null) return@awaitEachGesture
        val now = a.window.attributes.screenBrightness.takeIf { it >= 0 } ?: (android.provider.Settings.System.getInt(a.contentResolver, android.provider.Settings.System.SCREEN_BRIGHTNESS, 128) / 255f)
        var on = false; var v = now
        while (true) {
            val e = awaitPointerEvent(PointerEventPass.Initial); val c = e.changes.firstOrNull { it.id == d.id } ?: break; val dy = c.position.y - d.position.y
            if (!on && kotlin.math.abs(dy) > 12.dp.toPx() && kotlin.math.abs(dy) > 2 * kotlin.math.abs(c.position.x - d.position.x)) on = true
            if (on) { v = (now - dy / size.height * 1.2f).coerceIn(.01f, 1f); a.window.attributes = a.window.attributes.apply { screenBrightness = v }; c.consume() }
            if (!c.pressed) break
        }
        if (on) l.s.prefs.saveLocal("brightness" to j(v))
    }
}

@Composable
private fun BoxScope.Bars(l: Lector) = CompositionLocalProvider(LocalContentColor provides Color.White) {
    val s = l.s; val x = l.loc; s.prefs.version.intValue
    Row(Modifier.align(Alignment.TopCenter).fillMaxWidth().background(pal.bar).statusBarsPadding().windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal)).heightIn(min = 56.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        IconBtn("back", "Volver a la biblioteca") { s.leave() }
        if (s.app.incognito) Ico("mask", Modifier.padding(end = 8.dp).semantics { contentDescription = "Modo incógnito" }); Column(Modifier.weight(1f)) { Text(l.book.str("title") ?: "", fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis); Small(l.book.str("author") ?: "", color = Color.White.copy(alpha = .75f), lines = 1) }
        if (x?.back == true) IconBtn("undo", "Volver a la posición anterior") { l.motor.back() }
        if (!l.comic) IconBtn("search", "Buscar en el libro") { l.ui = false; l.panel = "search" }
        IconBtn("mark", "Poner o quitar señalador", fill = l.markHere() != null) { l.toggleMark() }
        IconBtn("more", "Más opciones") { s.menu(l.book.str("title") ?: "", listOf(Option("book", "Acerca del documento") { s.about(l.book.id) { at -> l.ui = false; at?.let(l.motor::goTo) } },
            if (l.motor.fixed) Option("palette", "Usar esta página como carátula") { s.task { val b = l.motor.cover() ?: throw Exception("Espera a que se vea la página"); val m = l.book.str("manga"); s.wearCover(if (m == null) "books" else "mangas", m ?: l.book.id, b) } } else null,
            Option("check", "Marcar como leído") { s.task { s.io { s.lib.update(l.book.id, "done" to j(true), "todo" to j(false)) }; s.toast("Marcado como leído") } })) }
    }
    Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(pal.bar).navigationBarsPadding().padding(12.dp, 8.dp, 12.dp, 4.dp)) {
        Row(Modifier.padding(horizontal = 6.dp), Arrangement.spacedBy(12.dp)) {
            Text(x?.chapter?.ifEmpty { null } ?: l.book.str("author") ?: "", Modifier.weight(1f), fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(if (l.motor.fixed) "Página ${l.place()}" else l.place() + if ((x?.minutes ?: 0) > 0) " · ${x!!.minutes} min para acabar el capítulo" else "", fontSize = 13.sp)
        }
        var drag by remember { mutableStateOf<Float?>(null) }
        Slider(drag ?: (x?.fraction ?: 0.0).toFloat(), { drag = it }, Modifier.semantics { contentDescription = "Posición en el libro" }, onValueChangeFinished = { drag?.let { l.motor.fraction(it.toDouble()) }; drag = null }, colors = SliderDefaults.colors(pal.amber, pal.amber, inactiveTrackColor = Color.White.copy(alpha = .3f)))
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
            @Composable fun tool(icon: String, name: String, f: () -> Unit) = Column(Modifier.weight(1f).clip(MaterialTheme.shapes.small).clickable { l.ui = false; f() }.padding(vertical = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) { Ico(icon); Text(name, fontSize = 12.sp, maxLines = 1) }
            tool("toc", "Contenidos") { l.panel = if (l.comic && l.toc.isEmpty()) "pages" else "toc" }; tool("text", "Aspecto") { l.appearance() }; tool("sun", "Día/Noche") { dayNight(s.prefs) }
            val lock = s.prefs.localStr("turn") ?: "free"; val turn = { l.turnMenu() }
            if (l.comic) { tool("pages", "Sentido") { l.dirMenu() }; tool(if (lock == "free") "turn" else "turnlock", if (lock == "free") "Giro libre" else "Giro fijo", turn) }
            else { tool("sound", "Escuchar") { l.voice.start() }; tool("quote", "Citas") { l.panel = "quotes" }; tool(if (lock == "free") "turn" else "turnlock", if (lock == "free") "Giro libre" else "Giro fijo", turn) }
        }
    }
}
fun Lector.dirMenu() { val now = (motor as? MotorFijo)?.direction; s.menu("Sentido de lectura", listOf("rtl" to "De derecha a izquierda (manga)", "ltr" to "De izquierda a derecha", "strip" to "Tira vertical (webtoon)").map { (id, n) -> Option(null, n, id == now) { direct(id) } }) }
private val TURNS = listOf("free" to "Girar con la tableta", "tall" to "Siempre en vertical", "wide" to "Siempre en horizontal")
fun Lector.turnMenu() { val now = s.prefs.localStr("turn") ?: "free"; s.menu("Giro de la pantalla", TURNS.map { (id, n) -> Option(null, n, id == now) { s.prefs.saveLocal("turn" to j(id)) } }) }
/** Deja la pantalla como se haya elegido mientras se lee; al salir vuelve a girar libremente. */
@Composable
private fun Turning(a: Activity, s: Estado) {
    s.prefs.version.intValue; val how = s.prefs.localStr("turn") ?: "free"; val tall = androidx.compose.ui.platform.LocalConfiguration.current.orientation == android.content.res.Configuration.ORIENTATION_PORTRAIT
    // ya en su sitio se fija del todo: con SENSOR_ se daría la vuelta al tumbarse
    LaunchedEffect(how, tall) { a.requestedOrientation = when { how == "free" -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED; (how == "tall") == tall -> ActivityInfo.SCREEN_ORIENTATION_LOCKED; how == "tall" -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT; else -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE } }
    DisposableEffect(Unit) { onDispose { a.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED } }
}

@Composable
private fun Pill(content: @Composable RowScope.() -> Unit) = Surface(Modifier.padding(6.dp), CircleShape, pal.card, pal.fg, shadowElevation = 6.dp) { Row(Modifier.padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically, content = content) }
@Composable
private fun VoiceBar(l: Lector) = Pill {
    val v = l.voice; IconBtn("prev", "Frase anterior") { v.jump(-1) }; IconBtn(if (v.playing) "pause" else "play", "Pausar o seguir") { v.toggle() }; IconBtn("next", "Frase siguiente") { v.jump(1) }
    TextButton({ v.faster() }, Modifier.semantics { contentDescription = "Velocidad de lectura" }) { Text("${(l.s.prefs.of("reading").num("ttsRate") ?: 1.0).toString().removeSuffix(".0")}×") }; IconBtn("close", "Terminar") { v.stop() }
}
@Composable
private fun HitBar(l: Lector) = Pill {
    var at by remember(l.hits.firstOrNull()) { mutableIntStateOf(l.hits.indexOfFirst { it === l.hitAt }.coerceAtLeast(0)) }
    val go = { d: Int -> at = (at + d + l.hits.size) % l.hits.size; l.show(l.hits[at]) }
    IconBtn("list", "Ver resultados") { l.panel = "search" }; Text("${at + 1} / ${l.hits.size}"); IconBtn("prev", "Anterior") { go(-1) }; IconBtn("next", "Siguiente") { go(1) }; IconBtn("close", "Terminar búsqueda") { l.query = ""; l.search("") }
}

// ---- Selección (app/js/reader/selection.js) ----

@Composable
private fun SelectionBar(l: Lector, x: Sel) {
    var more by remember(x) { mutableStateOf(false) }; val s = l.s; val a = x.ann; val words = x.text.trim().split(Regex("\\s+")).size
    fun save(vararg p: Pair<String, kotlinx.serialization.json.JsonElement>) { if (l.lost()) return l.done(); s.task { l.quote(x, *p); l.done() } }
    Layout({
        Surface(shape = MaterialTheme.shapes.medium, color = pal.card, contentColor = pal.fg, shadowElevation = 8.dp) { Column(Modifier.widthIn(max = 400.dp).padding(6.dp)) {
            Row(Modifier.padding(6.dp), Arrangement.spacedBy(8.dp)) { for ((id, c) in COLORS) Box(Modifier.size(32.dp).clip(CircleShape).background(if (a?.str("color") == id) pal.fg else Color.Transparent).padding(3.dp).clip(CircleShape).background(color(c)).clickable { save("color" to j(id)) }.semantics { contentDescription = COLOR_NAMES[id] ?: id }) }
            @OptIn(ExperimentalLayoutApi::class)
            FlowRow {
                @Composable fun tool(icon: String, name: String, f: () -> Unit) = Column(Modifier.clip(MaterialTheme.shapes.small).clickable(onClick = f).padding(9.dp, 6.dp), horizontalAlignment = Alignment.CenterHorizontally) { Ico(icon, Modifier.size(22.dp)); Text(name, fontSize = 11.5.sp) }
                tool("copy", "Copiar") { s.copy(x.text); l.done() }
                tool("note", "Nota") { if (l.lost()) l.done() else s.task { val q = l.quote(x); l.done(); s.editNote(q) } }
                tool("underline", "Subrayar") { save("style" to j(if (a?.str("style") == "underline") "" else "underline")) }
                if (words <= 4) tool("dict", "Diccionario") { l.done(); s.lookup(x.text, l.book.id, l.motor.lang) } else tool("sound", "Escuchar") { l.done(); l.voice.repeat(x.text) }
                if (a != null) tool("trash", "Eliminar") { s.task { s.io { s.db.tombstone("annotations", a.id) }; l.done(); s.toast("Cita eliminada") } } else if (!more) tool("more", "Más") { more = true }
                if (more) {
                    tool("text", "Traducir") { s.external("https://translate.google.com/?sl=auto&tl=${s.prefs.of("app").str("transLang") ?: "es"}&text=${android.net.Uri.encode(x.text.take(4000))}"); l.done() }
                    tool("search", "Buscar") { s.external("https://www.google.com/search?q=${android.net.Uri.encode(x.text.take(300))}"); l.done() }
                    if (words <= 4) tool("sound", "Escuchar") { l.done(); l.voice.repeat(x.text) }
                    tool("save", "Compartir") { s.share("«${x.text}»\n— ${l.book.str("title")}"); l.done() }
                }
            }
            a?.str("note")?.ifEmpty { null }?.let { Text(it, Modifier.heightIn(max = 120.dp).verticalScroll(rememberScrollState()).padding(10.dp, 4.dp)) }
        } }
    }, Modifier.fillMaxSize()) { m, c ->
        val b = m[0].measure(Constraints(maxWidth = c.maxWidth - 16.dp.roundToPx(), maxHeight = c.maxHeight)); val gap = 12.dp.roundToPx()
        val left = (x.rect.center.x - b.width / 2).roundToInt().coerceIn(8.dp.roundToPx(), maxOf(8.dp.roundToPx(), c.maxWidth - b.width - 8.dp.roundToPx()))
        val above = x.rect.top.roundToInt() - b.height - gap; val top = if (above > 4) above else minOf(x.rect.bottom.roundToInt() + gap * 3, c.maxHeight - b.height - gap).coerceAtLeast(0)
        layout(c.maxWidth, c.maxHeight) { b.place(left, top) }
    }
}

// ---- Paneles ----

@Composable
private fun Panel(l: Lector, title: String, content: @Composable ColumnScope.() -> Unit) {
    BackHandler { l.panel = null }
    Surface(Modifier.fillMaxSize(), color = pal.bg, contentColor = pal.fg) { Column(Modifier.imePadding()) {
        Row(Modifier.fillMaxWidth().background(pal.bar).statusBarsPadding().windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal)).padding(4.dp), verticalAlignment = Alignment.CenterVertically) { IconBtn("back", "Volver al libro", tint = Color.White) { l.panel = null }; Text(title, Modifier.weight(1f), Color.White, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        content()
    } }
}
/** Solo la barra de arriba: las miniaturas las dibuja el motor debajo. */
@Composable
private fun StripsPanel(l: Lector) {
    BackHandler { l.panel = null }; val c = pal; DisposableEffect(Unit) { onDispose { l.motor.pages(null) } }
    Row(Modifier.fillMaxWidth().background(pal.bar).onGloballyPositioned { l.motor.pages((it.positionInWindow().y + it.size.height - l.origin.y).roundToInt(), c) }.statusBarsPadding().windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal)).padding(4.dp), verticalAlignment = Alignment.CenterVertically) { IconBtn("back", "Volver al libro", tint = Color.White) { l.panel = null }; Text("Páginas", Modifier.weight(1f), Color.White, fontSize = 18.sp, fontWeight = FontWeight.SemiBold) }
}
private class Entry(val t: Toc, val depth: Int, val path: List<Int>)
@Composable
private fun ContentsPanel(l: Lector, first: String) = Panel(l, l.book.str("title") ?: "") {
    var tab by remember { mutableStateOf(first) }; val go = { f: () -> Unit -> l.panel = null; f() }
    val tabs = listOfNotNull("toc" to "Contenidos", "marks" to "Señaladores", if (l.comic) null else "quotes" to "Citas", if (l.motor.thumbs || l.motor.strips) "pages" to "Páginas" else null)
    PrimaryScrollableTabRow(tabs.indexOfFirst { it.first == tab }.coerceAtLeast(0), containerColor = pal.card, contentColor = pal.acc, edgePadding = 8.dp) { for ((id, n) in tabs) Tab(id == tab, { if (id == "pages" && l.motor.strips) l.panel = "strips" else tab = id }, text = { Text(n) }) }
    when (tab) {
        "toc" -> {
            if (l.toc.isEmpty()) return@Panel Empty("toc", "Sin índice", "Este documento no trae índice.")
            val all = remember(l.toc) { ArrayList<Entry>().also { out -> fun walk(x: List<Toc>, d: Int, p: List<Int>) { x.forEachIndexed { i, t -> out += Entry(t, d, p + i); walk(t.items, d + 1, p + i) } }; walk(l.toc, 0, emptyList()) } }
            val here = remember(all) { all.indexOfLast { it.t.target != null && it.t.target == l.loc?.href } }
            // abiertos: los que llevan al capítulo actual; los demás se despliegan a mano
            val opened = remember(all) { mutableStateListOf<List<Int>>().apply { all.getOrNull(here)?.path?.let { p -> for (n in 1 until p.size) add(p.take(n)) } } }
            val list = all.filter { e -> (1 until e.path.size).all { e.path.take(it) in opened } }
            LazyColumn(state = rememberLazyListState((list.indexOfFirst { it === all.getOrNull(here) } - 4).coerceAtLeast(0)), contentPadding = WindowInsets.navigationBars.asPaddingValues()) { items(list) { e ->
                val on = e === all.getOrNull(here)
                Row(Modifier.fillMaxWidth().clickable(e.t.target != null) { go { l.motor.goTo(e.t.target!!) } }.heightIn(min = 48.dp).padding(start = (18 + e.depth * 16).dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(e.t.label, Modifier.weight(1f).padding(vertical = 8.dp), if (on) pal.amber else pal.fg, fontWeight = if (on) FontWeight.SemiBold else null)
                    if (e.t.items.isNotEmpty()) (e.path in opened).let { o -> IconBtn(if (o) "up" else "down", "Mostrar u ocultar apartados", tint = pal.mut) { if (o) opened -= e.path else opened += e.path } }
                }
                HorizontalDivider(color = pal.line)
            } }
        }
        "marks" -> {
            val list = l.anns.filter { it.str("type") == "mark" }.sortedBy { it.num("fraction") ?: 0.0 }
            if (list.isEmpty()) return@Panel Empty("mark", "Sin señaladores", "Toca la esquina superior derecha de la página para poner uno.")
            LazyColumn(contentPadding = WindowInsets.navigationBars.asPaddingValues()) { items(list, { it.id }) { a ->
                Row(Modifier.fillMaxWidth().clickable { go { l.motor.goTo(a.str("cfi") ?: "") } }.padding(18.dp, 8.dp, 4.dp, 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) { Text(a.str("chapter")?.ifEmpty { null } ?: "Señalador", fontWeight = FontWeight.SemiBold); Small("${((a.num("fraction") ?: 0.0) * 100).roundToInt()} % · ${date(a.long("created"))}"); a.str("text")?.ifEmpty { null }?.let { Small(it, color = pal.fg) } }
                    IconBtn("trash", "Eliminar señalador", tint = pal.mut) { l.s.task { l.s.io { l.s.db.tombstone("annotations", a.id) } } }
                }
                HorizontalDivider(color = pal.line)
            } }
        }
        "quotes" -> {
            val list = l.anns.filter { it.str("type") != "mark" }.sortedWith(compareBy({ it.long("index") }, { it.long("created") }))
            if (list.isEmpty()) return@Panel Empty("quote", "Sin citas", "Selecciona texto y elige un color para guardar una.")
            LazyColumn(contentPadding = WindowInsets.navigationBars.asPaddingValues()) { items(list, { it.id }) { a -> Quote(l.s, a, null) { go { l.motor.goTo(a.str("cfi") ?: "") } } } }
        }
        "pages" -> {
            val n = l.loc?.total ?: 0; val now = l.loc?.index ?: 0; val marks = l.anns.filter { it.str("type") == "mark" }.mapTo(HashSet()) { it.long("index").toInt() }
            LazyVerticalGrid(GridCells.Adaptive(96.dp), state = rememberLazyGridState((now - 6).coerceAtLeast(0)), contentPadding = PaddingValues(12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) { items(n, { it }) { i ->
                val img by produceState<ImageBitmap?>(null, i) { value = runCatching { l.motor.thumb(i) }.getOrNull() }
                Box(Modifier.aspectRatio(.7f).background(pal.card).then(if (i == now) Modifier.border(3.dp, pal.amber) else Modifier).clickable { go { l.motor.goTo(cfiOf(i)) } }.semantics { contentDescription = "Página ${i + 1}" }) {
                    img?.let { Image(it, null, Modifier.fillMaxSize().padding(3.dp), contentScale = ContentScale.Fit) }
                    if (i in marks) Ico("mark", Modifier.align(Alignment.TopEnd).padding(4.dp).size(18.dp), pal.amber, true)
                    Text("${i + 1}", Modifier.align(Alignment.BottomEnd).background(Color(0xAA000000)).padding(5.dp, 1.dp), Color.White, fontSize = 11.sp)
                }
            } }
        }
    }
}

@Composable
private fun SearchPanel(l: Lector) = Panel(l, "Buscar") {
    val s = l.s; var q by remember { mutableStateOf(l.query) }; val focus = remember { FocusRequester() }
    var past by remember { mutableStateOf(emptyList<String>()) }; LaunchedEffect(Unit) { past = s.io { (s.db.local("searches") as? JsonArray)?.mapNotNull { (it as? kotlinx.serialization.json.JsonPrimitive)?.content } }.orEmpty(); if (l.hits.isEmpty()) runCatching { focus.requestFocus() } }
    val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    val go = { t: String -> if (t.trim().length >= 2) { q = t.trim(); l.query = q; keyboard?.hide(); l.search(q); past = (listOf(q) + past.filter { it != q }).take(30); val p = past; s.task { s.io { s.db.setLocal("searches", j(p)) } } } }
    OutlinedTextField(q, { q = lumbre.nucleo.oneLine(it).trimStart() }, Modifier.fillMaxWidth().padding(14.dp, 10.dp).focusRequester(focus), placeholder = { Text("Buscar en el libro") }, singleLine = true, trailingIcon = { IconBtn("search", "Buscar") { go(q) } }, keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions { go(q) })
    if (q != l.query || q.isEmpty()) return@Panel LazyColumn { items(past.filter { it.contains(q, true) }.take(12)) { x -> Text(x, Modifier.fillMaxWidth().clickable { go(x) }.padding(20.dp, 13.dp)) } }
    val f = l.searching
    Small(if (f != null) "Buscando… ${(f * 100).toInt()} %" else if (l.hits.isEmpty()) "«$q» no aparece en este libro." else "${l.hits.size} resultados", Modifier.padding(18.dp, 4.dp))
    LazyColumn(contentPadding = WindowInsets.navigationBars.asPaddingValues()) { itemsIndexed(l.hits) { i, x ->
        if (i == 0 || l.hits[i - 1].group != x.group) Text(x.group.ifEmpty { "Sin capítulo" }, Modifier.padding(18.dp, 12.dp, 18.dp, 4.dp), pal.acc, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        Text(buildAnnotatedString { append(x.pre); withStyle(SpanStyle(pal.fg, fontWeight = FontWeight.Bold, background = pal.amber.copy(alpha = .35f))) { append(x.match) }; append(x.post) }, Modifier.fillMaxWidth().clickable { l.panel = null; l.show(x) }.padding(18.dp, 9.dp))
    } }
}
