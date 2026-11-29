package com.ketvoice.desktop.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.unit.dp
import com.ketvoice.app.ui.motion.Motion
import com.ketvoice.desktop.ui.theme.Ket27Desk
import com.ketvoice.desktop.ui.theme.LocalKet
import kotlin.math.PI
import kotlin.math.sin

/**
 * The two players of the welcome screens as small live pictures (not the real player): a window with its sidebar and a
 * shelf of covers, and the mini player of the style opening into its full player and closing again, after the owner's
 * mock-ups (« Île »: the black pill at the top; « Verre »: the glass bar at the bottom). Drawn in one Canvas and timed in
 * the draw phase, so it costs no recomposition; still on the mini player with reduced motion.
 */
@Composable
internal fun StylePreview(style: PlayerStyle, modifier: Modifier = Modifier, at: Float? = null) {
    val ket = LocalKet.current
    val dark = ket.dark
    val loop = if (at != null || Motion.reduced) null
        else rememberInfiniteTransition(label = "style-preview").animateFloat(0f, 1f, infiniteRepeatable(tween(PreviewTime.LOOP_MS, easing = LinearEasing), RepeatMode.Restart), label = "t")
    val measurer = rememberTextMeasurer()
    val font = Ket27Desk.font
    // The words are measured for the picture's height once per size; the time is read only while drawing.
    androidx.compose.foundation.layout.Spacer(modifier.clip(RoundedCornerShape(16.dp)).testTag("style-preview:${style.key}").drawWithCache {
        val texts = PreviewTexts(measurer, size.height, this, font)
        onDrawBehind {
            val t = at ?: loop?.value ?: PreviewTime.STILL
            drawPage(dark)
            if (style == PlayerStyle.ISLAND) drawIsland(t, texts) else drawGlass(t, dark, texts)
        }
    })
}

/** The loop's timing: rest, the pointer over the mini player, the opening, the full player, the closing. */
internal object PreviewTime {
    const val LOOP_MS = 6_800
    /** What reduced motion shows: the mini player under the pointer. */
    const val STILL = .30f

    /** 0 at rest, 1 under the pointer, 2 open: eased between the keyframes of the loop [t] (0..1). */
    fun stage(t: Float): Float = when {
        t < .16f -> 0f
        t < .25f -> ease((t - .16f) / .09f)
        t < .36f -> 1f
        t < .50f -> 1f + ease((t - .36f) / .14f)
        t < .80f -> 2f
        t < .93f -> 2f - 2f * ease((t - .80f) / .13f)
        else -> 0f
    }

    /** A soft spring-like ease (fast out, slow in). */
    fun ease(x: Float): Float { val c = x.coerceIn(0f, 1f); return 1f - (1f - c) * (1f - c) * (1f - c) }
}

/** The few words drawn in the pictures (a made-up title: names, never translated), sized for a picture [h] pixels high. */
internal class PreviewTexts(m: androidx.compose.ui.text.TextMeasurer, private val h: Float, private val d: androidx.compose.ui.unit.Density, private val font: androidx.compose.ui.text.font.FontFamily) {
    private fun style(colour: Color, share: Float, weight: FontWeight = FontWeight.Normal) =
        TextStyle(colour, with(d) { (h * share).toSp() }, weight, fontFamily = font, letterSpacing = 0.sp)
    private val white = Color.White
    private val ink = Color(0xFF1C1C1E)
    val pillTitle: TextLayoutResult = m.measure("Lumières d'été", style(white, .032f, FontWeight.SemiBold))
    val title: TextLayoutResult = m.measure("Lumières d'été", style(white, .036f, FontWeight.Bold))
    val artist: TextLayoutResult = m.measure("Nova Lane", style(white.copy(alpha = .7f), .03f))
    val fullTitle: TextLayoutResult = m.measure("Lumières d'été", style(white, .046f, FontWeight.Bold))
    val darkTitle: TextLayoutResult = m.measure("Lumières d'été", style(ink, .034f, FontWeight.SemiBold))
    val darkArtist: TextLayoutResult = m.measure("Nova Lane", style(Color(0xFF6B6B70), .029f))
}

