package lumbre.nucleo

import kotlinx.serialization.json.*
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import java.util.zip.GZIPInputStream

// Manga sin interfaz: actualizar, novedades, cambiar de fuente y copias de Mihon (app/js/manga/update.js, migrate.js y mihon.js).

/** El motor que ejecuta las extensiones. Los métodos y sus datos están en app/js/manga/engine.js. */
interface Fuentes {
    fun call(method: String, args: JsonObject = JsonObject(emptyMap())): JsonElement
    /** Un temporal que hay que borrar después de usarlo. */
    fun file(method: String, args: JsonObject): File
}
fun mangaId(source: String, url: String) = "$source:$url"
fun isRead(c: Rec, read: Set<String>, b: Rec?) = c.str("url") in read || b != null && (b.yes("done") || (b.num("progress") ?: 0.0) > .98)
/** Las fuentes dan primero el capítulo más nuevo. */
fun inOrder(m: Rec): List<Rec> = m.objs("chapters").asReversed()
private fun newsKey(id: String, url: String?) = "$id#$url"

/** Cambia al cambiar lo que lleva `summary`: los resúmenes guardados se rehacen (Base.renew). */
const val SUMMARY = 3
/** Lo que enseñan las listas de un manga: `count` capítulos, `left` sin leer, sus novedades y las fechas que necesita `forecast`. Cientos de estos ocupan lo que un manga entero. */
fun summary(m: Rec): Rec {
    val chapters = m.objs("chapters"); val by = chapters.associateBy { it.str("url") }; val read = m.strs("read").toHashSet()
    val far = System.currentTimeMillis() + 60 * DAY
    val dates = releases(chapters.filter { it.long("date") in 1..far }).take(40).map { JsonObject(mapOf("date" to j(it))) }
    val keep = listOf("id", "source", "url", "title", "author", "sourceName", "cover", "cats", "fresh", "auto", "status", "track", "added", "disp", "nodisp", "cov", "lock", "pace")
    return JsonObject(m.filterKeys { it in keep } + mapOf("count" to j(chapters.size), "top" to j(spread(chapters).let { if (it.odd) null else it.top }?.let(::plainNumber)), "left" to j(chapters.count { it.str("url") !in read }), "chapters" to JsonArray(dates),
        "news" to JsonArray(m.objs("news").mapNotNull { n -> by[n.str("url")]?.let { c -> JsonObject(mapOf("url" to j(c.str("url")), "t" to j(n.long("t")), "name" to j(c.str("name")), "read" to j(c.str("url") in read))) } })))
}

/** Resultado de volver a pedir los capítulos. `reread`: se recolocó lo leído, así que cuenta como cambio del usuario. */
class Refreshed(val manga: Rec, val fresh: List<Rec>, val reread: Boolean) { /** Los que otro dispositivo no había contado ya. */ var untold = fresh }
/** Une lo que trae la fuente (`d`) con lo que se sabía. `cur`: el manga de la lista, o null si no se sigue. */
fun refreshed(m: Rec, cur: Rec?, d: Rec, now: Long = System.currentTimeMillis()): Refreshed {
    val was = (cur ?: m).objs("chapters"); val chapters = d.objs("chapters")
    // casi siempre es un fallo pasajero de la web: no se vacía la ficha por eso
    if (was.isNotEmpty() && chapters.isEmpty()) throw Exception("La fuente no ha devuelto ningún capítulo")
    val known = was.mapTo(HashSet()) { it.str("url") }; val here = chapters.mapTo(HashSet()) { it.str("url") }
    // algunas webs cambian las direcciones: un capítulo que vuelve con otra no es nuevo y sigue leído
    val gone = was.filter { it.str("url") !in here }; val back = gone.mapNotNullTo(HashSet(), ::numberOf); val lost = gone.mapTo(HashSet()) { it.str("url") }
    val fresh = if (known.isEmpty()) emptyList() else chapters.filter { it.str("url") !in known && numberOf(it) !in back }
    val read = cur?.strs("read").orEmpty(); val moved = read.filter { it in lost }
    val again = if (moved.isEmpty()) emptyList() else match(JsonObject(cur!! + mapOf("chapters" to JsonArray(gone), "read" to j(moved))), chapters).read
    val next = LinkedHashMap(m + (cur ?: emptyMap()) + d); val name = cur?.str("title")?.ifEmpty { null } // uno que ya se sigue conserva su título: si la web lo cambiara, cambiaría de sitio en la lista
    if (name != null) next["title"] = j(name) else if (d.str("title").isNullOrEmpty()) next["title"] = m["title"] ?: j("")
    if (again.isNotEmpty()) next["read"] = j((read + again).distinct())
    if (fresh.isNotEmpty()) next["news"] = JsonArray((fresh.map { JsonObject(mapOf("url" to j(it.str("url")), "t" to j(now))) } + (cur ?: m).objs("news")).take(30))
    return Refreshed(JsonObject(next), fresh, again.isNotEmpty())
}

