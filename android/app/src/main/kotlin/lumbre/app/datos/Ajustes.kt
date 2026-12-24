package lumbre.app.datos

import androidx.compose.runtime.mutableIntStateOf
import kotlinx.serialization.json.*
import lumbre.app.ui.DEFAULTS
import lumbre.nucleo.*
import java.util.concurrent.ConcurrentHashMap

/** Ajustes sincronizados (los del PC, ver ui/Generado.kt) y los de este dispositivo. Se leen una vez y se tienen en memoria. */
class Ajustes(private val db: Base) {
    private val base = DEFAULTS.mapValues { JSON.parseToJsonElement(it.value).jsonObject }
    private val groups = ConcurrentHashMap<String, JsonObject>()
    fun of(group: String): JsonObject = groups.getOrPut(group) { JsonObject(base.getValue(group) + (db.get("prefs", group)?.get("value") as? JsonObject).orEmpty()) }
    /** Tras sincronizar o restaurar una copia. */
    fun forget() { groups.clear(); version.intValue++ }
    @Synchronized fun save(group: String, vararg patch: Pair<String, JsonElement>) {
        val v = of(group).with(*patch); groups[group] = v; version.intValue++
        db.put("prefs", JsonObject(mapOf("id" to j(group), "value" to v)))
    }
    /** Tras traer los datos de la app anterior. */
    @Synchronized fun reload() { own = (db.local("ui") as? JsonObject) ?: JsonObject(emptyMap()); forget() }
    /** Leerlo dentro de un componente hace que se repinte al cambiar un ajuste. */
    val version = mutableIntStateOf(0)

    private var own = (db.local("ui") as? JsonObject) ?: JsonObject(emptyMap())
    private val ownBase = mapOf("autoSync" to true, "autoBooks" to false, "uploadAll" to false, "autoFind" to true, "autoAdd" to false, "linkFiles" to true, "askedFiles" to false, "volumeKeys" to false)
    fun local(k: String): Boolean { version.intValue; return if (k in own) own.yes(k) else ownBase[k] ?: false }
    fun localNum(k: String, d: Double): Double = own.num(k) ?: d
    fun localStr(k: String): String? = own.str(k)
    @Synchronized fun saveLocal(vararg patch: Pair<String, JsonElement>) { own = own.with(*patch); version.intValue++; db.setLocal("ui", own) }
}
