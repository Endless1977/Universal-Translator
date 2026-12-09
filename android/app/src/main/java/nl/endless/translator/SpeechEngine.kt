package nl.endless.translator

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer

/**
 * Continuous speech recognition on top of Android's SpeechRecognizer.
 * Restarts itself after every sentence, delivers partial results for live subtitles
 * and (Android 14+) the automatically detected spoken language.
 */
class SpeechEngine(private val context: Context, private val listener: Listener) {

    interface Listener {
        fun onPartial(text: String)
        fun onFinal(text: String, detectedTag: String?)
        fun onDetectedLanguage(tag: String)
        fun onLevel(rms: Float)
        fun onSpeechStatus(msg: String)
        fun onStopped()
    }

    /** language == null means: detect automatically among [candidates]. */
    data class Config(val language: Lang?, val candidates: List<Lang>, val preferOffline: Boolean, val dictation: Boolean = false)

    private val main = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    private var config: Config? = null
    private var active = false
    private var paused = false
    private var onDevice = false
    private var detectionEnabled = true
    private var detectedTag: String? = null

    fun start(cfg: Config) {
        stopInternal()
        config = cfg
        active = true
        paused = false
        detectionEnabled = true
        val onDeviceAvailable = Build.VERSION.SDK_INT >= 31 &&
            SpeechRecognizer.isOnDeviceRecognitionAvailable(context)
        if (!SpeechRecognizer.isRecognitionAvailable(context) && !onDeviceAvailable) {
            active = false
            listener.onSpeechStatus("Geen spraakherkenning gevonden. Installeer/activeer de Google-app of 'Spraakservices van Google'.")
            listener.onStopped()
            return
        }
        onDevice = cfg.preferOffline && onDeviceAvailable
        createRecognizer()
        listen()
    }

    fun stop() {
        active = false
        stopInternal()
    }

    /** Pause while our own text-to-speech is talking, so we don't translate ourselves. */
    fun pause() {
        if (!active || paused) return
        paused = true
        main.removeCallbacksAndMessages(null)
        recognizer?.cancel()
    }

    fun resume() {
        if (!active || !paused) return
        paused = false
        scheduleListen(200)
    }

    private fun stopInternal() {
        main.removeCallbacksAndMessages(null)
        recognizer?.let {
            it.cancel()
            it.destroy()
        }
        recognizer = null
    }

    private fun createRecognizer() {
        recognizer?.destroy()
        val r = if (onDevice && Build.VERSION.SDK_INT >= 31) {
            SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
        } else {
            SpeechRecognizer.createSpeechRecognizer(context)
        }
        r.setRecognitionListener(recognitionListener)
        recognizer = r
    }

    private fun scheduleListen(delayMs: Long) {
        main.postDelayed({ if (active && !paused) listen() }, delayMs)
    }

