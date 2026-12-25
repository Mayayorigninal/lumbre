package lumbre.app.ui

import android.net.Uri
import androidx.compose.foundation.background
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import lumbre.app.datos.fold
import lumbre.app.datos.walkArchive
import lumbre.nucleo.*
import java.io.File
import java.net.URLDecoder
import java.net.URLEncoder

// Diccionario y palabras guardadas (app/js/dictionary.js).

private fun Estado.dictDir() = File(app.filesDir, "diccionarios").apply { mkdirs() }
fun Estado.dicts(): List<Pair<String, File>> = dictDir().listFiles().orEmpty().filter { it.isDirectory && !it.name.endsWith(".nuevo") }.map { URLDecoder.decode(it.name, "UTF-8") to it }

fun Estado.lookup(text: String, book: String? = null, lang: String = "") {
    val word = text.trim { !it.isLetterOrDigit() }; if (word.isEmpty()) return
    val id = word.lowercase(); val found = mutableStateListOf<Found>(); val state = mutableStateOf<String?>("Buscando…"); val saved = mutableStateOf<Rec?>(null)
    val short = { found.firstNotNullOfOrNull { shortDef(it.lines).ifEmpty { null } } ?: "" }
    val job = task {
        saved.value = io { db.get("words", id)?.takeIf { !it.deleted } }; var failed = false
        for ((n, d) in io { dicts() }) runCatching { io { StarDict(d).lookup(word) } }.onSuccess { l -> if (l.isNotEmpty()) found += Found(n, l.map { Line(it) }) }.onFailure { android.util.Log.w("Lumbre", n, it) }
        val langs = listOf(prefs.of("app").str("dictLang") ?: "es", lang).filter { it in LANGS }.distinct()
        for (l in langs) try { val x = io { wiktionary(word, l) }; if (x.isNotEmpty()) found += Found("Wikcionario · ${LANGS[l]}", x) } catch (e: java.io.IOException) { failed = true }
        if (found.isEmpty() && !failed) try { val x = io { wikipedia(word, langs.firstOrNull() ?: "es") }; if (x.isNotEmpty()) found += Found("Wikipedia", x) } catch (e: java.io.IOException) { failed = true }
        state.value = if (found.isNotEmpty()) null else if (failed) "Sin conexión con Wikcionario. En Ajustes puedes instalar un diccionario para usarlo sin internet." else "No encontré «$word»."
        saved.value?.let { w -> if (w.str("def").isNullOrEmpty() && short().isNotEmpty()) io { db.put("words", w.with("def" to j(short()))) } }
    }
    sheet(word, onClose = { job.cancel() }) { Column(Modifier.padding(horizontal = 20.dp), Arrangement.spacedBy(6.dp)) {
        Chip(if (saved.value != null) "Guardada en mi diccionario" else "Guardar en mi diccionario", saved.value != null, "star") { task {
            val now = saved.value
            saved.value = io { if (now != null) { db.tombstone("words", id); null } else db.put("words", JsonObject(mapOf("id" to j(id), "word" to j(word), "def" to j(short()), "book" to j(book), "lang" to j(lang), "created" to j(System.currentTimeMillis())))) }
        } }
        for (f in found) { Small(f.source, Modifier.padding(top = 8.dp)); for (l in f.lines) Text(l.text, fontWeight = if (l.head) FontWeight.SemiBold else null, color = if (l.head) pal.acc else pal.fg) }
        state.value?.let { Text(it, color = pal.mut) }
    } }
}

@Composable
fun WordsView(s: Estado) {
    val v by s.db.version.collectAsState(); val q = Buscado(s.query ?: ""); val books = remember(s.items) { s.items.orEmpty().associateBy { it.id } }
    val all by produceState<List<Rec>?>(null, v) { value = withContext(Dispatchers.IO) { s.db.live("words").sortedByDescending { it.long("created") } } }
    val list = all?.filter { q.hits("${it.str("word")} ${it.str("def")}") } ?: return
    if (list.isEmpty()) return Empty("dict", if (q.isEmpty()) "Tu diccionario está vacío" else "Sin resultados", "Selecciona una palabra mientras lees, toca Diccionario y guárdala con la estrella.")
    LazyColumn(contentPadding = bottom()) { items(list, { it.id }) { w ->
        Row(Modifier.fillMaxWidth().background(pal.card).clickable { s.lookup(w.str("word") ?: "", lang = w.str("lang") ?: "") }.padding(18.dp, 10.dp, 4.dp, 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) { Text(w.str("word") ?: "", fontWeight = FontWeight.SemiBold); w.str("def")?.ifEmpty { null }?.let { Text(it) }; Small(listOfNotNull(books[w.str("book")]?.title, date(w.long("created"))).joinToString(" · ")) }
            IconBtn("trash", "Eliminar palabra", tint = pal.mut) { s.task { if (s.confirm("Eliminar palabra", "«${w.str("word")}» se quitará de tu diccionario.", "Eliminar", true)) s.io { s.db.tombstone("words", w.id) } } }
        }
        HorizontalDivider(color = pal.line)
    } }
}

