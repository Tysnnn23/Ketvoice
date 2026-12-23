package com.ketvoice.app.automix

import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToLong

/**
 * r12: the last word on where a transition of the automatic style starts, how long it lasts and where the next title comes
 * in. [TransitionPlanner] chooses the kind from tempo, key and ending; its places came from a few measures (where the level
 * falls, where the sound stops) and, on whole real songs, left holes: four crossings in ten had a second or more well
 * under both titles, because an ending dies away long before it is silent and an intro is often quiet for seconds.
 *
 * With both stretches' [SoundProfile] the sum of the two decks can be foreseen through the very curves they will follow
 * ([DeckAutomation]). A few hundred neighbours of the plan (start on the bars or half seconds of the ending, lengths the
 * pair may have, the swap on another bar, the entry after a silent lead-in, a blend in time where the ending was thought
 * too short for one) are given one [cost] and the cheapest is played: holes and dips, two voices at once, words and music
 * never heard, instruments off each other's beat. The plan itself is among them, so nothing is moved without a gain.
 * Deterministic; without profiles (Light, Lite, a reading kept from before) nothing changes.
 */
internal object PlanTuner {
    /** What the planner allows for this pair, whatever it costs. */
    class Limits(val end: Long, val sungUntil: Long?, val counts: IntArray, val rate: Float, val inTime: Boolean, val crossfadeMs: Long, val skippableMs: Long, val leadMs: Long)

    private const val STEP = SoundProfile.STEP_MS
    /** A neighbour must be better than the planner's own place by this much. */
    private const val WORTH = .25f
    private const val QUIET_DB = 25f

    fun tunes(plan: MixPlan): Boolean = plan.mixes && plan.loopUs == 0L && plan.glide == null && !plan.loop && !plan.tail && plan.cutMs < 0 &&
        (plan.kind == MixKind.Beatmatch || plan.kind == MixKind.Filter || plan.kind == MixKind.Wash || plan.kind == MixKind.Crossfade)

    /** [plan] or the better place found for it; [finish] applies the planner's own checks (a plan it refuses is not played). */
    fun tune(plan: MixPlan, out: MixFacts, incoming: MixFacts, limits: Limits, finish: (MixPlan) -> MixPlan): MixPlan {
        val a = out.analysis ?: return plan; val b = incoming.analysis ?: return plan
        val pa = a.profile ?: return plan; val pb = b.profile ?: return plan
        if (pa.steps < 12 || pb.steps < 12) return plan
        val view = View(a, b, pa, pb, out, incoming)
        var best = plan; var bestCost = cost(plan, view) - WORTH
        for (candidate in candidates(plan, a, b, view, limits)) {
            // The costly checks only for a plan that would be taken.
            val price = cost(candidate, view)
            if (price >= bestCost) continue
            val whole = finish(candidate)
            if (!whole.mixes) continue
            val real = if (whole.outMs != candidate.outMs || whole.inMs != candidate.inMs) cost(whole, view) else price
            if (real < bestCost) { best = whole; bestCost = real }
        }
        return best
    }

    /** True when a cut (a build, a drop) leaves out more than a breath of (likely) singing, or [MUSIC_AT_MOST] of either title. */
    fun wastes(plan: MixPlan, out: MixFacts, incoming: MixFacts): Boolean {
        val a = out.analysis ?: return false; val b = incoming.analysis ?: return false
        val v = View(a, b, a.profile ?: return false, b.profile ?: return false, out, incoming)
        val (music, words) = leftOut(plan.outMs, v)
        return words > WORDS_AT_MOST || music > MUSIC_AT_MOST || plan.inMs - v.audibleFrom > MUSIC_AT_MOST * 1000
    }
    private const val WORDS_AT_MOST = 1.5f
    private const val MUSIC_AT_MOST = 8f

    // ---------------------------------------------------------------- neighbours

    private fun candidates(plan: MixPlan, a: SegmentAnalysis, b: SegmentAnalysis, view: View, limits: Limits): Sequence<MixPlan> =
        if (limits.inTime) inTime(plan, a, b, view, limits) + (if (plan.kind == MixKind.Beatmatch) emptySequence() else crossings(plan, a, b, view, limits))
        else crossings(plan, a, b, view, limits)

