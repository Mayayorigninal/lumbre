package io.github.mayayorigninal.lumbre.mihon

import android.Manifest
import android.app.Activity
import android.app.Application
import android.content.Context
import android.os.Build
import androidx.core.app.NotificationManagerCompat
import app.tauri.annotation.Command
import app.tauri.annotation.InvokeArg
import app.tauri.annotation.Permission
import app.tauri.annotation.PermissionCallback
import app.tauri.annotation.TauriPlugin
import app.tauri.plugin.Invoke
import app.tauri.plugin.JSObject
import app.tauri.plugin.Plugin
import dalvik.system.PathClassLoader
import java.io.File
import java.lang.reflect.InvocationTargetException
import java.util.concurrent.Executors

@InvokeArg
class CallArgs {
    lateinit var method: String
    lateinit var args: String
}

/** `motor.apk` (ver motor/ y compilar.sh), cargado separado de la app para que sus librerías no choquen. */
internal object Motor {
    private var motor: Any? = null

    @Synchronized
    private fun get(context: Context): Any = motor ?: load(context.applicationContext as Application).also { motor = it }

    private fun load(app: Application): Any {
        val dir = File(app.filesDir, "motor").apply { mkdirs() }
        // cada instalación de Lumbre puede traer otro motor
        val stamp = app.packageManager.getPackageInfo(app.packageName, 0).lastUpdateTime
        val apk = File(dir, "motor-$stamp.apk")
        if (!apk.exists()) {
            dir.listFiles { f -> f.name.startsWith("motor-") }?.forEach { it.delete() }
            val tmp = File(dir, "motor-nuevo")
            app.assets.open("motor.apk").use { i -> tmp.outputStream().use { i.copyTo(it) } }
            tmp.setReadOnly() // Android 14 no carga código que se pueda modificar
            check(tmp.renameTo(apk)) { "No se pudo preparar el motor de manga" }
        }
        val libs = Build.SUPPORTED_ABIS.joinToString(File.pathSeparator) { "${apk.path}!/lib/$it" }
        val loader = PathClassLoader(apk.path, libs, Any::class.java.classLoader)
        return loader.loadClass("lumbre.motor.Motor").constructors[0].newInstance(app, apk.path, dir)
    }

    /** `kind`: «call» (respuesta en JSON) o «file» (ruta de un temporal). */
    fun run(context: Context, kind: String, method: String, args: String): String {
        val m = get(context)
        try {
            return m.javaClass.getMethod(kind, String::class.java, String::class.java).invoke(m, method, args) as String
        } catch (e: InvocationTargetException) {
            throw e.targetException
        }
    }
}

@TauriPlugin(permissions = [Permission(strings = [Manifest.permission.POST_NOTIFICATIONS], alias = "avisos")])
class MihonPlugin(private val activity: Activity) : Plugin(activity) {
    private val threads = Executors.newCachedThreadPool()

    private fun answer(invoke: Invoke, value: String) {
        val out = JSObject()
        out.put("value", value)
        invoke.resolve(out)
    }

    private fun run(invoke: Invoke, kind: String) {
        val a = invoke.parseArgs(CallArgs::class.java)
        if (a.method == "askNotify" && Build.VERSION.SDK_INT >= 33 && !NotificationManagerCompat.from(activity).areNotificationsEnabled()) {
            requestPermissionForAlias("avisos", invoke, "onNotify")
            return
        }
        threads.execute {
            try {
                answer(invoke, when (a.method) {
                    "askNotify" -> "true"
                    "watch" -> { Vigilante.watch(activity.applicationContext, a.args); "true" }
                    "watchState" -> Vigilante.state(activity.applicationContext)
                    else -> Motor.run(activity, kind, a.method, a.args)
                })
            } catch (e: Throwable) {
                android.util.Log.e("Lumbre", "Manga: ${a.method}", e)
                invoke.reject(e.message ?: e.toString())
            }
        }
    }

    @PermissionCallback
    fun onNotify(invoke: Invoke) = answer(invoke, NotificationManagerCompat.from(activity).areNotificationsEnabled().toString())

    @Command
    fun call(invoke: Invoke) = run(invoke, "call")

    @Command
    fun file(invoke: Invoke) = run(invoke, "file")
}
