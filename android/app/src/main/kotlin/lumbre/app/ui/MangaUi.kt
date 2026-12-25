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
class EnFuente(s: Estado, val source: Rec, var mode: String = "popular", query: String = "", /** Se buscan los mangas de este autor. */ private var author: String? = null) : Pantalla(source.str("name") ?: "") {
    var query by mutableStateOf(query); var filters by mutableStateOf<List<Filtro>?>(null); val items = mutableStateListOf<Rec>(); var more by mutableStateOf(true); var error by mutableStateOf<String?>(null); /** Qué se ha buscado, si no es justo lo escrito. */ var note by mutableStateOf<String?>(null)
    private val st = s; private var page = 0; private var job: Job? = null; private var turn = 0; private var real = query
    fun again(mode: String) { this.mode = mode; author = null; note = null; items.clear(); page = 0; more = true; error = null; job?.cancel(); job = null; turn++; load() }
    fun load() {
        if (job?.isActive == true || !more) return; val mine = turn; error = null
        job = st.scope.launch { try {
            val ask: suspend (String, List<JsonObject>) -> Rec = { q, f -> st.source("browse", "source" to source["id"]!!, "type" to j(mode), "page" to j(page + 1), "query" to j(q), "filters" to JsonArray(if (mode == "search") f else emptyList())).jsonObject }
            val a = author; val by = if (page == 0 && a != null) st.authorFilter(source, a) else null; if (page == 0) real = if (by != null) "" else query
            var r = ask(real, changes(by ?: filters.orEmpty())); if (mine != turn) return@launch
            if (by != null) { if (r.objs("items").isNotEmpty()) { filters = by; query = ""; note = "Mangas de «$a»" } else { real = a!!; r = ask(real, emptyList()) } }
            if (page == 0 && mode == "search" && changes(filters.orEmpty()).isEmpty()) for (q in simpler(real, r.objs("items"))) { val x = extra { ask(q, emptyList()) } ?: break; if (mine != turn) return@launch; if (better(real, r, x)) { note = "Con lo que has escrito no salía. Se ha buscado «$q»."; r = x; real = q; break } }
            if (mine != turn) return@launch
            val known = items.mapTo(HashSet()) { it.str("url") }; page++; more = r.yes("more")
            items += r.objs("items").filter { known.add(it.str("url")) }.map { it.with("source" to source["id"]!!, "sourceName" to j(source.str("name"))) }
        } catch (e: CancellationException) { throw e } catch (e: Exception) { if (mine == turn) error = st.manga.why(e) } }
    }
}
/** Una pregunta de más: si falla, vale lo que ya se tenía. */
private suspend fun extra(f: suspend () -> Rec): Rec? = try { f() } catch (e: CancellationException) { throw e } catch (e: Exception) { null }
/** ¿Vale más la segunda respuesta? `x` se pidió sin los signos de `q`. */
private fun better(q: String, r: Rec, x: Rec) = x.objs("items").let { l -> l.isNotEmpty() && (r.objs("items").isEmpty() || l.any { titleMatch(q, it.str("title") ?: "") <= Parecido.LIKE }) }
/** Los filtros de una fuente con ese autor puesto; null si no tiene dónde escribirlo. */
private suspend fun Estado.authorFilter(x: Rec, name: String): List<Filtro>? {
    val l = try { source("filters", "source" to x["id"]!!).jsonArray.mapIndexed { i, f -> Filtro(f.jsonObject, listOf(i)) } } catch (e: CancellationException) { throw e } catch (e: Exception) { return null }
    val f = l.flatMap { listOf(it) + it.filters }.firstOrNull { it.type == "text" && asksAuthor(it.name) } ?: return null; f.value = j(name); return l
}
/** Buscar en todas las fuentes; con `from`, para pasar ese manga a otra; con `author`, lo escrito es quien lo hizo. */
class EnTodas(val query0: String, val from: Rec? = null, val author: Boolean = false) : Pantalla(if (from != null) "Cambiar de fuente" else "Todas las fuentes") {
    val rows = mutableStateListOf<Pair<Rec, List<Rec>>>(); var total by mutableStateOf(-1); var done by mutableStateOf(0); val bad = mutableStateListOf<String>(); var error by mutableStateOf<String?>(null); var job: Job? = null
}
/** La cola de descargas. */
class EnCola : Pantalla("Descargas")
class EnManga(val first: Rec) : Pantalla(first.str("title") ?: "") { var m by mutableStateOf(first); var loaded by mutableStateOf(false); var error by mutableStateOf<String?>(null); var asked = false }

