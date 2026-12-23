package com.ketvoice.app.glass

import android.graphics.RenderEffect
import android.os.Build
import com.kyant.backdrop.BackdropEffectScope
import com.kyant.backdrop.effects.effect
import com.ketvoice.app.theme.DesignTokens

/**
 * « Liquid 27 » material, matched to published pictures of iOS 27's Liquid Glass (measured on them, 2026-12):
 *
 *  - lens: a band of [Glass27.LENS_BAND_DP] along the edge bends the light INWARD, so the content near the edge is
 *    seen again, mirrored, against the rim; the flat middle shows what lies behind it in place;
 *  - diffusion follows the content: five samples of the (already blurred) backdrop around each pixel tell how much it
 *    varies there, and only where it does they are averaged — text and covers melt, a calm page stays clear;
 *  - tone: the light material lifts what is dark and keeps what is light, the dark one adds a constant light and holds
 *    bright content down; colours keep their chroma. No pixel under a label leaves the range its ink reads on;
 *  - edge: a hairline darker than the glass on the contour (strong on the sides, faint at the top and the bottom), and
 *    just inside it a crisp highlight at the top and the bottom, from a light straight above;
 *  - a touch adds a little light and pressure; held as a lens the glass clears and magnifies.
 *
 * What does not change across a surface (tone, blur, tint, edge) is worked out once on the Kotlin side
 * ([applyLiquid27Material]); the edge's normal is worked out only inside the lens band.
 */
/** Uniforms and helpers shared by the single-shape and the fused Liquid 27 passes. */
internal const val LIQUID27_COMMON = """
uniform shader content;
uniform float2 offset;
uniform float2 contentSize;
uniform float lensHeight;
uniform float lensAmount;
uniform float dispersion;
// Reach in pixels of the four samples around each pixel, and how much of their mean busy content takes.
uniform float2 diffuse;
// Luminance out = x + y * l / (1 + z * l); w scales the chroma that goes through.
uniform float4 tone;
// The most light a pixel of the dark material may give (white labels keep 4.5:1 on it); 1 for the light one.
uniform float ceiling;
// The colour a cover lends the glass (no luminance of its own).
uniform float3 hue;
// The body of sheets and opaque glass: its colour and its share over what lies behind.
uniform float4 milk;
// Darkening of the contour at the top and bottom, and on the sides; the soft shade under the top edge.
uniform float3 edge;
uniform float2 lightDir;
uniform float rimLight;
uniform float pixelScale;
uniform float3 touch;
// x 0..1: the glass is held as a lens (a slider's thumb, the selection of the tab bar): it magnifies; y: how clear it gets.
uniform float2 lensPress;
// 1 the full material, 0 the performance mode's (no diffusion samples).
uniform float quality;

// Continuous corner: a superellipse (n = 2.6) whose radius is widened so the curve
// starts earlier along the edge but never leaves the circular clip of the shape.
float sdShape(float2 p, float2 halfSize, float radius) {
    float limit = min(halfSize.x, halfSize.y);
    bool capsule = radius >= limit * 0.98;
    float r = capsule ? limit : min(radius * 1.3, limit);
    float2 q = abs(p) - (halfSize - float2(r));
    if (q.x > 0.0 && q.y > 0.0) {
        if (capsule) return length(q) - r;
        float n = 2.6;
        float2 a = q / r;
        return (pow(pow(a.x, n) + pow(a.y, n), 1.0 / n) - 1.0) * r;
    }
    return max(q.x, q.y) - r;
}

float3 sampleClamped(float2 p) {
    return float3(content.eval(clamp(p, float2(0.5), contentSize - float2(0.5))).rgb);
}

float lumaOf(float3 c) { return dot(c, float3(0.2126, 0.7152, 0.0722)); }

float dither(float2 coord) {
    return fract(sin(dot(coord, float2(12.9898, 78.233))) * 43758.5453) - 0.5;
}
"""

/** One rounded shape filling the pass: `sceneSd` is its distance, `sceneBox` its centre and half-size. */
internal const val LIQUID27_SINGLE_SCENE = """
uniform float2 size;
uniform float4 cornerRadii;

float radiusAt(float2 coord, float4 radii) {
    if (coord.x >= 0.0) {
        if (coord.y <= 0.0) return radii.y;
        else return radii.w;
    } else {
        if (coord.y <= 0.0) return radii.x;
        else return radii.z;
    }
}

float sceneSd(float2 local) {
    float2 halfSize = size * 0.5;
    float2 p = local - halfSize;
    float radius = min(radiusAt(p, cornerRadii), min(halfSize.x, halfSize.y));
    return sdShape(p, halfSize, radius);
}

float4 sceneBox(float2 local) { return float4(size * 0.5, size * 0.5); }
"""

