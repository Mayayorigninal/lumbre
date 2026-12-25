package lumbre.app.datos

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.jsonObject
import lumbre.nucleo.*
import java.io.File
import java.net.URLDecoder
import java.net.URLEncoder

/**
 * Los datos en SQLite. Cada registro se guarda entero, en JSON, para sincronizar sin perder nada; `lista` lleva aparte solo lo que
 * enseñan las listas, y así pintar la biblioteca no obliga a leer miles de JSON (un manga con sus capítulos pasa de 100 KB).
 */
class Base(context: Context, name: String? = "lumbre.db", private val root: File = context.filesDir) :
    SQLiteOpenHelper(context, name, null, 2), Store {
    init { setWriteAheadLoggingEnabled(name != null) }

    override fun onCreate(d: SQLiteDatabase) {
        d.execSQL("CREATE TABLE rec(t TEXT NOT NULL, id TEXT NOT NULL, del INTEGER NOT NULL, json TEXT NOT NULL, PRIMARY KEY(t, id)) WITHOUT ROWID")
        d.execSQL("CREATE TABLE lista(id TEXT PRIMARY KEY, title TEXT, author TEXT, series TEXT, pos TEXT, format TEXT, folder TEXT, name TEXT, cols TEXT, manga TEXT, size INTEGER, opened INTEGER, added INTEGER, progress REAL, flags INTEGER, chapter TEXT) WITHOUT ROWID")
        d.execSQL("CREATE TABLE resumen(id TEXT PRIMARY KEY, json TEXT NOT NULL) WITHOUT ROWID")
        d.execSQL("CREATE TABLE local(k TEXT PRIMARY KEY, v TEXT NOT NULL) WITHOUT ROWID")
        d.execSQL("CREATE TABLE visto(path TEXT PRIMARY KEY, id TEXT, size INTEGER NOT NULL, time INTEGER NOT NULL) WITHOUT ROWID")
        d.execSQL("CREATE TABLE enlace(id TEXT PRIMARY KEY, path TEXT NOT NULL, size INTEGER NOT NULL) WITHOUT ROWID")
        onUpgrade(d, 1, 2)
    }
    override fun onUpgrade(d: SQLiteDatabase, from: Int, to: Int) {
        // cuánto se ha leído cada día; solo de este dispositivo. `manga`: el del capítulo, para sumarlos juntos aunque se borren
        if (from < 2) d.execSQL("CREATE TABLE diario(book TEXT NOT NULL, day INTEGER NOT NULL, manga TEXT, ms INTEGER NOT NULL, PRIMARY KEY(book, day)) WITHOUT ROWID")
    }

    private fun <T> query(sql: String, vararg a: String, f: (Cursor) -> T): List<T> = readableDatabase.rawQuery(sql, a).use { c -> ArrayList<T>(c.count).apply { while (c.moveToNext()) add(f(c)) } }
    // Un manga con miles de capítulos no cabe en la ventana de 2 MB de un Cursor: se lee a trozos
    private fun json(t: String, id: String, length: Int): Rec {
        val s = StringBuilder(length); var at = 1
        while (at <= length) { s.append(query("SELECT substr(json, $at, $PIECE) FROM rec WHERE t = ? AND id = ?", t, id) { it.getString(0) }.first()); at += PIECE }
        return JSON.parseToJsonElement(s.toString()).jsonObject
    }
    private fun read(where: String, vararg a: String): List<Rec> =
        query("SELECT t, id, length(json), CASE WHEN length(json) <= $PIECE THEN json END FROM rec WHERE $where", *a) { c ->
            if (c.isNull(3)) Triple(c.getString(0), c.getString(1), c.getInt(2)) else JSON.parseToJsonElement(c.getString(3)).jsonObject
        }.map { if (it is Triple<*, *, *>) json(it.first as String, it.second as String, it.third as Int) else @Suppress("UNCHECKED_CAST") (it as Rec) }

    override fun all(table: String) = read("t = ?", table)
    override fun live(table: String) = read("t = ? AND del = 0", table)
    override fun booksOf(manga: String) = query("SELECT id FROM lista WHERE manga = ?", manga) { it.getString(0) }.mapNotNull { get("books", it) }
    override fun get(table: String, id: String) = read("t = ? AND id = ?", table, id).firstOrNull()
    override fun putRaw(table: String, r: Rec) = batch {
        val w = writableDatabase
        w.insertWithOnConflict("rec", null, ContentValues().apply { put("t", table); put("id", r.id); put("del", if (r.deleted) 1 else 0); put("json", r.toString()) }, SQLiteDatabase.CONFLICT_REPLACE)
        if (table == "books") if (r.deleted) w.delete("lista", "id = ?", arrayOf(r.id)) else w.insertWithOnConflict("lista", null, ContentValues().apply {
            put("id", r.id)
            for (k in listOf("title", "author", "series", "format", "folder", "name", "manga", "chapter")) put(k, r.str(k))
            put("pos", r.str("seriesPos")); put("cols", r.strs("cols").joinToString("\n"))
            for (k in listOf("size", "opened", "added")) put(k, r.long(k))
            put("progress", r.num("progress") ?: 0.0)
            put("flags", FLAGS.withIndex().sumOf { (i, k) -> if (if (k == "doc") isPaper(r) else r.yes(k)) 1 shl i else 0 })
        }, SQLiteDatabase.CONFLICT_REPLACE)
        if (table == "mangas") if (r.deleted) w.delete("resumen", "id = ?", arrayOf(r.id)) else w.insertWithOnConflict("resumen", null, ContentValues().apply { put("id", r.id); put("json", summary(r).toString()) }, SQLiteDatabase.CONFLICT_REPLACE)
        if (!dirty()) setLocal("dirty", j(true))
        changed(table)
    }
    /** Rehace los resúmenes si los guardó una versión que llevaba otra cosa. Tarda: nunca en el hilo principal. */
    fun renew() {
        if ((local("resumen") as? kotlinx.serialization.json.JsonPrimitive)?.content == "$SUMMARY") return
        for (id in query("SELECT id FROM resumen") { it.getString(0) }) batch { get("mangas", id)?.let { r -> writableDatabase.update("resumen", ContentValues().apply { put("json", summary(r).toString()) }, "id = ?", arrayOf(id)) } }
        setLocal("resumen", j(SUMMARY)); changed("mangas")
    }

    // ---- Tiempo de lectura ----

    class Leido(val book: String, val day: Long, val manga: String?, val ms: Long)
    fun addTime(book: String, manga: String?, ms: Long, day: Long) = batch {
        writableDatabase.execSQL("INSERT OR IGNORE INTO diario(book, day, manga, ms) VALUES(?, ?, ?, 0)", arrayOf(book, day, manga)); writableDatabase.execSQL("UPDATE diario SET ms = ms + ? WHERE book = ? AND day = ?", arrayOf(ms, book, day))
    }
    /** El de otra app: se pone, no se suma, para que traer la misma copia dos veces no lo duplique. Va sin día. */
    fun setTime(manga: String, ms: Long) { writableDatabase.insertWithOnConflict("diario", null, ContentValues().apply { put("book", "mihon#$manga"); put("day", 0L); put("manga", manga); put("ms", ms) }, SQLiteDatabase.CONFLICT_REPLACE) }
    fun times(): List<Leido> = query("SELECT book, day, manga, ms FROM diario") { Leido(it.getString(0), it.getLong(1), it.getString(2), it.getLong(3)) }

    override fun summaries() = query("SELECT json FROM resumen") { JSON.parseToJsonElement(it.getString(0)).jsonObject }
    override fun dirty() = local("dirty") != null
    override fun clean() = setLocal("dirty", null)
    override fun <T> batch(f: () -> T): T {
        val w = writableDatabase; val outer = waiting.get() == null; if (outer) waiting.set(LinkedHashSet())
        try { w.beginTransaction(); try { return f().also { w.setTransactionSuccessful() } } finally { w.endTransaction() } }
        finally { if (outer) { val l = waiting.get().orEmpty(); waiting.remove(); l.forEach(::tell) } }
    }
    /** Lo cambiado en la operación que hace este hilo. Hasta que se guarda, los demás hilos leen lo de antes: avisar a medias dejaba en pantalla lo viejo. */
    private val waiting = ThreadLocal<LinkedHashSet<String>?>()

    override fun local(key: String): JsonElement? = query("SELECT v FROM local WHERE k = ?", key) { it.getString(0) }.firstOrNull()?.let(JSON::parseToJsonElement)
    override fun setLocal(key: String, v: JsonElement?) {
        if (v == null) writableDatabase.delete("local", "k = ?", arrayOf(key))
        else writableDatabase.insertWithOnConflict("local", null, ContentValues().apply { put("k", key); put("v", v.toString()) }, SQLiteDatabase.CONFLICT_REPLACE)
    }

    // ---- Archivos ----

    private fun dir(n: String) = File(root, n).apply { mkdirs() }
    private fun spot(n: String, id: String) = File(dir(n), safeName(id))
    private fun names(n: String) = dir(n).list().orEmpty()
    override fun fileIds() = names("libros").toHashSet().apply { addAll(query("SELECT id FROM enlace") { it.getString(0) }) }
    /** Null si no está o si el original cambió en su carpeta. */
    override fun file(id: String): File? = spot("libros", id).takeIf { it.exists() }
        ?: query("SELECT path, size FROM enlace WHERE id = ?", id) { File(it.getString(0)) to it.getLong(1) }.firstOrNull()?.let { (f, n) -> f.takeIf { it.length() == n } }
    fun link(id: String, f: File, size: Long = f.length()) { writableDatabase.insertWithOnConflict("enlace", null, ContentValues().apply { put("id", id); put("path", f.path); put("size", size) }, SQLiteDatabase.CONFLICT_REPLACE) }
    override fun temp(): File = File.createTempFile("lumbre", null, dir("temporal"))
    override fun adopt(id: String, tmp: File) { val to = spot("libros", id); if (!tmp.renameTo(to)) tmp.copyTo(to, true); changed("files") }
    /** El libro se lee desde `f`. La copia propia solo se quita tras comprobar que el original es idéntico. */
    fun relink(id: String, f: File) {
        val own = spot("libros", id)
        if (own.exists() && (own.length() != f.length() || f.sha256() != id)) return
        link(id, f); own.delete()
    }
    override fun dropFile(id: String) { spot("libros", id).delete(); writableDatabase.delete("enlace", "id = ?", arrayOf(id)); changed("files") }
    override fun coverIds() = names("portadas").toHashSet()
    override fun cover(id: String) = spot("portadas", id).takeIf { it.exists() }
    override fun setCover(id: String, bytes: ByteArray) = spot("portadas", id).writeBytes(bytes)
    override fun dropCover(id: String) { spot("portadas", id).delete() }
    override fun fonts() = dir("letras").listFiles().orEmpty().associateBy { URLDecoder.decode(it.name, "UTF-8") }
    override fun setFont(name: String, bytes: ByteArray) = File(dir("letras"), URLEncoder.encode(name, "UTF-8")).writeBytes(bytes)

    /** Archivos del dispositivo ya vistos: a qué libro corresponden, o null si se descartaron. */
    class Seen(val id: String?, val size: Long, val time: Long)
    fun seen(): Map<String, Seen> = query("SELECT path, id, size, time FROM visto") { it.getString(0) to Seen(it.getString(1), it.getLong(2), it.getLong(3)) }.toMap()
    fun remember(f: File, id: String?) = remember(f.path, id, f.length(), f.lastModified())
    fun remember(path: String, id: String?, size: Long, time: Long) { writableDatabase.insertWithOnConflict("visto", null, ContentValues().apply { put("path", path); put("id", id); put("size", size); put("time", time) }, SQLiteDatabase.CONFLICT_REPLACE) }
    /** Lo que ocupa cada archivo guardado por Lumbre; los que se leen desde su carpeta no cuentan. */
    fun ownSizes(): Map<String, Long> = dir("libros").listFiles().orEmpty().associate { it.name to it.length() }
    fun coversSize(): Long = dir("portadas").listFiles().orEmpty().sumOf { it.length() }
    /** Archivos del dispositivo de los que hay libro: dirección → id. */
    fun links(): Map<String, String> = query("SELECT path, id FROM enlace") { it.getString(0) to it.getString(1) }.toMap()
    fun linked(id: String): String? = query("SELECT path FROM enlace WHERE id = ?", id) { it.getString(0) }.firstOrNull()
    /** Tras mover, renombrar o borrar (to = null) un archivo o carpeta, actualiza lo que apuntaba allí. */
    fun relocate(from: String, to: String?) = batch {
        val w = writableDatabase
        for (t in listOf("visto", "enlace")) {
            val args = arrayOf(from, "$from/", "$from/")
            val where = "path = ? OR substr(path, 1, length(?)) = ?"
            if (to == null) w.delete(t, where, args) else w.execSQL("UPDATE OR REPLACE $t SET path = ? || substr(path, length(?) + 1) WHERE $where", arrayOf(to, from, *args))
        }
        changed("files")
    }

    // ---- Biblioteca ----

    /** Sube con cada cambio, para repintar. */
    val version = MutableStateFlow(0)
    fun changed(table: String) { if (table == "mangas") stamp.incrementAndGet(); val l = waiting.get(); if (l != null) l += table else tell(table) }
    private fun tell(table: String) { if (table == "mangas") stamp.incrementAndGet(); version.update { it + 1 }; if (table == "annotations") notes.update { it + 1 }; if (table == "mangas") mangas.update { it + 1 } }
    /** Para lo que se recuerda de los mangas: cambia también a mitad de una operación, y otra vez al guardarse. */
    val stamp = java.util.concurrent.atomic.AtomicInteger()
    val mangas = MutableStateFlow(0)
    /** Solo las citas: el lector guarda la posición a cada rato y no debe releerlas por eso. */
    val notes = MutableStateFlow(0)
    fun notesOf(book: String): List<Rec> = read("t = 'annotations' AND del = 0 AND instr(json, ?)", "\"$book\"").filter { it.str("book") == book }

    /** Todos los libros, con lo justo para listarlos: miles caben en un par de MB y así filtrar y ordenar es inmediato. */
    fun items(): List<Item> { val times = query("SELECT id, max(time) FROM visto WHERE id IS NOT NULL GROUP BY id") { it.getString(0) to it.getLong(1) }.toMap(); return query("SELECT id, title, author, series, pos, format, folder, name, cols, manga, size, opened, added, progress, flags, chapter FROM lista") { c ->
        fun s(i: Int) = c.getString(i).orEmpty()
        Item(s(0), s(1), s(2), s(3), s(4), s(5), s(6), s(7), s(8).split('\n').filter { it.isNotEmpty() }, c.getString(9), c.getLong(10), c.getLong(11), c.getLong(12), c.getFloat(13), c.getInt(14), c.getString(15), times[s(0)] ?: c.getLong(12))
    } }
    /** Mangas que se siguen: id → ¿está en una categoría oculta? */
    fun hiddenMangas(hidden: Set<String>): Map<String, Boolean> = summaries().associate { m -> m.id to m.strs("cats").any { it in hidden } }
    private companion object { const val PIECE = 400_000 }
}
private val FLAGS = listOf("fav", "todo", "done", "trash", "priv", "kid", "cloud", "doc", "online")

