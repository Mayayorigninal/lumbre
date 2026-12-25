package lumbre.app.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import lumbre.app.datos.BY_NAME
import lumbre.app.datos.Item
import lumbre.app.datos.fold
import lumbre.nucleo.*
import kotlinx.coroutines.sync.withLock

// Series, colecciones, autores, formatos y carpetas: cómo se ve la lista y lo que representa a cada una (nucleo/Caratulas.kt).

/** Las que pueden llevar símbolo, foto o color, y cambiar de nombre. */
val MARKED = setOf("series", "cols", "authors")
const val NOBODY = "Autor desconocido"
/** Fondos con los que se lee bien un símbolo blanco. */
val TONE_HEX = listOf("#3f6373", "#5a6b45", "#7a4b52", "#4f5480", "#806038", "#3c6b62", "#6a5078", "#8c3b2e", "#1c4fa0", "#2f5d3a", "#33383d")
/** El de un nombre es siempre el mismo. */
private fun toneOf(name: String) = color(TONE_HEX[(name.hashCode() and Int.MAX_VALUE) % 7])

/** Una serie, colección, autor… con lo suyo que se puede ver. */
class Grupo(val name: String, val items: List<Item>) {
    val read = items.count { it.done || it.progress >= .995f }; val opened = items.maxOf { it.opened }; val ids = items.map { it.id }
    val progress = items.sumOf { if (it.done) 1.0 else it.progress.toDouble() }.toFloat() / items.size
}
val GROUP_SORTS = linkedMapOf<String, Pair<String, Comparator<Grupo>>>("name" to ("nombre" to compareBy(BY_NAME) { it.name }), "count" to ("número de libros" to compareByDescending<Grupo> { it.items.size }.thenBy(BY_NAME) { it.name }), "opened" to ("última lectura" to compareByDescending<Grupo> { it.opened }.thenBy(BY_NAME) { it.name }))
fun groupsOf(l: List<Item>, sec: Sec, q: Buscado, sort: String, flip: Boolean): List<Grupo> {
    val by = LinkedHashMap<String, ArrayList<Item>>(); for (b in l) if (!b.trash) for (g in sec.group!!(b)) by.getOrPut(g) { ArrayList() } += b
    val order = (GROUP_SORTS[sort] ?: GROUP_SORTS.getValue("name")).second
    return by.filterKeys { q.hits(it) }.map { (n, x) -> Grupo(n, x.sortedWith(if (sec.id == "series") IN_SERIES else compareBy(BY_NAME) { it.title })) }.sortedWith(if (flip) order.reversed() else order)
}

/** Con qué símbolos se corresponde un nombre, los mejores primero. */
fun suggest(name: String): List<String> {
    val words = fold(name).split(Regex("[^\\p{L}\\p{N}]+")).filter { it.length > 3 || it == "pi" || it == "tv" || it == "adn" }
    fun near(a: String, b: String) = if (a == b) 3 else if (minOf(a.length, b.length) >= 5 && a.take(5) == b.take(5)) 1 else 0
    // su nombre y la primera palabra dicen lo que es; las demás, con qué más pega
    return SYMBOLS.map { (id, x) -> val main = fold(x.name).split(' ') + x.words.substringBefore(' '); val more = x.words.split(' '); id to words.sumOf { w -> maxOf(main.maxOf { near(w, it) * 4 }, more.maxOf { near(w, it) * 3 }) } }.filter { it.second > 0 }.sortedByDescending { it.second }.map { it.first }
}

@Composable
private fun marksOf(s: Estado): Map<String, Rec> { val v = s.prefs.version.intValue; return produceState(emptyMap<String, Rec>(), v) { value = s.io { marksOf(s.db) } }.value }
private fun iconIn(m: Rec?) = m?.str("icon")?.takeIf { it in SYMBOLS }

