package com.ketvoice.desktop.ui

import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.EnterExitState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.ketvoice.app.data.MediaOverrides
import com.ketvoice.app.data.Track
import com.ketvoice.app.ui.common.Icon
import com.ketvoice.app.ui.common.KetIcons
import com.ketvoice.desktop.ui.theme.LocalKet

/**
 * The title's artwork in a player (Windows 2.1): always the cover's square, at [side], with its rounded corners; the
 * Canvas, when the title has one and Canvas are on, plays inside that same square ([SquareCanvas]) and nowhere else.
 * The cover is decoded at the square's pixels. It is the shared element [sharedKey] of the player's side
 * ([LocalPlayerScope]): it flies between the mini player and the full player. The side leaving a transition stops its
 * video at once, so two never decode together for long.
 */
@Composable
internal fun PlayerArt(track: Track?, playing: Boolean, side: Dp, radius: Dp, modifier: Modifier = Modifier, shadow: Dp = 0.dp,
                       sharedKey: String = "np:cover", tag: String = "player-art", canvas: Boolean = true) {
    val ket = LocalKet.current
    val scope = LocalPlayerScope.current
    val leaving = scope.leaving()
    val shape = RoundedCornerShape(radius)
    val path = if (canvas && track != null) rememberPlayerCanvas(track) else null
    val shadowed = if (shadow > 0.dp) Modifier.shadow(shadow, shape, ambientColor = Color.Black.copy(alpha = .35f), spotColor = Color.Black.copy(alpha = .45f))
        else Modifier
    Box(modifier.size(side).shared(sharedKey, scope).then(shadowed).clip(shape).background(ket.card).testTag(tag), contentAlignment = Alignment.Center) {
        val url = CoverSources.track(track)
        val image = rememberCover(url, pixelsOf(side))
        if (image != null) Image(image, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, filterQuality = FilterQuality.High)
        else Icon(KetIcons.Music, null, tint = ket.tertiary, modifier = Modifier.size((side * .34f).coerceIn(10.dp, 64.dp)))
        if (path != null && track != null) SquareCanvas(path, playing && !leaving, MediaOverrides.playerFrame(track))
    }
}

/** True on the side of a shared transition that is going away. */
private fun AnimatedVisibilityScope?.leaving(): Boolean = this?.transition?.targetState == EnterExitState.PostExit

/**
 * The soft reflection under the Île's artwork: the still cover turned upside down, fading out within [depth] of its
 * height. One offscreen layer, drawn again only when the cover changes.
 */
@Composable
internal fun ArtReflection(track: Track?, side: Dp, radius: Dp, modifier: Modifier = Modifier, depth: Float = .28f, strength: Float = .16f) {
    val image = rememberCover(CoverSources.track(track), pixelsOf(side))
    if (image == null) return
    Box(modifier.size(side, side * depth).clip(RoundedCornerShape(bottomStart = radius, bottomEnd = radius)).testTag("art-reflection")
        .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
        .drawWithContent {
            drawContent()
            drawRect(Brush.verticalGradient(listOf(Color.Black.copy(alpha = strength), Color.Transparent)), blendMode = BlendMode.DstIn)
        }) {
        Image(image, null, Modifier.size(side).graphicsLayer { scaleY = -1f },
            contentScale = ContentScale.Crop, filterQuality = FilterQuality.Medium)
    }
}

/**
 * In touch mode, a swipe across the artwork changes the title: to the left the next, to the right the previous
 * (past [ArtSwipe.THRESHOLD_DP]). Off the touch layout it does nothing.
 */
internal fun Modifier.swipeTitles(touch: Boolean, onNext: () -> Unit, onPrevious: () -> Unit): Modifier =
    if (!touch) this else this.then(Modifier.pointerInput(Unit) {
        var travelled = 0f
        detectHorizontalDragGestures(
            onDragStart = { travelled = 0f },
            onDragEnd = { ArtSwipe.decide(travelled / density)?.let { if (it > 0) onPrevious() else onNext() } },
        ) { change, dx -> change.consume(); travelled += dx }
    })

/** The swipe of [swipeTitles]: which way it went far enough, or null. */
internal object ArtSwipe {
    const val THRESHOLD_DP = 64f
    /** +1 for a swipe to the right (previous), -1 to the left (next), null when too short. */
    fun decide(dxDp: Float): Int? = when {
        dxDp >= THRESHOLD_DP -> 1
        dxDp <= -THRESHOLD_DP -> -1
        else -> null
    }
}
