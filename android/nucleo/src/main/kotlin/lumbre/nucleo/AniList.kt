package lumbre.nucleo

import kotlinx.serialization.json.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.text.Normalizer
import kotlin.math.floor

/**
 * Progreso de lectura en AniList, en los dos sentidos (app/js/manga/anilist.js). Cada manga enlazado guarda
 * `track: { id, title, sent, seen }`: su número allí, lo último que se subió y lo último que se vio. Nunca rebaja lo que ya hay en AniList.
 */
class AniList(private val s: Store, private val api: String = "https://graphql.anilist.co", private val gap: Long = 2200) {
    class Expired(m: String) : Exception(m)
    /** { clientId, token, user: { id, name }, expired }. No se sincroniza ni entra en las copias. */
    fun account(): JsonObject? = s.local("anilist") as? JsonObject
    val ready get() = account().let { it != null && it.yes("token") && !it.yes("expired") }
    fun disconnect() { account()?.let { s.setLocal("anilist", JsonObject(mapOf("clientId" to (it["clientId"] ?: JsonNull)))) } }

    private fun ask(query: String, vars: JsonObject, token: String?): JsonObject {
        val body = JsonObject(mapOf("query" to j(query), "variables" to vars)).toString().toRequestBody("application/json".toMediaType())
        val (code, text) = try { HTTP.newCall(Request.Builder().url(api).header("Accept", "application/json").apply { if (token != null) header("Authorization", "Bearer $token") }.post(body).build()).execute().use { it.code to it.body!!.string() } }
            catch (e: java.io.IOException) { throw Exception("AniList no responde. Comprueba la conexión.", e) }
        if (code == 429) throw Exception("AniList pide esperar un minuto antes de seguir")
        val d = runCatching { JSON.parseToJsonElement(text).jsonObject }.getOrNull() ?: throw Exception("AniList respondió con el error $code"); val m = d.objs("errors").firstOrNull()?.str("message")
        if (code == 401 || m != null && Regex("invalid token|unauthorized", RegexOption.IGNORE_CASE).containsMatchIn(m)) throw Expired("AniList ya no acepta el acceso. Vuelve a conectar tu cuenta.")
        if (m != null || code >= 400) throw Exception("AniList: ${m ?: "error $code"}")
        return d["data"]!!.jsonObject
    }
    /** `code` es lo que muestra AniList tras autorizar. Devuelve el nombre de la cuenta. */
    fun connect(clientId: String, code: String): String {
        val user = ask("{Viewer{id name}}", JsonObject(emptyMap()), code.trim())["Viewer"]!!.jsonObject
        s.setLocal("anilist", JsonObject(mapOf("clientId" to j(clientId.trim()), "token" to j(code.trim()), "user" to user))); return user.str("name") ?: ""
    }

    private val turn = longArrayOf(0)
    class Media(val id: Long, val title: String, val names: List<String>, val chapters: Long, val year: Long)
    fun search(text: String): List<Media> = ask("query(\$s:String){Page(perPage:10){media(search:\$s,type:MANGA,format_not:NOVEL){id title{romaji english native} synonyms chapters startDate{year}}}}", JsonObject(mapOf("s" to j(text))), account()?.str("token"))["Page"]!!.jsonObject.objs("media").map { x ->
        val t = x["title"]!!.jsonObject; val names = listOfNotNull(t.str("english"), t.str("romaji"), t.str("native"))
        Media(x.long("id"), names.firstOrNull() ?: "", names + x.strs("synonyms"), x.long("chapters"), (x["startDate"] as? JsonObject)?.long("year") ?: 0)
    }
    /** Los demás nombres de un manga: por su número en AniList o, sin él, si alguno coincide del todo. No hace falta cuenta. */
    fun namesOf(titles: List<String>, id: Long = 0): List<String> {
        synchronized(turn) { val wait = turn[0] + gap - System.currentTimeMillis(); if (wait > 0) Thread.sleep(wait); turn[0] = System.currentTimeMillis() }
        if (id > 0) { val x = ask("query(\$i:Int){Media(id:\$i,type:MANGA){title{romaji english native} synonyms}}", JsonObject(mapOf("i" to j(id))), null)["Media"] as? JsonObject ?: return emptyList(); val t = x["title"] as? JsonObject; return listOfNotNull(t?.str("english"), t?.str("romaji"), t?.str("native")) + x.strs("synonyms") }
        val want = titles.map(::plain).filter { it.isNotEmpty() }.toSet(); return search(titles.first()).singleOrNull { x -> x.names.any { plain(it) in want } }?.names.orEmpty()
    }
    private fun plain(t: String) = Normalizer.normalize(t, Normalizer.Form.NFKD).replace(Regex("\\p{M}+"), "").lowercase().replace(Regex("[^\\p{L}\\p{N}]+"), "")
    private fun patch(id: String, track: JsonObject) { s.get("mangas", id)?.takeIf { !it.deleted }?.let { s.put("mangas", it.with("track" to track)) } }
    fun link(id: String, x: Media?) = patch(id, if (x == null) JsonObject(mapOf("off" to j(true))) else JsonObject(mapOf("id" to j(x.id), "title" to j(x.title), "sent" to j(0), "seen" to j(0))))
    /** Enlaza solo lo que coincide por completo con una única ficha. Devuelve los que necesitan ayuda. */
    fun linkAll(onStep: (Int, Int) -> Unit = { _, _ -> }): List<Rec> {
        val list = s.live("mangas").filter { it["track"] !is JsonObject }; val unsure = ArrayList<Rec>()
        for ((i, m) in list.withIndex()) {
            onStep(i, list.size); if (i > 0) Thread.sleep(gap)
            val want = plain(m.str("title") ?: ""); val same = if (want.isEmpty()) emptyList() else search(m.str("title")!!).filter { x -> x.names.any { plain(it) == want } }
            if (same.size == 1) link(m.id, same[0]) else unsure += m
        }
        return unsure
    }

