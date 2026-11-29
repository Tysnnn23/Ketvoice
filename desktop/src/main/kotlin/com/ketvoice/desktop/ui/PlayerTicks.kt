package com.ketvoice.desktop.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.ketvoice.app.data.Track
import com.ketvoice.app.ui.motion.Motion
import kotlin.math.abs
import kotlin.math.sin

/*
 * Windows 2.1: what the players read from `Player`, split so a position tick (four a second) only reaches what shows
 * the time. [NowPlaying] is everything but the position and changes only when the title, the play state or a mode
 * changes; the position is a State read in the draw phase (progress lines, the seek bar) or by the time labels alone.
 */

/** The player's state without its position: a tick leaves it equal, so nothing reading it recomposes. */
@Immutable
data class NowPlaying(
    val track: Track? = null,
    val playing: Boolean = false,
    val durationMs: Long = 0L,
    val shuffle: Boolean = false,
    val repeatOne: Boolean = false,
    val repeatAll: Boolean = false,
    val index: Int = -1,
    val queueSize: Int = 0,
) {
    /** The length shown: the engine's once it knows it, else the catalogue's. */
    val lengthMs: Long get() = durationMs.takeIf { it > 0 } ?: track?.durationMs ?: 0L
    val repeating: Boolean get() = repeatOne || repeatAll

    companion object {
        fun of(s: com.ketvoice.app.player.PlayerUiState) = NowPlaying(s.current, s.isPlaying, s.durationMs, s.shuffle, s.repeatOne, s.repeatAll, s.index, s.queue.size)
    }
}

/** The two halves of the player's state, as the players read them ([LocalPlayerStates]). */
@androidx.compose.runtime.Stable
class PlayerStates(val now: State<NowPlaying>, val position: State<Long>) {
    /** The position for a draw-phase reader. */
    val positionMs: () -> Long = { position.value }
}

/** Splits [player]'s state once for the players under it (the shell provides it). */
@Composable
internal fun rememberPlayerStates(player: PlayerControls): PlayerStates {
    val raw = player.state.collectAsState()
    return remember(raw) { PlayerStates(derivedStateOf { NowPlaying.of(raw.value) }, derivedStateOf { raw.value.positionMs }) }
}

/** The shell's [PlayerStates]; a player shown alone (a preview, a test) makes its own. */
internal val LocalPlayerStates = staticCompositionLocalOf<PlayerStates?> { null }

@Composable
internal fun playerStates(): PlayerStates = LocalPlayerStates.current ?: rememberPlayerStates(LocalPlayer.current)

/** How far [positionMs] is into [lengthMs], 0..1. */
internal fun fractionOf(positionMs: Long, lengthMs: Long): Float = if (lengthMs > 0) (positionMs.toFloat() / lengthMs).coerceIn(0f, 1f) else 0f

/**
 * A time label that recomposes once a second at most (the position's whole seconds), never with the ticks between.
 * [remaining] shows « -m:ss » left of [lengthMs].
 */
@Composable
internal fun TimeLabel(position: () -> Long, lengthMs: Long, style: TextStyle, color: Color, modifier: Modifier = Modifier, remaining: Boolean = false,
                       tag: String? = null) {
    val seconds by remember(lengthMs, remaining) { derivedStateOf { (if (remaining) (lengthMs - position()).coerceAtLeast(0) else position()) / 1000 } }
    KText((if (remaining) "-" else "") + formatTime(seconds * 1000), style.copy(fontFeatureSettings = "tnum"), modifier.let { if (tag != null) it.testTag(tag) else it },
        color = color, translate = false)
}

/** A hairline of progress drawn in the draw phase: a tick redraws it, nothing recomposes. */
internal fun Modifier.progressLine(position: () -> Long, lengthMs: () -> Long, track: Color, fill: Color, thickness: Dp = 2.dp): Modifier = graphicsLayer().drawBehind {
    val y = size.height / 2
    val w = thickness.toPx()
    val f = fractionOf(position(), lengthMs())
    drawLine(track, Offset(0f, y), Offset(size.width, y), w, StrokeCap.Round)
    if (f > 0f) drawLine(fill, Offset(0f, y), Offset(size.width * f, y), w, StrokeCap.Round)
}

/**
 * The seek bar of the players: its fill follows the position in the draw phase; a drag or a click seeks (the drag
 * shows where it will land, the times follow it). [onDrag] hears a scrub start and end.
 */
