package com.ketvoice.desktop.ui

import androidx.compose.runtime.remember
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.runComposeUiTest
import com.ketvoice.app.data.AppSettings
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Windows 2.1's welcome screens: who sees what, the pages and their keys, the player's style, and « Revoir l'accueil ». */
@OptIn(ExperimentalTestApi::class)
class WelcomeTest {
    private val prefs get() = android.content.Context.app.getSharedPreferences("desktop", android.content.Context.MODE_PRIVATE)

    @BeforeTest fun setUp() {
        Fixtures.installCovers(); AppSettings.reduceAnimations.value = true
        Welcome.reset(); Welcome.register()
        prefs.edit().remove(Welcome.DONE).remove(Welcome.STYLE_KEY).commit()
        PlayerStylePrefs.set(PlayerStyle.ISLAND); prefs.edit().remove(Welcome.STYLE_KEY).commit()
    }

    @AfterTest fun tearDown() {
        Welcome.reset()
        ShellOverlays.unregister("welcome"); SettingsSections.unregister("welcome")
        PlayerStylePrefs.set(PlayerStyle.ISLAND)
    }

    @Test fun whoSeesWhat() {
        // A new PC: everything. An update from a version without the screens: the player's style alone, once.
        assertEquals(Welcome.Plan.FULL, Welcome.plan(done = false, styleChosen = false, usedBefore = false))
        assertEquals(Welcome.Plan.STYLE_ONLY, Welcome.plan(done = false, styleChosen = false, usedBefore = true))
        assertEquals(Welcome.Plan.NONE, Welcome.plan(done = false, styleChosen = true, usedBefore = true))
        assertEquals(Welcome.Plan.NONE, Welcome.plan(done = true, styleChosen = true, usedBefore = true))
        assertEquals(Welcome.Plan.STYLE_ONLY, Welcome.plan(done = true, styleChosen = false, usedBefore = false))
        assertEquals(listOf(Welcome.Step.STYLE), Welcome.steps(Welcome.Plan.STYLE_ONLY))
        assertEquals(Welcome.Step.entries, Welcome.steps(Welcome.Plan.FULL))
        assertTrue(Welcome.steps(Welcome.Plan.NONE).isEmpty())
    }

    @Test fun prepareReadsThePc() {
        val fresh = File("build/test-data/welcome-fresh-${System.nanoTime()}").apply { mkdirs() }
        Welcome.prepare(fresh)
        assertEquals(Welcome.Plan.FULL, Welcome.current)
        val used = File("build/test-data/welcome-used-${System.nanoTime()}").apply { File(this, "shared_prefs").mkdirs() }
        File(used, "shared_prefs/ketvoice_settings.json").writeText("{}")
        Welcome.prepare(used)
        assertEquals(Welcome.Plan.STYLE_ONLY, Welcome.current)
        Welcome.finish()
        Welcome.prepare(used)
        assertEquals(Welcome.Plan.NONE, Welcome.current)
        assertTrue(prefs.getBoolean(Welcome.DONE, false))
    }

    @Test fun wholeFlowWithTheMouse() = runComposeUiTest {
        Welcome.show(Welcome.Plan.FULL)
        setContent { KetvoiceShell(RecordingPlayer(), Fixtures.library(), FixtureCatalog, dark = true) }
        onNodeWithTag("welcome").assertExists()
        onNodeWithTag("welcome-page:hello").assertExists()
        onNodeWithTag("welcome-next").performClick()
        onNodeWithTag("welcome-page:account").assertExists()
        onNodeWithTag("qr-sign-in").assertExists()
        onNodeWithTag("welcome-next").performClick()
        onNodeWithTag("welcome-page:style").assertExists()
        onNodeWithTag("style-preview:island", true).assertExists()
        onNodeWithTag("style-preview:glass", true).assertExists()
        onNodeWithTag("style:glass").performClick()
        assertEquals(PlayerStyle.GLASS, PlayerStylePrefs.style.value)
        onNodeWithTag("welcome-back").performClick()
        onNodeWithTag("welcome-page:account").assertExists()
        onNodeWithTag("welcome-next").performClick()
        onNodeWithTag("welcome-next").performClick()
        onNodeWithTag("welcome-page:look").assertExists()
        onNodeWithTag("welcome-mode:2").performClick()
        assertEquals(2, AppSettings.themeMode.value)
        AppSettings.themeMode.value = 0
        onNodeWithTag("welcome-next").performClick()
        onNodeWithTag("welcome-page:ketmix").assertExists()
        val ketmix = AppSettings.automix.value
        onNodeWithTag("toggle:welcome-ketmix").performClick()
        assertEquals(!ketmix, AppSettings.automix.value)
        AppSettings.automix.value = ketmix
        onNodeWithTag("welcome-next").performClick()
        onNodeWithTag("welcome-page:connect").assertExists()
        onNodeWithTag("welcome-next").performClick()
        onNodeWithTag("welcome-page:done").assertExists()
        onNodeWithTag("welcome-next").performClick()
        waitForIdle()
        assertFalse(Welcome.showing)
        assertTrue(onAllNodesWithTag("welcome").fetchSemanticsNodes().isEmpty())
        assertTrue(prefs.getBoolean(Welcome.DONE, false))
        assertEquals("glass", prefs.getString(Welcome.STYLE_KEY, null))
    }

