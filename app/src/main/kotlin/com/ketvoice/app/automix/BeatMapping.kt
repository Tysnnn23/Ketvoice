package com.ketvoice.app.automix

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * From the beats and downbeats of Beat This! to what Ketmix keeps of a stretch ([SegmentAnalysis]), and the
 * rule that decides between that and Ketmix's own analysis: the model's reading is used when it is sure,
 * otherwise the signal analysis stays as it was, so a title is never worse off for the model.
 */
internal object BeatMapping {
    /** The model's reading must be at least this regular to replace the signal analysis. */
    const val MIN_CONFIDENCE = .6f
    private const val MIN_BEATS = 8
    /** A beat within this part of a beat period of the regular grid is on the grid. */
    private const val ON_GRID = .12
    /** The part of an ending or of a start a mix is played in (three chunks of the network): the grid is fitted there, a band's drift over the rest of the stretch left out. */
    const val MIX_SECONDS = 22.8
    /** Fitted from this many of the beats at most, spread over the zone. */
    private const val SEEDS = 8

    /** A regular grid fitted to beats: time of the beat at the middle of the stretch and the period, in seconds. */
    class Grid(val anchor: Double, val period: Double, val regularity: Double)

    /**
     * Beats of one stretch ([originMs]: where in the title the first frame of the spectrogram is) as a [SegmentAnalysis]
     * built on [base]; null when there is no steady beat. [ending]: the stretch is a title's end (true) or start (false),
     * whose grid is fitted where a mix is played; null = over the whole stretch.
     */
    fun segment(times: BeatPost.Times, base: SegmentAnalysis, originMs: Double, ending: Boolean? = null): SegmentAnalysis? {
        val zone = zone(base, originMs, ending)
        val near = times.beats.within(zone)
        val grid = fit(near, if (base.tempoHint > 0f) 60.0 / base.tempoHint else 0.0) ?: return null
        val folded = fold(grid, times.downbeats)
        val bpm = (60.0 / folded.period).toFloat()
        if (bpm !in BeatAnalysis.MIN_BPM..BeatAnalysis.MAX_BPM) return null
        val bar = barOffset(folded, times.downbeats.within(zone))
        return base.copy(
            bpm = bpm, beatAtMs = originMs + folded.anchor * 1000.0, confidence = folded.regularity.toFloat(),
            barOffset = bar, phraseAtMs = -1.0, analyser = SegmentAnalysis.BEAT_THIS)
    }

    private fun DoubleArray.within(zone: ClosedFloatingPointRange<Double>) = filter { it in zone }.toDoubleArray()

    /** The part of the stretch a mix is played in, in seconds from [originMs]. */
    private fun zone(a: SegmentAnalysis, originMs: Double, ending: Boolean?): ClosedFloatingPointRange<Double> {
        val from = (a.soundStartMs - originMs) / 1000.0 - .1; val until = (a.soundEndMs - originMs) / 1000.0 + .1
        return when (ending) {
            true -> max(from, until - MIX_SECONDS)..until
            false -> from..min(until, from + MIX_SECONDS)
            null -> Double.NEGATIVE_INFINITY..Double.POSITIVE_INFINITY
        }
    }

    /**
     * r12: the regular grid that explains the most of these beats. A network misses beats, adds some between two and
     * changes octave in a quiet bar; the median gap and one line through all of them then lose count. Here every likely
     * period (quartiles of the gaps, [hint], their halves and doubles) is grown from several beats outwards, following
     * the beats it meets, and the grid that has a beat at most of its places and few beats elsewhere is kept. On the
     * tuning songs the grids within 25 ms of the reference went from 77 to 109 of 150, those off it from 17 to 5.
     */
    fun fit(beats: DoubleArray, hint: Double = 0.0): Grid? {
        if (beats.size < MIN_BEATS) return null
        val gaps = DoubleArray(beats.size - 1) { beats[it + 1] - beats[it] }.sorted()
        val periods = (listOf(gaps[gaps.size / 4], gaps[gaps.size / 2], gaps[gaps.size * 3 / 4]) + listOfNotNull(hint.takeIf { it > 0.0 })).distinct()
        var best: Grid? = null; var bestScore = 0.0
        for (p in periods) for (m in doubleArrayOf(.5, 1.0, 2.0)) {
            val period = p * m
            if (period < .25 || period > 1.2) continue
            for (seed in beats.indices step max(1, beats.size / SEEDS)) {
                val grid = grow(beats, beats[seed], period) ?: continue
                // A tie between a tempo and its double or half goes to the one most music is counted at.
                val octaves = kotlin.math.ln(60.0 / grid.period / 115.0) / kotlin.math.ln(2.0) / 1.2
                val score = grid.regularity * kotlin.math.exp(-.5 * octaves * octaves)
                if (score > bestScore) { bestScore = score; best = grid }
            }
        }
        return best
    }

