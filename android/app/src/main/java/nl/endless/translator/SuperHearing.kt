package nl.endless.translator

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.os.Build
import android.os.Handler
import android.os.Looper
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * Superhoren: microphone -> earphones with lots of gain for quiet/distant sounds, but
 * with hearing protection: a compressor/AGC evens out loudness and a hard look-ahead-free
 * peak limiter guarantees the output never goes above [ceilingDb] (dBFS) – a sudden bang
 * is clamped instead of blasted into your ears.
 *
 * Chain (16 kHz mono): high-pass 120 Hz -> optional voice boost (presence peak ~2.5 kHz)
 * -> noise gate -> AGC (target level, max gain) -> peak limiter -> volume.
 * A copy of the processed audio can be tapped (e.g. for Whisper subtitles).
 */
class SuperHearing(private val context: Context) {

    data class Settings(
        val maxGainDb: Float = 30f,       // how much quiet sounds may be amplified
        val targetDb: Float = -24f,       // AGC target loudness
        val ceilingDb: Float = -12f,      // absolute output limit (hearing protection)
        val volume: Float = 0.7f,         // final playback volume 0..1
        val voiceBoost: Boolean = true,
        val noiseGate: Boolean = true,
        val rearMic: Boolean = true,      // aim with the back of the phone (camera mic)
    )

    @Volatile var settings = Settings()
    @Volatile var tap: ((ShortArray, Int) -> Unit)? = null
    @Volatile private var running = false
    private var thread: Thread? = null
    private val main = Handler(Looper.getMainLooper())

    /** Live meters: input level, applied gain and whether the limiter is clamping. */
    var onMeter: ((inDb: Float, gainDb: Float, limiting: Boolean) -> Unit)? = null
    var onError: ((String) -> Unit)? = null

    val isRunning get() = running

    fun headphonesConnected(): Boolean {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val types = mutableSetOf(
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET,
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_USB_HEADSET,
        )
        if (Build.VERSION.SDK_INT >= 31) types += AudioDeviceInfo.TYPE_BLE_HEADSET
        return am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any { it.type in types }
    }

    fun start() {
        if (running) return
        running = true
        thread = Thread({ loop() }, "superhoren").also {
            it.priority = Thread.MAX_PRIORITY
            it.start()
        }
    }

    fun stop() {
        running = false
        thread?.join(600)
        thread = null
    }

    @SuppressLint("MissingPermission")
    private fun loop() {
        val rate = 16000
        val frame = 160 // 10 ms
        val s = settings
        val source = if (s.rearMic) MediaRecorder.AudioSource.CAMCORDER else MediaRecorder.AudioSource.UNPROCESSED
        val inMin = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val rec = runCatching {
            AudioRecord(source, rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, max(inMin, frame * 8))
        }.getOrNull()?.takeIf { it.state == AudioRecord.STATE_INITIALIZED }
            ?: runCatching {
                AudioRecord(MediaRecorder.AudioSource.MIC, rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, max(inMin, frame * 8))
            }.getOrNull()?.takeIf { it.state == AudioRecord.STATE_INITIALIZED }
        if (rec == null) {
            running = false
            main.post { onError?.invoke("Microfoon niet beschikbaar.") }
            return
        }
        val outMin = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val trackBuilder = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder().setSampleRate(rate).setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build()
            )
            .setBufferSizeInBytes(max(outMin, frame * 2 * 4))
            .setTransferMode(AudioTrack.MODE_STREAM)
        if (Build.VERSION.SDK_INT >= 26) trackBuilder.setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
        val track = trackBuilder.build()

