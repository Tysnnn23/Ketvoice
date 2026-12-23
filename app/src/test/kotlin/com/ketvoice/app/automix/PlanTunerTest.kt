package com.ketvoice.app.automix

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

/** 9.2: grids from an imperfect network, the likely voice, and the places [PlanTuner] finds. */
class PlanTunerTest {
    // ---------------------------------------------------------------- beats

    private val stretch = SegmentAnalysis(150_000, 45_000, soundStartMs = 150_000, soundEndMs = 195_000)

    /** 96 BPM where the network misses beats, adds off-beats for a while and counts at half the tempo in the last bars. */
    @Test fun aGridIsFoundThroughMissedAddedAndHalvedBeats() {
        val period = .625
        val beats = ArrayList<Double>()
        for (k in 0 until 72) {
            val at = .2 + k * period
            if (k >= 60 && k % 2 == 1) continue
            if (k % 11 == 5) continue
            beats += at + if (k % 3 == 0) .006 else -.004
            if (k in 44..50) beats += at + period / 2
        }
        val a = BeatMapping.segment(BeatPost.Times(beats.sorted().toDoubleArray(), DoubleArray(18) { .2 + (4 * it + 1) * period }), stretch, 150_000.0, ending = true)!!
        assertEquals(96f, a.bpm, .3f)
        assertTrue("sure enough: ${a.confidence}", a.confidence >= BlendFit.STEADY_GRID)
        val error = (a.beatAtMs - 150_200.0) / 625.0
        assertEquals(0.0, error - Math.rint(error), .03)
        val bar = (a.beatAtMs + a.barOffset * a.beatMs - 150_200.0 - 625.0) / 2_500.0
        assertEquals("the bars of the downbeats", 0.0, bar - Math.rint(bar), .03)
    }

    /** A band that slows down by 3 % over the stretch: the grid is the one of the bars a mix is played in. */
    @Test fun aDriftingTitleIsReadWhereTheMixIsPlayed() {
        val beats = ArrayList<Double>(); var t = .1; var p = .5
        while (t < 44.9) { beats += t; t += p; p *= 1.00033 }
        val a = BeatMapping.segment(BeatPost.Times(beats.toDoubleArray(), DoubleArray(0)), stretch, 150_000.0, ending = true)!!
        val late = beats.filter { it > 30 }.map { b -> val e = (150_000.0 + b * 1000 - a.beatAtMs) / a.beatMs; abs(e - Math.rint(e)) * a.beatMs }
        assertTrue("within 35 ms over the last 15 s: ${late.max()}", late.max() < 35.0)
    }

    @Test fun aSignalGridTheNetworkContradictsIsTrustedLess() {
        val dsp = stretch.copy(bpm = 120f, beatAtMs = 150_000.0, confidence = .6f)
        val offbeat = BeatPost.Times(DoubleArray(20) { 21.25 + it }, DoubleArray(0))
        assertTrue(BeatMapping.doubted(dsp, offbeat, 150_000.0, true).confidence < SegmentAnalysis.MIN_CONFIDENCE)
        val same = BeatPost.Times(DoubleArray(20) { 21.0 + it }, DoubleArray(0))
        assertEquals(dsp, BeatMapping.doubted(dsp, same, 150_000.0, true))
    }

    // ---------------------------------------------------------------- the likely voice

    /** Wide steady chords all along; from 10 s to 20 s a voice in the middle, gliding, with its harmonics. */
    @Test fun aVoiceIsLikelyWhereOneGlidesInTheMiddle() {
        val rate = 44_100; val guess = VoiceGuess(rate)
        var phase = 0.0
        for (i in 0 until rate * 30) {
            val t = i.toDouble() / rate
            var l = 0.0; var r = 0.0
            for ((k, f) in doubleArrayOf(110.0, 220.0, 277.2, 329.6, 440.0, 659.3, 880.0).withIndex()) {
                val s = .05 * sin(2 * PI * f * t); if (k % 2 == 0) { l += s; r += .3 * s } else { r += s; l += .3 * s }
            }
            if (t >= 10 && t < 20) {
                phase += 2 * PI * (260 + 40 * sin(2 * PI * .4 * t) + 12 * sin(2 * PI * 5.5 * t)) / rate
                var v = 0.0; for (h in 1..12) v += sin(h * phase) / h
                l += .12 * v; r += .12 * v
            }
            guess.add(l.toFloat(), r.toFloat())
        }
        val read = guess.read(60)
        val sung = (22..37).map { read[it].toInt() }.average(); val not = ((2..16) + (44..57)).map { read[it].toInt() }.average()
        assertTrue("sung $sung, not $not", sung > 60 && not < 35)
    }