/** Ajustes de diccionarios y letras propias. */
@Composable
fun ColumnScope.DictSettings(s: Estado) {
    val a = s.prefs.of("app"); val langs = LANGS.toList(); var turn by remember { mutableIntStateOf(0) }
    Select(s, "Definiciones en", langs, a.str("dictLang") ?: "es") { s.prefs.save("app", "dictLang" to j(it)) }
    Select(s, "Traducir a", langs, a.str("transLang") ?: "es") { s.prefs.save("app", "transLang" to j(it)) }
    val list by produceState(emptyList<Pair<String, File>>(), turn) { value = withContext(Dispatchers.IO) { s.dicts() } }
    for ((n, f) in list) Row(verticalAlignment = Alignment.CenterVertically) { Text(n, Modifier.weight(1f)); IconBtn("trash", "Quitar $n", tint = pal.mut) { s.task { if (s.confirm("Quitar diccionario", "Se quitará «$n» de este dispositivo.", "Quitar", true)) { s.io { f.deleteRecursively() }; turn++ } } } }
    Small("Para usarlo sin internet, instala un diccionario StarDict: un ZIP, o sus archivos .ifo, .idx y .dict.dz a la vez.")
    Line("Instalar diccionario") { s.task { val u = s.pickSome(); if (u.isNotEmpty()) { s.busy = "Instalando diccionario…"; try { s.toast("Instalado: ${s.io { s.installDict(u) }}") } finally { s.busy = null }; turn++ } } }
}
private fun Estado.installDict(list: List<Uri>): String {
    val tmp = File(app.cacheDir, "dic${System.nanoTime()}").apply { mkdirs() }
    try {
        val files = LinkedHashMap<String, File>(); var n = 0
        for (u in list) { val f = File(tmp, "${n++}"); (app.contentResolver.openInputStream(u) ?: throw Exception("No se pudo leer")).use { i -> f.outputStream().use { i.copyTo(it) } }; files[lib.nameOf(u)] = f }
        if (files.size == 1 && !Regex("\\.(ifo|idx|dict|dz)$", RegexOption.IGNORE_CASE).containsMatchIn(files.keys.first())) { val z = files.values.first(); files.clear(); walkArchive(z) { name, read -> File(tmp, "${n++}").let { f -> f.outputStream().use(read); files[name] = f }; true } }
        return StarDict.install(files) { File(dictDir(), URLEncoder.encode(it, "UTF-8")) }
    } finally { tmp.deleteRecursively() }
}

@Composable
fun ColumnScope.FontSettings(s: Estado) {
    var turn by remember { mutableIntStateOf(0) }; val list = remember(turn, s.prefs.version.intValue) { s.db.fonts().keys.sorted() }
    for (n in list) Row(verticalAlignment = Alignment.CenterVertically) { Text(n, Modifier.weight(1f)); IconBtn("trash", "Quitar $n", tint = pal.mut) { s.task { s.io { s.db.fonts()[n]?.delete() }; if (s.prefs.of("reading").str("font") == "user:$n") s.prefs.save("reading", "font" to j("literata")); turn++ } } }
    Line("Añadir letra (TTF, OTF o WOFF2)") { s.task {
        for (u in s.pickSome()) { val name = s.io { s.lib.nameOf(u) }
            if (!Regex("\\.(ttf|otf|woff2?)$", RegexOption.IGNORE_CASE).containsMatchIn(name)) { s.toast("«$name» no es un tipo de letra"); continue }
            s.io { s.app.contentResolver.openInputStream(u)!!.use { s.db.setFont(name.substringBeforeLast('.'), it.readUpTo(30 shl 20)) } } }
        turn++
    } }
}
