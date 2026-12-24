package lumbre.app.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import lumbre.app.datos.BY_NAME
import lumbre.app.datos.Base
import lumbre.app.datos.Item
import lumbre.app.datos.SORTS
import lumbre.app.datos.fold
import lumbre.app.lector.Reader
import lumbre.nucleo.id
import lumbre.nucleo.j
import lumbre.nucleo.str
import lumbre.nucleo.yes

/** Secciones del menú lateral (app/js/library/sections.js). `filter`: lista de libros; `group`: agrupados; `view`: pantalla propia. */
class Sec(val id: String, val icon: String, val name: String, val sort: String? = null, val filter: ((Item) -> Boolean)? = null, val group: ((Item) -> List<String>)? = null, val view: (@Composable (Estado) -> Unit)? = null)
val SECTIONS: List<Sec?> = listOf(
    Sec("now", "book", "Leyendo ahora", "opened", NOW),
    Sec("all", "books", "Libros", filter = { !it.trash && it.manga == null && !it.doc }),
    Sec("docs", "note", "Documentos", filter = { !it.trash && it.doc }), // solo sale si hay alguno
    Sec("history", "history", "Historial") { HistoryView(it) },
    Sec("hidden", "lock", "Ocultos", filter = { !it.trash && it.priv }), // solo sale si hay alguno
    null,
    Sec("fav", "star", "Favoritos", filter = { !it.trash && it.fav }), Sec("todo", "clock", "Por leer", filter = { !it.trash && it.todo }), Sec("done", "check", "Leídos", filter = { !it.trash && it.done }),
    null,
    Sec("authors", "user", "Autores", group = { b -> if (b.manga != null || b.doc) emptyList() else if (b.author.isEmpty()) listOf("Autor desconocido") else b.author.split(", ") }), Sec("series", "list", "Series", group = { b -> if (b.manga != null) emptyList() else listOf(b.series).filter(String::isNotEmpty) }),
    Sec("cols", "layers", "Colecciones", group = { it.cols }), Sec("formats", "file", "Formatos", group = { b -> if (b.manga != null || b.doc) emptyList() else listOf(b.format.uppercase()) }), Sec("folders", "folder", "Carpetas", group = { b -> if (b.manga != null || b.doc) emptyList() else listOf(b.folder).filter(String::isNotEmpty) }),
    null,
    Sec("manga", "grid", "Manga") { MangaView(it) },
    null,
    Sec("downloads", "save", "Descargas") { FilesView(it, true) }, Sec("files", "folder", "Explorar archivos") { FilesView(it, false) },
    Sec("space", "disk", "Almacenamiento") { SpaceView(it) }, Sec("places", "cloud", "Dispositivo y nube") { PlacesView(it) }, Sec("sync", "sync", "Sincronización y copias") { SyncView(it) },
    null,
    Sec("quotes", "quote", "Citas y notas") { QuotesView(it) }, Sec("words", "dict", "Mi diccionario") { WordsView(it) }, Sec("stats", "chart", "Estadísticas") { StatsView(it) },
    Sec("incognito", "mask", "Modo incógnito") {},
    Sec("kids", "star", "Modo niños") {}, Sec("trash", "trash", "Papelera", filter = { it.trash }), Sec("settings", "gear", "Ajustes") { SettingsView(it) },
)
private fun Sec(id: String, icon: String, name: String, view: @Composable (Estado) -> Unit) = Sec(id, icon, name, null, null, null, view)

