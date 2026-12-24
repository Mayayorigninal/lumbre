package lumbre.nucleo

import kotlinx.serialization.json.*
import java.io.File
import java.nio.file.Files
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** Datos en memoria, con los archivos en una carpeta temporal. */
class MemoryStore : Store {
    private val t = SYNCED.associateWith { LinkedHashMap<String, Rec>() }
    private val locals = HashMap<String, JsonElement>()
    private val root = Files.createTempDirectory("lumbre").toFile()
    private fun dir(n: String) = File(root, n).apply { mkdirs() }
    override fun all(table: String) = t.getValue(table).values.toList()
    override fun get(table: String, id: String) = t.getValue(table)[id]
    override fun putRaw(table: String, r: Rec) { t.getValue(table)[r.id] = r }
    override fun local(key: String) = locals[key]
    override fun setLocal(key: String, v: JsonElement?) { if (v == null) locals.remove(key) else locals[key] = v }
    override fun fileIds() = dir("books").list()!!.toSet()
    override fun file(id: String) = File(dir("books"), id).takeIf { it.exists() }
    override fun temp(): File = File.createTempFile("tmp", null, dir("tmp"))
    override fun adopt(id: String, tmp: File) { tmp.copyTo(File(dir("books"), id), true) }
    override fun dropFile(id: String) { File(dir("books"), id).delete() }
    override fun coverIds() = dir("covers").list()!!.toSet()
    override fun cover(id: String) = File(dir("covers"), id).takeIf { it.exists() }
    override fun setCover(id: String, bytes: ByteArray) = File(dir("covers"), id).writeBytes(bytes)
    override fun dropCover(id: String) { File(dir("covers"), id).delete() }
    override fun fonts() = dir("fonts").listFiles()!!.associateBy { it.name }
    override fun setFont(name: String, bytes: ByteArray) = File(dir("fonts"), name).writeBytes(bytes)
}

class NucleoTest {
    private val cases by lazy { JSON.parseToJsonElement(File(System.getProperty("paridad")).readText()).jsonObject }
    private val now by lazy { cases.long("now") }
    private val zone = ZoneId.systemDefault()
    /** 5 y 5.0 son el mismo número en JavaScript. */
    private fun same(x: JsonElement?): Any? = when (x) {
        null, JsonNull -> null
        is JsonObject -> x.mapValues { same(it.value) }
        is JsonArray -> x.map(::same)
        is JsonPrimitive -> if (x.isString) x.content else x.booleanOrNull ?: x.double
    }

    @Test fun `mezcla igual que el PC`() {
        val list = cases.objs("merge"); assertEquals(600, list.size)
        for ((i, c) in list.withIndex()) assertEquals(same(c["out"]), same(merge(c.str("t")!!, c["a"] as? JsonObject, c["b"]!!.jsonObject)), "caso $i: $c")
    }
    @Test fun `sin cambios devuelve el mismo registro`() {
        val a = JsonObject(mapOf("id" to j("x"), "u" to j(5), "pu" to j(3)))
        assertSame(a, merge("books", a, a.with("u" to j(4), "pu" to j(2))))
    }
    @Test fun `novedades iguales que las del PC`() {
        val list = cases.objs("news"); assertTrue(list.any { it["out"]!!.jsonObject.objs("items").size > 2 })
        for ((i, c) in list.withIndex()) {
            val state = c["state"]!!.jsonObject.let { s -> mapOf("prefs" to s.objs("prefs"), "mangas" to s.objs("mangas")) }
            assertEquals(same(c["out"]), same(JSON.parseToJsonElement(newsFile(state, now))), "caso $i")
        }
    }
    @Test fun `prevision igual que la del PC`() {
        val list = cases.objs("forecast"); assertTrue(list.count { it["f"]!!.jsonObject.long("every") > 0 } > 150)
        for ((i, c) in list.withIndex()) {
            val f = forecast(c["m"]!!.jsonObject, now, zone); val e = c["f"]!!.jsonObject
            assertEquals(listOf(e.num("last")?.toLong(), e.yes("ended"), e.long("every").toInt(), e.num("average"), e.long("late").toInt(), e.yes("paused"), e.num("next")?.toLong()), listOf(f.last, f.ended, f.every, f.average, f.late, f.paused, f.next), "caso $i: ${c["m"]}")
            assertEquals(c.yes("due") to c.yes("daily"), due(f, c.long("checked"), now, false, zone) to due(f, c.long("checked"), now, true, zone), "caso $i")
            assertEquals(c.str("text"), describe(f, now, zone), "caso $i")
        }
    }
    @Test fun `empareja capitulos igual que el PC`() {
        for ((i, c) in cases.objs("match").withIndex()) {
            val old = c["old"]!!.jsonObject; val m = match(old, c.objs("to"), c.objs("books"))
            assertEquals(c.strs("read").toSet(), m.read.toSet(), "caso $i: $c")
            assertEquals(listOf(c.long("kept").toInt(), c.long("total").toInt()), listOf(m.kept, m.total), "caso $i")
            assertEquals(c["urls"]!!.jsonArray.map { it.jsonPrimitive.contentOrNull }, old.objs("chapters").map { m.urlOf(it.str("url")!!) }, "caso $i")
        }
    }

