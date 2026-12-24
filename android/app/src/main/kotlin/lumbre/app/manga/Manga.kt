package lumbre.app.manga

import android.net.ConnectivityManager
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import lumbre.app.Lumbre
import lumbre.app.datos.thumb
import lumbre.app.ui.NO_ROOM
import lumbre.nucleo.*
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/** Todo lo del manga que no es pantalla: buscar capítulos, descargarlos, ocultos y avisos. Vive con la app; el motor solo se carga al usarlo. */
class Manga(private val app: Lumbre) {
    /** Lo descargado con Mihon y Kotatsu; delante del motor, que solo se carga si hace falta. */
    val here = Dispositivo(app, Motor(app)); val motor: Fuentes = here; val lista = Lista(app.db, motor).apply { failed = { m, e -> Log.w("Lumbre", m.str("title"), e) } }; val ani = AniList(app.db)
    private val db get() = app.db; private val prefs get() = app.prefs
    /** Lo que se está haciendo, para enseñarlo arriba. */
    var step by mutableStateOf<String?>(null)
    /** Mensajes cortos con la app a la vista; la pantalla los recoge. */
    var tell: (String) -> Unit = {}

    /** Lo último que se supo de las extensiones (Novedades.kt). */
    var extNews by mutableStateOf(ExtNews((db.local("exts") as? JsonObject) ?: JsonObject(emptyMap()))); private set
    fun extNews(o: JsonObject) { db.setLocal("exts", o); extNews = ExtNews(o) }
    fun toldExts(): List<String> = JsonObject(mapOf("l" to (db.local("extsTold") ?: JsonNull))).strs("l")
    fun toldExts(l: List<String>) = db.setLocal("extsTold", j(l))

    // ---- Quién se busca y cuándo ----

    /** picked: solo los que llevan `auto`; del resto se ocupa el ordenador. smart: según su ritmo. daily. off. */
    val mode get() = prefs.localStr("mangaAuto") ?: "picked"
    fun local(k: String): Boolean = if (k in ON && prefs.localStr(k) == null) true else prefs.local(k)
    /** Cada cuántas horas mira, con la app cerrada, si el ordenador encontró algo; 0: nunca. */
    val hours get() = prefs.localNum("mangaHours", 3.0).toInt()
    private fun hiddenCats() = prefs.of("manga").strs("hidden")
    fun isHidden(m: Rec): Boolean { val h = hiddenCats(); return h.isNotEmpty() && m.strs("cats").any { it in h } }
    fun shown(m: Rec) = app.hiddenOpen || !isHidden(m)
    fun duties(now: Long = System.currentTimeMillis()): List<String> {
        if (mode == "off") return emptyList(); val checks = lista.checks()
        return db.summaries().filter { m -> asks(m) && (mode != "picked" || m.yes("auto")) && !lista.resting(m.id, now) && due(forecast(m, now), checks[m.id] ?: 0, now, mode == "daily") }.map { it.id }
    }
    /** ¿Tiene una web donde preguntar? Lo que solo está en un dispositivo y lo que viene de Kotatsu sin enlazar, no. */
    fun asks(m: Rec) = m.str("source").let { it != HERE && it?.startsWith(KOTATSU) != true }
    private var working: Job? = null
    /** Cuándo se buscó por última vez en toda la lista, a mano o sola. */
    fun lastSearch(): Long = (db.local("mangaLast") as? JsonPrimitive)?.content?.toDoubleOrNull()?.toLong() ?: 0
    private fun searched() = db.setLocal("mangaLast", j(System.currentTimeMillis()))
    /** Los de `ids` o todos, porque lo pide el usuario. `said`: qué decir al acabar si son recién añadidos. */
    fun refreshAll(ids: List<String>? = null, said: String? = null) { val before = working; if (ids == null && before?.isActive == true) return; working = app.scope.launch {
        try {
            before?.join(); if (ids == null) here.forget(); val list = ids ?: db.summaries().filter { asks(it) || it.str("source") == HERE && here.has(it.str("url")) }.map { it.id }; val r = lista.run(list, { !isActive }) { step = "Buscando capítulos nuevos: ${it + 1} de ${list.size}" }; step = null; if (ids == null && isActive) searched()
            tell(if (said != null) said + (if (r.bad > 0) " · ${r.bad} sin respuesta: se reintentará al abrirlos" else "") else (if (r.n > 0) newCount(r.n) else "No hay capítulos nuevos") + if (r.bad > 0) " · ${r.bad} sin respuesta" else ""); after(r.found)
        } catch (e: CancellationException) { throw e } catch (e: Exception) { tell(why(e)) } finally { step = null }
    } }
    /** Al abrir Lumbre: los que tocan. Sin conexión lo deja para la próxima vez. */
    fun autoUpdate() { if (working?.isActive == true || !online()) return; working = app.scope.launch {
        val list = duties(); if (list.isEmpty()) return@launch
        val r = lista.run(list, { !isActive || app.reading }); searched(); if (r.n > 0) { announce(r.found); after(r.found) }
        if (!app.reading) dailyExtensions()?.let { if (r.n == 0) tell(it) }
    } }
    private fun announce(found: List<News>) { val l = found.map { f -> newsLine(f.manga.str("title") ?: "", f.fresh.map { it.str("name") ?: "" }, !shown(f.manga)) }; tell(if (l.size == 1) "${l[0].first}: ${l[0].second}" else "${newCount(found.sumOf { it.fresh.size })} en ${l.size} mangas") }
    /** Lo encontrado aquí pasa cuanto antes a los otros dispositivos. */
    private fun after(found: List<News>) { if (found.isEmpty()) return; app.nube.auto(); if (local("mangaDownload")) downloadNews(found) }
    /** Tras sincronizar: lo que encontró otro dispositivo. */
    fun arrived() { val f = lista.arrived(); if (f.isEmpty()) return; announce(f); if (local("mangaDownload")) downloadNews(f) }
    private fun downloadNews(f: List<News>) { if (local("mangaWifi") && metered()) return; app.scope.launch { for (n in f) lista.live(n.id)?.let { m -> many(m, m.objs("chapters").filter { c -> n.fresh.any { it.str("url") == c.str("url") } }.asReversed()) } } }
    private val net get() = app.getSystemService(ConnectivityManager::class.java)
    fun online() = net.activeNetwork != null
    fun watch(c: ConnectivityManager.NetworkCallback, on: Boolean) { runCatching { if (on) net.registerDefaultNetworkCallback(c) else net.unregisterNetworkCallback(c) } }
    fun metered() = net.isActiveNetworkMetered

