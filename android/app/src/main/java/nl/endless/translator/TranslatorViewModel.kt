package nl.endless.translator

import android.app.Application
import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.google.mlkit.nl.languageid.LanguageIdentification
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext

enum class Tab { TRANSLATE, HEARING, ANIMALS, DICTATE }
enum class Recognizer { WHISPER, ANDROID }
enum class Mode { ONE_WAY, CONVERSATION }
enum class Engine { ON_DEVICE, OLLAMA }
enum class Side { AUTO, MINE, THEIRS }

data class Line(
    val id: Long,
    val original: String,
    val translated: String,
    val from: Lang,
    val to: Lang,
    val pending: Boolean,
)

data class UiState(
    val tab: Tab = Tab.TRANSLATE,
    val source: Lang = Languages.AUTO,
    val target: Lang = Languages.NL,
    val mode: Mode = Mode.ONE_WAY,
    val engine: Engine = Engine.ON_DEVICE,
    val side: Side = Side.AUTO,
    val speak: Boolean = false,
    val listening: Boolean = false,
    val level: Float = 0f,
    val partial: String = "",
    val partialTranslation: String = "",
    val partialFrom: Lang? = null,
    val partialTo: Lang? = null,
    val detected: Lang? = null,
    val lines: List<Line> = emptyList(),
    val status: String = "",
    val ollamaUrl: String = "http://192.168.1.100:11434",
    val ollamaModel: String = "gemma3:4b",
    val ollamaModels: List<String> = emptyList(),
    val preferOffline: Boolean = true,
    val livePartials: Boolean = true,
    val expected: List<Lang> = listOf(Languages.EN, Languages.DE, Languages.FR, Languages.ES),
    val textSize: Float = 26f,
    val speechRate: Float = 1f,
    // animals
    val animalListening: Boolean = false,
    val animalTop: List<Pair<String, Float>> = emptyList(),
    val animalNow: AnimalReading? = null,
    val animalHistory: List<AnimalReading> = emptyList(),
    val animalSpeak: Boolean = false,
    // language recognition
    val recognizer: Recognizer = Recognizer.WHISPER,
    val whisperModel: WhisperModel = WhisperModel.BASE,
    val whisperBusy: Boolean = false,
    // superhoren
    val hearOn: Boolean = false,
    val hear: SuperHearing.Settings = SuperHearing.Settings(),
    val hearSubtitles: Boolean = false,
    val hearInDb: Float = -90f,
    val hearGainDb: Float = 0f,
    val hearLimiting: Boolean = false,
    // dictation
    val dictLang: Lang = Languages.NL,
    val dictRecognizer: Recognizer = Recognizer.ANDROID,
    val dictating: Boolean = false,
    val dictText: String = "",
    val dictPartial: String = "",
    val dictResult: String = "",          // markdown-lite from the analysis
    val dictEngine: AiEngine = AiEngine.RULES,
    val dictStyle: Dictation.Style = Dictation.Style.NOTE,
    val dictBusy: Boolean = false,
    val dictLive: String = "",            // AI text while it is being written
    val dictWithOriginal: Boolean = true,
    val llmModel: LlmModel = LlmModel.MEDIUM,
)

/** In conversation mode the other person's language can't be "auto". */
val UiState.convSource: Lang
    get() = if (source != Languages.AUTO) source else if (target != Languages.EN) Languages.EN else Languages.NL

class TranslatorViewModel(app: Application) : AndroidViewModel(app), SpeechEngine.Listener {

    private val prefs = app.getSharedPreferences("translator", Context.MODE_PRIVATE)

    var state by mutableStateOf(load())
        private set

    private val speech = SpeechEngine(app, this)
    private val mlkit = MlKitTranslator()
    private val langId = LanguageIdentification.getClient()
    private val speaker = Speaker(app, onSpeakingStart = { speech.pause(); whisper.pause() }, onSpeakingDone = { speech.resume(); whisper.resume() })
        .also { it.rate = state.speechRate }
    private val finalsMutex = Mutex()
    private var partialJob: Job? = null
    private var nextId = 1L
    private var liveTag: String? = null
    private var ollama: OllamaTranslator? = null
    private var ollamaKey = ""