    /** Los libros de tools/make_samples.py. */
    @Test fun `reconoce y lee los libros de muestra`() {
        val dir = File(System.getProperty("muestras")); val of = { n: String -> File(dir, n).let { f -> val fmt = detect(f)!!; fmt to readMeta(f, f.name, fmt) } }
        for ((n, title) in mapOf("quijote.epub" to "Don Quijote EPUB", "quijote.fb2" to "Quijote FB2", "quijote.fb2.zip" to "Quijote FB2", "quijote.docx" to "Quijote DOCX", "quijote.odt" to "Quijote ODT", "quijote.rtf" to "Quijote RTF", "quijote.mobi" to "Quijote MOBI", "quijote.html" to "Quijote HTML")) {
            val (_, m) = of(n); assertEquals(title, m.title, n); assertTrue("Cervantes" in m.author, "$n: ${m.author}")
        }
        val (f, m) = of("Cervantes - Quijote TXT.txt"); assertEquals(listOf("txt", "Cervantes", "Quijote TXT"), listOf(f, m.author, m.title))
        assertEquals(listOf("pdf", "cbz", "cbr", "cb7", "cbt", "md", "fbz"), listOf("quijote.pdf", "comic.cbz", "comic.cbr", "comic.cb7", "comic.cbt", "quijote.md", "quijote.fb2.zip").map { detect(File(dir, it)) })
        for (n in listOf("quijote.epub", "comic.cbz")) assertTrue(of(n).second.cover!!.size > 100, n)
        // la extensión no engaña y lo desconocido se rechaza
        val s = MemoryStore(); assertEquals("epub", detect(File(dir, "quijote.epub").copyTo(File(s.temp().path + ".cosa")))); assertNull(detect(s.temp().apply { writeText("nada") }, "x.exe"))
        val broken = s.temp().apply { writeBytes(File(dir, "quijote.epub").readBytes().copyOf(900)) }; assertEquals("roto", readMeta(broken, "roto.epub", "epub").title)
    }

