package lumbre.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import kotlinx.coroutines.launch
import lumbre.app.datos.BY_NAME
import lumbre.app.datos.Item
import lumbre.nucleo.*

// Marcar varios libros o mangas y hacer algo con todos a la vez. Mantener pulsado marca; después, un toque suma o quita.

/** Lo marcado: ids de libros o de mangas, o direcciones en una fuente y en el dispositivo. Se vacía al cambiar de pantalla. */
class Eleccion {
    // por filas y no por libros: dos colecciones pueden compartirlos, y marcar una no marca la otra
    private val on = mutableStateMapOf<String, List<String>>()
    /** Lo que se ve ahora, en orden; cada fila o carátula puede valer por varios (una serie, por todos sus libros). */
    var all: List<List<String>> = emptyList(); set(v) { field = v; groups = emptyList() }
    /** Si cada uno es una serie, colección o autor, cómo se llama. */
    var groups: List<String> = emptyList()
    private var last: String? = null
    val ids: Set<String> by derivedStateOf { on.values.flatMapTo(HashSet()) { it } }
    val none get() = on.isEmpty()
    val size get() = ids.size
    /** La única serie, colección o autor que está marcada. */
    val group get() = on.keys.singleOrNull()?.let { k -> groups.firstOrNull { rowOf(it) == k } }
    private fun keys() = all.mapIndexed { i, l -> (groups.getOrNull(i)?.let(::rowOf) ?: l.firstOrNull().orEmpty()) to l }
    val full get() = all.isNotEmpty() && keys().all { it.first in on }
    fun has(l: List<String>, key: String = l.firstOrNull().orEmpty()) = key in on
    fun clear() { on.clear(); last = null }
    fun toggle(l: List<String>, key: String = l.first()) { if (key in on) on.remove(key) else { on[key] = l; last = key } }
    /** Mantener pulsado otra vez marca también lo que queda en medio. */
    fun hold(l: List<String>, key: String = l.first()) {
        val rows = keys(); val a = last?.takeIf { !none }?.let { x -> rows.indexOfFirst { it.first == x } } ?: -1; val b = rows.indexOfFirst { it.first == key }
        if (a < 0 || b < 0 || a == b) toggle(l, key) else { for ((k, x) in rows.subList(minOf(a, b), maxOf(a, b) + 1)) on[k] = x; last = key }
    }
    fun every() { if (full) clear() else for ((k, x) in keys()) on[k] = x }
}
fun rowOf(group: String) = "g:$group"

/** Una fila o una carátula que se puede marcar. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun Modifier.pick(s: Estado, ids: List<String>, /** Además, se puede arrastrar. */ o: Orden? = null, key: String = ids[0], onOpen: () -> Unit): Modifier {
    val on = s.picked.has(ids, key); val c = pal.amber; val tap = { if (s.picked.none) onOpen() else s.picked.toggle(ids, key) }
    val touch = if (o == null) combinedClickable(onLongClickLabel = "Seleccionar", onLongClick = { s.picked.hold(ids, key) }, onClick = tap) else {
        val slop = LocalViewConfiguration.current.touchSlop; val buzz = LocalHapticFeedback.current; val id = ids[0]
        // el arrastre va por dentro: se queda con el dedo al levantarlo, y así no cuenta también como un toque
        clickable(onClick = tap).semantics { onLongClick("Seleccionar") { s.picked.hold(ids); true }; customActions = listOf(CustomAccessibilityAction("Subir en la serie") { o.step(id, -1) }, CustomAccessibilityAction("Bajar en la serie") { o.step(id, 1) }) }
            .pointerInput(o, id) { detectDragGesturesAfterLongPress({ buzz.performHapticFeedback(HapticFeedbackType.LongPress); o.start(id) }, { o.end(false) }, { o.end(true) }) { e, d -> e.consume(); o.drag(d, slop) } }
    }
    return touch.semantics { selected = on }.then(if (!on) Modifier else Modifier.drawWithContent {
        drawContent(); drawRect(c.copy(alpha = .22f)); drawRect(c, style = Stroke(3.dp.toPx()))
        val r = 12.dp.toPx(); val o = Offset(r + 6.dp.toPx(), r + 6.dp.toPx()); drawCircle(c, r, o); val w = 2.4.dp.toPx(); val m = Offset(o.x - r * .1f, o.y + r * .38f)
        drawLine(Color.White, Offset(o.x - r * .48f, o.y), m, w, StrokeCap.Round); drawLine(Color.White, m, Offset(o.x + r * .5f, o.y - r * .36f), w, StrokeCap.Round)
    })
}

