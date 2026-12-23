package com.ketvoice.app.automix

import java.util.Base64
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min

/**
 * r12: a stretch of a title every half second: how loud it is to the ear (the K weighting of BS.1770), and how likely it is that somebody sings (guessed from
 * the mix itself, see [VoiceGuess]). What [PlanTuner] foresees a transition with. About 180 bytes a stretch.
 */
internal class SoundProfile(val startMs: Long, private val level: ByteArray, private val voice: ByteArray) {
    init { require(level.size == voice.size) }
    val steps: Int get() = level.size
    val endMs: Long get() = startMs + steps * STEP_MS

    private fun step(ms: Double): Int = Math.floor((ms - startMs) / STEP_MS).toInt()
    /** Level around [ms], dBFS; [SILENCE] outside the stretch. */
    fun levelAt(ms: Double): Float = level.getOrNull(step(ms))?.toFloat() ?: SILENCE
    /** The same as a power, 1 at full scale. */
    fun powerAt(ms: Double): Float = level.getOrNull(step(ms))?.let { POWERS[it + 96] } ?: 0f
    /** How likely a voice sings around [ms], 0..1; 0 outside the stretch. */
    fun voiceAt(ms: Double): Float = (voice.getOrNull(step(ms))?.toFloat() ?: 0f) / 100f

    /** The level the stretch reaches in the loudest quarter of what is not silence. */
    val body: Float by lazy(LazyThreadSafetyMode.NONE) {
        val heard = level.filter { it > (level.maxOrNull() ?: 0) - 40 }.sorted()
        heard.getOrNull(heard.size * 3 / 4)?.toFloat() ?: SILENCE
    }

    fun encode(): String = Base64.getEncoder().encodeToString(level + voice)
    override fun equals(other: Any?) = other is SoundProfile && other.startMs == startMs && other.level.contentEquals(level) && other.voice.contentEquals(voice)
    override fun hashCode() = 31 * startMs.hashCode() + level.contentHashCode()

    companion object {
        const val STEP_MS = 500L
        const val SILENCE = -96f
        private val POWERS = FloatArray(103) { Math.pow(10.0, (it - 96) / 10.0).toFloat() }

        fun decode(text: String?, startMs: Long): SoundProfile? {
            val bytes = text?.takeIf { it.isNotEmpty() && it.length < 4_000 }?.let { runCatching { Base64.getDecoder().decode(it) }.getOrNull() } ?: return null
            if (bytes.size % 2 != 0) return null
            val half = bytes.size / 2
            return SoundProfile(startMs, ByteArray(half) { bytes[it].coerceIn(-96, 6) }, ByteArray(half) { bytes[half + it].coerceIn(0, 100) })
        }

        /** From what [guess] heard; the stretch starts at [startMs]. */
        fun of(guess: VoiceGuess, startMs: Long): SoundProfile { val steps = guess.steps; return SoundProfile(startMs, guess.levels(steps), guess.read(steps)) }
    }
}

/**
 * r12: is somebody singing? Without lyrics nor a separation Ketmix knew nothing of the voices. This guesses it from four
 * things a mix shows, about eleven times a second and averaged over a second: how loud the band of a voice (300–3400 Hz)
 * is against the rest of the stretch and against the whole sound, how much of it sits in the middle of the stereo image,
 * and how little of the spectrum is made of clean, still peaks (a voice glides and breathes, a held chord does not).
 * Checked against the real vocal stems of the tuning songs (last and first 45 s, songs never seen by the fit): it ranks a
 * sung moment over an unsung one 84 times in 100. A likelihood to weigh places by, not a fact: nothing that must not
 * sing over a voice is allowed on its word alone.
 */
internal class VoiceGuess(sampleRate: Int) {
    private val decimation = max(1, Math.round(sampleRate / 11_025f))
    private val rate = sampleRate.toFloat() / decimation
    private val ring = FloatArray(WINDOW); private val sides = FloatArray(WINDOW)
    private val real = FloatArray(WINDOW); private val imaginary = FloatArray(WINDOW)
    private val magnitude = FloatArray(WINDOW / 2)
    private var filled = 0; private var mid = 0f; private var side = 0f; private var pending = 0
    /** Per frame: voice band, sides, whole, share of peaks, level to the ear. */
    private var data = FloatArray(VALUES * 512); private var frames = 0
    private val bandFrom = bin(300f); private val bandTo = bin(3_400f); private val peaksFrom = bin(500f); private val peaksTo = bin(4_000f)

    private fun bin(hz: Float) = Math.round(hz * WINDOW / rate).coerceIn(2, WINDOW / 2 - 2)

    /** One frame of the mix: its left and right samples (the same twice for a mono title). */
    fun add(left: Float, right: Float) {
        mid += left + right; side += left - right
        if (++pending < decimation) return
        ring[filled] = mid / (2 * decimation); sides[filled] = side / (2 * decimation)
        mid = 0f; side = 0f; pending = 0
        if (++filled < WINDOW) return
        frame()
        System.arraycopy(ring, HOP, ring, 0, WINDOW - HOP); System.arraycopy(sides, HOP, sides, 0, WINDOW - HOP)
        filled = WINDOW - HOP
    }

