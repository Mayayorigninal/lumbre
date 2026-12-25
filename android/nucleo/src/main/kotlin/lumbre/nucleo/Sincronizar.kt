package lumbre.nucleo

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*
import java.io.File
import java.security.MessageDigest
import java.util.UUID

// Mismo formato y mismas reglas que app/js/sync/engine.js: cada dispositivo escribe solo state/<dispositivo>.json y lee los demás;
// gana, registro a registro, el cambio más reciente (`u`), con marca aparte para la posición (`pu`) y para lo que trae la fuente (`cu`).

private val APART = mapOf(
    "books" to ("pu" to listOf("cfi", "progress", "opened")),
    "mangas" to ("cu" to listOf("title", "author", "artist", "description", "genres", "status", "cover", "memo", "chapters", "fresh", "news")),
)
private fun Rec.mark(k: String) = num(k) ?: 0.0

/** Mezcla dos versiones de un registro. Devuelve `mine` (el mismo objeto) si no aporta nada nuevo. */
fun merge(table: String, mine: Rec?, theirs: Rec): Rec {
    if (mine == null) return theirs
    val base = if (theirs.mark("u") > mine.mark("u")) theirs else mine
    val (mark, keys) = APART[table] ?: return base
    if (mine.deleted || theirs.deleted) return base
    val a = mine.mark(mark); val b = theirs.mark(mark)
    val last = if (a == b) base else if (b > a) theirs else mine
    if (last === base) return base
    val out = LinkedHashMap(base)
    last[mark]?.let { out[mark] = it }
    for (k in keys) last[k]?.let { out[k] = it }
    return JsonObject(out)
}

const val NEWS_DAYS = 14
const val NEWS = "state/novedades.txt"
/** Capítulos nuevos sin leer, para que el móvil avise sin bajar todo el estado. */
fun newsFile(state: Map<String, List<Rec>>, now: Long = System.currentTimeMillis()): String {
    val hidden = (state["prefs"]?.find { it.id == "manga" }?.get("value") as? JsonObject)?.strs("hidden").orEmpty()
    val items = ArrayList<JsonObject>()
    for (m in state["mangas"].orEmpty()) if (!m.deleted) {
        val news = m.objs("news"); if (news.isEmpty()) continue
        val read = m.strs("read").toHashSet(); val chapters = m.objs("chapters").associateBy { it.str("url") }
        for (n in news) {
            val url = n.str("url"); val c = chapters[url] ?: continue
            if (n.long("t") <= now - NEWS_DAYS * 86400000L || url in read) continue
            items += buildJsonObject {
                put("id", m.id); put("url", url); put("title", m.str("title")); put("name", c.str("name")); put("t", n.long("t")); put("hidden", m.strs("cats").any { it in hidden })
            }
        }
    }
    items.sortWith(compareByDescending<JsonObject> { it.long("t") }.thenBy { it.str("url") })
    return buildJsonObject { put("items", JsonArray(items.take(100))) }.toString()
}

class Remote(val name: String, val tag: String?, val size: Long?)
/** Un servicio de nube. */
interface Driver {
    fun init()
    fun list(dir: String): List<Remote>
    fun get(path: String): ByteArray
    fun download(path: String, to: File)
    fun put(path: String, body: ByteArray)
    fun upload(path: String, from: File)
    fun del(path: String)
    fun space(): Long? = null
}

fun bookPath(b: Rec) = "books/${b.id}.${b.str("format")}"
private fun idOf(r: Remote) = r.name.substringBefore('.')
fun listRemote(d: Driver, list: List<Remote> = d.list("books")): MutableMap<String, Long?> = list.associateTo(LinkedHashMap()) { idOf(it) to it.size }
fun remoteBooks(s: Store): Map<String, Long?> = (s.local("remote") as? JsonObject)?.mapValues { (it.value as? JsonPrimitive)?.longOrNull }.orEmpty()
fun saveRemote(s: Store, m: Map<String, Long?>) = s.setLocal("remote", JsonObject(m.mapValues { JsonPrimitive(it.value) }))
/** Lo elegido a mano manda; el manga nunca se sube solo, porque se vuelve a descargar de su fuente. */
private fun wanted(b: Rec, uploadAll: Boolean): Boolean {
    if (b.yes("trash")) return false
    val own = b["cloud"]
    return if (own != null && own !is JsonNull) b.yes("cloud") else uploadAll && !b.yes("manga")
}

