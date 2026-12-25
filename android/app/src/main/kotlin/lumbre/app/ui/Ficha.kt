package lumbre.app.ui

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import lumbre.app.datos.BY_NAME
import lumbre.app.datos.Item
import lumbre.app.datos.fold
import lumbre.nucleo.*

// Menú, ficha y colecciones de un libro (app/js/library/bookmenu.js) y sus citas (quotes.js).

/** Dónde está el archivo de un libro. */
enum class Place(val short: String, val text: String) {
    Here("Solo aquí", "Solo en este dispositivo"), Both("Aquí y en la nube", "En este dispositivo y en la nube"),
    Cloud("Solo en la nube", "Solo en la nube: se descarga al abrirlo"), Away("En otro dispositivo", "Ni aquí ni en la nube: lo tiene otro dispositivo"),
}
fun Estado.placeOf(id: String) = if (id in here) if (id in remote) Place.Both else Place.Here else if (id in remote) Place.Cloud else Place.Away

fun Estado.bookMenu(b: Item) {
    if (b.trash) { menu(b.title, listOf(Option("undo", "Restaurar") { task { io { lib.update(b.id, "trash" to j(false)) } } },
        Option("trash", "Eliminar definitivamente") { task { if (confirm("Eliminar definitivamente", "Se borrará «${b.title}» con sus citas y notas en todos tus dispositivos sincronizados. No se puede deshacer.", "Eliminar", true)) io { lib.destroy(b.id); forgetCover(b.id) } } })); return }
    val local = b.id in here; val linked = if (local) db.linked(b.id) else null; val alone = placeOf(b.id) == Place.Here
    menu(b.title, listOf(
        Option("book", "Acerca del documento") { about(b.id) },
        Option("edit", "Editar datos") { editInfo(b) },
        if (b.manga == null) Option("dict", "Completar datos por internet") { complete(listOf(b)) } else null,
        Option("palette", "Carátula") { coverMenu("books", b.id, b.title) },
        if (b.manga == null && !isComic(b.format)) Option(if (b.doc) "books" else "note", if (b.doc) "Es un libro: pasar a Libros" else "Es un documento: pasar a Documentos") { task { io { lib.update(b.id, "kind" to j(if (b.doc) "book" else "doc")) }; toast(if (b.doc) "Está en Libros" else "Está en Documentos") } } else null,
        Option("layers", "Colecciones") { editCollections(listOf(b)) },
        if (b.id in veiled) Option("lock", "Dejar de ocultar") { showBooks(listOf(b)) } else Option("lock", if (b.manga != null) "Ocultar este manga" else "Ocultar") { hideBooks(listOf(b)) },
        Option("user", "Modo niños", b.kid) { task { io { lib.update(b.id, "kid" to j(!b.kid)) }; toast(if (b.kid) "Quitado del modo niños" else "Visible en el modo niños") } },
        if (local) Option("save", "Guardar una copia del archivo") { task {
            val f = io { db.file(b.id) } ?: throw Exception("El archivo ya no está en su carpeta")
            if (saveFile(b.name, "application/octet-stream") { o -> f.inputStream().use { it.copyTo(o) } }) toast("Archivo guardado")
        } } else null,
        if (local && (linked != null || alone)) Option("close", if (linked != null) "Dejar de usar el archivo de este dispositivo" else "Quitar el archivo de este dispositivo") { task {
            val text = "El libro seguirá en tu catálogo con su progreso y sus citas. " + (if (linked != null) "El original no se borra: sigue en $linked. " else "") + (if (alone && linked == null) "No está en la nube: si no lo tienes en otro sitio, perderás el archivo. " else "") + "Para volver a leerlo aquí tendrás que descargarlo de la nube o añadirlo otra vez."
            if (confirm("Quitar el archivo", text, "Quitar", alone && linked == null)) io { db.dropFile(b.id) }
        } } else null,
        *moveOptions(b).toTypedArray(),
        Option("trash", "Mover a la papelera") { task { io { lib.update(b.id, "trash" to j(true)) }; toast("Movido a la papelera") } },
    ))
}

fun Estado.editInfo(b: Item) {
    val fields = listOf("title" to "Título", "author" to "Autor", "series" to "Serie", "seriesPos" to "Número en la serie").zip(listOf(b.title, b.author, b.series, b.pos)) { (k, l), v -> Triple(k, l, mutableStateOf(v)) }
    sheet("Editar datos", dialog = true, actions = { close -> TextButton(close) { Text("Cancelar") }; Main("Guardar") { task { io { lib.update(b.id, *fields.map { (k, _, v) -> k to j(v.value.trim()) }.toTypedArray(), "own" to j(true)) } }; close() } }) {
        for ((_, l, v) in fields) OutlinedTextField(v.value, { v.value = it }, Modifier.fillMaxWidth(), label = { Text(l) })
    }
}