    /** The earliest start: never before the last words (but for the lead the planner allows), nor more music left out than the budget. */
    private fun earliest(a: SegmentAnalysis, overlap: Long, limits: Limits): Long =
        max(max(a.startMs + 1_000L, limits.sungUntil?.minus(limits.leadMs) ?: 0L), limits.end - overlap - limits.skippableMs)

    private fun entries(b: SegmentAnalysis, view: View): List<Long> = listOf(b.soundStartMs, view.audibleFrom).distinct()

    private fun crossings(plan: MixPlan, a: SegmentAnalysis, b: SegmentAnalysis, view: View, limits: Limits): Sequence<MixPlan> = sequence {
        val kind = if (plan.kind == MixKind.Trim) (if (a.hasBeat) MixKind.Filter else MixKind.Wash) else plan.kind
        for (length in LENGTHS) {
            if (length > limits.crossfadeMs * 3 / 2) continue
            val from = earliest(a, length, limits); val until = limits.end - length
            for (start in places(a, from, until)) for (entry in entries(b, view))
                yield(plan.copy(kind = kind, outMs = start, inMs = entry, overlapMs = length, onBeat = false, beatMs = 0f,
                    hold = if (kind == MixKind.Crossfade) plan.hold else if (start >= a.fallMs - 400L) .55f else .2f,
                    onPhrase = a.phraseStarts(start - 60.0, start + 60.0).isNotEmpty(),
                    sungUntilMs = limits.sungUntil?.takeIf { it > start } ?: -1L))
        }
    }

    /** Where a crossing may start: the bars of the ending when they are known, else every half second. */
    private fun places(a: SegmentAnalysis, from: Long, until: Long): List<Long> {
        if (until < from) return emptyList()
        val out = ArrayList<Long>()
        if (a.hasBeat) { var at = a.barAtOrAfter(from.toDouble()); while (at <= until && out.size < 80) { out += at.roundToLong(); at += a.beatMs * if (a.barOffset >= 0) 4.0 else 2.0 } }
        else { var at = from; while (at <= until && out.size < 80) { out += at; at += STEP } }
        out += until
        return out
    }

    private fun inTime(plan: MixPlan, a: SegmentAnalysis, b: SegmentAnalysis, view: View, limits: Limits): Sequence<MixPlan> = sequence {
        val beat = CutBudget.barMs(a) / 4.0
        val barred = a.barOffset >= 0 && b.barOffset >= 0
        val surest = min(a.confidence, b.confidence)
        val firsts = entries(b, view).map { if (b.barOffset >= 0) b.barAtOrAfter(it - 20.0) else b.beatAtOrAfter(it - 20.0) }.distinct()
        for (count in limits.counts) {
            // A grid that is not quite regular is only followed for a few bars.
            if (count > 32 && surest < LONG_GRID) continue
            val overlap = (count * beat).roundToLong()
            val from = earliest(a, overlap, limits); val until = limits.end - overlap
            if (until < from) continue
            for (first in firsts) {
                val inMs = first.roundToLong().coerceAtLeast(0L)
                val inBar = if (barred) BlendFit.barIndex(b, inMs.toDouble()) else -1
                var at = a.beatAtOrAfter(from.toDouble()); var tried = 0
                while (at <= until + 1 && tried < 40) {
                    if (inBar < 0 || BlendFit.barIndex(a, at) == inBar) {
                        tried++
                        for (share in SWAPS) {
                            val swap = BlendFit.swapBeat(a, at + overlap * share)
                            if (swap - at < 2 * beat || at + overlap - swap < 2 * beat) continue
                            yield(plan.copy(kind = MixKind.Beatmatch, outMs = at.roundToLong(), inMs = inMs, overlapMs = overlap, rate = limits.rate,
                                swapMs = swap.roundToLong(), beatMs = beat.toFloat(), outGain = BlendFit.outGain(a, b), hold = 0f,
                                reason = if (plan.kind == MixKind.Beatmatch) plan.reason.replaceFirst(BEATS, "$count beats") else "$count beats",
                                onPhrase = a.phraseStarts(at - 60.0, at + 60.0).isNotEmpty(),
                                sungUntilMs = limits.sungUntil?.takeIf { it > at.roundToLong() } ?: -1L))
                        }
                    }
                    at += a.beatMs
                }
            }
        }
    }