data class Item(val id: String, val title: String, val author: String, val series: String, val pos: String, val format: String, val folder: String, val name: String, val cols: List<String>, val manga: String?,
                val size: Long, val opened: Long, val added: Long, val progress: Float, private val flags: Int, val chapter: String? = null, /** Cuándo se descargó o cambió su archivo; si no se sabe, cuándo se añadió. */ val time: Long = added) {
    private fun on(i: Int) = flags shr i and 1 == 1
    val fav get() = on(0); val todo get() = on(1); val done get() = on(2); val trash get() = on(3); val priv get() = on(4); val kid get() = on(5); val cloud get() = on(6)
    /** Un papel y no un libro (nucleo/Fichas.kt). */ val doc get() = on(7)
    /** Capítulo que se lee de su web, sin archivo. */ val online get() = on(8)
    val search by lazy(LazyThreadSafetyMode.NONE) { Pajar("$title $author $series $name") }
}
private val MARKS = Regex("\\p{M}+")
/** Para buscar sin acentos ni mayúsculas. */
fun fold(s: String) = MARKS.replace(java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFD), "").lowercase()

/** «Capítulo 2» va antes que «Capítulo 10». */
val BY_NAME: Comparator<String> by lazy { (android.icu.text.Collator.getInstance(java.util.Locale.forLanguageTag("es")) as android.icu.text.RuleBasedCollator).apply { numericCollation = true; freeze() }.let { c -> Comparator { a, b -> c.compare(a, b) } } }
val SORTS: Map<String, Pair<String, Comparator<Item>>> = linkedMapOf(
    "opened" to ("Última lectura" to compareByDescending<Item> { it.opened }.thenByDescending { it.added }),
    "added" to ("Fecha de incorporación" to compareByDescending { it.added }),
    "time" to ("Fecha del archivo" to compareByDescending { it.time }),
    "title" to ("Título" to compareBy(BY_NAME) { it.title }),
    "author" to ("Autor" to compareBy<Item> { it.author.isEmpty() }.thenBy(BY_NAME) { it.author }.thenBy(BY_NAME) { it.title }),
    "format" to ("Formato" to compareBy<Item> { it.format }.thenBy(BY_NAME) { it.title }),
    "size" to ("Tamaño" to compareByDescending { it.size }),
)
