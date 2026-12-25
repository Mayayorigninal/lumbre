package lumbre.app.ui

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import lumbre.app.datos.BY_NAME
import lumbre.app.datos.fold
import lumbre.app.manga.*
import lumbre.nucleo.*

// Cambiar de fuente: ver cómo lleva un manga cada una, comparar una página y pasar varios de golpe. La idea es la de la migración de Mihon.

/** Un manga en todas las fuentes. */
class EnComparar(val from: Rec) : Pantalla("Cambiar de fuente") {
    var mine by mutableStateOf<Rec?>(null); val rows = mutableStateListOf<Vez>(); val bad = mutableStateListOf<String>(); var total by mutableIntStateOf(-1); var done by mutableIntStateOf(0); var error by mutableStateOf<String?>(null); var job: Job? = null
}
/** La misma página en dos fuentes. */
class EnParejas(val a: Rec, val b: Rec, val list: List<Pair<Rec, Rec>>) : Pantalla("Comparar una página") { var at by mutableIntStateOf(list.lastIndex) }
/** Varios mangas a la vez. */
class EnVarios : Pantalla("Cambiar varios de fuente") {
    val on = mutableStateMapOf<String, Boolean>(); var from by mutableStateOf<String?>(null)
    val tries = mutableStateListOf<Intento>(); var job by mutableStateOf<Job?>(null); var moving by mutableStateOf<String?>(null)
    var hideNone by mutableStateOf(false); var onlyMore by mutableStateOf(false)
}
class Intento(val m: Rec) { val s = spread(m.objs("chapters")); var found by mutableStateOf<Vez?>(null); var state by mutableStateOf("wait"); var on by mutableStateOf(false) }

private fun top(s: Spread) = s.top?.let { "hasta el ${plainNumber(it)}" }
private fun line(s: Spread) = listOfNotNull(if (s.count == 1) "1 capítulo" else "${s.count} capítulos", if (s.parts > 1) "en ${s.parts} temporadas" else top(s), if (s.gaps == 1) "falta 1" else if (s.gaps > 0) "faltan ${s.gaps}" else null, s.last.takeIf { it > 0 }?.let { "último: ${date(it)}" }).joinToString(" · ")
/** Qué se gana o se pierde al cambiar. */
private fun gain(was: Spread, now: Spread): Pair<String, Boolean>? {
    if (was.odd || now.odd) return if (was.count == now.count) null else "numera los capítulos de otra forma: compara antes" to false
    val d = (now.top ?: return null) - (was.top ?: return null)
    return if (d > 0) "va ${plainNumber(d)} por delante" to true else if (d < 0) "va ${plainNumber(-d)} por detrás" to false else if (now.gaps < was.gaps) "va igual y le faltan menos" to true else if (now.gaps > was.gaps) "va igual y le faltan más" to false else null
}

// ---- Qué fuentes se miran y en qué orden ----

