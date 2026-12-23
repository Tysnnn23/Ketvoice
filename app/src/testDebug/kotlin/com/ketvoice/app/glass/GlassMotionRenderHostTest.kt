package com.ketvoice.app.glass

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.activity.ComponentActivity
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import com.ketvoice.app.data.AppSettings
import com.ketvoice.app.data.Track
import com.ketvoice.app.player.Player
import com.ketvoice.app.player.PlayerUiState
import com.ketvoice.app.theme.KetvoiceTheme
import com.ketvoice.app.theme.LocalTheme
import com.ketvoice.app.ui.AppUi
import com.ketvoice.app.ui.chrome.FloatingChrome
import com.ketvoice.app.ui.common.GlassBackButton
import com.ketvoice.app.ui.common.GlassSlider
import com.ketvoice.app.ui.common.LiquidGlassSwitch
import com.ketvoice.app.ui.common.ScrollEdgeTitle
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

/**
 * The glass in motion, frame by frame through the host's hardware pipeline: the chrome folding (its capsules melting
 * into one another), the selection lifted under a finger, a held slider and switch, a pulled button, the bar at the top
 * of a scrolled page; and what one frame of the chrome costs. Pictures in `build/host-ui-preview/glass-motion/`.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w400dp-h700dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class GlassMotionRenderHostTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private var collapsed by mutableStateOf(false)
    private var glassShown by mutableStateOf(true)

    @Before fun setup() {
        System.setProperty("robolectric.pixelCopyRenderMode", "hardware")
        java.util.Locale.setDefault(java.util.Locale.FRANCE)
        AppSettings.languageChosen.value = true
        AppSettings.language.value = com.ketvoice.app.data.AppLanguage.FRENCH.label
        AppSettings.liquidGlass.value = true
        AppSettings.reduceAnimations.value = false
        AppSettings.glassIntensity.value = GlassClarity.DEFAULT
        AppUi.selectTab(AppUi.HOME)
        @Suppress("UNCHECKED_CAST")
        (Player.state as MutableStateFlow<PlayerUiState>).value = PlayerUiState(
            queue = listOf(Track("qa:glass", "Titre en cours", "Artiste QA", "Album QA")), index = 0)
    }

    @After fun reset() {
        System.clearProperty("robolectric.pixelCopyRenderMode")
        AppUi.closeOverlays(); AppUi.selectTab(AppUi.HOME)
        @Suppress("UNCHECKED_CAST")
        (Player.state as MutableStateFlow<PlayerUiState>).value = PlayerUiState()
    }

    private fun picture(name: String): Bitmap? = System.getenv("KETVOICE_GLASS_BG")?.let { File(it, "$name.png") }?.takeIf { it.exists() }
        ?.let { BitmapFactory.decodeFile(it.path) }

    private fun page(dark: Boolean, picture: String, over: @androidx.compose.runtime.Composable BoxScope.() -> Unit) {
        val image = picture(picture)
        compose.setContent { KetvoiceTheme(useDark = dark) {
            val ground = LocalTheme.current.background
            val backdrop = rememberGlassBackdrop(ground)
            Box(Modifier.fillMaxSize()) {
                BackdropCapture(backdrop, Modifier.fillMaxSize()) {
                    if (image != null) Image(image.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
                    else Column(Modifier.fillMaxSize()) { repeat(12) { r -> Row(Modifier.fillMaxWidth().height(64.dp)) { repeat(6) { c ->
                        Box(Modifier.weight(1f).fillMaxHeight().padding(3.dp).background(Brush.linearGradient(
                            listOf(Color.hsv((r * 67 + c * 41) % 360f, .8f, .95f), Color.hsv((r * 23 + c * 97) % 360f, .9f, .25f))))) } } } }
                    if (picture == "top") ScrollEdgeTitle("Bibliothèque", { 1f }, Modifier.align(Alignment.TopCenter), textTop = 8.dp)
                }
                CompositionLocalProvider(LocalBackdropLayer provides backdrop) { if (glassShown) over() }
            }
        } }
    }

    private fun photograph(name: String?): Bitmap {
        val view = compose.activity.window.decorView
        val out = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        var result = -1
        android.view.PixelCopy.request(compose.activity.window, out, { result = it }, android.os.Handler(android.os.Looper.getMainLooper()))
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        assertTrue("PixelCopy $result", result == android.view.PixelCopy.SUCCESS)
        if (name != null) File("build/host-ui-preview/glass-motion/$name.png").also { it.parentFile?.mkdirs() }
            .outputStream().use { out.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return out
    }

    @Test fun theChromeMeltsAsItFolds() {
        for (dark in listOf(false)) page(dark, "covers-light") { Box(Modifier.align(Alignment.BottomCenter)) { FloatingChrome(collapsed, {}) } }
        compose.mainClock.advanceTimeBy(2000)
        compose.mainClock.autoAdvance = false
        collapsed = true
        repeat(6) { compose.mainClock.advanceTimeBy(64); compose.waitForIdle(); photograph("fold-$it") }
    }

    @Test fun theHeldSelectionIsALens() {
        page(true, "covers-dark") { Box(Modifier.align(Alignment.BottomCenter)) { FloatingChrome(false, {}) } }
        compose.mainClock.advanceTimeBy(2000)
        val tab = compose.onNodeWithContentDescription("Accueil")
        val rest = photograph(null)
        val barTop = tab.fetchSemanticsNode().boundsInRoot.top
        // A held selection never rests: the frames are asked for one by one.
        compose.mainClock.autoAdvance = false
        tab.performTouchInput { down(center); moveBy(Offset(60f, 0f)); moveBy(Offset(120f, 0f)); moveBy(Offset(60f, 0f)) }
        repeat(30) { compose.mainClock.advanceTimeBy(16) }
        val held = photograph("held-tab-dark")
        // The lens rises a little past the bar: there, just over the bar's top edge, it must be drawn over the page.
        val y = (barTop - 3f).toInt()
        assertTrue("the lifted selection draws its glass", (0 until held.width).count { x ->
            val a = rest.getPixel(x, y); val b = held.getPixel(x, y)
            kotlin.math.abs(android.graphics.Color.green(a) - android.graphics.Color.green(b)) > 12 } > 60)
        compose.onNodeWithTag("tab-pill-lens", useUnmergedTree = true).assertExists()
        tab.performTouchInput { cancel() }
        repeat(4) { compose.mainClock.advanceTimeBy(16) }
        photograph("held-tab-sinking")
    }

    @Test fun theHeldSelectionInLight() {
        page(false, "covers-light") { Box(Modifier.align(Alignment.BottomCenter)) { FloatingChrome(false, {}) } }
        compose.mainClock.advanceTimeBy(2000)
        val tab = compose.onNodeWithContentDescription("Accueil")
        compose.mainClock.autoAdvance = false
        tab.performTouchInput { down(center); moveBy(Offset(60f, 0f)); moveBy(Offset(200f, 0f)); moveBy(Offset(50f, 0f)) }
        repeat(30) { compose.mainClock.advanceTimeBy(16) }
        photograph("held-tab-light")
        tab.performTouchInput { cancel() }
    }

    @Test fun heldControlsAndAPulledButton() {
        page(false, "covers-light") {
            Column(Modifier.padding(16.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(30.dp)) { Box(Modifier.testTag("pulled")) { GlassBackButton {} }; GlassBackButton {} }
                Spacer(Modifier.height(20.dp))
                Column(Modifier.background(LocalTheme.current.card).padding(12.dp)) {
                    GlassSlider(.45f, {}, Modifier.fillMaxWidth().testTag("held-slider"))
                    GlassSlider(.45f, {}, Modifier.fillMaxWidth())
                    Row { LiquidGlassSwitch(true, {}); Spacer(Modifier.width(20.dp)); LiquidGlassSwitch(false, {}); Spacer(Modifier.width(20.dp))
                        LiquidGlassSwitch(true, {}, Modifier.testTag("held-switch")) }
                }
            }
        }
        compose.mainClock.advanceTimeBy(2000)
        compose.onNodeWithTag("held-slider").performTouchInput { down(center.copy(x = width * .45f)) }
        compose.mainClock.advanceTimeBy(600)
        photograph("held-slider")
        compose.onNodeWithTag("held-slider").performTouchInput { up() }
        compose.onNodeWithTag("held-switch").performTouchInput { down(center) }
        compose.mainClock.advanceTimeBy(600)
        photograph("held-switch")
        compose.onNodeWithTag("held-switch").performTouchInput { cancel() }
        compose.onNodeWithTag("pulled").performTouchInput { down(center); moveBy(Offset(90f, 30f)) }
        compose.mainClock.advanceTimeBy(600)
        photograph("pulled")
        compose.onNodeWithTag("pulled").performTouchInput { cancel() }
    }

    /** One frame of the resting chrome over covers, against the same page without it (host processor, not a phone). */
    @Test fun whatAFrameOfTheChromeCosts() {
        page(false, "covers-light") { Box(Modifier.align(Alignment.BottomCenter)) { FloatingChrome(false, {}) } }
        compose.mainClock.advanceTimeBy(2500)
        fun median(): Double { repeat(4) { photograph(null) }; return List(15) { val t = System.nanoTime(); photograph(null); (System.nanoTime() - t) / 1e6 }.sorted()[7] }
        val with = median(); glassShown = false; compose.waitForIdle(); val without = median()
        File("build/host-ui-preview/glass-motion/cost.txt").also { it.parentFile?.mkdirs() }
            .writeText("frame with chrome %.1f ms, page alone %.1f ms, chrome %.1f ms\n".format(with, without, with - without))
        assertTrue(with > 0)
    }
}
