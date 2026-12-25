package lumbre.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonObject
import lumbre.app.datos.Copias
import lumbre.app.datos.Item
import lumbre.app.datos.fold
import lumbre.nucleo.*
import java.text.DateFormat
import java.util.Date
import java.util.Locale

// «Sincronización» (app/js/sync/view.js) y «Dispositivo y nube» (app/js/library/places.js).

private const val KOOFR = "https://app.koofr.net/dav/Koofr"

@Composable
fun SyncView(s: Estado) = Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).navigationBarsPadding()) {
    val n = s.nube; val a = n.account; val p = s.prefs; p.version.intValue
    if (a != null) Section(if (a.str("url") == KOOFR) "Koofr" else if (a.str("type") == "drive") "Google Drive" else "WebDAV") {
        Small(if (a.str("type") == "drive") "Carpeta Lumbre de tu unidad" else android.net.Uri.parse(a.str("url")).host ?: ""); Small(if (n.busy) n.step.ifEmpty { "Sincronizando…" } else if (n.last > 0) "Última vez: ${DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT, Locale("es")).format(Date(n.last))}" else "Aún no se ha sincronizado")
        n.error?.let { Text(it, color = pal.bad) }; if (n.expired) Main("Renovar el acceso") { s.connectDrive(a) }
        Main("Sincronizar ahora", enabled = !n.busy) { s.task { s.toast(s.io { n.runNow() } ?: "Todo está sincronizado") } }
        Toggle("Sincronizar automáticamente", p.local("autoSync")) { p.saveLocal("autoSync" to j(it)) }; Small("Al abrir Lumbre y al salir si ha cambiado algo. Mientras lees no se conecta.")
        Toggle("Subir todos los libros de este dispositivo", p.local("uploadAll")) { p.saveLocal("uploadAll" to j(it)); if (it) n.auto() }; Small("Si está apagado, solo se suben los que elijas en «Dispositivo y nube». El manga nunca se sube solo.")
        Toggle("Descargar todos los libros en este dispositivo", p.local("autoBooks")) { p.saveLocal("autoBooks" to j(it)); if (it) n.auto() }
        Line("Desconectar cuenta") { s.task { if (s.confirm("Desconectar", "Tus libros y citas se quedan en este dispositivo y en la nube; solo se olvida la cuenta.", "Desconectar")) s.io { n.connect(null) } } }
    } else Section("Lleva tu biblioteca a todos tus dispositivos") {
        Text("Conecta la misma cuenta en cada uno. Se copian el catálogo con sus portadas, el progreso, los señaladores, las citas, las notas, tu diccionario, los temas y los ajustes. Tú decides qué libros se guardan en la nube.")
        Main("Conectar Koofr (10 GB gratis)") { s.connectWebdav(true) }; Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Line("Otro WebDAV") { s.connectWebdav(false) }; Line("Google Drive") { s.connectDrive(null) } }
    }
    Section("Copia de seguridad") {
        Text("Un solo archivo con todo, para pasarlo a otro dispositivo sin cuentas ni internet. Al recuperarlo se suma a lo que ya haya. También puedes elegir una copia de Mihon (.tachibk) o de Kotatsu (.zip).")
        Line("Guardar copia completa, con los libros") { s.backup(true) }; Line("Guardar solo catálogo, citas y ajustes") { s.backup(false) }; Line("Recuperar una copia") { s.restore() }
    }
    Section("Copia automática") {
        val dir = p.localStr("copyDir"); val days = p.localNum("copyDays", 0.0).toInt()
        val pick = { then: () -> Unit -> s.task { s.pickTree()?.let { u -> s.io { Copias.choose(s.app, u) }; then() } }; Unit }
        Text("Lumbre guarda la copia sola, aunque esté cerrada, y conserva las tres últimas.")
        Select(s, "Cada cuánto", listOf("0" to "Nunca", "1" to "Cada día", "7" to "Cada semana", "30" to "Cada mes"), "$days") { v ->
            val set = { p.saveLocal("copyDays" to j(v.toInt())); Copias.plan(s.app, v != "0") }; if (v != "0" && dir == null) pick(set) else set()
        }
        if (dir != null) {
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) { Text("Carpeta: ${folderName(dir)}", Modifier.weight(1f)); Line("Cambiar") { pick { if (days > 0) Copias.plan(s.app, true) } } }
            Toggle("Incluir los libros", p.local("copyBooks")) { p.saveLocal("copyBooks" to j(it)) }; Small("Sin ellos la copia pesa muy poco: catálogo, citas, manga y ajustes. Con ellos ocupa tanto como tu biblioteca, tres veces.")
            Line("Hacer una ahora") { s.task { s.busy = "Guardando la copia…"; val ok = try { s.io { Copias.run(s.app) } } finally { s.busy = null }; s.toast(if (ok) "Copia guardada" else "No se pudo guardar: ${p.localStr("copyError")}", !ok) } }
            p.localNum("copyLast", 0.0).toLong().takeIf { it > 0 }?.let { Small("Última: ${date(it)}") }; p.localStr("copyError")?.let { Small("La última no se pudo guardar: $it", color = pal.bad) }
        }
    }
}
private fun Estado.backup(books: Boolean) = task {
    var missing = emptyList<String>()
    try { if (!saveFile("lumbre-${java.time.LocalDate.now()}${if (books) "" else "-ligera"}.zip", "application/zip") { o -> busy = "Preparando la copia…"; missing = exportBackup(db, o, books) { busy = it } }) return@task } finally { busy = null }
    toast(if (missing.isEmpty()) "Copia guardada" else "Copia guardada, sin ${missing.size} libros cuyo archivo ya no está: ${missing.first()}", missing.isNotEmpty())
}
private fun folderName(tree: String) = android.net.Uri.decode(tree).substringAfterLast('/').substringAfterLast(':').ifEmpty { "memoria del teléfono" }
fun Estado.restore() = task {
    val u = pickSome().firstOrNull() ?: return@task; val tmp = io { db.temp() }
    try {
        busy = "Leyendo la copia…"; io { (app.contentResolver.openInputStream(u) ?: throw Exception("No se pudo leer el archivo")).use { i -> tmp.outputStream().use { i.copyTo(it) } } }
        if (io { isMihon(tmp, lib.nameOf(u)) }) { busy = null; restoreManga(tmp, false); go("manga"); return@task }
        if (io { isKotatsu(tmp) }) { busy = null; restoreManga(tmp, true); go("manga"); return@task }
        val r = io { importBackup(db, tmp) { busy = it } }; prefs.forget(); db.changed("books"); toast("Copia recuperada: ${r.books} libros en el catálogo, ${r.files} archivos", true)
    } finally { busy = null; tmp.delete() }
}

