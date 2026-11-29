package com.ketvoice.desktop.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.ui.unit.dp
import com.ketvoice.app.data.AppSettings
import com.ketvoice.app.data.CanvasRepo
import com.ketvoice.app.data.KetvoiceApi
import com.ketvoice.desktop.canvas.CanvasFixtures
import kotlinx.coroutines.runBlocking
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Windows 2.1 « Canvas au survol »: the wait, one at a time, the exit, and when it never plays. */
@OptIn(ExperimentalTestApi::class)
class HoverCanvasTest {
    @Test fun waitsBeforePlaying() {
        val s = HoverCanvasState(250)
        s.enter("a", 1_000)
        assertNull(s.tick(1_100))
        assertNull(s.tick(1_249))
        assertEquals("a", s.tick(1_250))
        assertTrue(s.isActive("a"))
    }

    @Test fun leavingBeforeTheWaitCancelsIt() {
        val s = HoverCanvasState(250)
        s.enter("a", 0)
        s.exit("a")
        assertNull(s.tick(10_000))
        assertNull(s.pending)
    }

    @Test fun onlyOnePlaysAtATime() {
        val s = HoverCanvasState(250)
        s.enter("a", 0); s.tick(300)
        assertEquals("a", s.active)
        // Onto another title: the first stops at once, the second waits its turn.
        s.enter("b", 400)
        assertNull(s.active)
        assertEquals("b", s.tick(650))
        assertFalse(s.isActive("a"))
        // Leaving the first one again does not touch the second.
        s.exit("a")
        assertEquals("b", s.active)
        s.exit("b")
        assertNull(s.active)
    }

    @Test fun readyOnlyForTheTitleStillWaiting() {
        val s = HoverCanvasState(250)
        s.enter("a", 0); s.enter("b", 10)
        s.ready("a")
        assertNull(s.active)
        s.ready("b")
        assertEquals("b", s.active)
    }

    @Test fun neverWhenSwitchedOffOrStill() {
        fun allowed(canvas: Boolean = true, reduced: Boolean = false, perf: Boolean = false, saver: Boolean = false, touch: Boolean = false, off: Boolean = false) =
            HoverCanvas.allowed(canvas, reduced, perf, saver, touch, off)
        assertTrue(allowed())
        assertFalse(allowed(canvas = false))
        assertFalse(allowed(reduced = true))
        assertFalse(allowed(perf = true))
        assertFalse(allowed(saver = true))
        assertFalse(allowed(touch = true))
        assertFalse(allowed(off = true))
    }

    @Test fun decodesAtTheCoverSize() {
        // A centre crop of a 9:16 video at 63 px needs 63 px across, so up to 112 px down; never the player's 360 px step.
        assertEquals(112, HoverCanvas.decodeSide(63))
        assertEquals(320, HoverCanvas.decodeSide(180))
        assertTrue(HoverCanvas.decodeSide(42) < CanvasSizing.STEPS.first())
    }

    private val track = Fixtures.tracks[0]
    /** A title of another album, without a Canvas. */
    private val other = Fixtures.tracks.first { it.albumId != track.albumId }

    @BeforeTest fun canvas() {
        Fixtures.installCovers()
        AppSettings.reduceAnimations.value = false
        AppSettings.animatedArtwork.value = true
        AppSettings.highPerformanceMode.value = false
        HoverCanvas.state.clear()
        CanvasRepo.reset(android.content.Context(File("build/test-data/canvas-hover-${System.nanoTime()}")))
        // Only the first title has a Canvas; a hover on another one asks and finds none.
        CanvasRepo.lookup = { if (it.id == track.id) KetvoiceApi.CanvasResult("https://canvas.example/${it.id}.mp4", "hover-${it.albumId}") else null }
        CanvasRepo.fetchFile = { _, dest, _ -> CanvasFixtures.video().copyTo(dest, overwrite = true) }
        runBlocking { CanvasRepo.resolve(track) }
    }

    @AfterTest fun after() { CanvasRepo.reset(null); HoverCanvas.state.clear(); AppSettings.reduceAnimations.value = true }

    private fun hoverRow(canvasOn: Boolean, reduced: Boolean = false, expectPlaying: Boolean) = runComposeUiTest {
        AppSettings.animatedArtwork.value = canvasOn
        AppSettings.reduceAnimations.value = reduced
        mainClock.autoAdvance = false
        val player = RecordingPlayer(); val library = Fixtures.library()
        setContent {
            androidx.compose.runtime.CompositionLocalProvider(LocalPlayer provides player, LocalLibrary provides library,
                LocalTrackActions provides androidx.compose.runtime.remember { TrackActions(player, library, Navigator()) }) {
                androidx.compose.foundation.layout.Column(androidx.compose.ui.Modifier.width(420.dp)) {
                    CompactTrackRow(track, Fixtures.tracks, 0, androidx.compose.ui.Modifier.fillMaxWidth())
                    CompactTrackRow(other, Fixtures.tracks, Fixtures.tracks.indexOf(other), androidx.compose.ui.Modifier.fillMaxWidth())
                }
            }
        }
        onNodeWithTag("track:${track.id}").performMouseInput { moveTo(center) }
        mainClock.advanceTimeBy(120)
        assertEquals(0, onAllNodesWithTag("hover-canvas", true).fetchSemanticsNodes().size, "nothing before the wait")
        mainClock.advanceTimeBy(400)
        assertEquals(if (expectPlaying) 1 else 0, onAllNodesWithTag("hover-canvas", true).fetchSemanticsNodes().size)
        if (!expectPlaying) return@runComposeUiTest
        assertEquals(track.id, HoverCanvas.state.active)
        // Onto the next row: the first stops (it has no Canvas of its own, so nothing plays there).
        onNodeWithTag("track:${other.id}").performMouseInput { moveTo(center) }
        mainClock.advanceTimeBy(800)
        assertFalse(HoverCanvas.state.isActive(track.id))
        assertEquals(0, onAllNodesWithTag("hover-canvas", true).fetchSemanticsNodes().size, "faded out and released")
        // Back, then away from both: it fades out again.
        onNodeWithTag("track:${track.id}").performMouseInput { moveTo(center) }
        mainClock.advanceTimeBy(500)
        assertEquals(1, onAllNodesWithTag("hover-canvas", true).fetchSemanticsNodes().size)
        onNodeWithTag("track:${track.id}").performMouseInput { moveTo(Offset(-50f, -50f)) }
        mainClock.advanceTimeBy(800)
        assertNull(HoverCanvas.state.active)
        assertEquals(0, onAllNodesWithTag("hover-canvas", true).fetchSemanticsNodes().size)
    }

    @Test fun playsInTheCoverAfterTheWaitAndStopsOnExit() = hoverRow(canvasOn = true, expectPlaying = true)

    @Test fun nothingWhenCanvasIsOff() = hoverRow(canvasOn = false, expectPlaying = false)

    @Test fun nothingWithReducedMotion() = hoverRow(canvasOn = true, reduced = true, expectPlaying = false)

    @Test fun nothingWhenTheOwnerSwitchedItOff() {
        val key = com.ketvoice.app.data.MediaOverrides.keyFor(track)!!
        com.ketvoice.app.data.MediaOverrides.replaceForTest(listOf(com.ketvoice.app.data.MediaOverride(com.ketvoice.app.data.MediaOverrides.TRACK, key, canvasOff = true)))
        try { hoverRow(canvasOn = true, expectPlaying = false) }
        finally { com.ketvoice.app.data.MediaOverrides.replaceForTest(emptyList()) }
    }
}
