package com.ketvoice.app.glass

import android.os.Build
import android.app.ActivityManager
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.shadow
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import kotlinx.coroutines.launch
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.ketvoice.app.data.AppSettings
import com.ketvoice.app.theme.LocalTheme
import com.ketvoice.app.theme.DesignTokens
import com.ketvoice.app.ui.motion.Motion
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.backdrops.LayerBackdrop
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.colorControls
import com.kyant.backdrop.effects.exposureAdjustment
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.effects.vibrancy
import com.kyant.backdrop.highlight.Highlight
import com.kyant.backdrop.highlight.HighlightStyle
import com.kyant.backdrop.shadow.InnerShadow
import com.kyant.backdrop.shadow.Shadow

val LocalBackdropLayer = staticCompositionLocalOf<Backdrop?> { null }

/**
 * Marque la couche de contenu échantillonnable par le verre.
 *
 * IMPORTANT : tout `GlassPanel` placé DANS ce contenu reçoit `LocalBackdropLayer == null`
 * (voir le CompositionLocalProvider plus bas) et bascule automatiquement sur le verre
 * statique. C'est volontaire : échantillonner la couche dans laquelle on dessine provoque
 * une boucle `drawBackdrop` -> RenderThread -> crash.
 */
@Composable
fun BackdropCapture(
    backdrop: LayerBackdrop,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit
) {
    // Where this backdrop lies: for the glass over it on Android 11 (BackdropBlur keeps a blur whose place did not
    // change) and for the still copy a menu takes when it opens (FrozenBackdrop, 8.3).
    androidx.compose.runtime.DisposableEffect(backdrop) { onDispose { BackdropPlaces.forget(backdrop) } }
    Box(modifier.onGloballyPositioned { BackdropPlaces.put(backdrop, it) }.layerBackdrop(backdrop)) {
        CompositionLocalProvider(LocalBackdropLayer provides null) { content() }
    }
}

/**
 * The capture of a page for the glass over it. Its floor is opaque (8.3 « Verre plus propre »): the page's background
 * is laid down first, so where a page draws nothing the glass blurs that background instead of showing, sharp,
 * whatever lies behind the capture. Only a fully transparent [background] keeps no floor: the small captures a
 * slider's lens magnifies, which never lie over text. [moving]: what this captures keeps moving (a playing Canvas,
 * the player's living background), so a menu opened over it keeps the live glass ([FrozenBackdrop]).
 */
@Composable
fun rememberGlassBackdrop(background: Color, moving: Boolean = false): LayerBackdrop {
    val floor = glassFloor(background, LocalTheme.current.background)
    val backdrop = rememberLayerBackdrop {
        drawRect(floor)
        drawContent()
    }
    if (moving) MovingBackdrops.mark(backdrop)
    return backdrop
}

/** The floor of a capture: [background] made opaque over [base] (itself made opaque); transparent stays transparent. */
internal fun glassFloor(background: Color, base: Color): Color = when {
    background.alpha <= 0f -> Color.Transparent
    background.alpha >= 1f -> background
    else -> background.compositeOver(base.copy(alpha = 1f))
}

/**
 * Paramètres du matériau « liquid glass ».
 *
 * Les contrôles utilisent une lentille AGSL inspirée de Prismal ; le rôle Panel
 * reste mat. La réfraction de contrôle est définie en dp, puis bornée à sa taille.
 */
enum class GlassRole { Control, Panel, Sheet }

