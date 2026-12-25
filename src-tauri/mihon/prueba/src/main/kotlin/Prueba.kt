@file:Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")

package eu.kanade.tachiyomi.extension.es.prueba

import androidx.preference.EditTextPreference
import androidx.preference.ListPreference
import androidx.preference.PreferenceScreen
import androidx.preference.SwitchPreferenceCompat
import eu.kanade.tachiyomi.network.GET
import eu.kanade.tachiyomi.source.ConfigurableSource
import eu.kanade.tachiyomi.source.model.Filter
import eu.kanade.tachiyomi.source.model.FilterList
import eu.kanade.tachiyomi.source.model.MangasPage
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.source.model.SChapter
import eu.kanade.tachiyomi.source.model.SManga
import eu.kanade.tachiyomi.source.online.HttpSource
import eu.kanade.tachiyomi.source.sourcePreferences
import okhttp3.Response

/** La misma web, con un capítulo más y solo el primer manga. */
class Segunda : Prueba() { override val name get() = "Fuente segunda"; override val baseUrl get() = "http://127.0.0.1:8099/b" }

/** Cada respuesta del servidor son líneas con campos separados por «|». */
open class Prueba : HttpSource(), ConfigurableSource {
    override val name get() = "Fuente de prueba" // sin guardar: la identidad de la fuente se calcula antes de que exista la clase hija
    override val lang get() = "es"
    override val baseUrl get() = "http://127.0.0.1:8099"
    override val supportsLatest = true

    private fun lines(r: Response) = r.use { it.body.string() }.lines().filter { it.isNotBlank() }.map { it.split("|") }

    override fun popularMangaRequest(page: Int) = GET("$baseUrl/lista/$page", headers)
    override fun latestUpdatesRequest(page: Int) = popularMangaRequest(page)
    override fun searchMangaRequest(page: Int, query: String, filters: FilterList) = GET("$baseUrl/busca/$query?f=" + filters.joinToString(",") { f ->
        when (f) {
            is Filter.Group<*> -> f.state.joinToString("") { (it as Genero).state.toString() }
            is Filter.Sort -> f.state!!.let { "${it.index}${it.ascending}" }
            else -> f.state.toString()
        }
    }, headers)

    private class Genero(name: String) : Filter.TriState(name)
    override fun getFilterList() = FilterList(
        Filter.Header("Filtros de prueba"),
        object : Filter.Select<String>("Estado", arrayOf("Todos", "Abierto")) {},
        object : Filter.CheckBox("Solo a color") {},
        object : Filter.Text("Autor") {},
        object : Filter.Sort("Orden", arrayOf("Título", "Fecha"), Selection(0, true)) {},
        object : Filter.Group<Genero>("Géneros", listOf("Acción", "Drama", "Humor", "Misterio").map { Genero(it) }) {},
    )

    // se leen una sola vez, como hacen muchas extensiones
    private val upper = sourcePreferences().getBoolean("mayusculas", false)
    private val mark = sourcePreferences().getString("marca", "").orEmpty() + sourcePreferences().getString("lado", "").orEmpty()
    override fun setupPreferenceScreen(screen: PreferenceScreen) {
        SwitchPreferenceCompat(screen.context).apply { key = "mayusculas"; title = "Títulos en mayúsculas"; summary = "Solo en la lista"; setDefaultValue(false) }.also(screen::addPreference)
        EditTextPreference(screen.context).apply { key = "marca"; title = "Marca"; setDefaultValue("") }.also(screen::addPreference)
        ListPreference(screen.context).apply { key = "lado"; title = "Lado"; entries = arrayOf("Ninguno", "Uno"); entryValues = arrayOf("", "1"); setDefaultValue(""); summary = "%s" }.also(screen::addPreference)
    }
    override fun popularMangaParse(response: Response): MangasPage {
        val more = response.header("X-Mas") == "1"
        return MangasPage(lines(response).map { (at, name) -> SManga.create().apply { url = at; title = (if (upper) name.uppercase() else name) + mark; thumbnail_url = "$baseUrl/pagina$at/0.png" } }, more)
    }
    override fun latestUpdatesParse(response: Response) = popularMangaParse(response)
    override fun searchMangaParse(response: Response) = popularMangaParse(response)

    /** Fallos de dentro, como los de una extensión que se ha quedado atrás: «1», al leer la ficha; «2», también los capítulos. */
    private fun trip(r: Response, all: Boolean) { val x = r.header("X-Nulo"); if (x == "2" || x == "1" && !all) throw NullPointerException("Attempt to invoke virtual method 'java.lang.Class java.lang.Object.getClass()' on a null object reference") }
    override fun mangaDetailsParse(response: Response) = SManga.create().apply {
        trip(response, false)
        author = "Autora de prueba"
        description = "Sinopsis de prueba."
        genre = "Aventura, Prueba"
        status = SManga.ONGOING
    }
    override fun chapterListParse(response: Response) = lines(response.also { trip(it, true) }).map { (at, title) ->
        SChapter.create().apply { url = at; name = title; chapter_number = at.substringAfterLast('/').toFloat(); date_upload = 1700000000000 }
    }
    override fun pageListParse(response: Response) = lines(response).mapIndexed { i, (at) -> Page(i, "", baseUrl + at) }
    override fun imageUrlParse(response: Response) = throw UnsupportedOperationException()
}
