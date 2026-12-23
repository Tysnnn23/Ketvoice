package com.ketvoice.app.glass

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RuntimeShader
import android.graphics.Shader
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.util.ReflectionHelpers
import java.io.File

/**
 * Compiles the real Liquid 27 AGSL with host Skia and evaluates it in software over
 * a fixture backdrop. This proves the shader compiles and behaves as designed; it is
 * not a device GPU result (RenderEffect compositing and blur are not run on host).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class Liquid27RenderHostTest {
    private val w = 600
    private val h = 220
    private val panelW = 520f
    private val panelH = 120f
    private val left = 40f
    private val top = 50f

    private fun backdrop(): Bitmap {
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        c.drawPaint(Paint().apply { shader = LinearGradient(0f, 0f, w.toFloat(), 0f,
            intArrayOf(Color.rgb(255, 64, 90), Color.rgb(255, 200, 40), Color.rgb(40, 140, 255)), null, Shader.TileMode.CLAMP) })
        val stripe = Paint().apply { color = Color.BLACK }
        for (x in 0 until w step 36) c.drawRect(x.toFloat(), 0f, x + 10f, h.toFloat(), stripe)
        return b
    }

    private fun render(name: String, dark: Boolean, frost: Float, press: Float = 0f, radius: Float = 9999f, source: Bitmap = backdrop(),
                       spec: RefractionSpec = RefractionSpec.forPath(GlassMaterialPath.Refractive)): Bitmap {
        val out = source.copy(Bitmap.Config.ARGB_8888, true)
        val canvas = Canvas(out)
        ReflectionHelpers.setField(canvas, "mAllowHwFeaturesInSwMode", true)
        val shader = RuntimeShader(LIQUID27_AGSL)
        // content.eval(p) must return the backdrop pixel under the panel's local point p.
        val content = BitmapShader(source, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
            setLocalMatrix(android.graphics.Matrix().apply { setTranslate(-left, -top) })
        }
        shader.setInputShader("content", content)
        val params = GlassParams.pill(dark = dark)
        val (lx, ly) = GlassLight.direction()
        applyLiquid27Uniforms(shader, panelW, panelH, 0f, 2f, params, glassCornerRadiiOf(radius), frost,
            Liquid27Light(lx, ly, panelW * .3f, panelH * .5f, press), spec = spec)
        canvas.save()
        canvas.translate(left, top)
        canvas.drawRect(0f, 0f, panelW, panelH, Paint().apply { this.shader = shader })
        canvas.restore()
        val dir = File("build/host-ui-preview/liquid27").apply { mkdirs() }
        File(dir, "$name.png").outputStream().use { out.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return out
    }

    private fun luma(c: Int) = .2126f * Color.red(c) + .7152f * Color.green(c) + .0722f * Color.blue(c)

    @Test fun shaderCompilesForBothThemesAndEveryFrost() {
        for (dark in listOf(false, true)) for (frost in listOf(0f, .5f, 1f)) {
            render("capsule-${if (dark) "dark" else "light"}-${(frost * 100).toInt()}", dark, frost)
        }
        render("card-light-50", dark = false, frost = .5f, radius = 28f)
        render("capsule-light-50-pressed", dark = false, frost = .5f, press = 1f)
    }

    @Test fun outsideTheCapsuleTheBackdropIsUntouched() {
        val source = backdrop()
        val out = render("outside", dark = false, frost = .5f)
        // Corner of the panel's bounding box lies outside a capsule.
        val x = (left + 3).toInt(); val y = (top + 3).toInt()
        assertEquals(source.getPixel(x, y), out.getPixel(x, y))
    }

    @Test fun clearTransmitsTheBackdropAndTintedFrostsIt() {
        val source = backdrop()
        // A black stripe crossing the centre of the panel.
        val x = (left + panelW / 2).toInt().let { it - it % 36 + 4 }
        val y = (top + panelH / 2).toInt()
        assertTrue(luma(source.getPixel(x, y)) < 10f)
        val clear = luma(render("probe-clear", dark = false, frost = 0f).getPixel(x, y))
        val tinted = luma(render("probe-tinted", dark = false, frost = 1f).getPixel(x, y))
        assertTrue("Clear glass lifts dark content for legibility but stays see-through ($clear)", clear < 235f)
        assertTrue("Tinted glass is milkier than clear ($clear → $tinted)", tinted > clear)
    }

    @Test fun darkMaterialStaysDarkOverABrightBackdrop() {
        val x = (left + panelW * .62f).toInt().let { it - it % 36 + 20 }
        val y = (top + panelH / 2).toInt()
        val dark = luma(render("probe-dark", dark = true, frost = .5f).getPixel(x, y))
        assertTrue("Dark glass keeps light labels readable ($dark)", dark < 120f)
    }

    @Test fun pressAddsLightUnderTheFinger() {
        val x = (left + panelW * .3f).toInt().let { it - it % 36 + 20 }
        val y = (top + panelH / 2).toInt()
        val idle = luma(render("probe-idle", dark = true, frost = .5f).getPixel(x, y))
        val pressed = luma(render("probe-pressed", dark = true, frost = .5f, press = 1f).getPixel(x, y))
        assertTrue("Touch glow brightens the glass ($idle → $pressed)", pressed > idle)
    }

    private fun page(draw: (Canvas) -> Unit): Bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { draw(Canvas(it)) }
    private val midY get() = (top + panelH / 2).toInt()

    /** iOS 27: on plain white the glass is told by its edge, darker on the sides than at the top, not by a shadow. */
    @Test fun onWhiteTheContourIsDarkerThanThePageMostOfAllOnTheSides() {
        val out = render("white", dark = false, frost = 0f, source = page { it.drawColor(Color.WHITE) })
        fun darkest(points: List<Pair<Int, Int>>) = points.minOf { (x, y) -> luma(out.getPixel(x, y)) }
        val side = darkest((0..4).map { (left + it).toInt() to midY })
        val above = darkest((0..4).map { (left + panelW / 2).toInt() to (top + it).toInt() })
        val body = luma(out.getPixel((left + panelW / 2).toInt(), midY))
        assertTrue("side $side", side in 180f..220f); assertTrue("top $above", above in 220f..245f); assertTrue("body $body", body > 244f)
        // The crisp light right inside the top contour.
        assertTrue((3..5).maxOf { luma(out.getPixel((left + panelW / 2).toInt(), (top + it).toInt())) } > 250f)
    }

    /** iOS 27: the dark glass is lighter than a near-black page. */
    @Test fun darkGlassIsLighterThanADarkPage() {
        val out = render("near-black", dark = true, frost = 0f, source = page { it.drawColor(Color.rgb(27, 29, 34)) })
        val body = luma(out.getPixel((left + panelW / 2).toInt(), midY))
        assertTrue("$body, iOS 27 shows about 59", body in 48f..64f)
    }

    /** The rim looks inward: near the end of the capsule one sees again what lies further inside. */
    @Test fun theRimBendsTheLightInward() {
        val out = render("inward", dark = true, frost = 0f, spec = RefractionSpec(1f, 1f, 0f), source = page { c ->
            c.drawColor(Color.BLACK)
            // A white band from 20 to 60 px inside the left end of the capsule, nothing at the rim itself.
            c.drawRect(left + 20f, 0f, left + 60f, h.toFloat(), Paint().apply { color = Color.WHITE })
        })
        val rim = luma(out.getPixel((left + 3f).toInt(), midY)); val middle = luma(out.getPixel((left + panelW / 2).toInt(), midY))
        assertTrue("the white band is seen at the rim ($rim against $middle)", rim > middle + 40f)
    }

    /** Text and covers melt, a calm page stays as it is. */
    @Test fun onlyBusyContentIsDiffused() {
        fun lines() = page { c ->
            c.drawColor(Color.WHITE)
            // Bars of 11 px: no whole number of them fits the samples' reach, which would land each time on the same ink.
            for (x in 0 until w step 22) c.drawRect(x.toFloat(), 0f, x + 11f, h.toFloat(), Paint().apply { color = Color.BLACK })
        }
        fun calm() = page { c -> c.drawPaint(Paint().apply { shader = LinearGradient(0f, 0f, w.toFloat(), 0f, Color.rgb(90, 90, 90), Color.rgb(200, 200, 200), Shader.TileMode.CLAMP) }) }
        fun spread(b: Bitmap): Float { val v = (0 until 64).map { luma(b.getPixel((left + panelW / 2).toInt() + it, midY)) }; return v.max() - v.min() }
        val still = RefractionSpec(1f, 1f, 0f)
        val sharp = spread(render("busy-plain", false, 0f, source = lines(), spec = still)); val melted = spread(render("busy", false, 0f, source = lines()))
        assertTrue("lines $sharp → $melted", melted < sharp * .65f)
        val before = render("calm-plain", false, 0f, source = calm(), spec = still); val after = render("calm", false, 0f, source = calm())
        for (x in listOf(.3f, .5f, .7f)) { val px = (left + panelW * x).toInt(); assertEquals(luma(before.getPixel(px, midY)), luma(after.getPixel(px, midY)), 2f) }
    }

    /** Whatever lies behind, a label in full ink reads at 4.5:1 on the regular and on the frosted glass, light and dark. */
    @Test fun labelsReadOnTheGlassWhateverLiesBehind() {
        val levels = listOf(0, 128, 255)
        val colours = levels.flatMap { r -> levels.flatMap { g -> levels.map { b -> Color.rgb(r, g, b) } } }
        fun place(i: Int) = (left + 30f + (i % 9) * 51f) to (top + 26f + (i / 9) * 23f)
        val patches = page { c ->
            colours.forEachIndexed { i, colour -> val (x, y) = place(i); c.drawRect(x, y, x + 51f, y + 23f, Paint().apply { color = colour }) }
        }
        for (dark in listOf(false, true)) for (frost in listOf(0f, 1f)) {
            val out = render("ink-${if (dark) "dark" else "light"}-${frost.toInt()}", dark, frost, source = patches, spec = RefractionSpec(0f, 0f, 0f))
            val ink = if (dark) androidx.compose.ui.graphics.Color.White else androidx.compose.ui.graphics.Color.Black
            colours.forEachIndexed { i, colour ->
                val (x, y) = place(i)
                val ratio = com.ketvoice.app.theme.Contrast.contrastRatio(ink, androidx.compose.ui.graphics.Color(out.getPixel(x.toInt() + 25, y.toInt() + 11)))
                assertTrue("dark $dark frost $frost over ${Integer.toHexString(colour)}: $ratio", ratio >= 4.5f)
            }
        }
    }
}