    /** AniList cuenta capítulos enteros: el 12.5 vale como 12. */
    private fun progress(m: Rec): Long {
        val read = m.strs("read").toHashSet(); val books = s.booksOf(m.id).associateBy { it.str("chapter") }
        return m.objs("chapters").filter { (it.num("number") ?: 0.0) > 0 && isRead(it, read, books[it.str("url")]) }.maxOfOrNull { floor(it.num("number")!!).toLong() } ?: 0
    }
    /** Iguala los dos lados. */
    @Synchronized fun sync() {
        val a = account() ?: return; if (!ready) return
        val tracked = s.live("mangas").filter { (it["track"] as? JsonObject)?.yes("id") == true }.map { it.id }; if (tracked.isEmpty()) return
        val token = a.str("token")
        try {
            val lists = ask("query(\$u:Int){MediaListCollection(userId:\$u,type:MANGA){lists{entries{mediaId progress status}}}}", JsonObject(mapOf("u" to (a["user"]!!.jsonObject["id"]!!))), token)["MediaListCollection"]!!.jsonObject.objs("lists")
            val there = lists.flatMap { it.objs("entries") }.associateBy { it.long("mediaId") } // las listas propias repiten entradas
            for (id in tracked) {
                val m = s.get("mangas", id)?.takeIf { !it.deleted } ?: continue; val t = m["track"] as? JsonObject ?: continue; if (!t.yes("id")) continue
                val e = there[t.long("id")]; val remote = e?.long("progress") ?: 0; val mine = progress(m); var seen = remote; var sent = t.long("sent")
                val read = if (remote > t.long("seen") && remote > mine) m.objs("chapters").filter { (it.num("number") ?: 0.0).let { n -> n > 0 && n <= remote } }.mapNotNull { it.str("url") } else emptyList()
                // «sent» evita volver a subir lo que alguien rebajó a propósito en AniList
                if (mine > remote && mine > sent) {
                    val q = "mutation(\$m:Int,\$p:Int,\$s:MediaListStatus){SaveMediaListEntry(mediaId:\$m,progress:\$p,status:\$s){progress media{chapters}}}"
                    val status = e?.str("status")?.takeIf { it == "COMPLETED" || it == "REPEATING" } ?: "CURRENT"; val vars = { x: String -> JsonObject(mapOf("m" to j(t.long("id")), "p" to j(mine), "s" to j(x))) }
                    Thread.sleep(gap); val total = (ask(q, vars(status), token)["SaveMediaListEntry"]!!.jsonObject["media"] as? JsonObject)?.long("chapters") ?: 0; sent = mine; seen = mine
                    if (total in 1..mine && status == "CURRENT") { Thread.sleep(gap); ask(q, vars("COMPLETED"), token) }
                }
                if (read.isNotEmpty() || seen != t.long("seen") || sent != t.long("sent")) s.batch { s.get("mangas", id)?.takeIf { !it.deleted }?.let { cur -> // pudo cambiar mientras se esperaba
                    s.put("mangas", cur.with("track" to t.with("seen" to j(seen), "sent" to j(sent)), "read" to j((cur.strs("read") + read).distinct()))) } }
            }
        } catch (e: Expired) { s.setLocal("anilist", a.with("expired" to j(true))); throw e }
    }
    companion object {
        const val PIN = "https://anilist.co/api/v2/oauth/pin"; const val CLIENTS = "https://anilist.co/settings/developer"
        fun authUrl(id: String) = "https://anilist.co/api/v2/oauth/authorize?client_id=$id&response_type=token"
    }
}
