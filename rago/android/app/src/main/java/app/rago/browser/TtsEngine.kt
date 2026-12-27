package app.rago.browser

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.Voice
import java.util.Locale

/**
 * Text-to-speech wrapper (reader Listen button, page Listen, scan results).
 * Voice/rate/pitch come from prefs (same keys as the web release).
 */
class TtsEngine(context: Context) : TextToSpeech.OnInitListener {

    private var tts: TextToSpeech? = null
    @Volatile private var ready = false

    init {
        tts = TextToSpeech(context.applicationContext, this)
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            ready = true
            applyPrefs()
        }
    }

    private fun applyPrefs() {
        val voiceName = RagoPrefs.str("ttsVoice")
        val voice = tts?.voices?.firstOrNull { it.name == voiceName }
        if (voice != null) tts?.voice = voice
        tts?.setSpeechRate(RagoPrefs.float("ttsRate", 1f).coerceIn(0.5f, 2f))
        tts?.setPitch(RagoPrefs.float("ttsPitch", 1f).coerceIn(0.5f, 1.5f))
    }

    fun voices(): List<Voice> = tts?.voices?.toList() ?: emptyList()

    /** Speak [text] now (interrupting). Safe to call before init finishes. */
    fun speak(text: String) {
        val clean = text.replace(Regex("\\s+"), " ").trim()
        if (clean.isEmpty() || tts == null) return
        applyPrefs()
        tts?.speak(clean.take(4000), TextToSpeech.QUEUE_FLUSH, null, "rago-tts")
    }

    fun stop() { tts?.stop() }

    val isReady: Boolean get() = ready

    fun shutdown() {
        tts?.stop(); tts?.shutdown(); tts = null; ready = false
    }

    companion object {
        fun defaultLocale(): Locale = Locale.getDefault()
    }
}
