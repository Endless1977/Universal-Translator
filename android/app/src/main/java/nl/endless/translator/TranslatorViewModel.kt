package nl.endless.translator

import android.app.Application
import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.google.mlkit.nl.languageid.LanguageIdentification
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.tasks.await

enum class Tab { TRANSLATE, ANIMALS }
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
    private val speaker = Speaker(app, onSpeakingStart = { speech.pause() }, onSpeakingDone = { speech.resume() })
        .also { it.rate = state.speechRate }
    private val finalsMutex = Mutex()
    private var partialJob: Job? = null
    private var nextId = 1L
    private var liveTag: String? = null
    private var ollama: OllamaTranslator? = null
    private var ollamaKey = ""

    private val animalInterpreter = AnimalInterpreter()
    private val animals = AnimalListener(app, ::onAnimalSounds) { msg ->
        state = state.copy(animalListening = false, status = "Dierenherkenning: $msg")
    }

    // ---------------------------------------------------------------- settings

    private fun update(save: Boolean = true, restart: Boolean = false, f: (UiState) -> UiState) {
        state = f(state)
        if (save) save()
        if (restart && state.listening) {
            speech.start(speechConfig())
            prepareModels()
        }
    }

    fun setTab(t: Tab) {
        if (t == state.tab) return
        if (t == Tab.ANIMALS) stopListening() else stopAnimals()
        update(save = false) { it.copy(tab = t) }
    }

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

    fun clearAnimals() {
        state = state.copy(animalHistory = emptyList(), animalNow = null)
    }

    // ---------------------------------------------------------------- listening

    fun startListening() {
        stopAnimals()
        state = state.copy(listening = true, status = "Luisteren…")
        speech.start(speechConfig())
        prepareModels()
    }

    fun stopListening() {
        speech.stop()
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
        state = state.copy(partial = text)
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
                if (result.isSuccess && state.speak && from != to) {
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

    // ---------------------------------------------------------------- animals

    fun startAnimals() {
        stopListening()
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
            .apply()
    }

    override fun onCleared() {
        speech.stop()
        animals.close()
        speaker.shutdown()
        mlkit.close()
        langId.close()
    }
}
