package lumbre.app.lector

import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import androidx.compose.runtime.*
import kotlinx.coroutines.*
import lumbre.app.Lumbre
import lumbre.nucleo.j
import lumbre.nucleo.num
import lumbre.nucleo.str
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/** La voz del sistema. Se enciende al usarla y se apaga al cerrar el libro. */
class Habla private constructor(private val t: TextToSpeech) {
    private val waiting = ConcurrentHashMap<String, CompletableDeferred<Boolean>>(); private var n = 0
    init { t.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
        override fun onStart(id: String) {}
        override fun onDone(id: String) { waiting.remove(id)?.complete(true) }
        @Deprecated("") override fun onError(id: String) { waiting.remove(id)?.complete(false) }
        override fun onStop(id: String, interrupted: Boolean) { waiting.remove(id)?.complete(false) }
    }) }
    fun voices(): List<Voice> = runCatching { t.voices?.filter { "notInstalled" !in it.features.orEmpty() }?.sortedWith(compareBy({ it.locale.toLanguageTag() }, { it.name })) }.getOrNull().orEmpty()
    /** Dice una frase; devuelve false si se interrumpe. */
    suspend fun say(text: String, voice: String, lang: String, rate: Float): Boolean {
        val v = voices().firstOrNull { it.name == voice }
        if (v != null) t.voice = v else t.language = (if (lang.isEmpty()) Locale.getDefault() else Locale.forLanguageTag(lang)).takeIf { t.isLanguageAvailable(it) >= 0 } ?: Locale.getDefault()
        t.setSpeechRate(rate); val id = "${n++}"; val d = CompletableDeferred<Boolean>(); waiting[id] = d
        if (t.speak(text.take(3000), TextToSpeech.QUEUE_FLUSH, null, id) != TextToSpeech.SUCCESS) { waiting.remove(id); return false }
        return d.await()
    }
    fun stop() { t.stop(); waiting.values.forEach { it.complete(false) }; waiting.clear() }
    fun close() { stop(); t.shutdown() }
    companion object {
        suspend fun start(app: Lumbre): Habla {
            val ok = CompletableDeferred<Int>(); val t = TextToSpeech(app) { ok.complete(it) }
            if (withTimeoutOrNull(8000) { ok.await() } != TextToSpeech.SUCCESS) { t.shutdown(); throw Exception("Este teléfono no tiene ninguna voz instalada") }
            return Habla(t)
        }
    }
}

/** Lectura en voz alta: frase a frase, siguiendo el texto y pasando de sección sola. */
class Voz(private val l: Lector) {
    private var engine: Habla? = null
    private var job: Job? = null
    private var list: List<String> = emptyList(); private var at = 0
    var open by mutableStateOf(false); private set
    var playing by mutableStateOf(false); private set
    private suspend fun engine() = engine ?: Habla.start(l.s.app).also { engine = it }
    private suspend fun say(e: Habla, text: String): Boolean { val p = l.s.prefs.of("reading"); return e.say(text, p.str("ttsVoice") ?: "", l.motor.lang.ifEmpty { l.book.str("lang") ?: "" }, (p.num("ttsRate") ?: 1.0).toFloat()) }
    fun start() = l.s.task {
        engine(); val first = l.motor.speech(false).orEmpty()
        if (first.isEmpty()) return@task l.s.toast("Esta página no tiene texto que leer")
        list = first; at = 0; open = true; play()
    }
    private fun play() {
        job?.cancel(); playing = true
        job = l.s.task {
            val e = engine()
            while (true) {
                while (at < list.size) { l.motor.say(at); if (!say(e, list[at])) return@task stop(); at++ }
                list = l.motor.speech(true) ?: return@task stop(); at = 0
            }
        }
    }
    fun toggle() { if (playing) { playing = false; job?.cancel(); engine?.stop() } else play() }
    fun jump(d: Int) { job?.cancel(); engine?.stop(); at = (at + d).coerceIn(0, maxOf(0, list.size - 1)); play() }
    fun faster() { val v = listOf(.75, 1.0, 1.25, 1.5, 1.75, 2.0); val now = l.s.prefs.of("reading").num("ttsRate") ?: 1.0; l.s.prefs.save("reading", "ttsRate" to j(v[(v.indexOf(now) + 1) % v.size])); if (playing) jump(0) }
    fun stop() { job?.cancel(); engine?.stop(); if (open) l.motor.say(null); open = false; playing = false }
    /** Lee una selección; repetir ayuda a practicar idiomas. */
    fun repeat(text: String) = l.s.task { stop(); say(engine(), text) }
    fun close() { stop(); engine?.close(); engine = null }
}
