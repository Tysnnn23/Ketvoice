package com.ketvoice.app.automix

import com.ketvoice.app.stems.StemAudio
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * Ketmix on whole, real songs (9.2): the phone's own reading of each title ([AnalysisTap] over the stretches, the body
 * hint and the rhythm model the app uses), its [TransitionPlanner] carried from one title to the next as in a listening,
 * and both decks through the real [DeckDsp]. Writes one JSON line per pair and the sound around each transition; an
 * independent script (`tools/ketmix-bench/score.py`) measures them. See `tools/ketmix-bench/README.md`.
 *
 * Only runs with `KETVOICE_MIX_CORPUS=/folder` (made by `prepare.py`): the songs are never part of the project.
 *  - `KETVOICE_MIX_OUT`: where to write; `KETVOICE_MIX_SPLIT`: `tune`, `held` or `all`;
 *  - `KETVOICE_MIX_KNOWS`: what is known of the voices, comma separated: `none`, `lyrics`, `stems`;
 *  - `KETVOICE_MIX_BEAT`: command that runs the rhythm model (`beat_server.py`); without it the signal analysis alone;
 *  - `KETVOICE_MIX_RENDER=0`: plans only; `KETVOICE_MIX_REREAD=1`: read the titles again.
 */
class KetmixCorpusBenchTest {
    private val corpus = System.getenv("KETVOICE_MIX_CORPUS")?.let(::File)

    /** A 16-bit PCM WAV file, read by stretches. */
    internal class Wav(val file: File) {
        val channels: Int; val rate: Int; private val dataAt: Long; val frames: Long
        init {
            RandomAccessFile(file, "r").use { f ->
                val head = ByteArray(min(4_096L, f.length()).toInt()).also(f::readFully)
                val b = ByteBuffer.wrap(head).order(ByteOrder.LITTLE_ENDIAN)
                var at = 12; var ch = 2; var hz = 44_100; var data = -1L; var size = 0L
                while (at + 8 <= head.size && data < 0) {
                    val id = String(head, at, 4); val n = b.getInt(at + 4)
                    if (id == "fmt ") { ch = b.getShort(at + 10).toInt(); hz = b.getInt(at + 12) }
                    if (id == "data") { data = at + 8L; size = min(f.length() - data, n.toLong() and 0xffffffffL) }
                    at += 8 + n + (n and 1)
                }
                check(data > 0) { "no data in $file" }
                channels = ch; rate = hz; dataAt = data; frames = size / (2 * ch)
            }
        }

        /** [count] frames from [from] (silence outside the file), interleaved. */
        fun read(from: Long, count: Int): ShortArray {
            val out = ShortArray(count * channels)
            val a = from.coerceIn(0, frames); val b = (from + count).coerceIn(0, frames)
            if (b <= a) return out
            val bytes = ByteArray(((b - a) * 2 * channels).toInt())
            RandomAccessFile(file, "r").use { it.seek(dataAt + a * 2 * channels); it.readFully(bytes) }
            ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(out, ((a - from) * channels).toInt(), bytes.size / 2)
            return out
        }
    }

    private class Song(o: JSONObject, folder: File) {
        val id: String = o.getString("id")
        val mix = Wav(File(folder, o.getString("mix")))
        val vocals = Wav(File(folder, o.getString("vocals")))
        val durationMs = mix.frames * 1_000L / mix.rate
        val sung: List<LongRange> = o.getJSONArray("sung").let { a -> (0 until a.length()).map { a.getJSONArray(it).let { r -> r.getLong(0)..r.getLong(1) } } }
    }

    private class Read(val outro: SegmentAnalysis?, val intro: SegmentAnalysis?)

