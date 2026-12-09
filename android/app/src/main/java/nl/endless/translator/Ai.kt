package nl.endless.translator

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** Native llama.cpp (module :llm) – a small language model that runs on the phone itself. */
object LlmLib {
    val available: Boolean = runCatching { System.loadLibrary("utllama") }.isSuccess

    interface Progress { fun onProgress(textSoFar: ByteArray): Boolean }

    private external fun nativeLoad(path: String, nCtx: Int, threads: Int): Long
    private external fun nativeFree(handle: Long)
    private external fun nativeCancel(handle: Long)
    private external fun nativeGenerate(handle: Long, system: ByteArray, user: ByteArray, maxTokens: Int, temperature: Float, progress: Progress?): ByteArray

    private var handle = 0L
    private var loadedPath = ""

    @Synchronized
    fun load(path: String): Boolean {
        if (handle != 0L && loadedPath == path) return true
        if (handle != 0L) nativeFree(handle)
        val threads = Runtime.getRuntime().availableProcessors().coerceIn(2, 6)
        handle = nativeLoad(path, 4096, threads)
        loadedPath = if (handle != 0L) path else ""
        return handle != 0L
    }

    /** Blocking; call from a background thread. [onText] receives the text written so far. */
    fun generate(system: String, user: String, maxTokens: Int, onText: (String) -> Boolean): String {
        val h = synchronized(this) { handle }
        if (h == 0L) throw IOException("model niet geladen")
        val out = nativeGenerate(h, system.toByteArray(), user.toByteArray(), maxTokens, 0.3f, object : Progress {
            override fun onProgress(textSoFar: ByteArray) = onText(String(textSoFar, Charsets.UTF_8))
        })
        val text = String(out, Charsets.UTF_8)
        if (text.startsWith("ERR:")) throw IOException(text.removePrefix("ERR:"))
        return text
    }

    fun cancel() { val h = handle; if (h != 0L) nativeCancel(h) }

    @Synchronized
    fun release() {
        if (handle != 0L) nativeFree(handle)
        handle = 0L
        loadedPath = ""
    }
}

/** Ungated instruct models (Qwen2.5, Apache 2.0) that handle Dutch reasonably well. */
enum class LlmModel(val repo: String, val file: String, val label: String, val sizeMb: Int) {
    SMALL("Qwen/Qwen2.5-0.5B-Instruct-GGUF", "qwen2.5-0.5b-instruct-q4_k_m.gguf", "Snel (0.5B)", 400),
    MEDIUM("Qwen/Qwen2.5-1.5B-Instruct-GGUF", "qwen2.5-1.5b-instruct-q4_k_m.gguf", "Goed (1.5B)", 1100),
    LARGE("Qwen/Qwen2.5-3B-Instruct-GGUF", "qwen2.5-3b-instruct-q4_k_m.gguf", "Beter (3B)", 2000);

    val url get() = "https://huggingface.co/$repo/resolve/main/$file"
    fun localFile(ctx: Context) = File(File(ctx.filesDir, "llm"), file)
    fun isDownloaded(ctx: Context) = localFile(ctx).let { it.exists() && it.length() > 50_000_000 }
}

enum class AiEngine(val label: String) { RULES("Regels (direct)"), PHONE("Telefoon-AI"), OLLAMA("PC (Ollama)") }

/** Download with progress (0..100) into [dst], via a temporary .part file. */
suspend fun downloadFile(url: String, dst: File, onProgress: (Int) -> Unit) = withContext(Dispatchers.IO) {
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
                val buf = ByteArray(128 * 1024)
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
        if (!tmp.renameTo(dst)) throw IOException("kon bestand niet opslaan")
    } finally {
        c.disconnect()
        tmp.delete()
    }
}