/** Barra de abajo con lo que se puede hacer con lo marcado. */
@Composable
fun PickBar(s: Estado, sec: Sec) {
    if (s.picked.none) return
    BackHandler { s.picked.clear() }
    val keyboard = LocalSoftwareKeyboardController.current; LaunchedEffect(Unit) { keyboard?.hide() } // si se venía de buscar, taparía la barra
    Column(Modifier.fillMaxWidth().background(pal.card).windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime))) {
        HorizontalDivider(color = pal.line)
        Row(Modifier.padding(start = 4.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconBtn("close", "Quitar la selección") { s.picked.clear() }; Text(few(s.picked.size, "seleccionado", "seleccionados"), Modifier.weight(1f).padding(start = 8.dp), fontWeight = FontWeight.SemiBold)
            TextButton({ s.picked.every() }) { Text(if (s.picked.full) "Ninguno" else "Todos") }
        }
        val top = s.trail.lastOrNull()
        Chips { when { sec.view == null -> BookActions(s, sec); top is EnFuente -> SourceActions(s, top); top == null && s.tab == "list" -> MangaActions(s); top == null && s.tab == "here" -> HereActions(s); top == null && s.tab == "news" -> NewsActions(s) } }
    }
}

/** Un aviso con «Deshacer». */
fun Estado.undo(text: String, back: () -> Unit) { scope.launch { snack.currentSnackbarData?.dismiss(); if (snack.showSnackbar(text, "Deshacer", duration = SnackbarDuration.Long) == SnackbarResult.ActionPerformed) task { io(back) } } }

// ---- Libros ----

