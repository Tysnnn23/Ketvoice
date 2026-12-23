package com.ketvoice.app.glass

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.ketvoice.app.data.*
import com.ketvoice.app.player.Player
import com.ketvoice.app.player.PlayerUiState
import com.ketvoice.app.theme.KetvoiceTheme
import com.ketvoice.app.theme.LocalTheme
import com.ketvoice.app.ui.AppRoot
import com.ketvoice.app.ui.AppUi
import com.ketvoice.app.ui.chrome.FloatingChrome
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
 * The app's own screens with their glass, whole, through the host's hardware pipeline (blur and shaders for real): Home
 * and Library scrolled under their bar, an album, an artist, settings, a menu, a sheet, the player. Pictures in
 * `build/host-ui-preview/glass-screens/`; KETVOICE_GLASS_BG may name a folder whose covers-light.png is cut into covers.
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w400dp-h860dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class GlassScreensRenderHostTest(private val dark: Boolean) {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    companion object {
        @JvmStatic @ParameterizedRobolectricTestRunner.Parameters(name = "dark={0}")
        fun looks(): List<Array<Any>> = listOf(arrayOf<Any>(false), arrayOf<Any>(true))
    }

    private val names = listOf("Night Drive", "Roast", "Feline", "Lift Off", "Cells", "Iris", "Deep Field", "Spectrum")
    private val artist = MusicArtist("UCqaNovaLune", "Nova Lune", "fixture:cover:5")
    private val tracks = (0 until 24).map { Track("qa:g:$it", names[it % 8], listOf("Nova Lune", "Iris Vale", "Les Phares")[it % 3], names[(it * 3) % 8],
        durationMs = 171_000L + it * 9_000L, coverUrl = "fixture:cover:${it % 8}", artistId = artist.id, albumId = "MPREqa${it % 6}") }

    @Suppress("UNCHECKED_CAST")
    @Before fun setup() {
        System.setProperty("robolectric.pixelCopyRenderMode", "hardware")
        java.util.Locale.setDefault(java.util.Locale.FRANCE)
        AppSettings.languageChosen.value = true
        AppSettings.language.value = AppLanguage.FRENCH.label
        AppSettings.reduceAnimations.value = false
        AppSettings.glassIntensity.value = GlassClarity.DEFAULT
        AppSettings.themeMode.value = if (dark) 2 else 1
        AppSettings.artistPhotos.value = false
        FirstRun.pending.value = false
        (ListeningHistory.tracks as MutableStateFlow<List<Track>>).value = tracks
        (Player.state as MutableStateFlow<PlayerUiState>).value = PlayerUiState(queue = tracks, index = 0, durationMs = 171_000L)
        val sheet = System.getenv("KETVOICE_GLASS_BG")?.let { File(it, "covers-light.png") }?.takeIf { it.exists() }?.let { BitmapFactory.decodeFile(it.path) }
        val resources = compose.activity.resources
        coil.Coil.setImageLoader(coil.ImageLoader.Builder(compose.activity).components {
            add(coil.intercept.Interceptor { chain ->
                val i = chain.request.data.toString().substringAfterLast(':').toIntOrNull() ?: 0
                val picture = sheet?.let { Bitmap.createBitmap(it, 48 + (i % 3) * 377, 30 + (i / 3) * 370, 350, 350) }
                    ?: Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888).apply { eraseColor(android.graphics.Color.HSVToColor(floatArrayOf(i * 47f % 360f, .8f, .8f))) }
                coil.request.SuccessResult(android.graphics.drawable.BitmapDrawable(resources, picture), chain.request, coil.decode.DataSource.MEMORY)
            })
        }.build())
    }

    @Suppress("UNCHECKED_CAST")
    @After fun reset() {
        System.clearProperty("robolectric.pixelCopyRenderMode")
        AppSettings.themeMode.value = 0; AppSettings.artistPhotos.value = true
        AppSettings.highPerformanceMode.value = false; AppSettings.reduceDynamicBlur.value = false
        AppUi.showPlayer.value = false; AppUi.trackMenuTrack.value = null; com.ketvoice.app.ui.common.ContextMenus.request.value = null
        AppUi.closeOverlays(); AppUi.selectTab(AppUi.HOME)
        (Player.state as MutableStateFlow<PlayerUiState>).value = PlayerUiState()
        (ListeningHistory.tracks as MutableStateFlow<List<Track>>).value = emptyList()
        coil.Coil.reset()
    }

    private fun run(ms: Long) { repeat((ms / 50).toInt()) { compose.mainClock.advanceTimeBy(50); org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle() }; Thread.sleep(150)
        repeat(6) { compose.mainClock.advanceTimeBy(50); org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle() } }

    private fun photograph(name: String) {
        run(900)
        val view = compose.activity.window.decorView
        val out = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        var result = -1
        android.view.PixelCopy.request(compose.activity.window, out, { result = it }, android.os.Handler(android.os.Looper.getMainLooper()))
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        assertTrue("PixelCopy $result", result == android.view.PixelCopy.SUCCESS)
        File("build/host-ui-preview/glass-screens/$name-${if (dark) "dark" else "light"}.png").also { it.parentFile?.mkdirs() }
            .outputStream().use { out.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun root(before: () -> Unit = {}) {
        compose.mainClock.autoAdvance = false
        before()
        compose.setContent { CompositionLocalProvider(androidx.compose.foundation.LocalOverscrollFactory provides null) { AppRoot() } }
        run(1500)
    }

    /** A slow drag up, so the page scrolls by about [dp] and the bar does not fly. */
    private fun scroll(dp: Int) {
        val by = dp * compose.density.density
        compose.onAllNodes(isRoot()).onFirst().performTouchInput {
            down(Offset(width * .5f, height * .7f)); repeat(20) { moveBy(Offset(0f, -by / 20), delayMillis = 30) }; advanceEventTime(200); up() }
        run(600)
    }

    /** A page of its own under the bar, captured as the root captures it. */
    private fun page(content: @Composable () -> Unit) {
        compose.mainClock.autoAdvance = false
        compose.setContent { KetvoiceTheme(useDark = dark) {
            val backdrop = rememberGlassBackdrop(LocalTheme.current.background)
            Box(Modifier.fillMaxSize()) {
                BackdropCapture(backdrop, Modifier.fillMaxSize()) { Box(Modifier.fillMaxSize().background(LocalTheme.current.background)); content() }
                CompositionLocalProvider(LocalBackdropLayer provides backdrop) { Box(Modifier.align(Alignment.BottomCenter)) { FloatingChrome(false, {}) } }
            }
        } }
        run(1500)
    }

    @Test fun home() { root(); photograph("home"); scroll(160); photograph("home-scrolled") }

    @Test fun library() { root { AppUi.selectTab(AppUi.LIBRARY) }; photograph("library"); scroll(220); photograph("library-scrolled") }

    @Test fun settings() {
        root { AppUi.openSettings() }; photograph("settings"); scroll(260); photograph("settings-scrolled")
    }

    @Test fun glassCard() {
        page { androidx.compose.foundation.layout.Column(Modifier.fillMaxSize()) {
            androidx.compose.foundation.layout.Spacer(Modifier.fillMaxSize(.1f)); com.ketvoice.app.ui.settings.GlassTransparencyCard() } }
        photograph("glass-card")
    }

    @Test fun menuAndSheet() {
        root()
        com.ketvoice.app.ui.common.ContextMenus.open(tracks[1], androidx.compose.ui.geometry.Rect(48f, 700f, 1150f, 900f))
        photograph("menu")
        com.ketvoice.app.ui.common.ContextMenus.request.value = null
        run(400)
        AppUi.trackMenuTrack.value = tracks[1]
        photograph("sheet")
    }

    /** The glass sidebar and the docked mini-player of a large window. */
    @Test @Config(qualifiers = "w1194dp-h834dp-xlarge-land-xhdpi")
    fun tablet() { root(); photograph("tablet") }

    @Test fun player() { root(); AppUi.showPlayer.value = true; photograph("player") }

    @Test fun album() {
        val album = tracks.take(14)
        page { com.ketvoice.app.ui.sub.AlbumPage(CatalogRequest("album", "MPREqa1", "Roast"),
            CatalogPage("Roast", "Nova Lune", "fixture:cover:1", album, "2025-03-14"), album, false, {}) }
        photograph("album"); scroll(300); photograph("album-middle"); scroll(300); photograph("album-scrolled")
    }

    @Test fun artist() {
        val albums = (0 until 6).map { Album("MPREqa$it", names[it], "Nova Lune", "Album · 202$it", "fixture:cover:$it") }
        val data = ArtistPage(artist, "Autrice-compositrice.", tracks, albums, emptyList(), "1,2 M auditeurs mensuels", 1f)
        page { com.ketvoice.app.ui.sub.ArtistPageFrame(AppUi.ArtistRequest(artist.id, artist.name), data, false, false, 0, {}, {}) }
        photograph("artist"); scroll(250); photograph("artist-middle"); scroll(300); photograph("artist-scrolled")
    }
}
