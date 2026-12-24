package lumbre.app.manga

import android.util.Log
import kotlinx.serialization.json.*
import lumbre.nucleo.*

/** Lo que hay que contar de las extensiones: cuántas se pueden actualizar y cuáles ha abandonado su repositorio. Nunca se instalan solas. */
class ExtNews(o: JsonObject) {
    val updates = o.strs("updates"); val old = o.strs("old"); val oldSources = o.strs("oldSources").toHashSet(); val at = o.long("t")
    val count get() = updates.size + old.size
}
/** Pide la lista de extensiones y apunta lo que haya que contar. */
fun Manga.extensions(refresh: Boolean): List<Rec> {
    val l = motor.call("extensions", JsonObject(mapOf("refresh" to j(refresh)))).jsonArray.map { it.jsonObject }
    val old = l.filter { it.yes("installed") && it.yes("obsolete") }.map { it.id }
    val sources = if (old.isEmpty()) emptyList() else motor.call("sources").jsonArray.map { it.jsonObject }.filter { it.str("ext") in old }.map { it.id }
    extNews(JsonObject(mapOf("updates" to j(l.filter { it.yes("installed") && it.yes("update") }.map { it.id }), "old" to j(old), "oldSources" to j(sources), "t" to j(if (refresh) System.currentTimeMillis() else extNews.at))))
    return l
}
/** Una vez al día, aprovechando que ya se está mirando internet. Devuelve el aviso, si hay algo que no se haya dicho ya. */
fun Manga.dailyExtensions(now: Long = System.currentTimeMillis()): String? {
    if (now - extNews.at < DAY || !online()) return null
    val used = try { motor.call("repos").jsonArray.isNotEmpty() } catch (e: Exception) { false }; if (!used) return null
    val told = (toldExts() + extNews.updates + extNews.old).toHashSet()
    try { extensions(true) } catch (e: Exception) { Log.w("Lumbre", "Extensiones", e); return null }
    val up = extNews.updates.count { it !in told }; val old = extNews.old.count { it !in told }; toldExts((extNews.updates + extNews.old).toList())
    return listOfNotNull(if (up == 1) "1 extensión se puede actualizar" else if (up > 1) "$up extensiones se pueden actualizar" else null, if (old == 1) "1 ya no la mantiene nadie" else if (old > 1) "$old ya no las mantiene nadie" else null).joinToString(" · ").ifEmpty { null }
}
