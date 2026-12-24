package lumbre.nucleo

import kotlinx.serialization.json.*

// Carátulas elegidas a mano. `cov` en el libro o el manga: cuándo se puso la que lleva; sin él o con 0, la original. En la nube viajan como
// covers/<clave>~<cov>.jpg, así las versiones que no conocen esto siguen con <clave>.jpg, que es siempre la original.

/** La clave de una carátula: el id de un libro o `coverKey` de un manga. */
fun coverOf(table: String, r: Rec) = if (table == "mangas") coverKey(r.id) else r.id
private fun orig(key: String) = "$key.orig"
private fun have(s: Store, key: String): Long = (s.local("cov:$key") as? JsonPrimitive)?.longOrNull ?: 0
private fun wear(s: Store, key: String, bytes: ByteArray, at: Long) { if (have(s, key) == 0L) s.cover(key)?.let { s.setCover(orig(key), it.readBytes()) }; s.setCover(key, bytes); s.setLocal("cov:$key", j(at)) }
/** Vuelve a la original que se guardó. Devuelve si la había; si no, la carátula queda por buscar. */
private fun undress(s: Store, key: String): Boolean { if (have(s, key) == 0L) return s.cover(key) != null; val o = s.cover(orig(key)); if (o != null) { s.setCover(key, o.readBytes()); s.dropCover(orig(key)) } else s.dropCover(key); s.setLocal("cov:$key", null); return o != null }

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