/** El código con que respondió una web, si el fallo fue ese. */
fun httpCode(e: Throwable): Int? = generateSequence(e) { it.cause }.take(6).firstNotNullOfOrNull { x -> Regex("HTTP(?: error)? (\\d{3})").find(x.message ?: "")?.groupValues?.get(1)?.toInt() }
class News(val manga: Rec, val fresh: List<Rec>, val untold: List<Rec> = fresh) { val id get() = manga.id }
class Ran(val found: List<News>, val bad: Int) { val n get() = found.sumOf { it.fresh.size } }
private const val SECRET = "Un manga de tu lista"
fun newCount(n: Int) = if (n == 1) "1 capítulo nuevo" else "$n capítulos nuevos"
/** Título y texto de un aviso. Lo puede ver cualquiera: de un manga oculto no dice cuál es. */
fun newsLine(title: String, names: List<String>, hidden: Boolean) = if (hidden) SECRET to newCount(names.size) else title to if (names.size == 1) names[0] else newCount(names.size)

/** Operaciones sobre la lista de manga guardada en `s`. */
class Lista(val s: Store, private val f: Fuentes) {
    fun details(m: Rec): Rec = f.call("details", JsonObject(listOf("source", "url", "title", "memo", "cover", "author", "artist", "description").associateWith { m[it] ?: JsonNull }.filterValues { it !is JsonNull })).jsonObject.let { d ->
        // hay webs que repiten un capítulo, y dos iguales en una lista cierran la pantalla
        d.with("chapters" to JsonArray(numbered(d.objs("chapters").distinctBy { it.str("url") }, d.str("title")?.ifEmpty { null } ?: m.str("title") ?: ""))) }
    /** Guarda lo que trae la fuente con su propia marca, sin competir con lo leído en otro dispositivo (ver Sincronizar.kt). */
    fun saveSource(m: Rec, now: Long = System.currentTimeMillis()) = m.with("cu" to j(now)).also { s.putRaw("mangas", it) }
    fun live(id: String) = s.get("mangas", id)?.takeIf { !it.deleted }

    /** Vuelve a pedir los capítulos y conserva lo que ya se sabía del manga. */
    fun refresh(m: Rec): Refreshed {
        val d = details(m); val now = System.currentTimeMillis()
        return s.batch {
            val cur = live(m.id); val r = refreshed(m, cur, d, now)
            if (cur != null) {
                val told = seen().orEmpty().toHashSet(); r.untold = r.fresh.filter { newsKey(m.id, it.str("url")) !in told }
                addSeen(r.fresh.map { newsKey(m.id, it.str("url")) })
                // sin cambios no se guarda: obligaría a subir y bajar otra vez todo el estado
                if (r.manga != cur) if (r.reread) s.put("mangas", r.manga.with("cu" to j(now)), now) else saveSource(r.manga, now)
                mark(m.id, now)
            }
            r
        }
    }
    fun run(list: List<String>, stop: () -> Boolean = { false }, onStep: (Int) -> Unit = {}): Ran {
        val found = ArrayList<News>(); var bad = 0; val tired = HashSet<String?>() // webs que han pedido esperar: no se insiste
        for ((i, id) in list.withIndex()) {
            if (stop()) break
            onStep(i); val m = live(id) ?: continue; if (m.str("source") in tired) { bad++; continue }
            try {
                val r = refresh(m); if (r.fresh.isEmpty()) continue
                s.batch { live(id)?.let { saveSource(it.with("fresh" to j(it.long("fresh") + r.fresh.size))) } }
                found += News(r.manga, r.fresh, r.untold)
            } catch (e: Exception) { bad++; failed(m, e); retry[id] = System.currentTimeMillis(); if (httpCode(e) == 429) tired += m.str("source") }
        }
        return Ran(found, bad)
    }
    var failed: (Rec, Exception) -> Unit = { _, _ -> }
    /** Lo que falló no se vuelve a intentar solo hasta pasada una hora. */
    private val retry = HashMap<String, Long>()
    fun resting(id: String, now: Long) = now - (retry[id] ?: 0) < HOUR

