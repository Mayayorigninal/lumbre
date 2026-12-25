package lumbre.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import lumbre.app.datos.BY_NAME
import lumbre.app.datos.fold
import lumbre.nucleo.Buscado
import lumbre.nucleo.Rec
import lumbre.nucleo.id
import lumbre.nucleo.j
import java.io.File

// «Descargas», «Explorar archivos» y la búsqueda de libros nuevos (app/js/library/explorer.js).

private var adding = false
fun Estado.addPaths(files: List<File>, then: (Rec) -> Unit = {}) = task {
    if (adding) return@task toast("Ya se están añadiendo libros")
    adding = true; var added = 0; var dup = 0; var last: Rec? = null; val failed = ArrayList<Pair<String, String>>()
    try {
        for ((i, f) in files.withIndex()) {
            busy = "Añadiendo ${i + 1} de ${files.size}: ${f.name}"
            try { io { lib.importPath(f) }.let { if (it.duplicate) dup++ else added++; last = it.book } } catch (e: Exception) { failed += f.name to (e.message ?: "$e") }
        }
    } finally { adding = false; busy = null }
    report(added, dup, failed); last?.let(then)
}
/** Cuándo se buscó por última vez. */
private var searched = 0L
fun Estado.searchBooks(dirs: List<File>? = null, quiet: Boolean = false) = task {
    if (adding || quiet && System.currentTimeMillis() - searched < 10 * 60000) return@task
    if (!app.files.allowed() && (quiet || !askStorage())) { if (!quiet) toast("Sin permiso no se pueden buscar libros"); return@task }
    searched = System.currentTimeMillis(); if (!quiet) busy = "Buscando libros…"
    val found = io { app.files.findNew(db, dirs, !quiet, prefs.local("linkFiles")) { l -> if (dirs == null) manga.here.keep(l); manga.here.adopt(l); if (dirs == null) manga.here.settle() } }; busy = null
    if (found.isEmpty()) { if (!quiet) toast("No hay libros nuevos") } else if (quiet && prefs.local("autoAdd")) addPaths(found) else if (!quiet || !app.reading) chooseNew(found) else searched = 0
}
/** Al abrir la app: busca si está activado y, la primera vez, explica el permiso antes de pedirlo. */
fun Estado.initFinder() = task {
    moved(); if (!prefs.local("autoFind")) return@task
    if (app.files.allowed()) { searchBooks(quiet = true); return@task }
    if (prefs.local("askedFiles")) return@task
    prefs.saveLocal("askedFiles" to j(true))
    sheet("Encuentra tus libros", dialog = true, actions = { close -> TextButton(close) { Text("Ahora no") }; Main("Permitir y buscar") { close(); searchBooks() } }) {
        Text("Lumbre puede buscar los libros que ya tienes en el teléfono, mostrar tus descargas y organizar tus carpetas."); Small("Lumbre no envía nada a ningún sitio salvo a tu cuenta de sincronización, si la conectas.")
    }
}
private fun Estado.chooseNew(files: List<File>) {
    val picked = mutableStateMapOf<File, Boolean>().apply { files.forEach { put(it, true) } }
    sheet(if (files.size == 1) "Un libro nuevo" else "${files.size} libros nuevos", actions = { close ->
        TextButton(close) { Text("Ahora no") }
        val n = picked.count { it.value }
        Main(if (n > 0) "Añadir $n" else "Descartar todos") { close(); val yes = files.filter { picked[it] == true }; task { io { for (f in files) if (picked[f] != true) db.remember(f, null) }; if (yes.isNotEmpty()) addPaths(yes) } }
    }, lazy = true) {
        var sort by remember { mutableStateOf("name") }; val sizes = remember { files.associateWith { it.length() to it.lastModified() } }
        // cabecera de carpeta (null) y sus archivos, en una sola lista: con cientos solo se dibuja lo que se ve
        val rows = remember(sort) { files.groupBy { it.parentFile }.toSortedMap(compareBy(BY_NAME) { it?.path ?: "" }).flatMap { (d, l) -> listOf(d to null) + l.sortedWith(byFile(sort, { it.name }, { sizes.getValue(it).second }, { sizes.getValue(it).first })).map { d to it } } }
        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) { Small("Los que desmarques no se volverán a proponer.", Modifier.weight(1f)); Chip(sortName(sort), icon = "sort") { sortMenu(sort) { sort = it } } }
        Quick({ i -> rows.getOrNull(i)?.second?.let { f -> sortLabel(sort, f.name, sizes.getValue(f).second, sizes.getValue(f).first) } }, Modifier) { st -> LazyColumn(state = st) { items(rows, { it.second?.path ?: "${it.first}/" }) { (dir, file) -> if (file == null) {
            val l = remember(dir) { files.filter { it.parentFile == dir } }; val all = l.all { picked[it] == true }
            Row(Modifier.fillMaxWidth().clickable { for (f in l) picked[f] = !all }.padding(12.dp, 2.dp), verticalAlignment = Alignment.CenterVertically) { Checkbox(all, null, Modifier.padding(8.dp)); Text(dir?.path ?: "", Modifier.weight(1f), fontWeight = FontWeight.SemiBold); Small("${l.size}") }
        } else { val f: File = file
            Row(Modifier.fillMaxWidth().clickable { picked[f] = picked[f] != true }.padding(28.dp, 2.dp, 12.dp, 2.dp), verticalAlignment = Alignment.CenterVertically) { Checkbox(picked[f] == true, null, Modifier.padding(8.dp)); Text(f.name, Modifier.weight(1f)); Small(size(sizes.getValue(f).first)) }
        } } } }
    }
}

