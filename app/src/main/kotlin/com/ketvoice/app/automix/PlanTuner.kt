package com.ketvoice.app.automix

import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToLong

/**
 * 9.2: the last word on where a transition of the automatic style starts, how long it lasts and where the next title comes
 * in. [TransitionPlanner] chooses the kind from tempo, key and ending; its places came from a few measures (where the level
 * falls, where the sound stops) and, on whole real songs, left holes: four crossings in ten had a second or more well
 * under both titles, because an ending dies away long before it is silent and an intro is often quiet for seconds.
 *
 * With both stretches' [SoundProfile] the sum of the two decks can be foreseen through the very curves they will follow
 * ([DeckAutomation]). A few hundred neighbours of the plan (start on the bars or seconds of the ending, lengths the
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

    /** Test seam: every neighbour and its cost. */
    internal var watch: ((MixPlan, Float) -> Unit)? = null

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
            watch?.invoke(candidate, price)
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
        under(plan, a, b, view) + (if (limits.inTime) inTime(plan, a, b, view, limits) else emptySequence()) +
            (if (plan.kind == MixKind.Beatmatch || plan.kind == MixKind.Echo) emptySequence() else crossings(plan, a, b, view, limits))

    /**
     * A title that ends by itself (on a last note, or one that rings out) into one that starts quietly: that start is heard
     * under the last bars, which are left exactly as they are, and the next band comes in on the beat after the last note,
     * or as it dies away. Nothing of either title is left out nor covered; without it such pairs had seconds of near
     * silence after the last note, an echo or not.
     */
    private fun under(plan: MixPlan, a: SegmentAnalysis, b: SegmentAnalysis, view: View): Sequence<MixPlan> = sequence {
        if (a.fadeOut) return@sequence
        val start = max(0L, view.audibleFrom - 40L)
        // How long the start stays well under the outgoing title, and where its band comes in.
        val quiet = view.pa.body - UNDER_DB
        var until = view.audibleFrom
        while (until < start + UNDER_AT_MOST && view.pb.levelAt(until + STEP / 2.0) <= quiet) until += STEP
        val beats = a.hasBeat && b.hasBeat
        val band = if (until >= start + UNDER_AT_MOST) null else if (b.hasBeat) b.barAtOrAfter(until - b.beatMs.toDouble()).coerceAtLeast(start.toDouble()) else until.toDouble()
        val places = if (a.hardEnding) listOf(view.musicEnd) else listOf(a.fallMs, (a.fallMs + view.musicEnd) / 2).filter { it > view.musicEnd - RING_AT_MOST }
        for (place in places) for (lead in listOfNotNull(band?.let { it - start }, 8_000.0, 6_000.0, 4_000.0, 2_500.0)) {
            if (start + lead > until + 600L) continue
            if (lead > SOFT_LEAD_MS && view.loudest(start, start + lead.toLong()) > view.pa.body - UNDER_DB - 4f) continue
            val after = if (beats) a.beatAtOrAfter(place - a.beatMs * .35) else place + 40.0
            val outMs = (after - lead).roundToLong()
            val overlap = max((lead + UNDER_TAIL_MS).roundToLong(), view.musicEnd - outMs)
            yield(MixPlan(MixKind.Trim, outMs = outMs, inMs = start, overlapMs = overlap, gain = plan.gain, beatMs = if (beats) a.beatMs else 0f,
                reason = if (lead >= 1_500.0) "quiet start under the ending" else "as the last note rings", onBeat = beats && lead == band?.minus(start), hold = (overlap - UNDER_TAIL_MS).toFloat() / overlap))
        }
    }
    /** Two titles that are not in time are left together this long at most, unless the second is softer still. */
    private const val SOFT_LEAD_MS = 5_000.0
    /** An ending that takes longer than this to die away is crossed, not left to ring. */
    private const val RING_AT_MOST = 6_000L
    private const val UNDER_DB = 9f
    private const val UNDER_AT_MOST = 16_000L
    private const val UNDER_TAIL_MS = 240L

    /** The earliest start: never before the last words (but for the lead the planner allows), nor more music left out than the budget. */
    private fun earliest(a: SegmentAnalysis, overlap: Long, limits: Limits): Long =
        max(max(a.startMs + 1_000L, limits.sungUntil?.minus(limits.leadMs) ?: 0L), limits.end - overlap - limits.skippableMs)

    private fun entries(b: SegmentAnalysis, view: View): List<Long> = listOf(b.soundStartMs, view.audibleFrom).distinct()

    private fun crossings(plan: MixPlan, a: SegmentAnalysis, b: SegmentAnalysis, view: View, limits: Limits): Sequence<MixPlan> = sequence {
        val kind = if (plan.kind == MixKind.Trim) (if (a.hasBeat) MixKind.Filter else MixKind.Wash) else plan.kind
        for (length in LENGTHS) {
            val from = earliest(a, length, limits); val until = limits.end - length
            for (entry in entries(b, view)) {
                // Longer than a crossing of this setting only while the next title is still soft.
                if (length > (if (plan.reason.startsWith("far apart")) RADIO_AT_MOST else limits.crossfadeMs) && view.loudest(entry, entry + length * 2 / 3) > view.pa.body - UNDER_DB) continue
                for (start in places(a, from, until)) yield(plan.copy(kind = kind, outMs = start, inMs = entry, overlapMs = length, onBeat = false, beatMs = 0f,
                    hold = if (kind == MixKind.Crossfade) plan.hold else if (start >= a.fallMs - 400L) .55f else .2f,
                    onPhrase = a.phraseStarts(start - 60.0, start + 60.0).isNotEmpty(),
                    sungUntilMs = limits.sungUntil?.takeIf { it > start } ?: -1L))
            }
        }
    }
    /** Two titles far apart change over as on the radio (see [PairFit]). */
    private const val RADIO_AT_MOST = 4_000L

    /** Where a crossing may start: the bars of the ending when they are known, else every second. */
    private fun places(a: SegmentAnalysis, from: Long, until: Long): List<Long> {
        if (until < from) return emptyList()
        val out = ArrayList<Long>()
        if (a.hasBeat) { var at = a.barAtOrAfter(from.toDouble()); while (at <= until && out.size < 80) { out += at.roundToLong(); at += a.beatMs * if (a.barOffset >= 0) 4.0 else 2.0 } }
        else { var at = from; while (at <= until && out.size < 80) { out += at; at += 2 * STEP } }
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
        val clash = MusicalKey.relation(a.key, b.key) == MusicalKey.Relation.Clash
        /** The first moment of the incoming title that is not next to silence. */
        val audibleFrom: Long = run {
            var at = b.soundStartMs
            while (at < b.soundStartMs + 12_000L && pb.levelAt(at.toDouble()) < pb.body - QUIET_DB && (incoming.vocalStartMs ?: Long.MAX_VALUE) > at + STEP) at += STEP
            at
        }
        fun loudest(from: Long, until: Long): Float { var top = SoundProfile.SILENCE; var at = from; while (at < until) { top = max(top, pb.levelAt(at.toDouble())); at += STEP }; return top }
        /** The decks' curves follow the transition, not the titles: the same for every place a transition of one shape may take. */
        private val shapes = HashMap<List<Any>, Levels>()
        fun levels(plan: MixPlan): Levels = shapes.getOrPut(listOf(plan.kind, plan.overlapMs, plan.hold, (plan.swapMs - plan.outMs + 5) / 10, plan.cut, plan.buildMs, plan.cutMs - plan.outMs)) { levelsOf(plan) }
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
    fun cost(plan: MixPlan, v: View): Float = parts(plan, v).sum()

    /** The terms of [cost]: hole, dip, two voices, outgoing title left out, incoming title left out, form. */
    fun parts(plan: MixPlan, v: View): FloatArray {
        val levels = v.levels(plan); val gainA = levels.outgoing; val gainB = levels.incoming
        val steps = gainA.size
        val sum = FloatArray(steps); var voices = 0f; var both = 0f
        var goneAt = plan.outMs.toDouble(); var hereAt = -1.0
        for (i in 0 until steps) {
            val at = plan.outMs - AROUND_MS + i * STEP + STEP / 2.0
            val inAt = plan.inMs + (at - plan.outMs) * plan.rate.toDouble()
            val heardA = v.pa.levelAt(at) + gainA[i]; val heardB = v.pb.levelAt(inAt) + gainB[i]
            if (gainA[i] > THERE_DB) goneAt = at + STEP / 2.0
            if (gainB[i] > THERE_DB && hereAt < 0) hereAt = inAt - STEP / 2.0
            sum[i] = v.pa.powerAt(at) * levels.outgoingPower[i] + v.pb.powerAt(inAt) * levels.incomingPower[i]
            if (abs(heardA - heardB) < 18f && max(heardA, heardB) > -50f) {
                both += STEP / 1000f
                voices += v.outVoice(at) * v.inVoice(inAt) * STEP / 1000f
            }
        }
        // Against the quieter of the two titles where they play in full, not against a quiet start or a dying end: those are the holes.
        val floor = min(v.pa.body, v.pb.body) - 1f
        val empty = power(floor - 10f); var hole = 0f; var least = Float.MAX_VALUE
        for (i in (AROUND_MS / STEP).toInt() - 4 until steps - 2) {
            if ((sum[i] + sum[i + 1]) / 2 < empty) hole += STEP / 1000f
            var wide = 0f; var n = 0
            for (j in max(0, i - 2)..min(steps - 1, i + 3)) { wide += sum[j]; n++ }
            least = min(least, wide / n)
        }
        val dip = floor - 10f * log10(least + 1e-10f)
        return floatArrayOf(.7f * hole, .4f * max(0f, min(dip, 20f) - 2f), VOICES * min(8f, voices), left(goneAt.toLong(), v), entered(plan.inMs, hereAt, v), shape(plan, v, both))
    }

    /** What each deck does to its title's level (dB), half second by half second from [AROUND_MS] before the transition to as long after it. */
    class Levels(val outgoing: FloatArray, val incoming: FloatArray) {
        val outgoingPower = FloatArray(outgoing.size) { power(outgoing[it]) }
        val incomingPower = FloatArray(incoming.size) { power(incoming[it]) }
    }

    private fun levelsOf(plan: MixPlan): Levels {
        val bare = plan.copy(stems = false, sungUntilMs = -1L, voiceDownMs = -1L)
        val outgoing = DeckAutomation.outgoing(bare); val incoming = DeckAutomation.incoming(bare)
        val steps = ((2 * AROUND_MS + plan.overlapMs) / STEP).toInt() + 1
        val a = FloatArray(steps); val b = FloatArray(steps)
        for (i in 0 until steps) {
            val at = plan.outMs - AROUND_MS + i * STEP + STEP / 2.0
            val inAt = plan.inMs + (at - plan.outMs) * plan.rate.toDouble()
            a[i] = if (at >= plan.outMs + plan.overlapMs) GONE_DB else gainDb(outgoing, (at * 1000).toLong())
            b[i] = if (at < plan.outMs) GONE_DB else gainDb(incoming, (inAt * 1000).toLong())
        }
        return Levels(a, b)
    }

    private fun gainDb(deck: DeckAutomation, us: Long): Float {
        val gain = deck.gain.at(us) * max(deck.dry.at(us), deck.reverb.at(us) * .5f)
        if (gain < 1e-4f) return GONE_DB
        return 20f * log10(gain) - filterLoss(deck.highPassHz.at(us), deck.lowPassHz.at(us))
    }

    /** The outgoing title's music and words nobody hears once it is [gone], and a line cut short there. */
    private fun left(gone: Long, v: View): Float {
        val (music, words) = leftOut(gone, v)
        return .13f * music + .4f * max(0f, music - 7f) + .4f * words + CUT_LINE * min(v.outVoice(gone - 500.0), v.outVoice(gone + 500.0))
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

    /** The same for the incoming title's start, before [inMs]; and words already begun when it is first really heard, at [hereMs]. */
    private fun entered(inMs: Long, hereMs: Double, v: View): Float {
        var music = 0f; var words = 0f
        var at = v.b.soundStartMs + STEP / 2
        while (at < inMs) {
            if (v.pb.levelAt(at.toDouble()) > v.pb.body - QUIET_DB) music += STEP / 1000f
            words += v.inVoice(at.toDouble()) * STEP / 1000f
            at += STEP
        }
        val begun = if (hereMs < 0) 0f else min(v.inVoice(hereMs - 400.0), v.inVoice(hereMs + 400.0))
        return .15f * music + .5f * words + CUT_LINE * begun
    }

    /** What makes a change over musical beside its sound: in time, on a phrase, both titles together long enough but not for ever. */
    private fun shape(plan: MixPlan, v: View, both: Float): Float {
        val pulses = v.a.hasBeat && v.b.hasBeat
        if (plan.kind == MixKind.Trim || plan.kind == MixKind.Echo) return if (plan.under) FOLLOWED * (1f - (plan.overlapMs / 3_000f).coerceAtMost(1f)) + (if (pulses) .15f else .08f) * max(0f, both - 3f) else FOLLOWED
        val phrase = if (plan.onPhrase) -.5f else 0f
        if (plan.kind == MixKind.Beatmatch) {
            val clash = if (plan.clash) .15f * both else 0f
            return IN_TIME + phrase + clash - .08f * min(both, 16f) + if (v.a.barOffset < 0 || v.b.barOffset < 0) .3f else 0f
        }
        // Two pulses that do not meet are heard as such after a couple of seconds.
        val rub = if (plan.reason.startsWith("far apart")) .5f else if (pulses) .4f else if (v.a.hasBeat || v.b.hasBeat) .2f else .06f
        return phrase + (rub + if (plan.clash || v.clash) .15f else 0f) * max(0f, both - 2f) + .4f * max(0f, 1.5f - both)
    }

    private const val VOICES = .6f
    private const val CUT_LINE = 1.2f
    /** Under this a deck is no longer (or not yet) listened to. */
    private const val THERE_DB = -12f
    private const val GONE_DB = -90f
    /** How long before and after a transition its level is looked at. */
    private const val AROUND_MS = 8_000L
    private const val IN_TIME = -2f
    /** A title that simply follows the other, however well it lands, is no mix. */
    private const val FOLLOWED = .9f
    private const val LONG_GRID = .8f
    private val LENGTHS = longArrayOf(2_500L, 4_000L, 6_000L, 8_000L, 10_000L, 12_000L)
    private val SWAPS = doubleArrayOf(.5, .25, .75)
    private val BEATS = Regex("^\\d+ beats")
}
