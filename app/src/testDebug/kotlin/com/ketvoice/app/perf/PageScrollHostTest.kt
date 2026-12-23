package com.ketvoice.app.perf

import android.graphics.drawable.ColorDrawable
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composer
import androidx.compose.runtime.CompositionTracer
import androidx.compose.runtime.InternalComposeTracingApi
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import com.ketvoice.app.data.AppLanguage
import com.ketvoice.app.data.AppSettings
import com.ketvoice.app.data.ArtistPage
import com.ketvoice.app.data.Album
import com.ketvoice.app.data.CatalogPage
import com.ketvoice.app.data.CatalogPageCache
import com.ketvoice.app.data.CatalogRequest
import com.ketvoice.app.data.Downloader
import com.ketvoice.app.data.ListeningHistory
import com.ketvoice.app.data.LocalPlaylist
import com.ketvoice.app.data.MediaOverride
import com.ketvoice.app.data.MediaOverrides
import com.ketvoice.app.data.MusicArtist
import com.ketvoice.app.data.PlaylistEntry
import com.ketvoice.app.data.PlaylistStore
import com.ketvoice.app.data.Track
import com.ketvoice.app.player.Player
import com.ketvoice.app.player.PlayerUiState
import com.ketvoice.app.ui.AppUi
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * 9.3 (owner: « Améliore les performances »): a finger drags each page of a real library (400 titles, 120 downloads, as many
 * catalogue visuals as the server lists), one move per frame, inside the whole app. For each page: how much composes,
 * how many frames compose, the main thread's time and what it allocates. The figures go to build/perf93/pages.txt; the
 * bounds are on counts, which do not depend on the machine, never on times.
 */
