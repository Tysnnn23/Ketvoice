package com.ketvoice.desktop.ketmix

import com.ketvoice.app.automix.AnalysisDepth
import com.ketvoice.app.automix.AnalysisStore
import com.ketvoice.app.automix.AnalysisTap
import com.ketvoice.app.automix.BeatModel
import com.ketvoice.app.automix.LyricTimes
import com.ketvoice.app.automix.VoiceFacts
import com.ketvoice.app.automix.MixContext
import com.ketvoice.app.automix.MixFacts
import com.ketvoice.app.automix.MixKind
import com.ketvoice.app.automix.MixPlan
import com.ketvoice.app.automix.MixPointStore
import com.ketvoice.app.automix.MixSettings
import com.ketvoice.app.automix.MixShape
import com.ketvoice.app.automix.MixShaping
import com.ketvoice.app.automix.MixStyle
import com.ketvoice.app.automix.MixVariety
import com.ketvoice.app.automix.SegmentAnalysis
import com.ketvoice.app.automix.TransitionPlanner
import com.ketvoice.app.data.AppSettings
import com.ketvoice.app.data.Track
import com.ketvoice.app.player.Player
import com.ketvoice.desktop.audio.AudioSource
import com.ketvoice.desktop.audio.Deck
import com.ketvoice.desktop.audio.FfmpegAudioEngine
import com.ketvoice.desktop.audio.FfmpegDecoder
import com.ketvoice.desktop.platform.AppLog
import com.ketvoice.desktop.stems.DesktopVoice
import com.ketvoice.app.stems.StemAudio
import com.ketvoice.app.stems.StemEngine
import com.ketvoice.app.stems.StemStore
import com.ketvoice.app.stems.VoiceActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.min

/**
 * Ketmix on Windows: the shared planning (analysis, [TransitionPlanner], [MixShaping], the style, length
 * and analysis settings) played by [FfmpegAudioEngine]'s two decks. As the current title nears its end the
 * ending and the next title's start are decoded straight from their sources (no silent deck playing fast as
 * on Android: the desktop decoder reads faster than real time), measured with the shared [AnalysisTap], and
 * the plan goes to the engine, which runs the incoming deck sample-locked to the outgoing one. « Suivant »
 * mixes too when [AppSettings.ketmixOnSkip] is on, with the phone's quick filter blend.
 */
object DesktopAutomix {
    enum class Phase { Idle, Preparing, Ready, Mixing }
    data class Ui(val phase: Phase = Phase.Idle, val from: Track? = null, val to: Track? = null, val promoted: Boolean = false, val label: String = "",
                  /** Where the outgoing title starts to mix (its position, ms) once a transition is set; -1 before. */
                  val atMs: Long = -1L)

    private val _ui = MutableStateFlow(Ui())
    /** What the bar shows: the « Mix en cours » badge while two titles play together. */
    val ui: StateFlow<Ui> = _ui

    private const val PREP_MS = 25_000L
    private const val SKIP_OVERLAP_MS = 3_200L
    private const val SKIP_LEAD_MS = 600L
    /** The longest a transition waits for its separations (the quick model takes a few seconds). */
    private const val STEM_WAIT_MS = 30_000L

    @Volatile private var engine: FfmpegAudioEngine? = null
    private var scope: CoroutineScope? = null
    private var jobs: List<Job> = emptyList()
    /** The pair (current entry > next entry) already planned or given up on. */
    @Volatile private var doneKey: String? = null
    @Volatile private var pair: Pair<Track, Track>? = null
    @Volatile private var bypass = false
    private var lastVariant = -1
    private var lastExit = 0
    private var recentKinds: List<MixKind> = emptyList()
    /** The last transition looped a bar: the next one does not. */
    @Volatile private var loopedLast = false

    fun attach(engine: FfmpegAudioEngine, scope: CoroutineScope) {
        jobs.forEach { it.cancel() }
        this.engine = engine
        this.scope = scope
        runCatching { AnalysisStore.init(android.content.Context.app) }
        Player.skipHook = { !bypass && skipMix() }
        jobs = listOf(
            scope.launch { watch() },
            scope.launch { engine.mixStatus.collect(::publish) },
        )
    }