data class GlassParams(
    val cornerRadiusPx: Float,
    /** Rayon de flou du fond, en px. 0 = pas de flou. */
    val blurPx: Float = 28f,
    /** Hauteur de réfraction de la lentille (bord du verre), en px. */
    val refractionPx: Float = 18f,
    /** Prismal-style edge band and displacement, density-independent. */
    val refractionHeightDp: Float = DesignTokens.Glass.EDGE_HEIGHT_DP,
    val refractionAmountDp: Float = DesignTokens.Glass.EDGE_AMOUNT_DP,
    val role: GlassRole = GlassRole.Control,
    /** Opacité de la teinte de surface (le "lait" du verre). */
    val tintAlpha: Float = 0.10f,
    /** Saturation du fond à travers le verre. > 1 = couleurs plus riches. */
    val saturation: Float = 1.22f,
    /** Luminosité additionnelle du fond (colorControls). */
    val brightness: Float = 1.0f,
    /** Contraste du fond. */
    val contrast: Float = 1.0f,
    /** Exposition du fond (HDR-ish). */
    val exposure: Float = 0.04f,
    /** Opacité du liseré lumineux. */
    val highlightAlpha: Float = 0.55f,
    /** Intensité du reflet interne (HighlightStyle.Default). */
    val highlightIntensity: Float = 0.42f,
    /** Angle du reflet en degrés. */
    val highlightAngle: Float = 45f,
    /** Atténuation du reflet vers les coins. */
    val highlightFalloff: Float = 0.65f,
    /** Ombre portée douce sous le panneau (profondeur). */
    val shadow: Boolean = true,
    /** Hauteur d'ombre portée (dp) : plus grand = panneau plus « décollé ». */
    val elevationDp: Float = 8f,
    /** Opacité de l'ombre portée. Plus élevée en sombre pour détacher le verre. */
    val shadowAlpha: Float = 0.18f,
    /** Ombre interne : donne l'épaisseur du bloc de verre. */
    val innerShadow: Boolean = true,
    val dark: Boolean = false,
    val opticalPressure: Float = 0f,
    /** 0 while the glass forms, 1 once it is there: scales its refraction and its rim light. */
    val materialize: Float = 1f,
    /**
     * 0..1: the glass is held as a lens (the selection of the tab bar, the thumb of a switch under a finger):
     * it clears and magnifies what is under it. A pressed button only uses [opticalPressure].
     */
    val lens: Float = 0f,
    /** This lens carries a label (the tab bar's): it keeps enough of the glass's own light for the label to read. */
    val lensUnderLabel: Boolean = false
) {
    companion object {
        /**
         * Carte de contenu mate. Le verre n'est plus un traitement de toute la page.
         */
        fun card(radiusPx: Float, dark: Boolean = false) = GlassParams(
            cornerRadiusPx = radiusPx,
            role = GlassRole.Panel,
            blurPx = 26f,
            refractionPx = 12f,
            tintAlpha = if (dark) 0.16f else 0.12f,
            saturation = if (dark) 1.06f else 1.12f,
            exposure = if (dark) 0.015f else 0.04f,
            highlightAlpha = if (dark) 0.28f else 0.44f,
            highlightIntensity = if (dark) 0.24f else 0.32f,
            // Matte content card: sits almost flat on the page (e0..e1).
            elevationDp = 1f,
            shadowAlpha = if (dark) 0.22f else 0.10f,
            dark = dark
        )

        fun pill(blur: Float = DesignTokens.Glass.CONTROL_BLUR_PX, dark: Boolean = false) = GlassParams(
            cornerRadiusPx = 9999f,
            blurPx = blur,
            refractionPx = 18f,
            // Équilibre du matériau AGSL : assez de "lait" pour que le verre
            // existe visuellement, assez peu pour que le fond reste lisible à
            // travers. Sous ~0.06 le verre disparaît ; au-dessus de ~0.16 il
            // redevient du plastique blanc opaque.
            tintAlpha = if (dark) 0.065f else 0.045f,
            saturation = 1.08f,
            brightness = 1.0f,
            contrast = 1.0f,
            exposure = if (dark) 0.01f else 0.02f,
            highlightAlpha = if (dark) 0.26f else 0.30f,
            highlightIntensity = 0.24f,
            // Floating control: clearly lifted above content (e3).
            elevationDp = 8f,
            shadowAlpha = if (dark) 0.30f else 0.16f,
            dark = dark
        )

        fun circle(blur: Float = DesignTokens.Glass.CIRCLE_BLUR_PX, dark: Boolean = false) = GlassParams(
            cornerRadiusPx = 9999f,
            blurPx = blur,
            refractionPx = 14f,
            tintAlpha = if (dark) 0.06f else 0.04f,
            saturation = 1.06f,
            exposure = if (dark) 0.02f else 0.035f,
            highlightAlpha = if (dark) 0.28f else 0.34f,
            highlightIntensity = 0.26f,
            // Round button: small lift (e2).
            elevationDp = 4f,
            shadowAlpha = if (dark) 0.26f else 0.14f,
            dark = dark
        )

        /** Navigation is optical glass, not heavily frosted content material. */
        fun navigation(dark: Boolean = false) = pill(blur = DesignTokens.Glass.NAVIGATION_BLUR_PX, dark = dark).copy(
            tintAlpha = if (dark) .055f else .035f,
            saturation = 1.08f, highlightAlpha = if (dark) .30f else .36f,
            refractionHeightDp = DesignTokens.Glass.NAVIGATION_EDGE_HEIGHT_DP,
            refractionAmountDp = DesignTokens.Glass.NAVIGATION_EDGE_AMOUNT_DP
        )

        /** The moving selection shares one material in expanded and compact navigation. */
        fun selection(dark: Boolean = false) = navigation(dark).copy(
            blurPx = 3f, tintAlpha = if (dark) .06f else .035f,
            highlightAlpha = if (dark) .36f else .42f
        )

        fun sheet(radiusPx: Float, dark: Boolean = false) = GlassParams(
            cornerRadiusPx = radiusPx,
            role = GlassRole.Sheet,
            blurPx = 34f,
            refractionPx = 18f,
            // Le sheet doit laisser deviner le contenu : fond gris trop opaque = profondeur perdue.
            tintAlpha = if (dark) 0.12f else 0.08f,
            saturation = if (dark) 1.04f else 1.10f,
            exposure = if (dark) 0.015f else 0.05f,
            highlightAlpha = if (dark) 0.32f else 0.54f,
            highlightIntensity = if (dark) 0.28f else 0.42f,
            // Bottom sheet: highest lift so it reads as an overlay above the page (e4).
            elevationDp = 16f,
            shadowAlpha = if (dark) 0.40f else 0.20f,
            dark = dark
        )
    }
}