@Composable
fun App(s: Estado) {
    s.prefs.version.intValue // se repinta al cambiar un ajuste
    val app = s.prefs.of("app"); val p = palette(app.str("mode") ?: "system", isSystemInDarkTheme(), color(app.str("accent")))
    val scheme = (if (p.dark) darkColorScheme() else lightColorScheme()).copy(primary = p.acc, background = p.bg, surface = p.bg, onBackground = p.fg, onSurface = p.fg, onSurfaceVariant = p.mut, outline = p.mut, outlineVariant = p.line, tertiary = p.amber, error = p.bad,
        surfaceContainer = p.card, surfaceContainerLow = p.card, surfaceContainerHigh = p.card, surfaceContainerHighest = p.line, secondaryContainer = p.line, onSecondaryContainer = p.fg)
    // la hora y la batería van en blanco porque la barra de arriba siempre lleva color
    val w = (LocalContext.current as android.app.Activity).window; val plain = s.moving != null || s.movingError != null
    LaunchedEffect(Unit) { lumbre.app.mark("compuesta"); withFrameNanos {}; withFrameNanos {}; lumbre.app.mark("dibujada") }
    LaunchedEffect(p.dark, plain) { androidx.core.view.WindowCompat.getInsetsController(w, w.decorView).run { isAppearanceLightStatusBars = plain && !p.dark; isAppearanceLightNavigationBars = !p.dark } }
    CompositionLocalProvider(LocalPalette provides p) {
        MaterialTheme(scheme) {
            Surface(Modifier.fillMaxSize(), color = p.bg) {
                val keep = rememberSaveableStateHolder(); val open = s.reading
                // mientras se lee, la biblioteca no ocupa memoria; al volver recupera dónde estaba
                when { s.moving != null || s.movingError != null -> Moving(s); open != null -> key(open) { Reader(s, open) }; s.kids != null -> Kids(s); else -> keep.SaveableStateProvider("biblioteca") { Library(s) } }
                Sheets(s); s.web?.let { w -> key(w) { WebScreen(s, w) } }
            }
        }
    }
}

