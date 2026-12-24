package lumbre.nucleo

import kotlinx.serialization.json.*
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.File

/** El acceso caducó: hay que volver a autorizar. */
class Expired(m: String) : Exception(m)
private const val OAUTH = "https://oauth2.googleapis.com"
private const val GOOGLE = "https://www.googleapis.com"
private val JSON_TYPE = "application/json".toMediaType()
private fun form(vararg p: Pair<String, String>) = FormBody.Builder().apply { p.forEach { (k, v) -> add(k, v) } }.build()
private fun post(http: OkHttpClient, url: String, body: RequestBody): Pair<Int, JsonObject> = http.newCall(Request.Builder().url(url).post(body).build()).execute().use { it.code to (runCatching { JSON.parseToJsonElement(it.body!!.string()).jsonObject }.getOrNull() ?: JsonObject(emptyMap())) }

/** Google Drive con el flujo «para dispositivos» y el permiso drive.file: solo ve lo que crea Lumbre (app/js/sync/drive.js). */
class Drive(private val clientId: String, private val clientSecret: String, private val refreshToken: String, private val http: OkHttpClient = HTTP) : Driver {
    class Code(val device: String, val user: String, val page: String, val every: Long, val until: Long)
    private var token = ""; private var expires = 0L
    private val folders = HashMap<String, String>(); private val files = HashMap<String, HashMap<String, String>>()

    private fun auth(): String {
        if (System.currentTimeMillis() < expires) return token
        val (code, d) = post(http, "$OAUTH/token", form("client_id" to clientId, "client_secret" to clientSecret, "refresh_token" to refreshToken, "grant_type" to "refresh_token"))
        token = d.str("access_token") ?: throw if (d.str("error") == "invalid_grant") Expired("El acceso a Google Drive caducó. Renuévalo en «Sincronización».") else Exception(d.str("error") ?: "Google respondió $code")
        expires = System.currentTimeMillis() + (d.long("expires_in") - 120) * 1000; return token
    }
    private fun <T> ask(method: String, url: String, body: RequestBody? = null, ok: Set<Int> = setOf(200, 201, 204), read: (Response) -> T): T =
        http.newCall(Request.Builder().url(if (url.startsWith("http")) url else GOOGLE + url).header("Authorization", "Bearer ${auth()}").method(method, body).build()).execute().use { if (it.code !in ok) throw Exception("Google Drive respondió ${it.code}"); read(it) }
    private fun json(r: Response) = JSON.parseToJsonElement(r.body!!.string()).jsonObject
    private fun find(q: String): List<JsonObject> {
        val out = ArrayList<JsonObject>(); var next: String? = null
        do {
            val u = "$GOOGLE/drive/v3/files".toHttpUrl().newBuilder().addQueryParameter("q", "$q and trashed=false").addQueryParameter("fields", "nextPageToken,files(id,name,md5Checksum,modifiedTime,size)").addQueryParameter("orderBy", "createdTime").addQueryParameter("pageSize", "1000")
            next?.let { u.addQueryParameter("pageToken", it) }
            val d = ask("GET", u.build().toString(), read = ::json); out += d.objs("files"); next = d.str("nextPageToken")
        } while (next != null)
        return out
    }
    private fun folder(name: String, parent: String): String = find("name='$name' and '$parent' in parents and mimeType='application/vnd.google-apps.folder'").firstOrNull()?.str("id")
        ?: ask("POST", "/drive/v3/files?fields=id", JsonObject(mapOf("name" to j(name), "parents" to j(listOf(parent)), "mimeType" to j("application/vnd.google-apps.folder"))).toString().toRequestBody(JSON_TYPE), read = ::json).str("id")!!
    override fun init() { if ("covers" in folders) return; val top = folder("Lumbre", "root"); for (d in listOf("state", "books", "covers")) folders[d] = folder(d, top) }
    override fun list(dir: String): List<Remote> {
        if (dir !in folders) init()
        val l = find("'${folders[dir]}' in parents"); files[dir] = l.associateTo(HashMap()) { it.str("name")!! to it.str("id")!! }
        return l.map { Remote(it.str("name")!!, it.str("md5Checksum") ?: it.str("modifiedTime"), it.str("size")?.toLongOrNull()) }
    }
    private fun idOf(path: String): String? { val (dir, name) = path.split('/', limit = 2); if (dir !in files) list(dir); return files[dir]!![name] }
    override fun space(): Long? = (ask("GET", "/drive/v3/about?fields=storageQuota", read = ::json)["storageQuota"] as? JsonObject)?.let { q -> q.str("limit")?.toLongOrNull()?.let { it - (q.str("usage")?.toLongOrNull() ?: 0) } }
    private fun <T> open(path: String, read: (Response) -> T): T = ask("GET", "/drive/v3/files/${idOf(path) ?: throw Exception("El archivo aún no está en Google Drive")}?alt=media", read = read)
    override fun get(path: String): ByteArray = open(path) { it.body!!.bytes() }
    override fun download(path: String, to: File) = open(path) { r -> to.outputStream().use { r.body!!.byteStream().copyTo(it) }; Unit }
    private fun send(path: String, body: RequestBody) {
        val id = idOf(path); val (dir, name) = path.split('/', limit = 2)
        val about = if (id != null) JsonObject(emptyMap()) else JsonObject(mapOf("name" to j(name), "parents" to j(listOf(folders[dir]!!))))
        val to = ask(if (id != null) "PATCH" else "POST", "/upload/drive/v3/files${if (id != null) "/$id" else ""}?uploadType=resumable&fields=id", about.toString().toRequestBody(JSON_TYPE)) { it.header("Location") } ?: throw Exception("Google Drive no aceptó la subida")
        files[dir]!![name] = ask("PUT", to, body, read = ::json).str("id")!!
    }
    override fun put(path: String, body: ByteArray) = send(path, body.toRequestBody())
    override fun upload(path: String, from: File) = send(path, from.asRequestBody())
    override fun del(path: String) { val id = idOf(path) ?: return; ask("DELETE", "/drive/v3/files/$id", ok = setOf(200, 204, 404)) {}; val (dir, name) = path.split('/', limit = 2); files[dir]!!.remove(name) }

    companion object {
        fun requestCode(clientId: String, http: OkHttpClient = HTTP): Code {
            val (code, d) = post(http, "$OAUTH/device/code", form("client_id" to clientId, "scope" to "https://www.googleapis.com/auth/drive.file"))
            if (code != 200) throw Exception(if (d.str("error") == "invalid_client") "Google no reconoce ese ID de cliente" else d.str("error_description") ?: d.str("error") ?: "Google respondió $code")
            return Code(d.str("device_code")!!, d.str("user_code")!!, d.str("verification_url")!!, d.long("interval").coerceAtLeast(5), System.currentTimeMillis() + d.long("expires_in") * 1000)
        }
        /** Una consulta: el permiso definitivo, o null si aún no se ha aprobado. */
        fun poll(clientId: String, secret: String, c: Code, http: OkHttpClient = HTTP): String? {
            if (System.currentTimeMillis() > c.until) throw Exception("El código caducó")
            val (_, d) = post(http, "$OAUTH/token", form("client_id" to clientId, "client_secret" to secret, "device_code" to c.device, "grant_type" to "urn:ietf:params:oauth:grant-type:device_code"))
            d.str("refresh_token")?.let { return it }
            return when (d.str("error")) { "authorization_pending", "slow_down" -> null; "access_denied" -> throw Exception("No se concedió el permiso"); else -> throw Exception(d.str("error_description") ?: d.str("error") ?: "Google no respondió") }
        }
    }
}