/**
 * Surface du verre STATIQUE (verre désactivé, ou panneaux capturés dans leur
 * propre couche). Refonte complète : fini l'aplat plastique —
 *
 *  - base translucide alignée sur le thème (le contenu derrière teinte à travers) ;
 *  - dégradé diagonal subtil, lumière haut-gauche ;
 *  - liseré capillaire lumineux sur le bord haut-gauche, ombre capillaire bas-droite ;
 *  - voile spéculaire concentré sur le premier tiers.
 *
 * Le résultat lit comme un verre dépoli posé sur la page, pas comme un rectangle peint.
 */
@Composable
private fun rememberStaticMaterial(p: GlassParams, opaque: Boolean = false, level: Float = GlassClarity.DEFAULT): Pair<Brush, Brush> {
    val th = LocalTheme.current
    return remember(p, th.isDark, opaque, level) {
        val base = if (p.dark) Color(0xFF232329) else Color.White
        // Transmission statique : le fond transparaît à ~12-18 % (more at the clearer levels of the transparency).
        val sheet = p.role == GlassRole.Sheet
        val shift = GlassClarity.staticShift(level)
        fun opacity(value: Float) = if (opaque) 1f else maxOf((value + shift).coerceIn(.3f, .98f), GlassClarity.body(p.role, level))
        val body = base.copy(alpha = opacity(if (sheet) .94f else if (p.dark) .64f else .70f))
        val lift = base.copy(alpha = opacity(if (sheet) .96f else if (p.dark) .68f else .74f))
        val surface = Brush.linearGradient(listOf(lift, body,
            base.copy(alpha = opacity(if (sheet) .94f else if (p.dark) .62f else .68f)), body))
        // Liseré capillaire : lumineux haut-gauche (entrée de lumière), sombre bas-droite.
        val lightHair = Color.White.copy(alpha = if (p.dark) 0.10f else 0.16f)
        val darkHair = if (p.dark) Color.Black.copy(alpha = 0.22f) else Color.Black.copy(alpha = 0.08f)
        val hairline = Brush.linearGradient(listOf(lightHair, Color.White.copy(alpha = lightHair.alpha * .25f), darkHair))
        surface to hairline
    }
}

