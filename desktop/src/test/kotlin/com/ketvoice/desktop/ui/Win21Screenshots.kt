package com.ketvoice.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.ketvoice.app.data.AppSettings
import com.ketvoice.app.data.CanvasRepo
import com.ketvoice.app.data.KetvoiceApi
import com.ketvoice.desktop.ui.theme.KetDesktopTheme
import com.ketvoice.desktop.ui.theme.LocalKet
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Windows 2.1 rendered to `build/desktop-ui-preview/win21-*.png` with fixture data: every welcome page (dark and light),
 * the two player previews at each stage of their loop, a cover playing its Canvas under the pointer, and the touch layout.
 */
@OptIn(ExperimentalComposeUiApi::class)
class Win21Screenshots {
    private val out = File("build/desktop-ui-preview").apply { mkdirs() }

    private fun shoot(name: String, w: Int = 1440, h: Int = 900, hover: Offset? = null, before: () -> Unit = {}, wallMs: Long = 0,
                      content: @Composable () -> Unit) {
        Fixtures.installCovers()
        AppSettings.reduceAnimations.value = false
        val scene = ImageComposeScene(w, h, Density(1f), content = content)
        try {
            var t = 0L
            repeat(30) { scene.render(t); t += 50_000_000L }
            before()
            repeat(20) { scene.render(t); t += 50_000_000L }
            if (hover != null) {
                scene.sendPointerEvent(PointerEventType.Move, hover)
                // The decoder of a Canvas runs on its own thread, on the wall clock.
                repeat(40) { scene.render(t); t += 50_000_000L; if (wallMs > 0) Thread.sleep(wallMs / 40) }
            }
            File(out, "win21-$name.png").writeBytes(scene.render(t).encodeToData(EncodedImageFormat.PNG)!!.bytes)
        } finally { scene.close() }
    }

    @Composable
    private fun Shell(route: Route, dark: Boolean, touch: Boolean = false, push: Route? = null) {
        val nav = remember { Navigator(route).also { n -> push?.let(n::push) } }
        CompositionLocalProvider(LocalLyricsFeed provides remember { FixedLyricsFeed() }) {
            KetvoiceShell(RecordingPlayer().playing(), Fixtures.library(), FixtureCatalog, dark = dark, navigator = nav, touch = touch)
        }
    }

    @Test fun rendersTheWelcomeScreens() {
        Welcome.register()
        try {
            for (dark in listOf(true, false)) {
                val side = if (dark) "dark" else "light"
                Welcome.Step.entries.forEachIndexed { i, step ->
                    shoot("welcome-${i + 1}-${step.name.lowercase()}-$side", before = { Welcome.show(Welcome.Plan.FULL); repeat(i) { Welcome.next() } }) {
                        Shell(Route.Home, dark)
                    }
                }
            }
            shoot("welcome-update-style-dark", before = { Welcome.show(Welcome.Plan.STYLE_ONLY) }) { Shell(Route.Home, true) }
            // The smallest window (900 × 600): the page scrolls instead of being cut.
            shoot("welcome-style-small-dark", 900, 600, before = { Welcome.show(Welcome.Plan.FULL); repeat(2) { Welcome.next() } }) { Shell(Route.Home, true) }
            shoot("welcome-style-1080p-light", 1920, 1080, before = { Welcome.show(Welcome.Plan.FULL); repeat(2) { Welcome.next() } }) { Shell(Route.Home, false) }
        } finally {
            Welcome.reset(); ShellOverlays.unregister("welcome"); SettingsSections.unregister("welcome")
        }
        assertTrue(File(out, "win21-welcome-3-style-dark.png").length() > 10_000)
    }

