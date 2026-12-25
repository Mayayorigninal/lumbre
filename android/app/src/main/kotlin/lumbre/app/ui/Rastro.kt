package lumbre.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import lumbre.app.datos.Item
import lumbre.app.datos.fold
import lumbre.nucleo.*
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// Lo que deja la lectura: historial, tiempo, espacio ocupado y cómo leer sin dejar nada. También la cola de descargas y la franja de las tareas.

// ---- Tareas en marcha (Tareas.kt) ----

/** Arriba, en todas las secciones: qué se está haciendo y un botón para pararlo. */
@Composable
fun Going(s: Estado) {
    val l = s.app.tareas.list; val c = s.manga.cola
    for (t in l) key(t) { Row(Modifier.fillMaxWidth().background(pal.card).clickable { s.showTask(t.kind) }.padding(start = 16.dp, end = 4.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        t.part.let { p -> if (p == null) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp) else CircularProgressIndicator({ p }, Modifier.size(18.dp), strokeWidth = 2.dp, trackColor = pal.line) }
        Small(t.text, Modifier.weight(1f).padding(vertical = 8.dp), lines = 1); TextButton({ s.app.tareas.stop(t) }) { Text("Cancelar") }
    } }
    if (s.app.tareas.of("descargas") == null && c.list.isNotEmpty()) Row(Modifier.fillMaxWidth().background(pal.card).clickable { s.showTask("descargas") }.padding(start = 16.dp, end = 4.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Ico("save", Modifier.size(18.dp), pal.amber); Small("${few(c.list.size, "capítulo", "capítulos")} sin descargar" + (c.paused?.let { " · $it" } ?: ""), Modifier.weight(1f).padding(vertical = 8.dp), lines = 1); TextButton({ c.retry() }) { Text("Seguir") }
    }
}
/** La pantalla de cada tarea; también al tocar su notificación. */
fun Estado.showTask(kind: String) { when (kind) {
    "fichas" -> { if (section != "authors" && section != "series") go("authors"); reviewFound() }
    "descargas" -> { if (section != "manga") go("manga"); if (trail.lastOrNull() !is EnCola) trail += EnCola() }
    "capitulos" -> { go("manga"); tab = "news" }
    "fuentes" -> { val p = many(); if (section != "manga") go("manga"); if (trail.lastOrNull() !== p) { trail.remove(p); trail += p } }
    "anilist" -> go("manga")
} }
/** Sin permiso de avisos no se vería por dónde va al salir de la app: se pide la primera vez que hace falta. */
suspend fun Estado.askTasks() { if (!prefs.local("askedTasks")) { prefs.saveLocal("askedTasks" to j(true)); askNotify() } }

@Composable
fun QueueScreen(s: Estado) {
    val c = s.manga.cola; val l = c.list; val v by s.db.mangas.collectAsState()
    val off by produceState<Set<String>?>(null, l, v, s.app.hiddenOpen) { value = withContext(Dispatchers.IO) { if (s.app.hiddenOpen) emptySet() else l.map { it.m }.distinct().filter { id -> s.manga.lista.live(id)?.let(s.manga::isHidden) == true }.toSet() } }; val no = off ?: return
    if (l.isEmpty()) return Empty("save", "Nada por descargar", "Los capítulos que pidas esperarán aquí su turno. Se bajan de uno en uno, para no molestar a las webs.")
    LazyColumn(Modifier.fillMaxSize(), contentPadding = bottom()) {
        item { Column {
            Chips { if (c.paused != null) Chip("Seguir", icon = "play") { c.retry() } else if (s.app.tareas.of("descargas") != null) Chip("Pausar", icon = "pause") { c.pause() }; if (l.any { it.error != null } && c.paused == null) Chip("Reintentar los que fallaron", icon = "sync") { c.retry() }
                Chip("Vaciar la cola", icon = "trash") { s.task { if (s.confirm("Vaciar la cola", "No se bajarán ${few(l.size, "capítulo", "capítulos")}. Lo ya descargado se queda.", "Vaciar")) c.clear() } } }
            c.paused?.let { Small(it, Modifier.padding(18.dp, 4.dp), pal.amber) }
        } }
        items(l, { it.key }) { b -> Row(Modifier.fillMaxWidth().padding(18.dp, 6.dp, 4.dp, 6.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
            Ico(if (b.error != null) "close" else if (b.key == c.now) "save" else "clock", tint = if (b.error != null) pal.bad else if (b.key == c.now) pal.amber else pal.mut)
            Column(Modifier.weight(1f)) { Text(if (b.m in no) "Un manga oculto" else b.title, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis); Small(if (b.m in no) "Un capítulo" else b.name, lines = 1); (b.error ?: if (b.key == c.now && c.pages.isNotEmpty()) "Página ${c.pages}" else null)?.let { Small(it, color = if (b.error != null) pal.bad else pal.amber) } }
            IconBtn("close", "Quitar de la cola", tint = pal.mut) { c.drop(setOf(b.key)) }
        }; HorizontalDivider(color = pal.line) }
    }
}

// ---- Modo incógnito ----

fun Estado.incognito(on: Boolean) { prefs.saveLocal("incognito" to j(on)); toast(if (on) "Modo incógnito: lo que leas no dejará rastro hasta que salgas de él" else "Has salido del modo incógnito", on) }
/** Siempre a la vista mientras está puesto: si se olvida, parecería que Lumbre ya no recuerda por dónde se va. */
@Composable
fun Incognito(s: Estado) { if (s.app.incognito) Row(Modifier.fillMaxWidth().background(pal.fg).padding(start = 16.dp, end = 4.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
    Ico("mask", Modifier.size(20.dp), pal.bg); Small("Modo incógnito: no se guarda lo que lees", Modifier.weight(1f), pal.bg, 1); TextButton({ s.incognito(false) }) { Text("Salir", color = pal.bg, fontWeight = FontWeight.SemiBold) }
} }

// ---- Historial ----

/** Lo leído un día: un libro, o los capítulos de un manga ese día, con el último primero. */
class Leido(val day: Long, val items: List<Item>) { val last get() = items[0]; val key = "$day${last.id}" }
/** `gone`: lo que se quitó del historial y cuándo se había leído; `from`: cuándo se borró entero. */
fun historyOf(l: List<Item>, gone: Map<String, Long>, from: Long): List<Leido> = l.filter { !it.trash && it.opened > from && it.opened > (gone[it.id] ?: 0) }.sortedByDescending { it.opened }.groupBy { startOf(it.opened) to (it.manga ?: it.id) }.map { (k, x) -> Leido(k.first, x) }
@Composable
fun HistoryView(s: Estado) {
    val all = s.items ?: return; var turn by remember { mutableIntStateOf(0) }; val q = Buscado(s.query ?: ""); val by = mangas(s)?.associateBy { it.id } ?: return
    val list = remember(all, turn) { historyOf(all, (s.db.local("noHist") as? JsonObject).orEmpty().mapValues { (it.value as? kotlinx.serialization.json.JsonPrimitive)?.content?.toLongOrNull() ?: 0 }, JsonObject(mapOf("t" to (s.db.local("histFrom") ?: j(0)))).long("t")) }
    val see = remember(list, q) { list.filter { x -> q.isEmpty() || x.items.any { q.hits(it.search) } } }; val rows = remember(see) { see.groupBy { it.day }.flatMap { (d, l) -> listOf<Any>(d) + l } }
    if (list.isEmpty()) return Empty("history", "Sin historial", "Aquí queda, por días, lo que vas leyendo. Para leer sin que se apunte, usa «Modo incógnito» en el menú.")
    val drop = { x: Leido -> s.task { s.io { s.db.batch { s.db.setLocal("noHist", JsonObject((s.db.local("noHist") as? JsonObject).orEmpty() + x.items.associate { it.id to j(it.opened) })) } }; turn++ }; Unit }
    Quick({ i -> rows.getOrNull(i - 1)?.let { dayName(if (it is Leido) it.day else it as Long).replaceFirstChar { c -> c.uppercase() } } }) { st -> LazyColumn(Modifier.fillMaxSize(), st, contentPadding = bottom()) {
        item { Column { Chips { Chip("Borrar el historial", icon = "trash") { s.task { if (s.confirm("Borrar el historial", "Esta lista quedará vacía. No se olvida por dónde vas en cada libro ni qué capítulos has leído.", "Borrar", true)) { s.io { s.db.setLocal("histFrom", j(System.currentTimeMillis())); s.db.setLocal("noHist", null) }; turn++ } } } }
            if (see.isEmpty()) Text("Sin resultados", Modifier.padding(24.dp, 40.dp), pal.mut) } }
        items(rows, { if (it is Leido) it.key else "$it" }, { it is Leido }) { x -> if (x !is Leido) Text(dayName(x as Long).replaceFirstChar { it.uppercase() }, Modifier.fillMaxWidth().padding(18.dp, 14.dp, 18.dp, 6.dp), pal.acc, fontWeight = FontWeight.SemiBold) else {
            val b = x.last; val m = b.manga?.let(by::get)
            Row(Modifier.fillMaxWidth().clickable { s.open(b.id) }.padding(18.dp, 6.dp, 4.dp, 6.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
                if (m != null) Pic(s, m.str("cover"), m.id, "", Modifier.size(44.dp, 64.dp).clickable { s.go("manga"); s.openManga(m) }.semantics { contentDescription = "Ver ${m.str("title")}" }, m.long("cov")) else Cover(s, b, Modifier.size(44.dp, 64.dp), small = true)
                Column(Modifier.weight(1f)) { Text(m?.str("title") ?: b.title, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis); val chapter = if (m != null) b.title.removePrefix("${b.series} · ") else b.author
                    Small(listOf(chapter, if (x.items.size > 1) "y ${x.items.size - 1} más" else "").filter { it.isNotEmpty() }.joinToString(" "), lines = 1); Small("${SimpleDateFormat("HH:mm", Locale("es")).format(Date(b.opened))} · ${if (b.done || b.progress > .98f) "terminado" else "leído ${pct(b.progress)}"}", lines = 1) }
                IconBtn("close", "Quitar del historial", tint = pal.mut) { drop(x) }
            }
        } }
    } }
}

// ---- Estadísticas ----

fun lasting(ms: Long): String { val m = ms / 60_000; return if (m < 1) "0 min" else if (m < 60) "$m min" else if (m < 24 * 60) "${m / 60} h ${m % 60} min" else "${m / 1440} d ${m % 1440 / 60} h" }
private class Cifras(val today: Long, val week: List<Pair<Long, Long>>, val here: Long, val mihon: Long, val books: List<Pair<String, String>>, val mangas: List<Pair<String, String>>, val top: List<Pair<String, Long>>)
@Composable
fun StatsView(s: Estado) {
    val v by s.db.version.collectAsState()
    val c by produceState<Cifras?>(null, v) { value = withContext(Dispatchers.IO) {
        // lo oculto no cuenta nunca, ni siquiera abierto: un total que cambia al abrirlo también lo contaría
        val all = s.db.items().filter { !it.trash }; val off = s.manga.hiddenOf(all); val every = s.db.summaries(); val mangas = every.filter { !s.manga.isHidden(it) }; val no = every.filter(s.manga::isHidden).mapTo(HashSet()) { it.id } + all.filter { it.id in off }.mapNotNull { it.manga }
        val times = s.db.times().filter { it.book !in off && it.manga !in no }; val now = startOf(System.currentTimeMillis()); val mine = times.filter { it.day > 0 }
        val books = all.filter { it.manga == null && !it.doc && it.id !in off }; val names = mangas.associate { it.id to (it.str("title") ?: "") } + all.associate { it.id to it.title }
        val days = (6 downTo 0).map { d -> java.time.LocalDate.now().minusDays(d.toLong()).atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli() }; val per = mine.groupBy { it.day }.mapValues { (_, l) -> l.sumOf { it.ms } }
        val got = all.count { it.manga != null && it.id !in off && it.id in s.here }; val total = mangas.sumOf { it.long("count") }; val left = mangas.sumOf { it.long("left") }
        Cifras(per[now] ?: 0, days.map { it to (per[it] ?: 0) }, mine.sumOf { it.ms }, times.filter { it.day == 0L }.sumOf { it.ms },
            listOf("En tu biblioteca" to "${books.size}", "Leyendo" to "${books.count(NOW)}", "Leídos" to "${books.count { it.done || it.progress >= .995f }}", "Con citas" to "${s.db.live("annotations").filter { it.str("type") != "mark" }.mapNotNullTo(HashSet()) { a -> a.str("book")?.takeIf { it !in off } }.size}"),
            listOfNotNull("En tu lista" to "${mangas.size}", "Empezados" to "${mangas.count { it.long("left") < it.long("count") }}", "Leídos enteros" to "${mangas.count { it.long("count") > 0 && it.long("left") == 0L }}", "Capítulos" to "$total", "Capítulos leídos" to "${total - left}", "Capítulos descargados" to "$got",
                if (s.manga.ani.ready) "Enlazados con AniList" to "${mangas.count { (it["track"] as? JsonObject)?.yes("id") == true }}" else null),
            times.groupBy { it.manga ?: it.book }.mapNotNull { (k, l) -> names[k]?.let { it to l.sumOf { x -> x.ms } } }.filter { it.second >= 60_000 }.sortedByDescending { it.second }.take(5))
    } }; val x = c ?: return Waiting("Contando…")
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).navigationBarsPadding()) {
        Section("Tiempo de lectura") {
            Figures(listOf("Hoy" to lasting(x.today), "Últimos 7 días" to lasting(x.week.sumOf { it.second }), "En total" to lasting(x.here + x.mihon)))
            val top = x.week.maxOf { it.second }.coerceAtLeast(1)
            Row(Modifier.fillMaxWidth().widthIn(max = 520.dp).padding(top = 12.dp), Arrangement.spacedBy(8.dp), Alignment.Bottom) { for ((d, ms) in x.week) Column(Modifier.weight(1f).semantics(true) { contentDescription = "${dayName(d)}: ${lasting(ms)}" }, horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.fillMaxWidth().height((4 + 84 * ms / top).toInt().dp).clip(RoundedCornerShape(4.dp)).background(if (ms > 0) pal.acc else pal.line)); Small(SimpleDateFormat("EEEEE", Locale("es")).format(Date(d)).uppercase())
            } }
            Small("Se mide en este dispositivo y desde la versión 0.7. Si el libro se queda abierto sin pasar página, solo cuentan tres minutos." + if (x.mihon > 0) " El total incluye ${lasting(x.mihon)} de Mihon." else "")
            if (x.mihon == 0L) { Small("¿Venías de Mihon? Trae otra vez tu copia y se sumará lo que leíste allí; tu lista no se duplica."); Line("Traer mi copia de Mihon") { s.pickMihon() } }
        }
        Section("Libros") { Figures(x.books) }; Section("Manga") { Figures(x.mangas) }
        if (x.top.isNotEmpty()) Section("Lo que más has leído") { for ((n, ms) in x.top) Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), Arrangement.spacedBy(12.dp)) { Text(n, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis); Small(lasting(ms)) } }
        Small("Lo que tengas oculto no se cuenta aquí.", Modifier.padding(16.dp, 4.dp, 16.dp, 24.dp))
    }
}
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Figures(l: List<Pair<String, String>>) = FlowRow(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp), Arrangement.spacedBy(10.dp)) { for ((n, v) in l) Column(Modifier.widthIn(min = 100.dp).clip(MaterialTheme.shapes.medium).background(pal.card).padding(14.dp, 10.dp).semantics(true) {}) { Text(v, fontSize = 20.sp, fontWeight = FontWeight.SemiBold); Small(n) } }