/** What Teinté adds to the opacity of the static glass, on top of its frost. */

/**
 * True for what is drawn on a glass surface (7.1, « verre que pour la navigation »): a button there takes a
 * plain fill instead of a second layer of glass.
 */
val LocalOnGlass = androidx.compose.runtime.compositionLocalOf { false }

/** Voile spéculaire du verre statique : réchauffe le tiers supérieur, ne le lave jamais. */
private fun staticSheen(p: GlassParams): Brush {
    val strength = (if (p.dark) 0.025f else 0.035f) * (0.5f + p.highlightIntensity * 0.7f)
    return Brush.verticalGradient(
        0.00f to Color.White.copy(alpha = strength.coerceIn(0f, 0.12f)),
        0.12f to Color.White.copy(alpha = (strength * 0.30f).coerceIn(0f, 0.05f)),
        0.30f to Color.Transparent
    )
}

@Composable
fun GlassPanel(
    modifier: Modifier = Modifier,
    shape: Shape,
    params: GlassParams,
    enabled: Boolean = true,
    captured: Boolean = false,
    styleOverride: Int? = null,
    /** 8.3: where this glass is also recorded, as drawn, so that a lens above it can bend it (the tab bar's pill). */
    export: LayerBackdrop? = null,
    content: @Composable () -> Unit
) {
    // A fusion host is consumed by the first panel on a branch: nested panels (a
    // selection lens inside a capsule) keep their own glass.
    val fusion = LocalGlassFusion.current
    if (fusion == null) GlassPanelBody(modifier, shape, params, enabled, captured, styleOverride, null, export, content)
    else CompositionLocalProvider(LocalGlassFusion provides null) {
        GlassPanelBody(modifier, shape, params, enabled, captured, styleOverride, fusion, export, content)
    }
}