    // ---------------------------------------------------------------- what it would sound like

    /** Both titles as the cost reads them. */
    class View(val a: SegmentAnalysis, val b: SegmentAnalysis, val pa: SoundProfile, val pb: SoundProfile, val out: MixFacts, val incoming: MixFacts) {
        val musicEnd = CutBudget.musicEnd(a)
        /** The first moment of the incoming title that is not next to silence. */
        val audibleFrom: Long = run {
            var at = b.soundStartMs
            while (at < b.soundStartMs + 12_000L && pb.levelAt(at.toDouble()) < pb.body - QUIET_DB && (incoming.vocalStartMs ?: Long.MAX_VALUE) > at + STEP) at += STEP
            at
        }
        private val outKnown = out.sungLines.isNotEmpty(); private val inKnown = incoming.sungLines.isNotEmpty() || incoming.vocalStartMs != null
        /** 0..1: sung at [ms] by the lyrics when there are some, else as far as the mix lets one guess. */
        fun outVoice(ms: Double): Float = if (outKnown) sung(out.sungLines, ms) else guess(pa.voiceAt(ms))
        fun inVoice(ms: Double): Float = if (incoming.sungLines.isNotEmpty()) sung(incoming.sungLines, ms) else if (inKnown) (if (ms >= incoming.vocalStartMs!!) 1f else 0f) else guess(pb.voiceAt(ms))
        private fun sung(lines: List<LongRange>, ms: Double) = if (lines.any { ms >= it.first && ms <= it.last }) 1f else 0f
        /** Under one chance in three nobody is counted as singing; a guess never counts as much as a known line. */
        private fun guess(p: Float) = ((p - .35f) / .5f).coerceIn(0f, 1f) * .7f
    }

    private fun power(db: Float) = 10f.pow(db / 10f)

    /** Roughly what a filter takes from the level of a full mix, in dB. */
    internal fun filterLoss(highPassHz: Float, lowPassHz: Float): Float {
        val low = if (highPassHz <= 40f) 0f else (2.6f * ln(highPassHz / 40f) / ln(2f)).coerceAtMost(18f)
        val high = if (lowPassHz <= 0f || lowPassHz >= 6_000f) 0f else (1.4f * ln(6_000f / lowPassHz) / ln(2f)).coerceAtMost(12f)
        return low + high
    }

    /** What there is to say against [plan], 0 = nothing. Terms and weights are those of tools/ketmix-bench/score.py where both exist. */
    fun cost(plan: MixPlan, v: View): Float {
        val outgoing = DeckAutomation.outgoing(plan.copy(stems = false)); val incoming = DeckAutomation.incoming(plan.copy(stems = false))
        val before = 8_000L; val after = 8_000L
        val steps = ((before + plan.overlapMs + after) / STEP).toInt() + 1
        val sum = FloatArray(steps); var voices = 0f; var both = 0f; var bodyA = 0f; var bodyB = 0f; var na = 0; var nb = 0
        for (i in 0 until steps) {
            val at = plan.outMs - before + i * STEP + STEP / 2.0
            val inAt = plan.inMs + (at - plan.outMs) * plan.rate.toDouble()
            val la = v.pa.levelAt(at); val lb = if (inAt >= 0) v.pb.levelAt(inAt) else SoundProfile.SILENCE
            val us = (at * 1000).toLong(); val inUs = (inAt * 1000).toLong()
            val heardA = if (at >= plan.outMs + plan.overlapMs) SoundProfile.SILENCE else la + gainDb(outgoing, us)
            val heardB = if (at < plan.outMs) SoundProfile.SILENCE else lb + gainDb(incoming, inUs)
            sum[i] = power(heardA) + power(heardB)
            if (i * STEP < before - 2_000L) { bodyA += power(la); na++ }
            if (at > plan.outMs + plan.overlapMs + 2_000L) { bodyB += power(lb); nb++ }
            if (abs(heardA - heardB) < 18f && max(heardA, heardB) > -50f) {
                both += STEP / 1000f
                voices += v.outVoice(at) * v.inVoice(inAt) * STEP / 1000f
            }
        }
        val pre = 10f * log10(bodyA / max(1, na) + 1e-10f); val post = 10f * log10(bodyB / max(1, nb) + 1e-10f)
        val floor = min(pre, post)
        var hole = 0f; var dip = 0f
        for (i in (before / STEP).toInt() - 4 until steps - 2) {
            if (10f * log10((sum[i] + sum[i + 1]) / 2 + 1e-10f) < floor - 10f) hole += STEP / 1000f
            var wide = 0f; var n = 0
            for (j in max(0, i - 2)..min(steps - 1, i + 3)) { wide += sum[j]; n++ }
            dip = max(dip, floor - 10f * log10(wide / n + 1e-10f))
        }
        return .7f * hole + .4f * max(0f, min(dip, 20f) - 2f) + VOICES * min(8f, voices) + left(plan, v) + entered(plan, v) + shape(plan, v, both)
    }

