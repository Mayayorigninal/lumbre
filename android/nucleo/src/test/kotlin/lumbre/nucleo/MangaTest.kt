package lumbre.nucleo

import com.sun.net.httpserver.HttpServer
import kotlinx.serialization.json.*
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.InetSocketAddress
import java.util.zip.GZIPOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

private fun obj(s: String) = JSON.parseToJsonElement(s).jsonObject
private fun chapters(vararg n: Pair<String, Double>) = JsonArray(n.map { (u, x) -> JsonObject(mapOf("url" to j(u), "name" to j("Capítulo $x"), "number" to j(x), "date" to JsonNull)) })

class MangaTest {
    private class Web(var list: JsonArray) : Fuentes {
        override fun call(method: String, args: JsonObject): JsonElement = JsonObject(mapOf("title" to j("Uno"), "chapters" to list))
        override fun file(method: String, args: JsonObject): File = error("no se usa")
    }
    private fun start(web: Web): Pair<MemoryStore, Lista> { val s = MemoryStore(); s.put("mangas", obj("""{"id":"1:/m","source":"1","url":"/m","title":"Uno","cats":["Seinen"],"read":["/1"]}""").with("chapters" to chapters("/2" to 2.0, "/1" to 1.0))); return s to Lista(s, web) }

    @Test fun `capítulos nuevos`() {
        val web = Web(chapters("/3" to 3.0, "/2" to 2.0, "/1" to 1.0)); val (s, l) = start(web); val u = s.get("mangas", "1:/m")!!.long("u")
        val r = l.run(listOf("1:/m")); assertEquals(1, r.n); val m = s.get("mangas", "1:/m")!!
        assertEquals(listOf("/3"), m.objs("news").map { it.str("url") }); assertEquals(1, m.long("fresh")); assertEquals(listOf("Seinen"), m.strs("cats"))
        assertEquals(u, m.long("u")); assertTrue(m.long("cu") > 0) // lo de la fuente lleva su propia marca
        assertEquals(0, l.run(listOf("1:/m")).n); assertTrue(l.checks().getValue("1:/m") > 0)
        // lo encontrado aquí no se vuelve a contar como llegado de otro dispositivo
        assertEquals(emptyList(), l.arrived())
        web.list = JsonArray(emptyList()); assertEquals(1, l.run(listOf("1:/m")).bad); assertEquals(3, s.get("mangas", "1:/m")!!.objs("chapters").size)
    }
    @Test fun `la web repite capítulos`() {
        val (s, l) = start(Web(chapters("/3" to 3.0, "/3" to 3.0, "/2" to 2.0, "/1" to 1.0, "/1" to 1.0))); assertEquals(1, l.run(listOf("1:/m")).found.single().fresh.size); assertEquals(listOf("/3", "/2", "/1"), s.get("mangas", "1:/m")!!.objs("chapters").map { it.str("url") })
    }
    @Test fun `la web cambia las direcciones`() {
        val (s, l) = start(Web(chapters("/n3" to 3.0, "/n2" to 2.0, "/n1" to 1.0))); val r = l.run(listOf("1:/m"))
        assertEquals(listOf("/n3"), r.found.single().fresh.map { it.str("url") }); assertTrue("/n1" in s.get("mangas", "1:/m")!!.strs("read")); assertTrue("/n2" !in s.get("mangas", "1:/m")!!.strs("read"))
    }
    @Test fun `cambiar de fuente, resumen y ocultos`() {
        val (s, l) = start(Web(JsonArray(emptyList()))); s.put("prefs", obj("""{"id":"manga","value":{"hidden":["Seinen"]}}"""))
        s.put("books", obj("""{"id":"b","manga":"1:/m","chapter":"/2","progress":0.4}""")); val old = s.get("mangas", "1:/m")!!
        val m = l.migrate(old, obj("""{"source":"2","url":"/x","title":"Uno","sourceName":"Otra"}"""), JsonObject(mapOf("title" to j(""), "chapters" to chapters("/x2" to 2.0, "/x1" to 1.0))))
        assertEquals("2:/x", m.id); assertEquals("Uno", m.str("title")); assertEquals(listOf("/x1"), m.strs("read")); assertEquals(listOf("Seinen"), m.strs("cats")); assertTrue(s.get("mangas", "1:/m")!!.deleted)
        assertEquals("2:/x" to "/x2", s.get("books", "b")!!.let { it.str("manga") to it.str("chapter") })
        assertEquals("Un manga de tu lista" to "2 capítulos nuevos", newsLine("Secreto", listOf("a", "b"), true)); assertEquals("Uno" to "a", newsLine("Uno", listOf("a"), false))
        val now = System.currentTimeMillis(); val steady = JsonObject(mapOf("id" to j("z"), "chapters" to JsonArray((0..60).map { JsonObject(mapOf("url" to j("/$it"), "date" to j(now - it * 7 * DAY))) })))
        val a = forecast(steady, now); val b = forecast(summary(steady), now); assertEquals(7, b.every); assertEquals(a.next, b.next); assertTrue(summary(steady).toString().length < 2500)
    }

