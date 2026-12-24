package lumbre.nucleo

// Dónde está el archivo de cada libro y cómo pasarlo de un sitio a otro (app/js/sync/cloud.js).
// Regla: nunca se borra una copia sin haber comprobado antes que la otra está entera.

enum class Mover { UP, DOWN, MOVE, ONLY, ASK }

/** `dropOriginal` borra el archivo de su carpeta cuando el libro se lee desde allí. Devuelve los errores. */
fun transfer(s: Store, d: Driver, kind: Mover, books: List<Rec>, dropOriginal: (String) -> Unit = {}, onStep: (String) -> Unit = {}): List<String> {
    val errors = ArrayList<String>(); d.init(); var remote = listRemote(d)
    fun update(b: Rec, cloud: Boolean) { s.get("books", b.id)?.let { s.put("books", it.with("cloud" to j(cloud))) } }
    fun put(b: Rec) {
        val f = s.file(b.id) ?: throw Exception("el archivo no está en este dispositivo")
        if (b.id !in remote || (remote[b.id] ?: b.long("size")) != b.long("size")) { d.upload(bookPath(b), f); remote[b.id] = b.long("size") }
        update(b, true)
    }
    fun get(b: Rec) { if (s.file(b.id) == null) download(s, d, b) }
    /** Si el servicio no dice el tamaño, se descarga para compararlo. */
    fun whole(b: Rec): Boolean {
        if (b.id !in remote) return false
        remote[b.id]?.let { return it == b.long("size") }
        val tmp = s.temp(); try { d.download(bookPath(b), tmp); return tmp.sha256() == b.id } finally { tmp.delete() }
    }
    fun step(b: Rec, f: (Rec) -> Unit) = try { f(b); true } catch (e: Exception) { errors += "${b.str("title")}: ${e.message}"; false }
    val ready = books.filterIndexed { i, b ->
        onStep(if (books.size > 1) "${i + 1} de ${books.size}: ${b.str("title")}" else b.str("title") ?: "")
        step(b) { when (kind) { Mover.UP, Mover.MOVE -> put(it); Mover.DOWN, Mover.ONLY -> get(it); Mover.ASK -> { update(it, true); s.setLocal("asked", j(((s.local("asked") as? kotlinx.serialization.json.JsonArray)?.mapNotNull { x -> (x as? kotlinx.serialization.json.JsonPrimitive)?.content }.orEmpty() + it.id).distinct())) } } }
    }
    if (kind == Mover.MOVE || kind == Mover.ONLY) {
        remote = listRemote(d)
        for (b in ready) step(b) {
            if (kind == Mover.MOVE) { if (!whole(b)) throw Exception("la copia de la nube no está completa; se conserva la de este dispositivo"); dropOriginal(b.id); s.dropFile(b.id) }
            else { if (s.file(b.id)?.sha256() != b.id) throw Exception("el archivo no está en este dispositivo; se conserva el de la nube"); d.del(bookPath(b)); remote.remove(b.id); update(b, false) }
        }
    }
    saveRemote(s, remote); return errors
}