/** Lo que representa a un grupo: su foto, su símbolo o, si no se ha elegido nada, las portadas de sus primeros libros o las iniciales del autor. */
@Composable
fun Face(s: Estado, kind: String, g: Grupo, m: Rec?, modifier: Modifier) {
    val round = kind == "authors"; val cov = m?.long("cov") ?: 0; val key = markKey(markId(kind, g.name)); val photo = if (cov != 0L) picture("$key#$cov") { s.db.cover(key) } else null
    val icon = iconIn(m); val tone = m?.str("color")?.let(::color) ?: toneOf(g.name)
    Box(modifier.clip(if (round) CircleShape else MaterialTheme.shapes.extraSmall).background(tone), Alignment.Center) { when {
        photo != null -> Image(photo, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        icon != null -> Ico("s:$icon", Modifier.fillMaxSize(.52f), Color.White)
        round -> if (g.name == NOBODY) Ico("user", Modifier.fillMaxSize(.5f), Color.White) else BoxWithConstraints(Modifier.fillMaxSize(), Alignment.Center) { Text(initials(g.name), color = Color.White, fontSize = with(LocalDensity.current) { (maxWidth * .36f).toSp() }, fontWeight = FontWeight.SemiBold, maxLines = 1) }
        g.items.size >= 4 -> Column(Modifier.fillMaxSize(), Arrangement.spacedBy(1.dp)) { for (r in 0..1) Row(Modifier.weight(1f), Arrangement.spacedBy(1.dp)) { for (c in 0..1) Cover(s, g.items[r * 2 + c], Modifier.weight(1f).fillMaxHeight(), small = true) } }
        else -> Cover(s, g.items[0], Modifier.fillMaxSize(), small = true)
    } }
}

private fun Estado.viewOf(sec: String) = prefs.localStr("view:$sec") ?: "brief"
private fun Estado.sortOf(sec: String) = prefs.localStr("sort:$sec") ?: "name"
/** Cada lista recuerda la suya, aparte de la de los libros. */
fun Estado.groupMenu(sec: Sec) { val v = viewOf(sec.id); val o = sortOf(sec.id); val flip = prefs.local("flip:${sec.id}"); val s = this; menu("Ver y ordenar", 
    VIEWS.map { (id, n) -> Option(if (id == "full" || id == "brief") "list" else "grid", n, v == id) { prefs.saveLocal("view:${sec.id}" to j(id)) } } +
        (if (v == "thumbs" || v == "grid") Option("grid", "Cuántos por fila") { sheet("Cuántos por fila") { Column(Modifier.padding(horizontal = 20.dp)) { Columns(s, "groupCols", "Por fila") } } } else null) +
        GROUP_SORTS.map { (id, x) -> Option("sort", "Ordenar por ${x.first}", o == id) { prefs.saveLocal("sort:${sec.id}" to j(id)) } } + Option("undo", "Al revés", flip) { prefs.saveLocal("flip:${sec.id}" to j(!flip)) }) }

@Composable
fun Groups(s: Estado, sec: Sec, all: List<Item>, q: Buscado, nothing: @Composable () -> Unit) {
    s.prefs.version.intValue; val view = s.viewOf(sec.id); val sort = s.sortOf(sec.id); val flip = s.prefs.local("flip:${sec.id}"); val marks = marksOf(s)
    val gs = remember(all, sec, q, sort, flip) { groupsOf(all, sec, q, sort, flip) }
    val head: (@Composable () -> Unit)? = if (q.isNotEmpty()) null else when (sec.id) { "series" -> { { SeriesCard(s) } }; "authors" -> { { AuthorsCard(s) } }; else -> null }
    if (gs.isEmpty()) return if (head == null) nothing() else Column { head(); Box(Modifier.weight(1f)) { nothing() } }
    SideEffect { s.picked.all = gs.map { it.ids }; s.picked.groups = gs.map { it.name } } // una serie marcada son todos sus libros
    val shift = if (head != null) 1 else 0; val label = { i: Int -> gs.getOrNull(i - shift)?.let { g -> when (sort) { "count" -> "${g.items.size}"; "opened" -> if (g.opened > 0) monthOf(g.opened) else "Sin abrir"; else -> letterOf(g.name) } } }
    val face = @Composable { g: Grupo, mod: Modifier -> Face(s, sec.id, g, marks[markId(sec.id, g.name)], mod) }; val round = sec.id == "authors"
    if (view == "full" || view == "brief") Quick(label) { st -> LazyColumn(Modifier.fillMaxSize(), st, contentPadding = bottom()) {
        head?.let { h -> item("cabecera") { h() } }
        items(gs, { "g:${it.name}" }, { view }) { g -> Column(Modifier.background(pal.card)) {
            Row(Modifier.fillMaxWidth().pick(s, g.ids, key = rowOf(g.name)) { s.group = g.name }.padding(start = 16.dp, end = 4.dp, top = if (view == "full") 12.dp else 6.dp, bottom = if (view == "full") 12.dp else 6.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
                if (view == "full") { face(g, if (round) Modifier.size(64.dp) else Modifier.size(62.dp, 92.dp)); Column(Modifier.weight(1f)) {
                    Text(g.name, fontSize = 16.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis, lineHeight = 21.sp); Small(countOf(g))
                    Small(if (sec.id == "series") g.items.map { it.author }.filter { it.isNotEmpty() }.distinct().take(2).joinToString(" · ") else g.items.take(4).joinToString(" · ") { it.title }, lines = 1); Bar(g.progress, Modifier.padding(top = 7.dp))
                } } else {
                    val m = marks[markId(sec.id, g.name)]; if (round || iconIn(m) != null || (m?.long("cov") ?: 0L) != 0L) face(g, Modifier.size(36.dp)) else Box(Modifier.size(36.dp), Alignment.Center) { Ico(sec.icon, tint = pal.mut) }
                    Text(g.name, Modifier.weight(1f), fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis); Small("${g.items.size}")
                }
                if (sec.id in MARKED && g.name != NOBODY) IconBtn("more", "Opciones de ${g.name}", tint = pal.mut) { s.markMenu(sec.id, g.name) } else Spacer(Modifier.size(48.dp))
            }
            HorizontalDivider(color = pal.line)
        } }
    } } else QuickGrid(label) { st -> LazyVerticalGrid(gridOf(columns(s, "groupCols"), if (view == "grid") 104.dp else 112.dp), Modifier.fillMaxSize(), st, contentPadding = PaddingValues(16.dp, 16.dp, 16.dp, bottom().calculateBottomPadding()), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
        head?.let { h -> item("cabecera", { GridItemSpan(maxLineSpan) }) { h() } }
        items(gs, { "g:${it.name}" }, contentType = { view }) { g -> Column(Modifier.pick(s, g.ids, key = rowOf(g.name)) { s.group = g.name }, horizontalAlignment = if (round) Alignment.CenterHorizontally else Alignment.Start) {
            if (round) face(g, Modifier.fillMaxWidth().aspectRatio(1f)) else Box { face(g, Modifier.fillMaxWidth().aspectRatio(2f / 3))
                // sin texto debajo, el nombre va encima: un símbolo solo no dice cuál es
                if (view == "grid") Text(g.name, Modifier.align(Alignment.BottomStart).fillMaxWidth().clip(MaterialTheme.shapes.extraSmall).background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xDD000000)))).padding(8.dp, 22.dp, 8.dp, 7.dp), Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis, lineHeight = 16.sp) }
            if (view == "thumbs" || round) Text(g.name, Modifier.padding(top = 6.dp), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis, lineHeight = 17.sp); if (view == "thumbs") Small(countOf(g), lines = 1)
        } }
    } }
}
private fun countOf(g: Grupo) = few(g.items.size, "libro", "libros") + if (g.read > 0) " · ${few(g.read, "leído", "leídos")}" else ""