/* ── The window behind ── */

private val COVERS = listOf(
    listOf(Color(0xFFF6C39B), Color(0xFFE9876A), Color(0xFF2F6F6E)), listOf(Color(0xFF1D2340), Color(0xFF2B3566), Color(0xFFF2E7C8)),
    listOf(Color(0xFFD7E2DC), Color(0xFF7FA595), Color(0xFF3F6157)), listOf(Color(0xFFF1E3CF), Color(0xFFC65B3A), Color(0xFF33261F)),
    listOf(Color(0xFFDCEBF0), Color(0xFF6FB4BD), Color(0xFF2C5D6E)),
)

private fun DrawScope.drawPage(dark: Boolean) {
    val w = size.width; val h = size.height
    val page = if (dark) Color(0xFF1E1E21) else Color(0xFFF7F6F3)
    val side = if (dark) Color(0xFF18181B) else Color(0xFFEEECE8)
    val ink = if (dark) Color.White.copy(alpha = .16f) else Color.Black.copy(alpha = .10f)
    val strong = if (dark) Color.White.copy(alpha = .78f) else Color(0xFF1C1C1E)
    drawRect(page)
    drawRect(side, size = Size(w * .2f, h))
    for (i in 0 until 7) {
        val y = h * (.14f + i * .07f)
        if (i == 0) drawRoundRect(if (dark) Color.White.copy(alpha = .08f) else Color.White, Offset(w * .02f, y - h * .022f), Size(w * .16f, h * .046f), CornerRadius(h * .015f))
        drawRoundRect(ink, Offset(w * .04f, y - h * .006f), Size(w * (.07f + (i % 3) * .015f), h * .012f), CornerRadius(h * .006f))
    }
    val left = w * .25f
    drawRoundRect(strong, Offset(left, h * .13f), Size(w * .16f, h * .045f), CornerRadius(h * .012f))
    drawRoundRect(ink, Offset(left, h * .205f), Size(w * .3f, h * .016f), CornerRadius(h * .008f))
    val gap = w * .016f
    val tile = (w - left - w * .04f - gap * 4) / 5
    COVERS.forEachIndexed { i, c ->
        val x = left + i * (tile + gap); val y = h * .28f
        drawRoundRect(Brush.verticalGradient(listOf(c[0], c[1]), y, y + tile), Offset(x, y), Size(tile, tile), CornerRadius(tile * .08f))
        drawCircle(c[2].copy(alpha = .85f), tile * .2f, Offset(x + tile * .55f, y + tile * .58f))
        drawRoundRect(ink, Offset(x, y + tile + h * .025f), Size(tile * .7f, h * .014f), CornerRadius(h * .007f))
    }
    for (r in 0 until 3) {
        val y = h * (.66f + r * .1f)
        val c = COVERS[(r + 2) % COVERS.size]
        drawRoundRect(Brush.verticalGradient(listOf(c[0], c[1]), y, y + h * .06f), Offset(left, y), Size(h * .06f, h * .06f), CornerRadius(h * .01f))
        drawRoundRect(ink, Offset(left + h * .085f, y + h * .012f), Size(w * .18f, h * .014f), CornerRadius(h * .007f))
        drawRoundRect(ink.copy(alpha = ink.alpha * .6f), Offset(left + h * .085f, y + h * .036f), Size(w * .11f, h * .012f), CornerRadius(h * .006f))
    }
}

/* ── Île ── */

private fun lerpRect(a: Rect, b: Rect, f: Float) = Rect(a.left + (b.left - a.left) * f, a.top + (b.top - a.top) * f, a.right + (b.right - a.right) * f, a.bottom + (b.bottom - a.bottom) * f)

