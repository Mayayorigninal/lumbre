package lumbre.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import lumbre.app.datos.BY_NAME
import lumbre.app.datos.Item
import lumbre.app.datos.fold
import lumbre.app.lector.cfiOf
import lumbre.app.manga.Dispositivo
import lumbre.app.manga.dailyExtensions
import lumbre.app.manga.extensions
import lumbre.nucleo.*
import java.util.Locale

// Sección «Manga» (app/js/manga/view.js): mi lista, novedades, calendario, fuentes, extensiones y la ficha de cada uno.

/** Una pantalla abierta dentro de «Manga». Guarda lo suyo para no volver a pedirlo al regresar. */
sealed class Pantalla(var title: String) { val key = "p${count++}"; private companion object { var count = 0 } }
class EnFuente(s: Estado, val source: Rec, var mode: String = "popular", query: String = "") : Pantalla(source.str("name") ?: "") {
    var query by mutableStateOf(query); var filters by mutableStateOf<List<Filtro>?>(null); val items = mutableStateListOf<Rec>(); var more by mutableStateOf(true); var error by mutableStateOf<String?>(null)
    private val st = s; private var page = 0; private var job: Job? = null; private var turn = 0
    fun again(mode: String) { this.mode = mode; items.clear(); page = 0; more = true; error = null; job?.cancel(); job = null; turn++; load() }
    fun load() {
        if (job?.isActive == true || !more) return; val mine = turn; error = null
        job = st.scope.launch { try {
            val r = st.source("browse", "source" to source["id"]!!, "type" to j(mode), "page" to j(page + 1), "query" to j(query), "filters" to JsonArray(if (mode == "search") changes(filters.orEmpty()) else emptyList())).jsonObject
            if (mine != turn) return@launch
            val known = items.mapTo(HashSet()) { it.str("url") }; page++; more = r.yes("more")
            items += r.objs("items").filter { known.add(it.str("url")) }.map { it.with("source" to source["id"]!!, "sourceName" to j(source.str("name"))) }
        } catch (e: CancellationException) { throw e } catch (e: Exception) { if (mine == turn) error = st.manga.why(e) } }
    }
}
/** Buscar en todas las fuentes; con `from`, para pasar ese manga a otra. */
class EnTodas(val query0: String, val from: Rec? = null) : Pantalla(if (from != null) "Cambiar de fuente" else "Todas las fuentes") {
    val rows = mutableStateListOf<Pair<Rec, List<Rec>>>(); var total by mutableStateOf(-1); var done by mutableStateOf(0); val bad = mutableStateListOf<String>(); var error by mutableStateOf<String?>(null); var job: Job? = null
}
class EnManga(val first: Rec) : Pantalla(first.str("title") ?: "") { var m by mutableStateOf(first); var loaded by mutableStateOf(false); var error by mutableStateOf<String?>(null); var asked = false }

/** Algo que se pide una vez y se conserva. */
class Load<T : Any>(private val s: Estado, private val f: suspend () -> T) {
    var value by mutableStateOf<T?>(null); private set
    var error by mutableStateOf<String?>(null); private set
    private var job: Job? = null
    fun put(v: T) { value = v }
    fun ask() { if (value == null && error == null && job?.isActive != true) again() }
    fun again() { job?.cancel(); error = null; job = s.scope.launch { try { value = f() } catch (e: CancellationException) { throw e } catch (e: Exception) { value = null; error = e.message ?: "$e" } } }
}
class Exts(val repos: List<Rec>, val items: List<Rec>, /** Las que tiene Mihon en este dispositivo. */ val others: List<Rec>)
/** Fuentes y extensiones ya cargadas. */
class Motores(s: Estado) {
    private var refresh = true
    val sources = Load(s) { s.source("sources").jsonArray.map { it.jsonObject } }
    val exts: Load<Exts> = Load(s) { val all = refresh; try { val repos = s.source("repos").jsonArray.map { it.jsonObject }; val l = s.io { s.manga.extensions(refresh && repos.isNotEmpty()) }; Exts(repos, l, s.source("others").jsonArray.map { it.jsonObject }).also { refresh = false } } finally { if (all && (sources.value != null || sources.error != null)) sources.again() } }
    /** Al volver a mirar: lo que Mihon haya instalado o quitado mientras tanto, sin preguntar a ningún repositorio. */
    suspend fun look(s: Estado) { val d = exts.value ?: return exts.ask(); val o = runCatching { s.source("others").jsonArray.map { it.jsonObject } }.getOrNull() ?: return; if (o != d.others && exts.value === d) exts.put(Exts(d.repos, d.items, o)) }
    fun reload(all: Boolean = false) { if (all) refresh = true; exts.again(); if (!all) sources.again() } // con `all`, las fuentes van después: puede haberse copiado una versión nueva de Mihon
}
suspend fun Estado.source(method: String, vararg p: Pair<String, JsonElement>): JsonElement = io { manga.motor.call(method, JsonObject(p.toMap())) }

private val TABS = listOf("list" to "Mi lista", "news" to "Actualizaciones", "here" to "En este dispositivo", "next" to "Próximos", "sources" to "Fuentes", "extensions" to "Extensiones")
private val ES = Locale.forLanguageTag("es")
fun langName(l: String?): String = when (l) { null -> ""; "all", "mul" -> "Varios idiomas"; "other" -> "Otros"; else -> Locale.forLanguageTag(l).getDisplayName(ES).ifEmpty { l } }
private fun Estado.langs(): Set<String> = prefs.localStr("mangaLangs")?.split(',')?.toSet() ?: setOf("es", "es-419", "all")
fun Estado.visibleSource(x: Rec) = visible(x)
private fun Estado.visible(x: Rec) = langs().let { x.str("lang") in it || x.str("lang") == "mul" && "all" in it } && (!x.yes("nsfw") || prefs.local("mangaAdult"))
private fun up(t: String) = t.replaceFirstChar { it.uppercase() }
fun few(n: Int, one: String, many: String) = "$n ${if (n == 1) one else many}"

@Composable
fun MangaView(s: Estado) {
    val keep = rememberSaveableStateHolder(); val top = s.trail.lastOrNull()
    BackHandler(top != null) { s.trail.removeAt(s.trail.lastIndex) }
    LaunchedEffect(Unit) { delay(1500); runCatching { s.io { s.manga.dailyExtensions() } } } // por si nadie busca capítulos solos
    Column(Modifier.fillMaxSize()) {
        s.manga.step?.let { Row(Modifier.fillMaxWidth().background(pal.card).padding(16.dp, 8.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) { CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp); Small(it, Modifier.weight(1f), lines = 1); if (s.manga.stoppable) TextButton({ s.manga.stop() }) { Text("Cancelar") } } }
        if (top == null) PrimaryScrollableTabRow(TABS.indexOfFirst { it.first == s.tab }, containerColor = pal.card, edgePadding = 0.dp) { for ((id, n) in TABS) Tab(s.tab == id, { s.tab = id; s.query = null }, text = { val c = s.manga.extNews.count; Text(if (id == "extensions" && c > 0) "$n ($c)" else n) }) }
        keep.SaveableStateProvider(top?.key ?: s.tab) {
            when (top) {
                is EnFuente -> SourceScreen(s, top); is EnTodas -> GlobalScreen(s, top); is EnComparar -> CompareScreen(s, top); is EnParejas -> PairScreen(s, top); is EnVarios -> ManyScreen(s, top); is EnManga -> MangaScreen(s, top)
                null -> when (s.tab) { "list" -> ListTab(s); "here" -> HereTab(s); "news" -> NewsTab(s); "next" -> NextTab(s); "sources" -> SourcesTab(s); else -> ExtensionsTab(s) }
            }
        }
    }
}

// ---- Piezas ----