    /** Con la app cerrada (Vigilante.kt). Devuelve los avisos. */
    fun background(extra: (String) -> Unit, stopped: () -> Boolean): List<Pair<String, String>> {
        val start = System.currentTimeMillis(); val out = ArrayList<Pair<String, String>>()
        try { app.nube.news()?.let { out += lista.fromCloud(it, start) } } catch (e: Denied) { db.setLocal("cloudDenied", j(true)) } catch (e: Exception) { Log.w("Lumbre", "Vigilante: nube", e) }
        // con la nube el trabajo se hace con cualquier red, pero consultar las webs respeta «solo con wifi»
        if (local("mangaWifi") && metered()) return out
        // Android detiene el trabajo a los 10 minutos: lo que quede se mira la próxima vez
        val stop = { stopped() || System.currentTimeMillis() - start > 8 * 60_000 }
        val list = duties(start); val duty = list.isNotEmpty(); halted = false; val found = if (duty) lista.run(list, stop).found.also { searched() } else emptyList()
        for (n in found) if (n.untold.isNotEmpty()) out += newsLine(n.manga.str("title") ?: "", n.untold.map { it.str("name") ?: "" }, isHidden(n.manga))
        if (!stop() && duty) dailyExtensions(start)?.let(extra)
        if (local("mangaDownload") && !metered()) for (n in found) for (c in n.fresh.asReversed()) { if (stop()) return out; try { fetch(n.manga, c) } catch (e: Exception) { Log.w("Lumbre", "Vigilante: descarga", e) } }
        return out
    }

    // ---- Capítulos ----