private class Field(val label: String, value: String = "", val secret: Boolean = false) { var v by mutableStateOf(value); val text get() = v.trim() }
@Composable private fun Input(f: Field) = OutlinedTextField(f.v, { f.v = oneLine(it).trimStart() }, Modifier.fillMaxWidth(), label = { Text(f.label) }, singleLine = true, visualTransformation = if (f.secret) PasswordVisualTransformation() else VisualTransformation.None)
private fun Estado.connectWebdav(koofr: Boolean) {
    val url = Field("Dirección WebDAV", if (koofr) KOOFR else ""); val user = Field(if (koofr) "Correo de tu cuenta de Koofr" else "Usuario"); val pass = Field("Contraseña de aplicación", secret = true); val bad = mutableStateOf<String?>(null); val working = mutableStateOf(false)
    sheet(if (koofr) "Conectar Koofr" else "Conectar WebDAV", actions = { close -> TextButton(close) { Text("Cancelar") }; Main("Conectar", enabled = !working.value) { task {
        bad.value = when { !Regex("^https?://\\S+").containsMatchIn(url.text) -> "Escribe la dirección completa, con https://"; user.text.isEmpty() || pass.text.isEmpty() -> "Faltan ${if (koofr) "el correo" else "el usuario"} o la contraseña"; else -> null }; if (bad.value != null) return@task
        if (url.text.startsWith("http:") && !confirm("Conexión sin cifrar", "Con http:// tu contraseña y tus libros viajan sin cifrar. Úsalo solo dentro de tu red de casa.", "Continuar")) return@task
        working.value = true
        try { io { nube.connect(JsonObject(mapOf("type" to j("webdav"), "url" to j(url.text), "user" to j(user.text), "pass" to j(pass.text)))) }; close(); toast(io { nube.runNow() } ?: "Todo está sincronizado") } catch (e: Exception) { bad.value = e.message ?: "$e" } finally { working.value = false }
    } } }) { Column(Modifier.padding(horizontal = 20.dp), Arrangement.spacedBy(8.dp)) {
        if (koofr) { Text("1. Crea una cuenta gratuita de Koofr: 10 GB, sin tarjeta."); Text("2. En su web, pulsa tu foto (arriba a la derecha) → Preferences → Password. Baja hasta «App passwords», escribe «Lumbre» y pulsa Generate."); Text("3. Copia aquí esa contraseña. La de tu cuenta no sirve, y la generada solo se muestra una vez.")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Chip("Crear cuenta") { external("https://koofr.eu") }; Chip("Abrir mi Koofr") { external("https://app.koofr.net") } } } else Input(url)
        Input(user); Input(pass); bad.value?.let { Text(it, color = pal.bad) }; Small("La contraseña se guarda solo en este dispositivo.")
    } }
}
/** Con `old`, renueva el acceso de la misma cuenta. */
private fun Estado.connectDrive(old: JsonObject?) {
    val id = Field("ID de cliente", old?.str("clientId") ?: ""); val secret = Field("Secreto de cliente", old?.str("clientSecret") ?: "", true); val bad = mutableStateOf<String?>(null); val code = mutableStateOf<Drive.Code?>(null); val gone = mutableStateOf(false); val working = mutableStateOf(false)
    fun ask(close: () -> Unit) = task {
        if (id.text.isEmpty() || secret.text.isEmpty()) { bad.value = "Faltan el ID y el secreto de cliente"; return@task }; bad.value = null; working.value = true
        try {
            val c = io { Drive.requestCode(id.text) }; code.value = c; var token: String? = null
            while (token == null) { delay(c.every * 1000); if (gone.value) return@task; token = io { Drive.poll(id.text, secret.text, c) } }
            io { nube.connect(JsonObject(mapOf("type" to j("drive"), "clientId" to j(id.text), "clientSecret" to j(secret.text), "refreshToken" to j(token))), old != null) }; close(); toast(io { nube.runNow() } ?: "Todo está sincronizado")
        } catch (e: Exception) { bad.value = e.message ?: "$e"; code.value = null } finally { working.value = false }
    }
    sheet(if (old != null) "Renovar el acceso" else "Conectar Google Drive", onClose = { gone.value = true }, actions = { close -> TextButton(close) { Text("Cancelar") }; Main("Obtener código", enabled = !working.value) { ask(close) } }) { close -> Column(Modifier.padding(horizontal = 20.dp), Arrangement.spacedBy(8.dp)) {
        if (old == null) { Small("Google pide credenciales propias, que se crean una vez: 1) crea un proyecto y activa «Google Drive API»; 2) en Clientes, crea uno del tipo «TVs y dispositivos de entrada limitada»; 3) elige aquí su archivo JSON, o pega el ID y el secreto.")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Chip("Activar la API") { external("https://console.cloud.google.com/apis/library/drive.googleapis.com") }; Chip("Crear el cliente") { external("https://console.cloud.google.com/auth/clients") } }
            Line("Elegir el archivo JSON") { task { val u = pickSome().firstOrNull() ?: return@task; val c = runCatching { io { JSON.parseToJsonElement(app.contentResolver.openInputStream(u)!!.use { it.readBytes().decodeToString() }) as JsonObject }.let { (it["installed"] ?: it["web"]) as JsonObject } }.getOrNull(); if (c?.str("client_secret") == null) bad.value = "Ese archivo no es el de credenciales de Google (client_secret_….json)" else { id.v = c.str("client_id") ?: ""; secret.v = c.str("client_secret")!!; ask(close) } } }
            Input(id); Input(secret) }
        code.value?.let { c -> Text("Abre la página de Google y escribe este código:"); SelectionContainer { Text(c.user, fontSize = 28.sp, fontWeight = FontWeight.SemiBold) }; Line("Abrir google.com/device") { external(c.page) } }
        bad.value?.let { Text(it, color = pal.bad) }
        if (old != null) LaunchedEffect(Unit) { ask(close) }
    } }
}