@OptIn(InternalComposeTracingApi::class)
@RunWith(RobolectricTestRunner::class)
// Classes of its own: an app launched by an earlier test leaves listeners whose screen thread has
// stopped, and they would hold every change these pages make.
@Config(sdk = [35], qualifiers = "w400dp-h900dp-mdpi", instrumentedPackages = ["com.ketvoice.app.pagescroll"])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PageScrollHostTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private object Runs : CompositionTracer {
        @Volatile var on = false
        val all = java.util.concurrent.atomic.AtomicInteger()
        val ours = ConcurrentHashMap<String, Int>()
        override fun isTraceInProgress() = on
        override fun traceEventStart(key: Int, dirty1: Int, dirty2: Int, info: String) {
            all.incrementAndGet()
            if (info.startsWith("com.ketvoice")) ours.merge(info.substringBefore(' ').substringAfterLast('.'), 1, Int::plus)
        }
        override fun traceEventEnd() {}
        fun clear() { all.set(0); ours.clear() }
    }

    @Suppress("UNCHECKED_CAST") private fun <T> set(flow: kotlinx.coroutines.flow.StateFlow<T>, value: T) { (flow as MutableStateFlow<T>).value = value }

    private val tracks = (1..400).map { Track("page:$it", "Titre numéro $it (Remastered)", "Artiste ${it % 40}, Invité ${it % 7}", "Album ${it % 60}",
        durationMs = 200_000, coverUrl = "https://covers.invalid/${it % 60}.jpg") }

    @Before fun setup() {
        java.util.Locale.setDefault(java.util.Locale.FRANCE)
        AppSettings.languageChosen.value = true
        AppSettings.language.value = AppLanguage.FRENCH.label
        AppSettings.reduceAnimations.value = false
        AppSettings.systemReduceMotion.value = false
        coil.Coil.setImageLoader(coil.ImageLoader.Builder(compose.activity).components {
            add(coil.intercept.Interceptor { chain ->
                coil.request.SuccessResult(ColorDrawable(0xFF336699.toInt()), chain.request, coil.decode.DataSource.MEMORY_CACHE)
            })
        }.build())
        // The server's list on 2026-12-23: 144 titles, 15 albums, 5 artists.
        MediaOverrides.replaceForTest((1..144).map { MediaOverride(MediaOverrides.TRACK, "autre titre $it|autre artiste", cover = "https://covers.invalid/o$it.jpg") } +
            (1..15).map { MediaOverride(MediaOverrides.ALBUM, "autre album $it deluxe|autre artiste", cover = "https://covers.invalid/a$it.jpg") } +
            (1..5).map { MediaOverride(MediaOverrides.ARTIST, "autre artiste $it", cover = "https://covers.invalid/p$it.jpg") })
        set(ListeningHistory.tracks, tracks.take(60)); set(ListeningHistory.knownTracks, tracks)
        set(ListeningHistory.playCounts, tracks.associate { it.id to 3 })
        set(Downloader.items, tracks.take(120).map { Downloader.Item(it, File("/nowhere/${it.id}.m4a"), "aac", 5_000_000) })
        set(PlaylistStore.lists, listOf(LocalPlaylist("big", "Ma longue playlist", tracks.take(300).map { PlaylistEntry(it.id, it.title, it.artist, track = it) })))
        set(Player.state, PlayerUiState(queue = tracks.take(20), index = 0, isPlaying = true, playWhenReady = true, durationMs = 200_000))
        com.ketvoice.app.data.BackgroundPlayback.offered(compose.activity) // its offer would cover the page
        Composer.setTracer(Runs); Runs.on = true
    }

    @After fun reset() {
        Runs.on = false; Runs.clear()
        MediaOverrides.replaceForTest(emptyList())
        AppUi.closeOverlays(); AppUi.selectTab(AppUi.HOME)
        set(ListeningHistory.tracks, emptyList()); set(ListeningHistory.knownTracks, emptyList()); set(ListeningHistory.playCounts, emptyMap())
        set(Downloader.items, emptyList()); set(PlaylistStore.lists, emptyList()); set(Player.state, PlayerUiState())
        coil.Coil.reset()
    }

    /** Bytes the main thread allocated, or its processor time in nanoseconds (the JVM's own counters, by reflection: tests compile against Android). */
    private fun counter(name: String): Long {
        val bean = Class.forName("java.lang.management.ManagementFactory").getMethod("getThreadMXBean").invoke(null)
        val method = Class.forName("com.sun.management.ThreadMXBean").getMethod(name, Long::class.javaPrimitiveType)
        @Suppress("DEPRECATION") return method.invoke(bean, main.id) as Long
    }
    private fun allocated() = counter("getThreadAllocatedBytes")
    private val main by lazy { compose.runOnUiThread { Thread.currentThread() } }

    private class Cost(val runs: Int, val frames: Int, val ms: Double, val kb: Long)

    private fun cost(name: String, block: () -> Int): Cost {
        Runs.clear()
        val bytes = allocated(); val started = counter("getThreadCpuTime")
        val sampler = Sampler(main)
        val composed = block()
        sampler.stop()
        val c = Cost(Runs.all.get(), composed, (counter("getThreadCpuTime") - started) / 1e6, (allocated() - bytes) / 1024)
        val line = "%-28s %6d composable runs, %3d frames composed, %7.1f ms of processor, %7d KB allocated".format(java.util.Locale.ROOT, name, c.runs, c.frames, c.ms, c.kb)
        File("build/perf93").apply { mkdirs() }.resolve("pages.txt").appendText(line + "\n   " +
            Runs.ours.entries.sortedByDescending { it.value }.take(12).joinToString { "${it.key} ${it.value}" } + "\n" + sampler.report() + "\n")
        println("perf93 $line")
        return c
    }

    /** The most composable runs any single frame of the last [drag] asked for: what a dropped frame is made of. */
    private var heaviest = 0

    /** [frames] frames, the finger moving [step] pixels at each. */
    private fun drag(frames: Int = 90, step: Float = -22f): Int {
        var composed = 0
        heaviest = 0
        var y = 0f
        for (i in 0 until frames) {
            val before = Runs.all.get()
            compose.onRoot().performTouchInput {
                if (y == 0f) { y = height * .8f; down(Offset(width / 2f, y)) }
                y += step; moveTo(Offset(width / 2f, y), delayMillis = 0)
                if (y < height * .25f) { up(); y = 0f }
            }
            compose.mainClock.advanceTimeByFrame()
            val runs = Runs.all.get() - before
            if (runs != 0) composed++
            heaviest = maxOf(heaviest, runs)
        }
        if (y != 0f) compose.onRoot().performTouchInput { up() }
        compose.mainClock.advanceTimeBy(600)
        return composed
    }

    /** [most]: the composable runs of the drag, never more than this; [inOneFrame]: nor this in any one of its frames (counts, not seconds). */
    private fun page(name: String, most: Int, inOneFrame: Int, open: () -> Unit): Cost {
        compose.mainClock.autoAdvance = false
        compose.setContent { com.ketvoice.app.ui.AppRoot() }
        compose.mainClock.advanceTimeBy(3_000); compose.waitForIdle()
        cost("$name, opening") { compose.runOnUiThread(open); compose.mainClock.advanceTimeBy(1_500); 0 }
        drag(20); drag(20, 22f) // the code and its caches warm
        return cost("$name, 90 frames of drag") { drag() }.also {
            println("perf93 $name, heaviest frame: $heaviest composable runs")
            assertTrue("$name: $heaviest composable runs in one frame", heaviest <= inOneFrame)
            assertTrue("$name: ${it.runs} composable runs for 90 frames of drag", it.runs <= most)
        }
    }

    @Test fun home() { page("home", 1_150, 300) { AppUi.selectTab(AppUi.HOME) } }
    @Test fun library() { page("library", 1_100, 200) { AppUi.selectTab(AppUi.LIBRARY) } }
    @Test fun libraryTitles() { page("library titles", 3_800, 220) { com.ketvoice.app.ui.adaptive.LargeScreenNav.librarySection.value = 3; AppUi.selectTab(AppUi.LIBRARY) } }
    @Test fun playlist() { page("playlist of 300", 3_600, 190) { AppUi.openPlaylist("big") } }
    @Test fun downloads() { page("downloads", 3_200, 140) { AppUi.openDownloads() } }
    @Test fun favourites() {
        AppSettings.favoriteIds.value = tracks.take(200).map { it.id }.toSet()
        page("favourites of 200", 3_700, 120) { AppUi.openCatalog(CatalogRequest("favorites", "favorites", "Favoris")) }
        AppSettings.favoriteIds.value = emptySet()
    }
    @Test fun album() {
        val request = CatalogRequest("album", "93", "Album")
        CatalogPageCache.put(request, CatalogPage("Album", "Artiste 1", "https://covers.invalid/1.jpg", tracks.take(40)))
        page("album of 40", 4_600, 150) { AppUi.openCatalog(request) }
    }
    @Test fun history() { page("history", 3_200, 130) { AppUi.openCatalog(CatalogRequest("history", "history", "Historique")) } }

    /** Twelve pages opened and left: what they held is let go (their bitmaps, lists and glass layers). */
    @Test fun memoryComesBackAfterPagesAreLeft() {
        compose.mainClock.autoAdvance = false
        compose.setContent { com.ketvoice.app.ui.AppRoot() }
        compose.mainClock.advanceTimeBy(3_000); compose.waitForIdle()
        fun tour() = repeat(4) {
            for (open in listOf({ AppUi.openPlaylist("big") }, { AppUi.openDownloads() }, { AppUi.openCatalog(CatalogRequest("history", "history", "Historique")) })) {
                compose.runOnUiThread(open); compose.mainClock.advanceTimeBy(1_200); drag(12)
                compose.runOnUiThread { AppUi.closeOverlays() }; compose.mainClock.advanceTimeBy(1_200); compose.waitForIdle()
            }
        }
        fun used(): Long { repeat(4) { System.gc(); System.runFinalization(); Thread.sleep(60) }; return Runtime.getRuntime().let { it.totalMemory() - it.freeMemory() } / 1024 }
        tour(); val used = arrayListOf(used())
        repeat(3) { tour(); used += used() }
        println("perf93 memory after each 12 pages opened and left: ${used.joinToString()} KB")
        // What a page keeps grows at every turn; what else lives in the tests' process moves once.
        assertTrue("held after the pages were left: $used KB", used.zipWithNext { a, b -> b - a }.min() < 3_000)
    }

    /** A title starting: its state changes one after the other, as Player publishes them, and ten covers found meanwhile. */
    @Test fun titleStart() {
        compose.mainClock.autoAdvance = false
        compose.setContent { com.ketvoice.app.ui.AppRoot() }
        compose.runOnUiThread { AppUi.openPlaylist("big") }
        compose.mainClock.advanceTimeBy(3_000); compose.waitForIdle()
        fun change(next: (PlayerUiState) -> PlayerUiState) { set(Player.state, next(Player.state.value)); compose.mainClock.advanceTimeBy(100) }
        change { it.copy(index = 1, isPlaying = false, buffering = true, quality = "Connexion…") }
        val c = cost("a title starting") {
            change { it.copy(searchingBetter = true) }; change { it.copy(audioSource = "Ketvoice API") }; change { it.copy(quality = "MP3") }
            change { it.copy(durationMs = 201_000) }; change { it.copy(quality = "FLAC", audioSource = "Source") }; change { it.copy(searchingBetter = false) }
            0
        }
        assertTrue("what the interface does not show composes almost nothing (${c.runs})", c.runs < 400)
    }

    @Test fun overridesLookup() {
        repeat(3) { tracks.forEach { MediaOverrides.cover(it, null) } }
        val started = System.nanoTime(); val bytes = allocated()
        compose.runOnUiThread { tracks.forEach { MediaOverrides.cover(it, null) } }
        assertTrue("a cover looked up allocates almost nothing", (allocated() - bytes) / 1024 / tracks.size < 10)
        println("perf93 cover lookup over 164 catalogue visuals: %.1f µs and %d KB each".format(java.util.Locale.ROOT, (System.nanoTime() - started) / 1e3 / tracks.size, (allocated() - bytes) / 1024 / tracks.size))
    }
}