private fun DrawScope.drawIsland(t: Float, texts: PreviewTexts) {
    val w = size.width; val h = size.height
    val s = PreviewTime.stage(t)
    val rest = Rect(Offset(w * .35f, h * .025f), Size(w * .30f, h * .075f))
    val hover = Rect(Offset(w * .25f, h * .025f), Size(w * .50f, h * .17f))
    val full = Rect(Offset.Zero, size)
    val r = if (s <= 1f) lerpRect(rest, hover, s) else lerpRect(hover, full, s - 1f)
    val radius = if (s <= 1f) (rest.height / 2f) + (h * .05f - rest.height / 2f) * s else h * .05f * (2f - s)
    // The pill's soft shadow, then the pill (it becomes the full player's warm field as it opens).
    drawRoundRect(Color.Black.copy(alpha = .18f * (1f - (s - 1f).coerceIn(0f, 1f))), r.topLeft + Offset(0f, h * .012f), r.size, CornerRadius(radius))
    drawRoundRect(Color.Black, r.topLeft, r.size, CornerRadius(radius))
    val open = (s - 1f).coerceIn(0f, 1f)
    if (open > 0f) drawRoundRect(Brush.linearGradient(listOf(Color(0xFF6B4226).copy(alpha = open), Color(0xFF243538).copy(alpha = open)),
        r.topLeft, r.bottomRight), r.topLeft, r.size, CornerRadius(radius))
    val restAlpha = (1f - s * 2f).coerceIn(0f, 1f)
    val hoverAlpha = if (s <= 1f) ((s - .4f) / .6f).coerceIn(0f, 1f) else (1f - (s - 1f) * 3f).coerceIn(0f, 1f)
    val fullAlpha = ((s - 1.55f) / .45f).coerceIn(0f, 1f)
    if (restAlpha > 0f) islandRest(r, t, restAlpha, texts)
    if (hoverAlpha > 0f) islandHover(r, t, hoverAlpha, texts)
    if (fullAlpha > 0f) islandFull(t, fullAlpha, texts)
}

private fun DrawScope.islandRest(r: Rect, t: Float, a: Float, texts: PreviewTexts) {
    val h = r.height
    val cover = h * .62f
    drawCover(Offset(r.left + h * .22f, r.top + (h - cover) / 2), cover, a)
    for (i in 0 until 4) {
        val bar = h * (.18f + .22f * ((sin(t * 40f + i * 1.3f) + 1f) / 2f))
        drawRoundRect(Color(0xFFF2A07B).copy(alpha = a), Offset(r.left + h * .22f + cover + h * .2f + i * h * .11f, r.center.y - bar / 2), Size(h * .06f, bar), CornerRadius(h * .03f))
    }
    drawText(texts.pillTitle, topLeft = Offset(r.left + h * 1.72f, r.center.y - texts.pillTitle.size.height / 2f), alpha = a)
    drawCircle(Color.White.copy(alpha = .9f * a), h * .26f, Offset(r.right - h * .5f, r.center.y))
    pause(Offset(r.right - h * .5f, r.center.y), h * .2f, Color.Black.copy(alpha = a))
}

private fun DrawScope.islandHover(r: Rect, t: Float, a: Float, texts: PreviewTexts) {
    val h = r.height
    val pad = h * .16f
    val cover = h - pad * 2
    drawCover(Offset(r.left + pad, r.top + pad), cover, a)
    val x = r.left + pad * 2 + cover
    drawText(texts.title, topLeft = Offset(x, r.top + pad), alpha = a)
    drawText(texts.artist, topLeft = Offset(x, r.top + pad + texts.title.size.height), alpha = a)
    val barY = r.bottom - pad - h * .06f
    val barW = r.width * .38f
    drawRoundRect(Color.White.copy(alpha = .25f * a), Offset(x, barY), Size(barW, h * .04f), CornerRadius(h * .02f))
    drawRoundRect(Color.White.copy(alpha = a), Offset(x, barY), Size(barW * (.2f + t * .3f), h * .04f), CornerRadius(h * .02f))
    val cx = r.right - h * .9f
    drawCircle(Color.White.copy(alpha = a), h * .26f, Offset(cx, r.center.y))
    pause(Offset(cx, r.center.y), h * .2f, Color.Black.copy(alpha = a))
    next(Offset(cx + h * .5f, r.center.y), h * .16f, Color.White.copy(alpha = a))
    heart(Offset(cx - h * .52f, r.center.y), h * .11f, Color.White.copy(alpha = a))
}