    private val whisper = WhisperListener(this)
    private val hearing = SuperHearing(app).apply {
        settings = state.hear
        onMeter = { i, g, l -> state = state.copy(hearInDb = i, hearGainDb = g, hearLimiting = l) }
        onError = { msg -> stopHearing(); setStatus(msg) }
    }

    private val animalInterpreter = AnimalInterpreter()
    private val animals = AnimalListener(app, ::onAnimalSounds) { msg ->
        state = state.copy(animalListening = false, status = "Dierenherkenning: $msg")
    }

    // ---------------------------------------------------------------- settings

    private fun update(save: Boolean = true, restart: Boolean = false, f: (UiState) -> UiState) {
        state = f(state)
        if (save) save()
        if (restart && state.listening) startEngines()
        if (restart && state.hearOn && state.hearSubtitles) whisper.candidates = candidates().map { it.code }
    }

    fun setTab(t: Tab) {
        if (t == state.tab) return
        stopDictation()
        stopListening()
        stopAnimals()
        stopHearing()
        update(save = false) { it.copy(tab = t) }
    }

    fun setRecognizer(r: Recognizer) = update(restart = true) { it.copy(recognizer = r) }
    fun setWhisperModel(m: WhisperModel) = update(restart = true) { it.copy(whisperModel = m) }
    fun downloadWhisper() = ensureWhisper { setStatus("Whisper-model klaar: ${state.whisperModel.label}") }
    fun whisperDownloaded(m: WhisperModel) = m.isDownloaded(getApplication())

    fun setSource(l: Lang) = update(restart = true) { it.copy(source = l) }
    fun setTarget(l: Lang) = update(restart = true) { it.copy(target = l) }
    fun swap() {
        if (state.source == Languages.AUTO) return
        update(restart = true) { it.copy(source = it.target, target = it.source) }
    }

    fun setMode(m: Mode) = update(restart = true) {
        if (m == Mode.CONVERSATION) it.copy(mode = m, source = it.convSource) else it.copy(mode = m)
    }

    fun setSide(s: Side) = update(save = false, restart = true) { it.copy(side = s) }
    fun setEngine(e: Engine) = update(restart = true) { it.copy(engine = e) }
    fun setSpeak(b: Boolean) {
        if (!b) speaker.stop()
        update { it.copy(speak = b) }
    }
    fun setAnimalSpeak(b: Boolean) = update { it.copy(animalSpeak = b) }
    fun setPreferOffline(b: Boolean) = update(restart = true) { it.copy(preferOffline = b) }
    fun setLivePartials(b: Boolean) = update { it.copy(livePartials = b) }
    fun setTextSize(f: Float) = update { it.copy(textSize = f) }
    fun setSpeechRate(f: Float) {
        speaker.rate = f
        update { it.copy(speechRate = f) }
    }
    fun setOllamaUrl(s: String) = update { it.copy(ollamaUrl = s) }
    fun setOllamaModel(s: String) = update { it.copy(ollamaModel = s) }
    fun toggleExpected(l: Lang) = update(restart = true) {
        val list = if (l in it.expected) it.expected - l else it.expected + l
        it.copy(expected = list)
    }

    fun setStatus(msg: String) {
        state = state.copy(status = msg)
    }

    fun clearLines() {
        state = state.copy(lines = emptyList(), partial = "", partialTranslation = "")
    }