fun deviceId(s: Store): String = (s.local("device") as? JsonPrimitive)?.contentOrNull ?: UUID.randomUUID().toString().also { s.setLocal("device", j(it)) }
fun exportState(s: Store): Map<String, List<Rec>> = SYNCED.associateWith { s.all(it) }

/** Mezcla un estado ajeno. Devuelve las tablas que cambiaron. */
fun importState(s: Store, state: JsonObject): Set<String> = s.batch {
    val changed = LinkedHashSet<String>(); val late = ArrayList<Pair<Rec, Rec>>()
    for (t in SYNCED) {
        val theirs = state.objs(t).filter { (it["id"] as? JsonPrimitive)?.isString == true }
        if (theirs.isEmpty()) continue
        val mine = s.all(t).associateByTo(HashMap()) { it.id }
        for (r in theirs) {
            val old = mine[r.id]
            moved(t, old, r)?.let { (was, dead) -> late += was to dead; if (dead !== old) { s.putRaw(t, dead); mine[r.id] = dead; changed += t } }
            if (late.lastOrNull()?.second?.id == r.id) continue
            val m = merge(t, old, r)
            if (m === old) continue
            s.putRaw(t, m); mine[r.id] = m; changed += t
            if (t == "books" && m.deleted) { s.dropFile(r.id); s.dropCover(r.id) }
        }
    }
    if (late.isNotEmpty()) { val l = Lista(s, NONE); for ((was, dead) in late) if (l.follow(was, dead)) changed += listOf("mangas", "books") }
    changed
}
private val NONE = object : Fuentes { override fun call(method: String, args: JsonObject) = JsonNull; override fun file(method: String, args: JsonObject) = error("") }
/** Un manga que en un dispositivo pasó a otra fuente y en el otro se siguió leyendo: el que lo dejó atrás y su marca. Null si no es el caso o si después se volvió a añadir. */
private fun moved(table: String, mine: Rec?, theirs: Rec): Pair<Rec, Rec>? {
    if (table != "mangas" || mine == null || mine.deleted == theirs.deleted) return null
    val (was, dead) = if (mine.deleted) theirs to mine else mine to theirs
    return if (dead.str("to") == null || maxOf(was.long("added"), was.long("back")) > dead.long("u")) null else was to dead
}

class SyncResult(val changed: Set<String>, val errors: List<String>)
class SyncOptions(val allBooks: Boolean = false, val uploadAll: Boolean = false, val onStep: (String) -> Unit = {})

