package lumbre.app.datos

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Environment
import android.os.storage.StorageManager
import lumbre.nucleo.Serie
import lumbre.nucleo.Walk
import lumbre.nucleo.formatOf
import lumbre.nucleo.isBookName
import lumbre.nucleo.sha256
import lumbre.nucleo.walk
import java.io.File

/**
 * Archivos del dispositivo. Mismas reglas que src-tauri/src/files.rs: solo se alcanza lo que cuelga de `roots`, solo se ven carpetas
 * y libros, solo se pueden cambiar o borrar libros y carpetas vacías, y nada se sobrescribe.
 */
class Archivos(private val c: Context, private val fixed: List<File>? = null) {
    class Root(val name: String, val dir: File, val downloads: Boolean)
    private val max = 500L shl 20

    fun allowed() = fixed != null || if (Build.VERSION.SDK_INT >= 30) Environment.isExternalStorageManager() else c.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
    fun roots(): List<Root> {
        fixed?.let { l -> return l.map { Root(it.name, it, false) } }
        val main = Environment.getExternalStorageDirectory(); val sm = c.getSystemService(StorageManager::class.java)
        // <volumen>/Android/data/<app>/files: la raíz del volumen está cuatro niveles más arriba
        val volumes = c.getExternalFilesDirs(null).mapNotNull { d -> d?.parentFile?.parentFile?.parentFile?.parentFile?.let { r -> Root(if (r == main) "Memoria interna" else sm.getStorageVolume(d)?.getDescription(c) ?: r.name, r, false) } }
        return listOf(Root("Descargas", File(main, Environment.DIRECTORY_DOWNLOADS), true)) + volumes
    }
    private fun bounds() = roots().map { it.dir.canonicalFile }
    private fun inside(f: File) = f.canonicalFile.also { p -> if (bounds().none { p.startsWith(it) }) throw Exception("Fuera de las carpetas permitidas"); if (!p.exists()) throw Exception("Ya no existe") }
    private fun movable(f: File): File {
        val p = inside(f)
        if (p.isDirectory) { if (p.name.startsWith(".") || bounds().any { it.startsWith(p) }) throw Exception("Esta carpeta no se puede cambiar") }
        else if (!isBookName(p.name, true)) throw Exception("No es un libro")
        return p
    }
    private fun clean(name: String): String {
        val n = name.trim().trimEnd('.')
        if (n.isEmpty() || n.startsWith(".") || n.toByteArray().size > 200 || n.any { it.isISOControl() || it in "/\\:*?\"<>|" }) throw Exception("El nombre no puede estar vacío, empezar por punto ni llevar / \\ : * ? \" < > |")
        return n
    }
    private fun moveTo(from: File, to: File): File {
        if (to.exists() && to.canonicalFile != from.canonicalFile) throw Exception("Ya hay otro con ese nombre")
        if (from.renameTo(to)) return to
        if (from.isDirectory) throw Exception("Las carpetas no se pueden mover a otro disco")
        // a otro disco: copiar, comprobar y solo entonces quitar el original
        val ok = runCatching { from.copyTo(to); from.sha256() == to.sha256() }.getOrDefault(false)
        if (!ok) { to.delete(); throw Exception("La copia llegó dañada") }
        if (!from.delete()) throw Exception("Se copió, pero el original no se pudo quitar")
        return to
    }

    fun list(dir: File): List<File> = (inside(dir).listFiles() ?: throw Exception("El sistema no permite acceder aquí")).filter { !it.name.startsWith(".") && (it.isDirectory || isBookName(it.name, true)) }
    fun makeDir(parent: File, name: String): File = File(inside(parent), clean(name)).also { if (it.exists()) throw Exception("Ya hay otro con ese nombre"); if (!it.mkdir()) throw Exception("El sistema no permite crear carpetas aquí") }
    /** El nombre va sin extensión: así no puede cambiarse por error. */
    fun rename(f: File, name: String): File {
        val p = movable(f); val n = clean(name)
        val ext = if (p.isDirectory) "" else if (p.name.endsWith(".fb2.zip", true)) p.name.takeLast(8) else ".${p.extension}"
        return moveTo(p, File(p.parentFile, n + ext))
    }
    fun move(f: File, dir: File): File { val p = movable(f); val d = inside(dir); if (d.startsWith(p)) throw Exception("Una carpeta no cabe dentro de sí misma"); return moveTo(p, File(d, p.name)) }
    fun remove(f: File) { val p = movable(f); if (p.isDirectory && !p.list().isNullOrEmpty()) throw Exception("La carpeta no está vacía"); if (!p.delete()) throw Exception("El sistema no permite borrarlo") }

    /** Una pasada por las carpetas: libros por un lado y mangas de otras apps por otro. */
    fun walk(dirs: List<File>?, known: (File) -> Boolean = { false }): Walk = walk(dirs?.map(::inside) ?: roots().filter { !it.downloads }.map { it.dir }, max, known = known)
    /** Libros que aún no están en la biblioteca. `all` incluye los que se descartaron o borraron antes. */
    fun findNew(db: Base, dirs: List<File>?, all: Boolean, link: Boolean, series: (List<Serie>) -> Unit = {}): List<File> {
        val seen = db.seen(); val books = db.items().associateBy { it.id }; val w = walk(dirs) { f -> seen[f.path]?.id in books }; series(w.series); val sizes = books.values.mapTo(HashSet()) { it.size }
        // lo que está en una carpeta que pide no ser vista solo se propone si se busca justo ahí
        return (if (dirs != null) w.books + w.muted else w.books).filter { f ->
            val k = seen[f.path]
            if (k != null && k.size == f.length() && k.time == f.lastModified() && (k.id in books || !all)) return@filter false
            // mismo tamaño que uno del catálogo: puede ser ese libro movido de sitio
            if (f.length() in sizes) { val id = f.sha256(); if (id in books) { if (db.file(id) == null && link) { db.link(id, f); db.changed("files") }; db.remember(f, id); return@filter false } }
            formatOf(f.name) != null
        }
    }
}
