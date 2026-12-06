package nl.endless.translator

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** Native whisper.cpp (see app/src/main/cpp). */
object WhisperLib {
    val available: Boolean = runCatching { System.loadLibrary("utwhisper") }.isSuccess

    private external fun nativeInit(path: String): Long
    private external fun nativeFree(handle: Long)
    private external fun nativeTranscribe(handle: Long, pcm: FloatArray, candidates: Array<String>, threads: Int): String

    private var handle = 0L
    private var loadedPath = ""

    @Synchronized
    fun load(path: String): Boolean {
        if (handle != 0L && loadedPath == path) return true
        if (handle != 0L) nativeFree(handle)
        handle = nativeInit(path)
        loadedPath = if (handle != 0L) path else ""
        return handle != 0L
    }

    data class Result(val lang: String, val prob: Float, val text: String)

    @Synchronized
    fun transcribe(pcm: FloatArray, candidates: List<String>): Result {
        val threads = Runtime.getRuntime().availableProcessors().coerceIn(2, 4)
        val raw = nativeTranscribe(handle, pcm, candidates.toTypedArray(), threads)
        val parts = raw.split('\n', limit = 3)
        if (parts[0] == "ERR") throw IOException(parts.getOrElse(2) { "whisper error" })
        return Result(parts[0], parts.getOrNull(1)?.toFloatOrNull() ?: 0f, parts.getOrElse(2) { "" })
    }

    @Synchronized
    fun release() {
        if (handle != 0L) nativeFree(handle)
        handle = 0L
        loadedPath = ""
    }
}

enum class WhisperModel(val file: String, val label: String, val sizeMb: Int) {
    TINY("ggml-tiny-q5_1.bin", "Snel (tiny)", 31),
    BASE("ggml-base-q5_1.bin", "Normaal (base)", 57),
    SMALL("ggml-small-q5_1.bin", "Nauwkeurig (small)", 181);

    val url get() = "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/$file"
    fun localFile(ctx: Context) = File(File(ctx.filesDir, "whisper"), file)
    fun isDownloaded(ctx: Context) = localFile(ctx).let { it.exists() && it.length() > 1_000_000 }

    suspend fun download(ctx: Context, onProgress: (Int) -> Unit) = withContext(Dispatchers.IO) {
        val dst = localFile(ctx)
        dst.parentFile?.mkdirs()
        val tmp = File(dst.path + ".part")
        val c = URL(url).openConnection() as HttpURLConnection
        c.instanceFollowRedirects = true
        c.connectTimeout = 15000
        c.readTimeout = 30000
        try {
            if (c.responseCode !in 200..299) throw IOException("download HTTP ${c.responseCode}")
            val total = c.contentLengthLong
            var done = 0L
            var lastPct = -1
            c.inputStream.use { input ->
                tmp.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        done += n
                        if (total > 0) {
                            val pct = (done * 100 / total).toInt()
                            if (pct != lastPct) {
                                lastPct = pct
                                withContext(Dispatchers.Main) { onProgress(pct) }
                            }
                        }
                    }
                }
            }
            if (!tmp.renameTo(dst)) throw IOException("kon model niet opslaan")
        } finally {
            c.disconnect()
            tmp.delete()
        }
    }
}

/**
 * Listens with its own microphone (or is fed audio by Superhoren), cuts the stream into
 * utterances with a simple energy-based voice detector and lets Whisper determine the
 * language (among [candidates]) and the text of each utterance. Works offline, also on
 * Android versions without spoken-language detection.
 */
class WhisperListener(private val listener: SpeechEngine.Listener) {

    private val main = Handler(Looper.getMainLooper())
    private var scope: CoroutineScope? = null
    private var segments: Channel<FloatArray>? = null
    @Volatile private var paused = false
    @Volatile private var running = false
    @Volatile var candidates: List<String> = listOf("nl", "en")
    private var recordThread: Thread? = null

    // voice activity detection state (16 kHz)
    private var noise = 400.0
    private var inSpeech = false
    private var silenceFrames = 0
    private var speechFrames = 0
    private val pre = ArrayDeque<ShortArray>()
    private val current = ArrayList<ShortArray>()

    val isRunning get() = running

    /** ownMic = false: audio comes from [feed] (Superhoren). */
    @SuppressLint("MissingPermission")
    fun start(candidates: List<String>, ownMic: Boolean = true) {
        stop()
        this.candidates = candidates
        running = true
        paused = false
        resetVad()
        val ch = Channel<FloatArray>(capacity = 4)
        segments = ch
        val sc = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        scope = sc
        sc.launch {
            for (seg in ch) {
                main.post { listener.onPartial("⏳ herkennen…") }
                try {
                    val r = WhisperLib.transcribe(seg, this@WhisperListener.candidates)
                    val text = cleanup(r.text)
                    main.post {
                        listener.onPartial("")
                        if (text.isNotEmpty() && running) listener.onFinal(text, r.lang)
                    }
                } catch (e: Exception) {
                    main.post { listener.onSpeechStatus("Whisper: ${e.message}") }
                }
            }
        }
        if (ownMic) {
            recordThread = Thread({ recordLoop() }, "whisper-mic").also { it.start() }
        }
    }