@Composable
private fun GlassPanelBody(
    modifier: Modifier,
    shape: Shape,
    params: GlassParams,
    enabled: Boolean,
    captured: Boolean,
    styleOverride: Int?,
    fusion: GlassFusion?,
    export: LayerBackdrop?,
    content: @Composable () -> Unit
) {
    // 8.4: the Cristal look draws its own material; content cards (the Panel role) stay plain cards in both looks.
    if (styleOverride == null && GlassLook.cristal && params.role != GlassRole.Panel) {
        CristalPanel(modifier, shape, params, enabled, captured, export, content)
        return
    }
    val style = styleOverride ?: GlassStyles.current
    val liquid27 = style == GlassStyles.LIQUID_27
    // The listener's transparency: the one value every glass surface reads (GlassClarity).
    val level = GlassClarity.position
    val styledParams = when (style) {
        1 -> params.copy(blurPx = maxOf(params.blurPx, 26f), tintAlpha = if (params.dark) .16f else .12f,
            refractionHeightDp = 3f, refractionAmountDp = 4f)
        // Defined borders replace drop and inner shadows; the blur follows Clear ↔ Tinted.
        GlassStyles.LIQUID_27 -> Ket27Glass.regular(params, level, androidx.compose.ui.platform.LocalDensity.current.density)
        else -> params
    }
    if (styledParams.role == GlassRole.Panel) {
        // Glass belongs to controls and navigation, not every content card/menu.
        val theme = LocalTheme.current
        // A dark player menu can be opened above a light page. Its explicit
        // material, not the page underneath, must own the content contrast.
        val panelTheme = if (styledParams.dark && !theme.isDark)
            com.ketvoice.app.theme.KetTheme.dark().copy(accent = theme.accent) else theme
        CompositionLocalProvider(LocalTheme provides panelTheme) {
            Box(modifier.clip(shape).background(panelTheme.card, shape)) { content() }
        }
        return
    }
    val tint = GlassClarity.frost(level)
    val clarity = GlassClarity.clarity(level)
    // Ket 27 sets the tint of iOS 27's regular glass itself.
    val params = if (liquid27) styledParams
        else styledParams.copy(tintAlpha = GlassTuning.opticalTint(styledParams.tintAlpha, tint, styledParams.dark))
    val theme = LocalTheme.current
    val glassTheme = if (params.dark && !theme.isDark)
        com.ketvoice.app.theme.KetTheme.dark().copy(accent = theme.accent) else theme
    CompositionLocalProvider(LocalTheme provides glassTheme, LocalOnGlass provides true) {
    val backdrop = LocalBackdropLayer.current
    val context = LocalContext.current
    val lowMemory = remember(context) { isLowRamDevice(context) }
    val mode = glassRenderMode(GlassCompat.api, backdrop != null, enabled && AppSettings.liquidGlass.value,
        captured, style == 2, AppSettings.reduceDynamicBlur.value, AppSettings.highPerformanceMode.value,
        lowMemory, Motion.reduced, com.ketvoice.app.LiteTuning.lite)
    if (fusion != null) {
        val key = remember { Any() }
        androidx.compose.runtime.DisposableEffect(fusion, key) { onDispose { fusion.forget(key) } }
        if (fusion.active && liquid27 && styleOverride == null && enabled && mode == GlassRenderMode.Optical) {
            // Fused: this control only reports where it is. The single Liquid 27 body
            // drawn by GlassFusionLayer is its glass (and is what it exports).
            if (export != null) androidx.compose.runtime.DisposableEffect(fusion, export) {
                fusion.export = export
                onDispose { if (fusion.export === export) fusion.export = null }
            }
            val density = androidx.compose.ui.platform.LocalDensity.current
            val direction = androidx.compose.ui.platform.LocalLayoutDirection.current
            Box(modifier.onGloballyPositioned { coordinates ->
                val bounds = coordinates.boundsInRoot()
                val radius = glassRoundedShapeRadii(shape, bounds.width, bounds.height, density, direction)?.maxOrNull()
                    ?: params.cornerRadiusPx
                fusion.report(key, bounds, radius.coerceIn(0f, minOf(bounds.width, bounds.height) / 2f))
            }.clip(shape)) { content() }
            return@CompositionLocalProvider
        }
        androidx.compose.runtime.SideEffect { fusion.forget(key) }
    }
    val dynamic = mode != GlassRenderMode.Static
    // Vrai verre AGSL (API 33+) : le matériau est calculé par un RuntimeShader
    // (réfraction + dispersion + teinte + liseré). Les pinceaux de surface et le
    // Highlight de la lib ne servent plus que de repli pré-33.
    val agsl = mode == GlassRenderMode.Optical
    val spec = currentRefractionSpec(mode)
    val renderState = remember { GlassRenderState() }
    // Liquid Glass materializes: on its first frame a panel bends nothing, then the lens forms
    // over half a second (Apple's "smooth" spring: 0.5 s, no bounce). Read in the draw phase only.
    val formed = remember { Animatable(if (Motion.reduced || !agsl) 1f else 0f) }
    androidx.compose.runtime.LaunchedEffect(formed) {
        if (formed.value < 1f) formed.animateTo(1f, spring(dampingRatio = 1f, stiffness = GlassMotion.MATERIALIZE_STIFFNESS))
    }

    val (surface, hairline) = rememberStaticMaterial(params, opaque = style == 2, level = level)
    val sheen = remember(params) { staticSheen(params) }
    // En AGSL, le shader dessine le liseré et le bord sombre : plus de bordure
    // Compose par-dessus (sinon double contour artificiel).
    val edge = if (enabled && !agsl) {
        // Liquid 27 fallbacks keep the defined border that replaces the drop shadow.
        if (liquid27) Modifier.liquid27Edge(shape, params.dark)
        else Modifier.border(.5.dp, hairline, shape)
    } else Modifier
    // Liquid 27 touch response: observed (never consumed) so every control keeps its gestures.
    val touch = remember { Liquid27Touch() }
    val pressScope = rememberCoroutineScope()
    val touchLight = if (liquid27 && agsl && params.role == GlassRole.Control && !Motion.reduced) {
        Modifier.pointerInput(Unit) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                touch.position = down.position
                pressScope.launch { touch.press.animateTo(1f, spring(dampingRatio = .72f, stiffness = 620f)) }
                while (true) {
                    val change = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id } ?: break
                    if (!change.pressed) break
                    touch.position = change.position
                }
                pressScope.launch { touch.press.animateTo(0f, spring(dampingRatio = GlassMotion.RELEASE_DAMPING, stiffness = 280f)) }
            }
        }
    } else Modifier

    if (dynamic && backdrop != null) {
        val blurAmount = glassBlurRadius(params.blurPx, mode, lowMemory, Motion.reduced, com.ketvoice.app.LiteTuning.lite)
        // Android 11 (Ketvoice Lite) has no RenderEffect: the backdrop is blurred by SoftBlur instead, so the glass
        // still diffuses the colours behind it. Android 12+ never takes this path.
        val softBlur = if (SoftBlur.needed()) rememberBackdropBlur() else null
        val softFilter = remember(params, softBlur) { softBlur?.let { glassSoftFilter(params) } }
        // 8.3: Android 12+ blurs what is behind at a third of its size (GlassResolution); Android 11 keeps SoftBlur.
        val reduced = if (softBlur == null) rememberReducedBackdrop(backdrop, remember(blurAmount) { { blurAmount } }, PerformanceMode)
            else null
        Box(
            modifier = modifier.then(touchLight)
                .then(if (softBlur != null) Modifier.onGloballyPositioned { softBlur.panel = it } else Modifier)
                .then(if (export != null) Modifier.placedFor { export } else Modifier)
                .drawBackdrop(
                backdrop = reduced ?: backdrop,
                shape = { shape },
                exportedBackdrop = export,
                effects = {
                    // The shader owns saturation: stacking vibrancy here overcooks cover colours.
                    if (!agsl) vibrancy()
                    if (blurAmount > 0f && reduced?.blursItself(blurAmount) != false) blur(blurAmount)
                    if (agsl) {
                        val bounds = size
                        // The outline is measured again only when the panel's size changes, not at every frame.
                        val realRadii = renderState.radii(bounds.width, bounds.height, shape) {
                            glassRoundedShapeRadii(shape, bounds.width, bounds.height, this, layoutDirection)
                                ?: glassCornerRadiiOf(params.cornerRadiusPx)
                        }
                        val forming = params.copy(materialize = formed.value)
                        renderState.shaderApplied = if (liquid27) {
                            liquid27Glass(forming, realRadii, tint,
                                liquid27Light(touch.position.x, touch.position.y, touch.press.value), clarity, spec)
                        } else liquidGlass(forming, realRadii)
                    } else {
                        if (params.saturation != 1f || params.brightness != 1f || params.contrast != 1f) {
                            // Named: the library's order is (brightness, contrast, saturation), brightness an offset (0 = none).
                            colorControls(brightness = params.brightness - 1f, contrast = params.contrast,
                                saturation = params.saturation)
                        }
                        if (params.exposure != 0f) exposureAdjustment(params.exposure)
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && params.refractionPx > 0f) {
                            lens(
                                refractionHeight = params.refractionPx.coerceIn(0f, 80f),
                                refractionAmount = (params.refractionPx * 1.55f).coerceIn(0f, 120f),
                                depthEffect = true,
                                chromaticAberration = true
                            )
                        }
                    }
                },
                highlight = {
                    if (agsl && renderState.shaderApplied) null else Highlight(
                        0.6.dp,
                        14.dp,
                        minOf(params.highlightAlpha, DesignTokens.Glass.FALLBACK_HIGHLIGHT),
                        HighlightStyle.Default(
                            params.highlightIntensity,
                            // Liquid 27's highlight follows the tilt here too (read in this draw-phase lambda only).
                            if (liquid27) GlassLight.degrees()
                            else params.highlightAngle,
                            params.highlightFalloff
                        )
                    )
                },
                shadow = { if (!params.shadow) null else if (!liquid27) Shadow.Default else if (params.dark) Ket27Glass.LIFT_DARK else Ket27Glass.LIFT_LIGHT },
                innerShadow = { if (params.innerShadow && !agsl) InnerShadow.Default else null },
                onDrawBackdrop = { drawBackdrop ->
                    if (softBlur == null) drawBackdrop() else with(softBlur) {
                        drawBlurred(drawBackdrop, blurAmount, softFilter, backdrop, BackdropPlaces.offset(backdrop, panel))
                    }
                },
                onDrawSurface = {
                    if (!agsl || !renderState.shaderApplied) {
                        // The captured backdrop remains visible; this veil is only as strong as
                        // needed for readable dark/light glyphs on an opposite-luminance cover.
                        // The veil takes the cover's colour too (GlassTint), read here in the draw phase.
                        drawRect(GlassTint.veil(params.dark).copy(alpha = GlassClarity.fallbackVeil(params.dark, level, params.role)))
                        drawRect(sheen)
                    }
                }
            ).then(edge)
        ) {
            Box(Modifier.background(Color.Transparent, shape)) { content() }
        }
    } else {
        // Verre STATIQUE (désactivé ou capturé) : matériau dépoli premium —
        // base translucide, liseré capillaire, voile spéculaire, ombre portée
        // douce (sinon le verre flotte sans profondeur). Pas d'échantillonnage,
        // donc aucun risque de boucle de rendu.
        val dropShadow = if (params.shadow) {
            Modifier.dropShadow(shape, elevation = params.elevationDp, alpha = params.shadowAlpha, dark = params.dark)
        } else Modifier
        Box(modifier = modifier.then(dropShadow).then(edge).clip(shape).background(surface, shape)) {
            Box(Modifier.background(sheen, shape)) { content() }
        }
    }
    }
}