// ---- Dispositivo y nube ----

private val ACTIONS = mapOf(Mover.UP to "Guardar también en la nube", Mover.MOVE to "Dejar solo en la nube", Mover.DOWN to "Descargar a este dispositivo", Mover.ONLY to "Dejar solo en este dispositivo", Mover.ASK to "Pedir a mi otro dispositivo")
private val MOVE_ICONS = mapOf(Mover.UP to "cloudup", Mover.MOVE to "cloud", Mover.DOWN to "save", Mover.ONLY to "device", Mover.ASK to "sync")
private val CAN = mapOf(Place.Here to listOf(Mover.UP, Mover.MOVE), Place.Both to listOf(Mover.MOVE, Mover.ONLY), Place.Cloud to listOf(Mover.DOWN, Mover.ONLY), Place.Away to listOf(Mover.ASK))
private fun total(l: List<Item>) = if (l.isEmpty()) "0 KB" else size(l.sumOf { it.size })
/** Acciones de un libro para su menú. */
fun Estado.moveOptions(b: Item): List<Option> = if (!nube.ready) emptyList() else CAN.getValue(placeOf(b.id)).map { k -> Option(MOVE_ICONS.getValue(k), ACTIONS.getValue(k)) { moveBooks(k, listOf(b)) } }
/** Pregunta antes de quitar una copia y la mueve. */
fun Estado.moveBooks(kind: Mover, books: List<Item>) = task {
    if (books.isEmpty()) return@task; val what = if (books.size == 1) "«${books[0].title}»" else "${books.size} libros (${total(books)})"
    if (kind == Mover.MOVE) {
        val linked = io { books.mapNotNull { db.linked(it.id) } }; val warn = if (linked.isEmpty()) "" else " También se borrará ${if (linked.size == 1) "el archivo original, ${linked[0]}" else "el archivo original de ${linked.size} libros que se leen desde sus carpetas"}."
        if (!confirm("Dejar solo en la nube", "Se subirá $what y, tras comprobar que llegó entero, se quitará de este dispositivo.$warn Para leerlo hará falta conexión la primera vez.", "Dejar en la nube", linked.isNotEmpty())) return@task
    }
    if (kind == Mover.ONLY && !confirm("Dejar solo en este dispositivo", "Se quitará $what de la nube. Tus otros dispositivos no podrán descargarlo, salvo que ya lo tengan.", "Quitar de la nube", true)) return@task
    busy = "Conectando…"; val errors = try { io { nube.move(kind, books.mapNotNull { db.get("books", it.id) }) { busy = it } } } finally { busy = null }
    toast(if (errors.isNotEmpty()) "${if (errors.size == 1) "No se pudo completar" else "${errors.size} no se pudieron completar"}. ${errors[0]}" else if (kind == Mover.ASK) "Pedido. Llegará aquí cuando se sincronice el dispositivo que lo tiene." else "Hecho", errors.isNotEmpty())
}
@Composable
fun PlacesView(s: Estado) {
    if (!s.nube.ready) return Empty("cloud", "Aún no hay ninguna nube conectada", "Conéctala para pasar libros entre dispositivos y ver dónde está cada uno.") { Main("Conectar una nube") { s.go("sync") } }
    var tab by remember { mutableStateOf(Place.Here) }; val picked = remember { mutableStateListOf<String>() }; val q = Buscado(s.query ?: ""); val all = s.items ?: return
    val by = remember(all, s.here, s.remote) { all.filter { !it.trash }.groupBy { s.placeOf(it.id) }.mapValues { (k, l) -> if (k == Place.Away) l.filter { it.manga == null } else l } }
    val list = remember(by, tab, q) { by[tab].orEmpty().filter { q.hits(it.search) }.sortedByDescending { it.size } }; val chosen = list.filter { it.id in picked }
    val free = remember(s.remote) { (s.db.local("space") as? JsonObject)?.takeIf { it.yes("free") }?.long("free") }
    Column(Modifier.fillMaxSize()) {
        PrimaryScrollableTabRow(tab.ordinal, containerColor = pal.card, edgePadding = 0.dp) { for (x in Place.entries) Tab(tab == x, { tab = x; picked.clear() }, text = { Text("${x.short} (${by[x].orEmpty().size})") }) }
        Row(Modifier.fillMaxWidth().padding(18.dp, 8.dp), verticalAlignment = Alignment.CenterVertically) { Small("${tab.text} · ${total(by[tab].orEmpty())}${if (tab != Place.Here && free != null) " · quedan ${size(free)} en la nube" else ""}", Modifier.weight(1f)); if (list.isNotEmpty()) TextButton({ if (chosen.size == list.size) picked.clear() else { picked.clear(); picked += list.map { it.id } } }) { Text(if (chosen.size == list.size) "Ninguno" else "Todos") } }
        Quick({ i -> list.getOrNull(i)?.let { size(it.size) } }, Modifier.weight(1f)) { st -> LazyColumn(Modifier.fillMaxSize(), st) {
            if (list.isEmpty()) item { Text("No hay libros aquí.", Modifier.padding(24.dp, 40.dp), pal.mut) }
            items(list, { it.id }) { b -> Row(Modifier.fillMaxWidth().clickable { if (!picked.remove(b.id)) picked += b.id }.padding(14.dp, 6.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) { Checkbox(b.id in picked, null, Modifier.padding(6.dp)); Cover(s, b, Modifier.size(34.dp, 50.dp), small = true); Column(Modifier.weight(1f)) { Text(b.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold); Small(b.author, lines = 1) }; Small(size(b.size)) } }
        } }
        if (chosen.isNotEmpty()) Surface(color = pal.card, shadowElevation = 6.dp) { Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(16.dp, 10.dp), Arrangement.spacedBy(6.dp)) { Small("${chosen.size} ${if (chosen.size == 1) "elegido" else "elegidos"} · ${total(chosen)}"); for ((i, k) in CAN.getValue(tab).withIndex()) if (i == 0) Main(ACTIONS.getValue(k), Modifier.fillMaxWidth(), !s.nube.busy) { s.moveBooks(k, chosen) } else Line(ACTIONS.getValue(k), Modifier.fillMaxWidth(), !s.nube.busy) { s.moveBooks(k, chosen) } } }
    }
}
