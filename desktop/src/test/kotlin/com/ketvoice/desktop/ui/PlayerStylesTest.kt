package com.ketvoice.desktop.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.click
import androidx.compose.ui.unit.width
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.dp
import com.ketvoice.app.data.AppSettings
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Windows 2.1's two player styles: switched live from Settings, the mini player opening and morphing into the full
 * player and back, the touch layout (finger-sized targets, taps instead of hover, swipes), the shortcuts and the
 * keyboard in the « … » menu.
 */
@OptIn(ExperimentalTestApi::class)
class PlayerStylesTest {
    @BeforeTest fun setUp() { Fixtures.installCovers(); AppSettings.reduceAnimations.value = true; FullPlayerLyrics.shown.value = true }
    @AfterTest fun tearDown() {
        PlayerStylePrefs.set(PlayerStyle.ISLAND); TouchMode.set(false); QueueSheet.open.value = false; FullPlayerLyrics.shown.value = true
    }

    private fun ComposeUiTest.shell(player: RecordingPlayer, shell: ShellState = ShellState(), touch: Boolean = false, route: Route = Route.Albums) {
        TouchMode.set(touch)
        setContent {
            CompositionLocalProvider(LocalLyricsFeed provides remember { FixedLyricsFeed() }, LocalTouchMode provides touch) {
                Box(Modifier.size(1280.dp, 800.dp)) {
                    KetvoiceShell(player, Fixtures.library(), FixtureCatalog, dark = true, navigator = remember { Navigator(route) }, shell = shell)
                }
            }
        }
        waitForIdle()
    }

    /** Paused: a playing title moves the level bars every frame and the window would never be idle. */
    private fun paused() = RecordingPlayer().playing().apply { toggle() }

    @Test fun theStyleSwitchesLiveFromSettings() = runComposeUiTest {
        val shell = ShellState()
        shell(paused(), shell, route = Route.Settings)
        onNodeWithTag("island-pill").assertExists()
        // The Île sits at the top of the window, the Verre's bar at its foot.
        assertTrue(onNodeWithTag("bar").getBoundsInRoot().top < 40.dp)
        // Under « Lecteur » in Settings (the settings search finds it too: SettingsFindTest).
        onNodeWithTag("page:settings").performScrollToNode(androidx.compose.ui.test.hasTestTag("player-style:glass"))
        waitForIdle()
        onNodeWithTag("player-style:island").assertExists()
        onNodeWithTag("player-style:glass").performClick()
        waitForIdle()
        assertEquals(PlayerStyle.GLASS, PlayerStylePrefs.style.value)
        onNodeWithTag("island-pill").assertDoesNotExist()
        onNodeWithTag("glass-bar").assertExists()
        assertTrue(onNodeWithTag("bar").getBoundsInRoot().bottom > 700.dp)
        shell.fullPlayer = true
        waitForIdle()
        onNodeWithTag("glass-full").assertExists()
        PlayerStylePrefs.set(PlayerStyle.ISLAND)
        waitForIdle()
        onNodeWithTag("isle-full").assertExists()
        onNodeWithTag("glass-full").assertDoesNotExist()
    }

    @Test fun eachMiniPlayerOpensUnderThePointerAndMorphsIntoTheFullPlayerAndBack() {
        for (style in PlayerStyle.entries) runComposeUiTest {
            PlayerStylePrefs.set(style)
            val shell = ShellState()
            val player = paused()
            shell(player, shell)
            onNodeWithTag("island-progress").assertExists()
            onNodeWithTag("full-volume").assertDoesNotExist()
            onNodeWithTag("bar").performMouseInput { moveTo(center) }
            waitForIdle()
            assertTrue(shell.islandOpen, "$style opens under the pointer")
            onNodeWithTag("player-more").assertExists()
            // The morph starts from where the mini player is.
            assertFalse(shell.islandBounds.isEmpty)
            onNodeWithTag("lcd-artwork").performClick()
            waitForIdle()
            assertTrue(shell.fullPlayer)
            onNodeWithTag("full-player").assertExists()
            onNodeWithTag("bar").assertDoesNotExist()
            onNodeWithTag("full-art").assertExists()
            // Échap folds it back into the mini player.
            onNodeWithTag("shell").performKeyInput { pressKey(Key.Escape) }
            waitForIdle()
            assertFalse(shell.fullPlayer)
            onNodeWithTag("bar").assertExists()
            onNodeWithTag("full-player").assertDoesNotExist()
        }
    }