    /** Example content for screenshots / first look (started with extra demo=true). */
    fun loadDemo() {
        val en = Languages.EN; val nl = Languages.NL
        state = state.copy(
            mode = Mode.CONVERSATION, source = en, target = nl, detected = en,
            lines = listOf(
                Line(nextId++, "Hi! Could you tell me how to get to the train station?", "Hoi! Kun je me vertellen hoe ik bij het station kom?", en, nl, false),
                Line(nextId++, "Natuurlijk, loop hier rechtdoor en neem de tweede straat links.", "Of course, walk straight ahead and take the second street on the left.", nl, en, false),
                Line(nextId++, "Thank you so much, have a great evening!", "Heel erg bedankt, nog een fijne avond!", en, nl, false),
            ),
            partial = "Graag gedaan, goede reis", partialTranslation = "You're welcome, have a good trip",
            partialFrom = nl, partialTo = en,
            animalNow = AnimalReading("Bark", "Hond", "🐕", "Blaf", "Ik wil iets: aandacht, spelen of naar buiten.",
                "Herhaald blaffen met pauzes is vaak een verzoek. Let op waar hij naar kijkt of naartoe loopt.", 0.87f),
            animalHistory = listOf(
                AnimalReading("Purr", "Kat", "🐈", "Spinnen", "Ik voel me fijn en veilig bij jou.", "", 0.8f),
                AnimalReading("Meow", "Kat", "🐈", "Miauw", "Mag ik iets van je? Eten, aandacht of de deur open.", "", 0.7f),
                AnimalReading("Bark", "Hond", "🐕", "Blaf", "Ik wil iets: aandacht, spelen of naar buiten.", "", 0.87f),
            ),
            animalTop = listOf("Bark" to 0.87f, "Dog" to 0.74f, "Domestic animals, pets" to 0.41f, "Speech" to 0.08f),
            hearInDb = -38f, hearGainDb = 22f, hearLimiting = false,
            status = "Verbonden met Ollama – 2 modellen",
            level = 0.7f,
            dictText = "titel overleg verbouwing zolder\neh vandaag gesproken met de installateur over de airco op zolder punt\nhij komt volgende week dinsdag de buitenunit bekijken\nik moet nog de offerte van de elektra nalopen\nnieuwe alinea ten eerste de groepenkast controleren\nten tweede een extra groep voor de airco\nten derde het onderhoudscontract regelen",
            dictResult = "# Overleg verbouwing zolder\n\nVandaag gesproken met de installateur over de airco op zolder. Hij komt **volgende week dinsdag** de buitenunit bekijken.\n\n## Voorbereiding\n1. Groepenkast controleren.\n2. Extra groep voor de airco aanleggen.\n3. Onderhoudscontract regelen.\n\n## Samenvatting\nDe airco-uitbreiding op zolder wordt volgende week bekeken; vooraf moeten de elektra en het onderhoud geregeld zijn.\n\n## Actiepunten\n- Offerte van de elektra nalopen\n- Afspraak van dinsdag met de installateur bevestigen\n",
            dictEngine = AiEngine.PHONE,
        )
    }

    fun clearAnimals() {
        state = state.copy(animalHistory = emptyList(), animalNow = null)
    }

    // ---------------------------------------------------------------- listening

    // ---------------------------------------------------------------- dictation

    fun startDictation() {
        stopListening(); stopAnimals(); stopHearing()
        state = state.copy(dictating = true, dictPartial = "", status = "Dicteren… spreek rustig, zeg \"nieuwe alinea\" voor een nieuwe alinea.")
        val useW = state.dictRecognizer == Recognizer.WHISPER && WhisperLib.available
        if (useW) {
            ensureWhisper {
                if (state.dictating) whisper.start(listOf(state.dictLang.code))
            }
        } else {
            speech.start(SpeechEngine.Config(state.dictLang, listOf(state.dictLang), state.preferOffline, dictation = true))
        }
    }

    fun stopDictation() {
        if (!state.dictating) return
        speech.stop()
        whisper.stop()
        state = state.copy(dictating = false, dictPartial = "", level = 0f, status = "Dictaat gestopt – ${wordCount(state.dictText)} woorden.")
    }

    private fun wordCount(t: String) = Regex("\\p{L}+").findAll(t).count()

    fun setDictText(t: String) { state = state.copy(dictText = t) }
    fun setDictLang(l: Lang) { update { it.copy(dictLang = l) }; if (state.dictating) { stopDictation(); startDictation() } }
    fun setDictRecognizer(r: Recognizer) { update { it.copy(dictRecognizer = r) }; if (state.dictating) { stopDictation(); startDictation() } }
    fun setDictEngine(e: AiEngine) = update { it.copy(dictEngine = e) }
    fun setDictStyle(st: Dictation.Style) = update { it.copy(dictStyle = st) }
    fun setDictWithOriginal(b: Boolean) = update { it.copy(dictWithOriginal = b) }
    fun setLlmModel(m: LlmModel) = update { it.copy(llmModel = m) }
    fun llmDownloaded(m: LlmModel) = m.isDownloaded(getApplication())
    fun clearDictation() { stopDictation(); state = state.copy(dictText = "", dictResult = "", dictLive = "", dictPartial = "") }
    fun clearDictResult() { state = state.copy(dictResult = "", dictLive = "") }