    /** The grid through [seed] near [period], stretched outwards over the beats it meets; null when it loses them. */
    private fun grow(beats: DoubleArray, seed: Double, period: Double): Grid? {
        var a = seed; var b = period
        for ((turn, reach) in REACH.withIndex()) {
            val tolerance = b * if (turn < 4) ON_GRID else .09
            val x = ArrayList<Double>(); val y = ArrayList<Double>()
            for (t in beats) {
                val k = Math.rint((t - a) / b)
                if (abs(t - a - k * b) < tolerance && abs(t - a) <= reach * 1.5 + b) { x += k; y += t }
            }
            if (x.size < 4) return null
            val (at, step) = line(x, y)
            if (abs(step / period - 1.0) > .06) return null
            a = at; b = step
        }
        val tolerance = max(.03, .08 * b)
        val places = HashSet<Long>(); var on = 0; var off = 0.0; var first = Long.MAX_VALUE; var last = Long.MIN_VALUE
        for (t in beats) {
            val k = Math.rint((t - a) / b).toLong()
            first = min(first, k); last = max(last, k)
            if (abs(t - a - k * b) < tolerance) { on++; places += k; off += (t - a - k * b) * (t - a - k * b) }
        }
        if (on == 0) return null
        val precision = on.toDouble() / beats.size; val recall = places.size.toDouble() / (last - first + 1)
        // Beats that swing around their places by more than 15 ms (a band without a click) hold two titles together less and less.
        val loose = ((kotlin.math.sqrt(off / on) - .015) / .06).coerceIn(0.0, .5)
        val regularity = 2 * precision * recall / (precision + recall) * min(1.0, beats.size / 12.0) * (1 - loose)
        return Grid(a + b * ((first + last) / 2), b, regularity)
    }

    /** How far from its seed a grid looks for beats, turn after turn, in seconds (before a margin). */
    private val REACH = doubleArrayOf(4.0, 8.0, 16.0, 99.0, 99.0, 99.0)

    /** Intercept and slope of the least-squares line y = a + b x. */
    private fun line(x: List<Double>, y: List<Double>): Pair<Double, Double> {
        val mx = x.average(); val my = y.average()
        var sxx = 0.0; var sxy = 0.0
        for (i in x.indices) { sxx += (x[i] - mx) * (x[i] - mx); sxy += (x[i] - mx) * (y[i] - my) }
        val b = if (sxx > 0) sxy / sxx else (y.last() - y.first()) / max(1, y.size - 1)
        return (my - b * mx) to b
    }

    /**
     * A grid outside the range Ketmix mixes in is brought into it, on a downbeat when beats are dropped. r12: inside it
     * the network's own octave stands (the signal analysis, read at twice the tempo in 5 of 150 stretches, no longer moves it).
     */
    internal fun fold(grid: Grid, downbeats: DoubleArray): Grid {
        var period = grid.period
        var anchor = grid.anchor
        if (60.0 / period > BeatAnalysis.MAX_BPM) {
            period *= 2
            downbeats.minByOrNull { abs(it - anchor) }?.let { d -> anchor = anchor + Math.rint((d - anchor) / grid.period) * grid.period }
        } else if (60.0 / period < BeatAnalysis.MIN_BPM) period /= 2
        return Grid(anchor, period, grid.regularity)
    }