/** The material itself. It only knows the scene through `sceneSd` and `sceneBox`. */
internal const val LIQUID27_MATERIAL = """
float4 main(float2 coord) {
    float2 local = coord + offset;
    float sd = sceneSd(local);
    if (sd >= 0.5) return float4(0.0);
    float cover = clamp(0.5 - sd, 0.0, 1.0);
    float depth = max(-sd, 0.0);

    float4 box = sceneBox(local);
    float2 p = local - box.xy;
    float px = max(pixelScale, 1.0);
    float press = clamp(touch.z, 0.0, 1.0);
    float held = clamp(lensPress.x, 0.0, 1.0);
    float2 at = coord - p * (press * 0.012 + held * 0.13);

    // The normal matters only near the edge: the flat middle never pays for it.
    float2 n = float2(0.0);
    float2 bent = float2(0.0);
    float rimZone = max(lensHeight, 5.0 * px);
    float split = 0.0;
    if (depth < rimZone) {
        float2 g = float2(sceneSd(local + float2(1.0, 0.0)) - sceneSd(local - float2(1.0, 0.0)),
                          sceneSd(local + float2(0.0, 1.0)) - sceneSd(local - float2(0.0, 1.0)));
        n = g / max(length(g), 0.0001);
        if (depth < lensHeight) {
            // The slope of the bevel: none where it meets the flat middle, steepest at the rim.
            float x = 1.0 - depth / lensHeight;
            bent = n * (x * x * lensAmount * (1.0 + press * 0.22));
            split = dispersion * smoothstep(0.6, 1.0, x);
        }
    }
    at -= bent;

    float3 color = sampleClamped(at);
    // A faint fringe on the outer part of the lens: red bends a little less, blue a little more. Never a rainbow.
    if (split > 0.0005) {
        color.r = sampleClamped(at + bent * split).r;
        color.b = sampleClamped(at - bent * split).b;
    }
    // Diffusion: how much the content varies around this pixel decides how far it is spread.
    if (quality > 0.5) {
        float d = diffuse.x;
        if (d > 0.0) {
            float3 a = sampleClamped(at + float2(d, d * 0.4));
            float3 b = sampleClamped(at + float2(-d * 0.4, d));
            float3 c = sampleClamped(at + float2(-d, -d * 0.4));
            float3 e = sampleClamped(at + float2(d * 0.4, -d));
            float3 mean = (color + a + b + c + e) * 0.2;
            float4 off = abs(float4(lumaOf(a), lumaOf(b), lumaOf(c), lumaOf(e)) - float4(lumaOf(mean)));
            color = mix(color, mean, diffuse.y * smoothstep(0.015, 0.11, dot(off, float4(0.25))));
        }
    }

    // Tone: luminance moved into the range the labels read on, chroma kept.
    float l = lumaOf(color);
    float3 glass = float3(tone.x + tone.y * l / (1.0 + tone.z * l)) + (color - float3(l)) * tone.w + hue;
    glass = mix(clamp(glass, 0.0, 1.0), milk.rgb, milk.a);
    // Vivid colours weigh more on the eye than their luma says: squared, a close stand-in for linear light.
    glass *= min(1.0, sqrt(ceiling / max(lumaOf(glass * glass), 0.0001)));
    color = mix(glass, color, held * lensPress.y);

    // A soft shade under the top edge gives the body its thickness on a plain page.
    float below = (p.y + box.w) / px;
    color -= edge.z * smoothstep(1.0, 7.0, below) * (1.0 - smoothstep(9.0, 27.0, below)) * (1.0 - held);

    if (depth < rimZone) {
        float d = depth / px;
        float facing = dot(n, lightDir);
        // A held drop catches the light all around.
        float lit = mix(facing * facing * (facing > 0.0 ? 1.0 : 0.92), 1.0, held * 0.4);
        // Contour: the dark hairline, drawn before the light so the light stays crisp beside it.
        float contour = 1.0 - smoothstep(0.35, 0.95, d);
        color *= 1.0 - contour * mix(edge.y, edge.x, smoothstep(0.15, 0.95, lit));
        // Highlight: a thin line inside the contour and a short glow behind it, top and bottom.
        float line = smoothstep(0.6, 1.0, d) * (1.0 - smoothstep(1.2, 1.9, d));
        float glow = smoothstep(0.6, 1.0, d) * (1.0 - smoothstep(1.0, 5.5, d));
        color += rimLight * lit * (line + 0.26 * glow * glow);
    }

    // Touch: a little light spreads from the finger through the material.
    if (press > 0.001) {
        float2 t = local - touch.xy;
        float sigma = max(min(box.z, box.w), 1.0) * 1.1;
        color += 0.10 * press * exp(-dot(t, t) / (2.0 * sigma * sigma));
    }

    color += dither(coord) / 255.0;
    return float4(clamp(color, 0.0, 1.0) * cover, cover);
}
"""

