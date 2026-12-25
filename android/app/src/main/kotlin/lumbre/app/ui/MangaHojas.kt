package lumbre.app.ui

import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import lumbre.app.datos.BY_NAME
import lumbre.app.datos.fold
import lumbre.nucleo.*
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// Hojas de «Manga»: filtros y ajustes de una fuente, categorías y PIN, avisos, AniList y copias de Mihon.

// ---- Filtros (app/js/manga/filters.js) ----

/** Un filtro que se puede cambiar; recuerda en `was` el valor de fábrica. */
class Filtro(val r: Rec, val at: List<Int>) {
    val type = r.str("type") ?: ""; val name = r.str("name") ?: ""; val was: JsonElement = r["value"] ?: JsonNull; var value by mutableStateOf(was)
    val filters: List<Filtro> = r.objs("filters").mapIndexed { i, x -> Filtro(x, at + i) }
    val n get() = (value as? JsonPrimitive)?.intOrNull ?: 0; val on get() = (value as? JsonPrimitive)?.booleanOrNull == true
}
/** Solo lo que se ha cambiado: [{ at, type, value }]. */
fun changes(l: List<Filtro>): List<JsonObject> = l.flatMap { f -> if (f.type == "group") changes(f.filters) else if (f.value == f.was) emptyList() else listOf(JsonObject(mapOf("at" to JsonArray(f.at.map(::JsonPrimitive)), "type" to j(f.type), "value" to f.value))) }
fun Estado.filterSheet(l: List<Filtro>, apply: () -> Unit, reset: () -> Unit) = sheet("Filtros", actions = { close -> TextButton({ close(); reset() }) { Text("Restablecer") }; Main("Buscar") { close(); apply() } }) { Column(Modifier.padding(horizontal = 20.dp)) {
    if (l.isEmpty()) Text("Esta fuente no tiene filtros.", color = pal.mut) else if (l.any { f -> f.filters.any { it.type == "tri" } }) Small("Toca un género una vez para incluirlo (+) y otra para excluirlo (−).")
    for (f in l) FilterRow(this@filterSheet, f)
} }
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FilterRow(s: Estado, f: Filtro) {
    val names = f.r.strs("values").mapIndexed { i, v -> "$i" to v }
    when (f.type) {
        "header" -> if (f.name.isNotEmpty()) Small(f.name, Modifier.padding(vertical = 6.dp)); "separator" -> HorizontalDivider(color = pal.line)
        "text" -> OutlinedTextField((f.value as? JsonPrimitive)?.contentOrNull ?: "", { f.value = j(oneLine(it).trimStart()) }, Modifier.fillMaxWidth(), label = { Text(f.name) }, singleLine = true)
        "select" -> Select(s, f.name, names, "${f.n}") { f.value = j(it.toInt()) }
        "check" -> Toggle(f.name, f.on) { f.value = j(it) }
        "tri" -> Labeled(f.name) { Segment(listOf(0 to "Igual", 1 to "Incluir", 2 to "Excluir"), f.n) { f.value = j(it) } }
        "sort" -> { val v = f.value as? JsonObject; Select(s, f.name, (if (f.was is JsonNull) listOf("" to "Sin elegir") else emptyList()) + names, v?.long("index")?.toString() ?: "") { f.value = if (it.isEmpty()) JsonNull else JsonObject(mapOf("index" to j(it.toInt()), "ascending" to j(v?.yes("ascending") == true))) }
            if (v != null) Segment(listOf(false to "Descendente", true to "Ascendente"), v.yes("ascending")) { f.value = v.with("ascending" to j(it)) } }
        "group" -> { var open by remember { mutableStateOf(changes(f.filters).isNotEmpty()) }
            Row(Modifier.fillMaxWidth().clickable { open = !open }.padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) { Text(f.name, Modifier.weight(1f), fontWeight = FontWeight.SemiBold); changes(f.filters).size.let { if (it > 0) Small("$it") }; Ico(if (open) "up" else "down", tint = pal.mut) }
            if (open) if (f.filters.size > 3 && f.filters.all { it.type == "tri" || it.type == "check" }) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) { for (x in f.filters) if (x.type == "tri") Chip(listOf("", "+ ", "− ")[x.n % 3] + x.name, x.n > 0) { x.value = j((x.n + 1) % 3) } else Chip(x.name, x.on) { x.value = j(!x.on) } } else for (x in f.filters) FilterRow(s, x) }
    }
}
/** Ajustes propios de una fuente. Cada cambio se guarda al momento; `done` si cambió algo. */
fun Estado.prefSheet(source: Rec, done: () -> Unit) {
    val list = mutableStateOf<List<Rec>?>(null); val error = mutableStateOf<String?>(null); var changed = false
    task { try { list.value = source("prefs", "source" to source["id"]!!).jsonArray.map { it.jsonObject } } catch (e: Exception) { error.value = e.message ?: "$e" } }
    val put = { p: Rec, v: JsonElement -> task { list.value = source("setPref", "source" to source["id"]!!, "at" to p["at"]!!, "title" to (p["title"] ?: JsonNull), "value" to v).jsonArray.map { it.jsonObject }; changed = true } }
    sheet("Ajustes de ${source.str("name")}", onClose = { if (changed) done() }) { Column(Modifier.padding(horizontal = 20.dp), Arrangement.spacedBy(4.dp)) {
        error.value?.let { Text(it, color = pal.bad) } ?: list.value.let { l -> if (l == null) Text("Cargando…", color = pal.mut) else if (l.isEmpty()) Text("Esta fuente no tiene ajustes.", color = pal.mut) }
        for (p in list.value.orEmpty()) {
            val title = p.str("title") ?: ""; val names = p.strs("names"); val values = p.strs("values"); val on = p["enabled"]?.let { p.yes("enabled") } ?: true; val tap = { f: () -> Unit -> if (on) f() }
            when (p.str("type")) {
                "title" -> Text(title, Modifier.padding(top = 10.dp), pal.acc, fontWeight = FontWeight.SemiBold)
                "check" -> Toggle(title, p.yes("value")) { v -> tap { put(p, j(v)) } }
                "select" -> Select(this@prefSheet, title, values.mapIndexed { i, v -> v to (names.getOrNull(i) ?: v) }, p.str("value") ?: "") { v -> tap { put(p, j(v)) } }
                "text" -> Row(Modifier.fillMaxWidth().clickable { tap { task { prompt(title, p.str("value") ?: "")?.let { put(p, j(it)) } } } }.padding(vertical = 12.dp)) { Text(title, Modifier.weight(1f)); Text("Cambiar", color = pal.acc) }
                "multi" -> Row(Modifier.fillMaxWidth().clickable { tap { val mine = p.strs("value").toMutableStateList(); sheet(title, actions = { close -> Main("Guardar") { close(); put(p, j(mine.toList())) } }) { for ((i, v) in values.withIndex()) Toggle(names.getOrNull(i) ?: v, v in mine, Modifier.padding(horizontal = 20.dp)) { x -> if (x) mine += v else mine -= v } } } }.padding(vertical = 12.dp)) { Text(title, Modifier.weight(1f)); Text("${p.strs("value").size} de ${values.size}", color = pal.acc) }
                else -> Text(title, fontWeight = FontWeight.SemiBold)
            }
            if (p.str("type") != "select") p.str("summary")?.ifEmpty { null }?.let { Small(it) }
        }
    } }
}