    @Test fun theMorphGrowsFromTheMiniPlayersShapeToTheWindow() {
        val from = Rect(500f, 10f, 780f, 48f)
        val to = Rect(0f, 0f, 1280f, 800f)
        assertEquals(from, Unfold.rect(from, to, 0f))
        assertEquals(to, Unfold.rect(from, to, 1f))
        assertEquals(19f, Unfold.radius(19f, 0f)); assertEquals(0f, Unfold.radius(19f, 1f))
        // The pill springs from its rest to its open size, its corners from a capsule to 32 dp.
        assertEquals(IsleMetrics.REST_W, IsleMetrics.width(0f, IsleMetrics.OPEN_W))
        assertEquals(IsleMetrics.OPEN_W, IsleMetrics.width(1f, IsleMetrics.OPEN_W))
        assertEquals(IsleMetrics.REST_H / 2, IsleMetrics.radius(0f))
        assertEquals(IsleMetrics.OPEN_R, IsleMetrics.radius(1f))
        assertEquals(GlassMetrics.OPEN_W, GlassMetrics.width(1f, GlassMetrics.REST_W, GlassMetrics.OPEN_W))
    }

    @Test fun theTouchLayoutHasFingerSizedTargetsAndNoHoverOnlyControls() {
        for (style in PlayerStyle.entries) runComposeUiTest {
            PlayerStylePrefs.set(style)
            val shell = ShellState()
            val player = paused()
            shell(player, shell, touch = true)
            // At rest, play-pause is a finger's target.
            assertAtLeast44("play-pause")
            // A tap on the mini player (not on its cover) opens its controls; no hover is needed.
            val bar = onNodeWithTag("bar").getBoundsInRoot()
            onNodeWithTag("bar").performTouchInput { click(Offset(width * .55f, height / 2f)) }
            waitForIdle()
            assertTrue(shell.islandOpen, "$style: a tap opens the controls")
            for (tag in listOf("next", "player-more", "bar-like")) assertAtLeast44(tag)
            assertTrue(bar.width > 0.dp)
            // A tap on the cover opens the full player.
            onNodeWithTag("lcd-artwork").performTouchInput { click(center) }
            waitForIdle()
            assertTrue(shell.fullPlayer)
            for (tag in listOf("close-player", "previous", "next", "shuffle", "repeat", "full-more")) assertAtLeast44(tag)
            // A swipe across the artwork changes the title, a swipe down folds the player away.
            onNodeWithTag("full-art").performTouchInput { swipeLeft() }
            waitForIdle()
            assertTrue("next" in player.calls, "$style: swipe left plays the next title ${player.calls}")
            // Along the left edge, away from the lyrics (which scroll).
            onNodeWithTag("full-player").performTouchInput { swipe(Offset(width * .02f, height * .2f), Offset(width * .02f, height * .8f)) }
            waitForIdle()
            assertFalse(shell.fullPlayer, "$style: swipe down closes")
        }
    }

    private fun ComposeUiTest.assertAtLeast44(tag: String) {
        val b = onAllNodesWithTag(tag)[0].getBoundsInRoot()
        assertTrue(b.width >= 44.dp - .5.dp && b.height >= 44.dp - .5.dp, "$tag is ${b.width} × ${b.height}")
    }

    @Test fun theShortcutsDriveThePlayers() {
        for (style in PlayerStyle.entries) runComposeUiTest {
            PlayerStylePrefs.set(style)
            val shell = ShellState()
            val player = paused()
            shell(player, shell)
            fun key(k: Key) { onNodeWithTag("shell").performKeyInput { pressKey(k) }; waitForIdle() }
            // Twice: a playing title moves its bars every frame and the window would not be idle.
            key(Key.Spacebar); assertEquals("toggle", player.calls.last()); key(Key.Spacebar)
            key(Key.DirectionRight); assertEquals("seekTo", player.calls.last())
            assertEquals(72_000L, player.state.value.positionMs)
            key(Key.DirectionLeft); assertEquals(62_000L, player.state.value.positionMs)
            // L and Q outside the full player: the right panel's tabs.
            key(Key.L); assertEquals("lyrics", shell.panel)
            key(Key.Q); assertEquals("queue", shell.panel)
            key(Key.Q); assertNull(shell.panel)
            // In the full player: its lyrics and its queue sheet; Échap closes the sheet first, then the player.
            shell.fullPlayer = true; waitForIdle()
            key(Key.L); assertFalse(FullPlayerLyrics.shown.value)
            key(Key.L); assertTrue(FullPlayerLyrics.shown.value)
            key(Key.Q); assertTrue(QueueSheet.open.value)
            onNodeWithTag("queue-sheet").assertExists()
            key(Key.Escape); assertFalse(QueueSheet.open.value); assertTrue(shell.fullPlayer)
            key(Key.Escape); assertFalse(shell.fullPlayer)
        }
    }

