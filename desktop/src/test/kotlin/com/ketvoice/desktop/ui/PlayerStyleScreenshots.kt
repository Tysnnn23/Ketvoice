package com.ketvoice.desktop.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.padding
import com.ketvoice.app.data.AppSettings
import com.ketvoice.app.data.CanvasRepo
import com.ketvoice.app.data.KetvoiceApi
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * The two player styles of Windows 2.1 rendered with fixture data to `build/desktop-ui-preview/player-<style>-*.png`:
 * the mini player at rest and under the pointer, the full player with and without lyrics, the Canvas in the cover's
 * square, the touch layout and the light theme.
 */
@OptIn(ExperimentalComposeUiApi::class)
class PlayerStyleScreenshots {
    private val out = File("build/desktop-ui-preview").apply { mkdirs() }

    @AfterTest fun tearDown() {
        PlayerStylePrefs.set(PlayerStyle.ISLAND); FullPlayerLyrics.shown.value = true; TouchMode.set(false)
    }

    /** Renders [content]; frames that throw while things settle are skipped (the last one must succeed). */
    private fun shoot(name: String, w: Int = 1440, h: Int = 900, hover: Offset? = null, settleMs: Long = 2_000, content: @Composable () -> Unit) {
        Fixtures.installCovers()
        AppSettings.reduceAnimations.value = false
        val scene = ImageComposeScene(w, h, Density(1f), content = content)
        try {
            var t = 0L
            fun frames(ms: Long) { repeat((ms / 50).toInt()) { Screens.frame(scene, t); t += 50_000_000L } }
            frames(settleMs)
            if (hover != null) { scene.sendPointerEvent(PointerEventType.Move, hover); frames(1_500) }
            File(out, "player-$name.png").writeBytes(scene.render(t).encodeToData(EncodedImageFormat.PNG)!!.bytes)
        } finally { scene.close() }
    }

    @Composable
    private fun Shell(dark: Boolean = true, full: Boolean = false, touch: Boolean = false, playing: Boolean = false) {
        CompositionLocalProvider(LocalLyricsFeed provides remember { FixedLyricsFeed() }, LocalTouchMode provides touch) {
            val player = remember { RecordingPlayer().playing().apply { if (!playing) toggle() } }
            KetvoiceShell(player, Fixtures.library(), FixtureCatalog, dark = dark, navigator = remember { Navigator(Route.Albums) }, initialFullPlayer = full)
        }
    }

    private fun each(block: (PlayerStyle, String) -> Unit) {
        for (style in PlayerStyle.entries) { PlayerStylePrefs.set(style); block(style, style.key) }
    }

    @Test fun rendersBothStyles() {
        each { style, key ->
            val mini = if (style == PlayerStyle.ISLAND) Offset(850f, 28f) else Offset(850f, 852f)
            shoot("$key-mini-rest") { Shell(playing = true) }
            shoot("$key-mini-hover", hover = mini) { Shell(playing = true) }
            shoot("$key-mini-light") { Shell(dark = false) }
            FullPlayerLyrics.shown.value = true
            shoot("$key-full-lyrics", settleMs = 3_000) { Shell(full = true) }
            FullPlayerLyrics.shown.value = false
            shoot("$key-full-nolyrics", settleMs = 3_000) { Shell(full = true) }
            FullPlayerLyrics.shown.value = true
            TouchMode.set(true)
            shoot("$key-touch-mini", hover = null) { Shell(touch = true) }
            shoot("$key-touch-full", settleMs = 3_000) { Shell(full = true, touch = true) }
            TouchMode.set(false)
            shoot("$key-narrow", 1000, 680) { Shell(full = false) }
        }
        assertTrue(File(out, "player-island-full-lyrics.png").length() > 10_000)
        assertTrue(File(out, "player-glass-full-lyrics.png").length() > 10_000)
    }