// ---- Categorías (cats.js) y ocultas (hide.js) ----

/** Enseña las ocultas; pide el PIN si hace falta. */
suspend fun Estado.unlock(): Boolean {
    if (app.hiddenOpen) return true; if (!manga.hasPin) return io { manga.open(null) }
    return prompt("Ver lo oculto", yes = "Abrir", label = "PIN", pin = true, extra = { close -> TextButton({ task {
        if (io { manga.resetAt() } == 0L && !confirm("He olvidado el PIN", "Por seguridad hay que esperar 24 horas. Después, pulsa aquí otra vez y el PIN se quitará. Si antes escribes el correcto, la espera se anula.", "Empezar la espera")) return@task
        val at = io { manga.forgot() }; if (at > 0) toast("Podrás quitar el PIN el ${SimpleDateFormat("EEEE, HH:mm", Locale("es")).format(Date(at))}", true) else { close(); toast("PIN quitado. Ya puedes abrir las ocultas.") }
    } }) { Text("He olvidado el PIN") } }) { if (io { manga.open(it) }) null else "Ese no es el PIN" } != null
}
private suspend fun Estado.newPin() {
    val a = prompt("PIN nuevo", yes = "Seguir", label = "PIN", pin = true, text = "Evita miradas, pero no cifra nada: quien pueda abrir una copia de seguridad verá lo que hay. Vale para todos tus dispositivos sincronizados.") { if (Regex("^\\d{4,}$").matches(it)) null else "Usa al menos 4 números" } ?: return
    if (prompt("Repite el PIN", label = "PIN", pin = true) { if (it == a) null else "No coincide con el primero" } != null) { io { manga.setPin(a) }; toast("PIN guardado") }
}
/** Sin PIN, ocultar solo quita de la vista: se ofrece ponerlo, hasta que se diga que no. */
suspend fun Estado.offerPin() {
    if (manga.hasPin || prefs.local("noPin")) return
    if (confirm("¿Proteger lo oculto con un PIN?", "Sin PIN, quien coja este dispositivo puede abrir lo oculto con un toque. Vale para mangas, libros y documentos. También puedes ponerlo después: abre lo oculto y pulsa «Poner PIN».", "Poner PIN", no = "Ahora no")) newPin() else prefs.saveLocal("noPin" to j(true))
}
/** Cierra las ocultas y dice cómo quedan. */
fun Estado.closeHidden() = task { io { manga.lock() }; offerPin(); toast(if (manga.hasPin) "Lo oculto queda cerrado. Para abrirlo hará falta el PIN." else "Lo oculto queda cerrado, pero sin PIN: cualquiera puede volver a abrirlo.") }
fun Estado.pinMenu() = task {
    if (!manga.hasPin) { newPin(); return@task }; if (!unlock()) return@task
    menu("PIN de lo oculto", listOf(Option("edit", "Cambiar el PIN") { task { newPin() } }, Option("trash", "Quitar el PIN") { task { io { manga.setPin(null) }; toast("PIN quitado") } }))
}
private suspend fun Estado.askCat(title: String, value: String = ""): String? = prompt(title, value, label = "Nombre") { n -> if (n != value && n in io { manga.cats() }) "Ya hay una categoría con ese nombre" else null }?.takeIf { it.isNotEmpty() && it != value }
/** Marcar mangas de la lista. */
private fun Estado.pickMangas(title: String, text: String?, on: (Rec) -> Boolean, set: (Rec, Boolean) -> Unit) = task {
    val all = io { db.summaries().filter(manga::shown).sortedWith(compareBy(BY_NAME) { it.str("title") ?: "" }) }; val mine = mutableStateMapOf<String, Boolean>().apply { all.forEach { put(it.id, on(it)) } }; val q = mutableStateOf("")
    sheet(title) { Column(Modifier.padding(horizontal = 20.dp)) {
        text?.let { Small(it) }; OutlinedTextField(q.value, { q.value = oneLine(it).trimStart() }, Modifier.fillMaxWidth(), placeholder = { Text("Buscar en mi lista") }, singleLine = true); val f = Buscado(q.value)
        for (m in all) if (f.hits(m.str("title") ?: "")) Row(Modifier.fillMaxWidth().clickable { val v = mine[m.id] != true; mine[m.id] = v; task { io { set(m, v) } } }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) { Text(m.str("title") ?: "", Modifier.weight(1f)); Checkbox(mine[m.id] == true, null, Modifier.padding(8.dp)) }
    } }
}
private fun Estado.chooseFor(name: String) = pickMangas(name, null, { name in it.strs("cats") }) { m, v -> manga.setCat(m.id, name, v) }
fun Estado.mangaCats(l: List<Rec>) = sheet("Categorías") { close -> Column {
    val v by db.mangas.collectAsState(); prefs.version.intValue; val hidden = prefs.of("manga").strs("hidden")
    val now by produceState<Pair<List<String>, List<Rec>>?>(null, v, prefs.version.intValue) { value = withContext(Dispatchers.IO) { val ids = l.mapTo(HashSet()) { it.id }; val all = db.summaries(); manga.cats(all).filter { app.hiddenOpen || it !in hidden } to all.filter { it.id in ids } } }
    val put = { n: String, on: Boolean -> db.batch { for (m in l) manga.setCat(m.id, n, on) } }
    Small(if (l.size == 1) l[0].str("title") ?: "" else "${l.size} mangas", Modifier.padding(horizontal = 20.dp)); now?.let { (names, mine) -> for (n in names) Some(n, mine.count { n in it.strs("cats") }, l.size) { on -> task { io { put(n, on) } } }
        // con las ocultas cerradas sus categorías no se nombran, pero se puede mandar allí
        if (!app.hiddenOpen || hidden.isEmpty()) Some("Ocultar: solo se verá en «Ocultas»", mine.count(manga::isHidden), l.size) { on -> val ids = l.map { it.id }
            if (!on) task { io { db.batch { ids.forEach(manga::unhide) } } } else { close(); picked.clear(); if (!app.hiddenOpen) while ((trail.lastOrNull() as? EnManga)?.first?.let { it.id in ids } == true) trail.removeAt(trail.lastIndex); hideMangas { val off = manga.hide(ids); { db.batch { off.forEach(manga::unhide) } } } }
        } }
    Line("Nueva categoría", Modifier.padding(horizontal = 20.dp)) { task { val n = askCat("Nueva categoría") ?: return@task; io { manga.order(manga.cats() + n); put(n, true) } } }
} }
/** Crear, ordenar, renombrar, ocultar y quitar. */
fun Estado.catsSheet() = sheet("Categorías") { Column(Modifier.padding(horizontal = 20.dp)) {
    val v by db.mangas.collectAsState(); val p = prefs.version.intValue; val hidden = prefs.of("manga").strs("hidden")
    val all by produceState<List<Rec>?>(null, v, p, app.hiddenOpen) { value = withContext(Dispatchers.IO) { db.summaries() } }; val l = all ?: return@Column
    val every = manga.cats(l); val names = every.filter { app.hiddenOpen || it !in hidden }
    // las ocultas cerradas no se ven, pero conservan su sitio en el orden
    fun move(n: String, d: Int) { val x = every.toMutableList(); val i = every.indexOf(n); val k = every.indexOf(names[names.indexOf(n) + d]); x[i] = every[k]; x[k] = every[i]; manga.order(x) }
    if (names.isEmpty()) Text(if (hidden.isNotEmpty()) "Todas tus categorías están ocultas." else "Aún no hay ninguna. Sirven para separar, por ejemplo, lo que lees de lo pendiente.", color = pal.mut)
    for ((i, n) in names.withIndex()) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) { val off = n in hidden
        Text(n, Modifier.weight(1f)); Small("${l.count { m -> n in m.strs("cats") && manga.shown(m) }}${if (off) " · oculta" else ""}")
        IconBtn("more", "Opciones de $n", tint = pal.mut) { menu(n, listOf(Option("list", "Elegir mangas") { chooseFor(n) }, Option("edit", "Cambiar el nombre") { task { askCat("Cambiar el nombre", n)?.let { to -> io { manga.renameCat(n, to) } } } },
            if (i > 0) Option("up", "Subir") { move(n, -1) } else null, if (i < names.lastIndex) Option("down", "Bajar") { move(n, 1) } else null,
            if (off) Option("lock", "Dejar de ocultar") { manga.hideCat(n, false) } else Option("lock", "Ocultar") { task { if (confirm("Ocultar la categoría", "Los mangas de «$n» y sus capítulos dejarán de verse en Lumbre, y sus avisos no dirán el título. Para verlos, pulsa «Ocultas» en tu lista.", "Ocultar")) { manga.hideCat(n, true); offerPin(); toast("Categoría oculta") } } },
            Option("trash", "Quitar la categoría") { task { if (confirm("Quitar la categoría", "«$n» desaparecerá. Sus mangas siguen en tu lista${if (off) " y volverán a verse" else ""}.", "Quitar")) io { manga.renameCat(n, null); manga.hideCat(n, false) } } })) }
    }
    Line("Nueva categoría") { task { val n = askCat("Nueva categoría") ?: return@task; io { manga.order(manga.cats() + n) }; chooseFor(n) } }
    if (hidden.isNotEmpty()) { if (!app.hiddenOpen) Line("Ver las ocultas") { task { unlock() } }; Line(if (manga.hasPin) "Cambiar o quitar el PIN" else "Proteger las ocultas con PIN") { pinMenu() } }
} }