@Composable
private fun BookActions(s: Estado, sec: Sec) {
    val l = s.items.orEmpty().filter { it.id in s.picked.ids }; val done = { s.picked.clear() }; val n = few(l.size, "libro", "libros"); if (l.isEmpty()) return
    if (sec.id == "trash") {
        Chip("Restaurar", icon = "undo") { done(); s.task { s.setAll(l, "trash", false); s.toast("Restaurados: ${l.size}") } }
        Chip("Eliminar definitivamente", icon = "trash") { s.task { if (s.confirm("Eliminar definitivamente", "Se borrarán $n con sus citas y notas en todos tus dispositivos sincronizados. No se puede deshacer.", "Eliminar", true)) { done(); s.io { for (b in l) s.lib.destroy(b.id) }; l.forEach { forgetCover(it.id) } } } }
        return
    }
    GroupActions(s, sec)
    val own = l.filter { it.manga == null } // los capítulos de un manga toman sus datos del manga
    if (l.size == 1) Chip("Más", icon = "more") { done(); s.bookMenu(l[0]) }
    if (own.isNotEmpty()) {
        if (l.size == 1) Chip("Editar datos", icon = "edit") { done(); s.editInfo(l[0]) } else Chip("Autor", icon = "user") { s.authorOf(own) }
        Chip("Serie", icon = "list") { s.seriesOf(own) };  Chip("Completar por internet", icon = "search") { s.complete(own) }
    }
    Chip("Colecciones", icon = "layers") { s.editCollections(l) }
    for ((k, icon, name) in listOf(Triple("fav", "star", "Favorito"), Triple("todo", "clock", "Por leer"), Triple("done", "check", "Leído"))) {
        val on = l.all { if (k == "fav") it.fav else if (k == "todo") it.todo else it.done }; Chip(name, on, icon) { done(); s.task { s.setAll(l, k, !on, if (k == "todo") "done" else if (k == "done") "todo" else null) } }
    }
    val paper = own.filter { !isComic(it.format) }; if (paper.isNotEmpty()) { val doc = paper.all { it.doc }; Chip(if (doc) "Pasar a Libros" else "Pasar a Documentos", icon = if (doc) "books" else "note") { done(); s.task { s.io { s.db.batch { for (b in paper) s.lib.update(b.id, "kind" to j(if (doc) "book" else "doc")) } }; s.toast(if (doc) "Están en Libros" else "Están en Documentos") } } }
    val off = l.filter { it.id in s.veiled }; if (off.size < l.size) Chip("Ocultar", icon = "lock") { done(); s.hideBooks(l) }; if (off.isNotEmpty()) Chip("Dejar de ocultar", icon = "lock") { done(); s.showBooks(off) }
    Chip("Papelera", icon = "trash") { done(); s.task { s.setAll(l, "trash", true); s.undo("A la papelera: $n") { s.db.batch { for (b in l) s.lib.update(b.id, "trash" to j(false)) } } } }
}
/** Un capítulo se oculta con su manga; un libro o un documento, él solo. */
fun Estado.hideBooks(l: List<Item>) = task {
    val back = io { db.batch {
        val by = l.groupBy { b -> b.manga?.takeIf { manga.lista.live(it) != null } }; val own = by[null].orEmpty().filter { !it.priv }
        for (b in own) lib.update(b.id, "priv" to j(true)); val off = manga.hide(by.keys.filterNotNull())
        ; { db.batch { for (b in own) lib.update(b.id, "priv" to j(false)); off.forEach(manga::unhide) } }
    } }
    val books = l.any { it.manga == null }; offerPin(); undo(if (books) "${if (l.size == 1) "Oculto. Está" else "Ocultos. Están"} en «Ocultos», en el menú. El archivo sigue donde estaba: otras apps lo ven." else HIDDEN, back)
}
fun Estado.showBooks(l: List<Item>) = task { io { db.batch { for (b in l) if (b.priv) lib.update(b.id, "priv" to j(false)); l.mapNotNull { it.manga }.distinct().forEach(manga::unhide) } }; toast(if (l.size == 1) "Ya se ve en tu biblioteca" else "Ya se ven en tu biblioteca") }
private suspend fun Estado.setAll(l: List<Item>, key: String, on: Boolean, off: String? = null) = io { db.batch { for (b in l) if (off != null && on) lib.update(b.id, key to j(on), off to j(false)) else lib.update(b.id, key to j(on)) } }