@Composable fun Waiting(text: String) = Column(Modifier.fillMaxSize().padding(24.dp, 80.dp), Arrangement.spacedBy(14.dp), Alignment.CenterHorizontally) { CircularProgressIndicator(); Text(text, color = pal.mut) }
@Composable private fun Failed(error: String, more: (@Composable () -> Unit)? = null, retry: () -> Unit) = Empty("cloud", "No se pudo cargar", error) { Main("Reintentar", onClick = retry); more?.invoke() }
@Composable private fun Group(text: String, modifier: Modifier = Modifier) = Text(text, modifier.fillMaxWidth().padding(18.dp, 14.dp, 18.dp, 6.dp).semantics { heading() }, pal.acc, fontWeight = FontWeight.SemiBold)
@Composable fun Chips(content: @Composable RowScope.() -> Unit) = Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(12.dp, 4.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically, content)
@Composable private fun Finder(label: String, value: String = "", onGo: (String) -> Unit) {
    var v by rememberSaveable(value) { mutableStateOf(value) }
    OutlinedTextField(v, { v = it }, Modifier.fillMaxWidth().padding(14.dp, 8.dp), singleLine = true, placeholder = { Text(label) }, leadingIcon = { Ico("search") }, keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { onGo(v.trim()) }))
}
/** Portada de una fuente. Con `manga` se guarda para verla sin conexión. */
@Composable
fun Pic(s: Estado, ref: String?, manga: String?, title: String, modifier: Modifier, /** Cambia con la carátula propia. */ own: Long = 0) = Box(modifier.clip(MaterialTheme.shapes.extraSmall).background(Color(0xFF4F5480))) {
    val img = picture(manga?.let { "${coverKey(it)}#$ref#$own" } ?: ref ?: "") { if (manga == null && ref == null) null else if (ref == null) s.db.cover(coverKey(manga!!)) else s.manga.image(ref, manga) }
    if (img != null) Image(img, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) else Text(title, Modifier.padding(8.dp), Color.White, fontSize = 11.5.sp, lineHeight = 14.sp, overflow = TextOverflow.Ellipsis)
}
@Composable
private fun Cell(s: Estado, m: Rec, extra: String?, saved: Boolean, modifier: Modifier = Modifier, /** Con qué se marca; sin él, no se puede marcar. */ pick: String? = null, onClick: () -> Unit) = Column(if (pick != null) modifier.pick(s, listOf(pick), onOpen = onClick) else modifier.clickable(onClick = onClick)) {
    Pic(s, m.str("cover"), if (saved) m.id else null, m.str("title") ?: "", Modifier.fillMaxWidth().aspectRatio(2f / 3), m.long("cov"))
    Text(m.str("title") ?: "", Modifier.padding(top = 6.dp), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis, lineHeight = 17.sp)
    if (!extra.isNullOrEmpty()) Small(extra, lines = 1, color = if (m.long("fresh") > 0 && saved) pal.amber else pal.mut)
}
/** Resúmenes de los mangas seguidos que se pueden enseñar. Se releen solo cuando cambia alguno. */
@Composable
fun mangas(s: Estado): List<Rec>? { val v by s.db.mangas.collectAsState(); s.prefs.version.intValue; return produceState<List<Rec>?>(null, v, s.app.hiddenOpen) { value = withContext(Dispatchers.IO) { s.db.summaries().filter(s.manga::shown) } }.value }
fun Estado.openManga(m: Rec) { trail += EnManga(if (m.id.isEmpty()) m.with("id" to j(mangaId(m.str("source")!!, m.str("url")!!))) else m) }
private fun LazyGridScope.wide(content: @Composable () -> Unit) = item(span = { GridItemSpan(maxLineSpan) }) { content() }
@Composable private fun Grid(label: (Int) -> String? = { null }, content: LazyGridScope.() -> Unit) = QuickGrid(label) { st -> LazyVerticalGrid(GridCells.Adaptive(104.dp), Modifier.fillMaxSize(), st, contentPadding = PaddingValues(14.dp, 6.dp, 14.dp, bottom().calculateBottomPadding()), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(16.dp), content = content) }

// ---- Leer y descargar ----

fun Estado.readChapter(from: Rec, ch: Rec) = task {
    val (m, c) = io { manga.here.redirect(from, ch) }
    val full = io { manga.lista.live(m.id) ?: manga.lista.follow(m) } // sin seguirlo no habría dónde apuntar lo leído ni cuál es el siguiente
    // si ya está aquí se abre su archivo; si no, se lee de la web página a página
    val id = try { io { manga.ready(full, c) ?: manga.online(full, c).id } } catch (e: CancellationException) { throw e } catch (e: Exception) { throw Exception("No se pudo abrir el capítulo: ${e.message}", e) }
    // uno ya terminado empieza por el principio, no por su última página
    open(id, if ((io { db.get("books", id) }?.num("progress") ?: 0.0) >= .999) cfiOf(0) else null)
}
/** Al pasar de la última página de un capítulo, sigue con el siguiente. */
suspend fun Estado.nextChapter(b: Rec): Boolean {
    val m = b.str("manga")?.let { io { manga.lista.live(it) } } ?: return false; val url = b.str("chapter")!!
    io { manga.lista.markRead(m.id, listOf(url), true) }; manga.aniSync(4000)
    val c = manga.next(m, url); if (c == null) { toast("Has llegado al último capítulo"); return true }
    readChapter(m, c).join(); return true
}

// ---- Mi lista ----

/** El orden de fábrica no se mueve al leer: lo que hay de nuevo ya lo dice cada carátula y lo reúne «Actualizaciones». */
private val ORDERS = listOf("title" to "Título", "fresh" to "Con capítulos nuevos primero", "read" to "Última lectura", "added" to "Añadidos hace menos")
fun Estado.mangaOrder() = menu("Ordenar mi lista", ORDERS.map { (id, n) -> Option("sort", n, (prefs.localStr("mangaSort") ?: "title") == id) { prefs.saveLocal("mangaSort" to j(id)) } })
/** `opened`: cuándo se leyó cada uno por última vez. */
fun sortMangas(l: List<Rec>, how: String, opened: Map<String, Long> = emptyMap()): List<Rec> {
    val name = compareBy<Rec, String>(BY_NAME) { it.str("title") ?: "" }
    return l.sortedWith(when (how) { "fresh" -> compareByDescending<Rec> { it.long("fresh") > 0 }.then(name); "read" -> compareByDescending<Rec> { opened[it.id] ?: 0L }.then(name); "added" -> compareByDescending<Rec> { it.long("added") }.then(name); else -> name })
}