private fun Estado.moveOrder(): List<String>? = prefs.localStr("mangaMove")?.split(',')?.filter { it.isNotEmpty() }
private suspend fun Estado.allSources() = (motores.sources.value ?: source("sources").jsonArray.map { it.jsonObject }).distinctBy { it.id }.filter { visibleSource(it) }.sortedWith(compareBy(BY_NAME) { it.str("name") ?: "" })
private suspend fun Estado.moveSources(): List<Rec> { val all = allSources(); val by = all.associateBy { it.id }; return moveOrder()?.mapNotNull(by::get)?.ifEmpty { null } ?: all }
private fun Estado.pickSources(then: () -> Unit) = task {
    val all = allSources(); if (all.isEmpty()) throw Exception("Aún no hay fuentes. Instala una extensión y revisa los idiomas en Extensiones.")
    val was = moveOrder(); val list = (was.orEmpty().mapNotNull { id -> all.firstOrNull { it.id == id } } + all.filter { was == null || it.id !in was }).toMutableStateList(); val on = mutableStateMapOf<String, Boolean>().apply { for (x in all) this[x.id] = was == null || x.id in was }
    sheet("Fuentes donde buscar", lazy = true, actions = { close -> val n = list.count { on[it.id] == true }; Main("Guardar", enabled = n > 0) { prefs.saveLocal("mangaMove" to j(if (n == list.size && list.map { it.id } == all.map { it.id }) "" else list.filter { on[it.id] == true }.joinToString(",") { it.id })); close(); then() } }) { Column(Modifier.padding(horizontal = 20.dp)) {
        Small("Cuantas menos elijas, antes acaba y menos se molesta a las webs. Si dos van igual, gana la de más arriba.")
        LazyColumn { items(list, { it.id }) { x -> val i = list.indexOf(x); Row(Modifier.fillMaxWidth().clickable { on[x.id] = on[x.id] != true }, verticalAlignment = Alignment.CenterVertically) { Checkbox(on[x.id] == true, null, Modifier.padding(8.dp)); Column(Modifier.weight(1f)) { Text(x.str("name") ?: ""); Small(langName(x.str("lang"))) }; if (i > 0) IconBtn("up", "Subir ${x.str("name")}", tint = pal.mut) { list.removeAt(i); list.add(i - 1, x) } } } }
    } }
}

// ---- Un manga en todas ----

private suspend fun Estado.seek(m: Rec) = Busca(manga, m, (motores.sources.value ?: source("sources").jsonArray.map { it.jsonObject }).firstOrNull { it.str("id") == m.str("source") }?.str("lang"))
/** «Sí es» o «No es el mismo»: se recuerda, también en los otros dispositivos. */
private fun Estado.settle(m: Rec, v: Vez, /** null: ni una cosa ni la otra, como estaba */ same: Boolean?) = db.batch { manga.lista.live(m.id)?.let { x -> val id = v.m.id; val put = { k: String, on: Boolean -> k to j((x.strs(k) - id + if (on) listOf(id) else emptyList()).distinct()) }; db.put("mangas", x.with(put("same", same == true), put("nosame", same == false))) } }