// ---- Elegir símbolo, color o foto ----

private fun faceName(kind: String) = if (kind == "authors") "Foto o color" else "Símbolo o foto"
fun Estado.markMenu(kind: String, name: String) = menu(name, listOf(Option("palette", faceName(kind)) { markSheet(kind, name) }, Option("edit", "Cambiar el nombre") { renameSheet(kind, name) }))
/** Lo mismo, desde la barra de selección, cuando lo marcado es un solo grupo entero. */
@Composable
fun GroupActions(s: Estado, sec: Sec) {
    val p = s.picked; if (sec.id !in MARKED) return; val name = p.group ?: return; if (name == NOBODY) return
    Chip(faceName(sec.id), icon = "palette") { p.clear(); s.markSheet(sec.id, name) }; Chip("Cambiar el nombre", icon = "edit") { p.clear(); s.renameSheet(sec.id, name) }
}
private fun Estado.mark(f: () -> Unit) = task { io(f); prefs.forget() }
private fun Estado.grupo(kind: String, name: String) = Grupo(name, items.orEmpty().filter { b -> !b.trash && name in SECTIONS.filterNotNull().first { it.id == kind }.group!!(b) }.sortedWith(if (kind == "series") IN_SERIES else compareBy(BY_NAME) { it.title }).ifEmpty { items.orEmpty().take(1) })