// ---- Avisos y búsqueda automática ----

fun Estado.autoSheet() = sheet("Avisos y búsqueda automática") { Column(Modifier.padding(horizontal = 20.dp), Arrangement.spacedBy(4.dp)) {
    prefs.version.intValue; val mg = manga; val save = { p: Pair<String, JsonElement> -> prefs.saveLocal(p) }
    Select(this@autoSheet, "Buscar capítulos nuevos", listOf("picked" to "Solo los que yo elija", "smart" to "Todos, según su ritmo", "daily" to "Todos, cada día", "off" to "Solo a mano"), mg.mode) { save("mangaAuto" to j(it)); mg.autoUpdate() }
    if (mg.mode == "picked") Line("Elegir los mangas") { pickMangas("Buscar en este móvil", "El móvil busca capítulos por su cuenta solo de estos. Los demás se miran al pulsar «Buscar capítulos nuevos», o los busca tu ordenador.", { it.yes("auto") }) { m, v -> mg.put(m.id, "auto" to j(v)) } }
    Small("Según el ritmo: mira varias veces al día cuando se espera un capítulo y casi nunca en series paradas. Así gasta menos batería y datos.")
    Toggle("Avisar con una notificación", mg.local("mangaNotify")) { save("mangaNotify" to j(it)); if (it) task { askNotify() } }
    Toggle("Descargar los capítulos nuevos", mg.local("mangaDownload")) { save("mangaDownload" to j(it)) }; Toggle("Buscar y descargar solo con wifi", mg.local("mangaWifi")) { save("mangaWifi" to j(it)) }
    val webdav = nube.account?.str("type") == "webdav"
    if (webdav) Select(this@autoSheet, "Mirar si mi ordenador encontró algo", listOf("1" to "Cada hora", "3" to "Cada 3 horas", "6" to "Cada 6 horas", "0" to "Solo al abrir Lumbre"), "${mg.hours}") { save("mangaHours" to j(it.toInt())) }
    Small(if (nube.account == null) "Conecta la misma nube en «Sincronización» en el ordenador y en el móvil para que lo que encuentre uno llegue al otro." else if (webdav) "Es una consulta muy pequeña a tu nube: no abre las webs de manga." else "Con Google Drive, lo que encuentre tu ordenador aparece al abrir Lumbre.")
    Small("Android decide el momento exacto: puede retrasarse si hay poca batería. Mientras lees no se busca nada.")
} }