/** Algo que se pide una vez y se conserva. */
class Load<T : Any>(private val s: Estado, private val f: suspend () -> T) {
    var value by mutableStateOf<T?>(null); private set
    var error by mutableStateOf<String?>(null); private set
    private var job: Job? = null
    fun put(v: T) { value = v }
    fun ask() { if (value == null && error == null && job?.isActive != true) again() }
    fun again() { job?.cancel(); error = null; job = s.scope.launch { try { value = f() } catch (e: CancellationException) { throw e } catch (e: Exception) { value = null; error = s.manga.why(e) } } }
}
class Exts(val repos: List<Rec>, val items: List<Rec>, /** Las que tiene Mihon en este dispositivo. */ val others: List<Rec>)
/** Fuentes y extensiones ya cargadas. */
class Motores(s: Estado) {
    private var refresh = true
    val sources = Load(s) { s.source("sources").jsonArray.map { it.jsonObject }.also { l -> s.io { s.saveLangs(l) } } }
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
        if (top == null) PrimaryScrollableTabRow(TABS.indexOfFirst { it.first == s.tab }, containerColor = pal.card, edgePadding = 0.dp) { for ((id, n) in TABS) Tab(s.tab == id, { s.tab = id; s.query = null }, text = { val c = s.manga.extNews.count; Text(if (id == "extensions" && c > 0) "$n ($c)" else n) }) }
        keep.SaveableStateProvider(top?.key ?: s.tab) {
            when (top) {
                is EnFuente -> SourceScreen(s, top); is EnTodas -> GlobalScreen(s, top); is EnComparar -> CompareScreen(s, top); is EnParejas -> PairScreen(s, top); is EnVarios -> ManyScreen(s, top); is EnCola -> QueueScreen(s); is EnManga -> MangaScreen(s, top)
                null -> when (s.tab) { "list" -> ListTab(s); "here" -> HereTab(s); "news" -> NewsTab(s); "next" -> NextTab(s); "sources" -> SourcesTab(s); else -> ExtensionsTab(s) }
            }
        }
    }
}

// ---- Piezas ----

@Composable fun Waiting(text: String) = Column(Modifier.fillMaxSize().padding(24.dp, 80.dp), Arrangement.spacedBy(14.dp), Alignment.CenterHorizontally) { CircularProgressIndicator(); Text(text, color = pal.mut) }
@Composable private fun Failed(error: String, more: (@Composable () -> Unit)? = null, retry: () -> Unit) = Empty("cloud", "No se pudo cargar", error) { Main("Reintentar", onClick = retry); more?.invoke() }
@Composable fun Group(text: String, modifier: Modifier = Modifier) = Text(text, modifier.fillMaxWidth().padding(18.dp, 14.dp, 18.dp, 6.dp).semantics { heading() }, pal.acc, fontWeight = FontWeight.SemiBold)
@Composable fun Chips(content: @Composable RowScope.() -> Unit) = Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(12.dp, 4.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically, content)
@Composable private fun Finder(label: String, value: String = "", onGo: (String) -> Unit) {
    var v by rememberSaveable(value) { mutableStateOf(value) }
    OutlinedTextField(v, { v = oneLine(it).trimStart() }, Modifier.fillMaxWidth().padding(14.dp, 8.dp), singleLine = true, placeholder = { Text(label) }, leadingIcon = { Ico("search") }, keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { onGo(v.trim()) }))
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
@Composable private fun Grid(s: Estado, label: (Int) -> String? = { null }, content: LazyGridScope.() -> Unit) = QuickGrid(label) { st -> LazyVerticalGrid(gridOf(columns(s, "mangaCols"), 104.dp), Modifier.fillMaxSize(), st, contentPadding = PaddingValues(14.dp, 6.dp, 14.dp, bottom().calculateBottomPadding()), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(16.dp), content = content) }

// ---- Leer y descargar ----

