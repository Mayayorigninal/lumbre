package lumbre.app.lector

import android.graphics.Bitmap
import android.graphics.RectF
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import lumbre.app.ui.COLORS
import lumbre.app.ui.Main
import lumbre.app.ui.color
import lumbre.nucleo.*
import java.text.BreakIterator
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Una página o una parte de ella (media, en las dobles; un trozo, en las tiras). `win`: parte que se enseña. `turned`: se enseña girada. */
private class Frame(val page: Int, val part: Int, val win0: RectF, ratio: Float, val turned: Boolean = false) {
    @Volatile var win = win0
    /** Alto entre ancho, tal como se ve. Siempre mayor que cero. */
    var ratio by mutableFloatStateOf(ratio)
    /** Medida y, si se pide, recortada: ya se puede enseñar. */
    var ready by mutableStateOf(false)
    /** No cambia aunque la página se vuelva a partir: con esto se sabe dónde se estaba. */
    val id = "$page+$part"
    val key get() = "$page/${win.left}/${win.top}/${win.right}/${win.bottom}"
}
private class Ink(val rects: List<RectF>, val color: Color, val line: Boolean = false)
private val FULL = RectF(0f, 0f, 1f, 1f)
/** Alto máximo de cada trozo en las tiras verticales: hay capítulos que son una sola imagen de 20.000 píxeles. */
private const val TILE = 1.5f

/** PDF y cómic: páginas dibujadas por la app, sin WebView. */
class MotorFijo(l: Lector, private val open: () -> Paginas) : Motor(l) {
    private val thread = Executors.newSingleThreadExecutor { Thread(it, "paginas").apply { priority = Thread.NORM_PRIORITY - 1 } }.asCoroutineDispatcher()
    private lateinit var src: Paginas
    private var closed = false
    private var dir by mutableStateOf(l.book.str("dir") ?: "ltr")
    // lo que ya está puesto, no lo que se acaba de elegir: mientras se rehace se sigue viendo lo anterior
    private val strip get() = shape?.dir == "strip"; private val rtl get() = shape?.dir == "rtl"
    override val thumbs = true
    init { fixed = true }

    private var spreads by mutableStateOf<List<List<Frame>>>(emptyList())
    private var pager by mutableStateOf<PagerState?>(null)
    private var list by mutableStateOf(LazyListState())
    /** Cómo están puestas las páginas: de dos en dos, con la pantalla de pie y en qué sentido. */
    private data class Shape(val two: Boolean, val tall: Boolean, val dir: String)
    private var shape by mutableStateOf<Shape?>(null); private var stale = false
    private val laying = Mutex(); private var arriving: Job? = null
    private var flat: List<Toc> = emptyList()
    private val past = ArrayDeque<Int>()
    private var here = 0