fun Estado.editCollections(l: List<Item>) = sheet(if (l.size == 1) "Colecciones" else "Colecciones de ${l.size} libros") {
    val names = remember { items.orEmpty().flatMap { it.cols }.distinct().sortedWith(BY_NAME).toMutableStateList() }; val mine = remember { mutableStateMapOf<String, Int>().apply { for (b in l) for (c in b.cols) this[c] = (this[c] ?: 0) + 1 } }
    val put = { n: String, on: Boolean -> mine[n] = if (on) l.size else 0; task { io { db.batch { for (b in l) db.get("books", b.id)?.let { r -> val c = r.strs("cols"); if ((n in c) != on) lib.update(b.id, "cols" to j(if (on) c + n else c - n)) } } } } }
    for (n in names) Some(n, mine[n] ?: 0, l.size) { put(n, it) }
    Line("Nueva colección", Modifier.padding(20.dp, 10.dp)) { task { val n = prompt("Nueva colección", yes = "Crear") ?: return@task; if (n.isEmpty()) return@task; if (n !in names) names += n; put(n, true); offerSymbol(n) } }
}
/** Algo que pueden tener todos, algunos (`n` de `of`) o ninguno. */
@Composable
fun Some(text: String, n: Int, of: Int, onChange: (Boolean) -> Unit) = Row(Modifier.fillMaxWidth().clickable { onChange(n < of) }.padding(20.dp, 12.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
    Text(text, Modifier.weight(1f)); if (n in 1 until of) Small("$n de $of"); TriStateCheckbox(if (n == 0) ToggleableState.Off else if (n < of) ToggleableState.Indeterminate else ToggleableState.On, null)
}

/** Citas de un libro, o de todos, de la más antigua a la más nueva. Las marcas de página van aparte. */
fun Estado.notes(book: String? = null): List<Rec> = db.live("annotations").filter { it.str("type") != "mark" && (book == null || it.str("book") == book) }.sortedBy { it.long("created") }

fun Estado.about(id: String, onOpen: ((String?) -> Unit)? = null) = sheet("Acerca del documento") { close ->
    val v by db.version.collectAsState()
    val data by produceState<Pair<Rec?, List<Rec>>?>(null, v) { value = withContext(Dispatchers.IO) { db.get("books", id) to notes(id) } }
    val b = data?.first ?: return@sheet; val list = data!!.second; val item = items?.firstOrNull { it.id == id }
    Column(Modifier.padding(horizontal = 18.dp), Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            if (item != null) Cover(this@about, item, Modifier.size(96.dp, 140.dp))
            Column(Modifier.weight(1f), Arrangement.spacedBy(3.dp)) {
                Text(b.str("title") ?: "", fontWeight = FontWeight.SemiBold, fontSize = 17.sp); Text(b.str("author")?.ifEmpty { null } ?: "Autor desconocido", color = pal.mut)
                b.str("series")?.ifEmpty { null }?.let { Small("$it ${b.str("seriesPos") ?: ""}", color = pal.fg) }
                Small("${b.str("format")?.uppercase()} · ${size(b.long("size"))} · leído ${pct((b.num("progress") ?: 0.0).toFloat())}"); Small(placeOf(id).text); Small("Añadido el ${date(b.long("added"))}"); Small(b.str("name") ?: "")
            }
        }
        b.str("description")?.ifEmpty { null }?.let { Text(it) }
        Row(verticalAlignment = Alignment.CenterVertically) { Text("Mi reseña", Modifier.weight(1f).semantics { heading() }, fontWeight = FontWeight.SemiBold); IconBtn("edit", "Escribir reseña") { task { prompt("Mi reseña", b.str("review") ?: "", area = true)?.let { r -> io { lib.update(id, "review" to j(r)) } } } } }
        Text(b.str("review")?.ifEmpty { null } ?: "Sin reseña todavía.")
        if (list.isNotEmpty()) Row(verticalAlignment = Alignment.CenterVertically) { Text("Citas y notas (${list.size})", Modifier.weight(1f).semantics { heading() }, fontWeight = FontWeight.SemiBold); IconBtn("save", "Exportar citas") { exportQuotes(list, b.str("title")) } }
    }
    for (a in list) Quote(this, a, null) { close(); val at = a.str("cfi"); if (onOpen != null) onOpen(at) else open(id, at) }
}

