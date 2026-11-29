package com.ketvoice.desktop.ui

import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.animateDecay
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.exponentialDecay
import androidx.compose.animation.core.spring
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.ketvoice.app.ui.common.Icon
import com.ketvoice.app.ui.common.KetIcons
import com.ketvoice.app.ui.motion.Motion
import com.ketvoice.desktop.platform.TouchSignals
import com.ketvoice.desktop.ui.theme.LocalKet
import kotlinx.coroutines.launch
import kotlin.math.abs

/*
 * The touch layout of the shell (Windows 2.1): the flag and its sprung progress for the pages, the pointer watch that
 * tells touch use from the mouse, the swipe back from the window's left edge, drag scrolling for touch screens Windows
 * reports as a mouse, and the tap-or-hold of rows and cards. The sizes themselves are [TouchSizes].
 */

/** Provides [LocalTouchMode] and [LocalTouchProgress] from [TouchMode.active] (or [forced]), and text a little larger. */
@Composable
internal fun ProvideTouchLayout(forced: Boolean? = null, content: @Composable () -> Unit) {
    val on = forced ?: TouchMode.active.value
    val progress by animateFloatAsState(if (on) 1f else 0f,
        if (Motion.reduced) androidx.compose.animation.core.snap() else spring(dampingRatio = .9f, stiffness = 260f), label = "touch-layout")
    val density = LocalDensity.current
    val scale = 1f + (TouchSizes.TEXT_SCALE - 1f) * progress
    CompositionLocalProvider(LocalTouchMode provides on, LocalTouchProgress provides progress,
        LocalDensity provides if (scale == 1f) density else Density(density.density, density.fontScale * scale), content = content)
}

/** Watches every pointer event of the window (never consuming it) for [TouchSignals]: a finger or a pen, or the mouse. */
internal fun Modifier.touchSignals(): Modifier = pointerInput(Unit) {
    awaitPointerEventScope {
        while (true) {
            val e = awaitPointerEvent(PointerEventPass.Initial)
            val type = e.changes.firstOrNull()?.type ?: continue
            if (type == PointerType.Touch || type == PointerType.Stylus) TouchSignals.pointer(true)
            else if (type == PointerType.Mouse && e.type == androidx.compose.ui.input.pointer.PointerEventType.Move) TouchSignals.pointer(false)
        }
    }
}

/** The swipe back from the left edge: how far the finger has pulled, 0 at rest. */
internal object EdgeSwipe {
    /** Where a swipe may start, from the window's left edge. */
    val EDGE = 22.dp
    /** How far it must go to the right to go back. */
    val TRIGGER = 96.dp

    var pull by mutableFloatStateOf(0f)

    /** A swipe of [dx], [dy] (pixels) goes back when it is long enough and mostly sideways. */
    fun goesBack(dx: Float, dy: Float, trigger: Float): Boolean = dx >= trigger && abs(dy) < dx * .75f
}

/** In the touch layout, a finger drawn from the window's left edge to the right goes back a page. */
internal fun Modifier.edgeSwipeBack(nav: Navigator): Modifier = composed {
    val touch = LocalTouchMode.current
    if (!touch) return@composed this
    val back by rememberUpdatedState(nav)
    pointerInput(Unit) {
        val edge = EdgeSwipe.EDGE.toPx()
        val trigger = EdgeSwipe.TRIGGER.toPx()
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            if (down.position.x > edge || !back.canGoBack) return@awaitEachGesture
            var dx = 0f; var dy = 0f
            var swiping = false
            while (true) {
                val e = awaitPointerEvent(PointerEventPass.Initial)
                val c = e.changes.firstOrNull { it.id == down.id } ?: break
                dx = c.position.x - down.position.x; dy = c.position.y - down.position.y
                if (!swiping && dx > viewConfiguration.touchSlop && abs(dy) < dx) swiping = true
                if (swiping) { c.consume(); EdgeSwipe.pull = (dx / trigger).coerceIn(0f, 1.3f) }
                if (!c.pressed) break
            }
            if (swiping && EdgeSwipe.goesBack(dx, dy, trigger)) back.back()
            EdgeSwipe.pull = 0f
        }
    }
}

