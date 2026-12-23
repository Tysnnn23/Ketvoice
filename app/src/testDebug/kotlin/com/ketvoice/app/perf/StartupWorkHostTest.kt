package com.ketvoice.app.perf

import android.app.Application
import android.os.Looper
import com.google.gson.Gson
import com.ketvoice.app.KetvoiceApp
import com.ketvoice.app.MainActivity
import com.ketvoice.app.data.HomeShelf
import com.ketvoice.app.data.LocalPlaylist
import com.ketvoice.app.data.PlaylistEntry
import com.ketvoice.app.data.Track
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.Duration

/**
 * 9.3 (owner: « Améliore la rapidité de chargement »): a real listener's files (400 titles heard, 300 downloads, 10 playlists of
 * 100, 164 catalogue visuals, a saved Home) and then the app's own start. What the main thread does before the first
 * frame is sampled, and written by step to build/perf93/startup.txt: seconds of this machine, to compare one build
 * with another on the same machine, never a phone's.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xxhdpi", application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class StartupWorkHostTest {
    /** Samples [thread] every half millisecond: time by the app's own method nearest to the top, and by the step of the start. */
    private class Sampler(private val thread: Thread, private val steps: Set<String>) {
        @Volatile private var on = true
        val top = HashMap<String, Int>(); val step = LinkedHashMap<String, Int>(); var samples = 0
        private val runner = Thread {
            while (on) {
                val stack = thread.stackTrace
                samples++
                stack.firstOrNull { it.className.startsWith("com.ketvoice.app") }
                    ?.let { top.merge("${it.className.substringAfterLast('.')}.${it.methodName}", 1, Int::plus) }
                val i = stack.indexOfFirst { "${it.className.substringAfterLast('.')}.${it.methodName}" in steps }
                if (i >= 0) {
                    val inner = stack.take(i).lastOrNull { it.className.startsWith("com.ketvoice.app") && it.className != stack[i].className }
                    val outer = "${stack[i].className.substringAfterLast('.')}.${stack[i].methodName}"
                    step.merge(outer + " > " + (inner?.let { "${it.className.substringAfterLast('.')}.${it.methodName}" } ?: "(itself)"), 1, Int::plus)
                }
                java.util.concurrent.locks.LockSupport.parkNanos(500_000)
            }
        }.apply { isDaemon = true; start() }
        fun stop() { on = false; runner.join() }
    }

    private val tracks = (1..400).map { Track("start:$it", "Titre $it", "Artiste ${it % 40}", "Album ${it % 60}", durationMs = 200_000,
        coverUrl = "https://covers.invalid/${it % 60}.jpg", addon = "um", addonId = "$it", albumId = "${it % 60}", isrc = "FR$it", artistId = "${it % 40}") }

    private fun files(app: Application) {
        val gson = Gson()
        fun prefs(name: String) = app.getSharedPreferences(name, 0).edit()
        prefs("listening-history").putString("tracks", gson.toJson(tracks.take(80))).putString("known", gson.toJson(tracks))
            .putString("counts", gson.toJson(tracks.associate { it.id to 3 })).putLong("listenedMs", 9_000_000)
            .putString("heardAt", gson.toJson(tracks.associate { it.id to System.currentTimeMillis() - 3_600_000 })).commit()
        prefs("home-feed-v1").putString("pool", gson.toJson(tracks.take(140)))
            .putString("youtube-home", gson.toJson((1..10).map { s -> HomeShelf("Rayon $s", "", tracks.drop(s * 20).take(20)) })).commit()
        prefs("ketvoice_art").apply { tracks.forEachIndexed { i, t -> putString("t:${t.id}",
            if (i < 300) android.net.Uri.fromFile(File(app.filesDir, "downloads/${t.id.substringAfter(':')}.cover.jpg")).toString() else t.coverUrl) } }.commit()
        prefs("ketvoice_overrides").putString("json", """{"overrides":[${(1..164).joinToString(",") {
            """{"kind":"${if (it % 10 == 0) "album" else "track"}","key":"titre $it|artiste","label":"Titre $it","coverURL":"https://covers.invalid/o$it.jpg","updatedAt":"2026-12-01"}""" }}]}""").commit()
        File(app.filesDir, "playlists-v1.json").writeText(gson.toJson((1..10).map { p ->
            LocalPlaylist("p$p", "Playlist $p", tracks.drop(p * 20).take(100).map { PlaylistEntry(it.id, it.title, it.artist, track = it) }) }))
        File(app.filesDir, "downloads").apply { mkdirs() }.let { dir -> tracks.take(300).forEach { t ->
            val name = t.id.substringAfter(':')
            File(dir, "$name.m4a").writeBytes(ByteArray(10_240)); File(dir, "$name.cover.jpg").writeBytes(ByteArray(64))
            File(dir, "$name.json").writeText("""{"id":"${t.id}","file":"$name.m4a","title":"${t.title}","artist":"${t.artist}","album":"${t.album}","durationMs":200000,"format":"AAC"}""")
        } }
    }

    @Test fun whatTheMainThreadDoesBeforeTheFirstFrame() {
        val plain = org.robolectric.RuntimeEnvironment.getApplication()
        shadowOf(plain).declareComponentUnbindable(android.content.ComponentName(plain, com.ketvoice.app.player.PlaybackService::class.java))
        files(plain)
        // As on a phone: what the app leaves out on the host (its readings beside the main thread) runs here.
        org.robolectric.util.ReflectionHelpers.setStaticField(android.os.Build::class.java, "FINGERPRINT", "host")
        val app = KetvoiceApp()
        Application::class.java.superclass!!.getDeclaredMethod("attachBaseContext", android.content.Context::class.java).apply { isAccessible = true }.invoke(app, plain.baseContext)
        val sampler = Sampler(Thread.currentThread(), setOf("KetvoiceApp.onCreate", "MainActivity.onCreate", "Player.connect"))
        val started = System.nanoTime()
        app.onCreate()
        val appMs = (System.nanoTime() - started) / 1e6
        val controller = Robolectric.buildActivity(MainActivity::class.java).create()
        val createMs = (System.nanoTime() - started) / 1e6
        controller.start().resume().visible()
        val frameMs = (System.nanoTime() - started) / 1e6
        repeat(4) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(250)) }
        val settledMs = (System.nanoTime() - started) / 1e6
        sampler.stop()
        controller.pause().stop().destroy()
        val per = settledMs / sampler.samples
        val report = buildString {
            append("KetvoiceApp.onCreate %.0f ms, to the end of MainActivity.onCreate %.0f ms, first frame %.0f ms, one second of the app %.0f ms\n".format(appMs, createMs, frameMs, settledMs))
            append("by step:\n"); sampler.step.entries.sortedByDescending { it.value }.take(28).forEach { append("  %6.1f ms %s\n".format(it.value * per, it.key)) }
            append("by the app's method nearest to the top:\n"); sampler.top.entries.sortedByDescending { it.value }.take(28).forEach { append("  %6.1f ms %s\n".format(it.value * per, it.key)) }
        }
        File("build/perf93").apply { mkdirs() }.resolve("startup.txt").writeText(report)
        println("perf93 start: " + report.lineSequence().first())
    }
}