    fun booksBy(m: String): Map<String, Rec> = db.booksOf(m).filter { !it.yes("trash") }.associateBy { it.str("chapter") ?: "" }
    /** El libro de un capítulo ya descargado. */
    fun here(m: String, url: String): String? = db.booksOf(m).firstOrNull { it.str("chapter") == url && !it.yes("trash") && db.file(it.id) != null }?.id
    private val locks = ConcurrentHashMap<String, Any>()
    private class Gone : Exception()
    private fun fetch(m: Rec, c: Rec, web: Boolean = true): String = grab(m, c, web).also { takeOver(m.id, c.str("url")!!, it) }
    private fun grab(m: Rec, c: Rec, web: Boolean): String = synchronized(locks.getOrPut("${m.id}#${c.str("url")}") { Any() }) { // dos peticiones del mismo capítulo comparten la descarga
        here(m.id, c.str("url")!!)?.let { return it }
        if (m.str("source") == HERE) {
            val s = here.series().first { it.url == m.str("url") }; val f = here.original(s.url, c.str("url")!!)
            return inPlace(f, s.fields(s.chapters.first { it.file == f }) + ("dir" to j(m.str("dir") ?: "rtl")))
        }
        // si ya lo descargó Mihon o Kotatsu, se lee ese; si el archivo no se deja leer, se descarga
        here.files(m, look = true)[c.str("url")]?.file?.takeIf { it.exists() }?.let { f -> try { return inPlace(f, fieldsFor(m, c)) } catch (e: Exception) { Log.w("Lumbre", "Capítulo del dispositivo", e) } }
        if (!web) throw Gone()
        val f = db.temp()
        try {
            val name = if (shown(m)) "«${c.str("name")}»" else "un capítulo"
            val pages = runBlocking { pulling = coroutineContext[Job]; sheets(m, c).all { n, t -> if (step != null) step = "Descargando $name: $n de $t" } }; packPages(pages, f)
            db.get("books", f.sha256())?.let { o -> if (!o.deleted && o.str("chapter") != null && (o.str("manga") != m.id || o.str("chapter") != c.str("url"))) packPages(pages, f, "${m.id}#${c.str("url")}".take(2000)) }
            val extra = fieldsFor(m, c)
            val r = app.lib.import(f, "${m.str("title")} - ${c.str("name")}.cbz".replace(Regex("[\\\\/:*?\"<>|]"), "_"), false, extra)
            if (r.duplicate) app.lib.update(r.book.id, *extra.toList().toTypedArray())
            if (!app.reading) sheets(m, c).drop(); r.book.id
        } finally { pulling = null; f.delete() }
    }

    // ---- Leer sin descargar ----