fun Estado.markSheet(kind: String, name: String) { val s = this; val round = kind == "authors"; val g = grupo(kind, name); if (g.items.isEmpty()) return
    sheet(name, lazy = true, actions = { close -> Main("Listo", onClick = close) }) {
        val m = marksOf(s)[markId(kind, name)]; val icon = iconIn(m); val photo = (m?.long("cov") ?: 0L) != 0L; var find by remember { mutableStateOf("") }; val q = fold(find.trim())
        val first = remember { suggest(name).take(6) }; val list = remember(q) { SYMBOLS.entries.filter { (_, x) -> q.isEmpty() || q in fold(x.name) || q in x.words }.groupBy { it.value.group } }
        val pickIcon = { id: String -> s.mark { setMark(db, kind, name, id, m?.str("color")) }; Unit }; val all: androidx.compose.foundation.lazy.grid.LazyGridItemSpanScope.() -> GridItemSpan = { GridItemSpan(maxLineSpan) }
        LazyVerticalGrid(GridCells.Adaptive(58.dp), contentPadding = PaddingValues(20.dp, 4.dp, 20.dp, 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item("ahora", all) { Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Face(s, kind, g, m, if (round) Modifier.size(96.dp) else Modifier.size(80.dp, 120.dp))
                Column(Modifier.weight(1f)) { Line("Elegir una foto") { s.task { val u = s.pickImage() ?: return@task; s.io { val b = lumbre.app.datos.thumb((s.app.contentResolver.openInputStream(u) ?: throw Exception("No se pudo leer la imagen")).use { it.readUpTo(60 shl 20) }) ?: throw Exception("Esa imagen no se puede leer"); setMarkPhoto(db, kind, name, b) }; prefs.forget() } }
                    if (m != null) TextButton({ s.mark { dropMark(db, kind, name) } }) { Text(if (round) "Volver a sus iniciales" else "Volver a sus portadas") } else Small(if (round) "Ahora, sus iniciales." else "Ahora, las portadas de sus libros.") }
            } }
            if (!photo && (round || icon != null)) item("color", all) { Column(Modifier.padding(top = 8.dp)) { Small("Color de fondo", Modifier.padding(bottom = 4.dp)); @OptIn(ExperimentalLayoutApi::class) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                for (c in TONE_HEX) Box(Modifier.size(38.dp).clip(CircleShape).background(if (c == m?.str("color")) pal.fg else Color.Transparent).padding(3.dp).clip(CircleShape).background(pal.card).padding(2.dp).clip(CircleShape).background(color(c)).clickable(role = Role.RadioButton) { s.mark { setMark(db, kind, name, icon, c) } }.semantics { contentDescription = "Color ${TONE_HEX.indexOf(c) + 1}"; selected = c == m?.str("color") }) } } }
            if (!round) {
                item("buscar", all) { OutlinedTextField(find, { find = oneLine(it).trimStart() }, Modifier.fillMaxWidth().padding(top = 6.dp), label = { Text("Buscar un símbolo") }, singleLine = true) }
                if (q.isEmpty() && first.isNotEmpty()) { item("sugeridos", all) { Head("Van con «$name»") }; items(first, { "0$it" }) { id -> Pick(id, id == icon) { pickIcon(id) } } }
                for ((t, l) in list) { item(t, all) { Head(t) }; items(l, { it.key }) { (id, _) -> Pick(id, id == icon) { pickIcon(id) } } }
                if (list.isEmpty()) item("nada", all) { Text("Ningún símbolo se llama así.", Modifier.padding(vertical = 16.dp), pal.mut) }
            }
        }
    } }
@Composable private fun Head(t: String) = Text(t, Modifier.padding(top = 10.dp).semantics { heading() }, pal.acc, fontWeight = FontWeight.SemiBold)
@Composable private fun Pick(id: String, on: Boolean, act: () -> Unit) { val x = SYMBOLS.getValue(id); Box(Modifier.aspectRatio(1f).clip(MaterialTheme.shapes.small).background(if (on) pal.bar else pal.bg).clickable(role = Role.RadioButton, onClick = act).semantics { contentDescription = x.name; selected = on }, Alignment.Center) { Ico("s:$id", Modifier.size(30.dp), if (on) Color.White else pal.fg) } }

