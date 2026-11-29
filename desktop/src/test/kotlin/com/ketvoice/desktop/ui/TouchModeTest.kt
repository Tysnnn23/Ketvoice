package com.ketvoice.desktop.ui

import androidx.compose.runtime.remember
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.test.swipe
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import com.ketvoice.app.data.AppSettings
import com.ketvoice.desktop.platform.PowerSaver
import com.ketvoice.desktop.platform.TouchSignals
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Windows 2.1's touch layout: what Windows says, touch use, the setting, and the sizes the window takes. */
@OptIn(ExperimentalTestApi::class)
class TouchModeTest {
    @BeforeTest fun setUp() { Fixtures.installCovers(); AppSettings.reduceAnimations.value = true; TouchSignals.reset(); TouchMode.reset() }
    @AfterTest fun tearDown() { TouchSignals.reset(); TouchMode.reset() }

    @Test fun slateMetricAndTabletModeMapping() {
        // GetSystemMetrics(SM_CONVERTIBLESLATEMODE): 0 is slate, 1 laptop; unknown is not a tablet.
        assertTrue(TouchDetect.slate(0))
        assertFalse(TouchDetect.slate(1))
        assertFalse(TouchDetect.slate(null))
        // Windows 10's TabletMode registry value.
        assertTrue(TouchDetect.tabletMode(1))
        assertFalse(TouchDetect.tabletMode(0))
        assertFalse(TouchDetect.tabletMode(null))
        // A desktop without a touch screen may read 0 for the slate metric: it does not count there.
        assertFalse(TouchDetect.posture(convertible = false, metric = 0, registry = null))
        assertTrue(TouchDetect.posture(convertible = true, metric = 0, registry = null))
        assertFalse(TouchDetect.posture(convertible = true, metric = 1, registry = 0))
        assertTrue(TouchDetect.posture(convertible = false, metric = 1, registry = 1))
        assertEquals(0x2003, TouchDetect.SM_CONVERTIBLESLATEMODE)
    }

    @Test fun settingOverridesDetection() {
        assertTrue(TouchDetect.layout(TouchPreference.AUTO, true))
        assertFalse(TouchDetect.layout(TouchPreference.AUTO, false))
        assertTrue(TouchDetect.layout(TouchPreference.ALWAYS, false))
        assertFalse(TouchDetect.layout(TouchPreference.NEVER, true))
        assertEquals(TouchPreference.AUTO, TouchPreference.of(null))
        assertEquals(TouchPreference.NEVER, TouchPreference.of("never"))
        assertEquals(TouchPreference.AUTO, TouchPreference.of("bogus"))
    }

    @Test fun touchUseEndsOnlyAfterTheMouseMovesAWhile() {
        val use = TouchUse(mouseForMs = 1_500, mouseMoves = 8, gapMs = 600)
        assertFalse(use.mouse(0))
        assertTrue(use.touch(100))
        // A stray mouse event after a tap changes nothing.
        assertTrue(use.mouse(200))
        // Moving for a while, without long pauses, gives the layout back to the mouse.
        var now = 1_000L
        repeat(7) { assertTrue(use.mouse(now)); now += 250 }
        assertFalse(use.mouse(now))
        // A pause starts the count over.
        use.touch(10_000)
        repeat(4) { use.mouse(10_100L + it * 100) }
        assertTrue(use.mouse(12_000))
        assertTrue(use.touching)
    }

    @Test fun signalsReachTheLayoutAndTheSettingWins() {
        assertFalse(TouchMode.active.value)
        TouchSignals.posture(true)
        assertTrue(TouchMode.active.value)
        TouchSignals.posture(false)
        assertFalse(TouchMode.active.value)
        TouchSignals.pointer(true, now = 0)
        assertTrue(TouchMode.active.value)
        TouchMode.setPreference(TouchPreference.NEVER)
        assertFalse(TouchMode.active.value)
        TouchMode.setPreference(TouchPreference.ALWAYS)
        TouchSignals.reset()
        assertTrue(TouchMode.active.value)
        TouchMode.setPreference(TouchPreference.AUTO)
        assertFalse(TouchMode.active.value)
    }

    @Test fun batterySaverFlag() {
        assertTrue(PowerSaver.saverOn(1))
        assertFalse(PowerSaver.saverOn(0))
        assertFalse(PowerSaver.saverOn(255))
    }