    @Test fun aProfileIsKeptAsItWas() {
        val p = SoundProfile(3_000, ByteArray(90) { (-it).toByte() }, ByteArray(90) { (it % 101).toByte() })
        assertEquals(p, SoundProfile.decode(p.encode(), 3_000))
        val a = SegmentAnalysis(3_000, 45_000, 120f, 3_000.0, .8f, profile = p)
        assertEquals(p, AnalysisStore.decode(AnalysisStore.encode(a))!!.profile)
        assertNull(SoundProfile.decode("not base64 !", 0))
        assertEquals(SoundProfile.SILENCE, p.levelAt(0.0), 0f)
    }

    // ---------------------------------------------------------------- places

    private val duration = 200_000L
    private fun profile(startMs: Long, seconds: Int, level: (Double) -> Double, voice: (Double) -> Double) =
        SoundProfile(startMs, ByteArray(seconds * 2) { level(startMs / 1000.0 + it * .5).toInt().coerceIn(-96, 0).toByte() }, ByteArray(seconds * 2) { voice(startMs / 1000.0 + it * .5).toInt().toByte() })

    /** Full until 186 s, then a last chord dying away over 13 s. */
    private fun ending(bpm: Float = 0f, voice: (Double) -> Double = { 0.0 }) = SegmentAnalysis(155_000, 45_000, bpm, 155_000.0, if (bpm > 0) .9f else 0f, if (bpm > 0) 0 else -1, -14f,
        155_000, 199_000, 155_000, 187_000, false, false, profile = profile(155_000, 45, { if (it < 186) -14.0 else -14 - (it - 186) * 3 }, voice))
    /** Six quiet seconds, then the band. */
    private fun start(bpm: Float = 0f, voice: (Double) -> Double = { 0.0 }) = SegmentAnalysis(0, 40_000, bpm, 0.0, if (bpm > 0) .9f else 0f, if (bpm > 0) 0 else -1, -14f,
        0, 40_000, 6_000, 40_000, profile = profile(0, 40, { if (it < 6) -34.0 else -14.0 }, voice))

    private fun plan(a: SegmentAnalysis, b: SegmentAnalysis) = TransitionPlanner.plan(MixFacts(duration, a), MixFacts(duration, b), MixContext(), MixSettings())
    private fun cost(p: MixPlan, a: SegmentAnalysis, b: SegmentAnalysis) = PlanTuner.cost(p, PlanTuner.View(a, b, a.profile!!, b.profile!!, MixFacts(duration, a), MixFacts(duration, b)))

    @Test fun aDyingEndingAndAQuietStartLeaveNoHole() {
        val a = ending(); val b = start()
        val old = plan(a.copy(profile = null), b.copy(profile = null)); val new = plan(a, b)
        assertTrue("$old", new.mixes && new.kind == old.kind)
        // The band is in within a second and a half of the moment the last chord has lost 12 dB.
        val band = new.outMs + ((6_000 - new.inMs) / new.rate).toLong()
        assertTrue("the band enters at $band", band <= 191_500)
        assertTrue(cost(new, a, b) < cost(old, a, b) - 1f)
    }

    @Test fun twoLikelyVoicesAreKeptApart() {
        val a = ending(120f) { if (it < 184) 90.0 else 5.0 }; val b = start(120f) { if (it > 8) 90.0 else 5.0 }
        val p = plan(a, b)
        val meets = p.outMs + ((8_000 - p.inMs) / p.rate).toLong()
        assertTrue("$p: the next voice at $meets", p.kind == MixKind.Beatmatch && meets >= 183_500)
    }

    @Test fun aShortEndingStillGetsABlendInTime() {
        val a = ending(120f).copy(fallMs = 197_500, profile = profile(155_000, 45, { if (it < 197.5) -14.0 else -30.0 }) { 0.0 }); val b = start(122f)
        assertEquals(MixKind.Beatmatch, plan(a, b).kind)
        assertTrue("without a profile it was too short for one", plan(a.copy(profile = null), b.copy(profile = null)).kind != MixKind.Beatmatch)
    }

    /** A click after a long silence is no music that comes back: the title ends where the silence begins. */
    @Test fun aWhisperAfterASilenceIsNoFalseEnding() {
        val quiet = profile(155_000, 45, { if (it < 180) -14.0 else if (it < 190) -96.0 else -55.0 }) { 0.0 }
        val a = ending().copy(soundEndMs = 195_000, fallMs = 179_500, gapFromMs = 180_000, gapUntilMs = 190_000, profile = quiet)
        val p = plan(a, start())
        assertTrue("$p", p.outMs < 180_000 && p.outMs + p.overlapMs <= 180_500)
        val back = a.copy(profile = profile(155_000, 45, { if (it < 180) -14.0 else if (it < 190) -96.0 else -16.0 }) { 0.0 })
        assertTrue(plan(back, start()).outMs >= 190_000)
    }

