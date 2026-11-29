package com.ketvoice.desktop.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.zIndex
import androidx.compose.animation.core.animateFloat
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.geometry.Offset
import androidx.compose.foundation.gestures.detectTapGestures
import com.ketvoice.desktop.ui.glass.glass
import com.ketvoice.desktop.ui.glass.glassSource
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.ketvoice.app.data.AppSettings
import com.ketvoice.app.data.AppText
import com.ketvoice.app.data.Track
import com.ketvoice.app.ui.common.Icon
import com.ketvoice.app.ui.common.KetIcons
import com.ketvoice.app.ui.motion.Motion
import com.ketvoice.app.ui.motion.ReplaceSymbol
import com.ketvoice.app.ui.motion.symbolBounce
import com.ketvoice.desktop.ui.theme.DeskGlyphs
import com.ketvoice.desktop.ui.theme.Ket27Desk
import com.ketvoice.desktop.ui.theme.LocalKet
import kotlin.math.roundToInt

@Composable
fun PlayPause(playing: Boolean, onClick: () -> Unit, size: androidx.compose.ui.unit.Dp, glyph: androidx.compose.ui.unit.Dp, tint: Color = Color.Unspecified,
              filled: Boolean = false) {
    val ket = LocalKet.current
    val (source, hovered) = rememberHover()
    val click by androidx.compose.runtime.rememberUpdatedState(onClick)
    var pressed by remember { mutableStateOf(false) }
    // A press sinks the button; the release bounces it back a little past its size (the bounce of a click).
    val scale by animateFloatAsState(when { pressed -> .86f; hovered && !Motion.reduced -> 1.06f; else -> 1f }, Motion.pressSpring(pressed))
    val ink = if (tint == Color.Unspecified) ket.label else tint
    Tooltip(if (playing) "Pause" else "Lecture") {
        Box(Modifier.size(size).graphicsLayer { scaleX = scale; scaleY = scale }.clip(androidx.compose.foundation.shape.CircleShape)
            .background(when { filled -> ink.copy(alpha = if (hovered) .22f else .14f); hovered -> ket.hover; else -> Color.Transparent })
            .hoverable(source)
            .pointerInput(Unit) { detectTapGestures(onPress = { pressed = true; tryAwaitRelease(); pressed = false }, onTap = { click() }) }
            .keyboardControl(source, androidx.compose.foundation.shape.CircleShape) { click() }
            .testTag("play-pause"), contentAlignment = Alignment.Center) {
            ReplaceSymbol(if (playing) KetIcons.Pause else KetIcons.Play, AppText.t(if (playing) "Pause" else "Lecture"), ink, Modifier.size(glyph))
        }
    }
}

@Composable
internal fun LosslessMark(hiRes: Boolean, tint: Color = LocalKet.current.secondary, large: Boolean = false, tag: String = "lossless-badge") {
    val style = if (large) Ket27Desk.Type.caption else Ket27Desk.Type.caption2.copy(fontSize = Ket27Desk.Type.caption2.fontSize * .82f)
    Box(Modifier.padding(start = if (large) 0.dp else 6.dp).border(.8.dp, tint, RoundedCornerShape(if (large) 4.dp else 3.dp))
        .padding(horizontal = if (large) 5.dp else 3.dp, vertical = if (large) 1.dp else 0.dp).testTag(tag)) {
        KText(if (hiRes) "Hi-Res" else "Lossless", style, color = tint, translate = false, weight = FontWeight.SemiBold)
    }
}

/** Position, a thin bar, remaining time. [onDrag] hears when a scrub starts and ends (the island stays open meanwhile). */
@Composable
fun Seek(positionMs: Long, durationMs: Long, compact: Boolean, color: Color = Color.Unspecified, secondary: Color = Color.Unspecified,
         onDrag: (Boolean) -> Unit = {}) {
    val ket = LocalKet.current
    val player = LocalPlayer.current
    var scrub by remember { mutableStateOf<Float?>(null) }
    val fraction = scrub ?: if (durationMs > 0) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
    val shownPos = scrub?.let { (it * durationMs).toLong() } ?: positionMs
    val c2 = if (secondary == Color.Unspecified) ket.secondary else secondary
    val style = (if (compact) Ket27Desk.Type.caption2.copy(fontWeight = FontWeight.Medium) else Ket27Desk.Type.caption)
        .copy(fontFeatureSettings = "tnum")
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        KText(formatTime(shownPos), style, Modifier.width(if (compact) 36.dp else 44.dp), color = c2, translate = false)
        ThinSlider(fraction, { if (scrub == null) onDrag(true); scrub = it }, Modifier.weight(1f),
            onDone = { player.seekTo((it * durationMs).toLong()); scrub = null; onDrag(false) }, tag = "seek",
            color = color, track = if (color == Color.Unspecified) Color.Unspecified else color.copy(alpha = .25f))
        KText("-" + formatTime((durationMs - shownPos).coerceAtLeast(0)), style, Modifier.width(if (compact) 40.dp else 48.dp).padding(start = 6.dp),
            color = c2, translate = false)
    }
}

