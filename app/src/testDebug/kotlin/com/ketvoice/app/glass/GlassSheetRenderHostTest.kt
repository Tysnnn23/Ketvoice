package com.ketvoice.app.glass

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.activity.ComponentActivity
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ketvoice.app.data.AppSettings
import com.ketvoice.app.data.Track
import com.ketvoice.app.player.Player
import com.ketvoice.app.player.PlayerUiState
import com.ketvoice.app.theme.KetvoiceTheme
import com.ketvoice.app.theme.LocalTheme
import com.ketvoice.app.ui.AppUi
import com.ketvoice.app.ui.chrome.FloatingChrome
import com.ketvoice.app.ui.common.GlassBackButton
import com.ketvoice.app.ui.common.Text
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * The real glass surfaces (tab bar, mini-player, round buttons, a menu, a held lens) drawn whole — page capture, reduced
 * blur, shader, shadow — by the host's hardware pipeline over five kinds of page, light and dark. The pictures land in
 * `build/host-ui-preview/glass-sheet/`; KETVOICE_GLASS_BG may name a folder of page pictures (covers-light.png…).
 * Host Skia, not a phone's GPU.
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w400dp-h700dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class GlassSheetRenderHostTest(private val page: String, private val dark: Boolean) {
    private var variant by androidx.compose.runtime.mutableStateOf("")
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    companion object {
        @JvmStatic @ParameterizedRobolectricTestRunner.Parameters(name = "{0}-{1}")
        fun pages(): List<Array<Any>> = listOf("white", "black", "covers", "photo", "text").flatMap { listOf(arrayOf<Any>(it, false), arrayOf<Any>(it, true)) }
    }

    @Before fun setup() {
        System.setProperty("robolectric.pixelCopyRenderMode", "hardware")
        java.util.Locale.setDefault(java.util.Locale.FRANCE)
        AppSettings.languageChosen.value = true
        AppSettings.language.value = com.ketvoice.app.data.AppLanguage.FRENCH.label
        AppSettings.liquidGlass.value = true
        AppSettings.reduceAnimations.value = false
        AppSettings.coverTintedGlass.value = false
        AppSettings.glassIntensity.value = GlassClarity.DEFAULT
        AppUi.selectTab(AppUi.HOME)
        @Suppress("UNCHECKED_CAST")
        (Player.state as MutableStateFlow<PlayerUiState>).value = PlayerUiState(
            queue = listOf(Track("qa:glass", "Titre en cours", "Artiste QA", "Album QA")), index = 0)
    }

    @After fun reset() {
        System.clearProperty("robolectric.pixelCopyRenderMode")
        AppSettings.coverTintedGlass.value = true
        AppUi.closeOverlays()
        @Suppress("UNCHECKED_CAST")
        (Player.state as MutableStateFlow<PlayerUiState>).value = PlayerUiState()
    }

    private fun picture(): Bitmap? = System.getenv("KETVOICE_GLASS_BG")?.let { dir ->
        listOf("$page-${if (dark) "dark" else "light"}.png", "$page.png").map { File(dir, it) }.firstOrNull { it.exists() }
            ?.let { BitmapFactory.decodeFile(it.path) }
    }

    /** The window as the hardware pipeline draws it (render nodes, blur and runtime shaders included). */
    private fun photograph(): Bitmap {
        val view = compose.activity.window.decorView
        val out = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        var result = -1
        android.view.PixelCopy.request(compose.activity.window, out, { result = it }, android.os.Handler(android.os.Looper.getMainLooper()))
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        assertTrue("PixelCopy $result", result == android.view.PixelCopy.SUCCESS)
        return out
    }

    @Test fun everySurfaceOverThePage() {
        val picture = picture()
        compose.setContent { KetvoiceTheme(useDark = dark) {
            val ground = when (page) { "white" -> Color.White; "black" -> Color.Black; else -> LocalTheme.current.background }
            val backdrop = rememberGlassBackdrop(ground)
            Box(Modifier.fillMaxSize().testTag("sheet")) {
                BackdropCapture(backdrop, Modifier.fillMaxSize()) {
                    Box(Modifier.fillMaxSize().background(ground))
                    if (picture != null) Image(picture.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
                    else if (page != "white" && page != "black") Column(Modifier.fillMaxSize()) {
                        repeat(12) { r -> Row(Modifier.fillMaxWidth().height(64.dp)) { repeat(6) { c ->
                            Box(Modifier.weight(1f).fillMaxHeight().padding(3.dp).background(Brush.linearGradient(
                                listOf(Color.hsv((r * 67 + c * 41) % 360f, .8f, .95f), Color.hsv((r * 23 + c * 97) % 360f, .9f, .25f)))))
                        } } }
                    }
                }
                androidx.compose.runtime.key(variant) { CompositionLocalProvider(LocalBackdropLayer provides backdrop) {
                    Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                        GlassBackButton {}
                        GlassPanel(Modifier.size(160.dp, 44.dp), RoundedCornerShape(50), GlassParams.navigation(dark)) {
                            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                Text("Bibliothèque", color = LocalTheme.current.onBackground, fontSize = 15.sp, localize = false) }
                        }
                        GlassPanel(Modifier.size(50.dp, 34.dp), RoundedCornerShape(50), GlassParams.circle(dark = dark).copy(
                            blurPx = 0f, tintAlpha = .04f, refractionHeightDp = 9f, refractionAmountDp = 14f, opticalPressure = 1f, lens = 1f,
                            shadow = false, innerShadow = false)) {}
                    }
                    val radius = with(LocalDensity.current) { 22.dp.toPx() }
                    GlassPanel(Modifier.padding(top = 90.dp, start = 16.dp).size(250.dp, 230.dp), RoundedCornerShape(22.dp), GlassParams.sheet(radius, dark)) {
                        Column(Modifier.padding(horizontal = 18.dp, vertical = 10.dp)) {
                            listOf("Lire ensuite", "Ajouter à une playlist", "Télécharger", "Partager", "Plus").forEach {
                                Text(it, color = LocalTheme.current.onBackground, fontSize = 16.sp, localize = false, modifier = Modifier.padding(vertical = 10.dp)) }
                        }
                    }
                    Box(Modifier.align(Alignment.BottomCenter)) { FloatingChrome(false, {}) }
                } }
            }
        } }
        compose.mainClock.advanceTimeBy(2500)
        fun save(name: String) {
            compose.mainClock.advanceTimeBy(1200)
            compose.waitForIdle()
            val image = photograph()
            val file = File("build/host-ui-preview/glass-sheet/$page-${if (dark) "dark" else "light"}$name.png")
            file.parentFile?.mkdirs()
            file.outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
            assertTrue(image.width >= 1200)
        }
        // The listener's slider: its middle, its clear end, frosted, its tinted end.
        for ((name, level) in listOf("" to GlassClarity.DEFAULT, "-clear" to 0f, "-frosted" to GlassClarity.FROSTED, "-tinted" to 1f)) {
            AppSettings.glassIntensity.value = level
            save(name)
        }
        AppSettings.glassIntensity.value = GlassClarity.DEFAULT
        // The other materials: performance mode, high-contrast text, Android 12 (no runtime shader), Android 11 (SoftBlur).
        val api = GlassCompat.api
        for (name in listOf("-perf", "-contrast", "-api31", "-api30")) try {
            AppSettings.highPerformanceMode.value = name == "-perf"
            HighContrastText.on.value = name == "-contrast"
            GlassCompat.api = when (name) { "-api31" -> 31; "-api30" -> 30; else -> api }
            variant = name
            save(name)
        } finally { AppSettings.highPerformanceMode.value = false; HighContrastText.on.value = false; GlassCompat.api = api }
    }
}