private fun DrawScope.islandFull(t: Float, a: Float, texts: PreviewTexts) {
    val w = size.width; val h = size.height
    // The Canvas, upright on the left, its colours drifting slowly.
    val cw = w * .2f; val ch = cw * 16f / 9f * .78f
    val c = Offset(w * .3f - cw / 2, h * .12f)
    drawRoundRect(Brush.verticalGradient(listOf(Color(0xFFF4C6A5).copy(alpha = a), Color(0xFFE8896B).copy(alpha = a), Color(0xFF2E6E6C).copy(alpha = a)), c.y, c.y + ch),
        c, Size(cw, ch), CornerRadius(w * .015f))
    drawCircle(Color(0xFFF6A07A).copy(alpha = a), cw * .2f, Offset(c.x + cw / 2, c.y + ch * (.56f + .03f * sin(t * 2f * PI.toFloat()))))
    drawText(texts.fullTitle, topLeft = Offset(w * .3f - texts.fullTitle.size.width / 2f, c.y + ch + h * .03f), alpha = a)
    val y = c.y + ch + h * .03f + texts.fullTitle.size.height + h * .05f
    drawRoundRect(Color.White.copy(alpha = .25f * a), Offset(w * .17f, y), Size(w * .26f, h * .008f), CornerRadius(h * .004f))
    drawRoundRect(Color.White.copy(alpha = .9f * a), Offset(w * .17f, y), Size(w * .26f * (.3f + t * .3f), h * .008f), CornerRadius(h * .004f))
    drawCircle(Color.White.copy(alpha = a), h * .045f, Offset(w * .3f, y + h * .08f))
    pause(Offset(w * .3f, y + h * .08f), h * .034f, Color.Black.copy(alpha = a))
    for (d in listOf(-1, 1)) drawCircle(Color.White.copy(alpha = .14f * a), h * .033f, Offset(w * .3f + d * w * .065f, y + h * .08f))
    // The lyrics in their glass panel on the right.
    val panel = Rect(Offset(w * .55f, h * .1f), Size(w * .41f, h * .82f))
    drawRoundRect(Color.White.copy(alpha = .08f * a), panel.topLeft, panel.size, CornerRadius(w * .025f))
    drawRoundRect(Color.White.copy(alpha = .14f * a), panel.topLeft, panel.size, CornerRadius(w * .025f), style = Stroke(1f))
    lyricBars(panel.deflate(w * .03f), t, a, big = false)
}

/* ── Verre ── */