    /** Each style's demo at rest, under the pointer, opening, open and closing (the loop's times). */
    @Test fun rendersThePreviewStages() {
        val stages = listOf(.05f, .30f, .43f, .65f, .86f)
        for (dark in listOf(true, false)) shoot("previews-${if (dark) "dark" else "light"}", 1440, 720) {
            KetDesktopTheme(dark) {
                Column(Modifier.fillMaxSize().background(LocalKet.current.ground).padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    for (style in PlayerStyle.entries) Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        stages.forEach { StylePreview(style, Modifier.size(268.dp, 170.dp), at = it) }
                    }
                }
            }
        }
        assertTrue(File(out, "win21-previews-dark.png").length() > 10_000)
    }

    @Test fun rendersTheHoverCanvas() {
        CanvasRepo.reset(android.content.Context(File("build/test-data/canvas-win21-${System.nanoTime()}")))
        CanvasRepo.lookup = { KetvoiceApi.CanvasResult("https://canvas.example/${it.id}.mp4", "win21-${it.albumId}") }
        CanvasRepo.fetchFile = { _, dest, _ -> com.ketvoice.desktop.canvas.CanvasFixtures.video().copyTo(dest, overwrite = true) }
        AppSettings.animatedArtwork.value = true
        val a = Fixtures.albumTracks(0)[0]
        val b = Fixtures.albumTracks(1)[0]
        try {
            runBlocking { CanvasRepo.resolve(a); CanvasRepo.resolve(b) }
            for (dark in listOf(true, false)) {
                val side = if (dark) "dark" else "light"
                // A card of a shelf (176 dp) and a search-like row (42 dp), each under the pointer.
                shoot("hover-canvas-card-$side", 720, 420, hover = Offset(110f, 110f), wallMs = 1_800) { HoverSample(dark, a, b) }
                shoot("hover-canvas-row-$side", 720, 420, hover = Offset(300f, 300f), wallMs = 1_800) { HoverSample(dark, a, b) }
            }
        } finally {
            HoverCanvas.state.clear()
            val until = System.currentTimeMillis() + 5_000
            while (CanvasRepo.loading.value.isNotEmpty() && System.currentTimeMillis() < until) Thread.sleep(20)
            CanvasRepo.reset(null)
        }
        assertTrue(File(out, "win21-hover-canvas-card-dark.png").length() > 10_000)
    }

    @Composable
    private fun HoverSample(dark: Boolean, a: com.ketvoice.app.data.Track, b: com.ketvoice.app.data.Track) {
        val player = remember { RecordingPlayer() }
        val library = remember { Fixtures.library() }
        KetDesktopTheme(dark) {
            CompositionLocalProvider(LocalPlayer provides player, LocalLibrary provides library,
                LocalTrackActions provides remember { TrackActions(player, library, Navigator()) }) {
                Column(Modifier.fillMaxSize().background(LocalKet.current.ground).padding(24.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                        AlbumCard(AlbumRef(a.albumId, a.title, a.artist, CoverSources.track(a)), 176.dp, {}, {}, canvas = a, shared = false)
                        AlbumCard(AlbumRef(b.albumId, b.title, b.artist, CoverSources.track(b)), 176.dp, {}, {}, canvas = b, shared = false)
                    }
                    Column(Modifier.width(420.dp).padding(top = 16.dp)) {
                        CompactTrackRow(b, listOf(a, b), 1, Modifier.width(420.dp))
                        CompactTrackRow(a, listOf(a, b), 0, Modifier.width(420.dp))
                    }
                }
            }
        }
    }

    @Test fun rendersTheTouchLayout() {
        TouchSettings.register()
        try {
            for (dark in listOf(true, false)) {
                val side = if (dark) "dark" else "light"
                shoot("touch-home-$side") { Shell(Route.Home, dark, touch = true) }
                shoot("touch-album-$side") { Shell(Route.Albums, dark, touch = true, push = Route.Album(Fixtures.refs[0])) }
            }
            shoot("touch-songs-dark") { Shell(Route.Songs, true, touch = true) }
            shoot("touch-settings-dark") { Shell(Route.Settings, true, touch = true) }
            // A tablet held upright: the rail.
            shoot("touch-portrait-dark", 900, 1280) { Shell(Route.Albums, true, touch = true, push = Route.Album(Fixtures.refs[1])) }
            // A swipe from the left edge, half way.
            shoot("touch-swipe-dark", before = { EdgeSwipe.pull = .7f }) { Shell(Route.Albums, true, touch = true, push = Route.Album(Fixtures.refs[0])) }
        } finally { EdgeSwipe.pull = 0f; SettingsSections.unregister("touch") }
        assertTrue(File(out, "win21-touch-home-dark.png").length() > 10_000)
    }
}
