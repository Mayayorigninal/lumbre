package lumbre.app.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import lumbre.app.lector.ReadingControls
import lumbre.app.lector.VoicePicker
import lumbre.nucleo.j
import lumbre.nucleo.str

@Composable
fun SettingsView(s: Estado) = Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).navigationBarsPadding()) {
    val app = s.prefs.of("app"); val p = s.prefs
    Section("Aspecto de la app") {
        Segment(listOf("system" to "Sistema", "light" to "Claro", "dark" to "Oscuro", "oled" to "OLED"), app.str("mode") ?: "system") { p.save("app", "mode" to j(it)) }
        Labeled("Color") { Dots(ACCENTS, app.str("accent") ?: "") { p.save("app", "accent" to j(it)) } }
    }
    Section("Lectura") {
        ReadingControls(s, all = true)
        Toggle("Pasar página con los botones de volumen", p.local("volumeKeys")) { p.saveLocal("volumeKeys" to j(it)) }
        VoicePicker(s)
    }
    Section("Diccionario") { DictSettings(s) }
    Section("Tipos de letra propios") { FontSettings(s) }
    Section("Libros de este dispositivo") {
        for ((k, t) in listOf("autoFind" to "Buscar libros nuevos al abrir Lumbre", "autoAdd" to "Añadirlos sin preguntar", "linkFiles" to "Leerlos desde su carpeta, sin copiarlos")) Toggle(t, p.local(k)) { p.saveLocal(k to j(it)) }
        Small("Sin copiarlos ocupan la mitad, pero si borras el archivo original el libro deja de poder abrirse en este dispositivo.")
        Line("Buscar libros ahora") { s.searchBooks() }
    }
    Section("Lumbre ${s.app.packageManager.getPackageInfo(s.app.packageName, 0).versionName}") { Small("Software libre con licencia GPL-3.0 o posterior. Usa foliate-js, PDFium, libarchive, OkHttp y, para el manga, código de Mihon.") }
}