    private fun publish(status: FfmpegAudioEngine.MixStatus) {
        // A transition set and then dropped (a seek, a queue change) may be planned again.
        if (status.phase == FfmpegAudioEngine.MixPhase.Idle && _ui.value.phase == Phase.Ready) doneKey = null
        val p = pair
        KetmixFeedback.playing(status.phase == FfmpegAudioEngine.MixPhase.Mixing)
        _ui.value = when (status.phase) {
            FfmpegAudioEngine.MixPhase.Idle -> if (_ui.value.phase == Phase.Preparing) _ui.value else Ui()
            FfmpegAudioEngine.MixPhase.Scheduled -> Ui(Phase.Ready, p?.first, p?.second, atMs = status.plan?.outMs ?: -1L)
            FfmpegAudioEngine.MixPhase.Mixing -> Ui(Phase.Mixing, p?.first, p?.second, status.promoted,
                status.plan?.let { com.ketvoice.app.automix.MixWords.label(it) }.orEmpty())
        }
    }

    /** Ketmix waits while this is true: a Ketogether guest follows the host's music, transitions included. */
    @Volatile var held: () -> Boolean = { false }

    private suspend fun watch() {
        while (currentCoroutineContextActive()) {
            delay(250)
            val e = engine ?: continue
            val status = e.mixStatus.value
            if (!AppSettings.automix.value || held()) {
                if (status.phase == FfmpegAudioEngine.MixPhase.Scheduled) e.cancelMix()
                doneKey = null
                continue
            }
            if (status.phase != FfmpegAudioEngine.MixPhase.Idle) continue
            val state = Player.state.value
            val current = state.current ?: continue
            if (!state.isPlaying) continue
            reorderOnce(state, current, e.durationMs())
            val next = Player.automixNext() ?: continue
            val key = (state.queueEntryIds.getOrNull(state.index) ?: continue) + ">" + next.entryId
            if (key == doneKey) continue
            val duration = e.durationMs().takeIf { it > 0 } ?: continue
            val depth = AnalysisDepth.of(AppSettings.ketmixAnalysis.value)
            if (duration - e.positionMs() > depth.outroMs + PREP_MS) continue
            val inSource = Player.preloadedSource(next.entryId) ?: continue
            val outSource = Player.loadedSource() ?: continue
            doneKey = key
            try {
                prepare(e, key, current, duration, next.track, outSource, inSource, depth)
            } catch (c: kotlinx.coroutines.CancellationException) { throw c } catch (t: Throwable) {
                AppLog.w("ketmix", "transition not prepared: $t")
                if (_ui.value.phase == Phase.Preparing) _ui.value = Ui()
            }
        }
    }

    private suspend fun currentCoroutineContextActive() = kotlinx.coroutines.currentCoroutineContext().isActive

    /** The entry whose followers were already ordered by sound. */
    @Volatile private var reorderedFor: String? = null

    /** Windows 2.0 « Maximum »: in shuffle, the next title is the one that sounds closest ([SoundQueue]), once per title. */
    private fun reorderOnce(state: com.ketvoice.app.player.PlayerUiState, current: Track, duration: Long) {
        val entry = state.queueEntryIds.getOrNull(state.index) ?: return
        if (entry == reorderedFor || duration <= 0) return
        reorderedFor = entry
        runCatching { SoundQueue.reorder(current, duration) }.onFailure { AppLog.w("ketmix", "sound order: $it") }
    }

    private fun stillPair(key: String): Boolean {
        val s = Player.state.value
        val next = Player.automixNext() ?: return false
        return AppSettings.automix.value && (s.queueEntryIds.getOrNull(s.index) ?: return false) + ">" + next.entryId == key
    }

