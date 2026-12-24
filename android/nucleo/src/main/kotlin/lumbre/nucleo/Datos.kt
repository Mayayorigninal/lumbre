package lumbre.nucleo

import kotlinx.serialization.json.*
import java.io.File
import java.security.MessageDigest

/** Un registro tal como viaja al PC. Se conserva entero: lo que esta versión no conozca no se pierde al sincronizar. */
typealias Rec = JsonObject

val JSON = Json { ignoreUnknownKeys = true; explicitNulls = true }

/** Tablas que viajan en la sincronización y en las copias (igual que SYNCED en app/js/db.js). */
val SYNCED = listOf("books", "annotations", "words", "prefs", "mangas")

fun JsonObject.str(k: String): String? = (this[k] as? JsonPrimitive)?.contentOrNull
fun JsonObject.num(k: String): Double? = (this[k] as? JsonPrimitive)?.takeIf { !it.isString }?.doubleOrNull
fun JsonObject.long(k: String): Long = num(k)?.toLong() ?: 0L
/** Como `!!x` en JavaScript, para los valores que guarda Lumbre. */
fun JsonObject.yes(k: String): Boolean = when (val v = this[k]) {
    null, JsonNull -> false
    is JsonPrimitive -> if (v.isString) v.content.isNotEmpty() else v.booleanOrNull ?: ((v.doubleOrNull ?: 0.0) != 0.0)
    else -> true
}
fun JsonObject.objs(k: String): List<JsonObject> = (this[k] as? JsonArray)?.mapNotNull { it as? JsonObject } ?: emptyList()
fun JsonObject.strs(k: String): List<String> = (this[k] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull } ?: emptyList()
fun JsonObject.with(vararg p: Pair<String, JsonElement>): JsonObject = JsonObject(LinkedHashMap(this).apply { p.forEach { (k, v) -> put(k, v) } })
fun JsonObject.without(vararg k: String): JsonObject = JsonObject(filterKeys { it !in k })
val Rec.id: String get() = str("id") ?: ""
val Rec.deleted: Boolean get() = yes("del")
fun j(v: String?): JsonElement = JsonPrimitive(v)
fun j(v: Number): JsonElement = JsonPrimitive(v)
fun j(v: Boolean): JsonElement = JsonPrimitive(v)
fun j(v: Iterable<String>): JsonElement = JsonArray(v.map(::JsonPrimitive))

fun ByteArray.hex(): String = joinToString("") { "%02x".format(it) }
/** Un id como nombre de archivo. Vienen también de copias y de la nube: uno trucado («../databases/lumbre.db») no puede salir de su carpeta. */
fun safeName(id: String) = if (id.isEmpty() || id == "." || id == ".." || id.any { it == '/' || it == '\\' || it == '\u0000' }) "_" + java.util.UUID.nameUUIDFromBytes(id.encodeToByteArray()) else id

fun File.sha256(): String {
    val d = MessageDigest.getInstance("SHA-256"); val buf = ByteArray(1 shl 16)
    inputStream().use { i -> while (true) { val n = i.read(buf); if (n < 0) break; d.update(buf, 0, n) } }
    return d.digest().hex()
}

/** Dónde se guardan los datos en este dispositivo. En Android, SQLite y archivos; en las pruebas, memoria. */
interface Store {
    fun all(table: String): List<Rec>
    fun get(table: String, id: String): Rec?
    /** Guarda tal cual, sin tocar la marca de tiempo. */
    fun putRaw(table: String, r: Rec)
    fun <T> batch(f: () -> T): T = f()
    /** Ajustes propios de este dispositivo; no se sincronizan. */
    fun local(key: String): JsonElement?
    fun setLocal(key: String, v: JsonElement?)
    /** Contenido de los libros: copiado dentro de la app o enlazado a la carpeta donde está. */
    fun fileIds(): Set<String>
    fun file(id: String): File?
    fun temp(): File
    /** Se queda con un temporal ya comprobado. */
    fun adopt(id: String, tmp: File)
    fun dropFile(id: String)
    fun coverIds(): Set<String>
    fun cover(id: String): File?
    fun setCover(id: String, bytes: ByteArray)
    fun dropCover(id: String)
    fun fonts(): Map<String, File>
    fun setFont(name: String, bytes: ByteArray)

    fun live(table: String) = all(table).filter { !it.deleted }
    /** Lo justo de cada manga para listarlo (ver `summary`). */
    fun summaries(): List<Rec> = live("mangas").map(::summary)
    /** ¿Hay cambios sin publicar? Evita preparar y comparar todo el estado al sincronizar. */
    fun dirty(): Boolean = true
    fun clean() {}
    /** Capítulos descargados de un manga. */
    fun booksOf(manga: String) = live("books").filter { it.str("manga") == manga }
    /** Guarda un cambio del usuario y marca cuándo. */
    fun put(table: String, r: Rec, now: Long = System.currentTimeMillis()): Rec = r.with("u" to j(now)).also { putRaw(table, it) }
    /** Borrado que llega a los demás dispositivos. */
    fun tombstone(table: String, id: String, now: Long = System.currentTimeMillis()) = putRaw(table, JsonObject(mapOf("id" to j(id), "u" to j(now), "del" to j(true))))
}