    // cuándo se miró cada manga: no se sincroniza, porque cada equipo busca por su cuenta
    fun checks(): Map<String, Long> = (s.local("mangaChecks") as? JsonObject)?.mapValues { (it.value as? JsonPrimitive)?.longOrNull ?: 0 }.orEmpty()
    private fun mark(id: String, t: Long) = s.setLocal("mangaChecks", JsonObject((s.local("mangaChecks") as? JsonObject).orEmpty() + (id to j(t))))

    // novedades de las que este dispositivo ya sabe; las demás las encontró otro
    private fun seen(): List<String>? = (s.local("newsSeen") as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
    private fun addSeen(keys: List<String>) { if (keys.isNotEmpty()) s.setLocal("newsSeen", j((seen().orEmpty() + keys).distinct().takeLast(1000))) }
    /** Tras sincronizar: capítulos que encontró otro dispositivo y aquí aún no se sabían. */
    fun arrived(now: Long = System.currentTimeMillis()): List<News> {
        val before = seen(); val seen = before.orEmpty().toHashSet(); val out = ArrayList<News>()
        for (m in s.summaries()) {
            val l = m.objs("news").filter { it.long("t") > now - NEWS_DAYS * DAY && !it.yes("read") && newsKey(m.id, it.str("url")) !in seen }; if (l.isNotEmpty()) out += News(m, l)
        }
        val keys = out.flatMap { f -> f.fresh.map { newsKey(f.id, it.str("url")) } }
        if (before == null) { s.setLocal("newsSeen", j(keys)); return emptyList() } // la primera vez no hay nada que contar
        addSeen(keys); return out
    }
    /** Lo mismo con la app cerrada, a partir del archivo de novedades de la nube. */
    fun fromCloud(text: String, now: Long = System.currentTimeMillis()): List<Pair<String, String>> {
        val seen = seen().orEmpty().toHashSet()
        val l = (JSON.parseToJsonElement(text) as? JsonObject)?.objs("items").orEmpty().filter { it.long("t") > now - NEWS_DAYS * DAY && newsKey(it.id, it.str("url")) !in seen }
        addSeen(l.map { newsKey(it.id, it.str("url")) })
        return l.groupBy { it.id }.values.map { g -> newsLine(g[0].str("title") ?: "", g.map { it.str("name") ?: "" }, g[0].yes("hidden")) }
    }

    fun markRead(id: String, urls: List<String>, on: Boolean) = s.batch {
        val m = live(id) ?: return@batch; val set = LinkedHashSet(m.strs("read")); if (on) set += urls else set -= urls.toSet()
        if (!on) for (b in s.booksOf(id)) if (b.str("chapter") in urls && (b.yes("done") || (b.num("progress") ?: 0.0) > .98)) s.put("books", b.with("done" to j(false), "progress" to j(0), "cfi" to JsonNull, "pu" to j(System.currentTimeMillis())))
        if (set.size != m.strs("read").size) s.put("mangas", m.with("read" to j(set)))
    }
    /** Antes de quitar un manga oculto de la lista: lo descargado tiene que seguir oculto. */
    fun keepHidden(m: Rec) {
        val hidden = (s.get("prefs", "manga")?.get("value") as? JsonObject)?.strs("hidden").orEmpty()
        if (m.strs("cats").any { it in hidden }) for (b in s.booksOf(m.id)) if (!b.yes("priv")) s.put("books", b.with("priv" to j(true)))
    }
    fun unfollow(m: Rec) = s.batch { keepHidden(m); s.tombstone("mangas", m.id); s.dropCover(coverKey(m.id)) }
    fun follow(m: Rec) = s.put("mangas", m.without("busy", "error").with("added" to j(System.currentTimeMillis()), "read" to j(m.strs("read"))))

    /** Pasa un manga a otra fuente. `to`: source, url, title, sourceName; `d`: su ficha. Devuelve el manga nuevo. */
    fun migrate(old: Rec, to: Rec, d: Rec): Rec = move(old, to, d).manga
    /** Lo mismo, y se puede deshacer. No se pierde nada: lo descargado que no esté en la fuente nueva queda en `rest`. */
    fun move(old: Rec, to: Rec, d: Rec, now: Long = System.currentTimeMillis()): Pase = s.batch {
        val id = mangaId(to.str("source")!!, to.str("url")!!); check(id != old.id) { "Es el mismo manga" }
        val before = s.get("mangas", id); val had = live(id) ?: JsonObject(emptyMap()); val books = s.booksOf(old.id); val m = match(old, d.objs("chapters"), books); val mine = old.str("source") != HERE
        val covers = listOf(holdCover(s, coverKey(old.id)), holdCover(s, coverKey(id)))
        val photo = if ((old.long("cov") != 0L || old.yes("lock")) && had.long("cov") == 0L) s.cover(coverKey(old.id))?.readBytes() else null
        val keep = { k: String -> (had[k] ?: old[k])?.let { k to it } }; val both = { k: String -> k to j((had.strs(k) + old.strs(k)).distinct()) }
        s.put("mangas", JsonObject(had + d + mapOf("id" to j(id), "source" to to["source"]!!, "url" to to["url"]!!, "sourceName" to (to["sourceName"] ?: j("")), "title" to j(d.str("title")?.ifEmpty { null } ?: to.str("title")),
            "added" to (had["added"] ?: old["added"] ?: j(now)), "back" to j(now), "read" to j((had.strs("read") + m.read).distinct())) + listOf(both("cats"), both("disp"), both("nodisp"), both("nosame")) + listOfNotNull(keep("dir"), keep("auto"), keep("pace"), keep("lock")) +
            (if (mine) mapOf("same" to j((had.strs("same") + old.strs("same") + old.id - id).distinct()), "prev" to JsonObject(listOf("source", "url", "sourceName", "title").mapNotNull { k -> old[k]?.let { k to it } }.toMap())) else emptyMap()) +
            listOfNotNull((if ((had["track"] as? JsonObject)?.yes("id") == true) had["track"] else old["track"])?.let { "track" to it })), now)
        val rest = adopt(old, id, books, m.urlOf, mine, now)
        if (photo != null) setOwnCover(s, "mangas", id, photo, now)
        keepHidden(old); if (mine) s.putRaw("mangas", JsonObject(mapOf("id" to j(old.id), "u" to j(now), "del" to j(true), "to" to j(id), "read" to old.getOrElse("read") { j(emptyList()) }))) else s.tombstone("mangas", old.id, now)
        loseCover(s, coverKey(old.id))
        Pase(live(id)!!, rest) { s.batch {
            val t = maxOf(System.currentTimeMillis(), now + 1); s.put("mangas", old.with("back" to j(t)), t)
            if (before != null && !before.deleted) s.put("mangas", before, t) else s.putRaw("mangas", JsonObject(mapOf("id" to j(id), "u" to j(t), "del" to j(true), "to" to j(old.id), "read" to j(m.read))))
            for (b in books) s.put("books", b, t); covers.forEach { it() }
        } }
    }
    /** Los capítulos de `old` pasan al manga `id`. Devuelve cuántos, ya descargados, no están en él: quedan aparte, para seguir leyéndolos. */
    internal fun adopt(old: Rec, id: String, books: List<Rec>, urlOf: (String) -> String?, keep: Boolean, now: Long): Int {
        val m = live(id)!!; val new = m.objs("chapters").mapNotNullTo(HashSet()) { it.str("url") }; val taken = s.booksOf(id).mapTo(HashSet()) { it.str("chapter") }
        val were = (old.objs("chapters") + old.objs("rest")).associateBy { it.str("url") }; val rest = ArrayList<Rec>()
        for (b in books) { val was = b.str("chapter") ?: continue; val url = urlOf(was) ?: was.takeIf { it in new }
            if (url != null) { if (taken.add(url)) s.put("books", b.with("manga" to j(id), "chapter" to j(url)), now) }
            else if (keep && s.file(b.id) != null && taken.add(was)) { s.put("books", b.with("manga" to j(id)), now); rest += (were[was] ?: JsonObject(mapOf("url" to j(was), "name" to j(b.str("title"))))).let { c -> if ("from" in c) c else c.with("from" to j(old.str("sourceName"))) } } }
        if (rest.isNotEmpty()) { val urls = rest.map { it.str("url")!! }; val done = old.strs("read").toHashSet(); s.put("mangas", m.with("rest" to JsonArray((m.objs("rest") + rest).distinctBy { it.str("url") }), "read" to j((m.strs("read") + urls.filter { it in done }).distinct())), now) }
        return rest.size
    }
    /** Otro dispositivo seguía leyendo `was` cuando aquí ya había pasado a otra fuente (`dead`, su marca de borrado): lo que leyó de más pasa al nuevo. */
    fun follow(was: Rec, dead: Rec, now: Long = System.currentTimeMillis()): Boolean {
        var id = dead.str("to") ?: return false; for (i in 1..5) id = s.get("mangas", id)?.takeIf { it.deleted }?.str("to") ?: break
        val m = live(id) ?: return false; val known = dead.strs("read").toHashSet(); val more = was.strs("read").filter { it !in known }; val books = s.booksOf(was.id); if (more.isEmpty() && books.isEmpty()) return false
        val x = match(was.with("read" to j(more)), m.objs("chapters")); val read = (m.strs("read") + x.read).distinct()
        if (read.size != m.strs("read").size) s.put("mangas", m.with("read" to j(read)), now)
        adopt(was, id, books, x.urlOf, true, now); s.putRaw("mangas", dead.with("read" to j((known + more).toList()))); return true
    }
}
/** Un cambio de fuente hecho. `rest`: capítulos descargados que no están en la nueva. */
class Pase(val manga: Rec, val rest: Int, private val back: () -> Unit) { fun undo() = back() }
/** Apunta en el manga los capítulos que se terminaron (o dejaron de estarlo) como libros: así la lista sabe cuántos quedan sin leer los libros. */
fun readIn(s: Store, id: String, urls: Collection<String>, on: Boolean = true) = s.batch {
    val m = s.get("mangas", id)?.takeIf { !it.deleted } ?: return@batch; val was = m.strs("read"); val u = urls.filter { it.isNotEmpty() }.toSet(); val now = if (on) (was + u).distinct() else was - u
    if (now.size != was.size) s.put("mangas", m.with("read" to j(now)))
}
/** Nombre del archivo de la portada de un manga: su id lleva barras. */
fun coverKey(id: String) = "manga-" + java.security.MessageDigest.getInstance("SHA-256").digest(id.toByteArray()).hex().take(40)

// ---- Categorías (app/js/manga/cats.js) ----

/** Nombres en orden. Las que lleguen de otro dispositivo antes que el orden van al final. */
fun catNames(order: List<String>, mangas: Iterable<List<String>>) = (order + mangas.flatten().distinct().sorted()).distinct()

// ---- Copias de Mihon y de apps con el mismo formato: Protocol Buffers con gzip (data/backup/models) ----

private val STATUS = listOf(null, "En publicación", "Terminado", "Con licencia", "Publicación terminada", "Cancelado", "En pausa", "Abandonado", "Próximamente")
private val DIR = mapOf(1 to "ltr", 2 to "rtl", 3 to "strip", 4 to "strip", 5 to "strip")
private class Proto(b: ByteArray, from: Int = 0, to: Int = b.size) {
    private class Bytes(val b: ByteArray, val from: Int, val to: Int)
    private val f = HashMap<Int, ArrayList<Any>>()
    init {
        var i = from
        fun varint(): Long { var v = 0L; var s = 0; while (true) { require(i < to && s < 64); val x = b[i++].toInt(); v = v or ((x and 127).toLong() shl s); if (x >= 0) return v; s += 7 } }
        while (i < to) {
            val tag = varint().toInt()
            val v: Any = when (tag and 7) {
                0 -> varint()
                1 -> { require(i + 8 <= to); var x = 0L; for (k in 7 downTo 0) x = x shl 8 or (b[i + k].toLong() and 255); i += 8; Double.fromBits(x) }
                2 -> { val n = varint(); require(n >= 0 && i + n <= to); Bytes(b, i, i + n.toInt()).also { i += n.toInt() } }
                5 -> { require(i + 4 <= to); var x = 0; for (k in 3 downTo 0) x = x shl 8 or (b[i + k].toInt() and 255); i += 4; Float.fromBits(x).toDouble() }
                else -> throw IllegalArgumentException()
            }
            f.getOrPut(tag ushr 3) { ArrayList(1) } += v
        }
    }
    fun long(n: Int, or: Long = 0) = f[n]?.last() as? Long ?: or
    fun float(n: Int) = f[n]?.last() as? Double ?: 0.0
    private fun str(x: Any) = (x as Bytes).let { String(it.b, it.from, it.to - it.from) }
    fun text(n: Int) = f[n]?.last()?.let(::str) ?: ""
    fun texts(n: Int) = f[n].orEmpty().map(::str)
    fun longs(n: Int) = f[n].orEmpty().map { it as Long }
    fun list(n: Int) = f[n].orEmpty().map { (it as Bytes).let { x -> Proto(x.b, x.from, x.to) } }
}
class Mihon(val mangas: List<Rec>, val cats: List<String>, val repos: List<Pair<String, String>>, val sources: Map<String, String>, /** Cuánto se leyó allí de cada manga, en milisegundos. */ val times: Map<String, Long> = emptyMap())
fun isMihon(f: File, name: String) = f.inputStream().use { it.read() == 0x1f && it.read() == 0x8b } || Regex("\\.(tachibk|proto)$", RegexOption.IGNORE_CASE).containsMatchIn(name)
private fun memo(p: Proto, n: Int) = p.text(n).takeIf { it.isNotEmpty() && it != "{}" }?.let { mapOf("memo" to j(it)) }.orEmpty()
fun readMihon(input: InputStream): Mihon = try {
    var b = input.readUpTo(300 shl 20); if (b.size > 2 && b[0] == 0x1f.toByte() && b[1] == 0x8b.toByte()) b = GZIPInputStream(ByteArrayInputStream(b)).readUpTo(600 shl 20)
    val r = Proto(b); val names = r.list(101).associate { "${it.long(2)}" to it.text(1) }
    // cada manga apunta el puesto de sus categorías, no su nombre
    val cats = r.list(2).map { it.long(2) to it.text(1) }.filter { it.second.isNotEmpty() }.sortedBy { it.first }.toMap()
    val times = HashMap<String, Long>()
    val mangas = r.list(1).mapNotNull { m ->
        if (m.long(100, 1) == 0L) return@mapNotNull null // solo estaba en el historial, no en la biblioteca
        val source = "${m.long(1)}"; val url = m.text(2); if (url.isEmpty() || m.text(3).isEmpty()) return@mapNotNull null
        val chapters = m.list(16).sortedBy { it.long(10) }; m.list(104).sumOf { it.long(3).coerceIn(0, 7 * DAY) }.let { if (it > 0) times[mangaId(source, url)] = it }
        // Mihon guarda el número como float: 10.1 llega como 10.100000381
        fun num(c: Proto) = c.text(15).toDoubleOrNull()?.takeIf { it.isFinite() } ?: (Math.round(c.float(9) * 1000) / 1000.0)
        val ani = m.list(18).firstOrNull { it.long(1) == 2L }; val media = ani?.let { it.long(3).takeIf { n -> n != 0L } ?: it.long(100) } ?: 0
        JsonObject(mapOf("id" to j(mangaId(source, url)), "source" to j(source), "url" to j(url), "title" to j(m.text(3)), "artist" to j(m.text(4)), "author" to j(m.text(5)), "description" to j(m.text(6)), "genres" to j(m.texts(7)),
            "sourceName" to j(names[source] ?: ""), "cats" to j(m.longs(17).mapNotNull { cats[it] }), "added" to j(m.long(13).takeIf { it != 0L } ?: System.currentTimeMillis()),
            "chapters" to JsonArray(chapters.map { c -> val g = c.texts(16).joinToString(", ").ifEmpty { c.text(3) }
                JsonObject(mapOf("url" to j(c.text(1)), "name" to j(c.text(2)), "number" to num(c).let { if (it % 1 == 0.0) j(it.toLong()) else j(it) }, "date" to (c.long(8).takeIf { it != 0L }?.let { j(it) } ?: JsonNull)) + (if (g.isNotEmpty()) mapOf("group" to j(g)) else emptyMap()) + memo(c, 13)) }),
            "read" to j(chapters.filter { it.long(4) != 0L }.map { it.text(1) })) +
            (STATUS.getOrNull(m.long(8).toInt())?.let { mapOf("status" to j(it)) }.orEmpty()) + (if (m.text(9).isNotEmpty()) mapOf("cover" to j("cover $source ${m.text(9)}")) else emptyMap()) +
            (DIR[(m.long(103, m.long(14)) and 7).toInt()]?.let { mapOf("dir" to j(it)) }.orEmpty()) + (if (media != 0L) mapOf("track" to JsonObject(mapOf("id" to j(media), "title" to j(ani!!.text(5).ifEmpty { m.text(3) }), "sent" to j(0), "seen" to j(0)))) else emptyMap()) + memo(m, 112))
    }
    // las versiones antiguas guardaban solo la carpeta del repositorio
    val repos = r.list(106).map { it.text(1) to it.text(2) }.filter { Regex("^https?://").containsMatchIn(it.first) }.map { (u, n) -> (if (Regex("//[^/]+/.*\\.\\w+$").containsMatchIn(u)) u else u.trimEnd('/') + "/index.min.json") to n }
    val used = mangas.mapTo(HashSet()) { it.str("source") }
    Mihon(mangas, cats.values.distinct(), repos, names.filterKeys { it in used }, times)
} catch (e: Exception) { throw Exception("El archivo no es una copia de Mihon o está dañado", e) }

class Merged(val added: Int, val merged: Int, val read: Int)
/** Suma una copia a lo que ya hubiera; nunca quita nada. */
fun importMihon(s: Store, d: Mihon, onStep: (Int) -> Unit = {}): Merged {
    val cats = (s.get("prefs", "manga")?.get("value") as? JsonObject) ?: JsonObject(emptyMap()); val order = (cats.strs("cats") + d.cats).distinct()
    if (order.size > cats.strs("cats").size) s.put("prefs", JsonObject(mapOf("id" to j("manga"), "value" to cats.with("cats" to j(order)))))
    var added = 0; var read = 0
    for ((i, m) in d.mangas.withIndex()) {
        if (i % 20 == 0) onStep(i)
        val old = s.get("mangas", m.id)?.takeIf { !it.deleted }; val before = old?.strs("read").orEmpty(); val all = (before + m.strs("read")).distinct(); read += all.size - before.size
        if (old == null) { added++; s.put("mangas", m) } else s.put("mangas", JsonObject(m + old + mapOf("chapters" to (if (old.objs("chapters").isNotEmpty()) old["chapters"]!! else m["chapters"]!!), "cats" to j((old.strs("cats") + m.strs("cats")).distinct()), "read" to j(all))))
    }
    return Merged(added, d.mangas.size - added, read)
}