private const val NONE = "\n" // «sin categoría»; ningún nombre puede llevar un salto de línea
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ListTab(s: Estado) {
    val all = mangas(s) ?: return; val mg = s.manga; val q = fold(s.query ?: ""); val hidden = s.prefs.of("manga").strs("hidden")
    val names = mg.cats(all).filter { s.app.hiddenOpen || it !in hidden }; val hasCats = names.isNotEmpty() || hidden.isNotEmpty(); val loose = all.count { it.strs("cats").isEmpty() }
    val cat = s.prefs.localStr("mangaCat")?.takeIf { it in names || it == NONE && names.isNotEmpty() && loose > 0 }
    if (all.isEmpty() && hidden.isEmpty()) return Empty("book", "Tu lista está vacía", "Busca un manga en Fuentes y pulsa «Seguir». Si aún no tienes ninguna fuente, empieza por Extensiones.") { Main("Ir a Extensiones") { s.tab = "extensions" }; Line("Traer mi copia de Mihon o Kotatsu") { s.pickMihon() } }
    // al buscar por título se mira en toda la lista; las ocultas nunca salen en «Todos»
    val how = s.prefs.localStr("mangaSort") ?: "title"; val opened = remember(s.items, how) { if (how != "read") emptyMap() else HashMap<String, Long>().apply { for (b in s.items.orEmpty()) b.manga?.let { this[it] = maxOf(this[it] ?: 0L, b.opened) } } }
    val list = remember(all, q, cat, hidden, how, opened) { all.filter { m -> q in fold(m.str("title") ?: "") && (q.isNotEmpty() || when (cat) { null -> !mg.isHidden(m); NONE -> m.strs("cats").isEmpty(); else -> cat in m.strs("cats") }) }.let { sortMangas(it, how, opened) } }
    val pick = { id: String? -> s.prefs.saveLocal("mangaCat" to (if (id == null) JsonNull else j(id))) }
    val each = remember(list) { list.map { listOf(it.id) } }; SideEffect { s.picked.all = each }
    Grid({ i -> list.getOrNull(i - 1)?.let { when { how == "read" -> (opened[it.id] ?: 0L).let { t -> if (t > 0) monthOf(t) else "Sin abrir" }; how == "added" -> monthOf(it.long("added")); how == "fresh" && it.long("fresh") > 0 -> "Con novedades"; else -> letterOf(it.str("title") ?: "") } } }) {
        wide { Column {
            Chips { Chip("Buscar capítulos nuevos", icon = "sync") { mg.refreshAll() }; Chip("Avisos") { s.autoSheet() }; Chip("AniList") { s.aniSheet() }; Chip("Copia de Mihon o Kotatsu") { s.pickMihon() }; Chip("Cambiar de fuente") { s.trail += EnVarios() }; if (!hasCats) Chip("Categorías") { s.catsSheet() } }
            if (hasCats && q.isEmpty()) Chips {
                Chip("Todos (${all.count { !mg.isHidden(it) }})", cat == null) { pick(null) }
                for (n in names) Chip("$n (${all.count { n in it.strs("cats") }})", cat == n, if (n in hidden) "lock" else null) { pick(n) }
                if (loose > 0 && names.isNotEmpty()) Chip("Sin categoría ($loose)", cat == NONE) { pick(NONE) }
                if (hidden.isNotEmpty()) Chip(if (s.app.hiddenOpen) "Cerrar ocultas" else "Ocultas", icon = "lock") { if (s.app.hiddenOpen) s.closeHidden() else s.task { if (s.unlock()) pick(hidden.first()) } }
                if (hidden.isNotEmpty() && s.app.hiddenOpen) Chip(if (mg.hasPin) "PIN" else "Poner PIN") { s.pinMenu() }
                Chip("Organizar") { s.catsSheet() }
            }
            if (list.isEmpty()) Text(if (q.isNotEmpty()) "Sin resultados" else if (cat != null) "Esta categoría está vacía. Añade mangas desde «Organizar» o desde la ficha de cada uno." else "Todos tus mangas están en categorías ocultas.", Modifier.padding(18.dp, 40.dp), pal.mut)
            if (list.isEmpty() && q.isNotEmpty() && hidden.isNotEmpty() && !s.app.hiddenOpen) Line("Mirar también en las ocultas", Modifier.padding(horizontal = 18.dp)) { s.task { s.unlock() } }
        } }
        items(list, { it.id }) { m -> Cell(s, m, m.long("fresh").toInt().let { if (it > 0) few(it, "nuevo", "nuevos") else (if (mg.isHidden(m)) "Oculto · " else "") + (m.str("sourceName") ?: "") }, true, pick = m.id) { s.openManga(m) } }
    }
}

// ---- En este dispositivo ----

/** Lo descargado con Mihon y Kotatsu, agrupado por serie (manga/Dispositivo.kt). */
@Composable
private fun HereTab(s: Estado) {
    var turn by remember { mutableIntStateOf(0) }; val q = fold(s.query ?: "")
    val all by produceState<List<Serie>?>(null, turn) { value = withContext(Dispatchers.IO) { s.manga.here.series() }.sortedWith(compareBy(BY_NAME) { it.title }) }
    if (!s.app.files.allowed()) return Empty("folder", "Falta un permiso", "Para encontrar lo que ya tienes descargado, Android tiene que darle a Lumbre acceso al almacenamiento.") { Main("Permitir acceso") { s.task { if (s.askStorage()) { s.manga.here.forget(); turn++ } } } }
    val l = all ?: return Waiting("Buscando en tus carpetas…"); val again = { s.manga.here.forget(); turn++ }
    if (l.isEmpty()) return Empty("folder", "Nada descargado con otras apps", "Aquí aparecen los capítulos que tengas de Mihon y de Kotatsu, para leerlos sin bajarlos otra vez. ¿Falta lo de Kotatsu? $KOTATSU_HIDDEN") { Line("Volver a buscar") { again() } }
    val v by s.db.mangas.collectAsState(); s.prefs.version.intValue
    val pairs by produceState<Map<String, Dispositivo.Pair>?>(null, l, v) { value = withContext(Dispatchers.IO) { s.manga.here.pairs().sortedBy { it.sure }.associateBy { it.serie.url } } }; val by = pairs ?: return
    // lo oculto tampoco se enseña aquí
    val off by produceState<Set<String>?>(null, l, v, s.prefs.version.intValue, s.app.hiddenOpen) { value = withContext(Dispatchers.IO) { s.manga.hiddenSeries() } }; val no = off ?: return
    val list = remember(l, q, no) { l.filter { q in fold(it.title) && it.url !in no } }
    val each = remember(list) { list.map { listOf(it.url) } }; SideEffect { s.picked.all = each }
    Grid({ i -> list.getOrNull(i - 1)?.let { letterOf(it.title) } }) {
        wide { Column { Chips { Chip("Volver a buscar", icon = "sync") { again() }; if (list.isNotEmpty()) Chip("Ocultar series", icon = "lock") { s.hideSheet(l.filter { it.url !in no }) } }; Small("Se leen donde están: Lumbre no los copia ni los borra. Lo que leas aquí no se marca en la otra app.", Modifier.padding(6.dp, 4.dp)); if (l.none { it.app == "Kotatsu" }) Small("¿Falta lo de Kotatsu? $KOTATSU_HIDDEN", Modifier.padding(6.dp, 4.dp)) } }
        items(list, { it.url }) { x -> val p = by[x.url]; Cell(s, remember(x) { x.card() }, "${if (p == null) x.app else if (p.sure) "En tu lista" else "¿Está en tu lista?"} · ${few(x.chapters.size, "capítulo", "capítulos")}", false, pick = x.url) { s.openManga(if (p?.sure == true) p.manga else x.card()) } }
    }
}

private const val KOTATSU_HIDDEN = "Lo guarda en una carpeta privada que Android no deja leer a otras apps. En Kotatsu, ve a Ajustes → Descargas → Carpeta de descargas y elige una tuya: se verá lo que descargues desde entonces."

// ---- Actualizaciones y próximos ----