private fun Estado.compare(p: EnComparar) { p.job?.cancel(); p.rows.clear(); p.bad.clear(); p.done = 0; p.total = -1; p.error = null; p.job = scope.launch { try {
    p.mine = io { manga.lista.live(p.from.id) } ?: p.from; val m = p.mine!!; val l = moveSources().filter { it.id != m.str("source") }; p.total = l.size
    manga.wakeUp(); manga.findAll(seek(m), l) { x, r -> p.done++; r.onSuccess { if (it != null) { p.rows += it; p.rows.sortWith(BETTER.thenBy { v -> l.indexOf(v.source) }) } }.onFailure { p.bad += (x.str("name") ?: "") + if (it is Descansa) " (pide esperar)" else "" } }
} catch (e: CancellationException) { throw e } catch (e: Exception) { p.error = manga.why(e) } } }
@Composable
fun CompareScreen(s: Estado, p: EnComparar) {
    LaunchedEffect(p) { if (p.job == null) s.compare(p) }
    val m = p.mine ?: return Waiting("Preparando…"); val was = remember(m) { spread(m.objs("chapters")) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = bottom()) {
        item { Column {
            Text(m.str("title") ?: "", Modifier.padding(18.dp, 14.dp, 18.dp, 0.dp), fontWeight = FontWeight.SemiBold)
            Chips { if (p.job?.isActive == true && p.done < p.total) Chip("Parar") { p.job?.cancel(); p.total = p.done } else Chip("Buscar otra vez", icon = "sync") { s.compare(p) }; Chip("Elegir fuentes") { s.pickSources { s.compare(p) } }; Chip("Buscar a mano", icon = "search") { s.trail += EnTodas(m.str("title") ?: "", m) }; (m["prev"] as? JsonObject)?.let { v -> Chip("Volver a ${v.str("sourceName")}") { s.moveTo(m, v.with("id" to j(mangaId(v.str("source") ?: "", v.str("url") ?: "")))) } } }
            Small(p.error ?: when { p.total < 0 -> "Buscando…"; p.total == 0 && p.rows.isEmpty() -> "No hay otra fuente. Instala otra extensión y revisa los idiomas en Extensiones."; p.done < p.total -> "Buscando: ${p.done} de ${p.total} fuentes"; else -> (if (p.rows.isEmpty()) "Ninguna otra lo tiene" else "Lo tienen ${p.rows.size} de ${p.total}") + if (p.bad.isNotEmpty()) " · sin respuesta: ${p.bad.joinToString(", ")}" else "" }, Modifier.padding(18.dp, 4.dp))
            Column(Modifier.fillMaxWidth().padding(18.dp, 10.dp)) { Text("${m.str("sourceName")} (la de ahora)", color = pal.acc, fontWeight = FontWeight.SemiBold); Small(line(was)) }; HorizontalDivider(color = pal.line)
        } }
        items(p.rows, { it.m.id }) { v -> val g = gain(was, v.s)
            val menu: () -> Unit = { s.menu("${v.source.str("name")}", listOf(Option("sync", "Pasar a esta fuente") { s.moveTo(m, v.m, v.d) },
                if (common(m.objs("chapters"), v.chapters).isNotEmpty()) Option("pages", "Ver la misma página en las dos") { s.trail += EnParejas(m, v.m, common(m.objs("chapters"), v.chapters)) } else null, Option("book", "Ver su ficha") { s.openManga(v.m) },
                if (v.sure) null else Option("check", "Sí es el mismo") { s.task { s.io { s.settle(m, v, true) }; val i = p.rows.indexOf(v); if (i >= 0) p.rows[i] = Vez(v.source, v.m, v.d, Juicio(true, 0, "Lo confirmaste tú", true), v.lang) } },
                Option("close", "No es el mismo") { s.task { s.io { s.settle(m, v, false) }; p.rows -= v; s.undo("No se volverá a proponer") { s.settle(m, v, if (v.m.id in m.strs("same")) true else null); s.scope.launch { p.rows += v; p.rows.sortWith(BETTER) } } } })) }
            Row(Modifier.fillMaxWidth().clickable(onClick = menu).padding(18.dp, 10.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
                Pic(s, v.m.str("cover"), null, "", Modifier.size(44.dp, 64.dp))
                Column(Modifier.weight(1f)) {
                    Text("${v.source.str("name")} · ${langName(v.source.str("lang"))}", fontWeight = FontWeight.SemiBold); if (v.m.str("title") != m.str("title")) Small("«${v.m.str("title")}»", lines = 2, color = pal.fg); Small(v.j.why, color = if (v.sure) pal.mut else pal.amber); if (v.lang == false) Small("Está en otro idioma", color = pal.amber)
                    Small(line(v.s)); g?.let { (t, good) -> Small(t.replaceFirstChar { it.uppercase() }, color = if (good) pal.amber else pal.mut) }
                }
                IconBtn("more", "Opciones de ${v.source.str("name")}", tint = pal.mut) { menu() }
            }
            HorizontalDivider(color = pal.line)
        }
    }
}

// ---- La misma página en dos ----

@Composable
fun PairScreen(s: Estado, p: EnParejas) = Column(Modifier.fillMaxSize().navigationBarsPadding()) {
    val (a, b) = p.list[p.at]; var page by remember(p.at) { mutableIntStateOf(0) }; var gap by remember(p.at) { mutableIntStateOf(0) }; var big by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().background(pal.card).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        IconBtn("prev", "Capítulo anterior") { if (p.at > 0) p.at-- }; Text("Capítulo ${numberOf(a)?.let(::plainNumber)}", Modifier.weight(1f), textAlign = androidx.compose.ui.text.style.TextAlign.Center); IconBtn("next", "Capítulo siguiente") { if (p.at < p.list.lastIndex) p.at++ }
        IconBtn("prev", "Página anterior") { if (page > 0) page-- }; Text("Pág. ${page + 1}"); IconBtn("next", "Página siguiente") { page++ }
    }
    Row(Modifier.weight(1f)) { Pane(s, p.a, a, page, big, Modifier.weight(1f)) { big = !big }; VerticalDivider(color = pal.line); Pane(s, p.b, b, (page + gap).coerceAtLeast(0), big, Modifier.weight(1f)) { big = !big } }
    Row(Modifier.fillMaxWidth().background(pal.card).padding(8.dp, 0.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) { Small("Toca para ampliar. Si una lleva portada de más, ajusta la de la derecha:", Modifier.weight(1f)); IconBtn("prev", "Derecha: una página menos") { gap-- }; Text(if (gap > 0) "+$gap" else "$gap"); IconBtn("next", "Derecha: una página más") { gap++ } }
}
private class Look(val img: androidx.compose.ui.graphics.ImageBitmap?, val text: String, val bad: Boolean = false)
@Composable
private fun Pane(s: Estado, m: Rec, c: Rec, i: Int, big: Boolean, modifier: Modifier, tap: () -> Unit) = Column(modifier.fillMaxHeight()) {
    val x by produceState<Look?>(null, m.id, c.str("url"), i) { value = null; value = try {
        val h = s.manga.sheets(m, c); val n = h.count(); if (i >= n) Look(null, "Solo tiene $n páginas", true) else { val f = h.load(i); s.io {
            val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }; BitmapFactory.decodeFile(f.path, o); val size = "${o.outWidth} × ${o.outHeight}"
            o.inJustDecodeBounds = false; o.inSampleSize = 1; while (o.outWidth / o.inSampleSize > 2000 || o.outHeight / o.inSampleSize > 3000) o.inSampleSize *= 2
            Look(BitmapFactory.decodeFile(f.path, o)?.asImageBitmap(), "Página ${i + 1} de $n · $size · ${size(f.length())}")
        } }
    } catch (e: CancellationException) { throw e } catch (e: Exception) { Look(null, s.manga.why(e), true) } }
    Text(m.str("sourceName") ?: "", Modifier.padding(10.dp, 8.dp, 10.dp, 0.dp), fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis); Small(x?.text ?: "Cargando…", Modifier.padding(horizontal = 10.dp), if (x?.bad == true) pal.bad else pal.mut)
    Box(Modifier.weight(1f).fillMaxWidth().clipToBounds().clickable(onClick = tap).semantics { contentDescription = "Página de ${m.str("sourceName")}" }, Alignment.Center) { val img = x?.img; if (img != null) Image(img, null, Modifier.fillMaxSize().graphicsLayer { if (big) { scaleX = 2.5f; scaleY = 2.5f } }, contentScale = ContentScale.Fit) else if (x == null) CircularProgressIndicator() }
}