fun Estado.readChapter(from: Rec, ch: Rec) = task {
    val (m, c) = io { manga.here.redirect(from, ch) }
    if (app.incognito) return@task peek(m, c)
    val full = io { manga.lista.live(m.id) ?: manga.lista.follow(m) } // sin seguirlo no habría dónde apuntar lo leído ni cuál es el siguiente
    // si ya está aquí se abre su archivo; si no, se lee de la web página a página
    val id = try { io { manga.ready(full, c) ?: manga.online(full, c).id } } catch (e: CancellationException) { throw e } catch (e: Exception) { throw Exception("No se pudo abrir el capítulo: ${e.message}", e) }
    // uno ya terminado empieza por el principio, no por su última página
    open(id, if ((io { db.get("books", id) }?.num("progress") ?: 0.0) >= .999) cfiOf(0) else null)
}
/** Leer sin dejar rastro: ni se sigue el manga ni se guarda la ficha del capítulo. */
private suspend fun Estado.peek(m: Rec, c: Rec) {
    val full = io { manga.lista.live(m.id) } ?: m; val id = try { io { manga.ready(full, c) ?: manga.opened(full, c)?.id } } catch (e: CancellationException) { throw e } catch (e: Exception) { throw Exception("No se pudo abrir el capítulo: ${e.message}", e) }
    val b = if (id == null) manga.loose(full, c) else null; open(id ?: b!!.id, if (id != null && (io { db.get("books", id) }?.num("progress") ?: 0.0) >= .999) cfiOf(0) else null, full, b)
}
/** Al pasar de la última página de un capítulo, sigue con el siguiente. */
suspend fun Estado.nextChapter(b: Rec): Boolean {
    val m = b.str("manga")?.let { io { manga.lista.live(it) } ?: reading?.manga?.takeIf { x -> x.id == it } } ?: return false; val url = b.str("chapter")!!
    if (!app.incognito) { io { manga.lista.markRead(m.id, listOf(url), true) }; manga.aniSync(4000) }
    val c = manga.next(m, url); if (c == null) { toast("Has llegado al último capítulo"); return true }
    readChapter(m, c).join(); return true
}

// ---- En este dispositivo ----