/** Un capítulo recién salido. `book`: su libro, si ya se abrió o se descargó. */
class Nuevo(val m: Rec, val c: Rec, val book: String?, val here: Boolean, val read: Boolean, val progress: Float) { val key = "${m.id}#${c.str("url")}"; val url get() = c.str("url")!! }
/** Los mangas de unos cuantos, enteros, con sus capítulos en orden de lectura. */
suspend fun Estado.whole(l: List<Nuevo>): List<Pair<Rec, List<Rec>>> = io { l.groupBy { it.m.id }.mapNotNull { (id, x) -> manga.lista.live(id)?.let { m -> val u = x.mapTo(HashSet()) { it.url }; m to inOrder(m).filter { it.str("url") in u } } } }
fun Estado.fetchNews(l: List<Nuevo>) = task { for ((m, c) in whole(l)) manga.download(m, c) }
/** Lo que ha ido saliendo, por días, como «Actualizaciones» de Mihon: carátula, punto en lo que falta por leer y por dónde se iba. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NewsTab(s: Estado) {
    val all = mangas(s) ?: return; val q = fold(s.query ?: ""); s.prefs.version.intValue; val unread = s.prefs.local("newsUnread"); val saved = s.prefs.local("newsHere")
    val every = remember(all, s.items, s.here) {
        val books = s.items.orEmpty().filter { it.manga != null && !it.trash }.associateBy { "${it.manga}#${it.chapter}" }
        all.flatMap { m -> m.objs("news").map { c -> val b = books["${m.id}#${c.str("url")}"]; Nuevo(m, c, b?.id, b != null && b.id in s.here, c.yes("read") || b != null && (b.done || b.progress > .98f), b?.progress ?: 0f) } }.distinctBy { it.key }.sortedByDescending { it.c.long("t") }.take(500)
    }
    val list = remember(every, q, unread, saved) { every.filter { x -> !(unread && x.read) && !(saved && !x.here) && q in fold("${x.m.str("title")} ${x.c.str("name")}") } }; val left = list.filter { !it.read && !it.here && s.manga.asks(it.m) }
    val each = remember(list) { list.map { listOf(it.key) } }; SideEffect { s.picked.all = each; s.news = every }
    // `rows` lleva también los días, para que la barra lateral cuente bien
    val rows = remember(list) { list.groupBy { startOf(it.c.long("t")) }.flatMap { (d, l) -> listOf<Any>(d) + l } }
    var turning by remember { mutableStateOf(false) }; if (turning) LaunchedEffect(Unit) { delay(1000); turning = false } // la búsqueda dura más: por dónde va lo dice la franja de arriba
    PullToRefreshBox(turning, { turning = true; s.manga.refreshAll() }, Modifier.fillMaxSize()) { Quick({ i -> rows.getOrNull(i - 1)?.let { up(dayName(if (it is Nuevo) startOf(it.c.long("t")) else it as Long)) } }) { st -> LazyColumn(Modifier.fillMaxSize(), st, contentPadding = bottom()) {
        item { Column {
            Chips { Chip("Buscar capítulos nuevos", icon = "sync") { s.manga.refreshAll() }; Chip("Sin leer", unread) { s.prefs.saveLocal("newsUnread" to j(!unread)) }; Chip("Descargados", saved) { s.prefs.saveLocal("newsHere" to j(!saved)) }; if (left.isNotEmpty()) Chip("Descargar los que faltan (${left.size})", icon = "save") { s.fetchNews(left) }; Chip("Avisos") { s.autoSheet() } }
            val last = remember(all, s.manga.step) { s.manga.lastSearch() }; if (last > 0) Small("Última búsqueda: ${ago(last)}", Modifier.padding(18.dp, 4.dp))
            if (list.isEmpty()) Text(if (q.isNotEmpty() || unread || saved) "Nada coincide con lo que has elegido." else "Nada nuevo por ahora. Aquí aparecerán los capítulos que vayan saliendo de los mangas que sigues.", Modifier.padding(24.dp, 60.dp), pal.mut)
        } }
        items(rows, { if (it is Nuevo) it.key else "$it" }, { it is Nuevo }) { x -> if (x is Nuevo) NewsRow(s, x) else Group(up(dayName(x as Long))) }
    } } }
}
/** «hace 5 minutos», «hace 2 horas» o la fecha. */
private fun ago(t: Long): String { val m = ((System.currentTimeMillis() - t) / 60_000).toInt(); return if (m < 1) "ahora mismo" else if (m < 60) "hace ${few(m, "minuto", "minutos")}" else if (m < 24 * 60) "hace ${few(m / 60, "hora", "horas")}" else date(t) }
@Composable
private fun NewsRow(s: Estado, x: Nuevo) {
    val title = x.m.str("title") ?: ""; val name = x.c.str("name") ?: ""; val c = if (x.read) pal.mut else pal.fg
    Row(Modifier.fillMaxWidth().pick(s, listOf(x.key)) { s.task { val (m, l) = s.whole(listOf(x)).firstOrNull() ?: return@task; l.firstOrNull()?.let { s.readChapter(m, it) } } }.heightIn(min = 64.dp).padding(18.dp, 6.dp, 4.dp, 6.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
        // con algo marcado, la carátula marca como el resto de la fila
        Pic(s, x.m.str("cover"), x.m.id, "", Modifier.size(52.dp).then(if (s.picked.none) Modifier.clickable { s.openManga(x.m) }.semantics { contentDescription = "Ver $title" } else Modifier), x.m.long("cov"))
        Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
            Text(title, color = c, fontWeight = if (x.read) null else FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (!x.read) Box(Modifier.padding(end = 6.dp).size(8.dp).clip(androidx.compose.foundation.shape.CircleShape).background(pal.amber).semantics { contentDescription = "Sin leer" })
                Small(name + if (!x.read && x.progress > 0) " · leído ${pct(x.progress)}" else "", color = c, lines = 1)
            }
        }
        if (x.here) Ico("check", Modifier.padding(12.dp).semantics { contentDescription = "Descargado" }, pal.acc) else if (s.manga.asks(x.m) && s.picked.none) IconBtn("save", "Descargar $title, $name", tint = pal.mut) { s.fetchNews(listOf(x)) }
    }
}
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ChapterRow(icon: String, title: String, sub: String, read: Boolean, onClick: () -> Unit, menu: () -> Unit) = Row(Modifier.fillMaxWidth().combinedClickable(onLongClick = menu, onClick = onClick).padding(18.dp, 6.dp, 4.dp, 6.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
    Ico(icon, tint = pal.mut); Column(Modifier.weight(1f)) { Text(title, color = if (read) pal.mut else pal.fg, fontWeight = if (read) null else FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis); if (sub.isNotEmpty()) Small(sub, lines = 1) }
    IconBtn("more", "Opciones de $title", tint = pal.mut, onClick = menu)
}

/** Calendario con lo previsto para cada manga de la lista. */
@Composable
private fun NextTab(s: Estado) {
    val all = mangas(s) ?: return; val q = fold(s.query ?: ""); val now = remember(all) { System.currentTimeMillis() }
    if (all.isEmpty()) return Empty("clock", "Nada previsto", "Cuando sigas un manga verás aquí cuándo se espera su próximo capítulo.")
    val groups = remember(all, q) {
        val l = all.filter { q in fold(it.str("title") ?: "") }.map { it to forecast(it, now) }; val (dated, rest) = l.partition { it.second.next != null }
        dated.sortedBy { it.second.next }.groupBy { (_, f) -> if (f.next!! < startOf(now)) "Se esperaban ya" else up(dayName(f.next!!, now)) } + rest.sortedBy { (_, f) -> if (f.ended) 2 else if (f.paused) 1 else 0 }.groupBy { (_, f) -> if (f.ended) "Terminados" else if (f.paused) "En pausa" else "Sin fecha prevista" }
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = bottom()) {
        item { Small("Fechas estimadas por el ritmo de los últimos capítulos.", Modifier.padding(18.dp, 10.dp)) }
        for ((k, l) in groups) { item(k) { Group(k) }; items(l, { it.first.id }) { (m, f) -> Row(Modifier.fillMaxWidth().clickable { s.openManga(m) }.padding(18.dp, 12.dp), Arrangement.spacedBy(12.dp)) { Text(m.str("title") ?: "", Modifier.weight(1f), fontWeight = FontWeight.SemiBold); Small(if (f.every > 0 && !f.ended) "cada ${if (f.every == 1) "día" else "${f.every} días"}" else m.str("status") ?: "") } } }
    }
}

// ---- Fuentes ----

@Composable
private fun SourcesTab(s: Estado) {
    val l = s.motores.sources; LaunchedEffect(Unit) { l.ask() }; val q = fold(s.query ?: "")
    l.error?.let { return Failed(it) { l.again() } }; val all = l.value ?: return Waiting("Cargando fuentes…")
    s.prefs.version.intValue; val list = all.distinctBy { it.id }.filter { s.visible(it) && q in fold(it.str("name") ?: "") }.sortedWith(compareBy(BY_NAME) { it.str("name") ?: "" })
    if (list.isEmpty()) return if (all.isNotEmpty()) Empty("search", "Ninguna fuente coincide", "Revisa los idiomas en Extensiones.") else Empty("layers", "Aún no hay fuentes", "Instala una extensión para tener de dónde leer.") { Main("Ir a Extensiones") { s.tab = "extensions" } }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = bottom()) {
        if (q.isEmpty()) item { Finder("Buscar un manga en todas las fuentes") { if (it.isNotEmpty()) s.trail += EnTodas(it) } }
        items(list, { it.str("id") ?: "" }) { x -> Row(Modifier.fillMaxWidth().clickable { s.trail += EnFuente(s, x) }.padding(18.dp, 10.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) { Pic(s, x.str("icon"), null, "", Modifier.size(36.dp)); Text(x.str("name") ?: "", Modifier.weight(1f), fontWeight = FontWeight.SemiBold); Small(langName(x.str("lang"))) } }
    }
}
@Composable
private fun SourceScreen(s: Estado, p: EnFuente) {
    LaunchedEffect(p) { if (p.items.isEmpty() && p.error == null) p.load() }
    val used = changes(p.filters.orEmpty()).size; val back = { if (p.query.isNotEmpty() || changes(p.filters.orEmpty()).isNotEmpty()) "search" else "popular" }
    val saved = mangas(s); val mine = remember(saved) { saved.orEmpty().mapTo(HashSet()) { it.id } }; SideEffect { s.picked.all = p.items.map { listOf(it.str("url") ?: "") } }
    Grid {
        wide { Column {
            Finder("Buscar en ${p.title}", p.query) { p.query = it; p.again(back()) }
            Chips {
                Chip("Populares", p.mode == "popular") { p.query = ""; p.filters = null; p.again("popular") }; if (p.source.yes("latest")) Chip("Novedades", p.mode == "latest") { p.query = ""; p.filters = null; p.again("latest") }
                Chip(if (used > 0) "Filtros ($used)" else "Filtros", used > 0) { s.task { val l = p.filters ?: s.source("filters", "source" to p.source["id"]!!).jsonArray.mapIndexed { i, x -> Filtro(x.jsonObject, listOf(i)) }; s.filterSheet(l, { p.filters = l; p.again(back()) }, { p.filters = null; p.again(back()) }) } }
                if (p.source.yes("config")) Chip("Ajustes") { s.prefSheet(p.source) { p.filters = null; p.again(back()) } }
            }
        } }
        items(p.items, { it.str("url") ?: "" }) { m -> Cell(s, m, "En tu lista".takeIf { mangaId(m.str("source")!!, m.str("url")!!) in mine }, false, pick = m.str("url")) { s.openManga(m) } }
        // al llegar aquí se pide la página siguiente
        wide { val e = p.error; if (e != null) Column(Modifier.padding(16.dp), Arrangement.spacedBy(10.dp)) { Text(e, color = pal.bad); Line("Reintentar") { p.load() } } else if (p.more) { LaunchedEffect(p.items.size, p.mode) { p.load() }; Box(Modifier.fillMaxWidth().padding(24.dp), Alignment.Center) { CircularProgressIndicator() } } else if (p.items.isEmpty()) Text("Sin resultados", Modifier.padding(24.dp), pal.mut) }
    }
}

private fun Estado.findEverywhere(p: EnTodas, query: String) {
    p.job?.cancel(); p.rows.clear(); p.bad.clear(); p.total = -1; p.done = 0; p.error = null
    p.job = scope.launch { try {
        val l = (motores.sources.value ?: source("sources").jsonArray.map { it.jsonObject }).distinctBy { it.id }.filter { visible(it) && it.str("id") != p.from?.str("source") }.sortedWith(compareBy(BY_NAME) { it.str("name") ?: "" }); p.total = l.size
        val left = ArrayDeque(l) // de cuatro en cuatro
        List(4) { launch { while (true) { val x = left.removeFirstOrNull() ?: break
            try { val r = source("browse", "source" to x["id"]!!, "type" to j("search"), "page" to j(1), "query" to j(query), "filters" to JsonArray(emptyList())).jsonObject.objs("items").distinctBy { it.str("url") }.take(20); if (r.isNotEmpty()) p.rows += x to r.map { it.with("source" to x["id"]!!, "sourceName" to j(x.str("name"))) } }
            catch (e: CancellationException) { throw e } catch (e: Exception) { p.bad += x.str("name") ?: "" }
            p.done++
        } } }.forEach { it.join() }
    } catch (e: CancellationException) { throw e } catch (e: Exception) { p.error = manga.why(e) } }
}
@Composable
private fun GlobalScreen(s: Estado, p: EnTodas) {
    LaunchedEffect(p) { if (p.job == null) s.findEverywhere(p, p.query0) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = bottom()) {
        item { Column {
            p.from?.let { Text("Elige en qué fuente seguir leyendo «${it.str("title")}».", Modifier.padding(18.dp, 12.dp, 18.dp, 0.dp)) }
            Finder("Buscar en todas las fuentes", p.query0) { if (it.isNotEmpty()) s.findEverywhere(p, it) }
            Small(p.error ?: when { p.total < 0 -> "Buscando…"; p.total == 0 -> if (p.from != null) "No hay otra fuente. Instala otra extensión y revisa los idiomas en Extensiones." else "Aún no hay fuentes. Instala una extensión."; p.done < p.total -> "Buscando: ${p.done} de ${p.total} fuentes"; else -> "${p.rows.size} de ${p.total} fuentes lo tienen" + if (p.bad.isNotEmpty()) " · sin respuesta: ${p.bad.joinToString(", ")}" else "" }, Modifier.padding(18.dp, 4.dp))
        } }
        items(p.rows, { it.first.str("id") ?: "" }) { (x, l) -> Column {
            Group("${x.str("name")} · ${langName(x.str("lang"))}", if (p.from == null) Modifier.clickable { s.trail += EnFuente(s, x, "search", p.query0) } else Modifier)
            LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) { items(l, { it.str("url") ?: "" }) { m -> Cell(s, m, null, false, Modifier.width(104.dp)) { if (p.from != null) s.moveTo(p.from, m) else s.openManga(m) } } }
        } }
    }
}
private fun Estado.joinTo(id: String, x: Serie, go: Boolean) = task {
    busy = "Uniendo…"; val n = try { io { manga.here.join(id, x, true); manga.here.files(manga.lista.live(id)!!).values.count { it in x.chapters } } } finally { busy = null }
    if (go) io { manga.lista.live(id) }?.let { if (trail.lastOrNull() is EnManga) trail.removeAt(trail.lastIndex); openManga(it) }
    toast(if (n > 0) "Unidos: ${few(n, "capítulo se abrirá", "capítulos se abrirán")} sin descargar" else "Unidos, pero ningún capítulo coincide por su número", n == 0)
}
/** Elegir a mano con qué manga de la lista va una serie del dispositivo. */
private fun Estado.joinSheet(m: Rec) = task {
    val x = io { manga.here.series() }.firstOrNull { it.url == m.str("url") } ?: return@task; val all = io { db.summaries().filter { it.str("source") != HERE && manga.shown(it) }.sortedWith(compareBy(BY_NAME) { it.str("title") ?: "" }) }
    if (all.isEmpty()) { toast("Tu lista está vacía"); return@task }
    val q = mutableStateOf("")
    sheet("Unir «${x.title}»", lazy = true) { close -> Column(Modifier.padding(horizontal = 20.dp)) {
        Small("Elige cuál es en tu lista. Sus capítulos se abrirán con estos archivos, y lo leído se juntará."); OutlinedTextField(q.value, { q.value = it }, Modifier.fillMaxWidth(), placeholder = { Text("Buscar en mi lista") }, singleLine = true); val f = fold(q.value)
        LazyColumn { items(all.filter { f in fold(it.str("title") ?: "") }, { it.id }) { t -> Column(Modifier.fillMaxWidth().clickable { close(); joinTo(t.id, x, true) }.padding(vertical = 10.dp)) { Text(t.str("title") ?: ""); Small(t.str("sourceName") ?: "", lines = 1) } } }
    } }
}
/** Esconder varias series del dispositivo de una vez. */
private fun Estado.hideSheet(l: List<Serie>) {
    val on = mutableStateMapOf<String, Boolean>(); val q = mutableStateOf("")
    sheet("Ocultar series", lazy = true, actions = { close -> val pick = l.filter { on[it.url] == true }
        Main(if (pick.isEmpty()) "Ocultar" else "Ocultar (${pick.size})", enabled = pick.isNotEmpty()) { close(); hideMangas { manga.hideSeries(pick) } }
    }) { Column(Modifier.padding(horizontal = 20.dp)) {
        Small("Dejarán de verse en Lumbre. Sus archivos no se tocan: la otra app los sigue enseñando."); OutlinedTextField(q.value, { q.value = it }, Modifier.fillMaxWidth(), placeholder = { Text("Buscar") }, singleLine = true); val f = fold(q.value); val see = l.filter { f in fold(it.title) }; val every = see.isNotEmpty() && see.all { on[it.url] == true }
        LazyColumn {
            item { Row(Modifier.fillMaxWidth().clickable { see.forEach { on[it.url] = !every } }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) { Text("Todas", Modifier.weight(1f), fontWeight = FontWeight.SemiBold); Checkbox(every, null, Modifier.padding(8.dp)) } }
            items(see, { it.url }) { x -> Row(Modifier.fillMaxWidth().clickable { on[x.url] = on[x.url] != true }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) { Column(Modifier.weight(1f)) { Text(x.title); Small(x.from, lines = 1) }; Checkbox(on[x.url] == true, null, Modifier.padding(8.dp)) } }
        }
    } }
}
/** Qué archivos de otras apps usa un manga, y separarlos. */
private fun Estado.ownSheet(m: Rec, l: List<Serie>, used: Set<Chapter>) = sheet("Del dispositivo") { close -> Column(Modifier.padding(horizontal = 20.dp), Arrangement.spacedBy(8.dp)) {
    Text("Estos capítulos se leen de los archivos de la otra app, sin descargarlos. Lumbre no los copia ni los borra.")
    for (x in l) { val n = x.chapters.count { it in used }; Text(x.from, fontWeight = FontWeight.SemiBold); Small(few(n, "capítulo", "capítulos") + (x.chapters.size - n).let { if (it > 0) " · ${few(it, "archivo sin usar", "archivos sin usar")}: no están en la lista o ya los tienes por otro lado" else "" })
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { if (n < x.chapters.size) Line("Ver sus archivos") { close(); openManga(x.card()) }; TextButton({ close(); task { io { manga.here.join(m.id, x, false) }; toast("Separados") } }) { Text("Separar") } } }
} }
fun Estado.moveTo(from: Rec, to: Rec, known: Rec? = null) = task {
    busy = "Comparando capítulos…"; val d = try { known ?: io { manga.lista.details(to) } } finally { busy = null }
    val old = io { manga.here.pin(from.id); manga.lista.live(from.id) } ?: throw Exception("Ese manga ya no está en tu lista"); val n = d.objs("chapters").size; if (n == 0) throw Exception("En esa fuente no tiene capítulos")
    val m = io { match(old, d.objs("chapters"), db.booksOf(old.id)) }
    val text = listOf("«${d.str("title")?.ifEmpty { null } ?: to.str("title")}» tiene ahí $n capítulos; en la fuente actual hay ${old.objs("chapters").size}.", if (m.total > 0) "Se reconocen ${m.kept} de los ${m.total} que has leído." else "", "Se conservan las categorías, AniList y lo descargado. El de la fuente actual saldrá de tu lista.").filter { it.isNotEmpty() }.joinToString(" ")
    if (!confirm("Pasar a ${to.str("sourceName")}", text, "Cambiar de fuente")) return@task
    val next = io { manga.lista.migrate(old, to, d) }
    // la ficha del manga anterior, que está debajo, pasa a ser la del nuevo
    val at = trail.indexOfFirst { it is EnManga && it.first.id == from.id || it is EnComparar && it.from.id == from.id }; if (at >= 0) while (trail.size > at) trail.removeAt(trail.lastIndex) else trail.removeAt(trail.lastIndex)
    (trail.lastOrNull() as? EnVarios)?.tries?.removeAll { it.m.id == from.id }; if (trail.lastOrNull() !is EnVarios) openManga(next); toast("Fuente cambiada")
}