    @Test fun `cuantos quedan por leer`() {
        val s = MemoryStore(); s.put("mangas", JsonObject(mapOf("id" to j("m"), "read" to j(listOf("/1", "/ya-no-esta")), "chapters" to JsonArray((1..4).map { JsonObject(mapOf("url" to j("/$it"))) }))))
        val left = { summary(s.get("mangas", "m")!!).long("left") }; assertEquals(3, left()); readIn(s, "m", listOf("/2", "/1")); assertEquals(2, left()); readIn(s, "m", listOf("/2"), false); assertEquals(3, left()); readIn(s, "nada", listOf("/2"))
        assertEquals(listOf("/1", "/ya-no-esta"), s.get("mangas", "m")!!.strs("read"))
    }

    // ---- Copia de Mihon, escrita a mano con los números de campo de data/backup/models ----
    private class P { val o = ByteArrayOutputStream()
        fun raw(x: Long): P { var v = x; while (v and -128L != 0L) { o.write((v and 127 or 128).toInt()); v = v ushr 7 }; o.write(v.toInt()); return this }
        fun int(n: Int, v: Long) = raw((n shl 3).toLong()).raw(v)
        fun bytes(n: Int, b: ByteArray): P { raw((n shl 3 or 2).toLong()).raw(b.size.toLong()); o.write(b); return this }
        fun text(n: Int, s: String) = bytes(n, s.encodeToByteArray())
        fun float(n: Int, f: Float): P { raw((n shl 3 or 5).toLong()); val b = f.toRawBits(); for (i in 0..3) o.write(b shr (8 * i)); return this }
        fun sub(n: Int, p: P) = bytes(n, p.o.toByteArray()) }
    @Test fun `copia de Mihon`() {
        val ch = { u: String, f: Float, read: Long, order: Long -> P().text(1, u).text(2, "Cap $f").int(4, read).float(9, f).int(10, order).text(3, "Grupo") }
        val p = P().sub(1, P().int(1, -5).text(2, "/m").text(3, "Título ñ").text(7, "Acción").int(8, 2).int(17, 3).int(103, 4).sub(16, ch("/1", 10.1f, 1, 1)).sub(16, ch("/2", 11f, 0, 0)).sub(18, P().int(1, 2).int(100, 77).text(5, "Title")).sub(104, P().text(1, "/1").int(2, 5).int(3, 60000)).sub(104, P().text(1, "/2").int(3, 30000)))
            .sub(1, P().int(1, 9).text(2, "/h").text(3, "Historial").int(100, 0)).sub(2, P().text(1, "Leyendo").int(2, 3)).sub(101, P().text(1, "Fuente").int(2, -5)).sub(106, P().text(1, "https://ejemplo.test/repo").text(2, "Repo"))
        val z = ByteArrayOutputStream().also { o -> GZIPOutputStream(o).use { it.write(p.o.toByteArray()) } }.toByteArray()
        val d = readMihon(ByteArrayInputStream(z)); val m = d.mangas.single()
        assertEquals("-5:/m", m.id); assertEquals("Título ñ", m.str("title")); assertEquals("Terminado", m.str("status")); assertEquals("strip", m.str("dir")); assertEquals(listOf("Leyendo"), m.strs("cats")); assertEquals(77, m["track"]!!.jsonObject.long("id"))
        assertEquals(listOf("/2", "/1"), m.objs("chapters").map { it.str("url") }); assertEquals(10.1, m.objs("chapters")[1].num("number")); assertEquals(listOf("/1"), m.strs("read")); assertEquals(listOf("https://ejemplo.test/repo/index.min.json" to "Repo"), d.repos); assertEquals(mapOf("-5" to "Fuente"), d.sources); assertEquals(mapOf("-5:/m" to 90000L), d.times)
        val s = MemoryStore(); s.put("mangas", m.with("read" to j(listOf("/2")), "title" to j("Mío"))); val r = importMihon(s, d); assertEquals(listOf(0, 1, 1), listOf(r.added, r.merged, r.read)); assertEquals("Mío", s.get("mangas", m.id)!!.str("title")); assertEquals(setOf("/1", "/2"), s.get("mangas", m.id)!!.strs("read").toSet())
        assertFailsWith<Exception> { readMihon(ByteArrayInputStream("no es una copia".encodeToByteArray())) }
    }