// ---- Almacenamiento ----

/** Lo que ocupan los capítulos de un manga que guardó Lumbre. `again`: se pueden volver a traer de su web; los demás solo se borran de uno en uno y avisando. */
private class Peso(val again: Boolean, val m: Rec?, val title: String, val all: List<Item>, val read: List<Item>, sizes: Map<String, Long>) { val size = all.sumOf { sizes[it.id] ?: 0 }; val free = read.sumOf { sizes[it.id] ?: 0 } }
private class Sitio(val books: Long, val nBooks: Int, val covers: Long, val pages: Long, val veiled: Long, val list: List<Peso>)
private fun weigh(d: File): Long = d.walkBottomUp().filter { it.isFile }.sumOf { it.length() }
@Composable
fun SpaceView(s: Estado) {
    val v by s.db.version.collectAsState(); var turn by remember { mutableIntStateOf(0) }
    val c by produceState<Sitio?>(null, v, turn, s.app.hiddenOpen) { value = withContext(Dispatchers.IO) {
        val sizes = s.db.ownSizes(); val all = s.db.items().filter { it.id in sizes }; val off = if (s.app.hiddenOpen) emptySet() else s.manga.hiddenOf(all); val see = all.filter { it.id !in off }; val by = s.db.summaries().associateBy { it.id }; val books = see.filter { it.manga == null }
        val list = see.filter { it.manga != null }.groupBy { it.manga!! }.map { (id, l) -> val read = s.manga.lista.live(id)?.strs("read")?.toHashSet().orEmpty(); val m = by[id]; val again = m != null && s.manga.asks(m); Peso(again, m, m?.str("title") ?: l[0].series, l, if (!again) emptyList() else l.filter { it.chapter in read || it.done || it.progress > .98f }, sizes) }.sortedByDescending { it.size }
        Sitio(books.sumOf { sizes[it.id] ?: 0 }, books.size, s.db.coversSize(), weigh(s.manga.pagesDir) + weigh(File(s.app.cacheDir, "fuentes")), all.filter { it.id in off }.sumOf { sizes[it.id] ?: 0 }, list)
    } }; val x = c ?: return Waiting("Calculando…")
    val drop = { l: List<Item>, what: String, free: Long, again: Boolean -> s.task { if (s.confirm("Borrar descargas", "Se borrarán ${few(l.size, "capítulo descargado", "capítulos descargados")} $what (${size(free)}). ${if (again) "Seguirán en su manga, con lo leído, y se podrán volver a leer de su web o a descargar." else "Lumbre no sabe volver a descargarlos: no se podrán recuperar."}", "Borrar", true)) { s.io { for (b in l) s.db.dropFile(b.id) }; turn++; s.toast("Liberados ${size(free)}") } }; Unit }
    val read = x.list.flatMap { it.read }; val free = x.list.sumOf { it.free }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = bottom()) {
        item { Column {
            Section("Lo que ocupa Lumbre") {
                for ((n, z) in listOf("Capítulos descargados" to x.list.sumOf { it.size }, "Libros copiados (${x.nBooks})" to x.books, "Carátulas" to x.covers, "Páginas y portadas de paso" to x.pages) + if (x.veiled > 0) listOf("Lo oculto" to x.veiled) else emptyList()) Row(Modifier.fillMaxWidth().padding(vertical = 5.dp)) { Text(n, Modifier.weight(1f)); Small(size(z)) }
                Small("No cuentan los libros que se leen desde su carpeta ni lo descargado con Mihon y Kotatsu: esos archivos no son de Lumbre y aquí no se tocan.")
                Row(Modifier.padding(top = 6.dp), Arrangement.spacedBy(8.dp)) { if (read.isNotEmpty()) Main("Borrar lo ya leído (${size(free)})") { drop(read, "que ya has leído", free, true) }; if (x.pages > 1_000_000) Line("Vaciar lo de paso") { s.task { s.io { s.manga.pagesDir.deleteRecursively(); File(s.app.cacheDir, "fuentes").deleteRecursively() }; turn++; s.toast("Hecho. Se volverá a traer cuando haga falta.") } } }
            }
            if (x.list.isEmpty()) Text("No hay capítulos descargados con Lumbre.", Modifier.padding(18.dp, 20.dp), pal.mut)
        } }
        items(x.list, { it.all[0].id }) { p -> Row(Modifier.fillMaxWidth().clickable { s.menu(p.title, listOf(
            if (p.read.isNotEmpty()) Option("check", "Borrar los ${p.read.size} ya leídos (${size(p.free)})") { drop(p.read, "de «${p.title}» que ya has leído", p.free, true) } else null, Option("trash", "Borrar todos (${size(p.size)})") { drop(p.all, "de «${p.title}»", p.size, p.again) },
            p.m?.let { m -> Option("book", "Ver el manga") { s.go("manga"); s.openManga(m) } })) }.padding(18.dp, 8.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
            Pic(s, p.m?.str("cover"), p.m?.id, "", Modifier.size(40.dp, 58.dp), p.m?.long("cov") ?: 0)
            Column(Modifier.weight(1f)) { Text(p.title, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis); Small(few(p.all.size, "capítulo", "capítulos") + if (p.read.isNotEmpty()) " · ${few(p.read.size, "leído", "leídos")}" else "", lines = 1) }; Text(size(p.size), color = pal.acc)
        }; HorizontalDivider(color = pal.line) }
    }
}
