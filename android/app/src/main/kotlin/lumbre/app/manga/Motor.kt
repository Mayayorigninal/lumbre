package lumbre.app.manga

import android.app.Application
import android.os.Build
import dalvik.system.PathClassLoader
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import lumbre.nucleo.Fuentes
import lumbre.nucleo.JSON
import java.io.File
import java.lang.reflect.InvocationTargetException

/**
 * `motor.apk` (src-tauri/mihon/motor y compilar.sh): ejecuta las extensiones de Mihon. Se carga solo cuando hace falta y aislado, para que
 * sus versiones de Kotlin y librerías no choquen con las de la app: solo cruza la frontera texto JSON.
 */
class Motor(private val app: Application) : Fuentes {
    private val engine: Any by lazy {
        val dir = File(app.filesDir, "motor").apply { mkdirs() }
        // cada instalación de Lumbre puede traer otro motor
        val apk = File(dir, "motor-${app.packageManager.getPackageInfo(app.packageName, 0).lastUpdateTime}.apk")
        if (!apk.exists()) {
            dir.listFiles { f -> f.name.startsWith("motor-") }?.forEach { it.delete() }
            val tmp = File(dir, "motor-nuevo")
            app.assets.open("motor.apk").use { i -> tmp.outputStream().use { i.copyTo(it) } }
            tmp.setReadOnly() // Android 14 no carga código que se pueda modificar
            check(tmp.renameTo(apk)) { "No se pudo preparar el motor de manga" }
        }
        val libs = Build.SUPPORTED_ABIS.joinToString(File.pathSeparator) { "${apk.path}!/lib/$it" }
        PathClassLoader(apk.path, libs, Any::class.java.classLoader).loadClass("lumbre.motor.Motor").constructors[0].newInstance(app, apk.path, dir)
    }
    private fun run(kind: String, method: String, args: JsonObject): String =
        try { engine.javaClass.getMethod(kind, String::class.java, String::class.java).invoke(engine, method, args.toString()) as String }
        catch (e: InvocationTargetException) { throw e.targetException.let { if (it is Exception) it else Exception(it.message ?: "$it", it) } }
    override fun call(method: String, args: JsonObject): JsonElement = JSON.parseToJsonElement(run("call", method, args))
    override fun file(method: String, args: JsonObject) = File(run("file", method, args))
}
