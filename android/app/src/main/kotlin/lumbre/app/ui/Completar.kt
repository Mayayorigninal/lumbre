package lumbre.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import lumbre.app.datos.Item
import lumbre.app.datos.pdfText
import lumbre.app.datos.thumb
import lumbre.nucleo.*
import okhttp3.Request

// Carátulas propias, series por el nombre y datos que faltan (nucleo/Fichas.kt y Caratulas.kt). Nada cambia sin que el usuario lo vea antes.

// ---- Carátulas ----

/** Pone una carátula a un libro (`books`) o a un manga (`mangas`). */
suspend fun Estado.wearCover(table: String, id: String, bytes: ByteArray) {
    val b = io { thumb(bytes) } ?: throw Exception("Esa imagen no se puede leer"); io { setOwnCover(db, table, id, b) }; if (table == "books") forgetCover(id); db.changed(table); toast("Carátula cambiada")
}
fun Estado.coverMenu(table: String, id: String, title: String) = task {
    val r = io { db.get(table, id) } ?: return@task; val own = r.long("cov") != 0L; val lock = r.yes("lock")
    menu("Carátula de «$title»", listOf(
        Option("grid", "Elegir una imagen") { task { val u = pickImage() ?: return@task; wearCover(table, id, io { (app.contentResolver.openInputStream(u) ?: throw Exception("No se pudo leer la imagen")).use { it.readUpTo(60 shl 20) } }) } },
        if (own) Option("undo", "Volver a la original") { task {
            val had = io { resetCover(db, table, id) }; if (table == "books") { if (!had) io { val b = lib.ownCover(id); if (b != null) db.setCover(id, b); lib.update(id, "hasCover" to j(b != null)) }; forgetCover(id) }; db.changed(table); toast("Carátula original")
        } } else null,
        if (table == "mangas") Option("lock", if (lock) "Quitar el candado" else "Ponerle candado", lock) { task { io { manga.put(id, "lock" to j(!lock)) }; toast(if (lock) "Cambiará si la fuente la cambia" else "No cambiará aunque la fuente la cambie") } } else null))
}

// ---- Series por el nombre ----

private fun volumes(l: List<Item>) = l.filter { it.manga == null && !it.trash && !it.doc && !it.priv }.map { Volume(it.id, it.title, it.author, it.name, it.series, it.pos) }
private fun Estado.rejected() = (JsonObjectOf(db.local("noSeries"))).strs("l").toSet()
private fun JsonObjectOf(v: JsonElement?) = JsonObject(if (v == null) emptyMap() else mapOf("l" to v))
@Composable
fun SeriesCard(s: Estado) {
    val all = s.items ?: return; var turn by remember { mutableIntStateOf(0) }
    val found by produceState(emptyList<Proposal>(), all, turn) { value = s.calm { seriesIn(volumes(all), s.rejected()) } }
    Column(Modifier.fillMaxWidth().padding(16.dp, 10.dp), Arrangement.spacedBy(8.dp)) {
        if (found.isNotEmpty()) Surface(color = pal.card, shape = MaterialTheme.shapes.medium) { Row(Modifier.fillMaxWidth().padding(16.dp, 10.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) { Text(if (found.size == 1) "Parece que hay una serie más" else "Parece que hay ${found.size} series más", fontWeight = FontWeight.SemiBold); Small("Por cómo se llaman tus libros.") }; Main("Ver") { s.seriesSheet(found) { turn++ } }
        } }
        val mine = all.filter { it.manga == null && !it.trash && !it.doc && !it.priv }; val none = mine.filter { it.series.isEmpty() }; FoundCard(s)
        Ways(s, if (none.isEmpty()) null else "Buscar series por internet" to { s.complete(none, "series") }, "series", mine, "Por cómo se llaman, también las que descarté") { s.task { s.io { s.db.setLocal("noSeries", null) }; turn++; s.toast("Las series descartadas se vuelven a proponer") } }
    }
}
private fun Estado.seriesSheet(l: List<Proposal>, done: () -> Unit) {
    val left = l.toMutableStateList(); val on = mutableStateMapOf<String, Boolean>().apply { for (p in l) this[p.key] = true }
    sheet("Series encontradas", lazy = true, onClose = done, actions = { close -> val go = left.filter { on[it.key] == true }; Main(if (go.isEmpty()) "Guardar" else "Guardar ${go.size}", enabled = go.isNotEmpty()) { close(); task {
        io { db.batch { for (p in go) for ((v, n) in p.list) lib.update(v.id, "series" to j(p.name), "seriesPos" to j(n)) } }; toast(if (go.size == 1) "Serie guardada" else "Series guardadas"); done()
    } } }) { Column(Modifier.padding(horizontal = 20.dp)) {
        Small("Quita la marca a las que no quieras ahora. Con la papelera no se vuelven a proponer.")
        LazyColumn { items(left, { it.key }) { p -> Row(Modifier.fillMaxWidth().clickable { on[p.key] = on[p.key] != true }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Checkbox(on[p.key] == true, null, Modifier.padding(end = 12.dp)); Column(Modifier.weight(1f)) { Text(p.name, fontWeight = FontWeight.SemiBold); if (p.merge) Small("Ya la tienes escrita de otra forma: se juntan") ; for ((v, n) in p.list.take(8)) Small("${n.ifEmpty { "·" }}  ${v.title}", lines = 1); if (p.list.size > 8) Small("… y ${p.list.size - 8} más") }
            IconBtn("trash", "No proponer ${p.name}", tint = pal.mut) { left -= p; task { io { db.setLocal("noSeries", j(rejected() + p.key)) } } }
        } } }
    } }
}