    fun downloadLlm() {
        if (state.dictBusy) return
        val ctx = getApplication<Application>()
        val m = state.llmModel
        viewModelScope.launch {
            state = state.copy(dictBusy = true)
            try {
                setStatus("Telefoon-AI downloaden (${m.sizeMb} MB, eenmalig)…")
                downloadFile(m.url, m.localFile(ctx)) { pct -> setStatus("Telefoon-AI downloaden… $pct%") }
                setStatus("Telefoon-AI klaar: ${m.label}")
            } catch (e: Exception) {
                setStatus("Download mislukt: ${e.message}")
            } finally {
                state = state.copy(dictBusy = false)
            }
        }
    }

    fun cancelAi() = LlmLib.cancel()

    /** Runs the chosen analysis on the dictation and stores the markdown-lite result. */
    fun analyzeDictation() {
        val raw = state.dictText.trim()
        if (raw.isEmpty()) { setStatus("Nog niets gedicteerd."); return }
        if (state.dictBusy) return
        stopDictation()
        val lang = state.dictLang.code
        val fallbackTitle = Dictation.titleOf(Dictation.analyze(raw, lang))
        when (state.dictEngine) {
            AiEngine.RULES -> {
                state = state.copy(dictResult = Dictation.analyze(raw, lang), status = "Analyse klaar (regels, direct).")
            }
            AiEngine.OLLAMA -> viewModelScope.launch {
                state = state.copy(dictBusy = true, dictLive = "")
                setStatus("PC-AI (${state.ollamaModel}) maakt er een logische tekst van…")
                try {
                    val out = OllamaTranslator.generate(state.ollamaUrl, state.ollamaModel, Dictation.prompt(raw, lang, state.dictStyle))
                    state = state.copy(dictResult = Dictation.tidyAi(out, fallbackTitle), status = "Klaar – opgemaakt door ${state.ollamaModel}.")
                } catch (e: Exception) {
                    setStatus("Ollama niet bereikbaar: ${e.message}. Gebruik 'Regels' of 'Telefoon-AI'.")
                } finally {
                    state = state.copy(dictBusy = false)
                }
            }
            AiEngine.PHONE -> viewModelScope.launch {
                val ctx = getApplication<Application>()
                val m = state.llmModel
                if (!LlmLib.available) { setStatus("Telefoon-AI is op dit toestel niet beschikbaar."); return@launch }
                if (!m.isDownloaded(ctx)) { setStatus("Download eerst het AI-model (${m.sizeMb} MB) met de knop hieronder."); return@launch }
                state = state.copy(dictBusy = true, dictLive = "")
                try {
                    setStatus("Telefoon-AI laden…")
                    val ok = withContext(Dispatchers.IO) { LlmLib.load(m.localFile(ctx).path) }
                    if (!ok) throw IllegalStateException("model kon niet geladen worden (te weinig geheugen?)")
                    setStatus("Telefoon-AI schrijft… (dit kan een minuut duren)")
                    val words = wordCount(raw)
                    val out = withContext(Dispatchers.Default) {
                        LlmLib.generate(
                            "Je bent een behulpzame redacteur en volgt de instructies precies op.",
                            Dictation.prompt(raw, lang, state.dictStyle),
                            maxTokens = (words * 3 + 300).coerceAtMost(2000),
                        ) { soFar -> viewModelScope.launch { state = state.copy(dictLive = soFar) }; true }
                    }
                    state = state.copy(dictResult = Dictation.tidyAi(out, fallbackTitle), dictLive = "", status = "Klaar – opgemaakt door de telefoon-AI.")
                } catch (e: Exception) {
                    setStatus("Telefoon-AI: ${e.message}")
                } finally {
                    state = state.copy(dictBusy = false)
                }
            }
        }
    }

    /** What goes into the Word file: the analysis (or the local one) + optionally the original. */
    fun exportMarkdown(): String {
        val lang = state.dictLang.code
        val base = state.dictResult.ifBlank { Dictation.analyze(state.dictText, lang) }
        if (!state.dictWithOriginal || state.dictText.isBlank()) return base
        val orig = Dictation.clean(state.dictText, lang).joinToString("\n\n")
        return base.trimEnd() + "\n\n## " + (if (lang == "en") "Original dictation" else "Origineel dictaat") + "\n" + orig + "\n"
    }