    @Test fun theMoreMenuIsDrivenByTheKeyboard() = runComposeUiTest {
        val shell = ShellState(fullPlayer = true)
        shell(paused(), shell)
        onNodeWithTag("full-more").performClick()
        waitForIdle()
        onNodeWithTag("context-menu", useUnmergedTree = true).assertExists()
        onNodeWithTag("menu:player-lyrics").assertExists()
        // ↓ chooses the first entry, Entrée picks it: the lyrics go away and the menu closes.
        onAllNodesWithTag("context-menu")[0].performKeyInput { pressKey(Key.DirectionDown); pressKey(Key.Enter) }
        waitForIdle()
        assertFalse(FullPlayerLyrics.shown.value)
        onNodeWithTag("context-menu").assertDoesNotExist()
        // → opens a submenu (« Ajouter à une playlist »), ← comes back, Échap closes.
        onNodeWithTag("full-more").performClick()
        waitForIdle()
        val items = onAllNodesWithTag("context-menu")
        repeat(MenuKeysProbe.downsTo("add-to-playlist", shellMenuTags())) { items[0].performKeyInput { pressKey(Key.DirectionDown) } }
        items[0].performKeyInput { pressKey(Key.DirectionRight) }
        waitForIdle()
        onNodeWithTag("menu:new-playlist").assertExists()
        onAllNodesWithTag("context-menu")[1].performKeyInput { pressKey(Key.DirectionLeft) }
        waitForIdle()
        onNodeWithTag("menu:new-playlist").assertDoesNotExist()
        onAllNodesWithTag("context-menu")[0].performKeyInput { pressKey(Key.Escape) }
        waitForIdle()
        onNodeWithTag("context-menu").assertDoesNotExist()
    }

    /** The tags of the full player's « … » in their order (the player's part, a separator, the title's menu). */
    private fun shellMenuTags(): List<String> {
        val actions = TrackActions(RecordingPlayer(), Fixtures.library(), Navigator())
        val outputs = outputMenu(com.ketvoice.desktop.audio.DesktopOutput.chosen.value)
        val items = PlayerMenu.items({}, {}, outputs) + MenuItem("-") + actions.menu(Fixtures.albumTracks(0)[3])
        return items.map { if (it.label == "-") "-" else it.tag }
    }

    @Test fun theMenuKeysSkipSeparatorsAndWrap() {
        val seps = listOf(false, true, false, false)
        assertEquals(0, MenuKeys.step(seps, -1, 1))
        assertEquals(2, MenuKeys.step(seps, 0, 1))
        assertEquals(0, MenuKeys.step(seps, 3, 1))
        assertEquals(3, MenuKeys.step(seps, -1, -1))
        assertEquals(0, MenuKeys.step(seps, 2, -1))
        assertEquals(-1, MenuKeys.step(listOf(true), -1, 1))
    }

    @Test fun theArtworkSwipeAndTheCloseSwipeNeedAWholeGesture() {
        assertEquals(-1, ArtSwipe.decide(-80f)); assertEquals(1, ArtSwipe.decide(90f)); assertNull(ArtSwipe.decide(30f))
        assertTrue(PlayerSwipe.closes(140f)); assertFalse(PlayerSwipe.closes(60f))
    }
}

/** How many ↓ from nothing chosen reach [tag] in a menu of [tags] (separators skipped). */
internal object MenuKeysProbe {
    fun downsTo(tag: String, tags: List<String>): Int {
        val seps = tags.map { it == "-" }
        var at = -1; var n = 0
        while (tags.getOrNull(at) != tag && n < tags.size + 1) { at = MenuKeys.step(seps, at, 1); n++ }
        return n
    }
}