// ---- Varios mangas a la vez ----

/** La pantalla de cambiar varios: la que tenga algo a medias, o una nueva. Sale de la actividad para no perderse al cerrarla. */
private var unfinished: EnVarios? = null
fun Estado.many(): EnVarios = unfinished?.takeIf { it.tries.isNotEmpty() || it.job != null } ?: EnVarios().also { unfinished = it }
private fun Estado.searchMany(p: EnVarios, list: List<String>) { unfinished = p; p.tries.clear(); p.job = Job(); task { askTasks() }; app.tareas.run("fuentes", "Buscando en otras fuentes") { try { withContext(Dispatchers.Main) {
    val l = moveSources(); p.tries += io { list.mapNotNull { manga.lista.live(it) } }.map(::Intento)
    val mine = p.tries.toList(); for ((i, t) in mine.withIndex()) { at(i + 1, mine.size); t.state = "busy"; val all = ArrayList<Vez>(); var bad = 0
        manga.findAll(seek(t.m), l.filter { it.id != t.m.str("source") }, few = true) { _, r -> r.onSuccess { if (it != null && it.j.rank < 4) all += it }.onFailure { bad++ } }
        t.found = all.sortedWith(BETTER.thenBy { v -> l.indexOf(v.source) }).firstOrNull(); t.state = if (t.found == null) (if (bad > 0) "bad" else "none") else "done"
        t.on = t.found?.safe(t.s) == true }
    }; "Aparecen en otra fuente ${p.tries.count { it.found != null }} de ${p.tries.size}. Elige cuáles pasar." } finally { p.job = null; for (x in p.tries.toList()) if (x.state in setOf("wait", "busy")) p.tries -= x } } }