    /** The rhythm model behind a process that takes a chunk of log-mel frames and gives its logits; answers are kept by content. */
    private class BeatProcess(command: String, private val cache: File, override val frames: Int = BeatPost.BEAT_FRAMES) : BeatRunner {
        private val process = ProcessBuilder(command.split(' ')).redirectError(File("/dev/null")).start()
        private val out = DataOutputStream(process.outputStream.buffered(1 shl 20))
        private val input = DataInputStream(process.inputStream.buffered(1 shl 16))
        override fun run(spect: FloatArray): Pair<FloatArray, FloatArray> {
            val bytes = ByteBuffer.allocate(spect.size * 4).order(ByteOrder.LITTLE_ENDIAN).also { it.asFloatBuffer().put(spect) }.array()
            val kept = File(cache, MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }.take(32))
            val answer = if (kept.length() == frames * 8L) kept.readBytes() else synchronized(this) {
                out.write(bytes); out.flush(); ByteArray(frames * 8).also(input::readFully)
            }.also { cache.mkdirs(); kept.writeBytes(it) }
            val f = ByteBuffer.wrap(answer).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
            return FloatArray(frames).also(f::get) to FloatArray(frames).also(f::get)
        }
        fun stop() { process.destroy() }
    }

    /** One stretch of [song], fed to the app's own tap the way the silent deck feeds it. */
    private fun read(song: Song, fromMs: Long, lengthMs: Long, depth: AnalysisDepth, key: Boolean, hint: BeatAnalysis.Hint?, beatTail: Boolean?, ending: Boolean?): SegmentAnalysis? {
        val tap = AnalysisTap(fromMs * 1000L, (fromMs + lengthMs) * 1000L, key, depth.thorough, hint, beatTail, ending)
        var at = fromMs * song.mix.rate / 1000
        val end = min(song.mix.frames, (fromMs + lengthMs) * song.mix.rate / 1000)
        while (at < end && !tap.done) {
            val n = min(4_096L, end - at).toInt()
            val bytes = ByteBuffer.allocate(n * 2 * song.mix.channels).order(ByteOrder.LITTLE_ENDIAN)
            bytes.asShortBuffer().put(song.mix.read(at, n))
            tap.pcm(bytes, at * 1_000_000L / song.mix.rate, song.mix.rate, song.mix.channels)
            at += n
        }
        return tap.result()
    }

    /** What the phone keeps of a title: its ending and its start, read against its body (see Automix.prepare). */
    private fun analyse(song: Song, depth: AnalysisDepth, model: Boolean): Read {
        val d = song.durationMs
        val hint = AnalysisStore.bodyWindow(d)?.let { read(song, it.first, AnalysisStore.BODY_MS, depth, key = false, hint = null, beatTail = null, ending = null) }
            ?.takeIf { it.hasBeat }?.let { BeatAnalysis.Hint(it.bpm, it.confidence) }
        val from = max(0L, d - depth.outroMs)
        return Read(read(song, from, d - from, depth, depth.key, hint, if (model) true else null, true),
            read(song, 0L, min(depth.introMs, d), depth, depth.key, hint, if (model) false else null, false))
    }

    private fun lines(song: Song, fromMs: Long, untilMs: Long) = song.sung.mapNotNull { r -> max(r.first, fromMs).let { f -> min(r.last, untilMs).let { u -> if (u > f) f..u else null } } }

    /** The two titles as the planner is told of them: nothing of the voices, their synchronised lyrics, or their separated voices. */
    private fun facts(a: Song, ra: Read, b: Song, rb: Read, knows: String, depth: AnalysisDepth): Pair<MixFacts, MixFacts> {
        val out = MixFacts(a.durationMs, ra.outro); val into = MixFacts(b.durationMs, rb.intro)
        return when (knows) {
            "lyrics" -> out.copy(vocalEndMs = a.sung.lastOrNull()?.last, sungLines = a.sung) to into.copy(vocalStartMs = b.sung.firstOrNull()?.first, sungLines = b.sung)
            "stems" -> {
                val from = max(a.durationMs - depth.outroMs, a.durationMs - 50_000L).coerceAtLeast(0L); val until = min(min(depth.introMs, 50_000L), b.durationMs)
                val la = lines(a, from, a.durationMs); val lb = lines(b, 0L, until)
                out.copy(vocalEndMs = la.lastOrNull()?.last ?: from, sungLines = la, voiceLines = la) to
                    into.copy(vocalStartMs = lb.firstOrNull()?.first ?: until, sungLines = lb, voiceLines = lb)
            }
            else -> out to into
        }
    }

    // ---------------------------------------------------------------- sound

    /** One deck of the transition: [frames] output frames from [fromMs] of [wav], [speed] times as fast, looped and mixed as on the phone. */
    private class DeckRun(private val wav: Wav, private val fromMs: Double, private val speed: Double, frames: Int, private val automation: DeckAutomation,
                          private val stem: StemAudio?, private val loop: BarLoop?) {
        private val own = (frames * speed).toInt() + 2
        private val first = Math.round(fromMs * wav.rate / 1000.0)
        private val raw = wav.read(first, own)
        private val dsp = DeckDsp(wav.rate, wav.channels)
        private val fx = LoopFx(wav.rate, wav.channels)
        private val done = ShortArray(raw.size)
        private var at = 0
        val finished get() = at >= own
        fun step(count: Int) {
            val n = min(count, own - at); if (n <= 0) return
            val c = wav.channels
            val input = ByteBuffer.allocateDirect(n * 2 * c).order(ByteOrder.LITTLE_ENDIAN)
            for (i in 0 until n * c) input.putShort(raw[at * c + i])
            input.flip()
            val startUs = (first + at) * 1_000_000L / wav.rate
            val looped = fx.process(input, startUs, loop)
            val output = ByteBuffer.allocateDirect(n * 2 * c).order(ByteOrder.LITTLE_ENDIAN)
            dsp.process(looped, output, startUs, automation, stem)
            output.flip()
            for (i in 0 until n * c) done[at * c + i] = output.short
            at += n
        }
        /** On the outgoing clock (a straight resampling: speed changes the pitch here, the phone keeps it). */
        fun result(frames: Int): FloatArray {
            val c = wav.channels
            val out = FloatArray(frames * c)
            for (i in 0 until frames) {
                val x = i * speed; val k = floor(x).toInt(); val t = (x - k).toFloat()
                for (ch in 0 until c) {
                    val p = done.getOrElse(k * c + ch) { 0 }.toFloat(); val q = done.getOrElse((k + 1) * c + ch) { 0 }.toFloat()
                    out[i * c + ch] = (p + (q - p) * t) / 32_768f
                }
            }
            return out
        }
    }

    private fun play(decks: List<DeckRun>, speeds: List<Double>) {
        while (decks.any { !it.finished }) decks.forEachIndexed { i, d -> d.step((1_024 * speeds[i]).toInt().coerceAtLeast(1)) }
    }

    private fun stem(song: Song, fromMs: Long, untilMs: Long): StemAudio {
        val rate = song.mix.rate; val first = fromMs * rate / 1000; val n = ((untilMs - fromMs) * rate / 1000).toInt()
        val mix = song.mix.read(first, n); val v = song.vocals.read(first, n)
        val instrumental = ShortArray(mix.size) { (mix[it] - v[it]).coerceIn(-32768, 32767).toShort() }
        return StemAudio(first * 1_000_000L / rate, rate, instrumental, 0, n, v)
    }

    /**
     * 20 s before the transition to 20 s after it: both decks (their voices beside, through the same automation) as raw
     * 16-bit samples: outgoing L R, incoming L R, outgoing voice, incoming voice (mono). The bridge's glide is rendered at the
     * outgoing title's own speed (both decks stay on the same beats either way).
     */
    private fun render(planned: MixPlan, a: Song, b: Song, depth: AnalysisDepth, stems: Boolean, target: File): Pair<Double, MixPlan> {
        var plan = planned
        val sa = if (stems) stem(a, max(0L, a.durationMs - 50_000L), a.durationMs) else null
        val sb = if (stems) stem(b, 0L, min(min(depth.introMs, 50_000L), b.durationMs)) else null
        if (sa != null && sb != null && Mashup.fits(plan) && sa.covers(plan.outMs * 1000L, (plan.outMs + plan.overlapMs) * 1000L - 200_000L) &&
            sb.covers((plan.inMs + 150L) * 1000L, (plan.inMs + ((plan.swapMs - plan.outMs) * plan.rate).toLong() + 1_500L) * 1000L)) plan = plan.copy(mashup = true)
        val from = plan.outMs - plan.buildMs - MARGIN_MS.toDouble()
        val to = max(plan.outMs + plan.overlapMs, if (plan.cutMs > 0) plan.cutMs else 0L) + MARGIN_MS.toDouble()
        val frames = ((to - from) * a.mix.rate / 1000.0).toInt()
        val rate = plan.rate.toDouble()
        val bFrom = plan.inMs + (from - plan.outMs) * rate
        val outgoing = DeckAutomation.outgoing(plan); val incoming = DeckAutomation.incoming(plan)
        val decks = listOf(DeckRun(a.mix, from, 1.0, frames, outgoing, sa, plan.barLoop()), DeckRun(b.mix, bFrom, rate, frames, incoming, sb, null))
        play(decks, listOf(1.0, rate))
        // The voices alone through the same curves, their deck unpaired (the guard on the sum does not listen to them). With
        // separated voices the instrumental of a voice alone is silence.
        fun silent(s: StemAudio?) = s?.let { StemAudio(it.startUs, it.rate, ShortArray(it.pcm.size), it.from, it.until, it.vocals) }
        val voices = listOf(DeckRun(a.vocals, from, 1.0, frames, outgoing.copyWith(pair = null), silent(sa), plan.barLoop()),
            DeckRun(b.vocals, bFrom, rate, frames, incoming.copyWith(pair = null), silent(sb), null))
        play(voices, listOf(1.0, rate))
        val sound = decks.map { it.result(frames) }; val sung = voices.map { it.result(frames) }
        val bytes = ByteBuffer.allocate(frames * 6 * 2).order(ByteOrder.LITTLE_ENDIAN)
        fun put(v: Float) { bytes.putShort(Math.round(v * 32_767f).coerceIn(-32768, 32767).toShort()) }
        for (i in 0 until frames) {
            for (d in sound) { put(d[2 * i]); put(d[2 * i + 1]) }
            for (v in sung) put((v[2 * i] + v[2 * i + 1]) * .5f)
        }
        target.writeBytes(bytes.array())
        return from to plan
    }

    private fun json(p: MixPlan): JSONObject = JSONObject().put("kind", p.kind.name).put("reason", p.reason).put("outMs", p.outMs).put("inMs", p.inMs)
        .put("overlapMs", p.overlapMs).put("rate", p.rate.toDouble()).put("swapMs", p.swapMs).put("gain", p.gain.toDouble()).put("outGain", p.outGain.toDouble())
        .put("beatMs", p.beatMs.toDouble()).put("variant", p.variant).put("clash", p.clash).put("onPhrase", p.onPhrase).put("cutMs", p.cutMs).put("buildMs", p.buildMs)
        .put("loopUs", p.loopUs).put("loopFromUs", p.loopFromUs).put("bridge", p.glide != null).put("cut", p.cut).put("tail", p.tail).put("voicesMeet", p.voicesMeet)
        .put("sungUntilMs", p.sungUntilMs).put("mashup", p.mashup)

    /** What [PlanTuner] foresees against the plan, without the lyrics; compared with what score.py measures. */
    private fun foreseen(p: MixPlan, da: Long, a: SegmentAnalysis?, db: Long, b: SegmentAnalysis?): Double? =
        if (!p.mixes || a?.profile == null || b?.profile == null) null
        else PlanTuner.cost(p, PlanTuner.View(a, b, a.profile!!, b.profile!!, MixFacts(da, a), MixFacts(db, b))).toDouble()

    private fun <T> parallel(items: List<T>, work: (T) -> Unit) {
        val pool = Executors.newFixedThreadPool(System.getenv("KETVOICE_MIX_THREADS")?.toIntOrNull() ?: 2)
        try { items.map { pool.submit(Callable { work(it) }) }.forEach { it.get() } } finally { pool.shutdownNow() }
    }

    @Test fun mixTheCorpus() {
        assumeTrue("set KETVOICE_MIX_CORPUS to run on real songs", corpus != null && corpus.isDirectory)
        val folder = corpus!!
        val out = File(System.getenv("KETVOICE_MIX_OUT") ?: error("KETVOICE_MIX_OUT")).apply { mkdirs() }
        val spec = JSONObject(File(folder, "corpus.json").readText())
        val songs = spec.getJSONArray("songs").let { a -> (0 until a.length()).map { Song(a.getJSONObject(it), folder) } }.associateBy { it.id }
        val split = System.getenv("KETVOICE_MIX_SPLIT") ?: "tune"
        val lists = spec.getJSONArray("lists").let { a -> (0 until a.length()).map(a::getJSONObject) }.filter { split == "all" || it.getString("split") == split }
        val depth = AnalysisDepth.of(System.getenv("KETVOICE_MIX_DEPTH")?.toIntOrNull() ?: 1)
        val reads = readAll(lists.flatMap { ids(it) }.distinct().map(songs::getValue), depth, File(out, "analysis.json"))
        val plansOut = File(out, "pairs.jsonl").apply { delete() }
        val sound = File(out, "audio").apply { mkdirs() }
        val rendered = System.getenv("KETVOICE_MIX_RENDER") != "0"
        for (knows in (System.getenv("KETVOICE_MIX_KNOWS") ?: "none,lyrics").split(',')) {
            val jobs = lists.flatMap { list -> listening(list, songs, reads, knows, depth) }
            val rows = java.util.concurrent.ConcurrentHashMap<Int, JSONObject>()
            parallel(jobs.withIndex().toList()) { (i, job) ->
                val name = "$knows-${job.list}-%03d.pcm".format(job.index)
                val made = if (rendered && job.plan.mixes) render(job.plan, job.a, job.b, depth, knows == "stems", File(sound, name)) else null
                rows[i] = JSONObject().put("knows", knows).put("list", job.list).put("style", job.style).put("split", job.split).put("index", job.index).put("out", job.a.id).put("in", job.b.id)
                    .put("outDurationMs", job.a.durationMs).put("inDurationMs", job.b.durationMs).put("plan", json(made?.second ?: job.plan))
                    .also { o -> foreseen(made?.second ?: job.plan, job.a.durationMs, reads.getValue(job.a.id).outro, job.b.durationMs, reads.getValue(job.b.id).intro)?.let { o.put("foreseen", it) } }
                    .put("a", reads.getValue(job.a.id).outro?.let(AnalysisStore::encode)).put("b", reads.getValue(job.b.id).intro?.let(AnalysisStore::encode))
                    .also { o -> made?.let { o.put("audio", "audio/$name").put("fromMs", it.first).put("rateHz", job.a.mix.rate) } }
            }
            plansOut.appendText(jobs.indices.joinToString("") { rows.getValue(it).toString() + "\n" })
            println("ketmix-corpus: $knows, ${jobs.size} pairs, " + jobs.groupingBy { it.plan.kind }.eachCount())
        }
    }

    private fun ids(list: JSONObject): List<String> = list.getJSONArray("songs").let { a -> (0 until a.length()).map(a::getString) }

    private fun readAll(songs: List<Song>, depth: AnalysisDepth, kept: File): Map<String, Read> {
        val known = if (kept.isFile && System.getenv("KETVOICE_MIX_REREAD") != "1") JSONObject(kept.readText()) else JSONObject()
        val beat = System.getenv("KETVOICE_MIX_BEAT")?.let { BeatProcess(it, File(System.getenv("KETVOICE_MIX_BEAT_CACHE") ?: (kept.path + ".beats"))) }
        val before = BeatModel.open
        if (beat != null) BeatModel.open = { object : BeatRunner by beat { override fun close() {} } }
        val out = java.util.concurrent.ConcurrentHashMap<String, Read>()
        val nanos = java.util.concurrent.atomic.AtomicLong()
        try {
            parallel(songs) { s ->
                val o = known.optJSONObject(s.id)
                out[s.id] = if (o != null) Read(AnalysisStore.decode(o.optJSONObject("o")), AnalysisStore.decode(o.optJSONObject("i"))) else {
                    val t = System.nanoTime(); analyse(s, depth, beat != null).also { nanos.addAndGet(System.nanoTime() - t) }
                }
            }
        } finally { BeatModel.open = before; beat?.stop() }
        println("ketmix-corpus: read ${songs.size} titles, %.0f ms each".format(nanos.get() / 1e6 / max(1, songs.size)))
        for ((id, r) in out) known.put(id, JSONObject().put("o", r.outro?.let(AnalysisStore::encode)).put("i", r.intro?.let(AnalysisStore::encode)))
        kept.writeText(known.toString())
        return out
    }

    private class Job(val list: String, val style: String, val split: String, val index: Int, val a: Song, val b: Song, val plan: MixPlan)

    /** One listening: each transition planned with what the app remembers of the ones before (Automix.transition). */
    private fun listening(list: JSONObject, songs: Map<String, Song>, reads: Map<String, Read>, knows: String, depth: AnalysisDepth): List<Job> {
        var lastVariant = -1; var lastExit = 0; var recent = emptyList<MixKind>(); var looped = false
        return ids(list).map(songs::getValue).zipWithNext().mapIndexed { i, (a, b) ->
            val (out, into) = facts(a, reads.getValue(a.id), b, reads.getValue(b.id), knows, depth)
            var plan = TransitionPlanner.plan(out, into, MixContext(lastVariant = lastVariant, lastExit = lastExit, recentKinds = recent, loopedLast = looped), MixSettings())
            if (plan.mixes && knows == "stems") plan = plan.copy(stems = true, voiceFromMs = into.vocalStartMs ?: -1L)
            if (plan.mixes) {
                if (plan.kind == MixKind.Beatmatch || plan.kind == MixKind.Filter) lastVariant = plan.variant
                if (plan.kind == MixKind.Echo) lastExit = 1
                if (plan.kind == MixKind.Rise) lastExit = 2
                recent = MixVariety.remember(recent, plan); looped = plan.loopUs > 0L
            }
            Job(list.getString("name"), list.getString("style"), list.getString("split"), i, a, b, plan)
        }
    }

    private companion object { const val MARGIN_MS = 20_000L }
}