    /**
     * Beats from the grid's anchor to a first beat of a bar (0..3): where half of the downbeats or more fall; -1 when
     * they do not (bars of three, or a network that does not say).
     */
    internal fun barOffset(grid: Grid, downbeats: DoubleArray): Int {
        val votes = IntArray(4)
        for (d in downbeats) votes[Math.floorMod(Math.rint((d - grid.anchor) / grid.period).toLong(), 4L).toInt()]++
        val best = votes.indices.maxByOrNull { votes[it] } ?: return -1
        return if (votes[best] >= 2 && votes[best] * 2 >= downbeats.size) best else -1
    }

    /**
     * r12: the signal analysis when the network was not sure of a grid of its own, less trusted when the beats it did
     * hear are not on it (or it heard hardly any): on the tuning songs the seven such grids were all wrong, and the
     * three the network's beats agree with were right.
     */
    fun doubted(dsp: SegmentAnalysis, times: BeatPost.Times, originMs: Double, ending: Boolean?): SegmentAnalysis {
        if (!dsp.hasBeat) return dsp
        val heard = times.beats.within(zone(dsp, originMs, ending))
        val on = heard.count { BeatAnalysis.nearestBeatError(dsp, originMs + it * 1000.0) < ON_GRID * dsp.beatMs }
        return if (heard.size >= MIN_BEATS && on >= .45 * heard.size) dsp else dsp.copy(confidence = dsp.confidence * DOUBT)
    }
    private const val DOUBT = .7f

    /**
     * Ketmix's own bars, moved onto the model's beats: used when the model found its beats but no steady
     * bars, and the two agree on where the beats are.
     */
    private fun bridge(dsp: SegmentAnalysis, model: SegmentAnalysis): Int {
        if (!dsp.hasBeat || dsp.barOffset < 0) return -1
        val start = dsp.beatAtMs + dsp.barOffset * dsp.beatMs
        val beats = (start - model.beatAtMs) / model.beatMs
        return if (abs(beats - beats.roundToInt()) <= .15) ((beats.roundToInt() % 4) + 4) % 4 else -1
    }

    /** The bar of the phrase grid nearest to the signal analysis' own phrase start, on the model's bars. */
    private fun phrase(dsp: SegmentAnalysis, model: SegmentAnalysis): Double {
        if (dsp.phraseAtMs < 0 || model.barOffset < 0) return -1.0
        val bar = model.beatMs * 4.0
        val first = model.beatAtMs + model.barOffset * model.beatMs
        return first + ((dsp.phraseAtMs - first) / bar).roundToInt() * bar
    }

    /** What Ketmix keeps of a stretch whose signal analysis is [dsp] once the network heard [times] in it. */
    fun read(times: BeatPost.Times, dsp: SegmentAnalysis, originMs: Double, ending: Boolean?): SegmentAnalysis =
        merge(dsp, segment(times, dsp, originMs, ending)).let { if (it.analyser == SegmentAnalysis.BEAT_TRIED) doubted(it, times, originMs, ending) else it }

    /** The reading to keep: the model's when it is sure of itself and does not contradict a sure signal analysis, otherwise [dsp]. */
    fun merge(dsp: SegmentAnalysis, model: SegmentAnalysis?): SegmentAnalysis {
        val tried = dsp.copy(analyser = SegmentAnalysis.BEAT_TRIED)
        if (model == null || model.confidence < MIN_CONFIDENCE) return tried
        val agree = !dsp.hasBeat || abs(model.bpm / dsp.bpm - 1f) <= .03f
        if (!agree && dsp.confidence >= .85f && model.confidence < .8f) return tried
        val bar = if (model.barOffset >= 0) model.barOffset else bridge(dsp, model)
        val adopted = model.copy(barOffset = bar)
        return dsp.copy(
            bpm = adopted.bpm, beatAtMs = adopted.beatAtMs, confidence = adopted.confidence, barOffset = bar,
            phraseAtMs = phrase(dsp, adopted), analyser = SegmentAnalysis.BEAT_THIS)
    }
}