    private fun listen() {
        val cfg = config ?: return
        val primary = cfg.language ?: cfg.candidates.first()
        detectedTag = null
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, primary.speechTag)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
            if (onDevice) putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            if (cfg.dictation) {
                // Dictation: allow thinking pauses, and ask for punctuation/capitals (Android 13+).
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 2500L)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 2000L)
                if (Build.VERSION.SDK_INT >= 33) {
                    putExtra(EXTRA_ENABLE_FORMATTING, FORMATTING_OPTIMIZE_QUALITY)
                    putExtra(EXTRA_MASK_OFFENSIVE_WORDS, false)
                }
            }
            if (cfg.language == null && detectionEnabled && cfg.candidates.size > 1 &&
                Build.VERSION.SDK_INT >= 34
            ) {
                val tags = ArrayList(cfg.candidates.map { it.speechTag })
                putExtra(EXTRA_ENABLE_LANGUAGE_DETECTION, true)
                putExtra(EXTRA_LANGUAGE_DETECTION_ALLOWED_LANGUAGES, tags)
                putExtra(EXTRA_ENABLE_LANGUAGE_SWITCH, LANGUAGE_SWITCH_BALANCED)
                putExtra(EXTRA_LANGUAGE_SWITCH_ALLOWED_LANGUAGES, tags)
            }
        }
        try {
            recognizer?.startListening(intent)
        } catch (e: Exception) {
            listener.onSpeechStatus("Spraakfout: ${e.message}")
            scheduleListen(1000)
        }
    }

    private val recognitionListener = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) {}
        override fun onBeginningOfSpeech() {}
        override fun onRmsChanged(rmsdB: Float) {
            if (active && !paused) listener.onLevel(rmsdB)
        }
        override fun onBufferReceived(buffer: ByteArray?) {}
        override fun onEndOfSpeech() {}
        override fun onEvent(eventType: Int, params: Bundle?) {}

        override fun onPartialResults(partialResults: Bundle?) {
            if (!active || paused) return
            val text = partialResults
                ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                ?.firstOrNull()
            if (!text.isNullOrBlank()) listener.onPartial(text)
        }

        override fun onResults(results: Bundle?) {
            if (!active) return
            val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                ?.firstOrNull().orEmpty()
            val tag = results?.getString(KEY_DETECTED_LANGUAGE) ?: detectedTag
            if (text.isNotBlank()) listener.onFinal(text, tag)
            if (!paused) scheduleListen(60)
        }

        override fun onLanguageDetection(results: Bundle) {
            val tag = results.getString(KEY_DETECTED_LANGUAGE) ?: return
            detectedTag = tag
            listener.onDetectedLanguage(tag)
        }

        override fun onError(error: Int) {
            if (!active || paused) return
            when (error) {
                SpeechRecognizer.ERROR_NO_MATCH,
                SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> scheduleListen(60)

                SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> {
                    recognizer?.cancel()
                    scheduleListen(400)
                }

                SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> {
                    active = false
                    listener.onSpeechStatus("Geen toestemming voor de microfoon.")
                    listener.onStopped()
                }

                ERROR_LANGUAGE_NOT_SUPPORTED, ERROR_LANGUAGE_UNAVAILABLE -> {
                    if (onDevice) {
                        onDevice = false
                        listener.onSpeechStatus("Offline spraakpakket ontbreekt, ik schakel over op online herkenning.")
                        createRecognizer()
                        scheduleListen(200)
                    } else if (detectionEnabled && config?.language == null) {
                        detectionEnabled = false
                        listener.onSpeechStatus("Automatische taalherkenning wordt hier niet ondersteund; ik luister naar de eerste verwachte taal.")
                        scheduleListen(200)
                    } else {
                        listener.onSpeechStatus("Deze taal wordt niet ondersteund door de spraakherkenning.")
                        scheduleListen(2500)
                    }
                }

                SpeechRecognizer.ERROR_NETWORK,
                SpeechRecognizer.ERROR_NETWORK_TIMEOUT,
                SpeechRecognizer.ERROR_SERVER -> {
                    listener.onSpeechStatus("Netwerkfout bij spraakherkenning, opnieuw proberen…")
                    scheduleListen(1500)
                }

                else -> scheduleListen(400)
            }
        }
    }

    companion object {
        // String constants of API 34 (literals so the code also compiles/runs on older devices).
        private const val EXTRA_ENABLE_LANGUAGE_DETECTION = "android.speech.extra.ENABLE_LANGUAGE_DETECTION"
        private const val EXTRA_LANGUAGE_DETECTION_ALLOWED_LANGUAGES = "android.speech.extra.LANGUAGE_DETECTION_ALLOWED_LANGUAGES"
        private const val EXTRA_ENABLE_LANGUAGE_SWITCH = "android.speech.extra.ENABLE_LANGUAGE_SWITCH"
        private const val EXTRA_LANGUAGE_SWITCH_ALLOWED_LANGUAGES = "android.speech.extra.LANGUAGE_SWITCH_ALLOWED_LANGUAGES"
        private const val LANGUAGE_SWITCH_BALANCED = "balanced"
        private const val KEY_DETECTED_LANGUAGE = "detected_language"
        private const val EXTRA_ENABLE_FORMATTING = "android.speech.extra.ENABLE_FORMATTING"
        private const val FORMATTING_OPTIMIZE_QUALITY = "quality"
        private const val EXTRA_MASK_OFFENSIVE_WORDS = "android.speech.extra.MASK_OFFENSIVE_WORDS"
        private const val ERROR_LANGUAGE_NOT_SUPPORTED = 12
        private const val ERROR_LANGUAGE_UNAVAILABLE = 13
    }
}