    /** Middle and sides through one transform: a real signal in each part of a complex one, told apart by symmetry. */
    private fun frame() {
        for (i in 0 until WINDOW) { real[i] = ring[i] * HANN[i]; imaginary[i] = sides[i] * HANN[i] }
        Fft.transform(real, imaginary)
        var band = 0.0; var around = 0.0; var whole = 0.0; var ear = 0.0
        for (k in 1 until WINDOW / 2) {
            val a = real[k]; val b = imaginary[k]; val c = real[WINDOW - k]; val d = imaginary[WINDOW - k]
            val mr = (a + c) / 2; val mi = (b - d) / 2; val sr = (b + d) / 2; val si = (c - a) / 2
            val power = mr * mr + mi * mi
            magnitude[k] = kotlin.math.sqrt(power)
            if (k >= 3) whole += power
            ear += power * weights[k]
            if (k in bandFrom until bandTo) { band += power; around += sr * sr + si * si }
        }
        var peaks = 0.0; var sum = 0.0
        for (k in peaksFrom until peaksTo) {
            val m = magnitude[k]; sum += m
            if (m > magnitude[k - 1] && m >= magnitude[k + 1]) peaks += m
        }
        if (VALUES * (frames + 1) > data.size) data = data.copyOf(data.size * 2)
        val at = VALUES * frames++
        data[at] = db(band); data[at + 1] = db(around); data[at + 2] = db(whole); data[at + 3] = if (sum > 0) (peaks / sum).toFloat() else 1f
        data[at + 4] = (ear / SCALE).toFloat()
    }

    private fun db(power: Double) = (10.0 * log10(power + 1e-9)).toFloat()

    /** Half seconds heard so far. */
    val steps: Int get() = ((frames * HOP + WINDOW / 2) / rate * 1000 / SoundProfile.STEP_MS).toInt()

    /** The level of each half second, dB under a full-scale sine to the ear. */
    fun levels(steps: Int): ByteArray = ByteArray(steps) { s ->
        val from = Math.round((s * SoundProfile.STEP_MS / 1000f * rate - WINDOW / 2) / HOP).coerceIn(0, max(0, frames - 1))
        val until = Math.round(((s + 1) * SoundProfile.STEP_MS / 1000f * rate - WINDOW / 2) / HOP).coerceIn(from + 1, max(from + 1, frames))
        var power = 0.0
        for (i in from until min(until, frames)) power += data[VALUES * i + 4]
        Math.round(10.0 * log10(power / (until - from) + 1e-10)).toInt().coerceIn(-96, 6).toByte()
    }

    /** The K weighting at each bin: the shelf of a head above 1.5 kHz (+4 dB), the roll-off under 60 Hz. */
    private val weights = FloatArray(WINDOW / 2) { k ->
        val f = k * rate / WINDOW
        val low = (f / 60.0).let { it * it * it * it / ((1 + it * it) * (1 + it * it)) }
        val shelf = (f / 1_500.0).let { it * it }.let { 1 + 1.5 * it / (1 + it) }
        (low * shelf).toFloat()
    }

    /** The likelihood (0..100) for each of [steps] half seconds. */
    fun read(steps: Int): ByteArray {
        if (frames < 8) return ByteArray(steps)
        val smooth = Array(4) { v -> FloatArray(frames) { i ->
            var sum = 0f; var n = 0
            for (j in max(0, i - SPAN)..min(frames - 1, i + SPAN)) { sum += data[VALUES * j + v]; n++ }
            sum / n
        } }
        val sorted = smooth[0].sortedArray()
        val usual = sorted[(frames * .85f).toInt().coerceAtMost(frames - 1)]
        val likely = FloatArray(frames) { i ->
            val band = smooth[0][i]
            if (band < usual - 35f) 0f else {
                val x = BIAS + LEVEL * (band - usual).coerceIn(-20f, 5f) + MIDDLE * (band - smooth[1][i]).coerceIn(-5f, 20f) +
                    PEAKS * smooth[3][i] + SHARE * (band - smooth[2][i]).coerceIn(-15f, 0f)
                1f / (1f + exp(-x))
            }
        }
        return ByteArray(steps) { s ->
            val at = ((s + .5f) * SoundProfile.STEP_MS / 1000f * rate - WINDOW / 2) / HOP
            Math.round(100f * likely[Math.round(at).coerceIn(0, frames - 1)]).toByte()
        }
    }

    private companion object {
        const val WINDOW = 2048
        const val HOP = 1024
        const val VALUES = 5
        /** Sum of squared bins of a full-scale sine under the window. */
        const val SCALE = WINDOW.toDouble() * WINDOW * 3 / 32
        /** Frames on each side of the running mean: a second in all. */
        const val SPAN = 5
        // A logistic rule with rounded weights, chosen on the tuning half only (tools/ketmix-bench).
        const val BIAS = 14.5f
        const val LEVEL = .22f
        const val MIDDLE = .1f
        const val PEAKS = -37f
        const val SHARE = .146f
        val HANN = FloatArray(WINDOW) { (.5 - .5 * cos(2.0 * PI * it / (WINDOW - 1))).toFloat() }
    }
}