@Composable
fun QuotesView(s: Estado) {
    val v by s.db.version.collectAsState(); val books = s.items ?: return; val q = fold(s.query ?: "")
    val all by produceState<List<Rec>?>(null, v) { value = withContext(Dispatchers.IO) { s.notes().asReversed() } }
    val by = remember(books) { books.associateBy { it.id } }
    val list = remember(all, by, q) { all?.filter { a -> val b = by[a.str("book")]; b != null && (q.isEmpty() || q in fold("${a.str("text")} ${a.str("note")} ${b.title}")) } } ?: return
    if (list.isEmpty()) return Empty("quote", if (q.isEmpty()) "Aún no hay citas" else "Sin resultados", if (q.isEmpty()) "Selecciona texto mientras lees y elige un color para guardarlo aquí." else "Ninguna cita coincide.")
    Quick({ i -> list.getOrNull(i - 1)?.let { monthOf(it.long("created")) } }) { st -> LazyColumn(Modifier.fillMaxSize(), st, contentPadding = bottom()) {
        item { Row(Modifier.padding(16.dp, 8.dp)) { Chip("Exportar a Markdown", icon = "save") { s.exportQuotes(list, null) } } }
        items(list, { it.id }) { a -> Quote(s, a, by[a.str("book")]) { s.open(a.str("book")!!, a.str("cfi")) } }
    } }
}

@Composable
fun Quote(s: Estado, a: Rec, book: Item?, onOpen: () -> Unit) {
    val c = color(COLORS[a.str("color")] ?: COLORS["yellow"]); val text = a.str("text") ?: ""; val note = a.str("note") ?: ""
    Column(Modifier.fillMaxWidth().padding(12.dp, 5.dp).background(pal.card, MaterialTheme.shapes.small).drawBehind { drawRect(c, size = Size(4.dp.toPx(), size.height)) }.clickable(onClick = onOpen).padding(start = 16.dp, end = 4.dp, top = 10.dp), Arrangement.spacedBy(6.dp)) {
        if (book != null) Small(book.title + if (book.author.isNotEmpty()) " · ${book.author}" else "", color = pal.fg)
        if (text.isNotEmpty()) Text(text, Modifier.padding(end = 10.dp)); if (note.isNotEmpty()) Text(note, Modifier.padding(end = 10.dp), pal.mut, fontStyle = FontStyle.Italic)
        CompositionLocalProvider(LocalContentColor provides pal.mut) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Small(listOfNotNull(a.str("chapter")?.ifEmpty { null }, date(a.long("created"))).joinToString(" · "), Modifier.weight(1f), lines = 1)
                IconBtn("note", "Editar nota") { s.editNote(a) }
                IconBtn("copy", "Copiar cita") { s.copy("«$text»" + (if (note.isNotEmpty()) "\n\n$note" else "") + if (book != null) "\n— ${book.title}" else "") }
                IconBtn("trash", "Eliminar cita") { s.task { if (s.confirm("Eliminar cita", "Se eliminará en todos tus dispositivos.", "Eliminar", true)) s.io { s.db.tombstone("annotations", a.id) } } }
            }
        }
    }
}
fun Estado.editNote(a: Rec) = task { prompt("Nota", a.str("note") ?: "", area = true)?.let { n -> io { db.put("annotations", a.with("note" to j(n))) } } }
fun Estado.copy(text: String) { app.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Lumbre", text)); toast("Copiado") }

fun Estado.exportQuotes(list: List<Rec>, title: String?) = task {
    val md = io { StringBuilder().apply {
        for ((id, l) in list.groupBy { it.str("book") }) {
            val b = db.get("books", id ?: ""); append("# ${b?.str("title") ?: "Libro"}\n\n"); b?.str("author")?.ifEmpty { null }?.let { append("*$it*\n\n") }
            for (n in l) { n.str("chapter")?.ifEmpty { null }?.let { append("**$it**\n\n") }; append("> ${(n.str("text") ?: "").replace("\n", "\n> ")}\n\n"); n.str("note")?.ifEmpty { null }?.let { append("$it\n\n") } }
        }
    }.toString() }
    if (saveFile("Citas${title?.let { " - " + it.replace(Regex("[\\\\/:*?\"<>|]"), "").take(60) } ?: ""}.md", "text/markdown") { it.write(md.toByteArray()) }) toast("Citas exportadas")
}