/** Primer arranque sobre la app anterior. */
@Composable
private fun Moving(s: Estado) = Column(Modifier.fillMaxSize().padding(32.dp), Arrangement.spacedBy(16.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
    val e = s.movingError
    Text(if (e == null) "Trayendo tu biblioteca" else "No se pudo traer tu biblioteca", fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
    if (e == null) { CircularProgressIndicator(); Text(s.moving ?: "", color = pal.mut); Small("Solo pasa una vez. No cierres Lumbre; si se corta, seguirá donde iba.") }
    else { Text(e); Small("Tus datos anteriores siguen en el teléfono."); Main("Reintentar") { s.moveIn() }; Line("Empezar sin ellos") { s.moveIn(true) } }
}

@Composable
private fun Library(s: Estado) {
    val drawer = rememberDrawerState(DrawerValue.Closed); val scope = rememberCoroutineScope()
    val sec = SECTIONS.first { it?.id == s.section }!!
    BackHandler(drawer.isOpen) { scope.launch { drawer.close() } }
    BackHandler(!drawer.isOpen && s.query != null) { s.query = null }
    BackHandler(!drawer.isOpen && s.query == null && s.group != null) { s.group = null }
    // lo marcado es de una pantalla: en otra no se vería qué se está tocando
    LaunchedEffect(s.section, s.group, s.tab, s.trail.lastOrNull(), s.app.hiddenOpen) { s.picked.clear() }
    // al cerrarse lo oculto, tampoco se queda abierta la ficha de uno
    LaunchedEffect(s.app.hiddenOpen) { if (!s.app.hiddenOpen) { val l = s.trail.filterIsInstance<EnManga>(); val off = s.io { l.filter { x -> s.manga.lista.live(x.first.id)?.let(s.manga::isHidden) == true } }; if (off.isNotEmpty()) while (off.any { it in s.trail }) s.trail.removeAt(s.trail.lastIndex) } }
    // el menú se prepara cuando la biblioteca ya se ve: hacerlo al arrancar la retrasaba
    var ready by remember { mutableStateOf(false) }
    LaunchedEffect(s.items != null) { if (s.items != null) { kotlinx.coroutines.delay(500); ready = true } }
    ModalNavigationDrawer({ Drawer(s, ready || drawer.isOpen || drawer.targetValue == DrawerValue.Open) { id -> scope.launch { drawer.close() }; if (id == "kids") s.enterKids() else if (id == "incognito") s.incognito(!s.app.incognito) else s.go(id) } }, drawerState = drawer) {
        Column(Modifier.fillMaxSize()) {
            TopBar(s, sec) { scope.launch { drawer.open() } }
            Incognito(s); Going(s)
            s.busy?.let { Row(Modifier.fillMaxWidth().background(pal.card).padding(16.dp, 8.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) { CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp); Small(it, lines = 1) } }
            Box(Modifier.weight(1f).fillMaxWidth()) {
                if (sec.view != null) sec.view.invoke(s) else Books(s, sec)
                if (sec.view == null && sec.id != "trash" && sec.id != "hidden" && s.picked.none) FloatingActionButton({ s.addMenu() }, Modifier.align(Alignment.BottomEnd).navigationBarsPadding().padding(20.dp).semantics { contentDescription = "Añadir libros" }, CircleShape, pal.amber, if (pal.dark) Color(0xFF221504) else Color.White) { Ico("add") }
                SnackbarHost(s.snack, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(end = if (sec.view == null) 72.dp else 0.dp))
            }
            PickBar(s, sec)
        }
    }
}

@Composable
private fun Drawer(s: Estado, ready: Boolean, go: (String) -> Unit) = ModalDrawerSheet(Modifier.widthIn(max = 300.dp), drawerContainerColor = pal.card) {
    Spacer(Modifier.fillMaxWidth()); if (!ready) return@ModalDrawerSheet
    val items = s.items.orEmpty()
    // se cuenta una vez por cada cambio de la biblioteca, no en cada fotograma del menú
    val counts = remember(items) { SECTIONS.filterNotNull().associate { x -> x.id to when { x.filter != null -> items.count(x.filter); x.group != null -> items.filter { !it.trash }.flatMapTo(HashSet(), x.group).size; else -> 0 } } }
    Column(Modifier.verticalScroll(rememberScrollState()).padding(vertical = 8.dp)) {
        for (x in SECTIONS) if (x?.id == "docs" && counts["docs"] == 0 || x?.id == "hidden" && s.secret == 0) continue else if (x == null) HorizontalDivider(Modifier.padding(vertical = 8.dp), color = pal.line) else {
            val on = if (x.id == "incognito") s.app.incognito else x.id == s.section
            Row(Modifier.fillMaxWidth().background(if (on) Color(0x22888888) else Color.Transparent).clickable { go(x.id) }.heightIn(min = 48.dp).padding(18.dp, 10.dp), Arrangement.spacedBy(18.dp), Alignment.CenterVertically) {
                val c = if (on) pal.acc else pal.fg
                Ico(x.icon, tint = c); Text(if (x.id == "incognito" && on) "Salir del modo incógnito" else x.name, Modifier.weight(1f), c, fontWeight = if (on) FontWeight.SemiBold else null); counts.getValue(x.id).let { if (it > 0) Small("$it") }
            }
        }
    }
}

@Composable
private fun TopBar(s: Estado, sec: Sec, menu: () -> Unit) = CompositionLocalProvider(LocalContentColor provides Color.White) {
    Row(Modifier.fillMaxWidth().background(pal.bar).statusBarsPadding().windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal)).heightIn(min = 56.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        val q = s.query
        if (q != null) {
            val focus = remember { FocusRequester() }
            IconBtn("back", "Cerrar búsqueda") { s.query = null }
            BasicField(q, { s.query = it }, Modifier.weight(1f).focusRequester(focus))
            LaunchedEffect(Unit) { focus.requestFocus() }
        } else {
            if (s.trail.isNotEmpty()) IconBtn("back", "Volver") { s.trail.removeAt(s.trail.lastIndex) } else if (s.group != null) IconBtn("back", "Volver") { s.group = null } else IconBtn("menu", "Menú", onClick = menu)
            Text(s.trail.lastOrNull()?.title ?: s.group ?: sec.name, Modifier.weight(1f).padding(start = 8.dp).semantics { heading() }, fontSize = 19.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (sec.view == null || sec.id in setOf("quotes", "words", "files", "downloads", "places", "history") || sec.id == "manga" && s.trail.isEmpty()) IconBtn("search", "Buscar") { s.query = "" }
            if (sec.id == "manga" && s.trail.isEmpty() && s.tab == "list") IconBtn("sort", "Ver, filtrar y ordenar") { s.listSheet() }
            if (sec.view == null) IconBtn("sort", "Ver y ordenar") { s.viewMenu() }
        }
    }
}
@Composable
private fun BasicField(v: String, onChange: (String) -> Unit, modifier: Modifier) = androidx.compose.foundation.text.BasicTextField(v, onChange, modifier.padding(start = 6.dp).semantics { contentDescription = "Buscar" }, singleLine = true, textStyle = TextStyle(Color.White, 17.sp), cursorBrush = SolidColor(Color.White),
    decorationBox = { inner -> Box { if (v.isEmpty()) Text("Buscar", color = Color.White.copy(alpha = .7f), fontSize = 17.sp); inner() } })

fun Estado.viewMenu() { val a = prefs.of("app"); val grid = a.str("view").let { it == "thumbs" || it == "grid" }; menu("Ver y ordenar",
    VIEWS.map { (id, n) -> Option(if (id == "full" || id == "brief") "list" else "grid", n, a.str("view") == id) { prefs.save("app", "view" to j(id)) } } + (if (grid) listOf(Option("grid", "Libros por fila: ${prefs.localNum("bookCols", 0.0).toInt().let { if (it > 0) "$it en vertical" else "automático" }}") { sheet("Libros por fila") { Column(Modifier.padding(horizontal = 20.dp)) { Columns(this@viewMenu, "bookCols", "Libros por fila") } } }) else emptyList()) +
        SORTS.map { (id, x) -> Option("sort", "Ordenar por ${x.first.lowercase()}", a.str("sort") == id) { prefs.save("app", "sort" to j(id)) } } + Option("undo", "Al revés", a.yes("flip")) { prefs.save("app", "flip" to j(!a.yes("flip"))) }) }
fun Estado.addMenu() = menu("Añadir a la biblioteca", listOf(Option("file", "Elegir archivos") { pickFiles() }, Option("search", "Buscar libros en este dispositivo") { searchBooks() }, Option("save", "Ver las descargas") { go("downloads") }))
private fun Estado.enterKids() = task {
    val pin = prompt("Modo niños", yes = "Entrar", label = "Código para salir") ?: return@task
    if (items.orEmpty().any { it.kid && !it.trash && it.id !in veiled }) kids = pin else toast("Primero marca libros con «Modo niños» en su menú")
}

private val EMPTY = mapOf("hidden" to ("Nada oculto" to "Oculta un libro o un documento desde su menú, o varios manteniendo pulsado."), "all" to ("Tu biblioteca está vacía" to "Añade libros con el botón +. También puedes traer tu catálogo de otro dispositivo desde Sincronización."), "now" to ("No tienes lecturas a medias" to "Los libros que abras aparecerán aquí."),
    "docs" to ("Sin documentos" to "Aquí van los trabajos, recibos y demás papeles de pocas páginas."), "trash" to ("La papelera está vacía" to "Lo que borres pasará primero por aquí."), "cols" to ("Sin colecciones" to "Créalas desde el icono de colecciones de cualquier libro."), "series" to ("Sin series" to "Aparecen cuando el libro lo indica, o al editar sus datos."), "folders" to ("Sin carpetas" to "Aparecen al añadir libros desde sus carpetas."))

@Composable
private fun Books(s: Estado, sec: Sec) {
    if (sec.id == "hidden" && !s.app.hiddenOpen) return Empty("lock", "Libros y documentos ocultos", if (s.manga.hasPin) "Hace falta tu PIN para verlos." else "No tienen PIN: quien coja este dispositivo puede abrirlos. Ábrelos y pulsa «Poner PIN» para protegerlos.") { Main("Abrir") { s.task { s.unlock() } } }
    val all = s.items ?: return; val app = s.prefs.of("app"); val view = app.str("view") ?: "full"; val q = fold(s.query ?: ""); val group = s.group
    if (sec.group != null && group == null) {
        val gs = remember(all, sec, q) { all.filter { !it.trash }.flatMap(sec.group).groupingBy { it }.eachCount().filterKeys { q in fold(it) }.toSortedMap(BY_NAME).toList() }
        val head: (@Composable () -> Unit)? = if (q.isNotEmpty()) null else when (sec.id) { "series" -> { { SeriesCard(s) } }; "authors" -> { { AuthorsCard(s) } }; else -> null }
        if (gs.isEmpty()) return if (head == null) Nothing(s, sec) else Column { head(); Box(Modifier.weight(1f)) { Nothing(s, sec) } }
        val shift = if (head != null) 1 else 0
        // una serie marcada son todos sus libros
        val inside = remember(all, sec) { HashMap<String, ArrayList<String>>().apply { for (b in all) if (!b.trash) for (g in sec.group.invoke(b)) getOrPut(g) { ArrayList() } += b.id } }
        SideEffect { s.picked.all = gs.mapNotNull { inside[it.first] } }
        Quick({ i -> gs.getOrNull(i - shift)?.let { letterOf(it.first) } }) { st -> LazyColumn(Modifier.fillMaxSize(), st, contentPadding = bottom()) { head?.let { h -> item("cabecera") { h() } }; items(gs, { it.first }) { (g, n) -> Row(Modifier.fillMaxWidth().pick(s, inside[g].orEmpty()) { s.group = g }.background(pal.card).padding(18.dp, 14.dp), Arrangement.spacedBy(16.dp)) { Ico(sec.icon, tint = pal.mut); Text(g, Modifier.weight(1f), fontWeight = FontWeight.SemiBold); Small("$n") }; HorizontalDivider(color = pal.line) } } }
        return
    }
    val sort = sec.sort ?: app.str("sort") ?: "opened"; val flip = sec.sort == null && app.yes("flip")
    val list = remember(all, sec, q, group, sort, flip) {
        all.filter { b -> (if (sec.group != null) !b.trash && group in sec.group.invoke(b) else sec.filter!!(b)) && (q.isEmpty() || q in b.search) }
            .sortedWith(if (sec.id == "series") IN_SERIES else (SORTS[sort] ?: SORTS.getValue("opened")).second.let { if (flip) it.reversed() else it })
    }
    if (list.isEmpty()) return Nothing(s, sec)
    if (sec.id == "hidden") return Column { Chips { Chip("Cerrar los ocultos", icon = "lock") { s.closeHidden() }; Chip(if (s.manga.hasPin) "PIN" else "Poner PIN") { s.pinMenu() } }; Box(Modifier.weight(1f)) { Shelf(s, sec, list, view, sort) } }
    Shelf(s, sec, list, view, sort)
}
@Composable
private fun Shelf(s: Estado, sec: Sec, list: List<Item>, view: String, sort: String) {
    val q = s.query ?: ""; val group = s.group
    val each = remember(list) { list.map { listOf(it.id) } }; SideEffect { s.picked.all = each }
    val free = sec.id == "series" && group != null && q.isEmpty() // buscando solo se ve una parte: no se puede ordenar
    val label = { i: Int -> list.getOrNull(i)?.let { b -> if (sec.id == "series") null else when (sort) { "title" -> letterOf(b.title); "author" -> letterOf(b.author); "format" -> b.format.uppercase(); "size" -> size(b.size); "added" -> monthOf(b.added); "time" -> monthOf(b.time); else -> if (b.opened > 0) monthOf(b.opened) else "Sin abrir" } } }
    if (view == "full" || view == "brief") Quick(label) { st -> val o = remember(st, group) { if (free) Orden(s, group!!, st) else null }; val l = if (o != null) arrange(s, o, list) else list
        LazyColumn(Modifier.fillMaxSize(), st, contentPadding = bottom()) { items(l, { it.id }, { view }) { Movable(o, it.id, Modifier.animateItem(null, fadeOutSpec = null)) { if (view == "full") FullRow(s, it, o) else BriefRow(s, it, o) } } } }
    else QuickGrid(label) { st -> val o = remember(st, group) { if (free) Orden(s, group!!, st) else null }; val l = if (o != null) arrange(s, o, list) else list
        LazyVerticalGrid(gridOf(columns(s, "bookCols"), if (view == "grid") 104.dp else 112.dp), Modifier.fillMaxSize(), st, contentPadding = PaddingValues(16.dp, 16.dp, 16.dp, bottom().calculateBottomPadding()), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) { items(l, { it.id }, contentType = { view }) { Movable(o, it.id, Modifier.animateItem(null, fadeOutSpec = null)) { Cell(s, it, view == "thumbs", o = o) } } } }
}
@Composable private fun Nothing(s: Estado, sec: Sec) {
    if (!s.query.isNullOrEmpty()) return Empty("search", "Sin resultados", "Nada coincide con «${s.query}».")
    val (t, d) = EMPTY[sec.id] ?: ("Nada por aquí" to "Marca libros desde sus iconos para verlos en esta sección.")
    Empty(sec.icon, t, d) { if (sec.id == "all") Main("Añadir libros") { s.addMenu() } }
}
/** Hueco para el botón + y la barra del sistema. */
@Composable fun bottom() = PaddingValues(bottom = 90.dp + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding())

@Composable
private fun FullRow(s: Estado, b: Item, o: Orden?) = Column(Modifier.background(pal.card)) {
    Row(Modifier.fillMaxWidth().pick(s, listOf(b.id), o) { s.open(b.id) }.padding(start = 14.dp, end = 12.dp, top = 12.dp, bottom = 4.dp), Arrangement.spacedBy(14.dp)) {
        Cover(s, b, Modifier.size(78.dp, 114.dp))
        Column(Modifier.weight(1f)) {
            Text(b.title, fontSize = 16.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis, lineHeight = 21.sp)
            Text(b.author.ifEmpty { "Autor desconocido" }, color = pal.mut, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (b.series.isNotEmpty()) Small(b.series + if (b.pos.isNotEmpty()) " · ${b.pos}" else "", lines = 1)
            Small("${if (b.online) "Se lee de la web" else "${b.format.uppercase()} · ${size(b.size)}"} · ${if (b.progress > 0) "leído ${pct(b.progress)}" else "sin empezar"}", lines = 1)
            Bar(b.progress, Modifier.padding(top = 7.dp))
            CompositionLocalProvider(LocalContentColor provides pal.mut) {
                Row(Modifier.widthIn(max = 420.dp).fillMaxWidth().offset(x = (-10).dp), Arrangement.SpaceBetween) {
                    IconBtn("star", "Favorito", b.fav, fill = b.fav) { s.mark(b, "fav", !b.fav) }; IconBtn("clock", "Por leer", b.todo) { s.mark(b, "todo", !b.todo, "done") }
                    IconBtn("check", "Leído", b.done) { s.mark(b, "done", !b.done, "todo") }; IconBtn("layers", "Colecciones", b.cols.isNotEmpty()) { s.editCollections(listOf(b)) }; IconBtn("more", "Más opciones") { s.bookMenu(b) }
                }
            }
        }
    }
    HorizontalDivider(color = pal.line)
}
@Composable
private fun BriefRow(s: Estado, b: Item, o: Orden?) = Column(Modifier.background(pal.card)) {
    Row(Modifier.fillMaxWidth().pick(s, listOf(b.id), o) { s.open(b.id) }.padding(14.dp, 8.dp, 4.dp, 8.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
        Cover(s, b, Modifier.size(40.dp, 58.dp), small = true)
        Column(Modifier.weight(1f)) { Text(b.title, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis); Small(listOf(b.author, b.format.uppercase(), pct(b.progress)).filter { it.isNotEmpty() }.joinToString(" · "), lines = 1) }
        IconBtn("more", "Más opciones", tint = pal.mut) { s.bookMenu(b) }
    }
    HorizontalDivider(color = pal.line)
}
@Composable
private fun Cell(s: Estado, b: Item, text: Boolean, kids: Boolean = false, o: Orden? = null) = Column(if (kids) Modifier.clickable { s.open(b.id) } else Modifier.pick(s, listOf(b.id), o) { s.open(b.id) }) {
    Cover(s, b, Modifier.fillMaxWidth().aspectRatio(2f / 3))
    if (text) { if (!kids) Bar(b.progress, Modifier.padding(top = 7.dp)); Text(b.title, Modifier.padding(top = 6.dp), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis, lineHeight = 17.sp); if (b.author.isNotEmpty() && !kids) Small(b.author, lines = 1) }
}
@Composable
private fun Kids(s: Estado) {
    val leave = { s.task { val p = s.kids; if (p.isNullOrEmpty() || s.prompt("Código para salir", yes = "Salir") == p) s.kids = null else s.toast("Código incorrecto") }; Unit }
    BackHandler(onBack = leave)
    Column {
        Row(Modifier.fillMaxWidth().background(pal.bar).statusBarsPadding().padding(16.dp, 4.dp, 4.dp, 4.dp), verticalAlignment = Alignment.CenterVertically) { Text("Mis libros", Modifier.weight(1f), Color.White, fontSize = 19.sp, fontWeight = FontWeight.SemiBold); IconBtn("close", "Salir del modo niños", tint = Color.White, onClick = leave) }
        LazyVerticalGrid(GridCells.Adaptive(150.dp), contentPadding = PaddingValues(16.dp, 16.dp, 16.dp, 90.dp), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) { items(s.items.orEmpty().filter { it.kid && !it.trash && it.id !in s.veiled }, { it.id }) { Cell(s, it, true, true) } }
    }
}

// ---- Portadas ----

/** Las ya leídas, con tope fijo de memoria: una dieciseisava parte de la que Android concede a la app. */
private val covers = object : LruCache<String, ImageBitmap>((Runtime.getRuntime().maxMemory() / 16).toInt()) { override fun sizeOf(k: String, v: ImageBitmap) = v.width * v.height * 2 }
fun forgetCover(id: String) { covers.remove(id) }
private val TONES = listOf(0xFF3F6373, 0xFF5A6B45, 0xFF7A4B52, 0xFF4F5480, 0xFF806038, 0xFF3C6B62, 0xFF6A5078).map(::Color)
/** Imagen de `key`, o null mientras no esté. 565 ocupa la mitad y en una miniatura no se distingue. */
@Composable
fun coverImage(db: Base, key: String): ImageBitmap? = picture(key) { db.cover(key) }
/** Imagen del archivo que dé `file`, que puede tardar en descargarla. */
@Composable
fun picture(key: String, file: suspend () -> java.io.File?): ImageBitmap? = produceState(covers[key], key) {
    value = covers[key] ?: withContext(Dispatchers.IO) { file()?.let { BitmapFactory.decodeFile(it.path, BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.RGB_565 }) }?.asImageBitmap()?.also { covers.put(key, it) } }
}.value
@Composable
fun Cover(s: Estado, b: Item, modifier: Modifier, small: Boolean = false) {
    val img = coverImage(s.db, b.id)
    Box(modifier.clip(MaterialTheme.shapes.extraSmall).background(TONES[(b.id.take(6).toIntOrNull(16) ?: 0) % TONES.size])) {
        if (img != null) Image(img, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else if (!small) Text(b.title, Modifier.padding(9.dp, 8.dp), Color.White, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, overflow = TextOverflow.Ellipsis, lineHeight = 14.sp)
        if (!small) Text(b.format.uppercase(), Modifier.align(Alignment.BottomEnd).background(Color(0xAA000000)).padding(5.dp, 1.dp), Color.White, fontSize = 10.sp)
        if (b.id in s.veiled && !small) Ico("lock", Modifier.align(Alignment.TopStart).padding(4.dp).clip(CircleShape).background(Color(0xAA000000)).size(20.dp).padding(2.dp), Color.White)
        // dónde está el archivo, si no está solo aquí
        val icon = when { b.online -> null; b.id !in s.here -> if (b.id in s.remote) "cloud" else "device"; b.id in s.remote -> "cloudok"; else -> null }
        if (icon != null && !small) Ico(icon, Modifier.align(Alignment.TopEnd).padding(4.dp).clip(CircleShape).background(Color(0xAA000000)).size(20.dp).padding(2.dp), Color.White)
    }
}