    private suspend fun prepare(e: FfmpegAudioEngine, key: String, current: Track, duration: Long, next: Track,
                                outSource: AudioSource, inSource: AudioSource, depth: AnalysisDepth) {
        _ui.value = Ui(Phase.Preparing, current, next)
        val (outro, intro, nextDuration) = withContext(Dispatchers.IO) {
            val outro = AnalysisStore.outro(current.id, duration, depth)
                ?: Segments.read(outSource, tail = true, depth)?.analysis?.also { AnalysisStore.put(current.id, duration, false, it) }
            var nextDuration = next.durationMs
            val intro = (if (nextDuration > 0) AnalysisStore.intro(next.id, nextDuration, depth) else null)
                ?: Segments.read(inSource, tail = false, depth)?.also { if (it.durationMs > 0) nextDuration = it.durationMs }?.analysis
                    ?.also { AnalysisStore.put(next.id, nextDuration, true, it) }
            AnalysisStore.save()
            Triple(outro, intro, nextDuration.takeIf { it > 0 } ?: 600_000L)
        }
        if (!stillPair(key) || e.mixStatus.value.phase != FfmpegAudioEngine.MixPhase.Idle) { _ui.value = Ui(); return }
        // « Séparer les voix »: the ending and the start are separated (once per title) while there is time for it.
        val stems = if (!AppSettings.ketmixStems.value || !com.ketvoice.app.stems.StemModel.anyReady) null else {
            val budget = (duration - depth.outroMs - e.renderedMs() - 3_000L).coerceIn(0L, STEM_WAIT_MS)
            kotlinx.coroutines.withTimeoutOrNull(budget) {
                withContext(Dispatchers.Default) { PartStems.read(current.id, duration, outSource, next.id, nextDuration, inSource, depth) }
            }
        }
        if (!stillPair(key) || e.mixStatus.value.phase != FfmpegAudioEngine.MixPhase.Idle) { _ui.value = Ui(); return }
        val inLyrics = withContext(Dispatchers.IO) { firstLines(next, nextDuration) }
        val outLyrics = com.ketvoice.app.data.LyricsRepo.state.value.takeIf { it.trackId == current.id }?.lines.orEmpty()
        // Windows 2.0 « Maximum »: sections, S-KEY's key and the energy of both titles, when the idle preparation has them.
        val outFacts = if (KetmixPc.maximum()) TrackFactsStore.get(current.id, duration) else null
        val inFacts = if (KetmixPc.maximum()) TrackFactsStore.get(next.id, nextDuration) else null
        val energyStep = PcInputs.energyStep(outFacts, inFacts, outro, intro)
        val (out, incoming) = voiced(MixFacts(duration, PcInputs.analysis(outro, outFacts), userExitMs = MixPointStore.exitOf(current.id, duration)),
            MixFacts(nextDuration, PcInputs.analysis(intro, inFacts), userEntryMs = MixPointStore.entryOf(next.id, nextDuration)),
            LyricTimes.lines(outLyrics, duration), inLyrics, stems)
        val outSpeed = e.speed()
        val choice = MixPointStore.pair(current.id, next.id)
        var plan = planFor(out, incoming, contextFor(Player.state.value, current, next, outSpeed, energyStep), choice, outSpeed, beats = true)
        if (plan.mixes && plan.beatTied && e.renderedMs() > plan.outMs - preRoll(plan) - 1_000L)
            plan = planFor(out, incoming, contextFor(Player.state.value, current, next, outSpeed, energyStep), choice, outSpeed, beats = false)
        if (!plan.mixes || e.renderedMs() > plan.outMs - preRoll(plan) - 300L) {
            AppLog.i("ketmix", "no mix: ${plan.reason.ifBlank { "late" }}")
            _ui.value = Ui(); return
        }
        // The incoming voice over the outgoing instrumental, when both separations cover the blend (the phone's rule).
        if (stems != null && PartStems.mashup(plan, stems)) plan = plan.copy(mashup = true)
        pair = current to next
        e.mixIntoNext(plan, preRoll(plan), stems?.let { it.out to it.incoming }) { ok -> if (!ok) { _ui.value = Ui() } }
        remember(plan)
        KetmixFeedback.planned(plan, current, next)
        AppLog.i("ketmix", "mix planned: ${plan.kind} at ${plan.outMs} ms into ${plan.inMs} ms, ${plan.overlapMs} ms, speed ${plan.rate}")
    }

    /** What the next plans vary on: this one's kind and variant, and whether it looped a bar (never twice running). */
    internal fun remember(plan: MixPlan) {
        if (plan.kind == MixKind.Beatmatch || plan.kind == MixKind.Filter) lastVariant = plan.variant
        if (plan.kind == MixKind.Echo) lastExit = 1
        if (plan.kind == MixKind.Rise) lastExit = 2
        recentKinds = MixVariety.remember(recentKinds, plan)
        loopedLast = plan.loopUs > 0L
    }

