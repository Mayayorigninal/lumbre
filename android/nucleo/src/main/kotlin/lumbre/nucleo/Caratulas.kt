package lumbre.nucleo

import kotlinx.serialization.json.*

// Carátulas elegidas a mano. `cov` en el libro o el manga: cuándo se puso la que lleva; sin él o con 0, la original. En la nube viajan como
// covers/<clave>~<cov>.jpg, así las versiones que no conocen esto siguen con <clave>.jpg, que es siempre la original.

/** La clave de una carátula: el id de un libro, `coverKey` de un manga o `markKey` de una colección, serie o autor. */
fun coverOf(table: String, r: Rec) = if (table == "mangas") coverKey(r.id) else if (table == "prefs") markKey(r.id) else r.id
private fun orig(key: String) = "$key.orig"
private fun have(s: Store, key: String): Long = (s.local("cov:$key") as? JsonPrimitive)?.longOrNull ?: 0
private fun wear(s: Store, key: String, bytes: ByteArray, at: Long) { if (have(s, key) == 0L) s.cover(key)?.let { s.setCover(orig(key), it.readBytes()) }; s.setCover(key, bytes); s.setLocal("cov:$key", j(at)) }
/** Vuelve a la original que se guardó. Devuelve si la había; si no, la carátula queda por buscar. */
private fun undress(s: Store, key: String): Boolean { if (have(s, key) == 0L) return s.cover(key) != null; val o = s.cover(orig(key)); if (o != null) { s.setCover(key, o.readBytes()); s.dropCover(orig(key)) } else s.dropCover(key); s.setLocal("cov:$key", null); return o != null }

/** Guarda cómo está una carátula para poder volver a ponerla. */
internal fun holdCover(s: Store, key: String): () -> Unit { val now = s.cover(key)?.readBytes(); val first = s.cover(orig(key))?.readBytes(); val at = s.local("cov:$key")
    return { loseCover(s, key); now?.let { s.setCover(key, it) }; first?.let { s.setCover(orig(key), it) }; s.setLocal("cov:$key", at) } }
internal fun loseCover(s: Store, key: String) { s.dropCover(key); s.dropCover(orig(key)); s.setLocal("cov:$key", null) }

fun setOwnCover(s: Store, table: String, id: String, bytes: ByteArray, now: Long = System.currentTimeMillis()) = s.batch {
    val r = s.get(table, id)?.takeIf { !it.deleted } ?: return@batch; wear(s, coverOf(table, r), bytes, now)
    s.put(table, if (table == "books") r.with("cov" to j(now), "hasCover" to j(true)) else r.with("cov" to j(now)), now)
}
fun resetCover(s: Store, table: String, id: String): Boolean = s.batch {
    val r = s.get(table, id)?.takeIf { !it.deleted } ?: return@batch false; val had = undress(s, coverOf(table, r)); if (r.long("cov") != 0L) s.put(table, r.with("cov" to j(0))); had
}
/** Pone de acuerdo una carátula propia con la nube. Devuelve si cambió la de aquí. `files`: lo que hay en covers/. */
fun syncCover(s: Store, d: Driver, table: String, r: Rec, files: Set<String>): Boolean {
    val key = coverOf(table, r); val want = r.long("cov"); val name = "$key~$want.jpg"; var changed = false; val mine = have(s, key)
    if (want != mine) { if (want == 0L) { undress(s, key); changed = true } else if (name in files) { wear(s, key, d.get("covers/$name"), want); changed = true } }
    else if (want > 0 && name !in files) s.cover(key)?.let { d.upload("covers/$name", it) }
    // las de antes sobran cuando la buena ya está arriba
    if (want == 0L || have(s, key) == want) for (x in files) if (x.startsWith("$key~") && x != name) d.del("covers/$x")
    return changed
}

// ---- Colecciones, series y autores ----
// Lo que los representa es un registro de `prefs` con id «mark:<cols|series|authors>:<nombre>»: `icon` (clave de app/js/symbols.js), `color` y
// `cov` (foto propia, como la de un libro). Sin registro, el dibujo sale de sus libros o de su nombre. Las versiones que no lo conocen lo conservan.

const val MARK = "mark:"
fun markId(kind: String, name: String) = "$MARK$kind:$name"
fun markKey(id: String) = "mark-" + java.security.MessageDigest.getInstance("SHA-256").digest(id.toByteArray()).hex().take(40)
fun marksOf(s: Store): Map<String, Rec> = s.live("prefs").filter { it.id.startsWith(MARK) }.associateBy { it.id }
/** Un símbolo, un color o los dos. Quita la foto, si la había. */
fun setMark(s: Store, kind: String, name: String, icon: String?, color: String?) = s.batch {
    val id = markId(kind, name); if (icon == null && color == null) return@batch dropMark(s, kind, name); undress(s, markKey(id))
    s.put("prefs", JsonObject(mapOf("id" to j(id), "icon" to j(icon), "color" to j(color), "cov" to j(0)))); Unit
}
fun setMarkPhoto(s: Store, kind: String, name: String, bytes: ByteArray, now: Long = System.currentTimeMillis()) = s.batch {
    val id = markId(kind, name); val old = s.get("prefs", id)?.takeIf { !it.deleted }; wear(s, markKey(id), bytes, now)
    s.put("prefs", JsonObject(mapOf("id" to j(id), "icon" to j(null), "color" to j(old?.str("color")), "cov" to j(now))), now); Unit
}
fun dropMark(s: Store, kind: String, name: String) = s.batch { val id = markId(kind, name); undress(s, markKey(id)); if (s.get("prefs", id)?.deleted == false) s.tombstone("prefs", id) }
/** Al cambiar de nombre: lo lleva consigo, salvo que el nuevo ya tenga el suyo. Devuelve si lo llevó. */
fun moveMark(s: Store, kind: String, from: String, to: String): Boolean = s.batch {
    val r = s.get("prefs", markId(kind, from))?.takeIf { !it.deleted } ?: return@batch false; if (from == to || s.get("prefs", markId(kind, to))?.deleted == false) return@batch false
    val photo = if (r.long("cov") != 0L) s.cover(markKey(r.id))?.readBytes() else null
    if (photo != null) setMarkPhoto(s, kind, to, photo) else if (r.str("icon") != null || r.str("color") != null) setMark(s, kind, to, r.str("icon"), r.str("color")); dropMark(s, kind, from); true
}