// ---- Ficha de un manga ----

val DIRS = listOf("rtl" to "← Manga", "ltr" to "Cómic →", "strip" to "Tira ↓")
private fun Estado.loadManga(p: EnManga) { p.asked = true; p.error = null; scope.launch { try {
    val r = io { val x = manga.lista.refresh(manga.lista.live(p.first.id) ?: p.m); db.batch { manga.lista.live(p.first.id)?.let { if (it.long("fresh") > 0) manga.lista.saveSource(it.with("fresh" to j(0))) } }; x }
    p.m = r.manga; p.loaded = true
} catch (e: CancellationException) { throw e } catch (e: Exception) { p.error = manga.why(e) } } }
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MangaScreen(s: Estado, p: EnManga) {
    LaunchedEffect(p) { if (!p.asked) s.loadManga(p) }
    val v by s.db.mangas.collectAsState(); val mg = s.manga; s.prefs.version.intValue
    val saved by produceState<Pair<Rec?, Boolean>>(null to false, v) { value = withContext(Dispatchers.IO) { mg.lista.live(p.first.id) } to true }
    if (!saved.second) return; val rec = saved.first; val followed = rec != null; val m = rec ?: p.m
    if ("chapters" !in m || rec == null && !p.loaded) return p.error?.let { Failed(it) { s.loadManga(p) } } ?: Waiting("Cargando capítulos…")
    val books = remember(s.items) { s.items.orEmpty().filter { it.manga == m.id && !it.trash }.associateBy { it.chapter } }
    val list = remember(m) { inOrder(m) }; val read = remember(m) { m.strs("read").toHashSet() }
    val done = { c: Rec -> val b = books[c.str("url")]; c.str("url") in read || b != null && (b.done || b.progress > .98f) }
    val pending = list.firstOrNull { !done(it) }; val first = pending ?: list.firstOrNull(); val begun = list.any { done(it) || (books[it.str("url")]?.progress ?: 0f) > 0 }
    val shownCats = m.strs("cats").filter { s.app.hiddenOpen || it !in s.prefs.of("manga").strs("hidden") }
    val local = m.str("source") == HERE; val pairs by produceState(emptyList<Dispositivo.Pair>(), m, v, mg.here.turn.intValue) { value = withContext(Dispatchers.IO) { mg.here.pairs().filter { if (local) it.serie.url == m.str("url") else it.manga.id == m.id } } }
    val own by produceState(emptyMap<String, Chapter>(), m, pairs) { value = withContext(Dispatchers.IO) { mg.here.files(m) } }; val apps = remember(pairs) { pairs.filter { it.sure }.flatMap { p -> p.serie.chapters.map { it.file to p.serie.app } }.toMap() }
    val back = remember(list) { list.asReversed().distinctBy { it.str("url") } }
    Quick({ i -> back.getOrNull(i - 1)?.let { c -> numberOf(c)?.let { "Cap. ${plainNumber(it)}" } ?: c.long("date").takeIf { it > 0 }?.let(::monthOf) } }) { st -> LazyColumn(Modifier.fillMaxSize(), st, contentPadding = bottom()) {
        item { Column(Modifier.padding(16.dp), Arrangement.spacedBy(12.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Pic(s, m.str("cover"), if (followed) m.id else null, m.str("title") ?: "", Modifier.size(108.dp, 162.dp).then(if (followed) Modifier.clickable { s.coverMenu("mangas", m.id, m.str("title") ?: "") }.semantics { contentDescription = "Cambiar la carátula" } else Modifier), m.long("cov"))
                Column(Modifier.weight(1f), Arrangement.spacedBy(4.dp)) {
                    Text(m.str("title") ?: "", fontSize = 19.sp, fontWeight = FontWeight.SemiBold); Text(listOfNotNull(m.str("author"), m.str("artist")).filter { it.isNotEmpty() }.distinct().joinToString(", "), color = pal.mut)
                    Small(listOfNotNull(m.str("status"), m.str("sourceName")).filter { it.isNotEmpty() }.joinToString(" · ")); if (first != null) Main(if (pending == null) "Volver a empezar" else if (begun) "Continuar: ${first.str("name")}" else "Empezar a leer") { s.readChapter(m, first) }
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Chip(if (followed) "Siguiendo" else "Seguir", followed, "star") { s.task {
                    if (rec != null) { if (s.confirm("Dejar de seguir", "«${m.str("title")}» saldrá de tu lista. Los capítulos descargados se quedan en tu biblioteca.", "Dejar de seguir")) s.io { p.m = rec; p.loaded = true; mg.unfollow(rec) } } else { s.io { mg.lista.follow(m) }; s.askNotify() } } }
                if (followed) {
                    if (mg.ani.account()?.yes("token") == true) Chip(if ((m["track"] as? JsonObject)?.yes("id") == true) "En AniList" else "Enlazar AniList") { s.aniLink(m) }
                    if (own.isNotEmpty()) Chip("Del dispositivo: ${own.size}", icon = "folder") { s.ownSheet(m, pairs.filter { it.sure }.map { it.serie }, own.values.toSet()) }
                    if (mg.mode == "picked" && !local) Chip(if (m.yes("auto")) "Vigilado" else "Vigilar", m.yes("auto"), "clock") { s.task { s.io { mg.put(m.id, "auto" to j(!m.yes("auto"))) }; if (!m.yes("auto")) s.askNotify() } }
                    Chip(if (shownCats.isNotEmpty()) "Categorías: ${shownCats.joinToString(", ")}" else "Categorías") { s.mangaCats(listOf(m)) }; Chip("Cambiar de fuente") { s.trail += EnComparar(m) }
                }
            }
            if (local || followed) Row { val off = rec?.let(mg::isHidden) == true; Chip(if (off) "Dejar de ocultar" else "Ocultar", icon = "lock") { s.task {
                if (off) { s.io { mg.unhide(m.id) }; s.toast("Ya se ve en tu lista"); return@task }
                // se pregunta: con dos toques seguidos en la lista, el segundo podía caer aquí y el manga «desaparecía»
                if (!s.confirm("Ocultar", "«${m.str("title")}» dejará de verse en tu lista, también al buscar. No se borra: lo encontrarás en «Ocultas», dentro de «Mi lista».", "Ocultar")) return@task
                s.hideMangas { val x = if (local) mg.here.series().firstOrNull { it.url == m.str("url") } else null; if (x != null) mg.hideSeries(listOf(x)) else { val l = mg.hide(listOf(m.id)); { l.forEach(mg::unhide) } } }.join()
                if (!s.app.hiddenOpen && s.trail.lastOrNull() is EnManga) s.trail.removeAt(s.trail.lastIndex)
            } } }
            if (followed && m.str("source") in mg.extNews.oldSources) Surface(color = pal.card, shape = MaterialTheme.shapes.medium) { Column(Modifier.fillMaxWidth().padding(14.dp, 10.dp), Arrangement.spacedBy(6.dp)) {
                Text("Nadie mantiene ya esta fuente", fontWeight = FontWeight.SemiBold); Small("Su repositorio ha retirado la extensión de «${m.str("sourceName")}». Puede seguir funcionando un tiempo, pero cuando la web cambie dejará de cargar."); Line("Cambiar de fuente") { s.trail += EnComparar(m) }
            } }
            if (local && pairs.none { it.sure }) Row { Chip("Unir con un manga de mi lista", icon = "add") { s.joinSheet(m) } }
            for (p in pairs) if (!p.sure && s.manga.shown(p.manga)) Surface(color = pal.card, shape = MaterialTheme.shapes.medium) { Column(Modifier.fillMaxWidth().padding(14.dp, 10.dp), Arrangement.spacedBy(4.dp)) {
                Text(if (local) "¿Es el mismo que tienes en tu lista?" else "¿Usar los que ya tienes descargados?", fontWeight = FontWeight.SemiBold)
                Small(if (local) "«${p.manga.str("title")}», de ${p.manga.str("sourceName")}. Si los unes, se leerá desde allí con estos archivos." else "Hay ${few(p.serie.chapters.size, "capítulo", "capítulos")} de «${p.serie.title}» de ${p.serie.from}. Podría ser otra traducción.")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Line("Sí, unir") { s.joinTo(p.manga.id, p.serie, local) }; TextButton({ s.task { s.io { mg.here.join(p.manga.id, p.serie, false) } } }) { Text("No es el mismo") } }
            } }
            m.str("description")?.ifEmpty { null }?.let { d -> var all by rememberSaveable { mutableStateOf(false) }; Text(d, Modifier.clickable { all = !all }, maxLines = if (all) Int.MAX_VALUE else 3, overflow = TextOverflow.Ellipsis); if (all && m.strs("genres").isNotEmpty()) Small(m.strs("genres").joinToString(" · ")) }
            Segment(DIRS, m.str("dir") ?: "rtl") { d -> if (!followed) p.m = p.m.with("dir" to j(d)); s.task { s.io { mg.direct(JsonObject(mapOf("id" to j(""), "manga" to j(m.id))), d) } } }
            p.error?.let { Small("No se han podido buscar capítulos nuevos: $it", color = pal.bad) }
            if (!local) Small(describe(forecast(m))); Small(few(list.size, "capítulo", "capítulos"))
        }; HorizontalDivider(color = pal.line) }
        items(back, { it.str("url") ?: "" }) { c ->
            val b = books[c.str("url")]; val mine = own[c.str("url")]; val here = b != null && b.id in s.here || mine != null; val r = done(c); val at = list.indexOf(c)
            ChapterRow(if (r) "check" else if (here && !local) "save" else "book", c.str("name") ?: "", listOfNotNull(c.long("date").takeIf { it > 0 }?.let(::date), c.str("group")?.ifEmpty { null }, (mine?.let { "descargado en ${apps[it.file] ?: "el dispositivo"}" } ?: "descargado").takeIf { here && !local }, b?.progress?.takeIf { !r && it > 0 }?.let { "leído ${pct(it)}" }).joinToString(" · "), r, { s.readChapter(m, c) }) {
                s.menu(c.str("name") ?: "", listOf(Option("book", "Leer") { s.readChapter(m, c) }, if (here || local) null else Option("save", "Descargar") { mg.download(m, listOf(c)) }, if (local) null else Option("save", "Descargar este y los 10 siguientes") { mg.download(m, list.drop(at).take(11)) },
                    if (followed) Option("check", if (r) "Marcar como no leído" else "Marcar como leído") { s.task { s.io { mg.lista.markRead(m.id, listOf(c.str("url")!!), !r) } } } else null,
                    if (followed && at > 0) Option("check", "Marcar los anteriores como leídos") { s.task { s.io { mg.lista.markRead(m.id, list.take(at).mapNotNull { it.str("url") }, true) } } } else null,
                    if (here && !local && mine == null) Option("trash", "Borrar la descarga") { s.task { s.io { s.db.dropFile(b!!.id) } } } else null))
            }
        }
    } }
}