    private fun gainDb(deck: DeckAutomation, us: Long): Float {
        val gain = deck.gain.at(us) * max(deck.dry.at(us), deck.reverb.at(us) * .5f)
        if (gain < 1e-4f) return -90f
        return 20f * log10(gain) - filterLoss(deck.highPassHz.at(us), deck.lowPassHz.at(us))
    }

    /** The outgoing title's music and words nobody hears, and a line cut short. */
    private fun left(plan: MixPlan, v: View): Float {
        // The last fifth of a blend is all but silent for it.
        val gone = plan.outMs + plan.overlapMs * 8 / 10
        val (music, words) = leftOut(gone, v)
        val cut = min(v.outVoice(gone - 600.0), v.outVoice(gone + 600.0))
        return .06f * music + .15f * max(0f, music - 8f) + .4f * words + 1.2f * cut
    }

    /** Seconds of the outgoing title's music and of its (likely) singing after [gone]. */
    private fun leftOut(gone: Long, v: View): Pair<Float, Float> {
        var music = 0f; var words = 0f
        var at = gone + STEP / 2
        while (at < v.a.startMs + v.a.lengthMs) {
            if (v.pa.levelAt(at.toDouble()) > v.pa.body - QUIET_DB) music += STEP / 1000f
            words += v.outVoice(at.toDouble()) * STEP / 1000f
            at += STEP
        }
        return music to words
    }

    /** The same for the incoming title's start. */
    private fun entered(plan: MixPlan, v: View): Float {
        var music = 0f; var words = 0f
        var at = v.b.soundStartMs + STEP / 2
        while (at < plan.inMs) {
            if (v.pb.levelAt(at.toDouble()) > v.pb.body - QUIET_DB) music += STEP / 1000f
            words += v.inVoice(at.toDouble()) * STEP / 1000f
            at += STEP
        }
        return .15f * music + .5f * words
    }

    /** What makes a change over musical beside its sound: in time, on a phrase, both titles together long enough but not for ever. */
    private fun shape(plan: MixPlan, v: View, both: Float): Float {
        val phrase = if (plan.onPhrase) -.5f else 0f
        if (plan.kind == MixKind.Beatmatch) {
            val clash = if (plan.clash) .15f * both else 0f
            return IN_TIME + phrase + clash - .08f * min(both, 16f) + if (v.a.barOffset < 0 || v.b.barOffset < 0) .3f else 0f
        }
        // Two pulses that do not meet are heard as such after a couple of seconds.
        val rub = if (plan.reason.startsWith("far apart")) .5f else if (v.a.hasBeat && v.b.hasBeat) .3f else if (v.a.hasBeat || v.b.hasBeat) .12f else .04f
        return phrase + rub * max(0f, both - 2f) + .4f * max(0f, 1.5f - both)
    }

    private const val VOICES = .6f
    private const val IN_TIME = -1.5f
    private const val LONG_GRID = .8f
    private val LENGTHS = longArrayOf(2_500L, 4_000L, 6_000L, 8_000L, 10_000L, 12_000L)
    private val SWAPS = doubleArrayOf(.5, .25, .75)
    private val BEATS = Regex("^\\d+ beats")
}