private fun Estado.authorOf(l: List<Item>) = task {
    val a = prompt("Autor de ${few(l.size, "libro", "libros")}", l.map { it.author }.distinct().singleOrNull() ?: "", label = "Autor", text = "Si son varios, sepáralos con comas.") ?: return@task; picked.clear()
    io { db.batch { for (b in l) lib.update(b.id, "author" to j(a), "own" to j(true)) } }; undo("Autor cambiado") { db.batch { for (b in l) lib.update(b.id, "author" to j(b.author)) } }
}
/** Pasar libros a una serie que ya existe, a una nueva o a ninguna. */
private fun Estado.seriesOf(l: List<Item>) {
    val rest = items.orEmpty().filter { b -> b.manga == null && !b.trash && b.series.isNotEmpty() }; val names = rest.groupingBy { it.series }.eachCount().toSortedMap(BY_NAME).toList(); val count = mutableStateOf(false)
    val ids = l.mapTo(HashSet()) { it.id }
    val put = { name: String -> task {
        picked.clear(); val from = (rest.filter { it.series == name && it.id !in ids }.mapNotNull { it.pos.replace(',', '.').toDoubleOrNull() }.maxOrNull() ?: 0.0).toInt()
        val pos = l.sortedWith(compareBy(BY_NAME) { it.title }).withIndex().associate { (i, b) -> b.id to when { name.isEmpty() -> ""; count.value -> "${from + i + 1}"; b.pos.isNotEmpty() -> b.pos; else -> slotOf(b.title)?.pos ?: "" } }
        io { db.batch { for (b in l) lib.update(b.id, "series" to j(name), "seriesPos" to j(pos.getValue(b.id))) } }
        undo(if (name.isEmpty()) "Fuera de su serie" else "En la serie «$name»: ${l.size}") { db.batch { for (b in l) lib.update(b.id, "series" to j(b.series), "seriesPos" to j(b.pos)) } }
    }; Unit }
    sheet("Serie de ${few(l.size, "libro", "libros")}", lazy = true) { close -> Column(Modifier.padding(horizontal = 20.dp)) {
        if (l.size > 1) { Toggle("Numerarlos por orden de título", count.value) { count.value = it }; Small("Sin marcar, cada uno conserva su número; si no tiene, se toma del título.") }
        LazyColumn {
            item { Row(Modifier.padding(vertical = 8.dp), Arrangement.spacedBy(8.dp)) { Main("Serie nueva") { task { val n = prompt("Serie nueva", label = "Nombre"); if (!n.isNullOrEmpty()) { close(); put(n) } } }; if (l.any { it.series.isNotEmpty() }) Line("Quitar de su serie") { close(); put("") } } }
            items(names, { it.first }) { (n, c) -> Row(Modifier.fillMaxWidth().clickable { close(); put(n) }.padding(vertical = 13.dp), Arrangement.spacedBy(12.dp)) { Text(n, Modifier.weight(1f)); Small("$c") } }
        }
    } }
}