    val pagesDir = File(app.cacheDir, "capitulos"); val gate = Semaphore(4)
    private val open = ConcurrentHashMap<String, Hojas>()
    fun sheets(m: Rec, c: Rec): Hojas = Hojas(this, m, c).let { h -> if (open.size > 40) open.clear(); open.putIfAbsent(h.key, h) ?: h }
    /** Las páginas leídas no pasan de unos 400 MB: se quitan los capítulos que hace más que no se abren. */
    fun tidyPages(keep: String? = null) { var n = 0L; for (d in pagesDir.listFiles().orEmpty().sortedByDescending { it.lastModified() }) { n += d.listFiles().orEmpty().sumOf { it.length() }; if (n > 400L shl 20 && d.name != keep) d.deleteRecursively() } }
    /** El libro de un capítulo que ya está en el dispositivo, sin usar internet; null si no está. */
    fun ready(m: Rec, c: Rec): String? = here(m.id, c.str("url")!!) ?: if (m.str("source") == HERE || c.str("url") in here.files(m, look = true)) try { fetch(m, c, web = false) } catch (e: Gone) { null } else null
    /** Ficha de un capítulo que se lee de su fuente: guarda por dónde se va aunque no haya archivo. */
    fun online(m: Rec, c: Rec): Rec = db.booksOf(m.id).firstOrNull { it.str("chapter") == c.str("url") && !it.yes("trash") } ?: db.put("books", JsonObject(fieldsFor(m, c) + mapOf(
        "id" to j(java.security.MessageDigest.getInstance("SHA-256").digest("lumbre#${m.id}#${c.str("url")}".toByteArray()).hex()), "format" to j("cbz"), "name" to j(""), "size" to j(0), "added" to j(System.currentTimeMillis()),
        "progress" to j(0), "cols" to j(emptyList()), "hasCover" to j(false), "online" to j(true))))
    /** Al descargar uno que se estaba leyendo de la web, su posición y sus citas pasan al archivo. */
    private fun takeOver(m: String, url: String, to: String) = db.batch {
        for (o in db.booksOf(m)) if (o.id != to && o.yes("online") && o.str("chapter") == url && !o.deleted) {
            val b = db.get("books", to) ?: continue
            if (o.long("pu") > b.long("pu")) db.putRaw("books", JsonObject(b + listOf("cfi", "progress", "opened", "pu").mapNotNull { k -> o[k]?.let { k to it } }))
            for (a in db.live("annotations")) if (a.str("book") == o.id) db.put("annotations", a.with("book" to j(to)))
            db.dropCover(o.id); db.tombstone("books", o.id)
        }
    }
    /** Lo que falló, dicho de forma que sirva de algo. */
    fun why(e: Throwable): String {
        val t = generateSequence(e) { it.cause }.take(6).joinToString(" ") { "${it.javaClass.simpleName} ${it.message}" }; val code = Regex("HTTP(?: error)? (\\d{3})").find(t)?.groupValues?.get(1)
        return when {
            !online() -> "No hay conexión a internet."
            t.contains("cloudflare", true) || code == "403" -> "La web pide comprobar que no eres un robot. Ábrela, espera a que cargue y vuelve a intentarlo."
            code == "429" -> "La web ha limitado las descargas por ir muy rápido. Espera un rato."
            code == "404" || code == "410" -> "La web ya no tiene lo que se le pide. Vuelve a intentarlo más tarde o prueba otra fuente."
            code != null && code[0] == '5' -> "La web tiene problemas ahora mismo (error $code)."
            t.contains("SocketTimeout") || t.contains("timeout", true) -> "La web tarda demasiado en responder."
            t.contains("SSL") || t.contains("CertPath") -> "La conexión con la web no es segura: su certificado no es válido."
            listOf("unexpected end of stream", "Connection reset", "ConnectException", "Connection refused", "Broken pipe", "stream was reset").any { t.contains(it, true) } -> "La web ha cortado la conexión. Vuelve a intentarlo."
            t.contains("ENOSPC") || t.contains("No space left") -> NO_ROOM
            t.contains("UnknownHost") -> "No se encuentra la web de esta fuente: puede haber cambiado de dirección."
            else -> e.message ?: "$e"
        }
    }
    /** Para la descarga en marcha. */
    @Volatile private var halted = false; @Volatile private var pulling: Job? = null
    var stoppable by mutableStateOf(false); private set
    fun stop() { halted = true; pulling?.cancel() }
    /** Un capítulo de otra app, leído donde está. */
    private fun inPlace(f: File, extra: Map<String, JsonElement>): String {
        val folder = f.isDirectory; val cbz = if (folder) db.temp().also { packFolder(f, it) } else f // una carpeta de imágenes sí hay que juntarla
        try { return app.lib.import(cbz, if (folder) f.name + ".cbz" else f.name, !folder, extra).also { r -> if (r.duplicate) app.lib.update(r.book.id, *extra.toList().toTypedArray()); if (!folder) db.remember(f, r.book.id) }.book.id } finally { if (folder) cbz.delete() }
    }
    fun unfollow(m: Rec) { here.leave(m.id); lista.unfollow(lista.live(m.id) ?: m) }
    /** Tener empezado el siguiente mientras se lee este: sus primeras páginas, sin guardarlo. */
    fun ahead(m: Rec, url: String?) { if (!local("mangaAhead") || m.str("source") == HERE) return; app.scope.launch { try {
        val n = next(m, url) ?: return@launch; if (ready(m, n) != null || !online() || local("mangaWifi") && metered()) return@launch
        val h = sheets(m, n); for (i in 0 until minOf(3, h.count())) h.load(i)
    } catch (e: CancellationException) { throw e } catch (e: Exception) { Log.w("Lumbre", "Siguiente capítulo", e) } } }
    fun next(m: Rec, url: String?): Rec? { val l = inOrder(m); return l.getOrNull(l.indexOfFirst { it.str("url") == url } + 1) }
    private val queue = Semaphore(1)
    private suspend fun many(m: Rec, list: List<Rec>): Int = queue.withPermit {
        var n = 0; halted = false; stoppable = true
        try {
            for (c in list) {
                if (halted) break
                if (here(m.id, c.str("url")!!) != null) continue
                step = "Descargando ${if (shown(m)) "«${c.str("name")}»" else "un capítulo"}"
                try { fetch(m, c); n++ } catch (e: CancellationException) { break } catch (e: Exception) { tell("«${if (shown(m)) c.str("name") else "Capítulo"}»: ${why(e)}"); Log.w("Lumbre", "Descarga", e); return@withPermit -1 }
            }
        } finally { step = null; stoppable = false }
        if (halted) { tell("Descarga cancelada"); return@withPermit -1 }; n
    }
    /** Los `n` siguientes sin leer de cada manga. */
    fun downloadNext(ids: List<String>, n: Int) { app.scope.launch {
        var got = 0; var bad = false
        for (id in ids) { val m = lista.live(id) ?: continue; val books = booksBy(id); val read = m.strs("read").toHashSet()
            val r = many(m, inOrder(m).filter { c -> c.str("url") !in read && books[c.str("url")]?.let { it.yes("done") || (it.num("progress") ?: 0.0) > .98 } != true }.take(n)); if (halted) return@launch; if (r > 0) got += r else if (r < 0) bad = true }
        if (got > 0 || !bad) tell(if (got > 0) "Descargados: ${newChapters(got)}" else "No faltaba ninguno por descargar")
    } }
    private fun newChapters(n: Int) = if (n == 1) "1 capítulo" else "$n capítulos"
    fun download(m: Rec, list: List<Rec>) { app.scope.launch { val n = many(m, list); if (n >= 0) tell(if (n > 0) "Capítulos descargados" else "Ya estaban descargados") } }