/** Desde «Mi lista»: los ya marcados. */
fun Estado.searchOthers(ids: List<String>) { if (app.tareas.of("fuentes") != null) { toast("Ya hay una búsqueda en marcha: espera a que acabe o párala", true); return }; val p = EnVarios(); trail += p; searchMany(p, ids) }
private fun Estado.moveMany(p: EnVarios, l: List<Intento>) = task {
    if (confirm("Pasar ${l.size} de fuente", "Se conservan lo leído, las categorías, AniList y lo descargado. Los de la fuente de ahora saldrán de tu lista.", "Pasar")) app.tareas.run("fuentes", "Pasando de fuente") {
    var n = 0; val bad = ArrayList<String>(); val done = ArrayList<Pase>()
    try { for ((i, t) in l.withIndex()) { currentCoroutineContext().ensureActive(); at(i + 1, l.size); p.moving = "Pasando ${i + 1} de ${l.size}"; val v = t.found ?: continue
        try { withContext(NonCancellable) { done += io { manga.here.pin(t.m.id); manga.lista.move(manga.lista.live(t.m.id) ?: error("ya no está en tu lista"), v.m, v.d) } }; p.tries -= t; n++ } catch (e: CancellationException) { throw e } catch (e: Exception) { bad += if (manga.isHidden(t.m)) "uno oculto" else t.m.str("title") ?: "" } } } finally { p.moving = null }
    if (done.isNotEmpty()) withContext(Dispatchers.Main) { undo("Pasados: $n") { done.asReversed().forEach { it.undo() } } }
    if (bad.isEmpty()) "Pasados: $n" else "Pasados: $n · no se pudo con ${bad.joinToString(", ")}"
} }
@Composable
fun ManyScreen(s: Estado, p: EnVarios) {
    val q = fold(s.query ?: ""); if (p.tries.isEmpty() && p.job == null) {
        val v by s.db.mangas.collectAsState(); val all by produceState<List<Rec>?>(null, v) { value = s.io { s.db.summaries().filter { s.manga.shown(it) && it.str("source") != HERE }.sortedWith(compareBy(BY_NAME) { it.str("title") ?: "" }) } }
        val l = all ?: return Waiting("Cargando…"); val names = remember(l) { l.groupingBy { it.str("sourceName")?.ifEmpty { null } ?: "Sin nombre" }.eachCount().toList().sortedByDescending { it.second } }
        val old = s.manga.extNews.oldSources; val see = l.filter { m -> q in fold(m.str("title") ?: "") && when (p.from) { null -> true; "\n" -> m.str("source") in old; else -> (m.str("sourceName")?.ifEmpty { null } ?: "Sin nombre") == p.from } }; val pick = see.filter { p.on[it.id] == true }; val every = see.isNotEmpty() && pick.size == see.size
        Column(Modifier.fillMaxSize()) {
            Chips { Chip("Todas las fuentes", p.from == null) { p.from = null }; if (l.any { it.str("source") in old }) Chip("Abandonadas", p.from == "\n") { p.from = "\n" }; for ((n, c) in names) Chip("$n ($c)", p.from == n) { p.from = n } }
            LazyColumn(Modifier.weight(1f)) {
                item { Row(Modifier.fillMaxWidth().clickable { see.forEach { p.on[it.id] = !every } }.padding(18.dp, 2.dp), verticalAlignment = Alignment.CenterVertically) { Text("Todos (${see.size})", Modifier.weight(1f), fontWeight = FontWeight.SemiBold); Checkbox(every, null, Modifier.padding(10.dp)) } }
                items(see, { it.id }) { m -> Row(Modifier.fillMaxWidth().clickable { p.on[m.id] = p.on[m.id] != true }.padding(18.dp, 2.dp), verticalAlignment = Alignment.CenterVertically) { Column(Modifier.weight(1f)) { Text(m.str("title") ?: "", maxLines = 1, overflow = TextOverflow.Ellipsis); Small(m.str("sourceName") ?: "", lines = 1) }; Checkbox(p.on[m.id] == true, null, Modifier.padding(10.dp)) } }
            }
            Row(Modifier.fillMaxWidth().background(pal.card).navigationBarsPadding().padding(16.dp, 8.dp), Arrangement.spacedBy(8.dp, Alignment.End), Alignment.CenterVertically) { Line("Elegir fuentes") { s.pickSources {} }; Main(if (pick.isEmpty()) "Buscar" else "Buscar ${pick.size}", enabled = pick.isNotEmpty()) { s.searchMany(p, pick.map { it.id }) } }
        }
        return
    }
    val busy = p.job != null; val ready = p.tries.count { it.state !in setOf("wait", "busy") }
    val see = p.tries.filter { t -> q in fold(t.m.str("title") ?: "") && !(p.hideNone && t.state in setOf("none", "bad")) && !(p.onlyMore && t.found != null && (t.found!!.s.top ?: 0.0) <= (t.s.top ?: 0.0)) }; val go = see.filter { it.on && it.found != null }
    Column(Modifier.fillMaxSize()) {
        Small(p.moving ?: if (busy) "Buscando: $ready de ${p.tries.size}. Puedes salir de aquí: seguirá en segundo plano." else "Marca los que quieras pasar. Vienen marcados los que son el mismo sin duda, en tu idioma y sin perder capítulos.", Modifier.padding(18.dp, 10.dp))
        Chips { Chip("Esconder los que no aparecen", p.hideNone) { p.hideNone = !p.hideNone }; Chip("Solo los que ganan capítulos", p.onlyMore) { p.onlyMore = !p.onlyMore }; if (busy) Chip("Parar") { s.app.tareas.of("fuentes")?.let(s.app.tareas::stop) } else Chip("Elegir otros") { p.tries.clear() } }
        LazyColumn(Modifier.weight(1f)) { items(see, { it.m.id }) { t -> val v = t.found
            Row(Modifier.fillMaxWidth().clickable(v != null) { t.on = !t.on }.padding(18.dp, 8.dp, 4.dp, 8.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(t.m.str("title") ?: "", fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis); Small("${t.m.str("sourceName")} · ${line(t.s)}")
                    if (v == null) Small(when (t.state) { "wait" -> "En espera"; "busy" -> "Buscando…"; "bad" -> "No aparece, y alguna fuente no ha respondido"; else -> "No aparece en las otras fuentes" }) else { Small("→ ${v.source.str("name")} · ${line(v.s)}", color = pal.fg); if (!v.sure) Small("«${v.m.str("title")}». ${v.j.why}", color = pal.amber); if (v.lang == false) Small("Está en otro idioma", color = pal.amber); gain(t.s, v.s)?.let { (x, good) -> Small(x.replaceFirstChar { it.uppercase() }, color = if (good) pal.amber else pal.mut) } }
                }
                if (v != null) Checkbox(t.on, null); IconBtn("more", "Opciones de ${t.m.str("title")}", tint = pal.mut) { s.menu(t.m.str("title") ?: "", listOf(Option("search", "Ver todas las fuentes") { s.trail += EnComparar(t.m) }, if (v != null) Option("book", "Ver la ficha encontrada") { s.openManga(v.m) } else null, Option("close", "Saltar") { p.tries -= t })) }
            }
            HorizontalDivider(color = pal.line)
        } }
        Row(Modifier.fillMaxWidth().background(pal.card).navigationBarsPadding().padding(16.dp, 8.dp), Arrangement.End) { Main(if (go.isEmpty()) "Pasar" else "Pasar ${go.size}", enabled = go.isNotEmpty() && p.moving == null && !busy) { s.moveMany(p, go) } }
    }
}