val IN_SERIES: Comparator<Item> = compareBy<Item> { it.pos.replace(',', '.').toFloatOrNull() ?: 1e9f }.thenBy(BY_NAME) { it.title }
/** Un sitio de la lista o de la cuadrícula, como lo dice `layoutInfo`. */
private class Slot(val id: Any, val index: Int, val x: Float, val y: Float, val w: Int, val h: Int)
/** Ordenar una serie: se mantiene pulsado un libro, se arrastra y se queda donde se suelta. Si se suelta sin moverlo, queda marcado. */
class Orden private constructor(private val s: Estado, private val name: String, private val grid: Boolean, private val scroll: ScrollableState, private val slots: () -> List<Slot>, private val span: () -> IntRange, private val first: () -> Int, private val pin: () -> Unit) {
    constructor(s: Estado, name: String, st: LazyListState) : this(s, name, false, st, { st.layoutInfo.visibleItemsInfo.map { Slot(it.key, it.index, 0f, it.offset.toFloat(), 0, it.size) } }, { st.layoutInfo.run { viewportStartOffset..viewportEndOffset } }, { st.firstVisibleItemIndex }, { st.requestScrollToItem(st.firstVisibleItemIndex, st.firstVisibleItemScrollOffset) })
    constructor(s: Estado, name: String, st: LazyGridState) : this(s, name, true, st, { st.layoutInfo.visibleItemsInfo.map { Slot(it.key, it.index, it.offset.x.toFloat(), it.offset.y.toFloat(), it.size.width, it.size.height) } }, { st.layoutInfo.run { viewportStartOffset..viewportEndOffset } }, { st.firstVisibleItemIndex }, { st.requestScrollToItem(st.firstVisibleItemIndex, st.firstVisibleItemScrollOffset) })
    /** Como está guardada. */
    var list: List<Item> = emptyList()
    /** Como se ve mientras se arrastra y hasta que se relee la biblioteca. */
    var order by mutableStateOf<List<Item>?>(null); private set
    var held by mutableStateOf<String?>(null); private set
    // dónde está el que se arrastra, en la pantalla y no en la lista: ni cambiar de puesto ni deslizarla lo separan del dedo
    private var at by mutableStateOf(Offset.Zero); private var far = Offset.Zero; private var moved = false
    fun saved() { if (held == null) order = null }
    fun start(id: String) { val m = slots().firstOrNull { it.id == id } ?: return; at = Offset(m.x, m.y); far = Offset.Zero; moved = false; order = list; held = id }
    fun drag(d: Offset, slop: Float) { if (held == null) return; far += d; at += d; if (moved || far.getDistance() > slop) { moved = true; place() } }
    fun shift(id: String): Offset = if (held != id) Offset.Zero else slots().firstOrNull { it.id == id }?.let { Offset(if (grid) at.x - it.x else 0f, at.y - it.y) } ?: Offset.Zero
    private fun place() {
        val l = slots(); val me = l.firstOrNull { it.id == held } ?: return; val now = order ?: return; val mid = at.y + me.h / 2f; val cx = at.x + me.w / 2f
        // en una lista hay que pasar de la mitad del otro: con filas de distinta altura, si no, se cambiarían sin parar
        val to = (if (grid) l.firstOrNull { it.id != held && cx >= it.x && cx < it.x + it.w && mid >= it.y && mid < it.y + it.h }
            else l.filter { it.index > me.index && mid >= it.y + it.h / 2f }.maxByOrNull { it.index } ?: l.filter { it.index < me.index && mid <= it.y + it.h / 2f }.minByOrNull { it.index }) ?: return
        val a = now.indexOfFirst { it.id == held }; val b = now.indexOfFirst { it.id == to.id }; if (a < 0 || b < 0 || (to.index > me.index) != (b > a)) return // aún no se ha vuelto a dibujar tras el último cambio
        if (first().let { it == me.index || it == to.index }) pin() // la lista seguiría a su primer libro y daría un salto
        order = now.toMutableList().apply { add(b, removeAt(a)) }
    }
    /** Cerca de un borde la lista se desliza sola. */
    suspend fun run(edge: Float) { while (held != null) { withFrameNanos {}; if (!moved) continue; val h = slots().firstOrNull { it.id == held }?.h ?: continue; val v = span()
        val d = minOf(0f, at.y - v.first - edge) + maxOf(0f, at.y + h - v.last + edge); if (d != 0f && scroll.scrollBy((d / 6).coerceIn(-24f, 24f)) != 0f) place() } }
    fun end(cancel: Boolean) {
        val id = held ?: return; held = null; var now = order ?: return; if (!moved || cancel) { order = null; if (!cancel) s.picked.hold(listOf(id)); return }
        // si era uno de varios marcados, van todos juntos detrás de él
        val set = s.picked.ids.toSet(); if (set.size > 1 && id in set) { val rest = now.filter { it.id !in set }; val n = now.takeWhile { it.id != id }.count { it.id !in set }; now = rest.take(n) + list.filter { it.id in set } + rest.drop(n) }
        s.picked.clear(); save(now)
    }
    fun step(id: String, by: Int): Boolean { val a = list.indexOfFirst { it.id == id }; if (a + by !in list.indices) return false; save(list.toMutableList().apply { add(a + by, removeAt(a)) }); return true }
    private fun save(now: List<Item>) {
        val l = if (now.map { it.id }.toSet() == list.map { it.id }.toSet()) now.zip(numbersFor(list.map { it.pos })).filter { (b, n) -> b.pos != n } else emptyList(); if (l.isEmpty()) { order = null; return }
        order = now; s.task { try { s.io { s.db.batch { for ((b, n) in l) s.lib.update(b.id, "seriesPos" to j(n)) } } } catch (e: Throwable) { order = null; throw e }
            s.undo("Orden de «$name» guardado") { s.db.batch { for ((b, _) in l) s.lib.update(b.id, "seriesPos" to j(b.pos)) } } }
    }
}
/** El sitio de un libro que se puede arrastrar: se levanta el que se lleva y los demás se apartan. */
@Composable
fun Movable(o: Orden?, id: String, others: Modifier, content: @Composable () -> Unit) {
    if (o == null) return content(); val on = o.held == id
    Box((if (on) Modifier else others).zIndex(if (on) 1f else 0f).graphicsLayer { val d = o.shift(id); translationX = d.x; translationY = d.y; if (on) { scaleX = 1.03f; scaleY = 1.03f; shadowElevation = 12.dp.toPx() } }) { content() }
}
/** Lo que necesita la pantalla de una serie para poder ordenarla. */
@Composable
fun arrange(s: Estado, o: Orden, list: List<Item>): List<Item> {
    SideEffect { o.list = list }; LaunchedEffect(list) { o.saved() }; val edge = with(LocalDensity.current) { 40.dp.toPx() }; LaunchedEffect(o.held) { o.run(edge) }
    LaunchedEffect(Unit) { if (list.size > 1 && !s.prefs.local("sortHint")) { s.prefs.saveLocal("sortHint" to j(true)); s.toast("Mantén pulsado un libro y arrástralo para cambiar su orden", true) } }
    return o.order ?: list
}

