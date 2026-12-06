package nl.endless.translator

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale
import java.util.UUID

/** Text-to-speech; tells the caller when it starts/stops talking so the mic can pause. */
class Speaker(
    context: Context,
    private val onSpeakingStart: () -> Unit,
    private val onSpeakingDone: () -> Unit,
) : TextToSpeech.OnInitListener {

    private val main = Handler(Looper.getMainLooper())
    private val tts = TextToSpeech(context.applicationContext, this)
    private var ready = false
    private var pending = 0
    var rate: Float = 1f
        set(value) {
            field = value
            if (ready) tts.setSpeechRate(value)
        }

    override fun onInit(status: Int) {
        ready = status == TextToSpeech.SUCCESS
        if (!ready) return
        tts.setSpeechRate(rate)
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {}
            override fun onDone(utteranceId: String?) { main.post { finishOne() } }
            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) { main.post { finishOne() } }
            override fun onStop(utteranceId: String?, interrupted: Boolean) { main.post { finishOne() } }
        })
    }

    /** Returns false when no voice for this language is installed. */
    fun speak(text: String, lang: Lang): Boolean {
        if (!ready || text.isBlank()) return false
        val r = tts.setLanguage(Locale.forLanguageTag(lang.speechTag))
        if (r < TextToSpeech.LANG_AVAILABLE) return false
        pending++
        if (pending == 1) onSpeakingStart()
        val res = tts.speak(text, TextToSpeech.QUEUE_ADD, null, UUID.randomUUID().toString())
        if (res != TextToSpeech.SUCCESS) {
            finishOne()
            return false
        }
        return true
    }

    fun stop() {
        if (!ready) return
        tts.stop()
        if (pending > 0) {
            pending = 0
            onSpeakingDone()
        }
    }

    private fun finishOne() {
        if (pending == 0) return
        pending--
        if (pending == 0) onSpeakingDone()
    }

    fun shutdown() {
        tts.stop()
        tts.shutdown()
    }
}