    private suspend fun <T> work(f: () -> T): T = withContext(thread) { ensureActive(); f() }
    private fun ratioOf(i: Int): Float = runCatching { src.ratio(i) }.getOrNull()?.takeIf { it.isFinite() && it > 0.001f } ?: 1.414f
    /** Las mismas hojas mientras no cambien los ajustes: rehacer la lista no obliga a volver a dibujar lo que ya se ve. */
    private val pool = HashMap<String, Frame>()
    private fun frame(page: Int, part: Int, win: RectF, ratio: Float, turned: Boolean = false) = pool.getOrPut("$page+$part/$win/$turned") { Frame(page, part, win, ratio, turned) }.also { if (!it.ready && ratio > 0) it.ratio = ratio }
    /** Reparte las páginas según los ajustes y la pantalla. */
    private suspend fun arrange(x: Shape): List<List<Frame>> {
        val p = l.s.prefs.of("reading"); val strip = x.dir == "strip"; val rtl = x.dir == "rtl"; val split = p.yes("split"); val turn = p.yes("wideTurn") && !split && l.format != "pdf" && (strip || x.tall)
        // en japonés se lee antes la mitad derecha, y en las tiras casi todo viene de ahí; hay webs que las juntan al revés
        val rightFirst = (rtl || strip) != p.yes("wideSwap"); val measure = x.two || split || turn || strip
        return work {
            val out = ArrayList<Frame>()
            for (i in 0 until src.count) {
                val r = if (measure) ratioOf(i) else 1.414f; val wide = measure && r < .95f && src.known(i) // solo se mide si hace falta
                if (split && wide) { val a = RectF(0f, 0f, .5f, 1f); val b = RectF(.5f, 0f, 1f, 1f); out += frame(i, 0, if (rightFirst) b else a, r * 2); out += frame(i, 1, if (rightFirst) a else b, r * 2) }
                else if (turn && wide) out += frame(i, 0, FULL, 1 / r, true)
                else if (strip && r > TILE && src.known(i)) { val n = kotlin.math.ceil(r / TILE).toInt(); for (k in 0 until n) out += frame(i, k, RectF(0f, k / n.toFloat(), 1f, (k + 1) / n.toFloat()), r / n) }
                else out += frame(i, 0, FULL, r)
            }
            if (!x.two) return@work out.map { listOf(it) }
            // en horizontal, de dos en dos; la portada y las páginas dobles van solas
            val pairs = ArrayList<List<Frame>>(); var i = 0
            while (i < out.size) { val a = out[i]; val b = out.getOrNull(i + 1); if (i > 0 && b != null && a.ratio > 1 && b.ratio > 1) { pairs += if (rtl) listOf(b, a) else listOf(a, b); i += 2 } else { pairs += listOf(a); i++ } }
            pairs
        }
    }
    private var layout = ""
    /** Mientras se recolocan las hojas, el paginador aún señala el sitio de antes: no se le hace caso o se perdería la página. */
    private var placing = false
    /** Los ajustes que obligan a rehacer las páginas; los demás solo cambian cómo se pintan. */
    private fun layoutKey() = l.s.prefs.of("reading").let { p -> listOf("split", "crop", "fxSpread", "wideTurn", "wideSwap").joinToString { "${p[it]}" } }
    /** Lo que falta saber de una página para enseñarla: medirla y, si se pide, recortar sus márgenes. */
    private fun ready(f: Frame) {
        if (f.ready) return
        if (f.win0 == FULL) { val r = ratioOf(f.page); if (l.format == "pdf" && !strip && l.s.prefs.of("reading").yes("crop")) { val w = runCatching { trim(src, f.page) }.getOrDefault(FULL); f.win = w; f.ratio = (r * w.height() / w.width()).takeIf { it.isFinite() && it > 0.001f } ?: r } else f.ratio = if (f.turned) 1 / r else r }
        f.ready = true
    }
    /** Trae la página si hace falta y la deja lista. Si al llegar resulta ser doble o muy larga, antes se reparte otra vez. */
    private suspend fun prepare(f: Frame) { src.need(f.page); if (!f.ready) { if (src.arrived != null) l.s.scope.launch { relay() }.join(); if (spreads.none { f in it }) awaitCancellation(); work { ready(f) } } }
    private fun keyOf(s: List<Frame>?) = s?.minWithOrNull(compareBy({ it.page }, { it.part }))?.id
    private fun spreadOf(page: Int) = spreads.indexOfFirst { s -> s.any { it.page == page } }.coerceAtLeast(0)
    private fun current() = spreads.getOrNull(if (strip) list.firstVisibleItemIndex else pager?.currentPage ?: 0)
    /** Dónde queda ahora lo que se estaba viendo. */
    private fun place(key: String?) = spreads.indexOfFirst { keyOf(it) == key && it.any { f -> f.page == here } }.takeIf { it >= 0 } ?: spreadOf(here)
    private suspend fun start(x: Shape) = laying.withLock {
        val first = !::src.isInitialized; if (closed) return@withLock
        if (first) {
            val o = withContext(NonCancellable) { withContext(thread) { open() } }; if (closed) { o.close(); return@withLock }
            src = o; here = pageOf(l.startAt)?.coerceIn(0, src.count - 1) ?: 0; val toc = work { runCatching { src.toc() }.getOrDefault(emptyList()) }; fun flatten(t: List<Toc>): List<Toc> = t.flatMap { listOf(it) + flatten(it.items) }
            flat = flatten(toc); l.toc = toc
            arriving = src.arrived?.let { a -> l.s.scope.launch { a.collect { relay() } } }
        }
        stale = true; val now = layoutKey(); if (now != layout) { pool.clear(); places.clear(); made.evictAll(); layout = now }
        val was = keyOf(current()); val out = arrange(x)
        // todo a la vez: nunca se dibuja con las páginas de antes y el sitio de ahora
        spreads = out; shape = x; stale = false; val at = place(was)
        list = LazyListState(at); scale = 1f; shift = Offset.Zero; pager = PagerState(at) { spreads.size }
        if (first) l.opened(); report()
    }
    /** Han llegado páginas: si alguna es doble o muy larga, cambia el reparto. Lo que se está viendo no se mueve. */
    private suspend fun relay() = laying.withLock {
        val x = shape ?: return@withLock; if (closed) return@withLock; val was = keyOf(current()); val out = arrange(x)
        if (out == spreads) return@withLock
        spreads = out; if (x.dir == "strip") return@withLock // la lista se guía por la clave de cada trozo
        val p = pager ?: return@withLock; val at = place(was); if (p.isScrollInProgress || p.currentPage == at) return@withLock
        placing = true; try { p.scrollToPage(at) } catch (e: CancellationException) { currentCoroutineContext().ensureActive() } finally { placing = false }; report()
    }
    private fun report() {
        if (spreads.isEmpty()) return; val n = src.count; val s = spreads.getOrNull(if (strip) -1 else pager?.currentPage ?: 0).orEmpty(); val page = if (strip || s.any { it.page == here }) here else s.minOfOrNull { it.page } ?: here
        src.near(page, shape?.two == true)
        val entry = flat.lastOrNull { t -> (t.target?.drop(1)?.toIntOrNull() ?: Int.MAX_VALUE) <= page }
        l.moved(Loc(cfiOf(page), page / n.toDouble(), page, n, entry?.label ?: "", entry?.target, back = past.isNotEmpty(), last = (if (strip) page else s.maxOfOrNull { it.page } ?: 0) == n - 1))
    }
    /** Cambia el sentido de lectura sin salir del libro. */
    fun direct(d: String) { dir = d } // `Content` ve que cambia y rehace las páginas
    val direction get() = dir
    private fun want() = box.let { b -> val tall = b.height >= b.width; Shape(!tall && dir != "strip" && l.s.prefs.of("reading").str("fxSpread") != "none", tall, dir) }