// ---- Datos que faltan, de Open Library ----

@Composable
fun AuthorsCard(s: Estado) {
    val mine = remember(s.items) { s.items.orEmpty().filter { it.manga == null && !it.trash && !it.doc && !it.priv } }; val none = mine.filter { it.author.isEmpty() }
    Column(Modifier.padding(16.dp, 10.dp), Arrangement.spacedBy(8.dp)) { FoundCard(s); TwinsCard(s); Ways(s, if (none.isEmpty()) null else "Buscar los autores que faltan (${none.size})" to { s.complete(none, "autores") }, "autores", mine, "Repasar los nombres, sin internet") { s.checkNames() } }
}
/** Buscar lo que falta y, siempre a la vista, volver a buscarlo todo. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Ways(s: Estado, first: Pair<String, () -> Unit>?, what: String, mine: List<Item>, local: String, again: () -> Unit) = FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    first?.let { (t, f) -> Chip(t, icon = "search", onClick = f) }
    if (mine.isNotEmpty()) Chip("Volver a buscar", icon = "sync") { val min = (mine.size * 1.3 / 60).toInt(); s.menu("Volver a buscar $what", listOf(
        Option("search", "Por internet, en ${few(mine.size, "libro", "libros")} (${if (min < 2) "un minuto" else "unos $min minutos"})") { s.complete(mine, what + AGAIN) }, Option(if (what == "series") "list" else "user", local, act = again))) }
}
private const val AGAIN = " otra vez"
/** Un dato que se podría cambiar. `title`: el del libro, para enseñarlo sin volver a leerlo. */
class Cambio(val book: String, val title: String, val key: String, val name: String, val was: String, val now: String, val more: Map<String, JsonElement> = emptyMap(), val cover: Long = 0) {
    var on by mutableStateOf(was.isEmpty())
    fun save() = JsonObject(mapOf("b" to j(book), "t" to j(title), "k" to j(key), "n" to j(name), "w" to j(was), "v" to j(now), "m" to JsonObject(more), "c" to j(cover), "o" to j(on)))
    constructor(o: JsonObject) : this(o.str("b") ?: "", o.str("t") ?: "", o.str("k") ?: "", o.str("n") ?: "", o.str("w") ?: "", o.str("v") ?: "", (o["m"] as? JsonObject).orEmpty(), o.long("c")) { if (o.yes("o")) on = true }
}
/** Cómo se llama en la biblioteca un autor que da el catálogo. */
private fun known(app: lumbre.app.Lumbre): (String) -> String {
    val alias = aliasesOf(app.db); val count = app.db.items().filter { it.manga == null && !it.trash }.flatMap { it.author.split(", ") }.filter { it.isNotEmpty() && !isLone(it) }.groupingBy { it }.eachCount().toList().sortedByDescending { it.second }.map { it.first }; val seen = HashMap<String, String>()
    return { n -> seen.getOrPut(n) { alias[n] ?: if (n in count) n else count.firstOrNull { samePerson(it, n) } ?: n } }
}
/** Lo que Open Library sabe de un libro y Lumbre no. Tarda: a una petición por segundo. */
private fun lookFor(app: lumbre.app.Lumbre, ol: OpenLibrary, b: Item, one: Boolean, names: (String) -> String): List<Cambio> {
    val db = app.db; val f = db.file(b.id); val isbn = f?.let { if (b.format == "pdf") runCatching { pdfText(it) }.getOrNull()?.let { t -> if (t.contains("ISBN", true)) isbns(t.substring(t.indexOf("ISBN", ignoreCase = true))).firstOrNull() else null } else isbnOf(it, b.format) }
    val r = ol.find(isbn, b.title, b.author) ?: return emptyList(); val found = ArrayList<Cambio>()
    // con el nombre que ya tiene en la biblioteca, o el que eligió el usuario
    val mine = b.author.split(", ").filter { it.isNotEmpty() }; val now = r.author.split(", ").filter { it.isNotEmpty() }.map(names).distinct()
    if (now.isNotEmpty()) { val part = mine.firstNotNullOfOrNull { m -> if (isLone(m)) now.firstOrNull { !isLone(it) && sameWho(it, m) }?.let { m to it } else null }
        if (part != null) found += Cambio(b.id, b.title, "author", "Autor", b.author, mine.map { if (it == part.first) part.second else it }.distinct().joinToString(", ")).also { it.on = true } // «Fyodor» pasa a «Fyodor Dostoevsky»: solo se completa
        else if (mine.none { m -> now.any { sameWho(m, it) } }) found += Cambio(b.id, b.title, "author", "Autor", b.author, now.joinToString(", ")) }
    if (one && r.title.isNotEmpty() && bareTitle(r.title) != bareTitle(b.title)) found += Cambio(b.id, b.title, "title", "Título", b.title, r.title)
    if (r.series.isNotEmpty() && bareTitle(r.series) != bareTitle(b.series)) found += Cambio(b.id, b.title, "series", "Serie", b.series, r.series + if (r.pos.isNotEmpty()) " (${r.pos})" else "", mapOf("series" to j(r.series), "seriesPos" to j(r.pos)))
    if (r.cover > 0 && (one || db.cover(b.id) == null)) found += Cambio(b.id, b.title, "cover", "Carátula", if (db.cover(b.id) != null) "la que tiene" else "", "la de Open Library", cover = r.cover)
    return found
}
/** Una búsqueda de muchos libros: sigue sola, guarda lo que encuentra según llega y se retoma donde iba. Nada cambia hasta que se acepta. */
class Fichas(private val app: lumbre.app.Lumbre, private val catalog: () -> OpenLibrary = { OpenLibrary() }) {
    private val saved = (app.db.local("completar") as? JsonObject) ?: JsonObject(emptyMap())
    var left by mutableStateOf(saved.strs("left")); private set
    var total by mutableIntStateOf(saved.long("total").toInt()); private set
    var found by mutableStateOf(saved.objs("found").map(::Cambio)); private set
    var error by mutableStateOf<String?>(null); private set
    private var what = saved.str("what") ?: "datos"; private var held = saved.yes("held")
    val busy get() = app.tareas.of("fichas") != null
    @Synchronized private fun save() = app.db.setLocal("completar", if (left.isEmpty() && found.isEmpty()) null else JsonObject(mapOf("left" to j(left), "total" to j(total), "what" to j(what), "held" to j(held), "found" to kotlinx.serialization.json.JsonArray(found.map { it.save() }))))
    fun add(ids: List<String>, what: String) { if (left.isEmpty()) { total = 0; this.what = what } else if (what != this.what) this.what = "datos"; val new = ids.filter { it !in left }; left = left + new; total += new.size; go() }
    fun resume() { if (left.isNotEmpty() && !held) go() }
    fun drop(l: Collection<Cambio>) { synchronized(this) { found = found - l.toSet() }; save() }
    fun forget() { left = emptyList(); save() }
    fun go() {
        held = false; error = null; save(); if (busy || left.isEmpty()) return
        app.tareas.run("fichas", "Buscando $what", { hold -> held = true; save(); app.tareas.of("fichas")?.job?.cancel() }) {
            val ol = catalog(); val names = known(app); val only = when (what) { "autores$AGAIN" -> "author"; "series$AGAIN" -> "series"; else -> null }; val books = app.db.items().associateBy { it.id }
            while (left.isNotEmpty()) {
                val id = left.first(); at(total - left.size + 1, total); val b = books[id]
                // pudo ocultarse o irse a la papelera mientras tanto
                if (b != null && !b.trash && app.db.get("books", id)?.let { it.deleted || it.yes("priv") } == false) try {
                    val l = runInterruptible(kotlinx.coroutines.Dispatchers.IO) { lookFor(app, ol, b, false, names).filter { only == null || it.key == only } }; synchronized(this@Fichas) { found = found.filter { it.book != id } + l }
                } catch (e: CancellationException) { throw e } catch (e: Exception) { error = if (!app.manga.online()) "No hay conexión a internet." else e.message ?: "$e"; held = true; save(); return@run "$error Quedan ${left.size} por buscar: se puede seguir desde Autores o Series." }
                left = left - id; save()
            }
            val n = found.map { it.book }.distinct().size; if (n == 0) "Open Library no tiene nada que añadir" else "Encontré datos para ${few(n, "libro", "libros")}. Revísalos en Autores o en Series."
        }
    }
}
/** En Autores y en Series: lo encontrado y sin revisar, o lo que quedó por buscar. */
@Composable
private fun FoundCard(s: Estado) {
    val f = s.app.fichas; val n = f.found.filter { it.book !in s.veiled }.map { it.book }.distinct().size; if (n == 0 && (f.left.isEmpty() || f.busy)) return
    Surface(color = pal.card, shape = MaterialTheme.shapes.medium) { Row(Modifier.fillMaxWidth().padding(16.dp, 10.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) { Text(if (n > 0) "Datos encontrados para ${few(n, "libro", "libros")}" else "Una búsqueda a medias", fontWeight = FontWeight.SemiBold); Small(if (f.left.isNotEmpty()) "Quedan ${f.left.size} por buscar." else "Nada cambia hasta que lo aceptes.") }; Main("Revisar") { s.reviewFound() }
    } }
}
private suspend fun Estado.keep(go: List<Cambio>) {
    for ((id, l) in go.groupBy { it.book }) { io { lib.update(id, *l.filter { it.cover == 0L }.flatMap { listOf(it.key to j(it.now)) + it.more.toList() }.toTypedArray()) }
        for (c in l) if (c.cover != 0L) runCatching { val x = io { HTTP.newCall(Request.Builder().url("https://covers.openlibrary.org/b/id/${c.cover}-L.jpg").header("User-Agent", "Lumbre").build()).execute().use { r -> if (r.isSuccessful) r.body!!.byteStream().readUpTo(20 shl 20) else null } }; if (x != null) wearCover("books", id, x) } }
    toast("Datos guardados")
}
@Composable
private fun Changes(l: List<Cambio>, one: Boolean) = LazyColumn { items(l, { "${it.book}${it.key}" }) { c -> val first = l.firstOrNull { it.book == c.book } === c
    Column { if (first && !one) Text(c.title, Modifier.padding(top = 12.dp), fontWeight = FontWeight.SemiBold)
        Row(Modifier.fillMaxWidth().clickable { c.on = !c.on }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) { Column(Modifier.weight(1f)) { Text("${c.name}: ${c.now}"); if (c.was.isNotEmpty()) Small("Ahora: ${c.was}") }; Checkbox(c.on, null, Modifier.padding(8.dp)) } }
} }
/** Lo que va encontrando la búsqueda larga. Cerrarla no la para. */
fun Estado.reviewFound() { val f = app.fichas; sheet("Datos encontrados", lazy = true, actions = { close -> val l = f.found.filter { it.book !in veiled }; val go = l.filter { it.on }
    if (f.busy) TextButton({ app.tareas.of("fichas")?.let { app.tareas.stop(it) } }) { Text("Parar") } else if (l.isNotEmpty() || f.left.isNotEmpty()) TextButton({ task { if (confirm("Descartar lo encontrado", "Se olvidará lo que ha encontrado esta búsqueda. Tus libros se quedan como están.", "Descartar")) { f.forget(); f.drop(f.found); close() } } }) { Text("Descartar") }
    Main(if (go.isEmpty()) "Guardar" else "Guardar ${go.size}", enabled = go.isNotEmpty()) { if (!f.busy) close(); f.drop(l); task { keep(go) } } }) { Column(Modifier.padding(horizontal = 20.dp)) {
        val l = f.found.filter { it.book !in veiled }
        if (f.busy) { Small("${app.tareas.of("fichas")?.text}. Va despacio a propósito, para no saturar el catálogo. Puedes cerrar esto y seguir a lo tuyo: se avisa al terminar."); Bar((f.total - f.left.size) / f.total.coerceAtLeast(1).toFloat(), Modifier.padding(vertical = 8.dp)) }
        else if (f.left.isNotEmpty()) Row(verticalAlignment = Alignment.CenterVertically) { Small("${f.error ?: "Búsqueda parada."} Quedan ${f.left.size} por buscar.", Modifier.weight(1f)); TextButton({ f.go() }) { Text("Seguir") } }
        else Small(if (l.isEmpty()) "Open Library no tiene nada que añadir." else "Marca lo que quieras guardar; lo demás se descarta. Lo que ya tenía otro valor viene sin marcar.")
        Changes(l, false)
    } } }