    fun exportFileName() = Docx.fileName(exportMarkdown())

    fun writeDocx(out: java.io.OutputStream) = Docx.write(exportMarkdown(), out)

    fun startListening() {
        stopAnimals()
        stopHearing()
        state = state.copy(listening = true, status = "Luisteren…")
        startEngines()
    }

    /** Whisper when the language must be recognised (Auto), Android's recognizer otherwise. */
    private fun useWhisper() =
        state.recognizer == Recognizer.WHISPER && fixedSpeechLang() == null && WhisperLib.available

    private fun startEngines() {
        speech.stop()
        whisper.stop()
        prepareModels()
        if (useWhisper()) {
            ensureWhisper {
                if (!state.listening) return@ensureWhisper
                whisper.start(candidates().map { it.code })
                setStatus("Luisteren (Whisper herkent: ${candidates().joinToString(" / ") { it.name }})…")
            }
        } else {
            speech.start(speechConfig())
        }
    }

    /** Download (once) and load the Whisper model, then run [then] on the main thread. */
    private fun ensureWhisper(then: () -> Unit) {
        if (!WhisperLib.available) {
            setStatus("Whisper is niet beschikbaar op dit toestel; ik gebruik Android-herkenning.")
            return
        }
        if (state.whisperBusy) return
        val model = state.whisperModel
        val ctx = getApplication<Application>()
        viewModelScope.launch {
            state = state.copy(whisperBusy = true)
            try {
                if (!model.isDownloaded(ctx)) {
                    setStatus("Whisper-model downloaden (${model.sizeMb} MB, eenmalig)…")
                    model.download(ctx) { pct -> setStatus("Whisper-model downloaden… $pct%") }
                }
                setStatus("Whisper laden…")
                val ok = withContext(Dispatchers.IO) { WhisperLib.load(model.localFile(ctx).path) }
                if (!ok) {
                    model.localFile(ctx).delete()
                    throw IllegalStateException("model kon niet geladen worden, probeer opnieuw")
                }
                then()
            } catch (e: Exception) {
                setStatus("Whisper: ${e.message}")
            } finally {
                state = state.copy(whisperBusy = false)
            }
        }
    }

    fun stopListening() {
        speech.stop()
        if (!state.hearOn) whisper.stop()
        partialJob?.cancel()
        state = state.copy(listening = false, level = 0f, partial = "", partialTranslation = "")
    }

    private fun fixedSpeechLang(): Lang? = when (state.mode) {
        Mode.ONE_WAY -> state.source.takeIf { it != Languages.AUTO }
        Mode.CONVERSATION -> when (state.side) {
            Side.MINE -> state.target
            Side.THEIRS -> state.convSource
            Side.AUTO -> null
        }
    }

    private fun candidates(): List<Lang> {
        fixedSpeechLang()?.let { return listOf(it) }
        return when (state.mode) {
            Mode.ONE_WAY -> state.expected.ifEmpty { listOf(Languages.EN) }
            Mode.CONVERSATION -> listOf(state.convSource, state.target)
        }
    }

    private fun speechConfig() = SpeechEngine.Config(fixedSpeechLang(), candidates(), state.preferOffline)

    private fun targetFor(from: Lang): Lang = when (state.mode) {
        Mode.ONE_WAY -> state.target
        Mode.CONVERSATION -> if (from == state.target) state.convSource else state.target
    }

    private fun translator(): TextTranslator {
        if (state.engine == Engine.ON_DEVICE) return mlkit
        val key = state.ollamaUrl + "|" + state.ollamaModel
        if (ollama == null || key != ollamaKey) {
            ollama = OllamaTranslator(state.ollamaUrl, state.ollamaModel)
            ollamaKey = key
        }
        return ollama!!
    }

    fun downloadModels() = prepareModels(force = true)

    private fun prepareModels(force: Boolean = false) {
        if (state.engine != Engine.ON_DEVICE && !force) return
        val pairs = when (state.mode) {
            Mode.ONE_WAY -> candidates().filter { it != state.target }.map { it to state.target }
            Mode.CONVERSATION -> listOf(state.convSource to state.target, state.target to state.convSource)
        }
        viewModelScope.launch {
            setStatus("Taalmodellen controleren… (eerste keer ±30 MB per taal)")
            var ok = true
            for ((f, t) in pairs) {
                runCatching { mlkit.ensureModel(f, t) }.onFailure {
                    ok = false
                    setStatus("Model ${f.name} → ${t.name}: ${it.message}")
                }
            }
            if (ok && state.status.startsWith("Taalmodellen")) setStatus("Klaar – vertaling werkt nu ook offline")
        }
    }