    @Test fun `AniList en los dos sentidos`() {
        val there = HashMap(mapOf(7L to 5L)); val saves = ArrayList<String>(); val web = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        web.createContext("/") { x ->
            val q = obj(x.requestBody.readBytes().decodeToString()); val v = q["variables"]!!.jsonObject; val t = q.str("query")!!
            val ok = x.requestHeaders.getFirst("Authorization") == "Bearer bueno"
            val out = when { !ok -> """{"errors":[{"message":"Invalid token"}],"data":null}"""; "Viewer" in t -> """{"data":{"Viewer":{"id":1,"name":"Ana"}}}"""
                "Page" in t -> """{"data":{"Page":{"media":[{"id":8,"title":{"romaji":"Dós","english":null,"native":null},"synonyms":[],"chapters":3,"startDate":{"year":2020}}]}}}"""
                "Save" in t -> { there[v.long("m")] = v.long("p"); saves += "${v.long("m")}:${v.long("p")}:${v.str("s")}"; """{"data":{"SaveMediaListEntry":{"progress":${v.long("p")},"media":{"chapters":3}}}}""" }
                else -> """{"data":{"MediaListCollection":{"lists":[{"entries":[${there.entries.joinToString(",") { """{"mediaId":${it.key},"progress":${it.value},"status":"CURRENT"}""" }}]}]}}}""" }.encodeToByteArray()
            x.sendResponseHeaders(200, out.size.toLong()); x.responseBody.use { it.write(out) }
        }
        web.start()
        try {
            val s = MemoryStore(); val a = AniList(s, "http://127.0.0.1:${web.address.port}/", 0); assertFailsWith<AniList.Expired> { a.connect("1", "malo") }; assertEquals("Ana", a.connect("1", " bueno "))
            s.put("mangas", obj("""{"id":"a","title":"Uno","track":{"id":7,"title":"Uno","sent":0,"seen":0},"read":["/1"]}""").with("chapters" to chapters("/6" to 6.0, "/5" to 5.0, "/1" to 1.0)))
            s.put("mangas", obj("""{"id":"b","title":"Dos","read":["/3"]}""").with("chapters" to chapters("/3" to 3.5)))
            assertEquals(emptyList(), a.linkAll()); a.sync()
            assertEquals(setOf("/1", "/5"), s.get("mangas", "a")!!.strs("read").toSet()); assertEquals(listOf("8:3:CURRENT", "8:3:COMPLETED"), saves)
            there[8] = 1; a.sync(); assertEquals(2, saves.size) // no se vuelve a subir lo que alguien rebajó allí
            s.setLocal("anilist", s.local("anilist")!!.jsonObject.with("token" to j("caduco"))); assertFailsWith<AniList.Expired> { a.sync() }; assertTrue(!a.ready)
        } finally { web.stop(0) }
    }

