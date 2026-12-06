package nl.endless.translator

import android.content.Context
import android.media.AudioRecord
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.tensorflow.lite.task.audio.classifier.AudioClassifier

/**
 * "Dog & cat translator": recognises animal sounds with Google's YAMNet sound model
 * (521 sound classes, runs offline) and maps them to what behavioural research says
 * the sound usually means. It is an interpretation, not a literal translation.
 */
data class AnimalReading(
    val key: String,
    val animal: String,
    val emoji: String,
    val sound: String,
    val meaning: String,
    val tip: String,
    val confidence: Float,
)

private data class SoundInfo(val animal: String, val emoji: String, val sound: String, val meaning: String, val tip: String)

class AnimalInterpreter {
    private val barks = ArrayDeque<Long>()
    private val meows = ArrayDeque<Long>()

    fun interpret(cats: List<Pair<String, Float>>, now: Long): AnimalReading? {
        val specific = cats.filter { it.first in SOUNDS && it.second >= 0.15f }.maxByOrNull { it.second }
        val generic = cats.filter { it.first in GENERIC && it.second >= 0.30f }.maxByOrNull { it.second }
        val (label, score) = specific ?: generic ?: return null
        var info = SOUNDS[label] ?: GENERIC.getValue(label)

        if (label == "Bark" || label == "Bow-wow") {
            val n = count(barks, now, 4000)
            info = when {
                n >= 5 -> info.copy(meaning = "Alarm! Er is iets of iemand – kom kijken!", tip = "Snel, aanhoudend blaffen = waakzaamheid of opwinding. Kijk wat hij ziet of hoort, en blijf zelf rustig.")
                n >= 2 -> info.copy(meaning = "Ik wil iets: aandacht, spelen of naar buiten.", tip = "Herhaald blaffen met pauzes is vaak een verzoek. Let op waar hij naar kijkt of naartoe loopt.")
                else -> info
            }
        }
        if (label == "Meow") {
            val n = count(meows, now, 6000)
            if (n >= 4) info = info.copy(meaning = "Nu! Ik wil het NU – eten, de deur open of jouw aandacht.", tip = "Aanhoudend miauwen tegen mensen is een eis. Bij een oudere kat of 's nachts: laat de dierenarts eens kijken.")
        }
        return AnimalReading(label, info.animal, info.emoji, info.sound, info.meaning, info.tip, score)
    }

    private fun count(q: ArrayDeque<Long>, now: Long, windowMs: Long): Int {
        q.addLast(now)
        while (q.isNotEmpty() && now - q.first() > windowMs) q.removeFirst()
        return q.size
    }

    companion object {
        private val SOUNDS = mapOf(
            "Bark" to SoundInfo("Hond", "🐕", "Blaf", "Hé! Let even op mij.", "Eén korte blaf is vaak een begroeting of 'hé, wat is dat?'."),
            "Bow-wow" to SoundInfo("Hond", "🐕", "Woef", "Hé! Let even op mij.", "Eén korte blaf is vaak een begroeting of 'hé, wat is dat?'."),
            "Yip" to SoundInfo("Hond", "🐕", "Hoog keffen", "Joepie! Ik ben blij en opgewonden – spelen?", "Hoge, snelle keffen horen bij spel en opwinding."),
            "Howl" to SoundInfo("Hond", "🐺", "Janken / huilen", "Waar is mijn roedel? Ik roep jullie.", "Janken is contact zoeken op afstand. Vaak bij alleen zijn of als reactie op sirenes."),
            "Growling" to SoundInfo("Hond", "🐕", "Grommen", "Pas op – blijf even weg, ik voel me niet op mijn gemak.", "Grommen is een waarschuwing: geef ruimte en straf het niet. Bij spel met kwispelende staart is het vaak spelgrom."),
            "Whimper (dog)" to SoundInfo("Hond", "🐕", "Piepen / janken", "Ik heb iets nodig – of ik ben onzeker, gestrest of heb pijn.", "Kijk of hij naar buiten moet, dorst heeft of ergens last van heeft."),
            "Meow" to SoundInfo("Kat", "🐈", "Miauw", "Mag ik iets van je? Eten, aandacht of de deur open.", "Volwassen katten miauwen vooral tegen mensen. Korte miauw = groet, lange = verzoek."),
            "Purr" to SoundInfo("Kat", "🐈", "Spinnen", "Ik voel me fijn en veilig bij jou.", "Meestal tevredenheid. Soms spinnen katten ook om zichzelf te kalmeren bij pijn of stress."),
            "Hiss" to SoundInfo("Kat", "🙀", "Blazen", "Blijf weg! Ik ben bang of boos.", "Geef de kat ruimte en een uitweg; niet oppakken."),
            "Caterwaul" to SoundInfo("Kat", "😾", "Krols / gekrijs", "Dit is MIJN gebied! (of: ik zoek een partner)", "Hard jammeren: krolsheid of ruzie met een andere kat over territorium."),
        )
        private val GENERIC = mapOf(
            "Dog" to SoundInfo("Hond", "🐕", "Hondengeluid", "Er is een hond aan het woord…", "Te weinig detail om de betekenis te bepalen. Kom dichterbij met de microfoon."),
            "Cat" to SoundInfo("Kat", "🐈", "Kattengeluid", "Er is een kat aan het woord…", "Te weinig detail om de betekenis te bepalen. Kom dichterbij met de microfoon."),
        )
    }
}

/** Runs YAMNet (assets/yamnet.tflite) on the microphone every half second. */
class AnimalListener(
    private val context: Context,
    private val onResult: (List<Pair<String, Float>>) -> Unit,
    private val onError: (String) -> Unit,
) {
    private var classifier: AudioClassifier? = null
    private var job: Job? = null

    val running get() = job?.isActive == true

    fun start(scope: CoroutineScope) {
        if (running) return
        job = scope.launch(Dispatchers.Default) {
            var record: AudioRecord? = null
            try {
                val c = classifier ?: AudioClassifier.createFromFile(context, "yamnet.tflite")
                    .also { classifier = it }
                val tensor = c.createInputTensorAudio()
                record = c.createAudioRecord()
                record.startRecording()
                while (isActive) {
                    delay(500)
                    tensor.load(record)
                    val cats = c.classify(tensor).firstOrNull()?.categories.orEmpty()
                        .sortedByDescending { it.score }
                        .take(6)
                        .map { it.label to it.score }
                    withContext(Dispatchers.Main) { onResult(cats) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                withContext(Dispatchers.Main) { onError(e.message ?: e.toString()) }
            } finally {
                runCatching { record?.stop() }
                record?.release()
            }
        }
    }

    fun stop() {
        job?.cancel()
        job = null
    }

    fun close() {
        stop()
        classifier?.close()
        classifier = null
    }
}

/** Dutch names for the most common YAMNet labels shown in the live meter. */
fun labelNl(label: String): String = when (label) {
    "Dog" -> "Hond"; "Bark" -> "Blaffen"; "Bow-wow" -> "Woef"; "Yip" -> "Keffen"
    "Howl" -> "Janken"; "Growling" -> "Grommen"; "Whimper (dog)" -> "Piepen"
    "Cat" -> "Kat"; "Meow" -> "Miauwen"; "Purr" -> "Spinnen"; "Hiss" -> "Blazen"
    "Caterwaul" -> "Krols gekrijs"; "Animal" -> "Dier"; "Domestic animals, pets" -> "Huisdier"
    "Speech" -> "Spraak"; "Silence" -> "Stilte"; "Music" -> "Muziek"; "Inside, small room" -> "Binnen"
    else -> label
}