    /** The pair's context for the planner, from the queue and the settings. */
    internal fun contextFor(state: com.ketvoice.app.player.PlayerUiState, current: Track, next: Track, outSpeed: Float,
                            energyStep: Float = Float.NaN): MixContext = MixContext(
        sameAlbumInOrder = !state.repeatOne && !state.shuffle && current.album.isNotBlank() &&
            current.album.equals(next.album, ignoreCase = true) && current.artist.equals(next.artist, ignoreCase = true),
        repeatOne = state.repeatOne,
        loop = state.repeatOne && AppSettings.ketmixLoops.value && next.id == current.id,
        skipSilence = AppSettings.skipSilence.value,
        albumsMixed = AppSettings.automixAlbums.value,
        speed = outSpeed,
        lastVariant = lastVariant, lastExit = lastExit, recentKinds = recentKinds,
        userOverlapMs = MixPointStore.pair(current.id, next.id)?.overlapMs ?: -1L,
        // The desktop decks loop bars as the phone's do (« Boucle », « Pont en boucle »): never twice running.
        loopedLast = loopedLast,
        // Windows 2.0: energy matching and what « Ketmix apprend » learnt to leave out (both empty without them).
        energyStep = energyStep, avoid = KetmixFeedback.avoid())

    /**
     * The plan for a pair, as the phone makes it: the planner (the « Pont en boucle » included), the listener's shape,
     * the speed of a title still gliding back, the separated voices and the keyframes of Ketmix Studio.
     */
    internal fun planFor(out: MixFacts, incoming: MixFacts, context: MixContext, choice: com.ketvoice.app.automix.PairChoice?,
                         outSpeed: Float, beats: Boolean): MixPlan {
        val shape = choice?.shape ?: MixShape.DEFAULT
        val settings = MixSettings(AppSettings.automixIntensity.value, choice?.style ?: MixStyle.of(AppSettings.ketmixStyle.value), tempoMatch = shape.tempo)
        return TransitionPlanner.plan(out, incoming, context.copy(beats = beats), settings)
            .let { MixShaping.apply(it, shape, true) }
            .let { p -> if (p.mixes && p.kind != MixKind.Beatmatch && abs(outSpeed - 1f) > .0005f) p.copy(rate = 1f / outSpeed) else p }
            .let { p -> if (p.mixes && AppSettings.ketmixStems.value) p.copy(stems = true, voiceFromMs = incoming.vocalStartMs ?: -1L) else p }
            // The volume keyframes set in Ketmix Studio (as the phone's MixEditor.plan applies them).
            .let { p -> val keys = choice?.keys.orEmpty(); if (p.mixes && keys.isNotEmpty()) p.copy(keys = keys) else p }
    }

    /**
     * Where each title sings, as the phone reads it: its synchronised lyrics and its separated voice (the cautious one
     * of the two for the edges; the lyrics' lines when there are some, else the voice's), and the voice's passages
     * apart, which a « Pont en boucle » reads beside the lyrics.
     */
    internal fun voiced(out: MixFacts, incoming: MixFacts, outLyrics: List<LongRange>, inLyrics: List<LongRange>,
                        stems: PartStems.Parts?): Pair<MixFacts, MixFacts> =
        out.copy(vocalEndMs = VoiceFacts.end(outLyrics.lastOrNull()?.last, stems?.sungUntilMs),
            sungLines = LyricTimes.merge(outLyrics, stems?.outLines), voiceLines = stems?.outLines) to
            incoming.copy(vocalStartMs = VoiceFacts.start(inLyrics.firstOrNull()?.first, stems?.sungFromMs),
                sungLines = LyricTimes.merge(inLyrics, stems?.inLines), voiceLines = stems?.inLines)