        val dsp = Dsp(rate)
        val inBuf = ShortArray(frame)
        val outBuf = ShortArray(frame)
        var meterCounter = 0
        try {
            rec.startRecording()
            track.play()
            while (running) {
                val n = rec.read(inBuf, 0, frame)
                if (n <= 0) continue
                dsp.settings = settings
                dsp.process(inBuf, outBuf, n)
                track.write(outBuf, 0, n)
                tap?.invoke(outBuf, n)
                if (++meterCounter >= 8) {
                    meterCounter = 0
                    val a = dsp.inDb; val g = dsp.gainDb; val l = dsp.limiting
                    main.post { onMeter?.invoke(a, g, l) }
                }
            }
        } catch (e: Exception) {
            main.post { onError?.invoke("Superhoren: ${e.message}") }
        } finally {
            runCatching { rec.stop() }
            rec.release()
            runCatching { track.stop() }
            track.release()
            running = false
        }
    }

    /** The signal chain, sample by sample. */
    private class Dsp(rate: Int) {
        var settings = Settings()
        var inDb = -90f; var gainDb = 0f; var limiting = false

        // biquads
        private val hp = Biquad.highPass(rate, 120.0, 0.707)
        private val presence = Biquad.peaking(rate, 2500.0, 1.0, 6.0)
        private var env = 0.0           // level follower for AGC
        private var gain = 1.0          // smoothed AGC gain (linear)
        private var gateGain = 0.0
        private var peakEnv = 0.0       // limiter
        private val atk = exp(-1.0 / (rate * 0.005))    // 5 ms
        private val rel = exp(-1.0 / (rate * 0.300))    // 300 ms
        private val gainRise = exp(-1.0 / (rate * 0.8)) // AGC raises gain slowly (0.8 s)
        private val gainFall = exp(-1.0 / (rate * 0.01))// …and drops it fast (10 ms)
        private val limRel = exp(-1.0 / (rate * 0.12))

        fun process(input: ShortArray, out: ShortArray, n: Int) {
            val s = settings
            val maxGain = 10.0.pow(s.maxGainDb / 20.0)
            val target = 10.0.pow(s.targetDb / 20.0)
            val ceiling = 10.0.pow(s.ceilingDb / 20.0)
            val gateOpen = 10.0.pow(-62.0 / 20.0)
            var peakIn = 0.0
            var limited = false
            for (i in 0 until n) {
                var x = input[i] / 32768.0
                x = hp.process(x)
                if (s.voiceBoost) x = presence.process(x)
                val ax = abs(x)
                peakIn = max(peakIn, ax)

                // envelope follower
                env = if (ax > env) atk * env + (1 - atk) * ax else rel * env + (1 - rel) * ax

                // noise gate (soft): close slowly below -62 dBFS so hiss isn't amplified 30 dB
                val gTarget = if (!s.noiseGate || env > gateOpen) 1.0 else 0.15
                gateGain = if (gTarget > gateGain) 0.995 * gateGain + 0.005 * gTarget else 0.9995 * gateGain + 0.0005 * gTarget

                // AGC: gain that brings env to target, never above maxGain
                val wanted = min(maxGain, target / max(env, 1e-6))
                gain = if (wanted < gain) gainFall * gain + (1 - gainFall) * wanted
                       else gainRise * gain + (1 - gainRise) * wanted

                var y = x * gain * gateGain

                // peak limiter: instant attack, smooth release
                val ay = abs(y)
                peakEnv = if (ay > peakEnv) ay else limRel * peakEnv + (1 - limRel) * ay
                if (peakEnv > ceiling) {
                    y *= ceiling / peakEnv
                    limited = true
                }
                // final safety clamp (can never exceed the ceiling)
                if (y > ceiling) y = ceiling else if (y < -ceiling) y = -ceiling

                y *= s.volume
                out[i] = (y * 32767.0).toInt().coerceIn(-32768, 32767).toShort()
            }
            inDb = (20 * log10(max(peakIn, 1e-5))).toFloat()
            gainDb = (20 * log10(max(gain * gateGain, 1e-5))).toFloat()
            limiting = limited
        }
    }

    private class Biquad(val b0: Double, val b1: Double, val b2: Double, val a1: Double, val a2: Double) {
        private var z1 = 0.0; private var z2 = 0.0
        fun process(x: Double): Double {
            val y = b0 * x + z1
            z1 = b1 * x - a1 * y + z2
            z2 = b2 * x - a2 * y
            return y
        }
        companion object {
            fun highPass(rate: Int, f: Double, q: Double): Biquad {
                val w = 2 * Math.PI * f / rate; val c = kotlin.math.cos(w); val a = kotlin.math.sin(w) / (2 * q)
                val a0 = 1 + a
                return Biquad((1 + c) / 2 / a0, -(1 + c) / a0, (1 + c) / 2 / a0, -2 * c / a0, (1 - a) / a0)
            }
            fun peaking(rate: Int, f: Double, q: Double, gainDb: Double): Biquad {
                val A = 10.0.pow(gainDb / 40); val w = 2 * Math.PI * f / rate
                val c = kotlin.math.cos(w); val a = kotlin.math.sin(w) / (2 * q); val a0 = 1 + a / A
                return Biquad((1 + a * A) / a0, -2 * c / a0, (1 - a * A) / a0, -2 * c / a0, (1 - a / A) / a0)
            }
        }
    }
}
