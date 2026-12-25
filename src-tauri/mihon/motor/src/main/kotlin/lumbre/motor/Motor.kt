// Ejecuta extensiones de Mihon dentro de Lumbre. Se compila junto a los módulos `source-api` y `core:common`
// de Mihon (ver compilar.sh) y la app lo carga aparte. Los métodos son los de app/js/manga/engine.js.
//
// Partes adaptadas de https://github.com/mihonapp/mihon (ExtensionLoader, ExtensionStoreService,
// NetworkExtensionStore, DelegateLastClassLoaderCompat, MetroInjektRegistrar).
// Copyright Mihon Open Source Project y Javier Tomás, Apache License 2.0
package lumbre.motor

import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.res.Resources
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.core.content.pm.PackageInfoCompat
import androidx.preference.EditTextPreference
import androidx.preference.ListPreference
import androidx.preference.MultiSelectListPreference
import androidx.preference.Preference
import androidx.preference.PreferenceGroup
import androidx.preference.PreferenceManager
import androidx.preference.TwoStatePreference
import dalvik.system.PathClassLoader
import eu.kanade.tachiyomi.network.GET
import eu.kanade.tachiyomi.network.JavaScriptEngine
import eu.kanade.tachiyomi.network.NetworkHelper
import eu.kanade.tachiyomi.network.NetworkPreferences
import eu.kanade.tachiyomi.network.awaitSuccess
import eu.kanade.tachiyomi.source.ConfigurableSource
import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.source.SourceFactory
import eu.kanade.tachiyomi.source.model.Filter
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.source.model.SChapter
import eu.kanade.tachiyomi.source.model.SManga
import eu.kanade.tachiyomi.source.online.HttpSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromByteArray
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNames
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.protobuf.ProtoBuf
import kotlinx.serialization.protobuf.ProtoNumber
import nl.adaptivity.xmlutil.serialization.XML
import org.json.JSONArray
import org.json.JSONObject
import tachiyomi.core.common.preference.AndroidPreferenceStore
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.InjektScope
import uy.kohesive.injekt.api.addSingleton
import uy.kohesive.injekt.api.addSingletonFactory
import uy.kohesive.injekt.registry.default.DefaultRegistrar
import java.io.File
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutionException
import java.util.concurrent.FutureTask
import java.util.zip.CRC32
import java.util.zip.GZIPInputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** `apk` es el archivo de este motor; `dir`, su carpeta privada. */
class Motor(private val app: Application, private val apk: String, private val dir: File) {
    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false }
    private val context = MotorContext(app, apk)
    private val network by lazy {
        val prefs = AndroidPreferenceStore(app.getSharedPreferences("mihon", Context.MODE_PRIVATE))
        NetworkHelper(CoroutineScope(SupervisorJob() + Dispatchers.IO), context, NetworkPreferences(prefs, false))
    }
    private val exts = File(dir, "exts").apply { mkdirs() }
    private val pm = app.packageManager

    // lo último que dio cada fuente: conserva datos internos que algunas necesitan para el paso siguiente
    private val mangas = ConcurrentHashMap<String, SManga>()
    private val chapters = ConcurrentHashMap<String, SChapter>()

    init {
        Injekt = InjektScope(DefaultRegistrar()).apply {
            addSingleton(app)
            addSingleton<Context>(app)
            addSingleton(json)
            addSingleton<ProtoBuf>(ProtoBuf)
            addSingletonFactory { XML.v1 { policy { ignoreUnknownChildren(); autoPolymorphic = true } } }
            addSingletonFactory { network }
            addSingletonFactory { JavaScriptEngine(app) }
        }
    }

    /** Respuesta en JSON. */
    fun call(method: String, args: String): String = runBlocking(Dispatchers.IO) {
        val a = JSONObject(args)
        when (method) {
            "check" -> JSONObject().put("name", "Mihon")
            "repos" -> repos().fold(JSONArray()) { l, r -> l.put(JSONObject().put("url", r.url).put("name", r.name).put("web", r.web).put("key", r.key)) }
            "addRepo" -> addRepo(a.getString("url"))
            "removeRepo" -> { save(repos().filter { it.url != a.getString("url") }); true }
            "extensions" -> extensions(a.optBoolean("refresh"))
            "install" -> install(a.getString("id"))
            "uninstall" -> { val id = safe(a.getString("id")); File(exts, "$id.apk").delete(); adopted(adopted() - id); loaded = null; true }
            "others" -> others()
            "adopt" -> adopt(a.getJSONArray("ids").let { l -> (0 until l.length()).map(l::getString) })
            "pages" -> JSONObject().put("count", pagesOf(a).size)
            "web" -> web(a)
            "sources" -> loaded().fold(JSONArray()) { l, s ->
                l.put(JSONObject().put("id", s.source.id.toString()).put("name", s.source.name).put("lang", lang(s.source))
                    .put("latest", s.source.supportsLatest).put("nsfw", s.ext.nsfw).put("icon", icon(s.ext.id)).put("ext", s.ext.id).put("config", s.source is ConfigurableSource))
            }
            "filters" -> source(a.getString("source")).getFilterList().fold(JSONArray()) { l, f -> l.put(describe(f)) }
            "prefs" -> prefs(a.getString("source"))
            "setPref" -> setPref(a)
            "browse" -> browse(a)
            "details" -> details(a)
            else -> error("Método desconocido: $method")
        }.toString()
    }

    /** Ruta de un archivo temporal con la respuesta; quien llama lo borra. */
    fun file(method: String, args: String): String = runBlocking(Dispatchers.IO) {
        val a = JSONObject(args)
        val out = File.createTempFile("manga", null, File(app.cacheDir, "manga").apply { mkdirs() })
        try {
            when (method) {
                "chapter" -> chapter(a, out)
                "page" -> page(a, out)
                "image" -> out.writeBytes(image(a.getString("ref")))
                else -> error("Método desconocido: $method")
            }
        } catch (e: Throwable) {
            out.delete()
            throw e
        }
        out.path
    }

    // ---- Repositorios ----

    @Serializable
    private data class Repo(val url: String, val name: String, val web: String, val key: String, val legacy: Boolean, val list: String? = null)

    @Serializable
    private data class Offer(
        val id: String, val name: String, val lang: String, val version: String, val code: Long,
        val lib: Double, val nsfw: Boolean, val apk: String, val icon: String, val repo: String,
    )

    private val reposFile = File(dir, "repos.json")
    private val offersFile = File(dir, "extensiones.json")
    private fun repos(): List<Repo> = if (reposFile.exists()) json.decodeFromString(reposFile.readText()) else emptyList()
    private fun offers(): List<Offer> = if (offersFile.exists()) json.decodeFromString(offersFile.readText()) else emptyList()
    private fun save(list: List<Repo>) {
        write(reposFile, json.encodeToString(list))
        val urls = list.map { it.url }
        write(offersFile, json.encodeToString(offers().filter { it.repo in urls }))
    }
    private fun write(f: File, text: String) {
        val tmp = File(f.path + ".tmp")
        tmp.writeText(text)
        check(tmp.renameTo(f)) { "No se pudo guardar ${f.name}" }
    }

    private suspend fun fetch(url: String): ByteArray {
        val bytes = network.client.newCall(GET(url)).awaitSuccess().use { it.body.bytes() }
        val gzip = bytes.size > 2 && bytes[0] == 0x1f.toByte() && bytes[1] == 0x8b.toByte()
        return if (gzip) GZIPInputStream(bytes.inputStream()).use { it.readBytes() } else bytes
    }
    private inline fun <reified T> decode(bytes: ByteArray): T =
        if (bytes.firstOrNull() == '{'.code.toByte() || bytes.firstOrNull() == '['.code.toByte()) json.decodeFromString(bytes.decodeToString())
        else ProtoBuf.decodeFromByteArray(bytes)

    private suspend fun readRepo(url: String): Repo {
        var at = url
        var bytes = fetch(at)
        if (bytes.firstOrNull() == '['.code.toByte()) {
            require(at.endsWith("/index.min.json")) { "Esa dirección no es la de un repositorio de extensiones" }
            at = at.replace("/index.min.json", "/repo.json")
            bytes = fetch(at)
        }
        if (bytes.firstOrNull() == '{'.code.toByte()) {
            val o = JSONObject(bytes.decodeToString())
            if (o.has("meta")) {
                val next = o.optString("index_v2")
                if (next.isNotEmpty() && next != "null") return readRepo(next)
                val m = o.getJSONObject("meta")
                return Repo(at, m.getString("name"), m.optString("website"), m.getString("signingKeyFingerprint"), true)
            }
        }
        val s = try { decode<Store>(bytes) } catch (_: Exception) { error("Esa dirección no es la de un repositorio de extensiones") }
        return Repo(at, s.name, s.contact?.website.orEmpty(), s.signingKey, false, s.extensionListUrl)
    }
    private suspend fun addRepo(url: String): Any {
        val r = readRepo(url)
        val list = repos()
        list.find { it.key == r.key && it.url != r.url }?.let { error("Ya tienes ese repositorio como «${it.name}»") }
        save(list.filter { it.url != r.url } + r)
        return JSONObject().put("name", r.name)
    }
    private suspend fun readOffers(r: Repo): List<Offer> {
        if (r.legacy) {
            val base = r.url.removeSuffix("/repo.json")
            val list = JSONArray(fetch("$base/index.min.json").decodeToString())
            return (0 until list.length()).map { list.getJSONObject(it) }.map {
                val pkg = it.getString("pkg")
                val version = it.getString("version")
                Offer(pkg, it.getString("name").substringAfter("Tachiyomi: "), it.getString("lang"), version, it.getLong("code"),
                    version.substringBeforeLast('.').toDoubleOrNull() ?: 0.0, it.optInt("nsfw") == 1, "$base/apk/${it.getString("apk")}", "$base/icon/$pkg.png", r.url)
            }
        }
        val list = (if (r.list != null) decode<ExtList>(fetch(r.list)) else decode<Store>(fetch(r.url)).extensionList ?: ExtList()).extensions
        return list.map { e ->
            val langs = e.sources.map { oldLang(it.language) }.toSet()
            Offer(e.packageName, e.name, langs.singleOrNull() ?: "all", e.versionName, e.versionCode, e.extensionLib.toDoubleOrNull() ?: 0.0,
                e.contentWarning == Warning.MIXED || e.contentWarning == Warning.NSFW, e.resources.apkUrl, e.resources.iconUrl, r.url)
        }
    }

    // ---- Extensiones ----

    private class Installed(val id: String, val name: String, val version: String, val code: Long, val nsfw: Boolean, val classes: List<String>, val path: String, val keys: List<String>)
    private class Loaded(val source: Source, val ext: Installed)

    private fun safe(id: String) = id.also { require(Regex("[A-Za-z0-9_.]+").matches(it)) { "Identificador no válido" } }

    @Suppress("DEPRECATION")
    private val flags = PackageManager.GET_CONFIGURATIONS or PackageManager.GET_META_DATA or PackageManager.GET_SIGNATURES or
        (if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else 0)

    private fun info(f: File) = pm.getPackageArchiveInfo(f.path, flags)

    @Suppress("DEPRECATION")
    private fun signatures(p: PackageInfo): List<String> {
        val certs = if (Build.VERSION.SDK_INT >= 28) p.signingInfo?.let { if (it.hasMultipleSigners()) it.apkContentsSigners else it.signingCertificateHistory } else p.signatures
        return certs.orEmpty().map { c -> MessageDigest.getInstance("SHA-256").digest(c.toByteArray()).joinToString("") { "%02x".format(it) } }
    }
    private fun describe(p: PackageInfo, path: String): Installed {
        val meta = p.applicationInfo?.metaData
        require(meta != null && p.reqFeatures.orEmpty().any { it.name == "tachiyomi.extension" }) { "El archivo no es una extensión de Mihon" }
        val lib = meta.getFloat("tachiyomix.extensionLib").toString().toDouble()
        require(lib in LIBS) { "Esta extensión usa una versión ($lib) que el motor no admite" }
        val classes = meta.getString("tachiyomi.extension.class").orEmpty().split(";").map { it.trim() }.filter { it.isNotEmpty() }.map { if (it.startsWith(".")) p.packageName + it else it }
        require(classes.isNotEmpty()) { "La extensión está incompleta" }
        return Installed(p.packageName, meta.getString("tachiyomix.name") ?: p.packageName, p.versionName.orEmpty(), PackageInfoCompat.getLongVersionCode(p), meta.getInt("tachiyomix.contentWarning") > 0, classes, path, signatures(p))
    }
    private fun installed() = exts.listFiles { f -> f.name.endsWith(".apk") }.orEmpty()
        .mapNotNull { f -> runCatching { describe(info(f)!!, f.path) }.onFailure { android.util.Log.w("Lumbre", "Extensión ilegible: ${f.name}", it) }.getOrNull() }

    private fun best(list: List<Offer>) = list.filter { it.lib in LIBS }.groupBy { it.id }.mapValues { (_, l) -> l.maxBy { it.code } }

    // ---- Extensiones que ya instaló Mihon ----

    /** Las que se trajeron de Mihon, con la firma que se aceptó. Se copian: Lumbre no depende de que Mihon siga ahí. */
    private val adoptedFile = File(dir, "de-mihon.json")
    private fun adopted(): Map<String, String> = if (adoptedFile.exists()) json.decodeFromString(adoptedFile.readText()) else emptyMap()
    private fun adopted(m: Map<String, String>) = write(adoptedFile, json.encodeToString(m))
    private fun shared(id: String): PackageInfo? = runCatching { pm.getPackageInfo(id, flags) }.getOrNull()
    private fun others(): JSONArray {
        val here = installed().associateBy { it.id }
        return pm.getInstalledPackages(PackageManager.GET_CONFIGURATIONS).filter { p -> p.reqFeatures.orEmpty().any { it.name == "tachiyomi.extension" } }
            .mapNotNull { p -> shared(p.packageName)?.let { x -> runCatching { describe(x, x.applicationInfo!!.sourceDir) }.getOrNull() } }
            .fold(JSONArray()) { l, e -> l.put(JSONObject().put("id", e.id).put("name", e.name).put("version", e.version).put("nsfw", e.nsfw).put("installed", e.id in here).put("known", repos().any { r -> r.owns(e) })) }
    }
    private fun Repo.owns(e: Installed) = key.replace(":", "").let { k -> e.keys.any { it.equals(k, true) } }
    /** Copia una extensión del sistema. `key`: la firma que debe llevar, si ya se había aceptado. */
    private fun copy(id: String, key: String?): String {
        val p = shared(safe(id)) ?: error("La extensión ya no está instalada en Mihon"); val tmp = File(exts, "$id.part")
        try {
            File(p.applicationInfo!!.sourceDir).copyTo(tmp, true)
            val x = info(tmp) ?: error("La extensión está dañada"); val e = describe(x, tmp.path)
            require(e.id == id && e.keys.isNotEmpty() && (key == null || key in e.keys)) { "La firma ha cambiado. No se ha copiado." }
            val old = installed().firstOrNull { it.id == id }
            if (old != null && (old.code >= e.code || old.keys.none { it in e.keys })) return old.keys.first()
            tmp.setReadOnly() // Android 14 no carga código que se pueda modificar
            check(tmp.renameTo(File(exts, "$id.apk"))) { "No se pudo guardar la extensión" }
            return e.keys.first()
        } finally { tmp.delete() }
    }
    private fun adopt(ids: List<String>): JSONObject {
        val now = adopted().toMutableMap(); val bad = JSONArray()
        for (id in ids) try { now[id] = copy(id, null) } catch (e: Exception) { android.util.Log.w("Lumbre", "No se pudo traer $id", e); bad.put(id) }
        adopted(now); loaded = null
        // lo que no se deja cargar no sirve de nada aquí
        val live = loaded().map { it.ext.id }.toSet(); for (id in ids) if (id in now && id !in live) bad.put(id)
        return JSONObject().put("n", ids.size - bad.length()).put("bad", bad)
    }
    /** Si Mihon actualizó alguna de las traídas, se toma su versión. */
    private fun follow() {
        for ((id, key) in adopted()) { val mine = info(File(exts, "$id.apk")); val p = shared(id) ?: continue
            if (mine != null && PackageInfoCompat.getLongVersionCode(p) > PackageInfoCompat.getLongVersionCode(mine)) try { copy(id, key) } catch (e: Exception) { android.util.Log.w("Lumbre", "Extensión $id", e) } }
    }

    private suspend fun extensions(refresh: Boolean): JSONArray {
        if (refresh) {
            follow(); loaded = null
            val old = offers()
            val problems = mutableListOf<Throwable>()
            // un repositorio que no responde conserva lo último que ofreció
            val list = repos().flatMap { r -> runCatching { readOffers(r) }.getOrElse { problems += it; old.filter { o -> o.repo == r.url } } }
            if (list.isEmpty()) problems.firstOrNull()?.let { throw it }
            write(offersFile, json.encodeToString(list))
        }
        val here = installed().associateBy { it.id }
        val offered = best(offers())
        val out = JSONArray()
        val live = offers().mapTo(HashSet()) { it.repo }
        for (id in here.keys + offered.keys) {
            val i = here[id]
            // obsoleta: su repositorio responde y ya no la ofrece. Si falta el repositorio solo se queda sin actualizaciones
            val home = i != null && repos().any { r -> r.owns(i) && r.url in live }
            val o = offered[id]
            out.put(JSONObject().put("id", id).put("name", o?.name ?: i!!.name).put("lang", o?.lang ?: "all").put("version", i?.version ?: o!!.version)
                .put("nsfw", o?.nsfw ?: i!!.nsfw).put("installed", i != null).put("update", i != null && o != null && o.code > i.code)
                .put("obsolete", o == null && home).put("alone", o == null && !home).put("icon", icon(id)).put("repo", o?.repo ?: ""))
        }
        return out
    }

    private suspend fun install(id: String): Boolean {
        val offer = best(offers())[id] ?: error("La extensión ya no está en ningún repositorio")
        val repo = repos().first { it.url == offer.repo }
        val target = File(exts, "${safe(id)}.apk")
        val tmp = File(exts, "$id.part")
        try {
            tmp.writeBytes(fetch(offer.apk))
            val p = info(tmp) ?: error("La extensión llegó dañada")
            require(p.packageName == id) { "El repositorio entregó una extensión distinta" }
            // la firma demuestra que la hizo quien publica el repositorio
            require(signatures(p).any { it.equals(repo.key.replace(":", ""), true) }) { "La firma no es la del repositorio. No se ha instalado." }
            describe(p, tmp.path)
            if (target.exists()) {
                val old = info(target)
                require(old == null || PackageInfoCompat.getLongVersionCode(p) >= PackageInfoCompat.getLongVersionCode(old)) { "La versión instalada es más nueva" }
            }
            tmp.setReadOnly() // Android 14 no carga código que se pueda modificar
            check(tmp.renameTo(target)) { "No se pudo guardar la extensión" }
        } finally {
            tmp.delete()
        }
        loaded = null
        loaded().none { it.ext.id == id } && error("La extensión no se pudo cargar")
        return true
    }

    @Volatile private var loaded: List<Loaded>? = null

    @Synchronized
    private fun loaded(): List<Loaded> = loaded ?: run { if (!followed) { followed = true; follow() }; installed().flatMap { load(it) } }.also { loaded = it }
    private var followed = false

    private fun load(e: Installed): List<Loaded> =
        try {
            val loader = LastLoader(e.path, javaClass.classLoader!!)
            e.classes.flatMap {
                when (val o = Class.forName(it, false, loader).getDeclaredConstructor().newInstance()) {
                    is Source -> listOf(o)
                    is SourceFactory -> o.createSources()
                    else -> error("Clase inesperada")
                }
            }.map { Loaded(it, e) }
        } catch (t: Throwable) {
            android.util.Log.e("Lumbre", "No se pudo cargar ${e.id}", t)
            emptyList()
        }

    /** Vuelve a crear las fuentes de una extensión: muchas leen sus ajustes una sola vez. */
    @Synchronized
    private fun reload(id: String) {
        loaded = loaded().flatMap { l -> if (l.source.id.toString() == id) listOf(l.ext) else emptyList() }.firstOrNull()?.let { e -> loaded().filter { it.ext.id != e.id } + load(e) } ?: loaded
    }

    private fun source(id: String) = loaded().find { it.source.id.toString() == id }?.source
        ?: error("Falta la extensión de esta fuente. Instálala en Extensiones.")

    // ---- Filtros de búsqueda ----

    private fun describe(f: Any?): JSONObject {
        val o = JSONObject()
        when (f) {
            is Filter.Header -> o.put("type", "header")
            is Filter.Separator -> o.put("type", "separator")
            is Filter.Select<*> -> o.put("type", "select").put("value", f.state).put("values", JSONArray(f.values.map { it.toString() }))
            is Filter.Text -> o.put("type", "text").put("value", f.state)
            is Filter.CheckBox -> o.put("type", "check").put("value", f.state)
            is Filter.TriState -> o.put("type", "tri").put("value", f.state)
            is Filter.Sort -> o.put("type", "sort").put("values", JSONArray(f.values.toList()))
                .put("value", f.state?.let { JSONObject().put("index", it.index).put("ascending", it.ascending) } ?: JSONObject.NULL)
            is Filter.Group<*> -> o.put("type", "group").put("filters", f.state.fold(JSONArray()) { l, x -> l.put(describe(x)) })
        }
        return o.put("name", (f as? Filter<*>)?.name.orEmpty())
    }

    /** `at` es la posición del filtro; con dos números, la del grupo y la de dentro. */
    private fun apply(filters: List<Any?>, change: JSONObject) {
        val at = change.getJSONArray("at")
        var f = filters.getOrNull(at.getInt(0))
        if (at.length() > 1) f = (f as? Filter.Group<*>)?.state?.getOrNull(at.getInt(1))
        when (f) {
            is Filter.Select<*> -> f.state = change.getInt("value")
            is Filter.Text -> f.state = change.getString("value")
            is Filter.CheckBox -> f.state = change.getBoolean("value")
            is Filter.TriState -> f.state = change.getInt("value")
            is Filter.Sort -> f.state = change.getJSONObject("value").let { Filter.Sort.Selection(it.getInt("index"), it.getBoolean("ascending")) }
            else -> error("Los filtros de esta fuente han cambiado. Pulsa «Restablecer».")
        }
    }

    // ---- Ajustes de cada fuente: los describe con las piezas de androidx.preference, que piden el hilo principal ----

    private fun <T> onMain(f: () -> T): T {
        val task = FutureTask { f() }
        Handler(Looper.getMainLooper()).post(task)
        try { return task.get() } catch (e: ExecutionException) { throw e.cause ?: e }
    }
    private fun screen(id: String): List<Preference> {
        val s = source(id) as? ConfigurableSource ?: return emptyList()
        val manager = PreferenceManager(ScreenContext(app, context.own ?: error("Sin recursos")))
        manager.sharedPreferencesName = "source_$id" // el mismo sitio donde los lee la extensión
        val root = manager.createPreferenceScreen(manager.context)
        s.setupPreferenceScreen(root)
        val out = mutableListOf<Preference>()
        fun walk(g: PreferenceGroup) { for (i in 0 until g.preferenceCount) g.getPreference(i).let { out += it; if (it is PreferenceGroup) walk(it) } }
        walk(root)
        return out
    }
    private fun prefs(id: String): JSONArray {
        app.getSharedPreferences("source_$id", Context.MODE_PRIVATE).all // que el archivo no se lea en el hilo principal
        return onMain { describe(screen(id)) }
    }
    private fun describe(list: List<Preference>): JSONArray {
        val out = JSONArray()
        list.forEachIndexed { i, p ->
            if (!p.isVisible) return@forEachIndexed
            val o = JSONObject().put("at", i).put("title", p.title?.toString().orEmpty()).put("enabled", p.isEnabled)
            var summary = p.summary
            when (p) {
                is PreferenceGroup -> o.put("type", "title")
                is TwoStatePreference -> {
                    o.put("type", "check").put("value", p.isChecked)
                    (if (p.isChecked) p.summaryOn else p.summaryOff)?.takeIf { it.isNotEmpty() }?.let { summary = it }
                }
                is EditTextPreference -> o.put("type", "text").put("value", p.text.orEmpty())
                is ListPreference -> o.put("type", "select").put("value", p.value ?: JSONObject.NULL).put("values", texts(p.entryValues)).put("names", texts(p.entries))
                is MultiSelectListPreference -> o.put("type", "multi").put("value", JSONArray(p.values.toList())).put("values", texts(p.entryValues)).put("names", texts(p.entries))
                else -> o.put("type", "note")
            }
            out.put(o.put("summary", summary?.toString().orEmpty()))
        }
        return out
    }
    private fun texts(l: Array<CharSequence>?) = JSONArray(l.orEmpty().map { it.toString() })

    private fun setPref(a: JSONObject): JSONArray {
        val id = a.getString("source")
        onMain {
            val p = screen(id).getOrNull(a.getInt("at"))
            require(p != null && p.title?.toString().orEmpty() == a.getString("title")) { "Los ajustes de la fuente han cambiado. Ábrelos otra vez." }
            val v: Any = when (p) {
                is TwoStatePreference -> a.getBoolean("value")
                is MultiSelectListPreference -> a.getJSONArray("value").let { l -> (0 until l.length()).mapTo(HashSet()) { l.getString(it) } }
                else -> a.getString("value")
            }
            // la extensión puede rechazar el valor
            if (p.callChangeListener(v)) when (p) {
                is TwoStatePreference -> p.isChecked = v as Boolean
                is EditTextPreference -> p.text = v as String
                is ListPreference -> p.value = v as String
                is MultiSelectListPreference -> p.values = (v as Set<*>).mapTo(HashSet()) { it.toString() }
                else -> {}
            }
            Unit
        }
        reload(id)
        return prefs(id)
    }

    // ---- Lectura ----

    private fun icon(id: String) = "icon $id"
    private fun lang(s: Source) = oldLang(s.language)
    private fun oldLang(l: String) = when (l) { "mul" -> "all"; "und" -> "other"; else -> l }

    private suspend fun browse(a: JSONObject): JSONObject {
        val id = a.getString("source")
        val s = source(id)
        val page = a.getInt("page")
        val r = when (a.getString("type")) {
            "latest" -> s.getLatestUpdates(page)
            "search" -> {
                val filters = s.getFilterList()
                a.optJSONArray("filters")?.let { l -> for (i in 0 until l.length()) apply(filters, l.getJSONObject(i)) }
                s.getSearchManga(page, a.optString("query"), filters)
            }
            else -> s.getPopularManga(page)
        }
        val items = JSONArray()
        for (m in r.mangas) {
            mangas["$id:${m.url}"] = m
            items.put(JSONObject().put("url", m.url).put("title", m.title).put("cover", cover(id, m)).also { o -> others(m)?.let { o.put("alt", it) }; m.author?.takeIf { it.isNotEmpty() }?.let { o.put("author", it) } })
        }
        return JSONObject().put("items", items).put("more", r.hasNextPage)
    }
    /** Sus otros nombres, si la extensión es de las que los dan. */
    private fun others(m: SManga): JSONArray? = runCatching { m.altTitles }.getOrNull()?.filter { it.isNotBlank() }?.takeIf { it.isNotEmpty() }?.let { JSONArray(it) }
    /** Las extensiones nuevas dan el número como texto («19a» es el primer trozo del 19); las demás, como siempre. */
    private fun number(c: SChapter): Double {
        val n = c.chapter_number.toDouble().takeIf { it.isFinite() } ?: -1.0; if (n >= 0) return n
        val x = Regex("(\\d+(?:\\.\\d+)?)([a-i])?").matchEntire(runCatching { c.number }.getOrNull() ?: return n) ?: return n
        return x.groupValues[1].toDouble() + (x.groupValues[2].firstOrNull()?.takeIf { '.' !in x.groupValues[1] }?.let { (it - 'a' + 1) / 10.0 } ?: 0.0)
    }
    private fun cover(source: String, m: SManga) = m.thumbnail_url?.takeIf { it.isNotEmpty() }?.let { "cover $source $it" }

    private fun memo(text: String?): JsonObject? = text?.takeIf { it.isNotEmpty() }?.let { json.decodeFromString<JsonObject>(it) }

    @Suppress("DEPRECATION")
    private suspend fun details(a: JSONObject): JSONObject {
        val id = a.getString("source")
        val s = source(id)
        val url = a.getString("url")
        val told = { k: String -> a.optString(k).ifEmpty { null } }
        // lo que ya se sabe, como lo da Mihon: hay extensiones que cuentan con ello
        val plain = { SManga.create().also { it.url = url; it.title = a.optString("title"); it.author = told("author"); it.artist = told("artist"); it.description = told("description"); it.genre = ""
            it.thumbnail_url = told("cover")?.removePrefix("cover $id ")?.takeIf { x -> x.startsWith("http") }; memo(a.optString("memo"))?.let { m -> it.memo = m } } }
        val known = mangas["$id:$url"] ?: plain(); var whole = true
        val update = try { s.getMangaUpdate(known, emptyList(), fetchDetails = true, fetchChapters = true) } catch (e: RuntimeException) {
            // un fallo de la extensión al leer la ficha no tiene por qué dejar sin capítulos. A una web que ha contestado con un error no se le insiste
            if (e is kotlinx.coroutines.CancellationException || generateSequence<Throwable>(e) { it.cause }.take(6).any { it is java.io.IOException || it.message.orEmpty().contains("HTTP") || it.message.orEmpty().contains("cloudflare", true) }) throw e
            android.util.Log.w("Lumbre", "La extensión falla con la ficha: solo capítulos", e); whole = false
            try { s.getMangaUpdate(plain(), emptyList(), fetchDetails = false, fetchChapters = true).also { require(it.chapters().isNotEmpty()) } } catch (x: kotlinx.coroutines.CancellationException) { throw x } catch (_: Exception) { throw e }
        }
        val m = update.manga()
        val list = update.chapters()
        // las fuentes no siempre repiten la dirección y el título en la ficha
        runCatching { m.url }.onFailure { m.url = url }
        if (m.title.isEmpty()) m.title = known.title
        if (m.thumbnail_url == null) m.thumbnail_url = known.thumbnail_url
        mangas["$id:$url"] = m
        val out = JSONArray()
        for (c in list) {
            chapters["$id:$url#${c.url}"] = c
            out.put(JSONObject().put("url", c.url).put("name", c.name).put("number", number(c))
                .put("date", c.date_upload).put("group", c.scanlator).apply { if (c.memo.isNotEmpty()) put("memo", c.memo.toString()) })
        }
        // sin la ficha no se dice nada de ella: lo que ya se supiera se conserva
        if (!whole) return JSONObject().put("title", known.title).put("chapters", out)
        return JSONObject().put("title", m.title).put("author", m.author).put("artist", m.artist).put("description", m.description)
            .put("genres", JSONArray(m.genres)).put("status", STATUS[m.status]).put("cover", cover(id, m)).put("chapters", out)
            .apply { if (m.memo.isNotEmpty()) put("memo", m.memo.toString()); others(m)?.let { put("alt", it) } }
    }

    // ---- Capítulos página a página, para leer sin bajarlos enteros ----

    private val lists = java.util.Collections.synchronizedMap(object : LinkedHashMap<String, Pair<Long, List<Page>>>(16, .75f, true) { override fun removeEldestEntry(e: Map.Entry<String, Pair<Long, List<Page>>>) = size > 8 })
    private suspend fun pagesOf(a: JSONObject): List<Page> {
        val id = a.getString("source"); val url = a.getString("url"); val key = "$id:${a.getString("manga")}#$url"
        // las direcciones de las imágenes caducan en algunas webs: al reintentar se piden otra vez, pero una vez para todas las que fallen juntas
        val asked = System.currentTimeMillis(); if (!a.optBoolean("fresh")) lists[key]?.let { return it.second }
        return listing.getOrPut(key) { Mutex() }.withLock {
            lists[key]?.takeIf { !a.optBoolean("fresh") || it.first > asked - 5000 }?.let { return it.second }
            askPages(id, url, key, a).also { lists[key] = System.currentTimeMillis() to it }
        }
    }
    private val listing = ConcurrentHashMap<String, Mutex>()
    private suspend fun askPages(id: String, url: String, key: String, a: JSONObject): List<Page> {
        val s = source(id) as? HttpSource ?: error("Esta fuente no se puede leer")
        val c = chapters[key] ?: SChapter.create().also { it.url = url; it.name = a.optString("name"); memo(a.optString("memo"))?.let { m -> it.memo = m } }
        return s.getPageList(c).also { require(it.isNotEmpty()) { "La fuente no devolvió ninguna página" } }
    }
    private suspend fun page(a: JSONObject, out: File) {
        val s = source(a.getString("source")) as HttpSource; val p = pagesOf(a).getOrNull(a.getInt("i")) ?: error("Esa página ya no está")
        if (p.imageUrl.isNullOrEmpty()) p.imageUrl = s.getImageUrl(p)
        s.getImage(p).use { r -> out.outputStream().use { r.body.byteStream().copyTo(it) } }
        require(imageType(out.inputStream().use { i -> ByteArray(64).let { b -> b.copyOf(maxOf(0, i.read(b))) } }) != null) { "La web no ha enviado una imagen" }
    }
    /** Dónde abrir un capítulo en su web, y con qué navegador se presenta la fuente. */
    private fun web(a: JSONObject): JSONObject {
        val s = source(a.getString("source")) as? HttpSource ?: error("Esta fuente no tiene web")
        val m = SManga.create().also { it.url = a.getString("manga"); it.title = "" }
        val url = runCatching { a.optString("url").ifEmpty { null }?.let { u -> s.getChapterUrl(SChapter.create().also { it.url = u; it.name = "" }) } }.getOrNull() ?: runCatching { s.getMangaUrl(m) }.getOrNull() ?: s.baseUrl
        return JSONObject().put("url", url).put("agent", s.headers["User-Agent"] ?: network.defaultUserAgentProvider())
    }

    private suspend fun chapter(a: JSONObject, out: File) {
        val id = a.getString("source")
        val s = source(id) as? HttpSource ?: error("Esta fuente no se puede descargar")
        val url = a.getString("url")
        val c = chapters["$id:${a.getString("manga")}#$url"]
            ?: SChapter.create().also { it.url = url; it.name = a.optString("name"); memo(a.optString("memo"))?.let { m -> it.memo = m } }
        val pages = s.getPageList(c)
        require(pages.isNotEmpty()) { "La fuente no devolvió ninguna página" }
        val tmp = File(out.path + ".d").apply { mkdirs() }
        try {
            val turn = Semaphore(3)
            coroutineScope {
                pages.mapIndexed { i, p ->
                    async {
                        turn.withPermit {
                            suspend fun get() {
                                if (p.imageUrl.isNullOrEmpty()) p.imageUrl = s.getImageUrl(p)
                                s.getImage(p).use { r -> File(tmp, "$i").outputStream().use { r.body.byteStream().copyTo(it) } }
                            }
                            try { get() } catch (_: java.io.IOException) { get() } // un segundo intento por página
                        }
                    }
                }.awaitAll()
            }
            ZipOutputStream(out.outputStream().buffered()).use { zip ->
                zip.setMethod(ZipOutputStream.STORED) // las imágenes ya están comprimidas
                for (i in pages.indices) {
                    val data = File(tmp, "$i").readBytes()
                    val type = imageType(data) ?: error("La página ${i + 1} no es una imagen")
                    zip.putNextEntry(ZipEntry("%04d.%s".format(i + 1, type)).apply {
                        size = data.size.toLong(); compressedSize = size; crc = CRC32().apply { update(data) }.value
                        time = 315532800000 // fecha fija: el mismo capítulo da siempre el mismo archivo
                    })
                    zip.write(data)
                    zip.closeEntry()
                }
            }
        } finally {
            tmp.deleteRecursively()
        }
    }
    private fun imageType(b: ByteArray): String? {
        fun has(at: Int, s: String) = b.size > at + s.length && s.indices.all { b[at + it].toInt() == s[it].code }
        return when {
            b.size < 12 -> null
            b[0] == 0xff.toByte() && b[1] == 0xd8.toByte() -> "jpg"
            has(1, "PNG") -> "png"
            has(0, "GIF8") -> "gif"
            has(0, "RIFF") && has(8, "WEBP") -> "webp"
            has(4, "ftypavi") -> "avif"
            has(4, "JXL ") || b[0] == 0xff.toByte() && b[1] == 0x0a.toByte() -> "jxl"
            else -> null
        }
    }

    private suspend fun image(ref: String): ByteArray {
        val p = ref.split(" ", limit = 3)
        if (p[0] == "icon") return fetch(best(offers())[p[1]]?.icon ?: error("Sin icono"))
        val s = source(p[1]) as? HttpSource ?: error("Sin portada")
        return s.client.newCall(GET(p[2], s.headers)).awaitSuccess().use { it.body.bytes() }
    }

    private companion object {
        val LIBS = listOf(1.6)
        val STATUS = mapOf(1 to "En publicación", 2 to "Terminado", 3 to "Con licencia", 4 to "Publicación terminada", 5 to "Cancelado", 6 to "En pausa", 7 to "Abandonado", 8 to "Anunciado")
    }
}

