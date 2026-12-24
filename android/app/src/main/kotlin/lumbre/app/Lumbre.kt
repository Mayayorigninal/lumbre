package lumbre.app

import android.Manifest
import android.app.Application
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.ui.platform.AndroidUiDispatcher
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.IntentCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import lumbre.app.datos.*
import lumbre.app.manga.Manga
import lumbre.app.manga.Publicar
import lumbre.app.manga.Vigilante
import lumbre.app.ui.App
import lumbre.app.ui.Estado
import lumbre.app.ui.initFinder
import lumbre.app.ui.showTask

class Lumbre : Application() {
    val db by lazy { Base(this) }
    val prefs by lazy { Ajustes(db) }
    val lib by lazy { Biblioteca(this, db, prefs) }
    val files by lazy { Archivos(this) }
    /** Si una tarea falla sin que nadie lo recoja, se avisa y se anota; sin esto se cerraría la app. */
    val safe = CoroutineExceptionHandler { _, e -> Log.e("Lumbre", "Error suelto", e); manga.tell(e.message ?: "$e") }
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO + safe)
    val traslado by lazy { Traslado(this) }
    val nube by lazy { Nube(this) }
    val manga by lazy { Manga(this) }
    val tareas by lazy { Tareas(this) }
    val fichas by lazy { lumbre.app.ui.Fichas(this) }
    /** Leer sin dejar rastro: ni posición, ni historial, ni leídos, ni tiempo. */
    val incognito get() = prefs.local("incognito")
    /** ¿Hay una pantalla de Lumbre a la vista? ¿Se está leyendo? */
    @Volatile var visible = false; @Volatile var reading = false
    /** Categorías ocultas a la vista. No se guarda: al abrir la app siempre están cerradas. */
    var hiddenOpen by mutableStateOf(false)
}

/** Lo que lleva el arranque, al registro del sistema: `adb logcat -s Lumbre`. */
fun mark(what: String) = Log.i("Lumbre", "arranque: $what ${android.os.SystemClock.uptimeMillis() - android.os.Process.getStartUptimeMillis()} ms")

class Principal : ComponentActivity() {
    private lateinit var state: Estado
    private var waiting: CompletableDeferred<Any?>? = null
    private fun <I, O> ask(c: ActivityResultContract<I, O>): Pair<ActivityResultLauncher<I>, suspend (I) -> O> {
        val l = registerForActivityResult(c) { waiting?.complete(it); waiting = null }
        @Suppress("UNCHECKED_CAST")
        return l to { i -> val w = CompletableDeferred<Any?>(); waiting?.cancel(); waiting = w; l.launch(i); w.await() as O }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        mark("actividad"); super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val app = application as Lumbre
        // tienen estados que lee la pantalla: si los creara otro hilo mientras se dibuja, Compose cerraría la app
        app.prefs; app.nube; app.tareas; app.manga; app.fichas; mark("datos")
        state = Estado(app, CoroutineScope(lifecycleScope.coroutineContext + AndroidUiDispatcher.Main + app.safe)) // con el reloj de fotogramas: sin él, animar desde aquí cierra la app
        val pick = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { state.importUris(it) }
        state.pickFiles = { state.task { pick.launch(arrayOf("*/*")) } }
        val (_, some) = ask(ActivityResultContracts.OpenMultipleDocuments()); state.pickSome = { some(arrayOf("*/*")) }
        val (_, permission) = ask(ActivityResultContracts.RequestMultiplePermissions()); val (_, settings) = ask(ActivityResultContracts.StartActivityForResult())
        state.askStorage = {
            if (!app.files.allowed()) if (Build.VERSION.SDK_INT < 30) permission(arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE)) else {
                val own = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.fromParts("package", packageName, null))
                // algunos fabricantes no tienen la pantalla de una sola app
                settings(if (own.resolveActivity(packageManager) != null) own else Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
            }
            app.files.allowed()
        }
        val (_, tree) = ask(ActivityResultContracts.OpenDocumentTree()); state.pickTree = { tree(android.provider.DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:Documents")) } // empieza en Documentos
        val (_, create) = ask(ActivityResultContracts.StartActivityForResult())
        state.saveFile = { name, mime, write ->
            val u = create(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType(mime).putExtra(Intent.EXTRA_TITLE, name)).data?.data
            if (u != null) withContext(Dispatchers.IO) { (contentResolver.openOutputStream(u, "wt") ?: throw Exception("No se pudo guardar ahí")).use(write) }
            u != null
        }
        val (_, image) = ask(ActivityResultContracts.PickVisualMedia()); state.pickImage = { image(androidx.activity.result.PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
        state.askNotify = { if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) permission(arrayOf(Manifest.permission.POST_NOTIFICATIONS)) }
        state.start(); if (savedInstanceState == null && intent.action == Intent.ACTION_MAIN) state.initFinder() // con «Abrir con» no se interrumpe la lectura
        if (savedInstanceState == null) received(intent) else savedInstanceState.getString("reading")?.let { id -> if (!app.traslado.pending) state.open(id) } // Android la cerró en segundo plano: se vuelve a lo que se leía
        setContent { App(state) }; mark("pantalla")
    }
    override fun onSaveInstanceState(b: Bundle) { super.onSaveInstanceState(b); state.reading?.let { b.putString("reading", it.id) } }
    private var left = 0L
    override fun onStart() {
        super.onStart(); val app = application as Lumbre; app.visible = true; if (app.traslado.pending) return
        if (left > 0 && System.currentTimeMillis() - left > 60_000) app.manga.lock()
        val long = System.currentTimeMillis() - left > 5 * 60_000 // volver de otra app un momento no cuenta
        if (long && !app.reading) lifecycleScope.launch { delay(3000); if (app.reading) return@launch; app.nube.auto(); app.manga.aniSync(4000); app.manga.autoUpdate() } // sin estorbar al arranque
    }
    override fun onStop() {
        super.onStop(); val app = application as Lumbre; app.visible = false; left = System.currentTimeMillis()
        if (isChangingConfigurations || app.traslado.pending) return
        if (!app.tareas.idle) Faena.start(app) // antes de que Android ya no deje empezar nada en primer plano
        app.scope.launch { if (app.nube.ready && app.prefs.local("autoSync") && app.db.dirty()) Publicar.plan(app); Vigilante.plan(app); app.manga.tidy() }
    }
    override fun onKeyDown(code: Int, e: android.view.KeyEvent) = state.onKey?.invoke(code) == true || super.onKeyDown(code, e)
    // sin esto, el volumen pasaría página y además sonaría el pitido al soltar
    override fun onKeyUp(code: Int, e: android.view.KeyEvent) = (code == android.view.KeyEvent.KEYCODE_VOLUME_DOWN || code == android.view.KeyEvent.KEYCODE_VOLUME_UP) && state.onKey != null && state.prefs.local("volumeKeys") || super.onKeyUp(code, e)
    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); received(intent) }
    /** «Abrir con Lumbre» y «Compartir». */
    private fun received(i: Intent) {
        i.getStringExtra("task")?.let { state.showTask(it) }; i.getStringExtra("section")?.let { state.go(it) }; i.getStringExtra("tab")?.let { state.tab = it }
        val list = when (i.action) {
            Intent.ACTION_VIEW -> listOfNotNull(i.data)
            Intent.ACTION_SEND -> listOfNotNull(IntentCompat.getParcelableExtra(i, Intent.EXTRA_STREAM, Uri::class.java))
            Intent.ACTION_SEND_MULTIPLE -> IntentCompat.getParcelableArrayListExtra(i, Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
            else -> return
        }
        state.importUris(list, openIt = list.size == 1)
    }
}
