package com.ketvoice.desktop.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.runComposeUiTest
import com.ketvoice.app.data.AppSettings
import com.ketvoice.app.data.CanvasRepo
import com.ketvoice.app.data.Frame
import com.ketvoice.app.data.KetvoiceApi
import com.ketvoice.app.data.MediaOverride
import com.ketvoice.app.data.MediaOverrides
import com.ketvoice.app.data.Track
import com.ketvoice.desktop.canvas.CanvasFixtures
import com.ketvoice.desktop.library.StudioContent
import kotlinx.coroutines.runBlocking
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The Canvas in the players fills the cover's square edge to edge, sharp, framed and switched as the Studio says. */
@OptIn(ExperimentalTestApi::class)
class CanvasFillTest {
    @AfterTest fun tearDown() {
        MediaOverrides.replaceForTest(emptyList())
        val until = System.currentTimeMillis() + 5_000
        while (CanvasRepo.loading.value.isNotEmpty() && System.currentTimeMillis() < until) Thread.sleep(20)
        CanvasRepo.reset(null)
    }

    @Test fun decodesInStepsAtTheScreensPixelsAndSharpensWhatIsEnlarged() {
        assertEquals(1440, CanvasSizing.step(1300))
        assertEquals(2160, CanvasSizing.step(2160))
        assertEquals(3840, CanvasSizing.step(9000))
        // A mini player's cover decodes small (Windows 2.1).
        assertEquals(128, CanvasSizing.step(10))
        assertEquals(256, CanvasSizing.step(220))
        assertTrue(CanvasSizing.cubic(2f)); assertFalse(CanvasSizing.cubic(1f)); assertFalse(CanvasSizing.cubic(.5f))
        assertEquals(CanvasSizing.UPRIGHT, CanvasSizing.shape(null, null))
        assertEquals(.5f, CanvasSizing.shape(.5f, null))
    }

    @Test fun thePlayersOwnSayWinsOverTheAlbumPage() {
        val track = Track("t1", "Un", "Nora Vale", "Marée basse")
        val key = MediaOverrides.albumKey("Marée basse", "Nora Vale")!!
        // Off on the album page, on in the player: the player shows it (the phone's rule).
        MediaOverrides.replaceForTest(listOf(MediaOverride(MediaOverrides.ALBUM, key, canvasOff = true, playerCanvas = true)))
        assertTrue(MediaOverrides.canvasDisabled(track)); assertFalse(MediaOverrides.canvasHiddenInPlayer(track))
        // Off everywhere: not even fetched.
        MediaOverrides.replaceForTest(listOf(MediaOverride(MediaOverrides.ALBUM, key, canvasOff = true)))
        assertTrue(MediaOverrides.canvasHiddenInPlayer(track)); assertTrue(MediaOverrides.canvasUnused(track))
        // The player's framing, else the album page's.
        val page = Frame(w = .5f, h = .5f)
        MediaOverrides.replaceForTest(listOf(MediaOverride(MediaOverrides.ALBUM, key, frame = page)))
        assertEquals(page, MediaOverrides.playerFrame(track))
        val player = Frame(cx = .1f, w = .4f, h = .7f)
        MediaOverrides.replaceForTest(listOf(MediaOverride(MediaOverrides.ALBUM, key, frame = page, playerFrame = player)))
        assertEquals(player, MediaOverrides.playerFrame(track))
    }

    @Test fun thePublishedListIsFetchedOftenWhileTheWindowIsUsed() {
        val now = 10_000_000L
        assertTrue(StudioContent.Plan.due(now, now - StudioContent.ACTIVE_EVERY_MS, now - 60_000L, playing = false))
        assertFalse(StudioContent.Plan.due(now, now - 30_000L, now, playing = true), "not twice in two minutes")
        assertFalse(StudioContent.Plan.due(now, 0L, now - StudioContent.ACTIVE_FOR_MS - 1, playing = false), "idle and silent: the 15 minutes")
        assertTrue(StudioContent.Plan.due(now, 0L, 0L, playing = true), "music playing counts as use")
        assertTrue(StudioContent.Plan.soon(now, now - StudioContent.SOON_MS)); assertFalse(StudioContent.Plan.soon(now, now - 1_000L))
    }

    /**
     * Windows 2.1 (owner rule): in both player styles, mini and full, the Canvas takes the cover's square and fills it
     * edge to edge; nothing is shown as a 9:16 portrait.
     */
    @Test fun theCanvasTakesTheCoversSquareInEveryPlayer() {
        Fixtures.installCovers()
        AppSettings.reduceAnimations.value = true
        AppSettings.animatedArtwork.value = true
        CanvasRepo.reset(android.content.Context(File("build/test-data/canvas-fill-${System.nanoTime()}")))
        CanvasRepo.lookup = { KetvoiceApi.CanvasResult("https://canvas.example/${it.id}.mp4", "fill-${it.albumId}") }
        CanvasRepo.fetchFile = { _, dest, _ -> CanvasFixtures.video().copyTo(dest, overwrite = true) }
        val t = Fixtures.albumTracks(0)[3]
        runBlocking { CanvasRepo.resolve(t); CanvasRepo.ensurePoster(CanvasRepo.localPath(t.id)!!) }
        try {
            for (style in PlayerStyle.entries) for (full in listOf(false, true)) runComposeUiTest {
                PlayerStylePrefs.set(style)
                setContent {
                    CompositionLocalProvider(LocalLyricsFeed provides remember { FixedLyricsFeed() }) {
                        KetvoiceShell(RecordingPlayer().playing().apply { toggle() }, Fixtures.library(), FixtureCatalog, dark = true, initialFullPlayer = full)
                    }
                }
                val art = if (full) "full-art" else "lcd-artwork"
                waitUntil(timeoutMillis = 10_000) { onAllNodes(hasTestTag("art-canvas") and hasAnyAncestor(hasTestTag(art)), useUnmergedTree = true)
                    .fetchSemanticsNodes().isNotEmpty() }
                val box = onAllNodes(hasTestTag(art), useUnmergedTree = true)[0].getBoundsInRoot()
                assertEquals(box.right - box.left, box.bottom - box.top, "$style full=$full: the artwork is square ($box)")
                val canvas = onAllNodes(hasTestTag("art-canvas") and hasAnyAncestor(hasTestTag(art)), useUnmergedTree = true)[0].getBoundsInRoot()
                assertEquals(box, canvas, "$style full=$full: the Canvas fills the cover's square")
                onAllNodes(hasTestTag("canvas-poster") and hasAnyAncestor(hasTestTag(art)), useUnmergedTree = true)[0].assertExists()
                // The portrait column of 2.0 is gone.
                onAllNodes(hasTestTag("full-canvas-area"), useUnmergedTree = true).assertCountEquals(0)
                onAllNodes(hasTestTag("filled-canvas") and hasAnyAncestor(hasTestTag("full-player") or hasTestTag("bar")), useUnmergedTree = true).assertCountEquals(0)
            }
        } finally { PlayerStylePrefs.set(PlayerStyle.ISLAND) }
    }
}