    fun stop() {
        running = false
        recordThread?.join(500)
        recordThread = null
        segments?.close()
        segments = null
        scope?.cancel()
        scope = null
    }

    fun pause() {
        paused = true
        resetVad()
    }

    fun resume() {
        paused = false
    }

    @SuppressLint("MissingPermission")
    private fun recordLoop() {
        val rate = 16000
        val minBuf = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val rec = try {
            AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, rate, AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT, max(minBuf, rate))
        } catch (e: Exception) {
            main.post { listener.onSpeechStatus("Microfoon niet beschikbaar: ${e.message}"); listener.onStopped() }
            return
        }
        if (rec.state != AudioRecord.STATE_INITIALIZED) {
            rec.release()
            main.post { listener.onSpeechStatus("Microfoon niet beschikbaar."); listener.onStopped() }
            return
        }
        rec.startRecording()
        val frame = ShortArray(320) // 20 ms
        try {
            while (running) {
                val n = rec.read(frame, 0, frame.size)
                if (n > 0) feed(frame, n)
            }
        } finally {
            rec.stop()
            rec.release()
        }
    }

    /** Feed 16 kHz mono PCM. Called from the mic thread or by Superhoren. */
    private val acc = ShortArray(320)
    private var accN = 0

    fun feed(data: ShortArray, n: Int) {
        if (!running) return
        var i = 0
        while (i < n) {
            val len = min(320 - accN, n - i)
            System.arraycopy(data, i, acc, accN, len)
            accN += len
            i += len
            if (accN == 320) {
                processFrame(acc.copyOf())
                accN = 0
            }
        }
    }

    private fun processFrame(f: ShortArray) {
        var sum = 0.0
        for (s in f) sum += s.toDouble() * s
        val rms = sqrt(sum / f.size)
        main.post { listener.onLevel(((rms / 3000.0) * 12 - 2).toFloat()) }
        if (paused) return

        val threshold = max(noise * 2.8, 350.0)
        if (!inSpeech) {
            noise = noise * 0.97 + rms * 0.03
            pre.addLast(f)
            if (pre.size > 15) pre.removeFirst()            // 300 ms pre-roll
            if (rms > threshold) {
                speechFrames++
                if (speechFrames >= 3) {                      // 60 ms above threshold
                    inSpeech = true
                    silenceFrames = 0
                    current.clear()
                    current.addAll(pre)
                    pre.clear()
                    main.post { listener.onPartial("🎙️ …") }
                }
            } else speechFrames = 0
        } else {
            current.add(f)
            if (rms < threshold * 0.8) silenceFrames++ else silenceFrames = 0
            val tooLong = current.size >= 50 * 20                 // 20 s
            if (silenceFrames >= 40 || tooLong) {                // 800 ms silence
                val frames = current.size - silenceFrames
                if (frames >= 20) emit(current)                  // at least 400 ms speech
                else main.post { listener.onPartial("") }
                inSpeech = false
                speechFrames = 0
                current.clear()
            }
        }
    }

    private fun emit(frames: List<ShortArray>) {
        val total = frames.sumOf { it.size }
        val pcm = FloatArray(total)
        var k = 0
        for (fr in frames) for (s in fr) pcm[k++] = s / 32768f
        if (segments?.trySend(pcm)?.isSuccess != true) {
            main.post { listener.onSpeechStatus("Whisper loopt achter, zin overgeslagen (kies een sneller model).") }
        }
    }

    private fun resetVad() {
        inSpeech = false
        silenceFrames = 0
        speechFrames = 0
        pre.clear()
        current.clear()
    }

    private fun cleanup(t: String): String {
        val s = t.replace(Regex("\\[[^]]*]|\\([^)]*\\)|\\*[^*]*\\*"), "").trim()
        if (s.length < 2) return ""
        val low = s.lowercase()
        // well-known Whisper hallucinations on noise/silence
        val junk = listOf(
            "ondertiteling", "ondertiteld door", "bedankt voor het kijken", "tv gelderland",
            "thanks for watching", "thank you for watching", "subtitles by", "amara.org",
            "untertitel", "sous-titres", "subtítulos",
        )
        if (junk.any { low.contains(it) }) return ""
        if (low == "you" || low == "thank you." || low == "bye." || low == "." ) return ""
        return s
    }
}
