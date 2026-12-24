package lumbre.nucleo

import okhttp3.Credentials
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.w3c.dom.Element
import java.io.File
import java.net.URLDecoder
import java.util.concurrent.TimeUnit
import javax.xml.parsers.DocumentBuilderFactory

/** El servidor no deja entrar: no tiene sentido reintentar. */
class Denied(m: String) : Exception(m)

val HTTP: OkHttpClient by lazy { OkHttpClient.Builder().connectTimeout(20, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).writeTimeout(60, TimeUnit.SECONDS).build() }

/** WebDAV: Nextcloud, ownCloud, Koofr, un NAS… (como app/js/sync/webdav.js, pero los libros no pasan enteros por la memoria). */
class WebDav(url: String, user: String, pass: String, private val http: OkHttpClient = HTTP) : Driver {
    val base = url.trimEnd('/') + "/Lumbre/"
    val auth = Credentials.basic(user, pass, Charsets.UTF_8)
    private val octets = "application/octet-stream".toMediaType()

    private fun <T> ask(method: String, path: String, body: RequestBody? = null, ok: Set<Int> = setOf(200, 201, 204, 207), depth: String? = null, read: (Response) -> T): T {
        val r = Request.Builder().url(base + path).header("Authorization", auth).header("User-Agent", "Lumbre").method(method, body)
        depth?.let { r.header("Depth", it) }
        return http.newCall(r.build()).execute().use {
            when (it.code) {
                in ok -> read(it)
                401, 403 -> throw Denied("El servidor rechazó el usuario o la contraseña")
                429 -> throw Denied("El servidor pide esperar. Suele pasar tras varias contraseñas incorrectas: revísala y prueba dentro de una hora.")
                507 -> throw Exception("No queda espacio en el servidor")
                else -> throw Exception("El servidor respondió ${it.code} a $method")
            }
        }
    }
    override fun init() { for (d in listOf("", "state/", "books/", "covers/")) ask("MKCOL", d, ok = setOf(200, 201, 204, 301, 405)) {} } // 405: ya existe

    private fun find(path: String, props: String, depth: String): List<Element> {
        val xml = """<?xml version="1.0"?><d:propfind xmlns:d="DAV:"><d:prop>$props</d:prop></d:propfind>"""
        val bytes = ask("PROPFIND", path, xml.toRequestBody("application/xml".toMediaType()), depth = depth) { it.body!!.bytes() }
        val f = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
            runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) } // el analizador de Android no lo conoce
        }
        val list = f.newDocumentBuilder().parse(bytes.inputStream()).getElementsByTagNameNS("DAV:", "response")
        return (0 until list.length).map { list.item(it) as Element }
    }
    private fun Element.dav(n: String) = getElementsByTagNameNS("DAV:", n).item(0)?.textContent

    override fun list(dir: String) = find("$dir/", "<d:getetag/><d:getlastmodified/><d:getcontentlength/><d:resourcetype/>", "1")
        .filter { it.getElementsByTagNameNS("DAV:", "collection").length == 0 }
        .map { Remote(URLDecoder.decode(it.dav("href")!!.trim().replace("+", "%2B"), "UTF-8").substringAfterLast('/'), it.dav("getetag")?.ifEmpty { null } ?: it.dav("getlastmodified"), it.dav("getcontentlength")?.toLongOrNull()) }
        .filter { it.name.isNotEmpty() }
    /** Los valores negativos significan «sin límite» o «no se sabe». */
    override fun space() = find("", "<d:quota-available-bytes/>", "0").firstOrNull()?.dav("quota-available-bytes")?.trim()?.toLongOrNull()?.takeIf { it >= 0 }
    override fun get(path: String) = ask("GET", path) { it.body!!.bytes() }
    override fun download(path: String, to: File) = ask("GET", path) { r -> to.outputStream().use { r.body!!.byteStream().copyTo(it) }; Unit }
    override fun put(path: String, body: ByteArray) = ask("PUT", path, body.toRequestBody(octets)) {}
    override fun upload(path: String, from: File) = ask("PUT", path, from.asRequestBody(octets)) {}
    override fun del(path: String) = ask("DELETE", path, ok = setOf(200, 204, 404)) {}
}