    /** Settings › Lecteur › « Style du lecteur » with its two live previews, and the compact player in each style. */
    @Test fun rendersTheChoiceAndTheCompactPlayer() {
        for (dark in listOf(true, false)) shoot("settings-choice-${if (dark) "dark" else "light"}", 760, 330) {
            com.ketvoice.desktop.ui.theme.KetDesktopTheme(dark) {
                CompositionLocalProvider(LocalPlayer provides remember { RecordingPlayer().playing() }) {
                    androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.padding(16.dp)) { PlayerStyleChooser() }
                }
            }
        }
        each { _, key ->
            shoot("$key-compact", CompactPlayer.WIDTH, CompactPlayer.HEIGHT) {
                com.ketvoice.desktop.ui.theme.KetDesktopTheme(true) {
                    CompositionLocalProvider(LocalPlayer provides remember { RecordingPlayer().playing() }, LocalLyricsFeed provides remember { FixedLyricsFeed() }) {
                        MiniPlayerContent(onExpand = {}, onClose = {})
                    }
                }
            }
        }
        assertTrue(File(out, "player-settings-choice-dark.png").length() > 5_000)
    }

    /** The mini player morphing into the full player: frames a little way into the opening, and into the closing. */
    @Test fun rendersTheMorph() {
        each { _, key ->
            for ((name, at) in listOf("open-120" to 120L, "open-260" to 260L, "close-160" to -160L)) {
                val shell = ShellState()
                Fixtures.installCovers()
                AppSettings.reduceAnimations.value = false
                val scene = ImageComposeScene(1440, 900, Density(1f)) {
                    CompositionLocalProvider(LocalLyricsFeed provides remember { FixedLyricsFeed() }) {
                        val player = remember { RecordingPlayer().playing().apply { toggle() } }
                        KetvoiceShell(player, Fixtures.library(), FixtureCatalog, dark = true, navigator = remember { Navigator(Route.Albums) }, shell = shell)
                    }
                }
                try {
                    var t = 0L
                    repeat(30) { Screens.frame(scene, t); t += 50_000_000L }
                    shell.fullPlayer = true
                    // A negative time: open all the way, then that long into the closing.
                    if (at < 0) { repeat(60) { Screens.frame(scene, t); t += 20_000_000L }; shell.fullPlayer = false }
                    repeat((kotlin.math.abs(at) / 10).toInt()) { Screens.frame(scene, t); t += 10_000_000L }
                    File(out, "player-$key-morph-$name.png").writeBytes(scene.render(t).encodeToData(EncodedImageFormat.PNG)!!.bytes)
                } finally { scene.close() }
            }
        }
        assertTrue(File(out, "player-island-morph-open-120.png").length() > 10_000)
    }

    /** A title with a Canvas: it plays in the cover's square, in the mini player and in the full player. */
    @Test fun rendersTheCanvasInTheSquare() {
        CanvasRepo.reset(android.content.Context(File("build/test-data/canvas-styles-${System.nanoTime()}")))
        CanvasRepo.lookup = { KetvoiceApi.CanvasResult("https://canvas.example/${it.id}.mp4", "styles-${it.albumId}") }
        CanvasRepo.fetchFile = { _, dest, _ -> com.ketvoice.desktop.canvas.CanvasFixtures.video().copyTo(dest, overwrite = true) }
        AppSettings.animatedArtwork.value = true
        try {
            val t = Fixtures.albumTracks(0)[3]
            runBlocking { CanvasRepo.resolve(t); CanvasRepo.ensurePoster(CanvasRepo.localPath(t.id)!!) }
            each { style, key ->
                val mini = if (style == PlayerStyle.ISLAND) Offset(850f, 28f) else Offset(850f, 852f)
                shoot("$key-canvas-mini", hover = mini, settleMs = 2_500) { Shell(playing = true) }
                shoot("$key-canvas-full", settleMs = 3_500) { Shell(full = true, playing = true) }
            }
        } finally {
            val until = System.currentTimeMillis() + 5_000
            while (CanvasRepo.loading.value.isNotEmpty() && System.currentTimeMillis() < until) Thread.sleep(20)
            CanvasRepo.reset(null)
        }
        assertTrue(File(out, "player-island-canvas-full.png").length() > 10_000)
    }
}

/** Rendering a frame of a test scene, robust to a frame that fails while the content settles. */
@OptIn(ExperimentalComposeUiApi::class)
internal object Screens {
    fun frame(scene: ImageComposeScene, nanos: Long) {
        try { scene.render(nanos) } catch (e: IllegalArgumentException) {
            // A frame can be asked while a layout is between two sizes (seen once on Windows CI); the next one draws.
            System.err.println("[screens] frame at ${nanos / 1_000_000} ms skipped: $e")
        }
    }
}
