package com.ketvoice.desktop.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.dp
import com.ketvoice.app.data.AppSettings
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

/**
 * The owner's complaint about the PC player was its cost: this counts the recompose scopes Compose enters in the
 * whole window ([RecomposeCounter]) while a title plays (motion on, as on a listener's PC), during 20 position ticks
 * of the player (a quarter second each, as `Player` polls the engine) with the mini player shown, while the pointer
 * rests 1.5 s on the mini player (it springs open), and during 20 ticks of the full player without and with its
 * lyrics. The numbers go to `build/desktop-ui-preview/player-recompositions.txt`.
 *
 * Measured on the 2.0 player before Windows 2.1 (same test, same fixtures): 780 scopes for 20 ticks of the island,
 * 481 for its hover, 1 020 for 20 ticks of the full player without lyrics and 19 966 with them.
 */
@OptIn(ExperimentalTestApi::class)
class PlayerRecompositionTest {
    private val out = File("build/desktop-ui-preview").apply { mkdirs() }

    @BeforeTest fun setUp() { Fixtures.installCovers(); AppSettings.reduceAnimations.value = false }
    @AfterTest fun tearDown() { AppSettings.reduceAnimations.value = true; PlayerStylePrefs.set(PlayerStyle.ISLAND); FullPlayerLyrics.shown.value = true }

    private class Measure(val ticks: Int, val hover: Int, val full: Int, val lyrics: Int)

    private fun measure(style: PlayerStyle): Measure {
        PlayerStylePrefs.set(style)
        var result: Measure? = null
        runComposeUiTest(testTimeout = 4.minutes) {
            val player = RecordingPlayer().playing()
            val shell = ShellState()
            val counter = RecomposeCounter()
            mainClock.autoAdvance = false
            assertTrue(counter.attach(), "no running recomposer to observe")
            setContent {
                CompositionLocalProvider(LocalLyricsFeed provides remember { FixedLyricsFeed() }) {
                    Box(Modifier.size(1280.dp, 800.dp)) {
                        KetvoiceShell(player, Fixtures.library(), FixtureCatalog, dark = true, navigator = remember { Navigator(Route.Albums) }, shell = shell)
                    }
                }
            }
            settle()
            val ticks = ticks(counter, player)
            counter.reset()
            onNodeWithTag("bar").performMouseInput { moveTo(center) }
            mainClock.advanceTimeBy(1_500)
            val hover = counter.scopes
            onNodeWithTag("bar").performMouseInput { moveTo(Offset(-400f, 400f)) }
            FullPlayerLyrics.shown.value = false
            shell.fullPlayer = true
            settle()
            val full = ticks(counter, player)
            FullPlayerLyrics.shown.value = true
            settle()
            val lyrics = ticks(counter, player)
            counter.close()
            result = Measure(ticks, hover, full, lyrics)
        }
        return result!!
    }

    private fun ComposeUiTest.settle() { repeat(25) { mainClock.advanceTimeBy(100) } }

    private fun ComposeUiTest.ticks(counter: RecomposeCounter, player: RecordingPlayer): Int {
        counter.reset()
        var position = player.state.value.positionMs
        repeat(20) { position += 250; player.tick(position); mainClock.advanceTimeBy(250) }
        return counter.scopes
    }

    @Test fun positionTicksAndHoverRecomposeLittle() {
        val island = measure(PlayerStyle.ISLAND)
        val glass = measure(PlayerStyle.GLASS)
        val report = buildString {
            appendLine("recompose scopes entered, whole window (1280 x 800, motion on, a title playing)")
            for ((name, m) in listOf("island" to island, "glass" to glass)) {
                appendLine("$name: 20 ticks mini=${m.ticks} · hover mini 1.5 s=${m.hover} · 20 ticks full=${m.full} · 20 ticks full with lyrics=${m.lyrics}")
            }
        }
        File(out, "player-recompositions.txt").writeText(report)
        println(report)
        // A tick reaches the time labels only (a few scopes each), never the players around them.
        for (m in listOf(island, glass)) {
            assertTrue(m.ticks <= 120, "mini player ticks: ${m.ticks}")
            assertTrue(m.full <= 200, "full player ticks: ${m.full}")
            assertTrue(m.hover <= 300, "hover: ${m.hover}")
            // With lyrics only a new line recomposes the list (the word fill follows the clock in the draw phase).
            assertTrue(m.lyrics <= 5_000, "full player with lyrics: ${m.lyrics}")
        }
    }
}