/** `what`: qué se busca, para decirlo mientras dura. */
fun Estado.complete(books: List<Item>, what: String = "datos") = task {
    val list = books.filter { !it.priv && (books.size == 1 || !it.doc) }; if (list.isEmpty()) return@task
    if (!prefs.local("openLibrary")) { if (!confirm("Buscar en internet", "Se pregunta a Open Library, un catálogo libre, por el ISBN del libro o, si no lo lleva, por su título y su autor. No se envía nada más, y nunca se pregunta por documentos ni por lo que tengas oculto.", "Buscar")) return@task; prefs.saveLocal("openLibrary" to j(true)) }
    if (list.size > 1) { picked.clear(); askTasks(); app.fichas.add(list.map { it.id }, what); reviewFound(); return@task }
    val found = mutableStateListOf<Cambio>(); var done by mutableStateOf(false); var error by mutableStateOf<String?>(null); var job: Job? = null
    sheet("Completar datos", lazy = true, onClose = { job?.cancel() }, actions = { close -> val go = found.filter { it.on }; Main(if (go.isEmpty()) "Guardar" else "Guardar ${go.size}", enabled = go.isNotEmpty()) { close(); task { keep(go) } } }) { Column(Modifier.padding(horizontal = 20.dp)) {
        if (!done && error == null) { Small("Buscando…"); LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 8.dp)) } else Small(error ?: if (found.isEmpty()) "Open Library no tiene más datos de este libro." else "Marca lo que quieras guardar. Lo que ya tenía otro valor viene sin marcar."); Changes(found, true)
    } }
    job = scope.launch { try { found += runInterruptible(kotlinx.coroutines.Dispatchers.IO) { lookFor(app, OpenLibrary(), list[0], true, known(app)) }; done = true } catch (e: CancellationException) { throw e } catch (e: Exception) { error = if (!manga.online()) "No hay conexión a internet." else e.message ?: "$e" } }
}