    private suspend fun resolveSource(text: String, tag: String?): Lang {
        fixedSpeechLang()?.let { return it }
        val cands = candidates()
        Languages.fromTag(tag)?.let { if (state.mode == Mode.ONE_WAY || it in cands) return it }
        val guess = runCatching { langId.identifyLanguage(text).await() }.getOrNull()
        Languages.fromTag(guess)?.let { if (it in cands || state.mode == Mode.ONE_WAY) return it }
        return cands.first()
    }

    // ---------------------------------------------------------------- SpeechEngine.Listener

    override fun onPartial(text: String) {
        if (state.dictating) {
            state = state.copy(dictPartial = if (text.startsWith("⏳") || text.startsWith("🎙")) text else text)
            return
        }
        state = state.copy(partial = text)
        if (whisper.isRunning) {
            if (text.isEmpty()) state = state.copy(partialTranslation = "")
            return
        }
        if (state.engine != Engine.ON_DEVICE || !state.livePartials) return
        partialJob?.cancel()
        partialJob = viewModelScope.launch {
            delay(220)
            val from = fixedSpeechLang() ?: Languages.fromTag(liveTag)?.takeIf { it in candidates() }
                ?: candidates().first()
            val to = targetFor(from)
            if (from == to) {
                state = state.copy(partialTranslation = text, partialFrom = from, partialTo = to)
                return@launch
            }
            runCatching { mlkit.translate(text, from, to) }.onSuccess {
                if (state.partial.isNotEmpty()) {
                    state = state.copy(partialTranslation = it, partialFrom = from, partialTo = to)
                }
            }
        }
    }

    override fun onFinal(text: String, detectedTag: String?) {
        if (state.dictating) {
            val t = text.trim()
            if (t.isNotEmpty()) state = state.copy(dictText = if (state.dictText.isBlank()) t else state.dictText.trimEnd() + "\n" + t, dictPartial = "")
            return
        }
        partialJob?.cancel()
        val id = nextId++
        viewModelScope.launch {
            val from = resolveSource(text, detectedTag)
            val to = targetFor(from)
            liveTag = null
            state = state.copy(
                partial = "", partialTranslation = "", partialFrom = null, partialTo = null,
                detected = from,
                lines = (state.lines + Line(id, text, "", from, to, pending = true)).takeLast(300),
            )
            finalsMutex.withLock {
                val result = runCatching { if (from == to) text else translator().translate(text, from, to) }
                val translated = result.getOrElse { "⚠ ${it.message}" }
                state = state.copy(lines = state.lines.map {
                    if (it.id == id) it.copy(translated = translated, pending = false) else it
                })
                if (result.isSuccess && state.speak && from != to && !state.hearOn) {
                    if (!speaker.speak(translated, to)) {
                        setStatus("Geen stem voor ${to.name} geïnstalleerd (Instellingen → Tekst-naar-spraak).")
                    }
                }
            }
        }
    }

    override fun onDetectedLanguage(tag: String) {
        liveTag = tag
        Languages.fromTag(tag)?.let { state = state.copy(detected = it) }
    }

    override fun onLevel(rms: Float) {
        state = state.copy(level = ((rms + 2f) / 12f).coerceIn(0f, 1f))
    }

    override fun onSpeechStatus(msg: String) = setStatus(msg)

    override fun onStopped() {
        if (state.dictating) state = state.copy(dictating = false, dictPartial = "")
        state = state.copy(listening = false, level = 0f)
    }

    fun speakLine(line: Line) {
        if (line.translated.isNotBlank() && !speaker.speak(line.translated, line.to)) {
            setStatus("Geen stem voor ${line.to.name} geïnstalleerd.")
        }
    }

    // ---------------------------------------------------------------- Ollama