    /** Where the next title sings, line by line, from lyrics already on this PC or its first lyrics source (the phone's rule). */
    private suspend fun firstLines(track: Track, durationMs: Long): List<LongRange> {
        if (AppSettings.lyricsMode.value == 2 || AppSettings.lyricsSource.value == com.ketvoice.app.data.MusicApi.SRC_OFF) return emptyList()
        return try {
            val local = com.ketvoice.app.data.Downloader.localLyrics(track.id)?.second?.takeIf { it.isNotEmpty() }
            LyricTimes.lines(local ?: com.ketvoice.app.data.MusicApi.lyrics(track, false, AppSettings.lyricsSource.value, false).second, durationMs)
        } catch (c: kotlinx.coroutines.CancellationException) { throw c } catch (t: Throwable) {
            AppLog.w("ketmix", "lyrics of the next title: $t"); emptyList()
        }
    }

    /** How long before the plan's exit the incoming deck starts, silent (as on Android). */
    internal fun preRoll(p: MixPlan): Long = if (p.beatTied) min(2_500.0, p.inMs / p.rate.toDouble()).toLong() else min(400L, p.inMs)

    /**
     * « Suivant » with Ketmix on: a short filter blend into the next title (the phone's 3.2 s skip mix) when
     * it is held ready, instead of a cut. False leaves the skip to the player.
     */
    fun skipMix(): Boolean {
        val e = engine ?: return false
        if (!AppSettings.automix.value || !AppSettings.ketmixOnSkip.value || held()) return false
        if (e.mixStatus.value.phase == FfmpegAudioEngine.MixPhase.Mixing) return false
        val state = Player.state.value
        if (state.repeatOne || !state.isPlaying) return false
        val current = state.current ?: return false
        val next = Player.automixNext() ?: return false
        Player.preloadedSource(next.entryId) ?: return false
        val duration = e.durationMs()
        val position = e.renderedMs()
        if (duration - position < SKIP_OVERLAP_MS + 6_000L) return false
        val nextDuration = next.track.durationMs.takeIf { it > 0 } ?: 600_000L
        val intro = AnalysisStore.intro(next.track.id, nextDuration)
        val inMs = MixPointStore.entryOf(next.track.id, nextDuration).takeIf { it in 0..(nextDuration - SKIP_OVERLAP_MS - 8_000L) }
            ?: intro?.soundStartMs?.coerceAtLeast(0L) ?: 0L
        val outro = AnalysisStore.outro(current.id, duration)
        val gain = if (outro != null && intro != null) Math.pow(10.0, ((outro.loudnessDb - intro.loudnessDb) / 20f).toDouble()).toFloat().coerceIn(.5f, 1f) else 1f
        val variant = if (lastVariant == 0) 1 else 0
        val plan = MixPlan(MixKind.Filter, outMs = position + SKIP_LEAD_MS, inMs = inMs, overlapMs = SKIP_OVERLAP_MS,
            gain = gain, reason = "skip", variant = variant, hold = .2f)
        lastVariant = variant
        pair = current to next.track
        doneKey = (state.queueEntryIds.getOrNull(state.index) ?: "") + ">" + next.entryId
        e.mixIntoNext(plan, min(SKIP_LEAD_MS - 200L, inMs)) { ok ->
            // Too late after all (the title moved on meanwhile): an ordinary skip.
            if (!ok) scope?.launch { bypass = true; try { Player.next() } finally { bypass = false } }
        }
        return true
    }

    /**
     * Ketmix Studio saved a transition: the one about to play is planned again with it (a mix already under way
     * keeps going, as on the phone).
     */
    fun pointsChanged() {
        val e = engine ?: return
        when (e.mixStatus.value.phase) {
            FfmpegAudioEngine.MixPhase.Scheduled -> e.cancelMix()
            FfmpegAudioEngine.MixPhase.Idle -> doneKey = null
            FfmpegAudioEngine.MixPhase.Mixing -> {}
        }
    }

    /** Test and render seam: shows [ui] as if the engine played it. */
    internal fun preview(ui: Ui) { _ui.value = ui }

    /** Test seam. */
    internal fun resetForTest() { jobs.forEach { it.cancel() }; jobs = emptyList(); engine = null; doneKey = null; pair = null; loopedLast = false; _ui.value = Ui(); Player.skipHook = null }
}

/** Decodes a stretch of a title straight from its source and measures it with the shared analysis. */
internal object Segments {
    class Reading(val analysis: SegmentAnalysis?, val durationMs: Long)