/** The round glass mark that follows a swipe back from the edge, a chevron that fills as it gets there. */
@Composable
internal fun BoxScope.EdgeSwipeHint() {
    val pull = EdgeSwipe.pull
    if (pull <= 0f) return
    val ket = LocalKet.current
    val ready = pull >= 1f
    val shown = (pull * 1.6f).coerceAtMost(1f)
    // From under the window's edge to about a thumb's width in, filling with the accent once letting go goes back.
    Box(Modifier.align(Alignment.CenterStart).offset { IntOffset((-48 + 140 * pull.coerceAtMost(1f)).dp.roundToPx(), 0) }
        .size(48.dp).graphicsLayer { alpha = shown; val s = .7f + .3f * shown; scaleX = s; scaleY = s }
        .shadow(16.dp, CircleShape).clip(CircleShape)
        .background(if (ready) ket.accent else ket.raised).border(.5.dp, ket.hairline, CircleShape).testTag("edge-swipe"), contentAlignment = Alignment.Center) {
        Icon(KetIcons.ArrowLeft, null, Modifier.size(20.dp), tint = if (ready) androidx.compose.ui.graphics.Color.White else ket.label)
    }
}

/**
 * In the touch layout, a press and drag scrolls [state] with a fling, also for a pointer Windows reports as the mouse
 * (a touch screen without touch input in Java); Compose already scrolls real touch pointers itself.
 */
fun Modifier.touchDragScroll(state: ScrollableState, horizontal: Boolean = false): Modifier = composed {
    if (!LocalTouchMode.current) return@composed this
    val scope = rememberCoroutineScope()
    pointerInput(state, horizontal) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            if (down.type == PointerType.Touch) return@awaitEachGesture
            val tracker = VelocityTracker()
            tracker.addPosition(down.uptimeMillis, down.position)
            var total = 0f
            var dragging = false
            while (true) {
                val e = awaitPointerEvent()
                val c = e.changes.firstOrNull { it.id == down.id } ?: break
                if (!c.pressed) break
                val d = c.positionChange().let { if (horizontal) it.x else it.y }
                total += d
                if (!dragging && abs(total) > viewConfiguration.touchSlop) dragging = true
                if (dragging) { state.dispatchRawDelta(-d); c.consume(); tracker.addPosition(c.uptimeMillis, c.position) }
            }
            if (!dragging) return@awaitEachGesture
            val v = tracker.calculateVelocity().let { if (horizontal) it.x else it.y }
            if (Motion.reduced || abs(v) < 50f) return@awaitEachGesture
            scope.launch {
                state.scroll {
                    var last = 0f
                    AnimationState(0f, -v).animateDecay(exponentialDecay()) { scrollBy(value - last); last = value }
                }
            }
        }
    }
}

/**
 * A row or a card: a click (or a tap) runs [onTap]; in the touch layout a long press opens [items] as the window's menu
 * at the element's centre ([items] null: nothing on a long press).
 */
@OptIn(ExperimentalFoundationApi::class)
internal fun Modifier.tapOrHold(onTap: () -> Unit, menu: MenuState, items: (() -> List<MenuItem>)?): Modifier = composed {
    val centre = remember { arrayOf(Offset.Zero) }
    val tap by rememberUpdatedState(onTap)
    val hold: (() -> Unit)? = items?.let { list -> { menu.open(list(), IntOffset(centre[0].x.toInt(), centre[0].y.toInt())) } }
    onGloballyPositioned { centre[0] = it.positionInWindow() + Offset(it.size.width / 2f, it.size.height / 2f) }
        .combinedClickable(onClick = { tap() }, onLongClick = hold)
}

/** Settings › Windows › « Écran tactile »: « Disposition tactile » (Automatique, Toujours, Jamais). */
object TouchSettings {
    fun register() = SettingsSections.register(SettingsSections.Section("touch", "Écran tactile", after = "Windows",
        rows = listOf("Disposition tactile")) { TouchCard() })

    @Composable
    private fun TouchCard() {
        val ket = LocalKet.current
        SettingsCard {
            ChoiceRow("Disposition tactile", TouchMode.preference.value.ordinal, TouchPreference.entries.map { it.label }, "touch-layout") {
                TouchMode.setPreference(TouchPreference.entries[it])
            }
            KText("En automatique, la fenêtre passe en disposition tactile quand Windows est en mode tablette ou que vous touchez l'écran.",
                com.ketvoice.desktop.ui.theme.Ket27Desk.Type.footnote, Modifier.padding(horizontal = 16.dp, vertical = 10.dp), color = ket.secondary, maxLines = 3)
        }
    }
}