/** Contexto de Lumbre con los textos de este motor, que no están entre los recursos de la app. */
@Suppress("DEPRECATION")
private class MotorContext(base: Context, apk: String) : ContextWrapper(base) {
    val own: Resources? = base.packageManager.getPackageArchiveInfo(apk, 0)?.applicationInfo?.let {
        it.sourceDir = apk
        it.publicSourceDir = apk
        runCatching { base.packageManager.getResourcesForApplication(it) }.getOrNull()
    }
    private val mixed = object : Resources(base.assets, base.resources.displayMetrics, base.resources.configuration) {
        override fun getText(id: Int): CharSequence = try { own!!.getText(id) } catch (_: Exception) { super.getText(id) }
    }
    override fun getResources(): Resources = mixed
    override fun getApplicationContext(): Context = this
}

/** Para dibujar ajustes: recursos y tema de este motor, porque los números de recurso de Lumbre son otros. */
private class ScreenContext(base: Context, private val own: Resources) : ContextWrapper(base) {
    private val look = own.newTheme()
    override fun getResources(): Resources = own
    override fun getAssets() = own.assets
    override fun getTheme(): Resources.Theme = look
}

/** Busca cada clase en el sistema, luego en la extensión y al final en el motor. */
private class LastLoader(path: String, private val motor: ClassLoader) : PathClassLoader(path, null, motor) {
    private val boot = Any::class.java.classLoader!!
    override fun loadClass(name: String, resolve: Boolean): Class<*> = findLoadedClass(name)
        ?: try { boot.loadClass(name) } catch (_: ClassNotFoundException) {
            try { findClass(name) } catch (_: ClassNotFoundException) { motor.loadClass(name) }
        }
    override fun getResource(name: String): URL? = findResource(name) ?: motor.getResource(name)
}