/** Al crear una colección cuyo nombre lo dice todo («Química»), se propone el suyo. */
fun Estado.offerSymbol(name: String) = task {
    val id = suggest(name).firstOrNull() ?: return@task; if (io { marksOf(db).containsKey(markId("cols", name)) }) return@task
    sheet("¿Este símbolo para «$name»?", dialog = true, actions = { close -> TextButton(close) { Text("Sin símbolo") }; Main("Usar") { mark { setMark(db, "cols", name, id, null) }; close() } }) { close ->
        Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally) { Box(Modifier.size(96.dp).clip(MaterialTheme.shapes.small).background(toneOf(name)), Alignment.Center) { Ico("s:$id", Modifier.size(52.dp), Color.White) }; Small(SYMBOLS.getValue(id).name); TextButton({ close(); markSheet("cols", name) }) { Text("Elegir otro") } }
    }
}

// ---- Cambiar de nombre y juntar ----

/** Cambia el nombre en todos sus libros, también en los ocultos. Si ya existe, se juntan. Devuelve cómo deshacerlo. */
fun renameGroup(app: lumbre.app.Lumbre, kind: String, from: String, to: String): () -> Unit = app.db.batch {
    val db = app.db; val swap = { l: List<String> -> l.map { if (it == from) to else it }.distinct() }; val was = ArrayList<Pair<String, Array<Pair<String, kotlinx.serialization.json.JsonElement>>>>()
    for (b in db.items()) if (kind == "cols" || b.manga == null) when (kind) { // los capítulos de un manga toman su autor y su serie del manga
        "cols" -> if (from in b.cols) { was += b.id to arrayOf("cols" to j(b.cols)); app.lib.update(b.id, "cols" to j(swap(b.cols))) }
        "series" -> if (b.series == from) { was += b.id to arrayOf("series" to j(b.series)); app.lib.update(b.id, "series" to j(to)) }
        else -> { val l = b.author.split(", "); if (from in l) { was += b.id to arrayOf("author" to j(b.author)); app.lib.update(b.id, "author" to j(swap(l).joinToString(", ")), "own" to j(true)) } }
    }
    val moved = moveMark(db, kind, from, to)
    val forget = if (kind == "authors") learn(db, from, to) else null // los libros que lleguen después, también
    ; { db.batch { for ((id, v) in was) app.lib.update(id, *v); if (moved) moveMark(db, kind, to, from); forget?.invoke() } }
}
private fun Estado.rename(kind: String, from: String, to: String, said: String) = task { val back = io { renameGroup(app, kind, from, to) }; if (group == from) group = to; prefs.forget(); undo(said) { back(); scope.run { prefs.forget() } } }
fun Estado.renameSheet(kind: String, name: String) = task {
    val to = prompt("Cambiar el nombre", name, label = "Nombre") { if (it.isEmpty()) "Escribe un nombre" else null } ?: return@task; if (to == name) return@task
    val there = items.orEmpty().any { b -> !b.trash && to in SECTIONS.filterNotNull().first { it.id == kind }.group!!(b) }
    if (there && !confirm("Ya existe «$to»", "Se juntarán en uno: los libros de «$name» pasarán a «$to».", "Juntar")) return@task
    rename(kind, name, to, if (there) "Juntados en «$to»" else "Ahora se llama «$to»")
}