fun sync(s: Store, d: Driver, o: SyncOptions = SyncOptions()): SyncResult {
    val me = "${deviceId(s)}.json"
    val changed = LinkedHashSet<String>(); val errors = ArrayList<String>()
    o.onStep("Conectando"); d.init()
    val seen = LinkedHashMap((s.local("seen") as? JsonObject).orEmpty())
    o.onStep("Leyendo cambios")
    val states = d.list("state")
    for (x in states) {
        if (x.name == me || !x.name.endsWith(".json") || (!x.tag.isNullOrEmpty() && (seen[x.name] as? JsonPrimitive)?.contentOrNull == x.tag)) continue
        val text = d.get("state/${x.name}").decodeToString()
        // una subida cortada no debe impedir sincronizar con los demás
        val st = try { JSON.parseToJsonElement(text) as JsonObject } catch (_: Exception) { errors += "Los datos de otro dispositivo llegaron incompletos. Sincroniza en él otra vez."; continue }
        changed += importState(s, st)
        seen[x.name] = JsonPrimitive(x.tag)
    }
    // los datos van antes que los archivos: si la subida se corta, el progreso ya está a salvo
    if (s.dirty() || s.local("pushed") == null || states.none { it.name == me }) {
        s.clean() // antes de leer: lo que cambie mientras tanto queda para la próxima
        try {
            val state = exportState(s)
            val body = JSON.encodeToString<JsonElement>(JsonObject(state.mapValues { JsonArray(it.value) })).encodeToByteArray()
            val hash = MessageDigest.getInstance("SHA-256").digest(body).hex()
            if (hash != (s.local("pushed") as? JsonPrimitive)?.contentOrNull || states.none { it.name == me }) {
                o.onStep("Guardando cambios"); d.put("state/$me", body); s.setLocal("pushed", j(hash))
            }
            val news = newsFile(state)
            if (news != ((s.local("pushedNews") as? JsonPrimitive)?.contentOrNull ?: newsFile(emptyMap()))) { d.put(NEWS, news.encodeToByteArray()); s.setLocal("pushedNews", j(news)) }
        } catch (e: Exception) { s.setLocal("pushed", null); throw e }
    }
    s.setLocal("seen", JsonObject(seen))

    val rBooks = d.list("books"); val remote = listRemote(d, rBooks)
    val rCovers = d.list("covers").mapTo(HashSet()) { it.name }
    val asked = (s.local("asked") as? JsonArray)?.mapNotNullTo(LinkedHashSet()) { (it as? JsonPrimitive)?.contentOrNull } ?: LinkedHashSet()
    val here = s.fileIds(); val covers = s.coverIds()
    for (b in s.all("books")) {
        val cover = "${b.id}.jpg"
        try {
            if (b.deleted) {
                // la marca de borrado no conserva el formato: se busca por el id
                for (x in rBooks) if (idOf(x) == b.id) { d.del("books/${x.name}"); remote.remove(b.id) }
                for (x in rCovers) if (x == cover || x.startsWith("${b.id}~")) d.del("covers/$x")
                continue
            }
            if (syncCover(s, d, "books", b, rCovers)) changed += "books"
            if (b.long("cov") != 0L) { /* lleva una propia */ } else if (b.id in covers && cover !in rCovers) s.cover(b.id)?.let { d.upload("covers/$cover", it) }
            else if (b.id !in covers && cover in rCovers) { s.setCover(b.id, d.get("covers/$cover")); changed += "books" }
            if (b.id in here && b.id !in remote && wanted(b, o.uploadAll)) {
                o.onStep("Subiendo «${b.str("title")}»")
                d.upload(bookPath(b), s.file(b.id) ?: error("el archivo ya no está en su carpeta")); remote[b.id] = b.long("size")
            } else if ((b.id in asked || o.allBooks && !b.yes("trash") && !b.yes("manga")) && b.id !in here && b.id in remote) {
                o.onStep("Descargando «${b.str("title")}»"); download(s, d, b); changed += "books"
            }
        } catch (e: Exception) { errors += "${b.str("title")}: ${e.message}" }
    }
    for (m in s.all("mangas")) if (!m.deleted && ("cov" in m || s.local("cov:${coverKey(m.id)}") != null)) try { if (syncCover(s, d, "mangas", m, rCovers)) changed += "mangas" } catch (e: Exception) { errors += "${m.str("title")}: ${e.message}" }
    for (p in s.all("prefs")) if (p.id.startsWith(MARK) && (p.deleted || p.long("cov") != 0L || s.local("cov:${markKey(p.id)}") != null)) try { if (syncCover(s, d, "prefs", p, rCovers)) changed += "prefs" } catch (e: Exception) { errors += "${p.id.substringAfterLast(':')}: ${e.message}" }
    if (asked.isNotEmpty()) { val now = s.fileIds(); s.setLocal("asked", j(asked.filter { it !in now })) }
    saveRemote(s, remote)
    s.setLocal("space", runCatching { d.space() }.getOrNull()?.let { buildJsonObject { put("free", it) } })
    return SyncResult(changed, errors)
}

fun download(s: Store, d: Driver, b: Rec) {
    val tmp = s.temp()
    try {
        d.download(bookPath(b), tmp)
        check(tmp.sha256() == b.id) { "La descarga llegó dañada; inténtalo de nuevo" }
        s.adopt(b.id, tmp)
    } finally { tmp.delete() }
}