    fun testOllama() {
        viewModelScope.launch {
            setStatus("Verbinden met Ollama…")
            runCatching { OllamaTranslator.listModels(state.ollamaUrl) }
                .onSuccess { models ->
                    state = state.copy(ollamaModels = models, status = "Verbonden met Ollama – ${models.size} modellen")
                    if (models.isNotEmpty() && state.ollamaModel !in models) setOllamaModel(models.first())
                }
                .onFailure { setStatus("Geen verbinding met Ollama: ${it.message}") }
        }
    }

    // ---------------------------------------------------------------- superhoren

    fun headphones() = hearing.headphonesConnected()

    fun startHearing(force: Boolean = false) {
        stopListening()
        stopAnimals()
        if (!force && !hearing.headphonesConnected()) {
            setStatus("Sluit eerst oortjes of een koptelefoon aan – anders gaat de luidspreker rondzingen.")
            return
        }
        hearing.settings = state.hear
        hearing.start()
        state = state.copy(hearOn = true, status = "Superhoren aan – richt de achterkant van je toestel op het geluid.")
        if (state.hearSubtitles) startHearingSubtitles()
    }

    private fun startHearingSubtitles() {
        ensureWhisper {
            if (!state.hearOn) return@ensureWhisper
            whisper.start(candidates().map { it.code }, ownMic = false)
            hearing.tap = { buf, n -> whisper.feed(buf, n) }
        }
    }

    fun stopHearing() {
        if (!state.hearOn && !hearing.isRunning) return
        hearing.tap = null
        hearing.stop()
        if (!state.listening) whisper.stop()
        state = state.copy(hearOn = false, hearInDb = -90f, hearGainDb = 0f, hearLimiting = false, partial = "")
    }

    fun setHear(f: (SuperHearing.Settings) -> SuperHearing.Settings) {
        val wasRear = state.hear.rearMic
        update { it.copy(hear = f(it.hear)) }
        hearing.settings = state.hear
        if (state.hearOn && wasRear != state.hear.rearMic) { stopHearing(); startHearing(force = true) }
    }

    fun setHearSubtitles(b: Boolean) {
        update { it.copy(hearSubtitles = b) }
        if (!state.hearOn) return
        if (b) startHearingSubtitles() else { hearing.tap = null; whisper.stop() }
    }

    // ---------------------------------------------------------------- animals

    fun startAnimals() {
        stopListening()
        stopHearing()
        state = state.copy(animalListening = true, status = "Luisteren naar honden en katten…")
        animals.start(viewModelScope)
    }

    fun stopAnimals() {
        animals.stop()
        state = state.copy(animalListening = false, animalTop = emptyList())
    }

    private fun onAnimalSounds(cats: List<Pair<String, Float>>) {
        if (!state.animalListening) return
        val now = System.currentTimeMillis()
        val reading = animalInterpreter.interpret(cats, now)
        var history = state.animalHistory
        if (reading != null) {
            val last = history.lastOrNull()
            val isNew = last == null || last.key != reading.key || last.meaning != reading.meaning ||
                now - lastAnimalAt > 4000
            if (isNew) {
                history = (history + reading).takeLast(100)
                if (state.animalSpeak) speaker.speak(reading.meaning, Languages.NL)
            }
            lastAnimalAt = now
        }
        state = state.copy(animalTop = cats, animalNow = reading ?: state.animalNow, animalHistory = history)
    }

    private var lastAnimalAt = 0L

    // ---------------------------------------------------------------- persistence