    @Test fun keyboardTurnsPagesAndEscapeSkips() = runComposeUiTest {
        Welcome.show(Welcome.Plan.FULL)
        val player = RecordingPlayer().playing()
        setContent { KetvoiceShell(player, Fixtures.library(), FixtureCatalog, dark = true) }
        val shell = onNodeWithTag("shell")
        shell.performKeyInput { pressKey(Key.DirectionRight) }
        assertEquals(Welcome.Step.ACCOUNT, Welcome.step)
        shell.performKeyInput { pressKey(Key.Enter) }
        assertEquals(Welcome.Step.STYLE, Welcome.step)
        shell.performKeyInput { pressKey(Key.Two) }
        assertEquals(PlayerStyle.GLASS, PlayerStylePrefs.style.value)
        shell.performKeyInput { pressKey(Key.DirectionLeft) }
        assertEquals(Welcome.Step.ACCOUNT, Welcome.step)
        // The window's own shortcuts wait: Space does not play while the screens show.
        val calls = player.calls.size
        shell.performKeyInput { pressKey(Key.Spacebar) }
        assertEquals(calls, player.calls.size)
        shell.performKeyInput { pressKey(Key.Escape) }
        waitForIdle()
        assertFalse(Welcome.showing)
        assertTrue(prefs.getBoolean(Welcome.DONE, false))
    }

    @Test fun anUpdateAsksOnlyForThePlayer() = runComposeUiTest {
        Welcome.show(Welcome.Plan.STYLE_ONLY)
        setContent { KetvoiceShell(RecordingPlayer(), Fixtures.library(), FixtureCatalog, dark = false) }
        onNodeWithTag("welcome-page:style").assertExists()
        assertTrue(onAllNodesWithTag("welcome-dots").fetchSemanticsNodes().isEmpty())
        assertTrue(onAllNodesWithTag("welcome-skip").fetchSemanticsNodes().isEmpty())
        onNodeWithTag("style:island").performClick()
        onNodeWithTag("welcome-next").performClick()
        waitForIdle()
        assertFalse(Welcome.showing)
        assertEquals("island", prefs.getString(Welcome.STYLE_KEY, null))
    }

    @Test fun replayFromSettingsAndOpenConnections() = runComposeUiTest {
        val nav = Navigator(Route.Settings)
        setContent { KetvoiceShell(RecordingPlayer(), Fixtures.library(), FixtureCatalog, dark = true, navigator = remember { nav }) }
        onNodeWithTag("page:settings").performScrollToNode(hasTestTag("welcome-replay"))
        onNodeWithTag("welcome-replay").performClick()
        onNodeWithTag("welcome-page:hello").assertExists()
        repeat(5) { onNodeWithTag("welcome-next").performClick() }
        onNodeWithTag("welcome-page:connect").assertExists()
        onNodeWithTag("welcome-open-connections").performClick()
        waitForIdle()
        assertFalse(Welcome.showing)
        assertEquals(Route.Extra(ConnectUi.PAGE), nav.current)
        assertNull(Welcome.openAfter)
    }
}
