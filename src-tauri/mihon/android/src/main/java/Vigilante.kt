package io.github.mayayorigninal.lumbre.mihon

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.net.ConnectivityManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequest
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.Calendar
import java.util.concurrent.TimeUnit

/**
 * Busca capítulos nuevos con la app cerrada: los de la lista que prepara app/js/manga/update.js, en su fuente, y los que
 * haya encontrado el ordenador, en el archivo de novedades de la nube (`newsFile` de app/js/sync/engine.js).
 */
class Vigilante(context: Context, params: WorkerParameters) : Worker(context, params) {
    override fun doWork(): Result {
        val context = applicationContext
        val state = read(context)
        val items = state.getJSONArray("items")
        val start = System.currentTimeMillis()
        val news = mutableListOf<Pair<String, String>>()
        val seen = LinkedHashSet<String>()
        state.optJSONArray("seen")?.let { s -> for (i in 0 until s.length()) seen += s.getString(i) }
        var denied = false
        state.optJSONObject("cloud")?.let { c ->
            try {
                news += fromCloud(c, seen, start)
            } catch (e: SecurityException) {
                denied = true // algunos servicios bloquean la cuenta si se insiste; la app lo volverá a poner
            } catch (e: Exception) {
                android.util.Log.w("Lumbre", "Vigilante: nube", e)
            }
        }
        // con la nube el trabajo se hace con cualquier red, pero consultar las webs respeta «solo con wifi»
        val metered = (context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager).isActiveNetworkMetered
        val look = !(state.optBoolean("wifi") && metered)
        for (i in 0 until if (look) items.length() else 0) {
            val m = items.getJSONObject(i)
            // Android detiene el trabajo a los 10 minutos: lo que quede se mira la próxima vez
            if (isStopped || System.currentTimeMillis() - start > 8 * 60_000) break
            if (!due(m, System.currentTimeMillis(), state.optBoolean("daily"))) continue
            try {
                val args = JSONObject().put("source", m.getString("source")).put("url", m.getString("url")).put("title", m.getString("title")).put("memo", m.optString("memo"))
                val chapters = JSONObject(Motor.run(context, "call", "details", args.toString())).getJSONArray("chapters")
                val numbers = m.optJSONArray("numbers")
                val known = LinkedHashMap<String, Double>() // dirección → número del capítulo
                m.getJSONArray("known").let { k -> for (j in 0 until k.length()) known[k.getString(j)] = numbers?.optDouble(j, -1.0) ?: -1.0 }
                val listed = (0 until chapters.length()).map { chapters.getJSONObject(it) }
                // como en refresh() de update.js: si la web cambia las direcciones, no son capítulos nuevos
                val here = listed.mapTo(HashSet()) { it.getString("url") }
                val back = known.filter { (url, n) -> n >= 0 && url !in here }.values.toSet()
                val fresh = listed.filter { it.getString("url") !in known && number(it) !in back }
                val now = System.currentTimeMillis()
                m.put("checked", now)
                if (fresh.isNotEmpty() && known.isNotEmpty()) {
                    // si el ordenador también lo encontró, ya está contado
                    val untold = fresh.filter { seen.add("${m.getString("id")}#${it.getString("url")}") }
                    fresh.forEach { known[it.getString("url")] = number(it) }
                    m.put("known", JSONArray(known.keys)).put("numbers", JSONArray(known.values)).put("found", m.optInt("found") + fresh.size)
                    if (m.optLong("every") > 0) m.put("next", now + m.getLong("every") * DAY).put("slow", false)
                    if (untold.isNotEmpty()) news += line(m, untold.map { it.getString("name") })
                }
            } catch (e: Throwable) {
                android.util.Log.w("Lumbre", "Vigilante: ${m.optString("title")}", e)
            }
        }
        // la app pudo cambiar la lista mientras tanto: solo se anota lo mirado
        synchronized(lock) {
            val now = read(context)
            val list = now.getJSONArray("items")
            val done = (0 until items.length()).map { items.getJSONObject(it) }.associateBy { it.getString("id") }
            for (i in 0 until list.length()) {
                val d = done[list.getJSONObject(i).getString("id")] ?: continue
                if (d.optLong("checked") > list.getJSONObject(i).optLong("checked")) list.put(i, d)
            }
            now.put("seen", union(seen, now.optJSONArray("seen")))
            if (denied) now.remove("cloud")
            write(context, now)
        }
        if (news.isNotEmpty() && state.optBoolean("notify", true)) notify(context, news)
        return Result.success()
    }

    companion object {
        private const val DAY = 86_400_000L
        private const val HOUR = 3_600_000L
        private const val NAME = "capitulos"
        private val lock = Any()

        /** Las fuentes dan 10.1 como 10.100000381. */
        private fun number(c: JSONObject) = Math.round(c.optDouble("number", -1.0) * 1000) / 1000.0

        /** Igual que `due` en app/js/manga/schedule.js. */
        private fun due(m: JSONObject, now: Long, daily: Boolean): Boolean {
            val checked = m.optLong("checked")
            val since = now - checked
            val every = m.optLong("every")
            val next = m.optLong("next")
            if (daily) {
                val today = Calendar.getInstance().apply { timeInMillis = now; set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0) }
                return today.timeInMillis > checked
            }
            return when {
                next > 0 && now >= next - DAY -> since >= 6 * HOUR
                m.optBoolean("slow") -> since >= (if (every > 0) every else 7).coerceIn(7, 28) * DAY
                every == 0L -> since >= DAY
                else -> since >= 7 * DAY
            }
        }