/** Lo descargado con Mihon y Kotatsu, agrupado por serie (manga/Dispositivo.kt). */
@Composable
private fun HereTab(s: Estado) {
    var turn by remember { mutableIntStateOf(0) }; val q = Buscado(s.query ?: "")
    val all by produceState<List<Serie>?>(null, turn) { value = withContext(Dispatchers.IO) { s.manga.here.series() }.sortedWith(compareBy(BY_NAME) { it.title }) }
    if (!s.app.files.allowed()) return Empty("folder", "Falta un permiso", "Para encontrar lo que ya tienes descargado, Android tiene que darle a Lumbre acceso al almacenamiento.") { Main("Permitir acceso") { s.task { if (s.askStorage()) { s.manga.here.forget(); turn++ } } } }
    val l = all ?: return Waiting("Buscando en tus carpetas…"); val again = { s.manga.here.forget(); turn++ }
    if (l.isEmpty()) return Empty("folder", "Nada descargado con otras apps", "Aquí aparecen los capítulos que tengas de Mihon y de Kotatsu, para leerlos sin bajarlos otra vez. ¿Falta lo de Kotatsu? $KOTATSU_HIDDEN") { Line("Volver a buscar") { again() } }
    val v by s.db.mangas.collectAsState(); s.prefs.version.intValue
    val pairs by produceState<Map<String, Dispositivo.Pair>?>(null, l, v) { value = withContext(Dispatchers.IO) { s.manga.here.pairs().sortedBy { it.sure }.associateBy { it.serie.url } } }; val by = pairs ?: return
    // lo oculto tampoco se enseña aquí, ni abierto: está en su categoría de «Mi lista»
    val off by produceState<Set<String>?>(null, l, v, s.prefs.version.intValue, s.app.hiddenOpen) { value = withContext(Dispatchers.IO) { s.manga.hiddenSeries(true) } }; val no = off ?: return
    val list = remember(l, q, no) { l.filter { q.hits(it.title) && it.url !in no } }
    val each = remember(list) { list.map { listOf(it.url) } }; SideEffect { s.picked.all = each }
    Grid(s, { i -> list.getOrNull(i - 1)?.let { letterOf(it.title) } }) {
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
fun Estado.fetchNews(l: List<Nuevo>) = task { askTasks(); for ((m, c) in whole(l)) manga.download(m, c) }
/** Lo que ha ido saliendo, por días, como «Actualizaciones» de Mihon: carátula, punto en lo que falta por leer y por dónde se iba. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NewsTab(s: Estado) {
    val all = mangas(s) ?: return; val q = Buscado(s.query ?: ""); s.prefs.version.intValue; val unread = s.prefs.local("newsUnread"); val saved = s.prefs.local("newsHere")
    val every = remember(all, s.items, s.here) {
        val books = s.items.orEmpty().filter { it.manga != null && !it.trash }.associateBy { "${it.manga}#${it.chapter}" }
        all.flatMap { m -> m.objs("news").map { c -> val b = books["${m.id}#${c.str("url")}"]; Nuevo(m, c, b?.id, b != null && b.id in s.here, c.yes("read") || b != null && (b.done || b.progress > .98f), b?.progress ?: 0f) } }.distinctBy { it.key }.sortedByDescending { it.c.long("t") }.take(500)
    }
    val list = remember(every, q, unread, saved) { every.filter { x -> !(unread && x.read) && !(saved && !x.here) && q.hits("${x.m.str("title")} ${x.c.str("name")}") } }; val left = list.filter { !it.read && !it.here && s.manga.asks(it.m) }
    val each = remember(list) { list.map { listOf(it.key) } }; SideEffect { s.picked.all = each; s.news = every }
    // `rows` lleva también los días, para que la barra lateral cuente bien
    val rows = remember(list) { list.groupBy { startOf(it.c.long("t")) }.flatMap { (d, l) -> listOf<Any>(d) + l } }
    var turning by remember { mutableStateOf(false) }; if (turning) LaunchedEffect(Unit) { delay(1000); turning = false } // la búsqueda dura más: por dónde va lo dice la franja de arriba
    PullToRefreshBox(turning, { turning = true; s.manga.refreshAll() }, Modifier.fillMaxSize()) { Quick({ i -> rows.getOrNull(i - 1)?.let { up(dayName(if (it is Nuevo) startOf(it.c.long("t")) else it as Long)) } }) { st -> LazyColumn(Modifier.fillMaxSize(), st, contentPadding = bottom()) {
        item { Column {
            Chips { Chip("Buscar capítulos nuevos", icon = "sync") { s.manga.refreshAll() }; Chip("Sin leer", unread) { s.prefs.saveLocal("newsUnread" to j(!unread)) }; Chip("Descargados", saved) { s.prefs.saveLocal("newsHere" to j(!saved)) }; if (left.isNotEmpty()) Chip("Descargar los que faltan (${left.size})", icon = "save") { s.fetchNews(left) }; if (s.manga.cola.list.isNotEmpty()) Chip("Cola (${s.manga.cola.list.size})", icon = "list") { s.trail += EnCola() }; Chip("Avisos") { s.autoSheet() } }
            val last = remember(all, s.app.tareas.of("capitulos")) { s.manga.lastSearch() }; if (last > 0) Small("Última búsqueda: ${ago(last)}", Modifier.padding(18.dp, 4.dp))
            if (list.isEmpty()) Text(if (q.isNotEmpty() || unread || saved) "Nada coincide con lo que has elegido." else "Nada nuevo por ahora. Aquí aparecerán los capítulos que vayan saliendo de los mangas que sigues.", Modifier.padding(24.dp, 60.dp), pal.mut)
        } }
        items(rows, { if (it is Nuevo) it.key else "$it" }, { it is Nuevo }) { x -> if (x is Nuevo) NewsRow(s, x) else Group(up(dayName(x as Long))) }
    } } }
}
/** «hace 5 minutos», «hace 2 horas» o la fecha. */
fun ago(t: Long): String { val m = ((System.currentTimeMillis() - t) / 60_000).toInt(); return if (m < 1) "ahora mismo" else if (m < 60) "hace ${few(m, "minuto", "minutos")}" else if (m < 24 * 60) "hace ${few(m / 60, "hora", "horas")}" else date(t) }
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

// ---- Fuentes ----

@Composable
private fun SourcesTab(s: Estado) {
    val l = s.motores.sources; LaunchedEffect(Unit) { l.ask() }; val q = Buscado(s.query ?: "")
    l.error?.let { return Failed(it) { l.again() } }; val all = l.value ?: return Waiting("Cargando fuentes…")
    s.prefs.version.intValue; val list = all.distinctBy { it.id }.filter { s.visible(it) && q.hits(it.str("name") ?: "") }.sortedWith(compareBy(BY_NAME) { it.str("name") ?: "" })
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
    Grid(s) {
        wide { Column {
            Finder("Buscar en ${p.title}", p.query) { p.query = it; p.again(back()) }
            Chips {
                Chip("Populares", p.mode == "popular") { p.query = ""; p.filters = null; p.again("popular") }; if (p.source.yes("latest")) Chip("Novedades", p.mode == "latest") { p.query = ""; p.filters = null; p.again("latest") }
                Chip(if (used > 0) "Filtros ($used)" else "Filtros", used > 0) { s.task { val l = p.filters ?: s.source("filters", "source" to p.source["id"]!!).jsonArray.mapIndexed { i, x -> Filtro(x.jsonObject, listOf(i)) }; s.filterSheet(l, { p.filters = l; p.again(back()) }, { p.filters = null; p.again(back()) }) } }
                if (p.source.yes("config")) Chip("Ajustes") { s.prefSheet(p.source) { p.filters = null; p.again(back()) } }
            }
        } }
        p.note?.let { n -> wide { Small(n, Modifier.padding(6.dp, 4.dp)) } }
        items(p.items, { it.str("url") ?: "" }) { m -> Cell(s, m, "En tu lista".takeIf { mangaId(m.str("source")!!, m.str("url")!!) in mine }, false, pick = m.str("url")) { s.openManga(m) } }
        // al llegar aquí se pide la página siguiente
        wide { val e = p.error; if (e != null) Column(Modifier.padding(16.dp), Arrangement.spacedBy(10.dp)) { Text(e, color = pal.bad); Line("Reintentar") { p.load() } } else if (p.more) { LaunchedEffect(p.items.size, p.mode) { p.load() }; Box(Modifier.fillMaxWidth().padding(24.dp), Alignment.Center) { CircularProgressIndicator() } } else if (p.items.isEmpty()) Text("Sin resultados", Modifier.padding(24.dp), pal.mut) }
    }
}

private fun Estado.findEverywhere(p: EnTodas, query: String) {
    p.job?.cancel(); p.rows.clear(); p.bad.clear(); p.total = -1; p.done = 0; p.error = null
    p.job = scope.launch { try {
        val l = (motores.sources.value ?: source("sources").jsonArray.map { it.jsonObject }).distinctBy { it.id }.filter { visible(it) && it.str("id") != p.from?.str("source") }.sortedWith(compareBy(BY_NAME) { it.str("name") ?: "" }); p.total = l.size
        val left = ArrayDeque(l); val names = if (p.from != null && query == p.query0) namesOf(p.from) else listOf(query); val rank = HashMap<Rec, Triple<Boolean, Int, Double>>() // lo más parecido, arriba y en tu idioma. De cuatro en cuatro
        List(4) { launch { while (true) { val x = left.removeFirstOrNull() ?: break
            try { val ask: suspend (String, List<JsonObject>) -> Rec = { q, f -> source("browse", "source" to x["id"]!!, "type" to j("search"), "page" to j(1), "query" to j(q), "filters" to JsonArray(f)).jsonObject }
                val by = if (p.author && query == p.query0) authorFilter(x, query) else null; var got = ask(if (by != null) "" else query, by?.let(::changes).orEmpty()); if (by != null && got.objs("items").isEmpty()) got = ask(query, emptyList())
                if (by == null) simpler(query, got.objs("items")).firstOrNull()?.let { q -> extra { ask(q, emptyList()) }?.let { y -> if (better(query, got, y)) got = y } }
                val r = got.objs("items").distinctBy { it.str("url") }.take(20); if (r.isNotEmpty()) { val look = r.map { it to firstLook(names, it) }.sortedWith(compareBy({ it.second.first }, { -it.second.second })); p.rows += x to look.map { it.first.with("source" to x["id"]!!, "sourceName" to j(x.str("name"))) }; rank[x] = Triple(sameLang(x.str("lang"), Locale.getDefault().language) == false, look[0].second.first, -look[0].second.second); p.rows.sortWith(compareBy({ rank[it.first]?.second }, { rank[it.first]?.first }, { rank[it.first]?.third })) } }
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
            Group("${x.str("name")} · ${langName(x.str("lang"))}", if (p.from == null) Modifier.clickable { s.trail += EnFuente(s, x, "search", p.query0, p.query0.takeIf { p.author }) } else Modifier)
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
        Small("Elige cuál es en tu lista. Sus capítulos se abrirán con estos archivos, y lo leído se juntará."); OutlinedTextField(q.value, { q.value = oneLine(it).trimStart() }, Modifier.fillMaxWidth(), placeholder = { Text("Buscar en mi lista") }, singleLine = true); val f = Buscado(q.value)
        LazyColumn { items(all.filter { f.hits(it.str("title") ?: "") }, { it.id }) { t -> Column(Modifier.fillMaxWidth().clickable { close(); joinTo(t.id, x, true) }.padding(vertical = 10.dp)) { Text(t.str("title") ?: ""); Small(t.str("sourceName") ?: "", lines = 1) } } }
    } }
}
/** Esconder varias series del dispositivo de una vez. */
private fun Estado.hideSheet(l: List<Serie>) {
    val on = mutableStateMapOf<String, Boolean>(); val q = mutableStateOf("")
    sheet("Ocultar series", lazy = true, actions = { close -> val pick = l.filter { on[it.url] == true }
        Main(if (pick.isEmpty()) "Ocultar" else "Ocultar (${pick.size})", enabled = pick.isNotEmpty()) { close(); hideMangas { manga.hideSeries(pick) } }
    }) { Column(Modifier.padding(horizontal = 20.dp)) {
        Small("Dejarán de verse en Lumbre. Sus archivos no se tocan: la otra app los sigue enseñando."); OutlinedTextField(q.value, { q.value = oneLine(it).trimStart() }, Modifier.fillMaxWidth(), placeholder = { Text("Buscar") }, singleLine = true); val f = Buscado(q.value); val see = l.filter { f.hits(it.title) }; val every = see.isNotEmpty() && see.all { on[it.url] == true }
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
    val (m, rest) = io { val b = db.booksOf(old.id); val m = match(old, d.objs("chapters"), b); m to b.count { x -> x.id in here && x.str("chapter")?.let(m.urlOf) == null } }
    val text = listOf("«${d.str("title")?.ifEmpty { null } ?: to.str("title")}» tiene ahí $n capítulos; en la fuente actual hay ${old.objs("chapters").size}.", if (m.total > 0) "Se reconocen ${m.kept} de los ${m.total} que has leído." + (if (m.kept < m.total) " Los demás no están claros y quedarán sin leer." else "") else "", "Se conservan las categorías, la carátula, AniList y lo descargado." + (if (rest > 0) " ${few(rest, "capítulo descargado", "capítulos descargados")} no están ahí: seguirán en su ficha, aparte." else ""), "El de la fuente actual saldrá de tu lista; se puede deshacer.").filter { it.isNotEmpty() }.joinToString(" ")
    if (!confirm("Pasar a ${to.str("sourceName")}", text, "Cambiar de fuente")) return@task
    val pass = io { manga.lista.move(old, to, d) }; val next = pass.manga
    // la ficha del manga anterior, que está debajo, pasa a ser la del nuevo
    val at = trail.indexOfFirst { it is EnManga && it.first.id == from.id || it is EnComparar && it.from.id == from.id }; if (at >= 0) while (trail.size > at) trail.removeAt(trail.lastIndex) else trail.removeAt(trail.lastIndex)
    (trail.lastOrNull() as? EnVarios)?.tries?.removeAll { it.m.id == from.id }; if (trail.lastOrNull() !is EnVarios) openManga(next); undo("Pasado a ${to.str("sourceName")}") { pass.undo(); scope.launch { trail.indexOfLast { it is EnManga && it.first.id == next.id }.let { if (it >= 0) trail[it] = EnManga(old) } } }
}

// ---- Ficha de un manga ----

val DIRS = listOf("rtl" to "← Manga", "ltr" to "Cómic →", "strip" to "Tira ↓")
private fun Estado.loadManga(p: EnManga) { p.asked = true; p.error = null; scope.launch { try {
    val r = io { val x = manga.lista.refresh(manga.lista.live(p.first.id) ?: p.m); db.batch { manga.lista.live(p.first.id)?.let { if (it.long("fresh") > 0) manga.lista.saveSource(it.with("fresh" to j(0))) } }; x }
    p.m = p.m["dir"]?.let { r.manga.with("dir" to it) } ?: r.manga; p.loaded = true // el sentido pudo elegirse mientras cargaba
} catch (e: CancellationException) { throw e } catch (e: Exception) { android.util.Log.w("Lumbre", "Ficha", e); p.error = manga.why(e) } } }
/** Lo demás de quien firma un manga: lo que ya hay en la lista y dónde buscar más. */
private fun Estado.moreBy(m: Rec, l: List<String>) { if (l.size == 1) moreBy(m, l[0]) else menu("Más de…", l.map { a -> Option("user", a) { moreBy(m, a) } }) }
private fun Estado.moreBy(m: Rec, a: String) = task {
    val mine = io { db.summaries().filter { x -> x.id != m.id && manga.shown(x) && signedBy(x).any { it.equals(a, true) || samePerson(it, a) } }.sortedWith(compareBy(BY_NAME) { it.str("title") ?: "" }) }
    val all = if (!manga.asks(m)) emptyList() else motores.sources.value ?: try { source("sources").jsonArray.map { it.jsonObject } } catch (e: CancellationException) { throw e } catch (e: Exception) { emptyList() }
    menu("Más de $a", listOf(all.firstOrNull { it.id == m.str("source") }?.let { x -> Option("search", "Buscar en ${x.str("name")}") { trail += EnFuente(this@moreBy, x, "search", a, a) } }, Option("layers", "Buscar en todas las fuentes") { trail += EnTodas(a, author = true) }) +
        mine.take(60).map { x -> Option("book", "En tu lista: ${x.str("title")}") { openManga(x) } })
}
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MangaScreen(s: Estado, p: EnManga) {
    LaunchedEffect(p) { if (!p.asked) s.loadManga(p) }
    val v by s.db.mangas.collectAsState(); val mg = s.manga; s.prefs.version.intValue
    val saved by produceState<Pair<Rec?, Boolean>>(null to false, v) { value = withContext(Dispatchers.IO) { mg.lista.live(p.first.id) } to true }
    if (!saved.second) return; val rec = saved.first; val followed = rec != null; val m = rec ?: p.m
    // la ficha se enseña y se puede añadir desde el primer momento; los capítulos llegan después
    val known = "chapters" in m && (followed || p.loaded)
    LaunchedEffect(rec, p.loaded) { if (rec != null && "chapters" !in rec && p.loaded && "chapters" in p.m) s.io { s.db.batch { mg.lista.live(m.id)?.let { if ("chapters" !in it) mg.lista.saveSource(JsonObject(p.m + it)) } } } } // se añadió justo mientras cargaba
    val books = remember(s.items) { s.items.orEmpty().filter { it.manga == m.id && !it.trash }.associateBy { it.chapter } }
    val list = remember(m, known) { if (known) inOrder(m) else emptyList() }; val read = remember(m) { m.strs("read").toHashSet() }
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
                    Text(m.str("title") ?: "", fontSize = 19.sp, fontWeight = FontWeight.SemiBold); listOfNotNull(m.str("author"), m.str("artist")).filter { it.isNotBlank() }.distinct().joinToString(", ").let { t -> val by = remember(t) { signedBy(m) }
                        if (by.isNotEmpty()) Text(t, Modifier.clickable(onClickLabel = "Ver más de este autor") { s.moreBy(m, by) }.padding(vertical = 6.dp), pal.acc) else if (t.isNotEmpty()) Text(t, color = pal.mut) }
                    Small(listOfNotNull(m.str("status"), m.str("sourceName")).filter { it.isNotEmpty() }.joinToString(" · ")); if (first != null) Main(if (pending == null) "Volver a empezar" else if (begun) "Continuar: ${first.str("name")}" else "Empezar a leer") { s.readChapter(m, first) }
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Chip(if (followed) "En mi lista" else "Añadir a mi lista", followed, "star") { s.task {
                    if (rec != null) { if (s.confirm("Quitar de tu lista", "«${m.str("title")}» saldrá de tu lista. Los capítulos descargados se quedan en tu biblioteca.", "Quitar")) s.io { p.m = rec; p.loaded = "chapters" in rec; mg.unfollow(rec) } } else { val x = s.io { mg.lista.follow(m) }; s.askNotify(); s.catsAfter(listOf(x)) } } }
                if (!followed && !local) Chip("Categorías") { s.task { val x = s.io { mg.lista.live(m.id) ?: mg.lista.follow(m) }; s.askNotify(); s.mangaCats(listOf(x)) } }
                if (followed) {
                    if (mg.ani.account()?.yes("token") == true) Chip(if ((m["track"] as? JsonObject)?.yes("id") == true) "En AniList" else "Enlazar AniList") { s.aniLink(m) }
                    if (own.isNotEmpty()) Chip("Del dispositivo: ${own.size}", icon = "folder") { s.ownSheet(m, pairs.filter { it.sure }.map { it.serie }, own.values.toSet()) }
                    if (mg.mode == "picked" && !local) Chip(if (m.yes("auto")) "Vigilado" else "Vigilar", m.yes("auto"), "clock") { s.task { s.io { mg.put(m.id, "auto" to j(!m.yes("auto"))) }; if (!m.yes("auto")) s.askNotify() } }
                    Chip(if (shownCats.isNotEmpty()) "Categorías: ${shownCats.joinToString(", ")}" else "Categorías") { s.mangaCats(listOf(m)) }; Chip("Cambiar de fuente") { s.trail += EnComparar(m) }
                }
            }
            Row { val off = rec?.let(mg::isHidden) == true; Chip(if (off) "Dejar de ocultar" else "Ocultar", icon = "lock") { s.task {
                if (off) { s.io { mg.unhide(m.id) }; s.toast("Ya se ve en tu lista"); return@task }
                // se pregunta: con dos toques seguidos en la lista, el segundo podía caer aquí y el manga «desaparecía»
                if (!s.confirm("Ocultar", if (followed || local) "«${m.str("title")}» dejará de verse en tu lista, también al buscar. No se borra: lo encontrarás en «Ocultas», dentro de «Mi lista»." else "«${m.str("title")}» se añadirá a tu lista directamente como oculto: no se verá en ella, solo en «Ocultas».", "Ocultar")) return@task
                s.hideMangas { val x = if (local) mg.here.series().firstOrNull { it.url == m.str("url") } else null; if (x != null) mg.hideSeries(listOf(x)) else s.db.batch { val new = mg.lista.live(m.id) == null; if (new) mg.lista.follow(m); val l = mg.hide(listOf(m.id)); { if (new) mg.lista.live(m.id)?.let(mg::unfollow) else l.forEach(mg::unhide) } } }.join()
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
            if (known) p.error?.let { Small("No se han podido buscar capítulos nuevos: $it", color = pal.bad) }
            if (known && !local) Row(verticalAlignment = Alignment.CenterVertically) { Small(tell(m, mg.plan(m)), Modifier.weight(1f)); if (followed) TextButton({ s.paceSheet(m) }) { Text("Corregir") } }; if (known) Small(few(list.size, "capítulo", "capítulos"))
        }; HorizontalDivider(color = pal.line) }
        if (!known) item("cargando") { Column(Modifier.fillMaxWidth().padding(24.dp, 30.dp), Arrangement.spacedBy(14.dp), Alignment.CenterHorizontally) { val e = p.error
            if (e == null) { CircularProgressIndicator(); Text("Cargando capítulos…", color = pal.mut) } else { Text("No se pudo cargar", fontSize = 19.sp, fontWeight = FontWeight.SemiBold); Text(e, Modifier.widthIn(max = 460.dp), pal.mut, textAlign = androidx.compose.ui.text.style.TextAlign.Center); Main("Reintentar") { s.loadManga(p) } } } }
        val rest = m.objs("rest").filter { books[it.str("url")]?.let { b -> b.id in s.here } == true }.sortedByDescending { numberOf(it) ?: -1.0 }
        if (rest.isNotEmpty()) { item("rest") { Group("Descargados de ${rest.mapNotNull { it.str("from") }.distinct().joinToString(" y ").ifEmpty { "la fuente anterior" }}") }
            items(rest, { "rest ${it.str("url")}" }) { c -> val r = done(c); ChapterRow(if (r) "check" else "save", c.str("name") ?: "", "No está en la fuente de ahora", r, { s.readChapter(m, c) }) { s.menu(c.str("name") ?: "", listOf(Option("book", "Leer") { s.readChapter(m, c) }, Option("check", if (r) "Marcar como no leído" else "Marcar como leído") { s.task { s.io { mg.lista.markRead(m.id, listOf(c.str("url")!!), !r) } } }, Option("trash", "Borrar la descarga") { s.task { s.io { s.db.dropFile(books[c.str("url")]!!.id) } } })) } }
            item("ahora") { Group("De ${m.str("sourceName")}") } }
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
    val l = s.motores.exts; androidx.lifecycle.compose.LifecycleResumeEffect(Unit) { val j = s.scope.launch { s.motores.look(s) }; onPauseOrDispose { j.cancel() } }; val q = Buscado(s.query ?: "")
    l.error?.let { return Failed(it, { Line("Ajustes de manga") { s.mangaSettings(emptyList()) } }) { l.again() } }; val d = l.value ?: return Waiting("Cargando extensiones…")
    s.prefs.version.intValue; val all = d.items.filter { q.hits(it.str("name") ?: "") }.sortedWith(compareBy(BY_NAME) { it.str("name") ?: "" })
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
    Toggle("Tener listo el capítulo siguiente", manga.local("mangaAhead")) { prefs.saveLocal("mangaAhead" to j(it)) }; Toggle("Buscar otros nombres en AniList", manga.local("mangaNames")) { prefs.saveLocal("mangaNames" to j(it)) }; Small("Al cambiar de fuente, si un manga no aparece por su título, se le preguntan a AniList sus otros nombres. No hace falta cuenta y nunca se pregunta por los ocultos."); Toggle("Mostrar contenido para adultos", prefs.local("mangaAdult")) { prefs.saveLocal("mangaAdult" to j(it)) }
    Text("Idiomas", Modifier.padding(top = 10.dp), pal.acc, fontWeight = FontWeight.SemiBold)
    for (x in langs) Toggle(langName(x), x in on) { v -> prefs.saveLocal("mangaLangs" to j((if (v) on + x else on - x).joinToString(","))) }
} }