    /** The ending ([tail]) or the start of [source], as long as [depth] asks for. Null when it cannot be read. */
    fun read(source: AudioSource, tail: Boolean, depth: AnalysisDepth): Reading? {
        val bytes = runCatching { Deck.openSource(source) }.getOrNull() ?: return null
        return try {
            FfmpegDecoder(bytes).use { d ->
                val duration = d.durationMs
                val window = if (tail) depth.outroMs else depth.introMs
                val from = if (tail) (duration - window).coerceAtLeast(0L) else 0L
                val until = if (duration > 0) minOf(duration, from + window) else from + window
                if (from > 0) d.seek(from)
                val tap = AnalysisTap(from * 1000L, until * 1000L, withKey = depth.key, thorough = depth.thorough,
                    beatTail = if (BeatModel.usable()) tail else null)
                feed(d, tap, from)
                Reading(tap.result(), duration)
            }
        } catch (t: Throwable) {
            AppLog.w("ketmix", "analysis read failed: $t"); null
        } finally { runCatching { bytes.close() } }
    }

    internal fun feed(d: FfmpegDecoder, tap: AnalysisTap, fromMs: Long) {
        val rate = FfmpegDecoder.OUT_RATE
        val chunk = FloatArray(4_096 * 2)
        val buffer = ByteBuffer.allocate(chunk.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        var frame = fromMs * rate / 1000
        while (!tap.done) {
            val n = d.read(chunk, 0, 4_096)
            if (n < 0) break
            if (n == 0) continue
            buffer.clear()
            for (i in 0 until n * 2) buffer.putShort((chunk[i] * 32767f).toInt().coerceIn(-32768, 32767).toShort())
            buffer.flip()
            tap.pcm(buffer, frame * 1_000_000L / rate, rate, 2)
            frame += n
        }
    }
}

/** The two separated parts of a transition, as the phone's `startStems`/`joinStems` make them. */
internal object PartStems {
    /** [outLines] and [inLines]: where each separated voice sings, null when that title has no separation. */
    class Parts(val out: StemAudio?, val incoming: StemAudio?, val sungUntilMs: Long?, val sungFromMs: Long?,
                val outLines: List<LongRange>?, val inLines: List<LongRange>?)

    fun read(outId: String, duration: Long, outSource: AudioSource, inId: String, inDuration: Long, inSource: AudioSource,
             depth: AnalysisDepth): Parts {
        val outFrom = maxOf(duration - depth.outroMs, duration - StemEngine.MAX_PART_MS, 0L)
        val inUntil = minOf(depth.introMs, StemEngine.MAX_PART_MS)
        fun part(id: String, length: Long, source: AudioSource, intro: Boolean, from: Long, until: Long): StemAudio? {
            val pcm = DesktopVoice.decode(source, from, until) ?: return null
            return runCatching { StemEngine.instrumental(id, length, intro, pcm, FfmpegDecoder.OUT_RATE, from * 1000L, compute = true, withVocals = intro) }
                .onFailure { AppLog.w("ketmix", "separation failed: $it") }.getOrNull()
        }
        val out = part(outId, duration, outSource, false, outFrom, duration)
        val incoming = part(inId, inDuration, inSource, true, 0L, inUntil)
        val outMask = StemStore.load(outId, duration, false)
        val inMask = StemStore.load(inId, inDuration, true)
        return Parts(out, incoming, outMask?.let { VoiceActivity.endMs(it) }, inMask?.let { VoiceActivity.startMs(it) },
            outMask?.let { VoiceActivity.passages(it) }, inMask?.let { VoiceActivity.passages(it) })
    }

    fun mashup(plan: MixPlan, p: Parts): Boolean {
        val outStem = p.out ?: return false
        val inStem = p.incoming?.takeIf { it.vocals != null } ?: return false
        return com.ketvoice.app.automix.Mashup.fits(plan) &&
            outStem.covers(plan.outMs * 1000L, (plan.outMs + plan.overlapMs) * 1000L - 200_000L) &&
            inStem.covers((plan.inMs + 150L) * 1000L, (plan.inMs + ((plan.swapMs - plan.outMs) * plan.rate).toLong() + 1_500L) * 1000L)
    }
}