        /** Texto del aviso. Lo puede ver cualquiera: de un manga oculto no dice cuál es. */
        private fun line(m: JSONObject, names: List<String>): Pair<String, String> {
            val many = if (names.size == 1) "1 capítulo nuevo" else "${names.size} capítulos nuevos"
            return if (m.optBoolean("hidden")) "Un manga de tu lista" to many else m.getString("title") to if (names.size == 1) names[0] else many
        }

        /** Lo que encontraron otros dispositivos y este aún no sabía. Lo apunta en `seen`. */
        private fun fromCloud(cloud: JSONObject, seen: MutableSet<String>, now: Long): List<Pair<String, String>> {
            val c = URL(cloud.getString("url")).openConnection() as HttpURLConnection
            try {
                c.connectTimeout = 20_000
                c.readTimeout = 20_000
                c.setRequestProperty("Authorization", cloud.getString("auth"))
                if (c.responseCode in listOf(401, 403, 429)) throw SecurityException("HTTP ${c.responseCode}")
                if (c.responseCode != 200) return emptyList() // aún no hay novedades
                val items = JSONObject(c.inputStream.bufferedReader().use { it.readText() }).getJSONArray("items")
                return (0 until items.length()).map { items.getJSONObject(it) }
                    .filter { it.optLong("t") > now - 14 * DAY && seen.add("${it.getString("id")}#${it.getString("url")}") }
                    .groupBy { it.getString("id") }.values.map { l -> line(l[0], l.map { it.getString("name") }) }
            } finally {
                c.disconnect()
            }
        }

        private fun union(a: Collection<String>, b: JSONArray?): JSONArray {
            val all = LinkedHashSet<String>()
            if (b != null) for (i in 0 until b.length()) all += b.getString(i)
            all += a
            return JSONArray(all.toList().takeLast(1000))
        }

        private fun file(context: Context) = File(context.filesDir, "vigilante.json")
        private fun read(context: Context): JSONObject = synchronized(lock) {
            try { JSONObject(file(context).readText()) } catch (_: Exception) { JSONObject().put("items", JSONArray()) }
        }
        private fun write(context: Context, state: JSONObject) = synchronized(lock) {
            val tmp = File(file(context).path + ".tmp")
            tmp.writeText(state.toString())
            tmp.renameTo(file(context))
            Unit
        }

        fun state(context: Context): String {
            val items = read(context).getJSONArray("items")
            val out = JSONArray()
            for (i in 0 until items.length()) items.getJSONObject(i).let { out.put(JSONObject().put("id", it.getString("id")).put("checked", it.optLong("checked")).put("found", it.optInt("found"))) }
            return JSONObject().put("items", out).toString()
        }

        /** Guarda la lista y programa (o cancela) la búsqueda. */
        fun watch(context: Context, args: String) {
            val state = JSONObject(args)
            // lo ya avisado con la app cerrada no se repite, aunque la app aún no haya sincronizado
            val told = read(context).optJSONArray("seen")
            state.optJSONArray("seen").let { s -> state.put("seen", union((0 until (s?.length() ?: 0)).map { s!!.getString(it) }, told)) }
            write(context, state)
            val cloud = state.optJSONObject("cloud") != null
            val work = WorkManager.getInstance(context)
            if (state.getJSONArray("items").length() == 0 && !cloud) {
                work.cancelUniqueWork(NAME)
                return
            }
            val net = if (state.optBoolean("wifi") && !cloud) NetworkType.UNMETERED else NetworkType.CONNECTED
            val rules = Constraints.Builder().setRequiredNetworkType(net).setRequiresBatteryNotLow(true).build()
            work.enqueueUniquePeriodicWork(NAME, ExistingPeriodicWorkPolicy.UPDATE, PeriodicWorkRequest.Builder(Vigilante::class.java, if (cloud) 1 else 6, TimeUnit.HOURS).setConstraints(rules).build())
        }

        private fun notify(context: Context, news: List<Pair<String, String>>) {
            val manager = NotificationManagerCompat.from(context)
            if (!manager.areNotificationsEnabled()) return
            manager.createNotificationChannel(NotificationChannel(NAME, "Capítulos nuevos", NotificationManager.IMPORTANCE_DEFAULT))
            val open = context.packageManager.getLaunchIntentForPackage(context.packageName)
            val tap = PendingIntent.getActivity(context, 0, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            val lines = news.map { (title, text) -> "$title: $text" }
            val title = if (news.size == 1) news[0].first else "Capítulos nuevos en ${news.size} mangas"
            val style = NotificationCompat.InboxStyle().also { s -> lines.take(6).forEach { s.addLine(it) } }
            val n = NotificationCompat.Builder(context, NAME).setSmallIcon(R.drawable.aviso).setContentTitle(title)
                .setContentText(if (news.size == 1) news[0].second else lines.joinToString(" · ")).setContentIntent(tap).setAutoCancel(true)
            if (news.size > 1) n.setStyle(style)
            try { manager.notify(1, n.build()) } catch (_: SecurityException) { /* permiso retirado */ }
        }
    }
}