    private fun load(): UiState {
        val d = UiState()
        val p = prefs
        return d.copy(
            source = if (p.getString("source", "auto") == "auto") Languages.AUTO
            else Languages.byCode(p.getString("source", null)) ?: d.source,
            target = Languages.byCode(p.getString("target", null)) ?: d.target,
            mode = runCatching { Mode.valueOf(p.getString("mode", d.mode.name)!!) }.getOrDefault(d.mode),
            engine = runCatching { Engine.valueOf(p.getString("engine", d.engine.name)!!) }.getOrDefault(d.engine),
            speak = p.getBoolean("speak", d.speak),
            animalSpeak = p.getBoolean("animalSpeak", d.animalSpeak),
            ollamaUrl = p.getString("ollamaUrl", d.ollamaUrl)!!,
            ollamaModel = p.getString("ollamaModel", d.ollamaModel)!!,
            preferOffline = p.getBoolean("preferOffline", d.preferOffline),
            livePartials = p.getBoolean("livePartials", d.livePartials),
            expected = p.getString("expected", null)?.split(',')?.mapNotNull { Languages.byCode(it) }
                ?: d.expected,
            textSize = p.getFloat("textSize", d.textSize),
            speechRate = p.getFloat("speechRate", d.speechRate),
            recognizer = runCatching { Recognizer.valueOf(p.getString("recognizer", d.recognizer.name)!!) }.getOrDefault(d.recognizer),
            whisperModel = runCatching { WhisperModel.valueOf(p.getString("whisperModel", d.whisperModel.name)!!) }.getOrDefault(d.whisperModel),
            hearSubtitles = p.getBoolean("hearSubtitles", d.hearSubtitles),
            dictLang = Languages.byCode(p.getString("dictLang", null)) ?: d.dictLang,
            dictRecognizer = runCatching { Recognizer.valueOf(p.getString("dictRecognizer", d.dictRecognizer.name)!!) }.getOrDefault(d.dictRecognizer),
            dictEngine = runCatching { AiEngine.valueOf(p.getString("dictEngine", d.dictEngine.name)!!) }.getOrDefault(d.dictEngine),
            dictStyle = runCatching { Dictation.Style.valueOf(p.getString("dictStyle", d.dictStyle.name)!!) }.getOrDefault(d.dictStyle),
            dictWithOriginal = p.getBoolean("dictWithOriginal", d.dictWithOriginal),
            llmModel = runCatching { LlmModel.valueOf(p.getString("llmModel", d.llmModel.name)!!) }.getOrDefault(d.llmModel),
            dictText = p.getString("dictText", "") ?: "",
            hear = SuperHearing.Settings(
                maxGainDb = p.getFloat("hMaxGain", d.hear.maxGainDb),
                targetDb = p.getFloat("hTarget", d.hear.targetDb),
                ceilingDb = p.getFloat("hCeiling", d.hear.ceilingDb),
                volume = p.getFloat("hVolume", d.hear.volume),
                voiceBoost = p.getBoolean("hVoice", d.hear.voiceBoost),
                noiseGate = p.getBoolean("hGate", d.hear.noiseGate),
                rearMic = p.getBoolean("hRear", d.hear.rearMic),
            ),
        )
    }

    private fun save() {
        val s = state
        prefs.edit()
            .putString("source", s.source.code)
            .putString("target", s.target.code)
            .putString("mode", s.mode.name)
            .putString("engine", s.engine.name)
            .putBoolean("speak", s.speak)
            .putBoolean("animalSpeak", s.animalSpeak)
            .putString("ollamaUrl", s.ollamaUrl)
            .putString("ollamaModel", s.ollamaModel)
            .putBoolean("preferOffline", s.preferOffline)
            .putBoolean("livePartials", s.livePartials)
            .putString("expected", s.expected.joinToString(",") { it.code })
            .putFloat("textSize", s.textSize)
            .putFloat("speechRate", s.speechRate)
            .putString("recognizer", s.recognizer.name)
            .putString("whisperModel", s.whisperModel.name)
            .putBoolean("hearSubtitles", s.hearSubtitles)
            .putString("dictLang", s.dictLang.code)
            .putString("dictRecognizer", s.dictRecognizer.name)
            .putString("dictEngine", s.dictEngine.name)
            .putString("dictStyle", s.dictStyle.name)
            .putBoolean("dictWithOriginal", s.dictWithOriginal)
            .putString("llmModel", s.llmModel.name)
            .putString("dictText", s.dictText)
            .putFloat("hMaxGain", s.hear.maxGainDb)
            .putFloat("hTarget", s.hear.targetDb)
            .putFloat("hCeiling", s.hear.ceilingDb)
            .putFloat("hVolume", s.hear.volume)
            .putBoolean("hVoice", s.hear.voiceBoost)
            .putBoolean("hGate", s.hear.noiseGate)
            .putBoolean("hRear", s.hear.rearMic)
            .apply()
    }

    override fun onCleared() {
        save()   // keeps the dictation text
        LlmLib.release()
        speech.stop()
        whisper.stop()
        hearing.stop()
        WhisperLib.release()
        animals.close()
        speaker.shutdown()
        mlkit.close()
        langId.close()
    }
}