@Composable
internal fun SeekBar(position: () -> Long, lengthMs: Long, modifier: Modifier = Modifier, color: Color = Color.White, track: Color = color.copy(alpha = .22f),
                     onDrag: (Boolean) -> Unit = {}, touch: Boolean = false, tag: String = "seek") {
    val player = LocalPlayer.current
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    var scrub by remember { mutableStateOf<Float?>(null) }
    var width by remember { mutableFloatStateOf(1f) }
    val active = hovered || scrub != null
    val thick by animateFloatAsState(if (active || touch) 6f else 4f, Motion.Springs.SNAPPY.motion(), label = "seek-thick")
    fun scrubTo(f: Float?) { scrub = f; SeekScrub.current = f?.let { (it * lengthMs).toLong() } }
    val drop: (Float) -> Unit = { f -> player.seekTo((f * lengthMs).toLong()); scrubTo(null); onDrag(false) }
    Box(modifier.height(if (touch) 44.dp else 18.dp).hoverable(source).onSizeChanged { width = it.width.toFloat().coerceAtLeast(1f) }.testTag(tag)
        .pointerInput(lengthMs) { detectTapGestures { o -> drop((o.x / width).coerceIn(0f, 1f)) } }
        .pointerInput(lengthMs) {
            detectDragGestures(
                onDragStart = { o -> onDrag(true); scrubTo((o.x / width).coerceIn(0f, 1f)) },
                onDragEnd = { scrub?.let(drop) },
                onDragCancel = { scrubTo(null); onDrag(false) },
            ) { change, _ -> change.consume(); scrubTo((change.position.x / width).coerceIn(0f, 1f)) }
        }, contentAlignment = Alignment.CenterStart) {
        Canvas(Modifier.fillMaxWidth().height(14.dp).graphicsLayer()) {
            val y = size.height / 2
            val h = thick.dp.toPx()
            val f = scrub ?: fractionOf(position(), lengthMs)
            drawLine(track, Offset(h / 2, y), Offset(size.width - h / 2, y), h, StrokeCap.Round)
            drawLine(color, Offset(h / 2, y), Offset(h / 2 + (size.width - h) * f, y), h, StrokeCap.Round)
            if (active) drawCircle(color, 6.5.dp.toPx(), Offset(h / 2 + (size.width - h) * f, y))
        }
    }
}

/** The position a scrub of the seek bar would land on, while one runs (the time labels show it). */
internal object SeekScrub {
    var current: Long? by mutableStateOf(null)
}

/** Elapsed and remaining time under or beside a seek bar; they follow a scrub. */
@Composable
internal fun SeekTimes(position: () -> Long, lengthMs: Long, style: TextStyle, color: Color, modifier: Modifier = Modifier) {
    val shown: () -> Long = remember(position) { { SeekScrub.current ?: position() } }
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        TimeLabel(shown, lengthMs, style, color, tag = "time-elapsed")
        Box(Modifier.weight(1f))
        TimeLabel(shown, lengthMs, style, color, remaining = true, tag = "time-left")
    }
}

/**
 * The island's small level bars: five strokes that breathe with the music while it plays and settle low on a pause.
 * They move in the draw phase on the frame clock (nothing recomposes), from one shared phase with no allocation per
 * frame; under reduced motion they stay still.
 */
@Composable
internal fun LevelBars(playing: Boolean, color: Color, modifier: Modifier = Modifier, bars: Int = 5, gap: Dp = 2.dp) {
    val clock = remember { mutableFloatStateOf(0f) }
    val level = remember { FloatArray(bars) { .2f } }
    val moving = playing && !Motion.reduced
    LaunchedEffect(moving) {
        // Stopped: a few frames more let the bars settle low, then nothing is drawn again until they move.
        if (!moving) {
            if (Motion.reduced) clock.floatValue = -1f else repeat(40) { n -> withFrameNanos { clock.floatValue = -1f - n } }
            return@LaunchedEffect
        }
        val start = withFrameNanos { it }
        val tick: (Long) -> Unit = { now -> clock.floatValue = (now - start) / 1e9f }
        while (true) withFrameNanos(tick)
    }
    // Its own layer: a frame of the bars redraws them alone, not the pill around them.
    Canvas(modifier.graphicsLayer().testTag("level-bars")) {
        val t = clock.floatValue
        val w = (size.width - gap.toPx() * (bars - 1)) / bars
        for (i in 0 until bars) {
            val target = if (t < 0f) .18f else LevelMotion.height(i, t)
            level[i] += (target - level[i]) * .22f
            val h = (size.height * level[i]).coerceAtLeast(w)
            val x = i * (w + gap.toPx()) + w / 2
            drawLine(color, Offset(x, (size.height + h) / 2 - w / 2), Offset(x, (size.height - h) / 2 + w / 2), w, StrokeCap.Round)
        }
    }
}

/** The bars' heights: two slow sines per bar at different speeds, so they never move in step. */
internal object LevelMotion {
    fun height(i: Int, t: Float): Float {
        val k = i % 5
        return .22f + .78f * abs(sin(t * (2.3f + k * .61f) + k * 1.7f) * sin(t * (1.1f + k * .37f) + k))
    }
}