// ---- AniList ----

fun Estado.aniSheet() {
    val a = manga.ani.account(); if (!manga.ani.ready) return aniConnect(a)
    sheet("AniList") { close -> Column(Modifier.padding(horizontal = 20.dp), Arrangement.spacedBy(8.dp)) {
        val n by produceState(0 to 0) { value = withContext(Dispatchers.IO) { db.summaries().filter(manga::shown).let { l -> l.count { (it["track"] as? JsonObject)?.yes("id") == true } to l.size } } }
        Text("Conectado como ${(a!!["user"] as? JsonObject)?.str("name")}"); Small("${n.first} de ${n.second} mangas enlazados. Lo que lees aquí sube a AniList, y lo que otra app apunte allí se marca aquí como leído.")
        Main("Enlazar y sincronizar ahora", enabled = app.tareas.of("anilist") == null) { close(); app.tareas.run("anilist", "Buscando en AniList") {
            val left = kotlinx.coroutines.runInterruptible(Dispatchers.IO) { manga.ani.linkAll { i, t -> at(i + 1, t) }.also { text = "Sincronizando con AniList…"; part = null; manga.ani.sync() } }.map { if (manga.isHidden(it)) "uno oculto" else it.str("title") }
            if (left.isEmpty()) "Todo al día" else "Quedan ${left.size} por enlazar a mano desde su ficha: ${left.take(3).joinToString(", ")}${if (left.size > 3) "…" else ""}"
        } }
        Line("Desconectar") { task { if (confirm("Desconectar AniList", "Tu lista de AniList y la de Lumbre se quedan como están.", "Desconectar")) { io { manga.ani.disconnect() }; close() } } }
    } }
}
private fun Estado.aniConnect(a: JsonObject?) {
    val id = mutableStateOf(a?.str("clientId") ?: ""); val code = mutableStateOf(""); val bad = mutableStateOf<String?>(null); val valid = { bad.value = if (Regex("^\\d+$").matches(id.value.trim())) null else "Escribe el ID de tu aplicación: es un número"; bad.value == null }
    sheet("Conectar AniList", actions = { close -> Main("Conectar") { if (valid()) if (code.value.isBlank()) bad.value = "Pega el código que muestra AniList" else task { try { val n = io { manga.ani.connect(id.value, code.value) }; close(); toast("Conectado como $n"); aniSheet() } catch (e: AniList.Expired) { bad.value = "AniList no reconoce ese código. Cópialo entero." } catch (e: Exception) { bad.value = e.message } } } }) { Column(Modifier.padding(horizontal = 20.dp), Arrangement.spacedBy(8.dp)) {
        if (a?.yes("expired") == true) Text("El acceso ha caducado. Autoriza otra vez.")
        Small("1. En AniList, crea una aplicación con la dirección de retorno ${AniList.PIN}"); Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Chip("Copiar esa dirección") { copy(AniList.PIN) }; Chip("Crear aplicación") { external(AniList.CLIENTS) } }
        OutlinedTextField(id.value, { id.value = oneLine(it).trim() }, Modifier.fillMaxWidth(), label = { Text("2. ID de la aplicación (el número)") }, singleLine = true); Line("Abrir AniList y autorizar") { if (valid()) external(AniList.authUrl(id.value.trim())) }
        OutlinedTextField(code.value, { code.value = it }, Modifier.fillMaxWidth(), label = { Text("3. Código que muestra AniList") }, maxLines = 3); bad.value?.let { Text(it, color = pal.bad) }
        Small("El código da acceso a tu lista durante un año. Se guarda solo en este dispositivo; no lo compartas.")
    } }
}
/** Elegir a mano la ficha de un manga. */
fun Estado.aniLink(m: Rec) {
    if (!manga.ani.ready) return aniSheet()
    val q = mutableStateOf(m.str("title") ?: ""); val out = mutableStateOf<List<AniList.Media>?>(null); val bad = mutableStateOf<String?>(null); val track = (m["track"] as? JsonObject)?.takeIf { it.yes("id") }
    val find = { out.value = null; bad.value = null; task { try { out.value = io { manga.ani.search(q.value.trim()) } } catch (e: Exception) { bad.value = e.message } } }
    sheet(if (track != null) "Enlazado con «${track.str("title")}»" else "Enlazar con AniList") { close -> Column(Modifier.padding(horizontal = 20.dp), Arrangement.spacedBy(6.dp)) {
        val pick = { x: AniList.Media? -> close(); task { io { manga.ani.link(m.id, x) }; toast(if (x != null) "Enlazado con «${x.title}»" else "Sin enlazar"); if (x != null) manga.aniSync() } }
        Row(verticalAlignment = Alignment.CenterVertically) { OutlinedTextField(q.value, { q.value = oneLine(it).trimStart() }, Modifier.weight(1f), singleLine = true); IconBtn("search", "Buscar") { find() } }
        bad.value?.let { Text(it, color = pal.bad) } ?: out.value.let { l -> if (l == null) Text("Buscando…", color = pal.mut) else if (l.isEmpty()) Text("Sin resultados. Prueba con otro título.", color = pal.mut) }
        for (x in out.value.orEmpty()) Row(Modifier.fillMaxWidth().clickable { pick(x) }.padding(vertical = 10.dp)) { Text(x.title, Modifier.weight(1f), fontWeight = FontWeight.SemiBold); Small(listOfNotNull(x.year.takeIf { it > 0 }?.toString(), x.chapters.takeIf { it > 0 }?.let { "$it capítulos" }).joinToString(" · ")) }
        if (track != null) Line("Quitar el enlace") { pick(null) }
    } }
    find()
}

