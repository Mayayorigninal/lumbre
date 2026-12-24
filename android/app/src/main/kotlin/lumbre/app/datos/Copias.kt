package lumbre.app.datos

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.util.Log
import androidx.work.*
import kotlinx.serialization.json.JsonNull
import lumbre.app.Lumbre
import lumbre.nucleo.exportBackup
import lumbre.nucleo.j
import java.time.LocalDate
import java.util.concurrent.TimeUnit

/** Copia de seguridad cada cierto tiempo en la carpeta que elija el usuario, que puede ser la de una nube. Se guardan las últimas. */
class Copias(c: Context, p: WorkerParameters) : Worker(c, p) {
    override fun doWork(): Result {
        val app = applicationContext as Lumbre
        if (app.traslado.pending || app.reading) return Result.retry()
        run(app); return Result.success()
    }
    companion object {
        private const val NAME = "copias"; private const val KEEP = 3
        private val MINE = Regex("^lumbre-auto-\\d{4}-\\d{2}-\\d{2}( \\(\\d+\\))?\\.zip$")
        /** Días entre copias; 0: ninguna. */
        fun days(app: Lumbre) = if (app.prefs.localStr("copyDir") == null) 0 else app.prefs.localNum("copyDays", 0.0).toInt()
        /** `now`: hacer la primera enseguida, porque se acaba de activar. */
        fun plan(app: Lumbre, now: Boolean) {
            val work = WorkManager.getInstance(app); val n = days(app)
            if (n == 0) { work.cancelUniqueWork(NAME); return }
            val limits = Constraints.Builder().setRequiresBatteryNotLow(true).setRequiresStorageNotLow(true).build()
            work.enqueueUniquePeriodicWork(NAME, ExistingPeriodicWorkPolicy.UPDATE, PeriodicWorkRequestBuilder<Copias>(n.toLong(), TimeUnit.DAYS).setConstraints(limits).setInitialDelay(if (now) 0 else n.toLong(), TimeUnit.DAYS).build())
        }
        /** Hace una copia ya. Lo que pase queda anotado para enseñarlo en su pantalla. */
        @Synchronized fun run(app: Lumbre): Boolean {
            val r = app.contentResolver; var made: Uri? = null
            return try {
                val tree = Uri.parse(app.prefs.localStr("copyDir") ?: return false); val dir = DocumentsContract.getTreeDocumentId(tree)
                val u = DocumentsContract.createDocument(r, DocumentsContract.buildDocumentUriUsingTree(tree, dir), "application/zip", "lumbre-auto-${LocalDate.now()}.zip") ?: throw Exception("la carpeta no deja guardar")
                made = u
                (r.openOutputStream(u, "w") ?: throw Exception("la carpeta no deja guardar")).use { exportBackup(app.db, it, app.prefs.local("copyBooks")) }
                made = null
                // las viejas se quitan solo cuando la nueva está entera
                val old = ArrayList<Triple<String, String, Long>>()
                r.query(DocumentsContract.buildChildDocumentsUriUsingTree(tree, dir), arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME, DocumentsContract.Document.COLUMN_LAST_MODIFIED), null, null, null)?.use { c -> while (c.moveToNext()) if (MINE.matches(c.getString(1) ?: "")) old += Triple(c.getString(0), c.getString(1), c.getLong(2)) }
                val fresh = DocumentsContract.getDocumentId(u)
                for ((id) in old.filter { it.first != fresh }.sortedWith(compareByDescending<Triple<String, String, Long>> { it.second.take(22) }.thenByDescending { it.third }).drop(KEEP - 1)) runCatching { DocumentsContract.deleteDocument(r, DocumentsContract.buildDocumentUriUsingTree(tree, id)) }
                app.prefs.saveLocal("copyLast" to j(System.currentTimeMillis()), "copyError" to JsonNull); true
            } catch (e: Exception) {
                Log.w("Lumbre", "Copia automática", e); made?.let { runCatching { DocumentsContract.deleteDocument(r, it) } }
                app.prefs.saveLocal("copyError" to j(if (e is SecurityException) "Lumbre ya no tiene permiso para esa carpeta: elígela otra vez." else e.message ?: "$e")); false
            }
        }
        /** El permiso de la carpeta tiene que durar aunque se reinicie el teléfono. */
        fun choose(app: Lumbre, tree: Uri) {
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            app.prefs.localStr("copyDir")?.takeIf { it != "$tree" }?.let { runCatching { app.contentResolver.releasePersistableUriPermission(Uri.parse(it), flags) } }
            app.contentResolver.takePersistableUriPermission(tree, flags); app.prefs.saveLocal("copyDir" to j("$tree"), "copyError" to JsonNull)
        }
    }
}