/** Read while drawing: whether the performance mode (or the automatic economy mode) is on. */
internal val PerformanceMode: () -> Boolean = { AppSettings.highPerformanceMode.value }

private class GlassRenderState(var shaderApplied: Boolean = false) {
    private var width = -1f
    private var height = -1f
    private var key: Any? = null
    private var cached = FloatArray(4)

    /** The corner radii of the panel's outline, measured again only when its size or shape changes. */
    inline fun radii(w: Float, h: Float, shape: Any, measure: () -> FloatArray): FloatArray {
        if (w != width || h != height || shape !== key) { cached = measure(); width = w; height = h; key = shape }
        return cached
    }
}

/**
 * Motion of the glass. Reviews of iOS 26 singled out "jelly" controls that wobble: a
 * release settles with one small overshoot (damping .68, about Apple's "snappy" bounce of
 * .15–.3), never a series of them.
 */
object GlassMotion {
    /** Apple's "smooth" spring: 0.5 s response, no bounce (stiffness (2π / 0.5)² ≈ 158). */
    const val MATERIALIZE_STIFFNESS = 158f
    const val RELEASE_DAMPING = .68f
    /** How much one overshoot of a spring of this damping ratio carries past its target. */
    fun overshoot(dampingRatio: Float): Float {
        val z = dampingRatio.coerceIn(0f, .999f)
        return kotlin.math.exp(-Math.PI * z / kotlin.math.sqrt(1.0 - z * z)).toFloat()
    }
}

