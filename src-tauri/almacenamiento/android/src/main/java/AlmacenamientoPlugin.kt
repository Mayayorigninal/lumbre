package io.github.mayayorigninal.lumbre.almacenamiento

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.storage.StorageManager
import android.provider.OpenableColumns
import android.provider.Settings
import androidx.activity.result.ActivityResult
import androidx.core.content.ContextCompat
import app.tauri.annotation.ActivityCallback
import app.tauri.annotation.Command
import app.tauri.annotation.InvokeArg
import app.tauri.annotation.Permission
import app.tauri.annotation.PermissionCallback
import app.tauri.annotation.TauriPlugin
import app.tauri.plugin.Invoke
import app.tauri.plugin.JSArray
import app.tauri.plugin.JSObject
import app.tauri.plugin.Plugin

@InvokeArg
class UriArgs {
    lateinit var uri: String
}

@TauriPlugin(
    permissions = [Permission(
        strings = [Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE],
        alias = "storage"
    )]
)
class AlmacenamientoPlugin(private val activity: Activity) : Plugin(activity) {
    private fun granted(): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) Environment.isExternalStorageManager()
        else ContextCompat.checkSelfPermission(activity, Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED

    private fun answer(invoke: Invoke) {
        val r = JSObject()
        r.put("granted", granted())
        invoke.resolve(r)
    }

    @Command
    fun access(invoke: Invoke) = answer(invoke)

    @Command
    fun request(invoke: Invoke) {
        if (granted()) return answer(invoke)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            requestPermissionForAlias("storage", invoke, "onPermission")
            return
        }
        val own = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.fromParts("package", activity.packageName, null))
        // algunos fabricantes no tienen la pantalla de una sola app
        val intent = if (own.resolveActivity(activity.packageManager) != null) own
        else Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)
        startActivityForResult(invoke, intent, "onSettings")
    }

    @PermissionCallback
    fun onPermission(invoke: Invoke) = answer(invoke)

    @ActivityCallback
    fun onSettings(invoke: Invoke, @Suppress("UNUSED_PARAMETER") result: ActivityResult) = answer(invoke)

    @Command
    fun volumes(invoke: Invoke) {
        val list = JSArray()
        val sm = activity.getSystemService(Context.STORAGE_SERVICE) as StorageManager
        // <volumen>/Android/data/<app>/files: la raíz del volumen está cuatro niveles más arriba
        for (dir in activity.getExternalFilesDirs(null)) {
            val root = dir?.parentFile?.parentFile?.parentFile?.parentFile ?: continue
            val v = JSObject()
            v.put("name", if (root == Environment.getExternalStorageDirectory()) "Memoria interna" else sm.getStorageVolume(dir)?.getDescription(activity) ?: root.name)
            v.put("path", root.path)
            list.put(v)
        }
        val r = JSObject()
        r.put("volumes", list)
        invoke.resolve(r)
    }

    @Command
    fun name(invoke: Invoke) {
        val uri = Uri.parse(invoke.parseArgs(UriArgs::class.java).uri)
        val name = try {
            activity.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { if (it.moveToFirst()) it.getString(0) else null }
        } catch (_: Exception) {
            null
        }
        val r = JSObject()
        r.put("name", name ?: uri.lastPathSegment)
        invoke.resolve(r)
    }
}