internal const val LIQUID27_AGSL = LIQUID27_COMMON + LIQUID27_SINGLE_SCENE + LIQUID27_MATERIAL
internal const val LIQUID27_KEY = "kv-liquid-27"
internal const val LIQUID27_FUSED_KEY = "kv-liquid-27-fused"

/** Uniform values for one Liquid 27 pass. */
internal data class Liquid27Light(val lightX: Float, val lightY: Float, val touchX: Float, val touchY: Float, val press: Float,
                                  /** Brightness of the highlights as the phone tips towards the light (see [GlassLight.glint]). */
                                  val glint: Float = 1f)

/**
 * What the material is made of, read off published iOS 27 screens. On white, the contour is 9 % darker than the page at
 * the top and bottom and 21 % on the sides, over a body 2.5 % darker near its top. On the light bar black comes out at
 * about .57, white stays white; on the dark one near-black comes out .11 lighter (#1B1D22 → #373B3F). A bright page
 * under dark glass is held a little darker than on iOS, so that white labels keep 4.5:1 on it.
 */
internal object Glass27 {
    /** The band of the lens and how far its rim looks inward, in dp. */
    const val LENS_BAND_DP = 12f
    const val LENS_REACH_DP = 15f
    /** Share of the bend that red and blue differ by, on the rim only. */
    const val DISPERSION = .03f
    /** Reach of the diffusion's four samples, in dp, and how much of their mean the busiest content takes. */
    const val DIFFUSE_DP = 8f
    const val DIFFUSE = .9f

    const val DARK_CEILING = .15f
    /** The same for the held selection's lens, whose label wears the accent. */
    const val LENS_CEILING = .03f

    /** Blur of what lies behind, as a Gaussian sigma in dp, for a control and for a sheet, menu or alert. */
    fun sigmaDp(level: Float, role: GlassRole): Float =
        if (role == GlassRole.Sheet) along(level, 8f, 12f, 16f) else along(level, 1.4f, 3.6f, 6.5f)

    /** Luminance out = lift + gain · l / (1 + knee · l), and the share of the chroma that goes through. */
    data class Tone(val lift: Float, val gain: Float, val knee: Float, val chroma: Float) {
        fun of(l: Float): Float = lift + gain * l / (1f + knee * l)
    }

    fun tone(dark: Boolean, frost: Float, clarity: Float): Tone {
        fun at(clear: Float, middle: Float, tinted: Float) = middle + (clear - middle) * clarity + (tinted - middle) * frost
        return if (dark) Tone(at(.09f, .12f, .15f), at(1f, 1f, .72f), at(1.55f, 2f, 2.4f), at(1f, .9f, .6f))
        else at(.52f, .57f, .72f).let { lift -> Tone(lift, 1f - lift, 0f, at(1.2f, 1.05f, .7f)) }
    }

    /** The slider's value between its clear end, its middle and fully frosted glass. */
    private fun along(level: Float, clear: Float, middle: Float, tinted: Float): Float =
        middle + (clear - middle) * GlassClarity.clarity(level) + (tinted - middle) * GlassClarity.frost(level)
}

/** The RenderEffect radius of the blur before the Liquid 27 pass, for a position of the transparency slider. */
internal fun liquid27BlurPx(level: Float, role: GlassRole, density: Float): Float =
    SoftBlur.radius(Glass27.sigmaDp(level, role) * (if (density.isFinite()) density.coerceIn(.5f, 6f) else 1f))

internal fun BackdropEffectScope.liquid27Glass(params: GlassParams, radii: FloatArray, frost: Float, light: Liquid27Light,
                                               clarity: Float = 0f, spec: RefractionSpec = RefractionSpec.forPath(GlassMaterialPath.Refractive)): Boolean {
    if (Build.VERSION.SDK_INT < 33) return false
    // One shader for every glass surface, compiled once and kept by the backdrop under this key.
    val shader = runCatching { obtainRuntimeShader(LIQUID27_KEY, LIQUID27_AGSL) }.getOrNull() ?: return false
    return runCatching {
        applyLiquid27Uniforms(shader, size.width, size.height, padding, density, params, radii, frost, light, clarity, spec)
        effect(RenderEffect.createRuntimeShaderEffect(shader, "content"))
        true
    }.getOrDefault(false)
}