/** Values read in the draw phase only, so touches and tilt never recompose the panel. */
private class Liquid27Touch {
    var position by mutableStateOf(Offset.Zero)
    val press = Animatable(0f)
}

/**
 * The edge of the Liquid 27 shader where it cannot run (Android 11 and 12, reduced motion, glass off), drawn with two
 * strokes: the contour, darker than the glass and stronger on its sides, and just inside it the highlight, top and bottom.
 */
private fun Modifier.liquid27Edge(shape: Shape, dark: Boolean): Modifier = drawWithCache {
    val line = .75.dp.toPx()
    val outline = shape.createOutline(size, layoutDirection, this)
    val clip = androidx.compose.ui.graphics.Path().apply { addOutline(outline) }
    val within = shape.createOutline(androidx.compose.ui.geometry.Size((size.width - 2 * line).coerceAtLeast(0f), (size.height - 2 * line).coerceAtLeast(0f)), layoutDirection, this)
    fun vertical(end: Color, side: Color) = Brush.verticalGradient(0f to end, .3f to side, .7f to side, 1f to end)
    val contour = if (dark) vertical(Color.Black.copy(alpha = .14f), Color.Black.copy(alpha = .40f))
        else vertical(Color.Black.copy(alpha = .10f), Color.Black.copy(alpha = .20f))
    val light = vertical(Color.White.copy(alpha = if (dark) .30f else .75f), Color.White.copy(alpha = if (dark) .05f else .10f))
    onDrawWithContent {
        drawContent()
        clipPath(clip) {
            drawOutline(outline, contour, style = Stroke(line * 2f))
            translate(line, line) { drawOutline(within, light, style = Stroke(line * 1.4f)) }
        }
    }
}

