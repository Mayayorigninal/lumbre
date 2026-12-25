package lumbre.app.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import lumbre.app.datos.BY_NAME
import lumbre.app.datos.fold
import lumbre.nucleo.*

// «Mi lista» de manga: cómo se ve, qué se filtra y en qué orden. Todo lo elegido es de este dispositivo.

val LOOKS = linkedMapOf("comfy" to "Amplia", "compact" to "Compacta", "covers" to "Solo portadas", "list" to "Lista", "full" to "Completa")
/** El orden de fábrica no se mueve al leer: lo que hay de nuevo ya lo dice cada carátula y lo reúne «Actualizaciones». */
private val ORDERS = listOf("title" to "Título", "fresh" to "Con capítulos nuevos primero", "read" to "Última lectura", "added" to "Añadidos hace menos", "left" to "Capítulos restantes", "latest" to "Capítulo más reciente")
private val FILTERS = listOf("listHere" to "Descargados", "listLeft" to "Por leer", "listBegun" to "Empezados", "listEnded" to "Publicación terminada")

/** `opened`: cuándo se leyó cada uno por última vez. */
fun sortMangas(l: List<Rec>, how: String, opened: Map<String, Long> = emptyMap(), flip: Boolean = false): List<Rec> {
    val name = compareBy<Rec, String>(BY_NAME) { it.str("title") ?: "" }
    val by: Comparator<Rec>? = when (how) { "fresh" -> compareByDescending { it.long("fresh") > 0 }; "read" -> compareByDescending { opened[it.id] ?: 0L }; "added" -> compareByDescending { it.long("added") }; "left" -> compareByDescending { it.long("left") }; "latest" -> compareByDescending { latest(it) }; else -> null }
    // al revés cambia lo elegido; los empates siguen por título
    return l.sortedWith(if (by == null) (if (flip) name.reversed() else name) else (if (flip) by.reversed() else by).then(name))
}
/** Fecha del último capítulo; las de un resumen van de la más nueva a la más vieja. */
private fun latest(m: Rec) = m.objs("chapters").firstOrNull()?.long("date") ?: 0L
/** `how`: 0, da igual; 1, solo los que sí; 2, solo los que no. */
fun passes(how: Int, yes: Boolean) = how == 0 || (how == 1) == yes

// ---- Cuántos por fila ----

@Composable
fun columns(s: Estado, key: String): Int { s.prefs.version.intValue; return s.prefs.localNum(key + side(), 0.0).toInt() }
@Composable private fun side() = if (LocalConfiguration.current.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE) "Wide" else ""
fun gridOf(n: Int, least: Dp): GridCells = if (n > 0) GridCells.Fixed(n) else GridCells.Adaptive(least)
/** 0 es automático y de ahí pasa a 2: una sola carátula por fila no cabría en la pantalla. */
@Composable
fun Columns(s: Estado, key: String, name: String) {
    val n = columns(s, key); val k = key + side(); val wide = k != key; val at = if (n < 2) 0 else n - 1
    Labeled("$name en ${if (wide) "horizontal" else "vertical"}") { Text(if (n < 2) "Automático" else "$n", color = pal.acc) }
    Slider(at.toFloat(), { v -> val x = Math.round(v); if (x != at) s.prefs.saveLocal(k to j(if (x == 0) 0 else x + 1)) }, Modifier.semantics { contentDescription = name }, valueRange = 0f..11f, steps = 10)
    Small("Con la pantalla ${if (wide) "en vertical" else "en horizontal"} se elige aparte.")
}

// ---- La hoja ----