private fun DrawScope.drawGlass(t: Float, dark: Boolean, texts: PreviewTexts) {
    val w = size.width; val h = size.height
    val s = PreviewTime.stage(t)
    val rest = Rect(Offset(w * .25f, h * .855f), Size(w * .52f, h * .11f))
    val lifted = Rect(Offset(w * .24f, h * .84f), Size(w * .54f, h * .12f))
    val full = Rect(Offset.Zero, size)
    val r = if (s <= 1f) lerpRect(rest, lifted, s) else lerpRect(lifted, full, PreviewTime.ease(s - 1f))
    val radius = if (s <= 1f) h * .035f else h * .035f * (2f - s)
    val open = (s - 1f).coerceIn(0f, 1f)
    // A frosted bar over the page (a soft shadow, a light fill, a hairline), warming into the full player's field.
    drawRoundRect(Color.Black.copy(alpha = .12f * (1f - open)), r.topLeft + Offset(0f, h * .015f), r.size, CornerRadius(radius))
    val glass = if (dark) Color(0xFF2C2C30).copy(alpha = .86f) else Color.White.copy(alpha = .82f)
    drawRoundRect(glass, r.topLeft, r.size, CornerRadius(radius))
    if (open > 0f) drawRoundRect(Brush.linearGradient(listOf(Color(0xFF8A6A4E).copy(alpha = open), Color(0xFF4B4466).copy(alpha = open), Color(0xFF8C5B4B).copy(alpha = open)),
        r.topLeft, r.bottomRight), r.topLeft, r.size, CornerRadius(radius))
    drawRoundRect((if (dark) Color.White.copy(alpha = .14f) else Color.Black.copy(alpha = .08f)).copy(alpha = (if (dark) .14f else .08f) * (1f - open)),
        r.topLeft, r.size, CornerRadius(radius), style = Stroke(1f))
    val barAlpha = (1f - open * 3f).coerceIn(0f, 1f)
    val fullAlpha = ((s - 1.5f) / .5f).coerceIn(0f, 1f)
    if (barAlpha > 0f) glassBar(r, t, barAlpha, dark, texts, more = s)
    if (fullAlpha > 0f) glassFull(t, fullAlpha, texts)
}

private fun DrawScope.glassBar(r: Rect, t: Float, a: Float, dark: Boolean, texts: PreviewTexts, more: Float) {
    val h = r.height
    val pad = h * .17f
    val cover = h - pad * 2
    drawCover(Offset(r.left + pad, r.top + pad), cover, a)
    val ink = if (dark) Color.White else Color(0xFF1C1C1E)
    val x = r.left + pad * 2 + cover
    drawText(if (dark) texts.title else texts.darkTitle, topLeft = Offset(x, r.top + pad * .9f), alpha = a)
    drawText(if (dark) texts.artist else texts.darkArtist, topLeft = Offset(x, r.top + pad * .9f + (if (dark) texts.title else texts.darkTitle).size.height), alpha = a)
    val cx = r.right - h * 1.6f
    heart(Offset(cx - h * .55f, r.center.y), h * .1f, ink.copy(alpha = .8f * a))
    pause(Offset(cx, r.center.y), h * .17f, ink.copy(alpha = a))
    next(Offset(cx + h * .45f, r.center.y), h * .14f, ink.copy(alpha = a))
    // Under the pointer it shows the volume too.
    val v = more.coerceIn(0f, 1f) * a
    drawRoundRect(ink.copy(alpha = .2f * v), Offset(cx + h * .8f, r.center.y - h * .02f), Size(h * .55f, h * .04f), CornerRadius(h * .02f))
    drawRoundRect(ink.copy(alpha = .8f * v), Offset(cx + h * .8f, r.center.y - h * .02f), Size(h * .38f, h * .04f), CornerRadius(h * .02f))
    // The progress along the bar's foot.
    drawRoundRect(Color(0xFFD9774B).copy(alpha = a), Offset(r.left + h * .3f, r.bottom - h * .05f), Size((r.width - h * .6f) * (.25f + t * .3f), h * .025f), CornerRadius(h * .012f))
}