/** Every Liquid 27 uniform, shared by the backdrop effect and the host render test. */
@androidx.annotation.RequiresApi(33)
internal fun applyLiquid27Uniforms(shader: android.graphics.RuntimeShader, w: Float, h: Float, pad: Float, density: Float,
                                   params: GlassParams, radii: FloatArray, frost: Float, light: Liquid27Light,
                                   clarity: Float = 0f, spec: RefractionSpec = RefractionSpec.forPath(GlassMaterialPath.Refractive)) {
    shader.setFloatUniform("size", w, h)
    shader.setFloatUniform("cornerRadii", radii)
    applyLiquid27Material(shader, w, h, minOf(w, h), pad, density, params, frost, light, clarity, spec)
}

/** Material uniforms common to the single-shape and fused passes; [lensEdgePx] bounds the lens band. */
@androidx.annotation.RequiresApi(33)
internal fun applyLiquid27Material(shader: android.graphics.RuntimeShader, w: Float, h: Float, lensEdgePx: Float, pad: Float,
                                   density: Float, params: GlassParams, frost: Float, light: Liquid27Light,
                                   clarity: Float = 0f, spec: RefractionSpec = RefractionSpec.forPath(GlassMaterialPath.Refractive)) {
    fun unit(value: Float) = if (value.isFinite()) value.coerceIn(0f, 1f) else 0f
    val dark = params.dark
    val f = GlassTuning.sanitize(frost)
    val c = GlassTuning.sanitize(clarity)
    val held = unit(params.lens)
    val formed = unit(params.materialize)
    val lens = if (held > .5f) ControlLens.held(lensEdgePx, density)
        else ControlLens.forControl(lensEdgePx, density, Glass27.LENS_BAND_DP, Glass27.LENS_REACH_DP)
    // Same capture coordinate contract as the Prismal pass: padding is negative.
    shader.setFloatUniform("offset", -pad, -pad)
    shader.setFloatUniform("contentSize", w + pad * 2f, h + pad * 2f)
    shader.setFloatUniform("lensHeight", lens.heightPx)
    // Materialize: the glass forms by bending the light in, not by fading in.
    shader.setFloatUniform("lensAmount", lens.amountPx * formed * spec.lens)
    shader.setFloatUniform("dispersion", Glass27.DISPERSION * spec.dispersion)
    shader.setFloatUniform("quality", spec.quality)
    shader.setFloatUniform("diffuse", if (params.role == GlassRole.Sheet || held > .5f) 0f else Glass27.DIFFUSE_DP * density * (1f - .6f * c),
        Glass27.DIFFUSE)
    val tone = Glass27.tone(dark, f, c)
    shader.setFloatUniform("ceiling", if (!dark) 1f else if (params.lensUnderLabel) Glass27.LENS_CEILING else Glass27.DARK_CEILING)
    // While it forms, the glass goes from the content's own light to its tone.
    shader.setFloatUniform("tone", tone.lift * (.35f + .65f * formed), tone.gain, tone.knee, tone.chroma)
    // The cover lends its colour, not its light: labels read the same on every cover.
    val milk = GlassTint.milk(dark)
    val light0 = .2126f * milk[0] + .7152f * milk[1] + .0722f * milk[2]
    shader.setFloatUniform("hue", (milk[0] - light0) * .5f, (milk[1] - light0) * .5f, (milk[2] - light0) * .5f)
    shader.setFloatUniform("milk", milk[0], milk[1], milk[2], GlassClarity.body(params.role) * (1f - held * .85f))
    // The contour, dark at the top and bottom, on the sides; the shade under the top edge (the light material's).
    if (dark) shader.setFloatUniform("edge", .10f, .50f * (1f - .7f * held), 0f) else shader.setFloatUniform("edge", .095f, .21f, .026f)
    shader.setFloatUniform("lightDir", light.lightX, light.lightY)
    val glint = light.glint.let { if (it.isFinite()) it.coerceIn(.5f, 1.5f) else 1f }
    shader.setFloatUniform("rimLight", (if (dark) .24f else .34f) * (1f + .9f * held) * formed * glint)
    shader.setFloatUniform("pixelScale", density)
    shader.setFloatUniform("touch", light.touchX, light.touchY, unit(light.press))
    shader.setFloatUniform("lensPress", held, if (params.lensUnderLabel) .3f else .86f)
}