/** Persisted values of `AppSettings.glassStyle`. */
/**
 * The regular glass of iOS 27, from Apple's design kit: a surface at 70 % of white (light) or of
 * #1A1A1A (dark) — less see-through and more diffused than iOS 26's —, a soft shadow 8 dp below
 * (25 % of black in light, 45 % in dark) and no inner shadow, for the static glass; over a live backdrop the
 * edge and the highlights are drawn by the Liquid 27 shader ([Glass27]) and the shadow is only a faint lift. The
 * Clear ↔ Tinted setting moves the surface from 55 % to 85 %, as the Liquid Glass slider of iOS 27 does.
 */
internal object Ket27Glass {
    const val SURFACE = .70f
    const val CLEAREST = .55f
    const val MOST_TINTED = .85f
    const val SHADOW_LIGHT = .25f
    const val SHADOW_DARK = .45f
    const val ELEVATION_DP = 8f

    /** Surface opacity for a transparency level ([GlassClarity]); the default level gives Apple's 70 %. */
    fun surface(level: Float): Float =
        SURFACE - (SURFACE - CLEAREST) * GlassClarity.clarity(level) +
            (MOST_TINTED - SURFACE) * GlassClarity.frost(level)

    fun regular(params: GlassParams, level: Float, density: Float = 1f): GlassParams = params.copy(
        tintAlpha = surface(level), shadow = params.shadow, innerShadow = false, elevationDp = ELEVATION_DP,
        shadowAlpha = if (params.dark) SHADOW_DARK else SHADOW_LIGHT,
        // Held as a lens the glass clears: what is under it stays sharp.
        blurPx = liquid27BlurPx(level, params.role, density) * (1f - GlassTuning.sanitize(params.lens)),
        highlightAlpha = maxOf(params.highlightAlpha, .6f))

    /** The soft lift under a floating glass: iOS 27 leans on the edge, the shadow only settles it on the page. */
    val LIFT_LIGHT = Shadow(radius = 12.dp, offset = androidx.compose.ui.unit.DpOffset(0.dp, 3.dp), color = Color.Black.copy(alpha = .05f))
    val LIFT_DARK = LIFT_LIGHT.copy(color = Color.Black.copy(alpha = .16f))
}

object GlassStyles {
    const val CLEAR = 0
    const val FROSTED = 1
    const val OPAQUE = 2
    const val LIQUID_27 = 3
    const val MAX = LIQUID_27
    /** The style in use: Liquid 27, the glass of Ket 27 (the others remain for previews and tests that name them). */
    val current: Int get() = LIQUID_27
}

/**
 * Soft, theme-aware drop shadow used by STATIC glass (glass disabled or captured).
 * The dynamic (drawBackdrop) path gets its shadow from the backdrop library; the
 * static path had none, which made disabled-glass panels read as painted rectangles.
 * The blur radius is intentionally wider than the offset so the shadow reads as a
 * diffuse lift rather than a hard stamp, and dark mode uses a slightly deeper
 * alpha so frosted panels still detach from a near-black page.
 */
private fun Modifier.dropShadow(shape: Shape, elevation: Float, alpha: Float, dark: Boolean): Modifier {
    val e = elevation.coerceIn(0f, 32f)
    if (e <= 0f) return this
    val a = (if (dark) alpha * 1.35f else alpha).coerceIn(0f, 0.5f)
    return this.shadow(
        elevation = e.dp,
        shape = shape,
        clip = false,
        ambientColor = Color.Black.copy(alpha = a * 0.6f),
        spotColor = Color.Black.copy(alpha = a)
    )
}