// ---- Extensiones y repositorios ----

@Composable
private fun ExtensionsTab(s: Estado) {
    val l = s.motores.exts; androidx.lifecycle.compose.LifecycleResumeEffect(Unit) { val j = s.scope.launch { s.motores.look(s) }; onPauseOrDispose { j.cancel() } }; val q = fold(s.query ?: "")
    l.error?.let { return Failed(it, { Line("Ajustes de manga") { s.mangaSettings(emptyList()) } }) { l.again() } }; val d = l.value ?: return Waiting("Cargando extensiones…")
    s.prefs.version.intValue; val all = d.items.filter { q in fold(it.str("name") ?: "") }.sortedWith(compareBy(BY_NAME) { it.str("name") ?: "" })
    val fresh = all.filter { it.yes("installed") && it.yes("update") }; val bring = d.others.filter { !it.yes("installed") }
    val groups = listOf("Con actualización" to fresh, "Sin mantenimiento" to all.filter { it.yes("installed") && it.yes("obsolete") }, "Instaladas" to all.filter { it.yes("installed") && !it.yes("update") && !it.yes("obsolete") }, "Disponibles" to all.filter { !it.yes("installed") && !it.yes("obsolete") && s.visible(it) })
    LazyColumn(Modifier.fillMaxSize(), contentPadding = bottom()) {
        item { Chips { Chip("Añadir repositorio", icon = "add") { s.task { s.addRepo() } }; for (r in d.repos) Chip(r.str("name") ?: "") { s.repoMenu(r) }; if (d.repos.isNotEmpty()) Chip("Actualizar lista") { s.motores.reload(true) }; if (bring.isNotEmpty() && s.prefs.local("mihonAsked")) Chip("Traer de Mihon (${bring.size})") { s.bringSheet(bring) }; Chip("Ajustes", icon = "gear") { s.mangaSettings(d.items) } } }
        if (bring.isNotEmpty() && !s.prefs.local("mihonAsked")) item { Surface(Modifier.padding(16.dp, 6.dp), color = pal.card, shape = MaterialTheme.shapes.medium) { Column(Modifier.fillMaxWidth().padding(16.dp, 12.dp), Arrangement.spacedBy(8.dp)) {
            Text(few(bring.size, "extensión de Mihon en este dispositivo", "extensiones de Mihon en este dispositivo"), fontWeight = FontWeight.SemiBold); Small("Lumbre puede usarlas sin que las instales otra vez. Se copian, así que seguirán aunque quites Mihon, y cuando Mihon las actualice se actualizarán aquí.")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Main("Traerlas") { s.bringSheet(bring) }; TextButton({ s.prefs.saveLocal("mihonAsked" to j(true)) }) { Text("Ahora no") } }
        } } }
        if (d.repos.isEmpty() && d.items.none { it.yes("installed") }) item { Column(Modifier.padding(24.dp, 40.dp), Arrangement.spacedBy(12.dp)) { Text("Añade un repositorio", fontSize = 19.sp, fontWeight = FontWeight.SemiBold); Text("Lumbre no trae ninguno. Pega la dirección de un repositorio de extensiones de Mihon para ver qué ofrece.", color = pal.mut) } }
        for ((n, x) in groups) if (x.isNotEmpty()) { item(n) { Row(verticalAlignment = Alignment.CenterVertically) { Box(Modifier.weight(1f)) { Group(n) }; if (x === fresh && fresh.size > 1) TextButton({ s.updateAll(fresh) }) { Text("Actualizar todas") } }; if (n == "Sin mantenimiento") Small("Su repositorio las ha retirado: dejarán de funcionar cuando cambie su web. En la ficha de cada manga puedes pasar a otra fuente.", Modifier.padding(18.dp, 0.dp, 18.dp, 6.dp)) }; items(x, { "$n${it.str("id")}" }) { e -> ExtRow(s, e) } }
    }
}
@Composable
private fun ExtRow(s: Estado, e: Rec) {
    var busy by remember { mutableStateOf(false) }
    val act = { method: String -> busy = true; s.task { try { s.source(method, "id" to e["id"]!!); s.motores.reload() } catch (x: CancellationException) { throw x } catch (x: Exception) { s.toast("${e.str("name")}: ${x.message}", true) } finally { busy = false } }; Unit }
    Row(Modifier.fillMaxWidth().padding(18.dp, 8.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
        Pic(s, e.str("icon"), null, "", Modifier.size(36.dp))
        Column(Modifier.weight(1f)) { Text(e.str("name") ?: "", fontWeight = FontWeight.SemiBold); Small(listOfNotNull(langName(e.str("lang")), e.str("version"), "adultos".takeIf { e.yes("nsfw") }, "sin repositorio: no se actualizará sola".takeIf { e.yes("alone") }).joinToString(" · ")) }
        if (busy) CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
        else if (e.yes("installed") && !e.yes("update")) TextButton({ s.task { if (s.confirm("Quitar extensión", "Se quitará «${e.str("name")}». Tu lista y lo descargado no cambian.", "Quitar")) act("uninstall") } }) { Text("Quitar") }
        else Line(if (e.yes("update")) "Actualizar" else "Instalar") { act("install") }
    }
}
private fun Estado.updateAll(l: List<Rec>) = task {
    val bad = ArrayList<String>()
    try { for ((i, e) in l.withIndex()) { busy = "Actualizando ${i + 1} de ${l.size}: ${e.str("name")}"; try { source("install", "id" to e["id"]!!) } catch (x: CancellationException) { throw x } catch (x: Exception) { bad += "${e.str("name")}: ${x.message}" } } } finally { busy = null; motores.reload() }
    if (bad.isEmpty()) toast("Extensiones actualizadas") else sheet("No se pudieron actualizar", dialog = true) { for (x in bad) Text(x) }
}
/** Copiar extensiones que Mihon instaló en el sistema. */
private fun Estado.bringSheet(l: List<Rec>) {
    val on = mutableStateMapOf<String, Boolean>().apply { for (x in l) this[x.id] = !x.yes("nsfw") || prefs.local("mangaAdult") }
    sheet("Traer de Mihon", lazy = true, actions = { close -> val pick = l.filter { on[it.id] == true }; Main(if (pick.isEmpty()) "Traer" else "Traer (${pick.size})", enabled = pick.isNotEmpty()) { close(); prefs.saveLocal("mihonAsked" to j(true)); task {
        busy = "Copiando extensiones…"; val r = try { source("adopt", "ids" to j(pick.map { it.id })).jsonObject } finally { busy = null }; motores.reload()
        val bad = r.strs("bad"); if (bad.isEmpty()) toast("Traídas: ${r.long("n")}") else sheet("Algunas no se han podido traer", dialog = true) { for (x in pick) if (x.id in bad) Text(x.str("name") ?: x.id) }
    } } }) { Column(Modifier.padding(horizontal = 20.dp)) {
        Small("Cada extensión es un programa hecho por otras personas. Trae solo las que ya usabas y te fíes de ellas.")
        LazyColumn { items(l, { it.id }) { x -> Row(Modifier.fillMaxWidth().clickable { on[x.id] = on[x.id] != true }.padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) { Column(Modifier.weight(1f)) { Text(x.str("name") ?: ""); Small(listOfNotNull(x.str("version"), "adultos".takeIf { x.yes("nsfw") }).joinToString(" · ")) }; Checkbox(on[x.id] == true, null, Modifier.padding(8.dp)) } } }
    } }
}
suspend fun Estado.addRepo(given: String? = null): Boolean {
    val url = given ?: prompt("Añadir repositorio", yes = "Continuar", label = "Dirección del repositorio") { if (Regex("^https?://\\S+$").matches(it)) null else "Escribe la dirección completa, por ejemplo https://…/index.min.json" } ?: return false
    if (!confirm("¿Confías en este repositorio?", "${android.net.Uri.parse(url).host} podrá ofrecerte extensiones. Cada una es un programa hecho por otras personas que se ejecutará en tu dispositivo: añade solo repositorios de los que te fíes. Lumbre no los revisa ni responde de su contenido.", "Añadir")) return false
    busy = "Leyendo el repositorio…"; try { source("addRepo", "url" to j(url)) } finally { busy = null }
    motores.reload(true); toast("Repositorio añadido"); return true
}
private fun Estado.repoMenu(r: Rec) = menu(r.str("name") ?: "", listOf(r.str("web")?.ifEmpty { null }?.let { w -> Option("book", "Abrir su página") { external(w) } }, Option("copy", "Copiar dirección") { copy(r.str("url") ?: "") },
    Option("trash", "Quitar repositorio") { task { if (confirm("Quitar repositorio", "Dejarás de recibir extensiones y actualizaciones de «${r.str("name")}».", "Quitar", true)) { source("removeRepo", "url" to r["url"]!!); motores.reload() } } }))
private fun Estado.mangaSettings(all: List<Rec>) = sheet("Ajustes de manga") { Column(Modifier.padding(horizontal = 20.dp)) {
    prefs.version.intValue; val on = langs(); val langs = remember { (all.mapNotNull { it.str("lang") } + on).distinct().sortedWith(compareBy(BY_NAME, ::langName)) }
    Toggle("Tener listo el capítulo siguiente", manga.local("mangaAhead")) { prefs.saveLocal("mangaAhead" to j(it)) }; Toggle("Mostrar contenido para adultos", prefs.local("mangaAdult")) { prefs.saveLocal("mangaAdult" to j(it)) }
    Text("Idiomas", Modifier.padding(top = 10.dp), pal.acc, fontWeight = FontWeight.SemiBold)
    for (x in langs) Toggle(langName(x), x in on) { v -> prefs.saveLocal("mangaLangs" to j((if (v) on + x else on - x).joinToString(","))) }
} }