private fun DrawScope.glassFull(t: Float, a: Float, texts: PreviewTexts) {
    val w = size.width; val h = size.height
    val cw = w * .2f; val ch = h * .5f
    val c = Offset(w * .1f, h * .1f)
    drawRoundRect(Brush.verticalGradient(listOf(Color(0xFFF2C9A7).copy(alpha = a), Color(0xFFD99A86).copy(alpha = a), Color(0xFF4E4870).copy(alpha = a)), c.y, c.y + ch),
        c, Size(cw, ch), CornerRadius(w * .015f))
    drawCircle(Color(0xFFFBE7C9).copy(alpha = a), cw * .22f, Offset(c.x + cw / 2, c.y + ch * (.62f + .02f * sin(t * 2f * PI.toFloat()))))
    drawText(texts.fullTitle, topLeft = Offset(c.x, c.y + ch + h * .035f), alpha = a)
    drawText(texts.artist, topLeft = Offset(c.x, c.y + ch + h * .035f + texts.fullTitle.size.height), alpha = a)
    val y = c.y + ch + h * .035f + texts.fullTitle.size.height + texts.artist.size.height + h * .05f
    drawRoundRect(Color.White.copy(alpha = .25f * a), Offset(c.x, y), Size(w * .28f, h * .008f), CornerRadius(h * .004f))
    drawRoundRect(Color.White.copy(alpha = .9f * a), Offset(c.x, y), Size(w * .28f * (.25f + t * .3f), h * .008f), CornerRadius(h * .004f))
    val mid = c.x + w * .14f
    pause(Offset(mid, y + h * .08f), h * .04f, Color.White.copy(alpha = a))
    next(Offset(mid + w * .07f, y + h * .08f), h * .03f, Color.White.copy(alpha = a))
    // The lyrics, large, straight on the colour field (no panel), as in the mock-up.
    lyricBars(Rect(Offset(w * .45f, h * .14f), Size(w * .48f, h * .72f)), t, a, big = true)
}

/* ── Shared marks ── */

private fun DrawScope.lyricBars(area: Rect, t: Float, a: Float, big: Boolean) {
    val lines = 7
    val active = ((t * 20f).toInt() % 3) + 2
    val step = area.height / lines
    val widths = floatArrayOf(.82f, .64f, .9f, .7f, .86f, .58f, .76f)
    for (i in 0 until lines) {
        val hgt = step * (if (big) .38f else .3f)
        val on = i == active
        val alpha = (if (on) 1f else if (i < active) .32f else .45f) * a
        drawRoundRect(Color.White.copy(alpha = alpha), Offset(area.left, area.top + i * step + (step - hgt) / 2), Size(area.width * widths[i], hgt), CornerRadius(hgt / 2))
    }
}

private fun DrawScope.drawCover(at: Offset, side: Float, a: Float) {
    drawRoundRect(Brush.verticalGradient(listOf(Color(0xFFF6C39B).copy(alpha = a), Color(0xFFE9876A).copy(alpha = a), Color(0xFF2F6F6E).copy(alpha = a)), at.y, at.y + side),
        at, Size(side, side), CornerRadius(side * .18f))
    drawCircle(Color(0xFFF4936B).copy(alpha = a), side * .2f, Offset(at.x + side / 2, at.y + side * .58f))
}

private fun DrawScope.pause(c: Offset, s: Float, colour: Color) {
    val bw = s * .28f; val bh = s * .9f
    drawRoundRect(colour, Offset(c.x - s * .32f, c.y - bh / 2), Size(bw, bh), CornerRadius(bw / 3))
    drawRoundRect(colour, Offset(c.x + s * .04f, c.y - bh / 2), Size(bw, bh), CornerRadius(bw / 3))
}

private fun DrawScope.next(c: Offset, s: Float, colour: Color) {
    val p = Path().apply { moveTo(c.x - s * .6f, c.y - s * .6f); lineTo(c.x + s * .3f, c.y); lineTo(c.x - s * .6f, c.y + s * .6f); close() }
    drawPath(p, colour)
    drawRoundRect(colour, Offset(c.x + s * .32f, c.y - s * .6f), Size(s * .2f, s * 1.2f), CornerRadius(s * .1f))
}

private fun DrawScope.heart(c: Offset, s: Float, colour: Color) {
    val p = Path().apply {
        moveTo(c.x, c.y + s)
        cubicTo(c.x - s * 1.6f, c.y - s * .1f, c.x - s * .7f, c.y - s * 1.3f, c.x, c.y - s * .35f)
        cubicTo(c.x + s * .7f, c.y - s * 1.3f, c.x + s * 1.6f, c.y - s * .1f, c.x, c.y + s)
        close()
    }
    drawPath(p, colour, style = Stroke(s * .28f))
}