    /** AniList solo se consulta al abrir la app y al terminar un capítulo. */
    fun aniSync(wait: Long = 0) { if (!ani.ready || !online()) return; aniJob?.cancel(); aniJob = app.scope.launch { delay(wait); try { ani.sync() } catch (e: Exception) { if (e is AniList.Expired) tell(e.message!!) else Log.w("Lumbre", "AniList", e) } } }
    private var aniJob: Job? = null

    // ---- Imágenes de las fuentes ----

    private val images = File(app.cacheDir, "fuentes"); private val four = Semaphore(4)
    /** Portada o icono de una fuente. Las de la lista se guardan para verlas sin conexión; las demás, en la caché. */
    suspend fun image(ref: String, manga: String? = null): File? = withContext(Dispatchers.IO) {
        val key = manga?.let(::coverKey); val old = key?.let { db.cover(it) }; val now = coverKey(ref.substringBefore('?')).take(20)
        if (old != null) {
            // la de la fuente ha cambiado si apunta a otra imagen; lo que va tras «?» cambia solo en algunas webs
            val was = (db.local("ref:$key") as? JsonPrimitive)?.content; if (was == null) db.setLocal("ref:$key", j(now)); if (was == null || was == now || lista.live(manga)?.yes("lock") == true) return@withContext old
        }
        val f = File(images, coverKey(ref)); if (f.exists() && key == null) return@withContext f
        four.withPermit { try {
            val t = motor.file("image", JsonObject(mapOf("ref" to j(ref)))); val b = try { t.readBytes() } finally { t.delete() }; val small = thumb(b) ?: return@withPermit old
            if (key != null) { if (lista.live(manga)?.long("cov") != 0L) { resetCover(db, "mangas", manga) }; db.setCover(key, small); db.setLocal("ref:$key", j(now)); db.cover(key) } else { images.mkdirs(); f.writeBytes(small); f }
        } catch (e: CancellationException) { throw e } catch (e: Exception) { old } }
    }
    /** La caché de portadas ajenas no pasa de unos 30 MB. */
    fun tidy() { tidyPages(); val l = images.listFiles()?.sortedByDescending { it.lastModified() } ?: return; var n = 0L; for (f in l) { n += f.length(); if (n > 30L shl 20) f.delete() } }

    // ---- Categorías ocultas: solo se esconden, los datos no se cifran (app/js/manga/hide.js) ----

    val hasPin get() = prefs.of("manga")["pin"] is JsonObject
    private fun derive(pin: String, salt: String) = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(PBEKeySpec(pin.toCharArray(), salt.toByteArray(), 200000, 256)).encoded.hex()
    fun setPin(pin: String?) { val salt = UUID.randomUUID().toString(); prefs.save("manga", "pin" to (if (pin == null) JsonNull else JsonObject(mapOf("salt" to j(salt), "hash" to j(derive(pin, salt)))))); db.setLocal("pinReset", null) }
    fun open(pin: String?): Boolean {
        val p = prefs.of("manga")["pin"] as? JsonObject; if (p != null && derive(pin ?: "", p.str("salt") ?: "") != p.str("hash")) return false
        db.setLocal("pinReset", null); app.hiddenOpen = true; db.changed("mangas"); return true // quien sabe el PIN no lo ha olvidado
    }
    fun lock() { if (app.hiddenOpen) { app.hiddenOpen = false; db.changed("mangas") } }
    fun resetAt(): Long = JsonObject(mapOf("t" to (db.local("pinReset") ?: JsonNull))).long("t")
    /** La primera vez empieza la espera de un día; cuando se cumple, quita el PIN. Devuelve cuándo se podrá, o 0 si ya se ha quitado. */
    fun forgot(now: Long = System.currentTimeMillis()): Long { var at = resetAt(); if (at == 0L) { at = now + DAY; db.setLocal("pinReset", j(at)) }; if (now < at) return at; setPin(null); return 0 }

