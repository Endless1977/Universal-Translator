package nl.endless.translator

import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.TranslatorOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import com.google.mlkit.nl.translate.Translator as MlTranslator

interface TextTranslator {
    suspend fun translate(text: String, from: Lang, to: Lang): String
}

/** Standalone: Google ML Kit, runs fully on the phone (models ~30 MB per language, downloaded once). */
class MlKitTranslator : TextTranslator {
    private val clients = HashMap<String, MlTranslator>()
    private val conditions = DownloadConditions.Builder().build()

    private fun client(from: Lang, to: Lang): MlTranslator {
        val s = TranslateLanguage.fromLanguageTag(from.code)
            ?: throw IllegalArgumentException("${from.name} wordt niet ondersteund door offline vertaling")
        val t = TranslateLanguage.fromLanguageTag(to.code)
            ?: throw IllegalArgumentException("${to.name} wordt niet ondersteund door offline vertaling")
        return clients.getOrPut("$s>$t") {
            Translation.getClient(
                TranslatorOptions.Builder().setSourceLanguage(s).setTargetLanguage(t).build()
            )
        }
    }

    suspend fun ensureModel(from: Lang, to: Lang) {
        if (from.code == to.code) return
        client(from, to).downloadModelIfNeeded(conditions).await()
    }

    override suspend fun translate(text: String, from: Lang, to: Lang): String {
        if (from.code == to.code) return text
        val c = client(from, to)
        c.downloadModelIfNeeded(conditions).await()
        return c.translate(text).await()
    }

    fun close() {
        clients.values.forEach { it.close() }
        clients.clear()
    }
}

/** Optional: translate through Ollama on the PC (same Wi-Fi). */
class OllamaTranslator(baseUrl: String, private val model: String) : TextTranslator {
    private val base = normalize(baseUrl)

    override suspend fun translate(text: String, from: Lang, to: Lang): String =
        withContext(Dispatchers.IO) {
            if (from.code == to.code) return@withContext text
            val prompt = "You are a professional interpreter. Translate the text below from " +
                "${from.english} to ${to.english}. Output only the translation, " +
                "without quotes, notes or explanations.\n\nText:\n$text"
            val body = JSONObject()
                .put("model", model)
                .put("prompt", prompt)
                .put("stream", false)
                .put("keep_alive", "30m")
                .put("options", JSONObject().put("temperature", 0.2))
            val json = request("$base/api/generate", body.toString())
            clean(JSONObject(json).optString("response"))
        }

    private fun clean(s: String): String =
        s.replace(Regex("(?s)<think>.*?</think>"), "")
            .trim()
            .trim('"', '“', '”', '„')
            .trim()

    companion object {
        fun normalize(url: String): String {
            var u = url.trim().trimEnd('/')
            if (!u.startsWith("http://") && !u.startsWith("https://")) u = "http://$u"
            if (!Regex(":\\d+$").containsMatchIn(u)) u += ":11434"
            return u
        }

        suspend fun listModels(baseUrl: String): List<String> = withContext(Dispatchers.IO) {
            val json = request(normalize(baseUrl) + "/api/tags", null)
            val arr = JSONObject(json).getJSONArray("models")
            (0 until arr.length()).map { arr.getJSONObject(it).getString("name") }
        }

        /** Free-form generation (dictation AI). Long timeout: big texts take a while. */
        suspend fun generate(baseUrl: String, model: String, prompt: String): String = withContext(Dispatchers.IO) {
            val body = JSONObject()
                .put("model", model)
                .put("prompt", prompt)
                .put("stream", false)
                .put("keep_alive", "30m")
                .put("options", JSONObject().put("temperature", 0.3).put("num_ctx", 8192))
            JSONObject(request(normalize(baseUrl) + "/api/generate", body.toString(), readTimeoutMs = 300_000))
                .optString("response")
        }

        private fun request(url: String, body: String?, readTimeoutMs: Int = 90000): String {
            val c = URL(url).openConnection() as HttpURLConnection
            try {
                c.connectTimeout = 4000
                c.readTimeout = readTimeoutMs
                if (body != null) {
                    c.requestMethod = "POST"
                    c.doOutput = true
                    c.setRequestProperty("Content-Type", "application/json")
                    c.outputStream.use { it.write(body.toByteArray()) }
                }
                val code = c.responseCode
                val stream = if (code in 200..299) c.inputStream else c.errorStream
                val txt = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
                if (code !in 200..299) throw IOException("Ollama HTTP $code: ${txt.take(200)}")
                return txt
            } finally {
                c.disconnect()
            }
        }
    }
}
