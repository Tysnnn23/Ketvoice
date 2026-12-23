package com.ketvoice.app.glass

import android.hardware.SensorManager
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class Liquid27Test {
    @Test fun styleRangeIncludesLiquid27() {
        assertEquals(3, GlassStyles.LIQUID_27)
        assertEquals(GlassStyles.LIQUID_27, GlassStyles.MAX)
    }

    @Test fun blurGoesFromNearlyClearToFrostedAndStaysBounded() {
        for (role in GlassRole.values()) {
            val clear = liquid27BlurPx(0f, role, 3f)
            val middle = liquid27BlurPx(GlassClarity.DEFAULT, role, 3f)
            val tinted = liquid27BlurPx(1f, role, 3f)
            assertTrue(clear < middle && middle < tinted)
            assertEquals("Garbage is the default", middle, liquid27BlurPx(Float.NaN, role, 3f), 0f)
            assertEquals(tinted, liquid27BlurPx(7f, role, 3f), 0f)
            // The same glass on every screen: the blur follows the density.
            assertEquals(SoftBlur.sigma(liquid27BlurPx(.5f, role, 1f)) * 3f, SoftBlur.sigma(middle), 1e-3f)
        }
        // Clear controls are not frosted: under a dp and a half of sigma.
        assertTrue(Glass27.sigmaDp(0f, GlassRole.Control) <= 1.5f)
        // A sheet always diffuses more than a control, and a glass held as a lens not at all.
        for (i in 0..10) assertTrue(Glass27.sigmaDp(i / 10f, GlassRole.Sheet) > Glass27.sigmaDp(i / 10f, GlassRole.Control) + 4f)
        assertEquals(0f, Ket27Glass.regular(GlassParams.circle().copy(lens = 1f), .5f, 3f).blurPx, 0f)
    }

    @Test fun tiltLightIsBoundedAndRestsWithoutSignal() {
        assertEquals(GlassLight.REST_DEGREES, GlassLight.degrees(0f), 0f)
        assertEquals(GlassLight.REST_DEGREES, GlassLight.degrees(Float.NaN), 0f)
        val left = GlassLight.degrees(-3f); val right = GlassLight.degrees(3f)
        assertTrue(left < GlassLight.REST_DEGREES && right > GlassLight.REST_DEGREES)
        assertTrue(right - left <= 64.01f)
        val (x, y) = GlassLight.direction(GlassLight.REST_DEGREES)
        assertEquals(1f, x * x + y * y, 1e-4f)
        assertEquals("The light of iOS 27 is straight above", 0f, x, 1e-4f); assertEquals(-1f, y, 1e-4f)
        assertEquals(1f, GlassLight.glint(0f), 0f)
        assertTrue(GlassLight.glint(1f) > 1f && GlassLight.glint(-1f) < 1f && GlassLight.glint(9f) <= 1f + GlassLight.GLINT_RANGE)
        // One packed state holds both axes exactly.
        val packed = GlassLight.pack(-.25f, .75f)
        assertEquals(-.25f, GlassLight.tiltX(packed), 0f); assertEquals(.75f, GlassLight.tiltY(packed), 0f)
    }

    @Test fun tiltFilterFollowsMovementSmoothlyAndIgnoresJitter() {
        val filter = GlassTiltFilter()
        // Held upright and still: the first reading is the reference, nothing to draw.
        assertNull(filter.update(0f, .8f, .6f, 0f))
        repeat(20) { assertNull("A still phone never redraws glass", filter.update(0f, .8f, .6f, .02f)) }
        // Sub-threshold jitter is ignored.
        assertNull(filter.update(.0005f, .8f, .6f, .02f))
        // Right edge down: the up vector leans to −x; the light swings, gradually, never past 1.
        var last = 0f; var frames = 0
        repeat(15) {
            filter.update(-.30f, .76f, .58f, .02f)?.let { (x, _) -> assertTrue("Glides one way ($last → $x)", x >= last); last = x; frames++ }
        }
        assertTrue("Moves towards a full sideways tilt ($last)", last > .5f && last <= 1f)
        assertTrue("Several frames, not one jump ($frames)", frames > 3)
        // Held there, the light comes back to rest within a few seconds.
        repeat(600) { filter.update(-.30f, .76f, .58f, .02f)?.let { (x, _) -> last = x } }
        assertTrue("Recentres on how the phone is held ($last)", kotlin.math.abs(last) < .1f)
        // Garbage never reaches the light.
        assertNull(filter.update(Float.NaN, 1f, 0f, .02f)); assertNull(filter.update(0f, 0f, 0f, .02f))
    }

    @Test fun tiltIsOnlyWantedWhenNothingAsksForStillness() {
        assertTrue(GlassLight.tiltWanted(true, true, false, false, false))
        assertFalse("Setting off", GlassLight.tiltWanted(false, true, false, false, false))
        assertFalse("Glass off", GlassLight.tiltWanted(true, false, false, false, false))
        assertFalse("Reduced motion", GlassLight.tiltWanted(true, true, true, false, false))
        assertFalse("Performance mode", GlassLight.tiltWanted(true, true, false, true, false))
        assertFalse("Quest", GlassLight.tiltWanted(true, true, false, false, true))
    }

    @Test fun transparencyLevelsGoFromClearToTintedWithTheDefaultAsBefore() {
        val c = GlassClarity
        // The default is the regular glass, in the middle of the travel (iOS 27): no frost, no extra clearing.
        assertEquals((c.MIN + c.MAX) / 2f, c.DEFAULT, 0f)
        assertEquals(0f, c.frost(c.DEFAULT), 0f); assertEquals(0f, c.clarity(c.DEFAULT), 0f)
        assertEquals(GlassTuning.fallbackTint(0f, true), c.fallbackVeil(true, c.DEFAULT), 0f)
        assertEquals(0f, c.staticShift(c.DEFAULT), 0f)
        assertEquals(1f, c.clarity(c.MIN), 0f); assertEquals(1f, c.frost(c.MAX), 0f); assertEquals(1f, c.opacity(c.MAX), 0f)
        for (i in 0 until 20) {
            val l = i / 20f; val n = (i + 1) / 20f
            assertTrue("frost rises", c.frost(n) >= c.frost(l))
            assertTrue("clarity falls", c.clarity(n) <= c.clarity(l))
            assertTrue("blur rises", liquid27BlurPx(n, GlassRole.Control, 3f) >= liquid27BlurPx(l, GlassRole.Control, 3f))
            assertTrue("fallback veil rises", c.fallbackVeil(false, n) >= c.fallbackVeil(false, l))
            assertTrue("static glass thickens", c.staticShift(n) >= c.staticShift(l))
            assertTrue(Ket27Glass.surface(n) >= Ket27Glass.surface(l))
        }
        assertEquals(c.MIN, c.sanitize(-4f)); assertEquals(c.MAX, c.sanitize(99f)); assertEquals(c.DEFAULT, c.sanitize(Float.NaN))
        // The continuous tint of 5.x lands between the default and fully frosted; untouched stays the default.
        assertEquals(c.DEFAULT, c.fromLegacyTint(0f), 0f); assertEquals(c.FROSTED, c.fromLegacyTint(1f), 1e-4f)
        assertEquals(c.DEFAULT, c.fromLegacyTint(Float.NaN), 0f)
    }

    /** Upgrading: the old default, found on every phone that saved its settings, becomes the new one; a choice stays. */
    @Test fun aStoredIntensityKeepsAChoiceAndMovesTheOldDefault() {
        val c = GlassClarity
        assertEquals(c.DEFAULT, c.fromStored(.2f), 0f)
        for (chosen in listOf(0f, .1f, .19f, .21f, .35f, .6f, .9f, 1f)) assertEquals(chosen, c.fromStored(chosen), 0f)
        // Choosing exactly the old default now is a choice too.
        assertEquals(.2f, c.fromStored(c.toStored(.2f)), 2e-4f)
        assertEquals(c.DEFAULT, c.fromStored(Float.NaN), 0f)
        assertEquals("the middle holds the thumb", c.DEFAULT, c.settle(.508f), 0f); assertEquals(.47f, c.settle(.47f), 0f)
    }

    @Test fun theToneOfTheGlassIsThatOfIos27() {
        // The dark glass is lighter than the page it floats on, the light glass lifts black to a mid grey and keeps white.
        val dark = Glass27.tone(true, 0f, 0f); val light = Glass27.tone(false, 0f, 0f)
        assertTrue(dark.of(.11f) in .2f..(.24f)); assertEquals(.12f, dark.of(0f), .01f)
        assertTrue(light.of(0f) in .5f..(.65f)); assertEquals(1f, light.of(1f), 1e-4f)
        // Clearer glass lets more of a dark page through, tinted glass less.
        assertTrue(Glass27.tone(false, 0f, 1f).lift < light.lift && light.lift < Glass27.tone(false, 1f, 0f).lift)
        // The rim's fringe stays a fringe, never a rainbow.
        assertTrue(Glass27.DISPERSION <= .03f)
    }

    @Test fun aPulledGlassLeansStretchesAndStaysNearItsPlace() {
        assertEquals(GlassPull.REST, GlassPull.shape(0f, 0f, 44f, 44f))
        assertEquals(GlassPull.REST, GlassPull.shape(Float.NaN, 0f, 44f, 44f))
        val right = GlassPull.shape(30f, 0f, 44f, 44f)
        assertTrue(right.dx > 0f && right.dy == 0f && right.scaleX > 1f && right.scaleY < 1f)
        val far = GlassPull.shape(0f, -4000f, 44f, 44f)
        assertTrue(far.dy < 0f && far.dy >= -44f * GlassPull.LEAN - .01f && far.scaleY <= 1f + GlassPull.STRETCH + 1e-4f && far.scaleX < 1f)
    }

    /** A misspelt uniform makes setFloatUniform throw and silently drops to the fallback. */
    @Test fun everyUniformSetFromKotlinIsDeclaredInItsShader() {
        val source = File("src/main/kotlin/com/ketvoice/app/glass/Liquid27Shader.kt").readText()
        val set = Regex("setFloatUniform\\(\"(\\w+)\"").findAll(source).map { it.groupValues[1] }.toSet()
        val declared = Regex("uniform\\s+\\w+\\s+(\\w+);").findAll(LIQUID27_AGSL).map { it.groupValues[1] }.toSet()
        assertTrue(set.isNotEmpty())
        assertEquals(declared - "content", set)
    }

    /** The selected tab reads at 4.5:1 on its wash at the hardest it gets, whatever the accent, light and dark. */
    @Test fun theSelectedTabsInkReadsOnItsWash() {
        val accents = listOf(0xFFFF2D55, 0xFF007AFF, 0xFFFFCC00, 0xFF34C759, 0xFFFFFFFF, 0xFF000000, 0xFFAF52DE)
        for (accent in accents) for (dark in listOf(false, true)) {
            val ink = com.ketvoice.app.ui.chrome.TabPill.ink(androidx.compose.ui.graphics.Color(accent), dark)
            val ground = androidx.compose.ui.graphics.Color(if (dark) 0xFF2B2B2D else 0xFFD4D4D4)
            assertTrue("$accent dark $dark", com.ketvoice.app.theme.CoverLegibility.contrast(ink, ground) >= 4.5f)
        }
    }

    /** A held lens never folds what lies beneath: its reach stays under half its band, whatever the control. */
    @Test fun aHeldLensNeverFolds() {
        for (edge in listOf(20f, 72f, 102f, 200f)) for (density in listOf(1f, 3f)) {
            val lens = ControlLens.held(edge, density)
            assertTrue(lens.heightPx > 0f && lens.heightPx <= edge * .4f + 1e-3f)
            assertTrue(lens.amountPx < lens.heightPx / 2f)
        }
    }
}