// ---- Formato de los repositorios ----

@Serializable
private data class Store(
    @ProtoNumber(1) val name: String,
    @ProtoNumber(3) val signingKey: String,
    @ProtoNumber(4) val contact: Contact? = null,
    @ProtoNumber(101) val extensionList: ExtList? = null,
    @ProtoNumber(102) val extensionListUrl: String? = null,
)

@Serializable
private data class Contact(@ProtoNumber(1) val website: String = "")

@Serializable
private data class ExtList(@ProtoNumber(1) val extensions: List<Ext> = emptyList())

@Serializable
private data class Ext(
    @ProtoNumber(1) val name: String,
    @ProtoNumber(2) val packageName: String,
    @ProtoNumber(3) val resources: Files,
    @ProtoNumber(4) val extensionLib: String,
    @ProtoNumber(5) val versionCode: Long,
    @ProtoNumber(6) val versionName: String,
    @ProtoNumber(7) val contentWarning: Warning = Warning.UNSPECIFIED,
    @ProtoNumber(8) val sources: List<Src> = emptyList(),
)

@Serializable
private data class Files(@ProtoNumber(1) val apkUrl: String, @ProtoNumber(2) val iconUrl: String = "")

@Serializable
private data class Src(@ProtoNumber(1) val id: Long, @ProtoNumber(2) val name: String, @ProtoNumber(3) val language: String = "all")

@OptIn(ExperimentalSerializationApi::class)
@Serializable
private enum class Warning {
    @ProtoNumber(0) @JsonNames("CONTENT_WARNING_UNSPECIFIED") UNSPECIFIED,
    @ProtoNumber(1) @JsonNames("CONTENT_WARNING_SAFE") SAFE,
    @ProtoNumber(2) @JsonNames("CONTENT_WARNING_MIXED") MIXED,
    @ProtoNumber(3) @JsonNames("CONTENT_WARNING_NSFW") NSFW,
}