    private fun add(s: Store, text: String, vararg extra: Pair<String, JsonElement>): Rec {
        val f = s.temp().apply { writeText(text) }; val id = f.sha256()
        s.adopt(id, f); s.setCover(id, "portada $text".encodeToByteArray())
        return s.put("books", JsonObject(mapOf("id" to j(id), "title" to j("Señor $text"), "format" to j("txt"), "size" to j(f.length())) + extra))
    }
    @Test fun `copia de ida y vuelta`() {
        val a = MemoryStore(); val b = MemoryStore(); val book = add(a, "uno")
        a.setFont("Mi letra ñ+", byteArrayOf(1, 2)); a.put("words", JsonObject(mapOf("id" to j("w"), "word" to j("ñu"))))
        val zip = a.temp(); assertEquals(emptyList(), exportBackup(a, zip.outputStream(), true))
        val r = importBackup(b, zip); assertEquals(1 to 1, r.books to r.files)
        assertEquals(a.get("books", book.id), b.get("books", book.id)); assertEquals("uno", b.file(book.id)!!.readText())
        assertEquals("portada uno", b.cover(book.id)!!.readText()); assertEquals(setOf("Mi letra ñ+"), b.fonts().keys); assertEquals("ñu", b.get("words", "w")!!.str("word"))
        assertFailsWith<Exception> { importBackup(b, b.temp().apply { writeText("no") }) }
    }
    /** Dos dispositivos contra el WebDAV de tools/dev.py. */
    @Test fun `sincroniza por WebDAV`() {
        val url = System.getProperty("dav").ifEmpty { return println("sin DAV: no se prueba la nube") } + "/nativa-${System.nanoTime()}"
        // la carpeta de encima debe existir en un WebDAV
        okhttp3.Request.Builder().url("$url/").header("Authorization", okhttp3.Credentials.basic("prueba", "prueba")).method("MKCOL", null).build().let { HTTP.newCall(it).execute().close() }
        val a = MemoryStore(); val b = MemoryStore(); val dav = { WebDav(url, "prueba", "prueba") }
        val one = add(a, "uno", "cloud" to j(true)); val two = add(a, "dos")
        assertEquals(emptyList(), sync(a, dav()).errors)
        assertEquals(setOf(one.id), remoteBooks(a).keys)
        val r = sync(b, dav(), SyncOptions(allBooks = true)); assertEquals(emptyList(), r.errors)
        assertEquals("uno", b.file(one.id)!!.readText()); assertNull(b.file(two.id)); assertEquals("portada dos", b.cover(two.id)!!.readText())
        // uno lee y el otro cambia el título: no se pisan
        val t = System.currentTimeMillis() + 1000
        a.putRaw("books", a.get("books", one.id)!!.with("progress" to j(0.5), "pu" to j(t))); b.put("books", b.get("books", one.id)!!.with("title" to j("Otro")), t)
        sync(a, dav()); sync(b, dav()); sync(a, dav())
        for (s in listOf(a, b)) s.get("books", one.id)!!.let { assertEquals("Otro" to 0.5, it.str("title") to it.num("progress")) }
        b.tombstone("books", one.id, t + 5); sync(b, dav()); sync(a, dav())
        assertNull(a.file(one.id)); assertTrue(a.get("books", one.id)!!.deleted); assertEquals(emptyMap(), remoteBooks(b))
        assertEquals(sync(a, dav()).changed, emptySet())
        assertFailsWith<Denied> { WebDav(url, "prueba", "mal").init() }
    }

    @Test fun `el diccionario StarDict encuentra palabras y sinonimos`() {
        val d = java.nio.file.Files.createTempDirectory("dic").toFile(); val texts = listOf("casa" to "Edificio para <b>habitar</b>.<br>Hogar", "perro" to "Mamífero &amp; amigo", "Ñu" to "Antílope")
        val dict = java.io.ByteArrayOutputStream(); val idx = java.io.ByteArrayOutputStream(); val o = java.io.DataOutputStream(idx)
        for ((w, t) in texts) { val b = t.toByteArray(); o.write(w.toByteArray()); o.write(0); o.writeInt(dict.size()); o.writeInt(b.size); dict.write(b) }
        val f = { n: String, b: ByteArray -> n to java.io.File(d, n).apply { writeBytes(b) } }; val z = java.io.ByteArrayOutputStream().also { x -> java.util.zip.GZIPOutputStream(x).use { it.write(dict.toByteArray()) } }.toByteArray()
        val files = mapOf(java.io.File(d, "x.ifo").apply { writeText("StarDict's dict ifo file\nbookname=Prueba\nsametypesequence=h\n") }.let { "x.ifo" to it }, f("x.idx", idx.toByteArray()), f("x.dict.dz", z), f("x.syn", "can".toByteArray() + byteArrayOf(0, 0, 0, 0, 1)))
        assertEquals("Prueba", StarDict.install(files) { java.io.File(d, "puesto") }); val s = StarDict(java.io.File(d, "puesto"))
        assertEquals(listOf("Edificio para habitar.\nHogar"), s.lookup("Casa")); assertEquals(listOf("Mamífero & amigo"), s.lookup("can")); assertEquals(listOf("Antílope"), s.lookup("ñu")); assertEquals(emptyList<String>(), s.lookup("cas"))
        assertTrue(runCatching { StarDict.install(files - "x.idx") { java.io.File(d, "otro") } }.isFailure)
    }
    @Test fun `el Wikcionario se queda con lo que define`() {
        val t = "== Español ==\n=== Etimología ===\nDel latín\n=== Sustantivo ===\n1\nEdificio.\nEjemplo:\n==== Traducciones ====\nhouse\n=== Verbo ===\n== Inglés ==\notra"
        assertEquals(listOf(Line("Sustantivo", true), Line("Edificio.")), trimEntry(t, "es"))
    }
    @Test fun `la pagina 2 va antes que la 10`() = assertEquals(listOf("a/2.jpg", "a/010.jpg", "B/1.jpg"), listOf("B/1.jpg", "a/010.jpg", "a/2.jpg").sortedWith(NATURAL))
}