    // ---- Dibujo ----

    private val made = object : android.util.LruCache<String, Bitmap>((Runtime.getRuntime().maxMemory() / 3).toInt()) { override fun sizeOf(k: String, v: Bitmap) = v.byteCount }
    /** `w` y `h`: tamaño en pantalla. Una página girada se dibuja derecha y se gira al pintarla. */
    private suspend fun picture(f: Frame, w: Int, h: Int): Bitmap = "${f.key}@$w".let { k -> made.get(k) ?: run { src.need(f.page); work { if (f.turned) src.render(f.page, f.win, h, w) else src.render(f.page, f.win, w, h) } }.also { made.put(k, it) } }
    override suspend fun thumb(i: Int): ImageBitmap? = if (!src.known(i)) null else work { src.render(i, FULL, 200, (200 * ratioOf(i)).roundToInt().coerceIn(1, 900)) }.asImageBitmap()
    override suspend fun cover(): ByteArray? { val i = here; return if (!src.known(i)) null else work { val b = src.render(i, FULL, 720, (720 * ratioOf(i)).roundToInt().coerceIn(1, 3000)); java.io.ByteArrayOutputStream().also { (if (android.os.Build.VERSION.SDK_INT >= 26 && b.config == Bitmap.Config.HARDWARE) b.copy(Bitmap.Config.ARGB_8888, false) else b).compress(Bitmap.CompressFormat.JPEG, 88, it) }.toByteArray() } }
    private class Shot(val img: ImageBitmap?, val bad: Throwable?)
    /** La imagen de una hoja a este tamaño; si algo falla, se dice y se puede reintentar. */
    @Composable
    private fun shot(f: Frame, w: Int, h: Int): Shot = key(f, w) {
        produceState(Shot(made.get("${f.key}@$w")?.asImageBitmap(), null), f, w) {
            while (value.img == null) try { value = Shot(picture(f, w, h).asImageBitmap(), null) }
            catch (e: CancellationException) { throw e } catch (e: Throwable) { android.util.Log.w("Lumbre", "Página ${f.page + 1}", e); value = Shot(null, e); src.wait(f.page); value = Shot(null, null) }
        }.value
    }
    @Composable
    private fun Waiting(modifier: Modifier) = Box(modifier, Alignment.Center) { val on by produceState(false) { delay(350); value = true }; if (on) CircularProgressIndicator(Modifier.size(36.dp), color(themeOf(l.s.prefs).fg).copy(alpha = .6f)) }
    @Composable
    private fun Trouble(page: Int, e: Throwable, modifier: Modifier) = Column(modifier.padding(24.dp), Arrangement.spacedBy(12.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
        val fg = color(themeOf(l.s.prefs).fg); Text("Página ${page + 1}", color = fg, fontWeight = FontWeight.SemiBold); Text(remember(e) { src.why(e) }, Modifier.widthIn(max = 420.dp), fg, textAlign = TextAlign.Center)
        if (src.arrived != null) Main("Reintentar") { src.again(page) }; src.web?.let { TextButton(it) { Text("Abrir la web", color = fg) } }
    }

    /** Ampliación de la página actual y trozo dibujado con todo el detalle. */
    private var scale by mutableFloatStateOf(1f); private var shift by mutableStateOf(Offset.Zero)
    private var box = IntSize.Zero
    private fun zoom(k: Float, c: Offset, pan: Offset) {
        val n = (scale * k).coerceIn(1f, 6f); val at = c - Offset(box.width / 2f, box.height / 2f)
        shift = limit((shift - at) * (n / scale) + at + pan, n); scale = n
    }
    private fun limit(o: Offset, k: Float): Offset { val x = box.width * (k - 1) / 2; val y = box.height * (k - 1) / 2; return Offset(o.x.coerceIn(-x, x), o.y.coerceIn(-y, y)) }

    @Composable
    override fun Content(modifier: Modifier) = BoxWithConstraints(modifier.clipToBounds()) {
        l.s.prefs.version.intValue; val w = constraints.maxWidth; val h = constraints.maxHeight; box = IntSize(w, h); val to = want()
        LaunchedEffect(to) { try { if (stale || shape != to) start(to) } catch (e: CancellationException) { throw e } catch (e: Throwable) { android.util.Log.e("Lumbre", "Libro", e); l.failed(e.message ?: "$e") } }
        LaunchedEffect(w, h) { shift = limit(shift, scale) }
        if (pager == null || w < 1 || h < 1) return@BoxWithConstraints
        LaunchedEffect(l.anns, l.loc?.index, spreads) { paint() }
        if (strip) Strip(w) else pager?.let { Pages(it, w, h) }
    }

    @Composable
    private fun Pages(p: PagerState, w: Int, h: Int) {
        LaunchedEffect(p) { var last: String? = null; snapshotFlow { p.settledPage to spreads }.collect { (i, all) -> if (p !== pager || placing) return@collect; val s = all.getOrNull(i) ?: return@collect
            // al girar, dos páginas se juntan en una hoja: se conserva cuál de ellas se leía
            if (s.none { it.page == here }) here = s.minOf { it.page }
            val k = keyOf(s); if (k != last) { last = k; scale = 1f; shift = Offset.Zero }; report() } }
        val scope = rememberCoroutineScope()
        HorizontalPager(p, Modifier.fillMaxSize(), beyondViewportPageCount = 1, reverseLayout = rtl, userScrollEnabled = scale == 1f, key = { keyOf(spreads.getOrNull(it)) ?: "fin$it" }) { i ->
            val s = spreads.getOrNull(i) ?: return@HorizontalPager; val me = i == p.currentPage
            Box(Modifier.fillMaxSize()
                .pointerInput(i) { zoomGestures() }
                .pointerInput(i) { taps(scope) }
                .graphicsLayer { if (me) { scaleX = scale; scaleY = scale; translationX = shift.x; translationY = shift.y } }, Alignment.Center) {
                // con `key`, nada de lo que se sabía de otra hoja vale para esta
                key(s) {
                    var bad by remember { mutableStateOf<Pair<Int, Throwable>?>(null) }
                    LaunchedEffect(Unit) { for (f in s) while (!f.ready) try { prepare(f) } catch (e: CancellationException) { throw e } catch (e: Throwable) { android.util.Log.w("Lumbre", "Página ${f.page + 1}", e); bad = f.page to e; src.wait(f.page); bad = null } }
                    val e = bad
                    if (e != null) Trouble(e.first, e.second, Modifier.fillMaxSize()) else if (s.any { !it.ready }) Waiting(Modifier.fillMaxSize()) else {
                        // alto común para que las dos quepan a lo ancho y a lo alto
                        val fh = min(h.toFloat(), w / s.sumOf { 1.0 / it.ratio }.toFloat())
                        Row { for (f in s) key(f) { Sheet(f, (fh / f.ratio).roundToInt().coerceAtLeast(1), fh.roundToInt().coerceAtLeast(1), me) } }
                    }
                }
            }
        }
    }

    @Composable
    private fun Sheet(f: Frame, w: Int, h: Int, me: Boolean) {
        val d = LocalDensity.current
        val x = shot(f, w, h); val img = x.img
        // al ampliar, lo que se ve se vuelve a dibujar con todo su detalle
        var sharp by remember(f, w) { mutableStateOf<Pair<RectF, ImageBitmap>?>(null) }
        var at by remember { mutableStateOf<LayoutCoordinates?>(null) }
        if (me) LaunchedEffect(scale, shift) {
            if (scale <= 1.05f) { sharp = null; return@LaunchedEffect }
            delay(180); val c = at?.takeIf { it.isAttached } ?: return@LaunchedEffect
            val a = c.screenToFrame(Offset.Zero); val b = c.screenToFrame(Offset(box.width.toFloat(), box.height.toFloat()))
            val z = RectF((a.x / w).coerceIn(0f, 1f), (a.y / h).coerceIn(0f, 1f), (b.x / w).coerceIn(0f, 1f), (b.y / h).coerceIn(0f, 1f)); if (z.width() < .01f || z.height() < .01f) return@LaunchedEffect
            // de lo que se ve a la página sin girar
            if (f.turned) z.set(z.top, 1 - z.right, z.bottom, 1 - z.left); val zw = if (f.turned) h else w; val zh = if (f.turned) w else h
            val part = RectF(f.win.left + z.left * f.win.width(), f.win.top + z.top * f.win.height(), f.win.left + z.right * f.win.width(), f.win.top + z.bottom * f.win.height())
            sharp = try { z to work { src.render(f.page, part, max(1, (z.width() * zw * scale).roundToInt()), max(1, (z.height() * zh * scale).roundToInt())) }.asImageBitmap() } catch (e: CancellationException) { throw e } catch (e: Throwable) { null }
        }
        Box(Modifier.size(with(d) { w.toDp() }, with(d) { h.toDp() }).onGloballyPositioned { at = it; places[f] = it }) {
 if (img == null) x.bad?.let { Trouble(f.page, it, Modifier.fillMaxSize()) } ?: Waiting(Modifier.fillMaxSize())
            Canvas(Modifier.fillMaxSize()) { upright(f) { size ->
                val i = img ?: return@upright; val all = IntSize(size.width.roundToInt(), size.height.roundToInt())
                val base = { drawImage(i, dstSize = all, colorFilter = l.tint, blendMode = l.blend, filterQuality = FilterQuality.Medium) }
                val fine = sharp
                // las dos imágenes no se pisan: con el tema aplicado se mezclarían dos veces con el fondo
                if (fine == null) base() else { val (z, b) = fine
                    clipRect(z.left * size.width, z.top * size.height, z.right * size.width, z.bottom * size.height, ClipOp.Difference) { base() }
                    drawImage(b, dstOffset = IntOffset((z.left * size.width).roundToInt(), (z.top * size.height).roundToInt()), dstSize = IntSize((z.width() * size.width).roundToInt(), (z.height() * size.height).roundToInt()), colorFilter = l.tint, blendMode = l.blend) }
                for (p in paints[f.page].orEmpty() + extra(f.page)) for (r in p.rects) {
                    val px = (r.left - f.win.left) / f.win.width() * size.width; val y = (r.top - f.win.top) / f.win.height() * size.height; val rw = r.width() / f.win.width() * size.width; val rh = r.height() / f.win.height() * size.height
                    if (p.line) drawRect(p.color, Offset(px, y + rh - 2.dp.toPx()), Size(rw, 2.dp.toPx())) else drawRect(p.color.copy(alpha = .42f), Offset(px, y), Size(rw, rh))
                }
            } }
            if (me) pick?.takeIf { it.page == f.page }?.let { Handles(f, it, w, h) }
        }
    }
    /** Dibuja la página derecha: si va girada, se gira el lienzo. Recibe el tamaño que tiene sin girar. */
    private inline fun DrawScope.upright(f: Frame, crossinline draw: DrawScope.(Size) -> Unit) = if (!f.turned) draw(size) else { val s = size; withTransform({ translate(s.width, 0f); rotate(90f, Offset.Zero) }) { draw(Size(s.height, s.width)) } }
    private val places = HashMap<Frame, LayoutCoordinates>()
    /** De la pantalla (relativo al lector) a píxeles de la hoja sin ampliar. */
    private fun LayoutCoordinates.screenToFrame(o: Offset): Offset { val top = l.origin; return windowToLocal(o + top) }

    private suspend fun PointerInputScope.zoomGestures() = awaitEachGesture {
        awaitFirstDown(requireUnconsumed = false)
        do {
            val e = awaitPointerEvent(); val n = e.changes.count { it.pressed }
            if (n >= 2) { zoom(e.calculateZoom(), e.calculateCentroid(), e.calculatePan()); e.changes.forEach { it.consume() } }
            else if (scale > 1f && e.changes.none { it.isConsumed }) { val pan = e.calculatePan(); if (pan != Offset.Zero) { shift = limit(shift + pan, scale); e.changes.forEach { it.consume() } } }
        } while (e.changes.any { it.pressed })
    }
    private var waiting: Job? = null; private var picking: Job? = null
    private suspend fun PointerInputScope.taps(scope: CoroutineScope) = coroutineScope {
        // sin esperar turno: Compose arranca esto con el primer toque, y un detector que llega tarde se lo pierde
        launch(start = CoroutineStart.UNDISPATCHED) { detectTapGestures { p ->
            if (pick != null || l.sel != null) { clearSelection(); return@detectTapGestures }
            val x = p.x / size.width; val side = scale == 1f && !l.ui && (x < .3f || x > .7f)
            // en el centro se espera por si es un doble toque; en los lados se pasa página sin demora
            if (waiting?.isActive == true) { waiting?.cancel(); if (scale > 1f) { scale = 1f; shift = Offset.Zero } else zoom(2.5f, p, Offset.Zero) }
            else if (side) scope.launch { if (!touch(p)) l.tap(x, p.y / size.height) }
            else waiting = scope.launch { delay(230); if (!touch(p)) l.tap(x, p.y / size.height) }
        } }
        if (l.format == "pdf") launch(start = CoroutineStart.UNDISPATCHED) { detectDragGesturesAfterLongPress(onDragStart = { p -> picking = scope.launch { word(p) } }, onDragEnd = { offer() }, onDragCancel = { offer() }) { c, _ -> val p = c.position; c.consume(); picking = scope.launch { extend(p, true) } } }
    }

    // ---- Selección, enlaces y citas (PDF) ----

    private class Pick(val page: Int, val start: Int, val end: Int, val rects: List<RectF>)
    private var pick by mutableStateOf<Pick?>(null)
    private var paints by mutableStateOf<Map<Int, List<Ink>>>(emptyMap())
    private var found by mutableStateOf<Pair<Int, List<RectF>>?>(null)
    private var spoken by mutableStateOf<Pair<Int, List<RectF>>?>(null)
    private fun extra(page: Int) = listOfNotNull(pick?.takeIf { it.page == page }?.let { Ink(it.rects, Color(0xFF4FA3E0)) }, found?.takeIf { it.first == page }?.let { Ink(it.second, Color(0xFFFF9800)) }, spoken?.takeIf { it.first == page }?.let { Ink(it.second, Color(0xFF4FA3E0)) })
    /** Hoja y punto de la página (0 a 1) bajo un punto del lector. */
    private fun hit(o: Offset, nearest: Boolean = false): Triple<Frame, Float, Float>? {
        for (f in spreads.getOrNull(pager?.currentPage ?: 0).orEmpty()) {
            val c = places[f]?.takeIf { it.isAttached } ?: continue; val p = c.screenToFrame(o); var x = p.x / c.size.width; var y = p.y / c.size.height
            if (nearest && f.page == pick?.page) { x = x.coerceIn(0f, .999f); y = y.coerceIn(0f, .999f) } else if (x !in 0f..1f || y !in 0f..1f) continue
            return Triple(f, f.win.left + x * f.win.width(), f.win.top + y * f.win.height())
        }
        return null
    }
    /** Toque sobre una cita o un enlace. */
    private suspend fun touch(o: Offset): Boolean {
        if (l.format != "pdf") return false
        val (f, x, y) = hit(o) ?: return false
        marks[f.page]?.firstOrNull { (_, r) -> r.any { it.contains(x, y) } }?.let { (a, r) -> l.sel = Sel(a.str("text") ?: "", a.str("cfi") ?: "", f.page, a.str("chapter") ?: "", screen(f, r), a); return true }
        val to = work { runCatching { src.link(f.page, x, y) }.getOrNull() } ?: return false
        if (to.startsWith("#")) goTo(to) else l.external(to)
        return true
    }
    private fun screen(f: Frame, r: List<RectF>): Rect {
        val c = places[f]?.takeIf { it.isAttached } ?: return Rect.Zero; val w = c.size.width; val h = c.size.height
        fun at(x: Float, y: Float) = c.localToWindow(Offset((x - f.win.left) / f.win.width() * w, (y - f.win.top) / f.win.height() * h)) - l.origin
        val a = at(r.minOf { it.left }, r.minOf { it.top }); val b = at(r.maxOf { it.right }, r.maxOf { it.bottom }); return Rect(a, b)
    }
    private suspend fun word(o: Offset) {
        val (f, x, y) = hit(o) ?: return; l.sel = null
        pick = work { val t = src.text(f.page) ?: return@work null; val i = t.at(x, y) ?: return@work null; var a = i; var b = i + 1
            val on = { c: Char -> c.isLetterOrDigit() || c == '\'' || c == '’' }
            if (on(t.s[i])) { while (a > 0 && on(t.s[a - 1])) a--; while (b < t.s.length && on(t.s[b])) b++ }
            Pick(f.page, a, b, t.rects(a, b)) }
        if (pick == null) l.s.toast("Aquí no hay texto que seleccionar")
    }
    private suspend fun extend(o: Offset, end: Boolean) {
        val p = pick ?: return; val (f, x, y) = hit(o, true) ?: return; if (f.page != p.page) return
        pick = work { val t = src.text(p.page) ?: return@work p; val i = t.at(x, y) ?: return@work p; val a = if (end) p.start else min(i, p.end - 1); val b = if (end) max(i + 1, p.start + 1) else p.end; Pick(p.page, a, b, t.rects(a, b)) }
    }
    /** Enseña la barra para el texto elegido. */
    private fun offer() { l.s.scope.launch {
        picking?.join(); val p = pick ?: return@launch; val f = spreads.getOrNull(pager?.currentPage ?: 0)?.firstOrNull { it.page == p.page } ?: return@launch
        val text = work { src.text(p.page)?.s?.substring(p.start, p.end) }?.replace(Regex("\\s+"), " ")?.trim(); if (text.isNullOrEmpty() || p.rects.isEmpty()) return@launch
        // solo señala la página; el PC y el móvil encuentran la cita por su texto (`pos` ahorra buscarla si se repite)
        l.sel = Sel(text, cfiOf(p.page), p.page, l.loc?.chapter?.ifEmpty { null } ?: "Página ${p.page + 1}", screen(f, p.rects), extra = mapOf("pos" to JsonPrimitive(p.start)))
    } }
    @Composable
    private fun Handles(f: Frame, p: Pick, w: Int, h: Int) {
        val d = LocalDensity.current; val scope = rememberCoroutineScope()
        for (end in listOf(false, true)) {
            val r = (if (end) p.rects.lastOrNull() else p.rects.firstOrNull()) ?: continue
            val x = ((if (end) r.right else r.left) - f.win.left) / f.win.width() * w; val y = (r.bottom - f.win.top) / f.win.height() * h; val half = with(d) { 20.dp.toPx() }
            var at by remember { mutableStateOf<LayoutCoordinates?>(null) }
            Canvas(Modifier.offset { IntOffset((x - half).roundToInt(), y.roundToInt()) }.size(40.dp).onGloballyPositioned { at = it }.pointerInput(end) {
                detectDragGestures(onDragStart = { l.sel = null }, onDragEnd = { offer() }) { c, _ -> c.consume(); at?.takeIf { it.isAttached }?.let { k -> val o = k.localToWindow(c.position) - l.origin - Offset(0f, half * 1.4f); picking = scope.launch { extend(o, end) } } }
            }) { drawCircle(Color(0xFF16A5E0), 9.dp.toPx() / scale.coerceAtLeast(1f), Offset(size.width / 2, 9.dp.toPx() / scale)) }
        }
    }
    private var marks: Map<Int, List<Pair<Rec, List<RectF>>>> = emptyMap()
    /** Localiza las citas de las páginas visibles. */
    private suspend fun paint() {
        val pages = spreads.getOrNull(pager?.currentPage ?: 0).orEmpty().map { it.page }.distinct(); val list = l.anns.filter { it.str("type") != "mark" && it.long("index").toInt() in pages }
        marks = if (list.isEmpty()) emptyMap() else work { list.groupBy { it.long("index").toInt() }.mapValues { (i, l) -> val t = src.text(i); l.mapNotNull { a -> t?.let { locate(it.s, a.str("text") ?: "", a.num("pos")?.toInt() ?: -1) }?.let { r -> a to t.rects(r.first, r.last + 1) } } } }
        paints = marks.mapValues { (_, l) -> l.map { (a, r) -> Ink(r, color(COLORS[a.str("color")] ?: COLORS["yellow"]), a.str("style") == "underline") } }
    }
    override fun anns() {} // LaunchedEffect las vuelve a pintar al cambiar
    override fun clearSelection() { pick = null; l.sel = null }

    // ---- Tira vertical (webtoon) ----

    @Composable
    private fun Strip(w: Int) {
        val d = LocalDensity.current; val width = min(w, with(d) { 820.dp.roundToPx() }); val list = list
        // al girar, los trozos cambian de alto: se sigue en el mismo punto y no unos párrafos más allá
        var before by remember(list) { mutableIntStateOf(width) }
        LaunchedEffect(width) { if (before != width) { val y = list.firstVisibleItemScrollOffset * (width / before.toFloat()); before = width; list.scrollToItem(list.firstVisibleItemIndex, y.roundToInt()) } }
        LaunchedEffect(list) { snapshotFlow { spreads.getOrNull(list.firstVisibleItemIndex)?.first()?.page }.collect { i -> if (i != null && (i != here || l.loc == null)) { here = i; report() } } }
        LaunchedEffect(list) { snapshotFlow { !list.canScrollForward && list.layoutInfo.totalItemsCount > 0 && list.layoutInfo.visibleItemsInfo.isNotEmpty() }.collect { if (it && src.known(src.count - 1) && here != src.count - 1) { here = src.count - 1; report() } } }
        Box(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { p -> l.tap(p.x / size.width, p.y / size.height) } }.pointerInput(Unit) {
            awaitEachGesture { awaitFirstDown(requireUnconsumed = false); do { val e = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial); if (e.changes.count { it.pressed } >= 2) { zoom(e.calculateZoom(), e.calculateCentroid(), e.calculatePan()); e.changes.forEach { it.consume() } } else if (scale > 1f) shift = limit(shift + Offset(e.calculatePan().x, 0f), scale) } while (e.changes.any { it.pressed }) }
        }.graphicsLayer { scaleX = scale; scaleY = scale; translationX = shift.x; translationY = shift.y }, Alignment.TopCenter) {
            LazyColumn(Modifier.width(with(d) { width.toDp() }).fillMaxHeight(), list) { items(spreads, { it.first().id }) { s -> val f = s.first()
                val h = (width * f.ratio).roundToInt().coerceAtLeast(1); val size = Modifier.fillMaxWidth().height(with(d) { h.toDp() })
                key(f) {
                    var bad by remember { mutableStateOf<Throwable?>(null) }
                    LaunchedEffect(Unit) { while (!f.ready) try { prepare(f) } catch (e: CancellationException) { throw e } catch (e: Throwable) { bad = e; src.wait(f.page); bad = null } }
                    val x = if (f.ready) shot(f, width, h) else null; val e = bad ?: x?.bad; val img = x?.img
                    if (e != null) Trouble(f.page, e, size) else if (img == null) Waiting(size)
                    else Canvas(size) { upright(f) { all -> drawImage(img, dstSize = IntSize(all.width.roundToInt(), all.height.roundToInt()), colorFilter = l.tint, blendMode = l.blend, filterQuality = FilterQuality.Medium) } }
                }
            } }
        }
    }

    // ---- Moverse ----

    private fun turn(d: Int) = l.s.scope.launch {
        val animate = l.s.prefs.of("reading").yes("animate")
        if (strip) { if (d > 0 && !list.canScrollForward) return@launch l.atEnd(); val y = d * box.height * .85f; if (animate) list.animateScrollBy(y) else list.scrollBy(y); return@launch }
        val p = pager ?: return@launch; val to = (if (p.isScrollInProgress) p.targetPage else p.currentPage) + d
        if (to >= spreads.size) return@launch l.atEnd()
        if (to >= 0) if (animate) p.animateScrollToPage(to) else p.scrollToPage(to)
    }
    private fun show(page: Int, remember: Boolean = true) { if (page !in 0 until src.count) return; if (remember && page != here) past.addLast(here); here = page; l.s.scope.launch { val i = spreadOf(page); if (strip) list.scrollToItem(i) else pager?.scrollToPage(i); report() } }
    override fun next() { turn(1) }
    override fun prev() { turn(-1) }
    override fun left() { turn(if (rtl) 1 else -1) }
    override fun right() { turn(if (rtl) -1 else 1) }
    override fun back() { past.removeLastOrNull()?.let { show(it, false) } }
    override fun goTo(target: String) { (if (target.startsWith("#")) target.drop(1).toIntOrNull() else pageOf(target))?.let(::show) }
    override fun fraction(f: Double) = show((f * src.count).toInt().coerceIn(0, src.count - 1))
    override fun restyle() { if (::src.isInitialized && layout != layoutKey()) l.s.scope.launch { start(want()) } }

    private var searching: Job? = null
    override fun search(query: String) {
        searching?.cancel()
        searching = l.s.scope.launch {
            val want = query.trim(); val re = Regex(want.split(Regex("\\s+")).joinToString("\\s+") { Regex.escape(it) }, RegexOption.IGNORE_CASE)
            for (i in 0 until src.count) {
                val t = work { runCatching { src.text(i)?.s }.getOrNull() }
                if (t != null) { val hits = re.findAll(t).take(20).map { m -> Hit("Página ${i + 1}", clean(t, m.range.first - 50, m.range.first), clean(t, m.range.first, m.range.last + 1), clean(t, m.range.last + 1, m.range.last + 61), buildJsonObject { put("index", i); put("a", m.range.first); put("b", m.range.last + 1) }) }.toList(); l.hits += hits }
                l.searching = (i + 1f) / src.count; if (l.hits.size > 1000) break
            }
            l.searching = null
        }
    }
    private fun clean(t: String, a: Int, b: Int) = t.substring(a.coerceIn(0, t.length), b.coerceIn(0, t.length)).replace(Regex("\\s+"), " ")
    override fun hit(h: Hit) { val i = h.raw.long("index").toInt(); show(i); l.s.scope.launch { found = i to work { src.text(i)?.rects(h.raw.long("a").toInt(), h.raw.long("b").toInt()).orEmpty() } } }
    override fun endSearch() { searching?.cancel(); found = null; l.searching = null }

    private var phrases: List<IntRange> = emptyList(); private var speakPage = 0
    override suspend fun speech(more: Boolean): List<String>? {
        var page = if (more) speakPage + 1 else here; spoken = null
        while (page < src.count) {
            val t = work { src.text(page)?.s }.orEmpty(); val it = BreakIterator.getSentenceInstance(l.book.str("lang")?.ifEmpty { null }?.let(Locale::forLanguageTag) ?: Locale.getDefault()); it.setText(t)
            val out = ArrayList<IntRange>(); var a = it.first(); var b = it.next(); while (b != BreakIterator.DONE) { if (t.substring(a, b).any(Char::isLetterOrDigit)) out += a until b; a = b; b = it.next() }
            if (out.isNotEmpty() || !more) { speakPage = page; phrases = out; if (page != here) show(page, false); return out.map { r -> clean(t, r.first, r.last + 1).trim() } }
            page++
        }
        return null
    }
    override fun say(i: Int?) { val r = i?.let(phrases::getOrNull); if (r == null) { spoken = null; return }; val page = speakPage; l.s.scope.launch { spoken = page to work { src.text(page)?.rects(r.first, r.last + 1).orEmpty() } } }

    override fun close() { closed = true; arriving?.cancel(); searching?.cancel(); made.evictAll(); thread.executor.execute { if (::src.isInitialized) runCatching { src.close() } }; (thread.executor as java.util.concurrent.ExecutorService).shutdown() }
}