    /** Una nube en una carpeta. */
    private class Disk(val dir: File, var cut: Boolean = false) : Driver {
        override fun init() { for (d in listOf("state", "books", "covers")) File(dir, d).mkdirs() }
        override fun list(dir: String) = File(this.dir, dir).listFiles()!!.map { Remote(it.name, "${it.lastModified()}-${it.length()}", it.length()) }
        override fun get(path: String) = File(dir, path).readBytes()
        override fun download(path: String, to: File) { File(dir, path).copyTo(to, true) }
        override fun put(path: String, body: ByteArray) { File(dir, path).writeBytes(if (cut) body.copyOf(body.size / 2) else body) }
        override fun upload(path: String, from: File) = put(path, from.readBytes())
        override fun del(path: String) { File(dir, path).delete() }
    }
    @Test fun `mover libros sin perder ninguno`() {
        val s = MemoryStore(); val d = Disk(s.temp().let { it.delete(); it.mkdirs(); it }); val f = s.temp().apply { writeText("contenido del libro") }; val id = f.sha256(); s.adopt(id, f)
        val b = s.put("books", JsonObject(mapOf("id" to j(id), "title" to j("Uno"), "format" to j("txt"), "size" to j(f.length()))))
        d.cut = true; assertEquals(1, transfer(s, d, Mover.MOVE, listOf(b)).size); assertTrue(s.file(id) != null, "con la subida cortada se conserva el de aquí")
        d.cut = false; assertEquals(emptyList(), transfer(s, d, Mover.MOVE, listOf(b))); assertNull(s.file(id)); assertEquals(setOf(id), remoteBooks(s).keys)
        assertEquals(emptyList(), transfer(s, d, Mover.ONLY, listOf(b))); assertTrue(s.file(id) != null); assertEquals(emptyMap(), remoteBooks(s)); assertEquals(false, s.get("books", id)!!.yes("cloud"))
    }
    @Test fun `carátulas propias entre dispositivos`() {
        val a = MemoryStore(); val b = MemoryStore(); val d = Disk(a.temp().let { it.delete(); it.mkdirs(); it }); val key = coverKey("1:/m")
        fun text(s: MemoryStore, k: String) = s.cover(k)?.readText()
        fun all() { sync(a, d); sync(b, d); sync(a, d) }
        a.put("books", obj("""{"id":"l","title":"Uno","format":"txt","hasCover":true}""")); a.setCover("l", "original".toByteArray()); a.put("mangas", obj("""{"id":"1:/m","title":"Luna"}""")); a.setCover(key, "fuente".toByteArray()); all()
        assertEquals("original", text(b, "l")); b.setCover(key, "fuente b".toByteArray())
        setOwnCover(a, "books", "l", "mía".toByteArray()); setOwnCover(a, "mangas", "1:/m", "luna mía".toByteArray()); all()
        assertEquals("mía" to "luna mía", text(b, "l") to text(b, key)); assertEquals(1, File(d.dir, "covers").list()!!.count { it.startsWith("l~") }); assertEquals("original", File(d.dir, "covers/l.jpg").readText(), "las versiones viejas siguen viendo la suya")
        Thread.sleep(3); setOwnCover(b, "books", "l", "otra".toByteArray()); all(); assertEquals("otra", text(a, "l")); assertEquals(1, File(d.dir, "covers").list()!!.count { it.startsWith("l~") })
        assertTrue(resetCover(a, "books", "l")); assertTrue(resetCover(a, "mangas", "1:/m")); all(); assertEquals("original" to "original", text(a, "l") to text(b, "l")); assertEquals("fuente" to "fuente b", text(a, key) to text(b, key)); assertTrue(File(d.dir, "covers").list()!!.none { "~" in it })
        setOwnCover(a, "books", "l", "x".toByteArray()); all(); a.tombstone("books", "l"); all(); assertNull(b.cover("l")); assertTrue(File(d.dir, "covers").list()!!.none { it.startsWith("l") })
    }
    @Test fun `símbolos y fotos de colecciones entre dispositivos y en las copias`() {
        val a = MemoryStore(); val b = MemoryStore(); val d = Disk(a.temp().let { it.delete(); it.mkdirs(); it }); val key = markKey(markId("cols", "Ñu/ñu: 1")); val name = "Ñu/ñu: 1"
        fun all() { sync(a, d); sync(b, d); sync(a, d) }
        fun mark(s: MemoryStore, n: String = name) = marksOf(s)[markId("cols", n)]
        fun photos() = File(d.dir, "covers").list()!!.toList()
        setMark(a, "cols", name, "atom", null); all(); assertEquals("atom", mark(b)!!.str("icon")); assertNull(b.cover(key))
        Thread.sleep(3); setMarkPhoto(b, "cols", name, "foto".toByteArray()); all(); assertEquals("foto", a.cover(key)!!.readText()); assertNull(mark(a)!!.str("icon")); assertEquals(1, photos().size)
        // en una copia, a un dispositivo vacío y sin nube
        val zip = a.temp(); exportBackup(a, zip.outputStream(), false); val c = MemoryStore(); importBackup(c, zip); assertEquals("foto", c.cover(key)!!.readText()); dropMark(c, "cols", name); assertNull(c.cover(key))
        // al cambiar de nombre va con él; si el nuevo ya tenía, se queda el suyo
        Thread.sleep(3); assertTrue(moveMark(a, "cols", name, "Otra")); all(); assertNull(mark(b)); assertNull(b.cover(key)); assertEquals("foto", b.cover(markKey(markId("cols", "Otra")))!!.readText()); assertEquals(1, photos().size)
        setMark(a, "cols", "Tercera", "book-open", "#3f6373"); assertEquals(false, moveMark(a, "cols", "Tercera", "Otra")); assertEquals(false, moveMark(a, "cols", "Nada", "Más"))
        // volver a un símbolo borra la foto de todas partes
        Thread.sleep(3); setMark(b, "cols", "Otra", "leaf", null); all(); assertEquals("leaf", mark(a, "Otra")!!.str("icon")); assertNull(a.cover(markKey(markId("cols", "Otra")))); assertEquals(0, photos().size)
    }
    @Test fun `un manga seguido conserva su titulo`() {
        val d = obj("""{"title":"Otro nombre"}""").with("chapters" to chapters("/1" to 1.0)); val m = obj("""{"id":"1:/m","title":"Uno"}""")
        assertEquals("Uno", refreshed(m, m, d).manga.str("title")); assertEquals("Otro nombre", refreshed(m, null, d).manga.str("title")); assertEquals("Otro nombre", refreshed(m, m.with("title" to j("")), d).manga.str("title"))
    }
}