// ---- Copias de Mihon y Kotatsu ----

fun Estado.pickMihon() = task {
    val u = pickSome().firstOrNull() ?: return@task; val tmp = io { db.temp() }
    try { io { (app.contentResolver.openInputStream(u) ?: throw Exception("No se pudo leer el archivo")).use { i -> tmp.outputStream().use { i.copyTo(it) } } }; restoreManga(tmp, io { isKotatsu(tmp) }) } finally { tmp.delete() }
}
/** Suma una copia a la lista y explica qué falta para poder leer. */
suspend fun Estado.restoreManga(f: java.io.File, kotatsu: Boolean) {
    busy = "Leyendo la copia…"
    val (d, r) = try { io { val d = if (kotatsu) readKotatsu(f) else f.inputStream().use(::readMihon); db.batch { for ((m, t) in d.times) db.setTime(m, t) }; d to importMihon(db, d) { busy = "Recuperando manga ${it + 1} de ${d.mangas.size}" } } } finally { busy = null }
    prefs.forget()
    val have = if (kotatsu) null else runCatching { source("sources").jsonArray.map { it.jsonObject.str("id") } to source("repos").jsonArray.map { it.jsonObject.str("url") ?: "" } }.getOrNull(); val dir = { x: String -> x.substringBeforeLast('/') } // el mismo repositorio puede figurar como index.min.json o repo.json
    val missing = d.sources.filterKeys { have == null || it !in have.first }; val repos = d.repos.filter { x -> have?.second.orEmpty().none { dir(it) == dir(x.first) } }; val n = { k: Int, a: String, b: String -> "$k ${if (k == 1) a else b}" }
    sheet("Copia de ${if (kotatsu) "Kotatsu" else "Mihon"} recuperada") { close -> Column(Modifier.padding(horizontal = 20.dp), Arrangement.spacedBy(8.dp)) {
        Text(listOfNotNull(n(r.added, "manga añadido", "mangas añadidos"), n(r.merged, "ya estaba en tu lista", "ya estaban en tu lista").takeIf { r.merged > 0 }, n(r.read, "capítulo marcado como leído", "capítulos marcados como leídos"), n(d.cats.size, "categoría", "categorías").takeIf { d.cats.isNotEmpty() }).joinToString(" · "))
        if (repos.isNotEmpty()) { Text("Repositorios de la copia", fontWeight = FontWeight.SemiBold); Small("Lumbre no los añade por su cuenta: hazlo solo si te fías de ellos."); for ((url, name) in repos) { var ok by remember { mutableStateOf(false) }; Row(verticalAlignment = Alignment.CenterVertically) { Text(name.ifEmpty { Uri.parse(url).host ?: url }, Modifier.weight(1f)); Line(if (ok) "Añadido" else "Añadir", enabled = !ok) { task { ok = addRepo(url) } } } } }
        if (kotatsu) {
            Text("Para seguir leyendo", fontWeight = FontWeight.SemiBold); Text("Las fuentes de Kotatsu no son las de Lumbre. Instala una extensión que tenga tus mangas y, en la ficha de cada uno, pulsa «Cambiar de fuente»: lo leído y las categorías se conservan.")
            Small("Kotatsu solo guarda por dónde vas, no cada capítulo: se dan por leídos los anteriores, contando desde el 1. Lo que solo estaba en el historial queda en la categoría «$KOTATSU_HISTORY».")
        } else if (missing.isNotEmpty()) { Text("Fuentes que faltan", fontWeight = FontWeight.SemiBold); Small("Instala su extensión en «Extensiones». Hasta entonces verás la lista y lo leído, pero no podrás abrir capítulos nuevos."); Text(missing.map { it.value.ifEmpty { it.key } }.joinToString(", ")) }
        else if (d.mangas.isNotEmpty()) Main("Buscar capítulos nuevos") { close(); manga.refreshAll() }
        if (d.times.isNotEmpty()) Small("También se ha traído el tiempo que has leído allí: está en «Estadísticas».")
        Small("No se copian la página exacta de cada capítulo, los ajustes ni las cuentas.")
    } }
}
