package com.ketvoice.app.ui.common

import androidx.compose.ui.draw.drawBehind
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ketvoice.app.theme.Ket27
import com.ketvoice.app.theme.LocalTheme

/**
 * The large title of a root page as iOS 27 hands it over while the page scrolls (Ket 27): the large
 * one shrinks and clears, a small one takes its place in the bar over the page's faded edge. Every
 * value is read in a layer, so scrolling never recomposes the page for it.
 */
internal object ScrollTitle {
    /** 0 while the large title is whole, 1 once the list has scrolled [handoverPx] (or past its first item). */
    fun collapse(firstIndex: Int, firstOffsetPx: Int, handoverPx: Float): Float = when {
        firstIndex > 0 -> 1f
        handoverPx <= 0f -> 0f
        else -> (firstOffsetPx / handoverPx).coerceIn(0f, 1f)
    }

    /** How small the large title gets just before it hands over: four fifths of its size. */
    const val SHRUNK = .8f

    /** The bar closes over the page in the first half of the hand-over, so the small title never lies on a picture. */
    fun bar(collapse: Float): Float = ease(collapse / .5f)
    fun label(collapse: Float): Float = ease((collapse - .4f) / .55f)
    private fun ease(t: Float): Float = (if (t.isFinite()) t.coerceIn(0f, 1f) else 0f).let { it * it * (3f - 2f * it) }
}

/** The large title shrinks toward its leading edge and clears as [collapse] goes from 0 to 1. */
internal fun Modifier.shrinkingTitle(collapse: () -> Float): Modifier = graphicsLayer {
    val c = collapse().coerceIn(0f, 1f)
    val scale = 1f - (1f - ScrollTitle.SHRUNK) * c
    scaleX = scale; scaleY = scale
    transformOrigin = TransformOrigin(0f, 1f)
    alpha = 1f - c
}

/**
 * The small title of the bar, shown as the large one leaves, over the hard scroll edge of iOS 27: one uniform bar in
 * the page's colour, closed by a hairline, once content passes under it. It takes no touch.
 */
@Composable
internal fun ScrollEdgeTitle(title: String, collapse: () -> Float, modifier: Modifier = Modifier, tag: String = "scroll-edge-title",
                             localize: Boolean = true,
                             /** Room kept clear on each side for the bar's buttons, so the title never runs under them. */
                             sidePadding: androidx.compose.ui.unit.Dp = 112.dp,
                             /** Lowers the title onto the centre line of a bar drawn a little below the status bar. */
                             textTop: androidx.compose.ui.unit.Dp = 0.dp) {
    val theme = LocalTheme.current
    val shown by remember { derivedStateOf { collapse() > .01f } }
    if (!shown) return
    val whole by remember { derivedStateOf { collapse() > .98f } }
    Box(modifier.fillMaxWidth().drawBehind {
            val cover = ScrollTitle.bar(collapse())
            drawRect(theme.background.copy(alpha = cover))
            val line = .5.dp.toPx().coerceAtLeast(1f)
            drawRect(theme.onBackground.copy(alpha = (if (theme.isDark) .16f else .11f) * cover), androidx.compose.ui.geometry.Offset(0f, size.height - line),
                androidx.compose.ui.geometry.Size(size.width, line))
        }
        .testTag(tag)) {
        Text(title, color = theme.onBackground, style = Ket27.Type.headline, maxLines = 1, overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center, localize = localize,
            modifier = Modifier.graphicsLayer { alpha = ScrollTitle.label(collapse()) }.fillMaxWidth().statusBarsPadding().padding(top = textTop, bottom = 4.dp).height(48.dp)
                .wrapContentHeight(Alignment.CenterVertically).padding(horizontal = sidePadding)
                .then(if (whole) Modifier.semantics { heading() } else Modifier.clearAndSetSemantics {}))
    }
}