internal fun Modifier.androidxPosition(onPos: (IntOffset) -> Unit) = onGloballyPositioned {
    val p = it.positionInWindow(); onPos(IntOffset(p.x.toInt(), p.y.toInt()))
}

/* ── Right panels ── */

/** « À suivre » (drag the grip to reorder) and « Historique ». */
@Composable
fun QueuePanel() {
    val ket = LocalKet.current
    val player = LocalPlayer.current
    val raw = player.state.collectAsState()
    // The queue's parts only: the position ticks four times a second and must not recompose the list.
    val state by remember(raw) { androidx.compose.runtime.derivedStateOf { raw.value.copy(positionMs = 0L) } }
    val history by LocalLibrary.current.history.collectAsState()
    val upcoming = state.queue.withIndex().drop(state.index + 1)
    LazyColumn(Modifier.fillMaxSize().testTag("panel:queue"), contentPadding = androidx.compose.foundation.layout.PaddingValues(12.dp)) {
        state.current?.let { cur ->
            item("now-h") { KText("En cours de lecture", Ket27Desk.Type.headline, Modifier.padding(start = 6.dp, top = 6.dp, bottom = 6.dp)) }
            item("now") { CompactTrackRow(cur, state.queue, state.index, Modifier.fillMaxWidth()) }
        }
        item("next-h") { KText("À suivre", Ket27Desk.Type.headline, Modifier.padding(start = 6.dp, top = 16.dp, bottom = 6.dp)) }
        if (upcoming.isEmpty()) item("next-empty") { KText("Rien à suivre", Ket27Desk.Type.footnote, Modifier.padding(6.dp), color = ket.secondary) }
        itemsIndexed(upcoming, key = { _, e -> state.queueEntryIds.getOrNull(e.index) ?: "${e.index}-${e.value.id}" }) { _, e ->
            ReorderableRow(e.value, e.index, state.queue, onMove = { from, to -> player.moveQueue(from, to) }, onRemove = { player.removeAt(e.index) },
                bounds = (state.index + 1)..state.queue.lastIndex)
        }
        if (history.isNotEmpty()) {
            item("hist-h") { KText("Historique", Ket27Desk.Type.headline, Modifier.padding(start = 6.dp, top = 20.dp, bottom = 6.dp)) }
            itemsIndexed(history.take(30), key = { i, t -> "h$i-${t.id}" }) { i, t -> CompactTrackRow(t, history, i, Modifier.fillMaxWidth()) }
        }
    }
}

@Composable
private fun ReorderableRow(track: Track, index: Int, queue: List<Track>, onMove: (Int, Int) -> Unit, onRemove: () -> Unit, bounds: IntRange) {
    val ket = LocalKet.current
    var dy by remember { mutableFloatStateOf(0f) }
    var dragging by remember { mutableStateOf(false) }
    val rowPx = with(androidx.compose.ui.platform.LocalDensity.current) { 56.dp.toPx() }
    val lift by animateFloatAsState(if (dragging) 1.02f else 1f, Motion.Springs.SNAPPY.motion())
    val (source, hovered) = rememberHover()
    Row(Modifier.fillMaxWidth().graphicsLayer { translationY = dy; scaleX = lift; scaleY = lift; shadowElevation = if (dragging) 12f else 0f }
        .zIndexIf(dragging).clip(RoundedCornerShape(8.dp)).background(if (dragging) ket.raised else Color.Transparent)
        .hoverable(source).testTag("queue:${track.id}"), verticalAlignment = Alignment.CenterVertically) {
        CompactTrackRow(track, queue, index, Modifier.weight(1f))
        if (hovered) KetIconButton(KetIcons.Close, "Retirer de la file d'attente", onRemove, size = 26.dp, glyph = 12.dp)
        Box(Modifier.size(28.dp).pointerInput(index) {
            detectDragGestures(
                onDragStart = { dragging = true },
                onDragEnd = {
                    val to = (index + (dy / rowPx).roundToInt()).coerceIn(bounds.first, bounds.last.coerceAtLeast(bounds.first))
                    dragging = false; dy = 0f
                    if (to != index) onMove(index, to)
                },
                onDragCancel = { dragging = false; dy = 0f },
            ) { change, amount -> change.consume(); dy += amount.y }
        }.testTag("grip:${track.id}"), contentAlignment = Alignment.Center) {
            Icon(DeskGlyphs.Grip, AppText.t("Réordonner"), Modifier.size(14.dp), tint = ket.tertiary)
        }
    }
}

private fun Modifier.zIndexIf(on: Boolean) = if (on) zIndex(1f) else this

/* ── Full-window player ── */

/**
 * The full player's lyrics switch, kept while the app runs (Windows 2.1: on, so a title with lyrics shows them; L or
 * the bar's button hides them).
 */
object FullPlayerLyrics { val shown = mutableStateOf(true) }