// ---- Órdenes de archivos: «-» delante significa al revés ----

private val FILE_SORTS = listOf("name" to "Nombre", "time" to "Fecha", "size" to "Tamaño", "type" to "Tipo")
private fun sortName(k: String) = FILE_SORTS.first { it.first == k.removePrefix("-") }.second + if (k.startsWith("-")) " ↑" else ""
private fun <T> byFile(k: String, name: (T) -> String, time: (T) -> Long, size: (T) -> Long): Comparator<T> {
    val named = compareBy(BY_NAME, name)
    val c = when (k.removePrefix("-")) { "time" -> compareByDescending<T> { time(it) }.then(named); "size" -> compareByDescending<T> { size(it) }.then(named); "type" -> compareBy<T> { name(it).substringAfterLast('.', "").lowercase() }.then(named); else -> named }
    return if (k.startsWith("-")) c.reversed() else c
}
private fun sortLabel(k: String, name: String, time: Long, size: Long) = when (k.removePrefix("-")) { "time" -> monthOf(time); "size" -> size(size); "type" -> name.substringAfterLast('.', "").uppercase(); else -> letterOf(name) }
private fun Estado.sortMenu(now: String, pick: (String) -> Unit) = menu("Ordenar por", FILE_SORTS.map { (id, n) -> Option("sort", n, now.removePrefix("-") == id) { pick(if (now.startsWith("-")) "-$id" else id) } } + Option("undo", "Al revés", now.startsWith("-")) { pick(if (now.startsWith("-")) now.drop(1) else "-$now") })

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun FilesView(s: Estado, downloads: Boolean) {
    var allowed by remember { mutableStateOf(s.app.files.allowed()) }
    if (!allowed) return Empty("folder", "Falta un permiso", "Para mostrar tus archivos, Android tiene que darle a Lumbre acceso al almacenamiento.") { Main("Permitir acceso") { s.task { allowed = s.askStorage() } } }
    val fs = s.app.files; val roots = remember { fs.roots() }
    val trail = remember(downloads) { mutableStateListOf<File>() }; var cut by remember { mutableStateOf<File?>(null) }; var turn by remember { mutableIntStateOf(0) }
    BackHandler(trail.isNotEmpty() && s.query == null) { trail.removeAt(trail.lastIndex) }
    val dir = trail.lastOrNull() ?: if (downloads) roots.firstOrNull { it.downloads }?.dir else null
    if (dir == null) return LazyColumn { items(roots) { r -> Row(Modifier.fillMaxWidth().clickable { trail += r.dir }.background(pal.card).padding(18.dp, 14.dp), Arrangement.spacedBy(16.dp)) { Ico(if (r.downloads) "save" else "folder", tint = pal.mut); Column { Text(r.name, fontWeight = FontWeight.SemiBold); Small(r.dir.path) } }; HorizontalDivider(color = pal.line) } }
    val v by s.db.version.collectAsState(); val q = Buscado(s.query ?: "")
    s.prefs.version.intValue; val sortKey = if (downloads) "sortDown" else "sortFiles"; val sort = s.prefs.localStr(sortKey) ?: if (downloads) "time" else "name"
    class Entry(val f: File, val dir: Boolean, val size: Long, val time: Long, val book: String?)
    val res by produceState<Result<List<Entry>>?>(null, dir, turn, v, s.app.hiddenOpen) {
        value = withContext(Dispatchers.IO) { runCatching {
            val seen = s.db.seen(); val all = s.db.items(); val books = all.mapTo(HashSet()) { it.id }
            // con lo oculto cerrado tampoco salen sus archivos: ni los que se leen de aquí, ni el original de los copiados, ni las carpetas de otras apps
            val off = if (s.app.hiddenOpen) emptySet() else s.manga.hiddenOf(all); val links = if (off.isEmpty()) emptyMap() else s.db.links(); val copies = all.filter { it.id in off }.mapTo(HashSet()) { it.name to it.size }; val paths = if (s.app.hiddenOpen) emptySet() else s.manga.hiddenPaths()
            fs.list(dir).filter { f -> off.isEmpty() && paths.isEmpty() || !(f.path in paths || links[f.path] in off || seen[f.path]?.id in off || f.isFile && (f.name to f.length()) in copies) }.map { f -> val n = f.length(); val t = f.lastModified(); Entry(f, f.isDirectory, n, t, seen[f.path]?.takeIf { it.size == n && it.time == t && it.id in books }?.id) }
        } }
    }
    val r = res ?: return
    r.exceptionOrNull()?.let { return Empty("folder", "No se puede abrir la carpeta", it.message ?: "") }
    val list = remember(r, q, sort) { r.getOrThrow().filter { q.hits(it.f.name) }.sortedWith(compareByDescending<Entry> { it.dir }.then(byFile(sort, { it.f.name }, { it.time }, { it.size }))) }; val fresh = list.filter { !it.dir && it.book == null }
    fun act(ok: String, f: () -> Unit) = s.task { s.io(f); s.toast(ok); turn++ }
    fun more(e: Entry) = s.menu(e.f.name, listOf(
        if (e.dir) Option("folder", "Abrir") { trail += e.f } else Option("book", "Leer") { if (e.book != null) s.open(e.book) else s.addPaths(listOf(e.f)) { s.open(it.id) } },
        if (e.dir) Option("search", "Buscar libros dentro") { s.searchBooks(listOf(e.f)) } else if (e.book == null) Option("add", "Añadir a la biblioteca") { s.addPaths(listOf(e.f)) } else null,
        Option("edit", "Cambiar nombre") { s.task { val n = s.prompt("Cambiar nombre", if (e.dir) e.f.name else e.f.name.replace(Regex("(\\.fb2)?\\.[^.]+$", RegexOption.IGNORE_CASE), ""), "Cambiar"); if (!n.isNullOrEmpty()) act("Nombre cambiado") { s.db.relocate(e.f.path, fs.rename(e.f, n).path) } } },
        Option("undo", "Mover a otra carpeta") { cut = e.f; s.toast("Abre la carpeta de destino y pulsa «Mover aquí»") },
        Option("trash", if (e.dir) "Eliminar carpeta vacía" else "Eliminar archivo") { s.task {
            val text = if (e.dir) "Se borrará la carpeta «${e.f.name}». Solo es posible si está vacía." else "Se borrará «${e.f.name}» del teléfono. No se puede deshacer." + if (e.book != null) " El libro seguirá en tu catálogo con sus citas y su progreso." else ""
            if (s.confirm(if (e.dir) "Eliminar carpeta" else "Eliminar archivo", text, "Eliminar", true)) act("Eliminado") { fs.remove(e.f); s.db.relocate(e.f.path, null) }
        } }))
    val top = if (cut != null) 3 else 2 // lo que va antes del primer archivo
    Quick({ i -> list.getOrNull(i - top)?.let { if (it.dir) "Carpetas" else sortLabel(sort, it.f.name, it.time, it.size) } }) { st -> LazyColumn(Modifier.fillMaxSize(), st, contentPadding = bottom()) {
        item { Small(dir.path, Modifier.padding(18.dp, 10.dp, 18.dp, 0.dp)) }
        item { Row(Modifier.horizontalScroll(rememberScrollState()).padding(16.dp, 4.dp), Arrangement.spacedBy(8.dp)) {
            Chip(sortName(sort), icon = "sort") { s.sortMenu(sort) { s.prefs.saveLocal(sortKey to j(it)) } }
            Chip("Nueva carpeta") { s.task { val n = s.prompt("Nueva carpeta", yes = "Crear"); if (!n.isNullOrEmpty()) act("Carpeta creada") { fs.makeDir(dir, n) } } }
            Chip("Buscar libros aquí") { s.searchBooks(listOf(dir)) }; if (fresh.size > 1) Chip("Añadir los ${fresh.size}") { s.addPaths(fresh.map { it.f }) }
        } }
        cut?.let { f -> item { Row(Modifier.fillMaxWidth().background(pal.card).padding(16.dp, 8.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) { Text("Mover «${f.name}»", Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis); TextButton({ cut = null }) { Text("Cancelar") }; Main("Mover aquí", enabled = f.parentFile != dir) { act("Movido") { s.db.relocate(f.path, fs.move(f, dir).path) }; cut = null } } } }
        if (list.isEmpty()) item { Column(Modifier.padding(24.dp, 60.dp), Arrangement.spacedBy(10.dp)) { Text(if (q.isEmpty()) "No hay libros aquí" else "Sin resultados", fontWeight = FontWeight.SemiBold); Small("Solo se muestran carpetas y archivos que Lumbre puede abrir.") } }
        items(list, { it.f.path }) { e ->
            Row(Modifier.fillMaxWidth().background(pal.card).combinedClickable(onLongClick = { more(e) }) { if (e.dir) trail += e.f else if (e.book != null) s.open(e.book) else s.addPaths(listOf(e.f)) { s.open(it.id) } }.padding(start = 18.dp, top = 6.dp, bottom = 6.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
                Ico(if (e.dir) "folder" else "file", tint = pal.mut)
                Column(Modifier.weight(1f)) { Text(e.f.name, maxLines = 2, overflow = TextOverflow.Ellipsis); if (!e.dir) Small(listOfNotNull(size(e.size), date(e.time), "en tu biblioteca".takeIf { e.book != null }).joinToString(" · ")) }
                IconBtn("more", "Opciones de ${e.f.name}", tint = pal.mut) { more(e) }
            }
            HorizontalDivider(color = pal.line)
        }
    } }
}