/** Autores que parecen el mismo, con todas sus formas juntas y la mejor escrita primero. */
fun twins(l: List<Item>, not: Set<String>): List<List<Grupo>> {
    val gs = groupsOf(l, SECTIONS.filterNotNull().first { it.id == "authors" }, Buscado(""), "count", false).filter { it.name != NOBODY }.associateBy { it.name }
    return circles(gs.values.map { g -> Firma(g.name, g.items.map { it.title }) }, not).map { c -> c.map { gs.getValue(it.name) } }
}
/** Todos pasan a llamarse `to`. Devuelve cómo deshacerlo. */
fun joinAuthors(app: lumbre.app.Lumbre, names: List<String>, to: String): () -> Unit = app.db.batch { val back = names.filter { it != to }.map { renameGroup(app, "authors", it, to) }; { app.db.batch { back.asReversed().forEach { it() } } } }
private fun Estado.notSame() = (db.local("noSame") as? kotlinx.serialization.json.JsonArray).orEmpty().mapNotNullTo(HashSet()) { (it as? kotlinx.serialization.json.JsonPrimitive)?.content }
/** Un solo cálculo a la vez, y no uno por cada libro que cambia. */
private val ONE = kotlinx.coroutines.sync.Mutex()
suspend fun <T> Estado.calm(f: () -> T): T { kotlinx.coroutines.delay(300); return ONE.withLock { io { f() } } }
/** Vuelve a mirar los nombres, también los que el usuario dijo que eran distintos. No pregunta a nadie. */
fun Estado.checkNames() = task {
    val n = io { db.setLocal("noSame", null); lib.cleanNames() }; prefs.forget(); val left = calm { twins(db.items(), emptySet()).size }
    toast(listOfNotNull(if (n > 0) "Arreglados: ${few(n, "libro", "libros")}" else null, if (left > 0) "Por revisar: ${few(left, "autor", "autores")}" else null).joinToString(" · ").ifEmpty { "Los nombres están bien: nada que arreglar" })
}
@Composable
fun TwinsCard(s: Estado) {
    val all = s.items ?: return; val v = s.prefs.version.intValue; var found by remember { mutableStateOf(emptyList<List<Grupo>>()) }; var last by remember { mutableStateOf<Pair<String, () -> Unit>?>(null) } // el aviso de abajo quedaría tapado por la hoja
    LaunchedEffect(all, v) { found = s.calm { twins(all, s.notSame()) } }; if (found.isEmpty()) return
    Surface(color = pal.card, shape = MaterialTheme.shapes.medium) { Row(Modifier.fillMaxWidth().padding(16.dp, 10.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) { Text(if (found.size == 1) "Un autor está escrito de varias formas" else "${found.size} autores están escritos de varias formas", fontWeight = FontWeight.SemiBold); Small("Nada se junta sin que lo digas.") }
        Main("Ver") { last = null; s.sheet("¿Son la misma persona?", lazy = true) { Column {
            last?.let { (to, back) -> Row(Modifier.fillMaxWidth().padding(20.dp, 0.dp), verticalAlignment = Alignment.CenterVertically) { Small("Juntados en «$to»", Modifier.weight(1f)); TextButton({ last = null; s.task { s.io { back() }; s.prefs.forget() } }) { Text("Deshacer") } } }
            if (found.isEmpty()) Text("No queda ninguno por revisar.", Modifier.padding(20.dp), pal.mut) else LazyColumn(contentPadding = PaddingValues(20.dp, 4.dp, 20.dp, 24.dp)) { items(found, { c -> c.map { it.name }.sorted().joinToString("|") }) { c -> Circle(s, c, { last = it }) { found = found - setOf(c) } } }
        } } }
    } }
}
@Composable
private fun Circle(s: Estado, c: List<Grupo>, joined: (Pair<String, () -> Unit>) -> Unit, done: () -> Unit) {
    val off = remember { mutableStateMapOf<String, Unit>() }; var name by remember { mutableStateOf(c[0].name) }; val on = c.filter { it.name !in off }
    Column(Modifier.padding(vertical = 10.dp), Arrangement.spacedBy(4.dp)) {
        for (g in c) Row(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small).background(pal.bg).clickable { if (g.name in off) off.remove(g.name) else off[g.name] = Unit }.padding(12.dp, 8.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Checkbox(g.name !in off, null); Column(Modifier.weight(1f)) { Text(g.name, fontWeight = FontWeight.SemiBold); Small(g.items.take(3).joinToString(" · ") { it.title }, lines = 1) }; Small(few(g.items.size, "libro", "libros"))
        }
        Row(verticalAlignment = Alignment.CenterVertically) { Small("Quedará como «$name»", Modifier.weight(1f)); TextButton({ s.menu("Cómo se llamará", c.map { g -> Option("user", g.name, g.name == name) { name = g.name } } + Option("edit", "Escribir otro nombre") { s.task { s.prompt("Cómo se llamará", name, label = "Autor") { if (it.isEmpty()) "Escribe un nombre" else null }?.let { name = it } } }) }) { Text("Cambiar") } }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Main("Juntar", enabled = on.size > 1) { done(); val l = on.map { it.name }; s.task { val back = s.io { joinAuthors(s.app, l, name) }; s.prefs.forget(); joined(name to back) } }
            TextButton({ done(); s.task { s.io { s.db.setLocal("noSame", j(s.notSame() + c.flatMapIndexed { i, a -> c.drop(i + 1).map { pairOf(a.name, it.name) } })) } } }) { Text("Son distintos") }
        }
        HorizontalDivider(Modifier.padding(top = 10.dp), color = pal.line)
    }
}