    private fun SemanticsNodeInteraction.height(): Dp = getUnclippedBoundsInRoot().height
    private fun SemanticsNodeInteraction.width(): Dp = getUnclippedBoundsInRoot().width

    @Test fun touchLayoutGrowsTargetsAndRows() = runComposeUiTest {
        val touch = androidx.compose.runtime.mutableStateOf(false)
        val nav = Navigator(Route.Albums)
        setContent {
            KetvoiceShell(RecordingPlayer().playing(), Fixtures.library(), FixtureCatalog, dark = true, navigator = remember { nav }, touch = touch.value)
        }
        nav.push(Route.Album(Fixtures.refs[0]))
        waitForIdle()
        val track = Fixtures.albumTracks(0).first()
        val mouseRow = onNodeWithTag("track:${track.id}").height()
        val mouseSide = onNodeWithTag("nav:Albums").height()
        assertTrue(mouseSide < 44.dp, "mouse layout keeps the compact sidebar ($mouseSide)")
        assertTrue(onNodeWithTag("back").width() < 44.dp)
        // The ⋯ of a title needs a pointer over the row with the mouse…
        assertTrue(onAllNodesWithTag("more:${track.id}", true).fetchSemanticsNodes().isEmpty())
        touch.value = true
        waitForIdle()
        // …and is always there under a finger; rows, the sidebar and buttons reach the touch sizes.
        onNodeWithTag("more:${track.id}", true).assertExists()
        assertTrue(onNodeWithTag("more:${track.id}", true).width() >= 44.dp, "⋯ is a 44 dp target")
        assertTrue(onNodeWithTag("track:${track.id}").height() >= 56.dp, "album rows are 56 dp ($mouseRow before)")
        assertTrue(onNodeWithTag("nav:Albums").height() >= 48.dp, "sidebar rows are 48 dp")
        assertTrue(onNodeWithTag("back").width() >= 44.dp, "the back button is a 44 dp target")
        assertTrue(onNodeWithTag("sidebar").width() >= ShellMetrics.SIDEBAR_TOUCH)
        // And back to the mouse layout, exactly as before.
        touch.value = false
        waitForIdle()
        assertEquals(mouseRow, onNodeWithTag("track:${track.id}").height())
        assertEquals(mouseSide, onNodeWithTag("nav:Albums").height())
    }

    @Test fun touchTapPlaysAndEdgeSwipeGoesBack() = runComposeUiTest {
        val player = RecordingPlayer()
        val nav = Navigator(Route.Albums)
        setContent { KetvoiceShell(player, Fixtures.library(), FixtureCatalog, dark = true, navigator = remember { nav }, touch = true) }
        nav.push(Route.Album(Fixtures.refs[0]))
        waitForIdle()
        val track = Fixtures.albumTracks(0)[1]
        // One tap plays (no double click under a finger).
        onNodeWithTag("track:${track.id}").performClick()
        assertEquals("playQueue:${track.id}", player.calls.last())
        // A finger drawn from the window's left edge goes back.
        onNodeWithTag("shell").performTouchInput { swipe(Offset(4f, centerY), Offset(260f, centerY + 10f), 250) }
        waitForIdle()
        assertEquals(Route.Albums, nav.current)
    }

    @Test fun settingsRowsAreTallerAndTheSettingIsListed() = runComposeUiTest {
        TouchSettings.register()
        try {
            setContent { KetvoiceShell(RecordingPlayer(), Fixtures.library(), FixtureCatalog, dark = true, navigator = remember { Navigator(Route.Settings) }, touch = true) }
            waitForIdle()
            onNodeWithTag("page:settings").performScrollToNode(hasTestTag("choice:touch-layout"))
            waitForIdle()
            assertTrue(onNodeWithTag("choice:touch-layout").height() >= 52.dp)
            onNodeWithTag("choice:touch-layout").performClick()
            // The menu is a popup: wait for it (on Windows it opens a frame later than on the Linux host).
            waitUntil(timeoutMillis = 3_000) { onAllNodesWithTag("menu:touch-layout:2").fetchSemanticsNodes().isNotEmpty() }
            onNodeWithTag("menu:touch-layout:2").performClick()
            waitForIdle()
            assertEquals(TouchPreference.NEVER, TouchMode.preference.value)
        } finally { SettingsSections.unregister("touch"); TouchMode.setPreference(TouchPreference.AUTO) }
    }
}