// ---- Mi lista ----

@Composable
private fun MangaActions(s: Estado) {
    val l = mangas(s).orEmpty().filter { it.id in s.picked.ids }; val mg = s.manga; val done = { s.picked.clear() }; if (l.isEmpty()) return; val ids = l.map { it.id }; val n = few(l.size, "manga", "mangas"); val web = l.filter(mg::asks)
    Chip("Categorías", icon = "layers") { s.mangaCats(l) }
    val off = l.filter(mg::isHidden); if (off.size < l.size) Chip("Ocultar", icon = "lock") { done(); s.hideMangas { val l = mg.hide(ids); { s.db.batch { l.forEach(mg::unhide) } } } }
    if (off.isNotEmpty()) Chip("Dejar de ocultar", icon = "lock") { done(); s.task { s.io { off.forEach { mg.unhide(it.id) } }; s.toast("Ya se ven en tu lista") } }
    if (web.isNotEmpty()) Chip("Buscar capítulos nuevos", icon = "sync") { done(); mg.refreshAll(web.map { it.id }) }
    if (web.isNotEmpty()) Chip("Buscar en otras fuentes", icon = "search") { s.task { val one = web.singleOrNull()?.let { m -> s.io { mg.lista.live(m.id) } }; done(); if (one != null) s.trail += EnComparar(one) else s.searchOthers(web.map { it.id }) } }
    Chip("Leídos", icon = "check") { s.menu("Capítulos de $n", listOf(
        Option("check", "Marcar todos como leídos") { done(); s.task { s.readAll(ids, true); s.toast("Marcados como leídos") } },
        Option("undo", "Marcar todos como no leídos") { s.task { if (s.confirm("Marcar como no leídos", "Se olvidará qué capítulos has leído de $n y por dónde ibas.", "Marcar", true)) { done(); s.readAll(ids, false) } } })) }
    if (web.isNotEmpty()) Chip("Descargar", icon = "save") { s.menu("Descargar de $n", listOf(1 to "El siguiente sin leer", 5 to "Los 5 siguientes sin leer", Int.MAX_VALUE to "Todos los que faltan por leer").map { (k, t) -> Option("save", if (l.size > 1) "$t de cada uno" else t) { done(); mg.downloadNext(web.map { it.id }, k) } }) }
    if (mg.mode == "picked" && web.isNotEmpty()) { val on = web.all { it.yes("auto") }; Chip(if (on) "Vigilados" else "Vigilar", on, "clock") { done(); s.task { s.io { s.db.batch { for (m in web) mg.put(m.id, "auto" to j(!on)) } }; if (!on) s.askNotify(); s.toast(if (on) "Ya no se vigilan" else "Se buscarán sus capítulos nuevos") } } }
    if (l.size == 1) Chip("Carátula", icon = "palette") { done(); s.coverMenu("mangas", l[0].id, l[0].str("title") ?: "") }
    Chip("Quitar de mi lista", icon = "trash") { s.task { if (s.confirm("Quitar de tu lista", "${if (l.size == 1) "«${l[0].str("title")}»" else n} saldrá${if (l.size > 1) "n" else ""} de tu lista, con lo que tengas marcado como leído. Lo descargado se queda. Si solo quieres no verlos, usa «Ocultar».", "Quitar", true)) { done(); s.io { for (m in l) mg.unfollow(m) } } } }
}
private suspend fun Estado.readAll(ids: List<String>, on: Boolean) = io { for (id in ids) manga.lista.live(id)?.let { m -> manga.lista.markRead(id, m.objs("chapters").mapNotNull { it.str("url") }, on) } }
const val HIDDEN = "Ocultos. No se han borrado: están en «Ocultas», dentro de «Mi lista»."
/** Oculta y deja deshacerlo; `f` devuelve cómo. */
fun Estado.hideMangas(f: () -> () -> Unit) = task { val back = io(f); offerPin(); undo(HIDDEN, back) }