fun Estado.listSheet() = sheet("Mi lista") { Column(Modifier.padding(horizontal = 20.dp), Arrangement.spacedBy(4.dp)) {
    var tab by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf("filter") }; prefs.version.intValue; val s = this@listSheet
    Segment(listOf("filter" to "Filtrar", "sort" to "Ordenar", "look" to "Ver"), tab) { tab = it }; Spacer(Modifier.height(6.dp))
    when (tab) {
        "filter" -> { for ((k, n) in FILTERS) Labeled(n) { Segment(listOf(0 to "Todos", 1 to "Sí", 2 to "No"), prefs.localNum(k, 0.0).toInt()) { prefs.saveLocal(k to j(it)) } }
            if (FILTERS.any { prefs.localNum(it.first, 0.0) > 0 }) TextButton({ clearFilters() }) { Text("Quitar los filtros") }; Small("Al buscar por título se mira en toda la lista, sin filtros.") }
        "sort" -> { val how = prefs.localStr("mangaSort") ?: "title"; for ((id, n) in ORDERS) Row(Modifier.fillMaxWidth().clickable { prefs.saveLocal("mangaSort" to j(id)) }.padding(vertical = 4.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) { RadioButton(id == how, null, Modifier.padding(8.dp)); Text(n) }
            Toggle("Al revés", prefs.local("mangaFlip")) { prefs.saveLocal("mangaFlip" to j(it)) } }
        else -> { val look = prefs.localStr("mangaView") ?: "comfy"; for ((id, n) in LOOKS) Row(Modifier.fillMaxWidth().clickable { prefs.saveLocal("mangaView" to j(id)) }.padding(vertical = 4.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) { RadioButton(id == look, null, Modifier.padding(8.dp)); Text(n) }
            if (look != "list" && look != "full") Columns(s, "mangaCols", "Títulos por fila")
            Text("En cada portada", Modifier.padding(top = 8.dp), pal.acc, fontWeight = FontWeight.SemiBold)
            Toggle("Capítulos por leer", badge("Left")) { prefs.saveLocal("badgeLeft" to j(if (it) "si" else "no")) }; Toggle("Capítulos descargados", badge("Here")) { prefs.saveLocal("badgeHere" to j(if (it) "si" else "no")) }
            Toggle("Idioma", badge("Lang")) { prefs.saveLocal("badgeLang" to j(if (it) "si" else "no")) }; Toggle("Botón para seguir leyendo", badge("Play")) { prefs.saveLocal("badgePlay" to j(if (it) "si" else "no")) } }
    }
} }
/** Solo «por leer» viene puesto de fábrica. */
private fun Estado.badge(k: String) = (prefs.localStr("badge$k") ?: if (k == "Left") "si" else "no") == "si"
private fun Estado.clearFilters() = prefs.saveLocal(*FILTERS.map { it.first to j(0) }.toTypedArray())

// ---- La lista ----

/** Lo que se sabe de un manga por los libros. */
private class Cuenta { var here = 0; var opened = 0L; var begun = false }
/** Qué se enseña sobre cada portada. */
private class Marcas(val left: Boolean, val here: Boolean, val lang: Boolean, val play: Boolean)

private const val NONE = "\n" // «sin categoría»; ningún nombre puede llevar un salto de línea
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ListTab(s: Estado) {
    val all = mangas(s) ?: return; val mg = s.manga; val q = Buscado(s.query ?: ""); val hidden = s.prefs.of("manga").strs("hidden")
    val names = mg.cats(all).filter { s.app.hiddenOpen || it !in hidden }; val hasCats = names.isNotEmpty() || hidden.isNotEmpty(); val loose = all.count { it.strs("cats").isEmpty() }
    val cat = s.prefs.localStr("mangaCat")?.takeIf { it in names || it == NONE && names.isNotEmpty() && loose > 0 }
    if (all.isEmpty() && hidden.isEmpty()) return Empty("book", "Tu lista está vacía", "Busca un manga en Fuentes y pulsa «Añadir a mi lista». Si aún no tienes ninguna fuente, empieza por Extensiones.") { Main("Ir a Extensiones") { s.tab = "extensions" }; Line("Traer mi copia de Mihon o Kotatsu") { s.pickMihon() } }
    val how = s.prefs.localStr("mangaSort") ?: "title"; val flip = s.prefs.local("mangaFlip"); val look = s.prefs.localStr("mangaView")?.takeIf { it in LOOKS } ?: "comfy"; val marks = Marcas(s.badge("Left"), s.badge("Here"), s.badge("Lang"), s.badge("Play"))
    val want = FILTERS.map { s.prefs.localNum(it.first, 0.0).toInt() }; val turn = mg.here.turn.intValue
    val some = remember(s.items, s.here) { HashMap<String, Cuenta>().apply { for (b in s.items.orEmpty()) if (b.manga != null && !b.trash) getOrPut(b.manga) { Cuenta() }.let { c -> c.opened = maxOf(c.opened, b.opened); if (b.progress > 0 || b.done) c.begun = true } } }
    // cuántos hay descargados cuesta más de saber: solo si se va a enseñar o a filtrar
    val need = marks.here || want[0] > 0 || look == "full"
    val here by produceState<Map<String, Int>?>(null, need, all, s.items, s.here, turn) { value = if (!need) emptyMap() else withContext(Dispatchers.IO) {
        val own = s.items.orEmpty().filter { it.manga != null && !it.trash && it.id in s.here }.groupBy { it.manga!! }
        all.associate { m -> m.id to if (m.str("source") == HERE) m.long("count").toInt() else own[m.id].orEmpty().mapNotNullTo(HashSet()) { it.chapter }.also { it += mg.here.owned(m) }.size }
    } }
    val opened = if (how == "read") some else null // lo que se lee no debe rehacer los otros órdenes
    val inCat = remember(all, q, cat, hidden) { all.filter { m -> q.hits("${m.str("title")} ${m.str("author") ?: ""}") && (q.isNotEmpty() || when (cat) { null -> !mg.isHidden(m); NONE -> m.strs("cats").isEmpty(); else -> cat in m.strs("cats") && (cat in hidden || !mg.isHidden(m)) }) } } // las ocultas solo salen en su categoría y al buscar
    val filtering = q.isEmpty() && want.any { it > 0 }; if (filtering && here == null) return
    val begun = { m: Rec -> m.long("left") < m.long("count") || some[m.id]?.begun == true }
    val list = remember(inCat, how, flip, opened, filtering, want, if (filtering) here else null, if (filtering) some else null) {
        (if (!filtering) inCat else inCat.filter { m -> passes(want[0], (here!![m.id] ?: 0) > 0) && passes(want[1], m.long("left") > 0) && passes(want[2], begun(m)) && passes(want[3], forecast(m).ended) }).let { l -> sortMangas(l, how, opened?.mapValues { it.value.opened }.orEmpty(), flip) }
    }
    val pick = { id: String? -> s.prefs.saveLocal("mangaCat" to (if (id == null) JsonNull else j(id))) }
    val each = remember(list) { list.map { listOf(it.id) } }; SideEffect { s.picked.all = each }
    val langs = if (marks.lang) languages(s, all) else emptyMap()
    val label = { i: Int -> list.getOrNull(i - 1)?.let { m -> when { how == "read" -> (some[m.id]?.opened ?: 0L).let { t -> if (t > 0) monthOf(t) else "Sin abrir" }; how == "added" -> monthOf(m.long("added")); how == "latest" -> latest(m).let { if (it > 0) monthOf(it) else "Sin fecha" }; how == "left" -> "${m.long("left")} por leer"; how == "fresh" && m.long("fresh") > 0 -> "Con novedades"; else -> letterOf(m.str("title") ?: "") } } }
    val head: @Composable () -> Unit = { Column {
        Chips { Chip("Buscar capítulos nuevos", icon = "sync") { mg.refreshAll() }
            Chip("Sorpréndeme", icon = "dice") { val l = list.filter { !begun(it) && it.long("count") > 0 }; if (l.isEmpty()) s.toast("Aquí no queda ninguno sin empezar") else s.openManga(l.random()) }
            Chip("Avisos") { s.autoSheet() }; Chip("AniList") { s.aniSheet() }; Chip("Copia de Mihon o Kotatsu") { s.pickMihon() }; Chip("Cambiar de fuente") { s.trail += s.many() }; if (!hasCats) Chip("Categorías") { s.catsSheet() } }
        if (hasCats && q.isEmpty()) Chips {
            Chip("Todos (${all.count { !mg.isHidden(it) }})", cat == null) { pick(null) }
            for (n in names) Chip("$n (${all.count { n in it.strs("cats") && (n in hidden || !mg.isHidden(it)) }})", cat == n, if (n in hidden) "lock" else null) { pick(n) }
            if (loose > 0 && names.isNotEmpty()) Chip("Sin categoría ($loose)", cat == NONE) { pick(NONE) }
            if (hidden.isNotEmpty()) Chip(if (s.app.hiddenOpen) "Cerrar ocultas" else "Ocultas", icon = "lock") { if (s.app.hiddenOpen) s.closeHidden() else s.task { if (s.unlock()) pick(hidden.first()) } }
            if (hidden.isNotEmpty() && s.app.hiddenOpen) Chip(if (mg.hasPin) "PIN" else "Poner PIN") { s.pinMenu() }
            Chip("Organizar") { s.catsSheet() }
        }
        // que nadie crea que ha perdido mangas por un filtro olvidado
        if (filtering) Row(Modifier.fillMaxWidth().padding(18.dp, 2.dp), verticalAlignment = Alignment.CenterVertically) { Text("Filtrado: ${list.size} de ${inCat.size}", Modifier.weight(1f), pal.amber, fontWeight = FontWeight.SemiBold); TextButton({ s.clearFilters() }) { Text("Quitar los filtros") } }
        if (list.isEmpty()) Text(if (q.isNotEmpty()) "Sin resultados" else if (filtering && inCat.isNotEmpty()) "Ninguno cumple los filtros que has puesto." else if (cat != null) "Esta categoría está vacía. Añade mangas desde «Organizar» o desde la ficha de cada uno." else "Todos tus mangas están en categorías ocultas.", Modifier.padding(18.dp, 40.dp), pal.mut)
        if (list.isEmpty() && q.isNotEmpty() && hidden.isNotEmpty() && !s.app.hiddenOpen) Line("Mirar también en las ocultas", Modifier.padding(horizontal = 18.dp)) { s.task { s.unlock() } }
    } }
    val tags: @Composable (Rec) -> Unit = { m -> Tags(m, marks, here?.get(m.id) ?: 0, langs[m.str("source")]) }
    if (look == "list" || look == "full") Quick(label) { st -> LazyColumn(Modifier.fillMaxSize(), st, contentPadding = bottom()) { item { head() }; items(list, { it.id }, { look }) { m -> if (look == "list") ListRow(s, m, marks.play) { tags(m) } else FullManga(s, m, here?.get(m.id) ?: 0) { tags(m) } } } }
    else { val n = columns(s, "mangaCols"); QuickGrid(label) { st -> LazyVerticalGrid(gridOf(n, 104.dp), Modifier.fillMaxSize(), st, contentPadding = PaddingValues(14.dp, 6.dp, 14.dp, bottom().calculateBottomPadding()), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(if (look == "comfy") 16.dp else 12.dp)) {
        item(span = { GridItemSpan(maxLineSpan) }) { head() }; items(list, { it.id }, contentType = { look }) { m -> CoverCell(s, m, look, marks.play) { tags(m) } }
    } } }
}

/** Idioma de cada fuente. Solo se enciende el motor si falta alguna, y una vez. */
@Composable
private fun languages(s: Estado, all: List<Rec>): Map<String, String> {
    var turn by remember { mutableIntStateOf(0) }; val known = remember(turn, s.motores.sources.value) { (s.db.local("langs") as? JsonObject).orEmpty().mapValues { (it.value as? kotlinx.serialization.json.JsonPrimitive)?.content ?: "" } }
    LaunchedEffect(all) { if (all.any { s.manga.asks(it) && it.str("source") !in known } && !askedLangs) { askedLangs = true; runCatching { s.source("sources") }.getOrNull()?.let { l -> s.io { s.saveLangs((l as kotlinx.serialization.json.JsonArray).mapNotNull { it as? JsonObject }) }; turn++ } } }
    return known
}
private var askedLangs = false
fun Estado.saveLangs(l: List<Rec>) { val was = (db.local("langs") as? JsonObject).orEmpty(); val now = was + l.associate { it.id to j(it.str("lang") ?: "") }; if (now != was) db.setLocal("langs", JsonObject(now)) }
private fun short(l: String) = when (l) { "", "other" -> null; "all", "mul" -> "Varios"; else -> l.substringBefore('-').uppercase() }

/** Los números de encima de la portada. Sin «por leer», lo nuevo se sigue viendo. */
@Composable
private fun Tags(m: Rec, k: Marcas, here: Int, lang: String?) {
    val left = m.long("left").toInt(); val fresh = m.long("fresh").toInt()
    Row(Modifier.clip(MaterialTheme.shapes.extraSmall)) {
        if (k.left && left > 0) Tag("$left", if (fresh > 0) Color(0xFFC8720C) else pal.bar, "$left por leer" + if (fresh > 0) ", $fresh nuevos" else "") else if (fresh > 0) Tag("+$fresh", Color(0xFFC8720C), few(fresh, "nuevo", "nuevos"))
        if (k.here && here > 0) Tag("$here", Color(0xFF2F6B3A), few(here, "descargado", "descargados")); lang?.let(::short)?.let { if (k.lang) Tag(it, Color(0xFF4F5480), "Idioma: $it") }
    }
}
@Composable private fun Tag(t: String, c: Color, says: String) = Text(t, Modifier.background(c).padding(6.dp, 2.dp).semantics { contentDescription = says }, Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, lineHeight = 15.sp)

/** Abre por donde se iba, sin pasar por la ficha. */
fun Estado.goOn(id: String) = task {
    val (m, c) = io { val m = manga.lista.live(id); val by = manga.booksBy(id); val read = m?.strs("read")?.toHashSet().orEmpty(); m to m?.let { x -> inOrder(x).firstOrNull { !isRead(it, read, by[it.str("url")]) } } }
    if (m == null || c == null) toast("No queda ninguno por leer") else readChapter(m, c)
}
@Composable private fun Play(s: Estado, m: Rec, modifier: Modifier = Modifier) = Box(modifier.padding(6.dp).size(34.dp).clip(CircleShape).background(Color(0xCC000000)).clickable { s.goOn(m.id) }.semantics { contentDescription = "Seguir leyendo ${m.str("title")}" }, Alignment.Center) { Ico("play", Modifier.size(18.dp), Color.White, true) }
private fun under(s: Estado, m: Rec) = m.long("fresh").toInt().let { if (it > 0) few(it, "nuevo", "nuevos") else (if (s.manga.isHidden(m)) "Oculto · " else "") + (m.str("sourceName") ?: "") }

@Composable
private fun CoverCell(s: Estado, m: Rec, look: String, play: Boolean, tags: @Composable () -> Unit) = Column(Modifier.pick(s, listOf(m.id)) { s.openManga(m) }) {
    val title = m.str("title") ?: ""
    Box(Modifier.fillMaxWidth().aspectRatio(2f / 3)) {
        Pic(s, m.str("cover"), m.id, title, Modifier.fillMaxSize().then(if (look == "covers") Modifier.semantics { contentDescription = title } else Modifier), m.long("cov"))
        if (look == "compact") Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().clip(MaterialTheme.shapes.extraSmall).background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xD9000000)))).padding(start = 8.dp, end = if (play) 44.dp else 8.dp, top = 26.dp, bottom = 7.dp)) { Text(title, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis, lineHeight = 16.sp) }
        Box(Modifier.align(Alignment.TopStart).padding(5.dp)) { tags() }
        if (play && m.long("left") > 0 && s.picked.none) Play(s, m, Modifier.align(Alignment.BottomEnd))
    }
    if (look == "comfy") { Text(title, Modifier.padding(top = 6.dp), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis, lineHeight = 17.sp); under(s, m).let { if (it.isNotEmpty()) Small(it, lines = 1, color = if (m.long("fresh") > 0) pal.amber else pal.mut) } }
}
@Composable
private fun ListRow(s: Estado, m: Rec, play: Boolean, tags: @Composable () -> Unit) = Column(Modifier.background(pal.card)) {
    Row(Modifier.fillMaxWidth().pick(s, listOf(m.id)) { s.openManga(m) }.padding(14.dp, 7.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
        Pic(s, m.str("cover"), m.id, "", Modifier.size(40.dp, 58.dp), m.long("cov"))
        Column(Modifier.weight(1f)) { Text(m.str("title") ?: "", fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis); under(s, m).let { if (it.isNotEmpty()) Small(it, lines = 1, color = if (m.long("fresh") > 0) pal.amber else pal.mut) } }
        tags(); if (play && m.long("left") > 0 && s.picked.none) IconBtn("play", "Seguir leyendo ${m.str("title")}", tint = pal.acc) { s.goOn(m.id) }
    }
    HorizontalDivider(color = pal.line)
}
/** Como la completa de los libros: todo a la vista y lo que más se usa a un toque. */
@Composable
private fun FullManga(s: Estado, m: Rec, here: Int, tags: @Composable () -> Unit) = Column(Modifier.background(pal.card)) {
    val n = m.long("count").toInt(); val left = m.long("left").toInt()
    Row(Modifier.fillMaxWidth().pick(s, listOf(m.id)) { s.openManga(m) }.padding(start = 14.dp, end = 12.dp, top = 12.dp, bottom = 4.dp), Arrangement.spacedBy(14.dp)) {
        Box { Pic(s, m.str("cover"), m.id, m.str("title") ?: "", Modifier.size(78.dp, 114.dp), m.long("cov")); Box(Modifier.padding(4.dp)) { tags() } }
        Column(Modifier.weight(1f)) {
            Text(m.str("title") ?: "", fontSize = 16.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis, lineHeight = 21.sp)
            m.str("author")?.ifEmpty { null }?.let { Text(it, color = pal.mut, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            Small(listOfNotNull(m.str("status"), m.str("sourceName")).filter { it.isNotEmpty() }.joinToString(" · "), lines = 1)
            Small((if (n == 0) "Sin capítulos" else "Leídos ${n - left} de $n") + (if (here > 0) " · ${few(here, "descargado", "descargados")}" else "") + m.long("fresh").toInt().let { if (it > 0) " · ${few(it, "nuevo", "nuevos")}" else "" }, lines = 1, color = if (m.long("fresh") > 0) pal.amber else pal.mut)
            if (n > 0) Bar((n - left) / n.toFloat(), Modifier.padding(top = 7.dp))
            CompositionLocalProvider(LocalContentColor provides pal.mut) { Row(Modifier.offset(x = (-10).dp)) {
                if (left > 0) IconBtn("play", "Seguir leyendo ${m.str("title")}") { s.goOn(m.id) }; if (left > 0 && s.manga.asks(m)) IconBtn("save", "Descargar el siguiente") { s.manga.downloadNext(listOf(m.id), 1) }
                IconBtn("layers", "Categorías", m.strs("cats").isNotEmpty()) { s.mangaCats(listOf(m)) }; if (s.manga.asks(m)) IconBtn("sync", "Buscar capítulos nuevos") { s.manga.refreshAll(listOf(m.id)) }
            } }
        }
    }
    HorizontalDivider(color = pal.line)
}