    /** A last hit at full level: the next title's quiet start is heard under it, left whole, and its band comes in right after. */
    @Test fun aQuietStartComesUpUnderAHardEnding() {
        val a = ending().copy(soundEndMs = 197_000, fallMs = 196_800, hardEnding = true, profile = profile(155_000, 45, { if (it < 197) -14.0 else -80.0 }) { 0.0 })
        val p = plan(a, start())
        assertTrue("$p", p.under && p.outMs + p.overlapMs in 197_000..197_400)
        val band = p.outMs + 6_000 - p.inMs
        assertTrue("the band at $band", band in 196_900..197_600)
        val out = DeckAutomation.outgoing(p); val into = DeckAutomation.incoming(p)
        assertEquals("the last note is left at its level", 1f, out.gain.at(196_990_000), .01f)
        assertEquals("and gone after it", 0f, out.gain.at((p.outMs + p.overlapMs) * 1000), .01f)
        assertEquals(p.gain, into.gain.at((p.inMs + 1_000) * 1000), .01f)
        // Without the decks' effects it cannot be played: the next title follows.
        assertTrue(!TransitionPlanner.plan(MixFacts(duration, a), MixFacts(duration, start()), MixContext(effects = false), MixSettings()).under)
    }

    /** A drop 14 s into the next title, or a build over somebody's last words, is not worth what it leaves out. */
    @Test fun aCutThatWastesMusicGivesWayToABlend() {
        val a = ending(120f) { if (it < 198) 90.0 else 5.0 }; val b = start(150f)
        assertTrue(PlanTuner.wastes(MixPlan(MixKind.Rise, outMs = 186_000, overlapMs = 500, cut = true), MixFacts(duration, a), MixFacts(duration, b)))
        assertTrue(plan(a, b).kind != MixKind.Rise)
        val quiet = ending(120f)
        assertTrue(!PlanTuner.wastes(MixPlan(MixKind.Rise, outMs = 191_000, overlapMs = 500, cut = true), MixFacts(duration, quiet), MixFacts(duration, b)))
        assertTrue(PlanTuner.wastes(MixPlan(MixKind.Rise, outMs = 191_000, inMs = 14_000, overlapMs = 500, cut = true), MixFacts(duration, quiet), MixFacts(duration, b)))
    }

    @Test fun albumsPickedStylesAndTheListenersPointsAreLeftAlone() {
        val a = ending(120f); val b = start(122f); val bare = a.copy(profile = null) to b.copy(profile = null)
        fun same(context: MixContext, settings: MixSettings, exit: Long = -1) = assertEquals(
            TransitionPlanner.plan(MixFacts(duration, bare.first, userExitMs = exit), MixFacts(duration, bare.second), context, settings),
            TransitionPlanner.plan(MixFacts(duration, a, userExitMs = exit), MixFacts(duration, b), context, settings))
        same(MixContext(sameAlbumInOrder = true), MixSettings())
        same(MixContext(), MixSettings(style = MixStyle.Tempo)); same(MixContext(), MixSettings(style = MixStyle.Fade))
        same(MixContext(), MixSettings(intensity = 0)); same(MixContext(), MixSettings(), exit = 180_000)
    }

    /** « Boucle »: a title that enters on the third beat of its bar meets the looped bars two beats in, first beat on first beat. */
    @Test fun aPickupMeetsTheLoopedBars() {
        val a = SegmentAnalysis(155_000, 45_000, 120f, 155_000.0, .9f, 0, -14f, 155_000, 199_000, 155_000, 183_000, true, false)
        val b = SegmentAnalysis(0, 40_000, 120f, 0.0, .9f, 2, -14f, 0, 40_000, 0, 40_000)
        val p = TransitionPlanner.plan(MixFacts(duration, a, vocalEndMs = 165_000), MixFacts(duration, b, vocalStartMs = 30_000), MixContext(), MixSettings())
        assertTrue("$p", p.loopUs > 0L)
        assertEquals(BlendFit.barIndex(b, p.inMs.toDouble()), BlendFit.barIndex(a, p.outMs.toDouble()))
    }

    @Test fun theSamePairAlwaysGivesTheSamePlan() = assertEquals(plan(ending(120f), start(123f)), plan(ending(120f), start(123f)))
}