    // ---- Categorías ----

    fun cats(all: List<Rec> = db.summaries()) = catNames(prefs.of("manga").strs("cats"), all.map { it.strs("cats") })
    fun order(cats: List<String>) = prefs.save("manga", "cats" to j(cats.distinct()))
    fun hideCat(name: String, on: Boolean) { prefs.save("manga", "hidden" to j(hiddenCats().filter { it != name } + if (on) listOf(name) else emptyList())); db.changed("mangas") }
    fun setCat(id: String, name: String, on: Boolean) = db.batch { val m = lista.live(id); if (m != null && (name in m.strs("cats")) != on) db.put("mangas", m.with("cats" to j(m.strs("cats") - name + if (on) listOf(name) else emptyList()))) }
    /** Esconde mangas sin tener que preparar una categoría: van a la primera oculta, o a una nueva. Devuelve los que antes se veían. */
    fun hide(ids: List<String>): List<String> = db.batch {
        val l = ids.filter { id -> lista.live(id)?.let(::isHidden) == false }
        if (l.isNotEmpty()) { val cat = hiddenCats().firstOrNull() ?: "Ocultos".also { order(cats() + it); hideCat(it, true) }; for (id in l) setCat(id, cat, true) }; l
    }
    fun unhide(id: String) = db.batch { val h = hiddenCats(); for (n in lista.live(id)?.strs("cats").orEmpty()) if (n in h) setCat(id, n, false) }
    /** Lo mismo con series del dispositivo. La categoría se guarda en un manga de la lista: el suyo o, si no lo tiene, la propia serie. */
    fun hideSeries(l: List<Serie>): () -> Unit = db.batch {
        val new = followSeries(l).map { it.id }; val off = hide(l.map { s -> here.owner(s.url)?.id ?: mangaId(HERE, s.url) })
        ; { db.batch { off.forEach(::unhide); for (id in new) lista.live(id)?.let(::unfollow) } }
    }
    /** Pone en la lista series del dispositivo que no van ya con un manga. Devuelve las que no estaban. */
    fun followSeries(l: List<Serie>): List<Rec> = db.batch { l.filter { here.owner(it.url) == null && lista.live(mangaId(HERE, it.url)) == null }.map { s -> lista.follow(s.card().with("id" to j(mangaId(HERE, s.url)), "chapters" to s.details()["chapters"]!!)) } }
    /** Series del dispositivo que no se pueden enseñar ahora. */
    fun hiddenSeries(): Set<String> = db.summaries().filter { it.str("source") == HERE && !shown(it) }.mapNotNullTo(HashSet()) { it.str("url") } + here.pairs().filter { it.sure && !shown(it.manga) }.map { it.serie.url }
    /** Cambia el nombre de una categoría, o la quita si `to` es null. */
    fun renameCat(from: String, to: String?) = db.batch {
        order(cats().mapNotNull { if (it == from) to else it })
        if (from in hiddenCats()) { hideCat(from, false); if (to != null) hideCat(to, true) }
        for (s in db.summaries()) if (from in s.strs("cats")) lista.live(s.id)?.let { m -> db.put("mangas", m.with("cats" to j(m.strs("cats").mapNotNull { if (it == from) to else it }.distinct()))) }
    }
    fun put(id: String, vararg p: Pair<String, JsonElement>) = db.batch { lista.live(id)?.let { db.put("mangas", it.with(*p)) } }
    fun direct(b: Rec, d: String) = db.batch {
        val m = b.str("manga"); if (m == null) app.lib.update(b.id, "dir" to j(d)) else { put(m, "dir" to j(d)); for (x in db.booksOf(m)) app.lib.update(x.id, "dir" to j(d)) }
    }
    private companion object { val ON = setOf("mangaNotify", "mangaCloud", "mangaAhead") }
}