// ---- Actualizaciones ----

@Composable
private fun NewsActions(s: Estado) {
    val l = s.news.filter { it.key in s.picked.ids }; val done = { s.picked.clear() }; if (l.isEmpty()) return
    val mark = { on: Boolean -> done(); s.task { s.io { for ((id, x) in l.groupBy { it.m.id }) s.manga.lista.markRead(id, x.map { it.url }, on) } }; Unit }
    if (l.any { !it.read }) Chip("Marcar como leídos", icon = "check") { mark(true) }; if (l.any { it.read }) Chip("Marcar como no leídos", icon = "undo") { mark(false) }
    val get = l.filter { !it.here && s.manga.asks(it.m) }; if (get.isNotEmpty()) Chip("Descargar", icon = "save") { done(); s.fetchNews(get) }
    val drop = l.filter { it.here && s.manga.asks(it.m) }; if (drop.isNotEmpty()) Chip("Borrar la descarga", icon = "trash") { done(); s.task { s.io { for (x in drop) s.db.dropFile(x.book!!) }; s.toast("Descargas borradas") } }
    l.map { it.m.id }.distinct().singleOrNull()?.let { Chip("Ver el manga", icon = "book") { done(); s.openManga(l[0].m) } }
}

// ---- En este dispositivo y en una fuente ----

@Composable
private fun HereActions(s: Estado) {
    val ids = s.picked.ids.toSet()
    Chip("Añadir a mi lista", icon = "add") { s.picked.clear(); s.task { val l = s.io { s.manga.followSeries(s.manga.here.series().filter { it.url in ids }) }; s.toast(if (l.isEmpty()) "Ya estaban en tu lista" else "Añadidos a tu lista: ${l.size}"); s.catsAfter(l) } }
    Chip("Ocultar", icon = "lock") { s.picked.clear(); s.hideMangas { s.manga.hideSeries(s.manga.here.series().filter { it.url in ids }) } }
}
@Composable
private fun SourceActions(s: Estado, p: EnFuente) = Chip("Añadir a mi lista", icon = "star") {
    val l = p.items.filter { it.str("url") in s.picked.ids }.map { it.with("id" to j(mangaId(it.str("source")!!, it.str("url")!!))) }; s.picked.clear()
    s.task { val new = s.io { l.filter { s.manga.lista.live(it.id) == null }.onEach { s.manga.lista.follow(it) } }; if (new.isEmpty()) s.toast("Ya estaban en tu lista") else { s.manga.refreshAll(new.map { it.id }, "Añadidos a tu lista: ${new.size}"); s.catsAfter(new) } }
}
/** Recién añadidos: si hay categorías, se ofrecen. */
suspend fun Estado.catsAfter(l: List<Rec>) { if (l.isNotEmpty() && io { manga.cats() }.any { app.hiddenOpen || it !in prefs.of("manga").strs("hidden") }) mangaCats(l) }
