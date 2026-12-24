package lumbre.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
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
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import lumbre.app.datos.BY_NAME
import lumbre.app.datos.Item
import lumbre.nucleo.*

// Marcar varios libros o mangas y hacer algo con todos a la vez. Mantener pulsado marca; después, un toque suma o quita.

/** Lo marcado: ids de libros o de mangas, o direcciones en una fuente y en el dispositivo. Se vacía al cambiar de pantalla. */
class Eleccion {
    private val on = mutableStateMapOf<String, Unit>()
    /** Lo que se ve ahora, en orden; cada fila o carátula puede valer por varios (una serie, por todos sus libros). */
    var all: List<List<String>> = emptyList()
    private var last: List<String>? = null
    val ids: Set<String> get() = on.keys
    val none get() = on.isEmpty()
    val size get() = on.size
    fun has(l: List<String>) = l.isNotEmpty() && on.isNotEmpty() && l.all { it in on }
    fun clear() { on.clear(); last = null }
    fun toggle(l: List<String>) { if (has(l)) l.forEach(on::remove) else { l.forEach { on[it] = Unit }; last = l } }
    /** Mantener pulsado otra vez marca también lo que queda en medio. */
    fun hold(l: List<String>) {
        val a = last?.takeIf { !none }?.let { x -> all.indexOf(x) } ?: -1; val b = all.indexOf(l)
        if (a < 0 || b < 0 || a == b) toggle(l) else { for (x in all.subList(minOf(a, b), maxOf(a, b) + 1)) x.forEach { on[it] = Unit }; last = l }
    }
    fun every() { val l = all.flatten(); if (l.all { it in on }) clear() else l.forEach { on[it] = Unit } }
}

/** Una fila o una carátula que se puede marcar. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun Modifier.pick(s: Estado, ids: List<String>, onOpen: () -> Unit): Modifier {
    val on = s.picked.has(ids); val c = pal.amber
    return combinedClickable(onLongClickLabel = "Seleccionar", onLongClick = { s.picked.hold(ids) }) { if (s.picked.none) onOpen() else s.picked.toggle(ids) }.semantics { selected = on }.then(if (!on) Modifier else Modifier.drawWithContent {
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
            TextButton({ s.picked.every() }) { Text(if (s.picked.has(s.picked.all.flatten())) "Ninguno" else "Todos") }
        }
        val top = s.trail.lastOrNull()
        Chips { when { sec.view == null -> BookActions(s, sec.id == "trash"); top is EnFuente -> SourceActions(s, top); top == null && s.tab == "list" -> MangaActions(s); top == null && s.tab == "here" -> HereActions(s) } }
    }
}

/** Un aviso con «Deshacer». */
fun Estado.undo(text: String, back: () -> Unit) { scope.launch { snack.currentSnackbarData?.dismiss(); if (snack.showSnackbar(text, "Deshacer", duration = SnackbarDuration.Long) == SnackbarResult.ActionPerformed) task { io(back) } } }

// ---- Libros ----

@Composable
private fun BookActions(s: Estado, trash: Boolean) {
    val l = s.items.orEmpty().filter { it.id in s.picked.ids }; val done = { s.picked.clear() }; val n = few(l.size, "libro", "libros"); if (l.isEmpty()) return
    if (trash) {
        Chip("Restaurar", icon = "undo") { done(); s.task { s.setAll(l, "trash", false); s.toast("Restaurados: ${l.size}") } }
        Chip("Eliminar definitivamente", icon = "trash") { s.task { if (s.confirm("Eliminar definitivamente", "Se borrarán $n con sus citas y notas en todos tus dispositivos sincronizados. No se puede deshacer.", "Eliminar", true)) { done(); s.io { for (b in l) s.lib.destroy(b.id) }; l.forEach { forgetCover(it.id) } } } }
        return
    }
    val own = l.filter { it.manga == null } // los capítulos de un manga toman sus datos del manga
    if (l.size == 1) Chip("Más", icon = "more") { done(); s.bookMenu(l[0]) }
    if (own.isNotEmpty()) {
        if (l.size == 1) Chip("Editar datos", icon = "edit") { done(); s.editInfo(l[0]) } else Chip("Autor", icon = "user") { s.authorOf(own) }
        Chip("Serie", icon = "list") { s.seriesOf(own) }; Chip("Completar por internet", icon = "search") { s.complete(own) }
    }
    Chip("Colecciones", icon = "layers") { s.editCollections(l) }
    for ((k, icon, name) in listOf(Triple("fav", "star", "Favorito"), Triple("todo", "clock", "Por leer"), Triple("done", "check", "Leído"))) {
        val on = l.all { if (k == "fav") it.fav else if (k == "todo") it.todo else it.done }; Chip(name, on, icon) { done(); s.task { s.setAll(l, k, !on, if (k == "todo") "done" else if (k == "done") "todo" else null) } }
    }
    val paper = own.filter { !isComic(it.format) }; if (paper.isNotEmpty()) { val doc = paper.all { it.doc }; Chip(if (doc) "Pasar a Libros" else "Pasar a Documentos", icon = if (doc) "books" else "note") { done(); s.task { s.io { s.db.batch { for (b in paper) s.lib.update(b.id, "kind" to j(if (doc) "book" else "doc")) } }; s.toast(if (doc) "Están en Libros" else "Están en Documentos") } } }
    Chip("Papelera", icon = "trash") { done(); s.task { s.setAll(l, "trash", true); s.undo("A la papelera: $n") { s.db.batch { for (b in l) s.lib.update(b.id, "trash" to j(false)) } } } }
}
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
fun Estado.hideMangas(f: () -> () -> Unit) = task { undo(HIDDEN, io(f)) }

// ---- En este dispositivo y en una fuente ----

@Composable
private fun HereActions(s: Estado) {
    val ids = s.picked.ids.toSet()
    Chip("Añadir a mi lista", icon = "add") { s.picked.clear(); s.task { val l = s.io { s.manga.followSeries(s.manga.here.series().filter { it.url in ids }) }; s.toast(if (l.isEmpty()) "Ya estaban en tu lista" else "Añadidos a tu lista: ${l.size}"); s.catsAfter(l) } }
    Chip("Ocultar", icon = "lock") { s.picked.clear(); s.hideMangas { s.manga.hideSeries(s.manga.here.series().filter { it.url in ids }) } }
}
@Composable
private fun SourceActions(s: Estado, p: EnFuente) = Chip("Seguir", icon = "star") {
    val l = p.items.filter { it.str("url") in s.picked.ids }.map { it.with("id" to j(mangaId(it.str("source")!!, it.str("url")!!))) }; s.picked.clear()
    s.task { val new = s.io { l.filter { s.manga.lista.live(it.id) == null }.onEach { s.manga.lista.follow(it) } }; if (new.isEmpty()) s.toast("Ya estaban en tu lista") else { s.manga.refreshAll(new.map { it.id }, "Añadidos a tu lista: ${new.size}"); s.catsAfter(new) } }
}
/** Recién añadidos: si hay categorías, se ofrecen. */
private suspend fun Estado.catsAfter(l: List<Rec>) { if (l.isNotEmpty() && io { manga.cats() }.any { app.hiddenOpen || it !in prefs.of("manga").strs("hidden") }) mangaCats(l) }
