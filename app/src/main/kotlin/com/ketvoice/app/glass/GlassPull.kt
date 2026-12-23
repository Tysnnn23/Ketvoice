package com.ketvoice.app.glass

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import com.ketvoice.app.ui.motion.Motion
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.tanh

/**
 * A floating glass button gives under the finger like a drop: dragged, it leans towards it, stretches along the pull
 * and thins across it, then swings back once on release. The numbers, apart so they can be checked without a screen.
 */
internal object GlassPull {
    /** The most a glass leans, as a share of its smaller side, however far the finger goes. */
    const val LEAN = .16f
    const val STRETCH = .12f

    data class Shape(val dx: Float, val dy: Float, val scaleX: Float, val scaleY: Float)
    val REST = Shape(0f, 0f, 1f, 1f)

    /** How a glass of [width] × [height] stands with the finger [x], [y] pixels away from where it came down. */
    fun shape(x: Float, y: Float, width: Float, height: Float): Shape {
        val side = minOf(width, height)
        val far = hypot(x, y)
        if (!far.isFinite() || far < .01f || side <= 0f) return REST
        val pull = tanh(far / (side * 1.6f))
        val ux = x / far; val uy = y / far
        // Along the pull it grows, across it shrinks by the same share, so the drop keeps about its size.
        val s = STRETCH * pull * (abs(ux) - abs(uy))
        return Shape(ux * pull * LEAN * side, uy * pull * LEAN * side, 1f + s, 1f - s)
    }
}

/** Lets a glass control lean and stretch towards the finger that drags it ([GlassPull]); observes, never consumes. */
@Composable
internal fun Modifier.liquidPull(enabled: Boolean = true): Modifier {
    if (!enabled || Motion.reduced) return this
    val scope = rememberCoroutineScope()
    val pull = remember { Animatable(Offset.Zero, Offset.VectorConverter) }
    return pointerInput(Unit) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            while (true) {
                val change = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id } ?: break
                if (!change.pressed) break
                val to = change.position - down.position
                scope.launch { pull.animateTo(to, spring(dampingRatio = .8f, stiffness = 900f)) }
            }
            if (pull.value != Offset.Zero || pull.isRunning)
                scope.launch { pull.animateTo(Offset.Zero, spring(dampingRatio = GlassMotion.RELEASE_DAMPING, stiffness = 320f)) }
        }
    }.graphicsLayer {
        val s = GlassPull.shape(pull.value.x, pull.value.y, size.width, size.height)
        translationX = s.dx; translationY = s.dy; scaleX = s.scaleX; scaleY = s.scaleY
    }
}
