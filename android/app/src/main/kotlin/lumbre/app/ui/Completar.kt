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
private fun JsonObjectOf(v: JsonElement?) = kotlinx.serialization.json.JsonObject(if (v == null) emptyMap() else mapOf("l" to v))
@Composable
fun SeriesCard(s: Estado) {
    val all = s.items ?: return; var turn by remember { mutableIntStateOf(0) }
    val found by produceState(emptyList<Proposal>(), all, turn) { value = s.io { seriesIn(volumes(all), s.rejected()) } }
    Column(Modifier.fillMaxWidth().padding(16.dp, 10.dp), Arrangement.spacedBy(8.dp)) {
        if (found.isNotEmpty()) Surface(color = pal.card, shape = MaterialTheme.shapes.medium) { Row(Modifier.fillMaxWidth().padding(16.dp, 10.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) { Text(if (found.size == 1) "Parece que hay una serie más" else "Parece que hay ${found.size} series más", fontWeight = FontWeight.SemiBold); Small("Por cómo se llaman tus libros.") }; Main("Ver") { s.seriesSheet(found) { turn++ } }
        } }
        val none = all.filter { it.manga == null && !it.trash && !it.doc && !it.priv && it.series.isEmpty() }; if (none.isNotEmpty()) Row { Chip("Buscar series por internet", icon = "search") { s.complete(none) } }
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
    val none = remember(s.items) { s.items.orEmpty().filter { it.manga == null && !it.trash && !it.doc && !it.priv && it.author.isEmpty() } }
    if (none.isNotEmpty()) Row(Modifier.padding(16.dp, 10.dp)) { Chip("Buscar los autores que faltan (${none.size})", icon = "search") { s.complete(none) } }
}
/** Un dato que se podría cambiar. */
private class Cambio(val book: Item, val key: String, val name: String, val was: String, val now: String, val more: Map<String, JsonElement> = emptyMap(), val cover: Long = 0) { var on by mutableStateOf(was.isEmpty()) }
fun Estado.complete(books: List<Item>) = task {
    val list = books.filter { !it.priv && (books.size == 1 || !it.doc) }; if (list.isEmpty()) return@task; val one = list.size == 1
    if (!prefs.local("openLibrary")) { if (!confirm("Buscar en internet", "Se pregunta a Open Library, un catálogo libre, por el ISBN del libro o, si no lo lleva, por su título y su autor. No se envía nada más, y nunca se pregunta por documentos ni por lo que tengas oculto.", "Buscar")) return@task; prefs.saveLocal("openLibrary" to j(true)) }
    val found = mutableStateListOf<Cambio>(); var done by mutableIntStateOf(0); var error by mutableStateOf<String?>(null); var job: Job? = null
    sheet(if (one) "Completar datos" else "Completar datos (${list.size} libros)", lazy = true, onClose = { job?.cancel() }, actions = { close -> val go = found.filter { it.on }; Main(if (go.isEmpty()) "Guardar" else "Guardar ${go.size}", enabled = go.isNotEmpty()) { close(); task {
        for ((b, l) in go.groupBy { it.book }) { io { lib.update(b.id, *l.filter { it.cover == 0L }.flatMap { listOf(it.key to j(it.now)) + it.more.toList() }.toTypedArray()) }
            for (c in l) if (c.cover != 0L) runCatching { val x = io { HTTP.newCall(Request.Builder().url("https://covers.openlibrary.org/b/id/${c.cover}-L.jpg").header("User-Agent", "Lumbre").build()).execute().use { r -> if (r.isSuccessful) r.body!!.byteStream().readUpTo(20 shl 20) else null } }; if (x != null) wearCover("books", b.id, x) } }
        toast("Datos guardados")
    } } }) { Column(Modifier.padding(horizontal = 20.dp)) {
        if (done < list.size && error == null) { Small("Buscando: $done de ${list.size}. Va despacio a propósito, para no saturar el catálogo; lo que cierres ahora se queda sin buscar."); Bar(done / list.size.toFloat(), Modifier.padding(vertical = 8.dp)) } else Small(error ?: if (found.isEmpty()) (if (one) "Open Library no tiene más datos de este libro." else "Open Library no tiene nada que añadir.") else "Marca lo que quieras guardar. Lo que ya tenía otro valor viene sin marcar.")
        LazyColumn { items(found, { "${it.book.id}${it.key}" }) { c -> val first = found.firstOrNull { it.book === c.book } === c
            Column { if (first && !one) Text(c.book.title, Modifier.padding(top = 12.dp), fontWeight = FontWeight.SemiBold)
                Row(Modifier.fillMaxWidth().clickable { c.on = !c.on }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) { Column(Modifier.weight(1f)) { Text("${c.name}: ${c.now}"); if (c.was.isNotEmpty()) Small("Ahora: ${c.was}") }; Checkbox(c.on, null, Modifier.padding(8.dp)) } }
        } }
    } }
    job = scope.launch {
        val ol = OpenLibrary()
        for (b in list) { try {
            val f = io { db.file(b.id) }; val isbn = f?.let { io { if (b.format == "pdf") runCatching { pdfText(it) }.getOrNull()?.let { t -> if (t.contains("ISBN", true)) isbns(t.substring(t.indexOf("ISBN", ignoreCase = true))).firstOrNull() else null } else isbnOf(it, b.format) } }
            val r = runInterruptible(kotlinx.coroutines.Dispatchers.IO) { ol.find(isbn, b.title, b.author) }
            if (r != null) {
                if (r.author.isNotEmpty() && !b.author.split(", ").any { sameWho(it, r.author) }) found += Cambio(b, "author", "Autor", b.author, r.author)
                if (one && r.title.isNotEmpty() && bareTitle(r.title) != bareTitle(b.title)) found += Cambio(b, "title", "Título", b.title, r.title)
                if (r.series.isNotEmpty() && bareTitle(r.series) != bareTitle(b.series)) found += Cambio(b, "series", "Serie", b.series, r.series + if (r.pos.isNotEmpty()) " (${r.pos})" else "", mapOf("series" to j(r.series), "seriesPos" to j(r.pos)))
                if (r.cover > 0 && (one || io { db.cover(b.id) == null })) found += Cambio(b, "cover", "Carátula", if (io { db.cover(b.id) } != null) "la que tiene" else "", "la de Open Library", cover = r.cover)
            }
        } catch (e: CancellationException) { throw e } catch (e: Exception) { error = if (!manga.online()) "No hay conexión a internet." else e.message ?: "$e"; return@launch }; done++ }
    }
}
