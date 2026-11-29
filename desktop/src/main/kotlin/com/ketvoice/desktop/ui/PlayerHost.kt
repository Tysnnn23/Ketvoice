package com.ketvoice.desktop.ui

import androidx.compose.animation.EnterExitState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import com.ketvoice.app.data.Track
import com.ketvoice.app.ui.common.Icon
import com.ketvoice.app.ui.common.KetIcons
import com.ketvoice.app.ui.motion.Motion
import com.ketvoice.desktop.ui.theme.DeskGlyphs
import com.ketvoice.desktop.ui.theme.Ket27Desk

/*
 * What both player styles of Windows 2.1 need around them: the morph of the mini player into the full player, the
 * full player's top bar, the volume row and the touch gesture that closes it.
 */

/**
 * How far the full player has unfolded out of the mini player, 0..1, on the shared transition's spring (1 at once
 * without a transition: reduced motion, tests). Read it in the draw and layout phases only.
 */
@Composable
internal fun rememberUnfold(): State<Float> {
    val scope = LocalPlayerScope.current ?: return remember { mutableStateOf(1f) }
    return scope.transition.animateFloat({ spring(dampingRatio = .86f, stiffness = 320f) }, label = "unfold") {
        if (it == EnterExitState.Visible) 1f else 0f
    }
}

/**
 * The full player's outline morphing out of the mini player: it grows from the mini player's place and shape
 * ([ShellState.islandBounds], its corner [fromRadius]) to the whole window as [progress] runs, and folds back into it
 * on the way out. Only the clip changes, in the draw phase, with one path for the whole morph.
 */
@Composable
internal fun Modifier.morphFrom(bounds: () -> Rect, fromRadius: () -> Float, progress: State<Float>): Modifier {
    val path = remember { Path() }
    return drawWithContent {
        val p = progress.value
        val from = bounds()
        if (p >= .999f || from.isEmpty || Motion.reduced) { drawContent(); return@drawWithContent }
        val rect = Unfold.rect(from, Rect(Offset.Zero, size), p)
        path.reset()
        path.addRoundRect(RoundRect(rect, CornerRadius(Unfold.radius(fromRadius(), p, Unfold.FLIGHT_RADIUS.toPx()))))
        clipPath(path) { this@drawWithContent.drawContent() }
    }
}

/** The arithmetic of [morphFrom]. */
internal object Unfold {
    fun rect(from: Rect, to: Rect, p: Float) = Rect(lerp(from.left, to.left, p), lerp(from.top, to.top, p), lerp(from.right, to.right, p), lerp(from.bottom, to.bottom, p))

    /** The mini player's corners at the start, square at the end. */
    fun radius(start: Float, p: Float) = start * (1f - p).coerceIn(0f, 1f)

    /** On the way the outline stays rounded (up to [flight] at mid-course) and is square only on arrival. */
    fun radius(start: Float, p: Float, flight: Float): Float = maxOf(radius(start, p), flight * kotlin.math.sin(Math.PI.toFloat() * p.coerceIn(0f, 1f)))

    val FLIGHT_RADIUS = 28.dp
}

/**
 * The full player's bar: the chevron that folds it back ([closeIcon], « Réduire »), what it plays from in the middle,
 * and on the right the devices, the compact player, full screen, the lyrics and the queue toggles and « … ».
 */
@Composable
internal fun PlayerTopBar(track: Track, closeIcon: androidx.compose.ui.graphics.vector.ImageVector, onClose: () -> Unit, lyricsOn: Boolean, hasLyrics: Boolean,
                          offline: Boolean, modifier: Modifier = Modifier) {
    val ink = Color.White
    Box(modifier.fillMaxWidth().height(64.dp).padding(horizontal = 16.dp)) {
        Box(Modifier.align(Alignment.CenterStart)) {
            KetIconButton(closeIcon, "Réduire", onClose, Modifier.testTag("close-player"), size = hit(40.dp), glyph = 20.dp, tint = ink)
        }
        Column(Modifier.align(Alignment.Center).padding(horizontal = 220.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            KText("En cours de lecture", Ket27Desk.Type.caption2.copy(letterSpacing = Ket27Desk.Type.eyebrow.letterSpacing), color = ink.copy(alpha = .55f))
            KText(track.album.ifBlank { track.artist }, Ket27Desk.Type.footnote, color = ink.copy(alpha = .9f), weight = FontWeight.SemiBold, translate = false)
        }
        Row(Modifier.align(Alignment.CenterEnd), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            if (offline) OfflineChip()
            DevicesButton()
            MiniPlayerButton(ink.copy(alpha = .82f), size = hit(36.dp))
            KetIconButton(DeskGlyphs.EnterFullScreen, "Plein écran", { PlayerFullScreen.on.value = true }, Modifier.testTag("enter-fullscreen"),
                size = hit(36.dp), glyph = 17.dp, tint = ink.copy(alpha = .82f))
            KetIconButton(KetIcons.Lyrics, if (hasLyrics) "Paroles" else "Aucune parole pour ce titre", { FullPlayerLyrics.shown.value = !FullPlayerLyrics.shown.value },
                Modifier.testTag("full-lyrics"), size = hit(36.dp), glyph = 17.dp, active = lyricsOn, enabled = hasLyrics, tint = ink.copy(alpha = .82f))
            KetIconButton(DeskGlyphs.Queue, "File d'attente", { QueueSheet.open.value = !QueueSheet.open.value }, Modifier.testTag("full-queue"),
                size = hit(36.dp), glyph = 17.dp, active = QueueSheet.open.value, tint = ink.copy(alpha = .82f))
            PlayerMoreButton(track, ink.copy(alpha = .82f))
        }
    }
}

/** « Hors ligne » in the full player's bar while the catalogue cannot be reached (downloads still play). */
@Composable
private fun OfflineChip() {
    Row(Modifier.padding(end = 8.dp).clip(RoundedCornerShape(10.dp)).padding(horizontal = 4.dp).testTag("player-offline"), verticalAlignment = Alignment.CenterVertically) {
        Icon(KetIcons.Wifi, null, Modifier.size(13.dp), tint = Color.White.copy(alpha = .6f))
        KText("Hors ligne", Ket27Desk.Type.caption, Modifier.padding(start = 5.dp), color = Color.White.copy(alpha = .7f))
    }
}

/** Whether the catalogue answers, asked when the full player opens and every 30 s while it is open. */
@Composable
internal fun rememberOffline(): Boolean {
    val catalog = LocalCatalog.current
    val offline by produceState(false, catalog) {
        while (true) {
            value = !runCatching { catalog.online() }.getOrDefault(true)
            kotlinx.coroutines.delay(30_000)
        }
    }
    return offline
}

/** The volume: a mute toggle and a thin slider. */
@Composable
internal fun VolumeRow(tint: Color, modifier: Modifier = Modifier, width: Dp = 120.dp) {
    val player = LocalPlayer.current
    val volume by player.volume.collectAsState()
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        KetIconButton(if (volume <= 0f) DeskGlyphs.Mute else DeskGlyphs.Volume, "Volume", { player.setVolume(if (volume > 0f) 0f else 1f) },
            size = hit(30.dp), glyph = 15.dp, tint = tint.copy(alpha = .7f))
        ThinSlider(volume, { player.setVolume(it) }, Modifier.width(width), tag = "full-volume", color = tint, track = tint.copy(alpha = .22f))
    }
}

/** In the touch layout, a swipe down over the full player folds it back (past [PlayerSwipe.CLOSE_DP]). */
internal fun Modifier.swipeDownToClose(touch: Boolean, onClose: () -> Unit): Modifier = if (!touch) this else pointerInput(Unit) {
    var travelled = 0f
    detectVerticalDragGestures(onDragStart = { travelled = 0f }, onDragEnd = { if (PlayerSwipe.closes(travelled / density)) onClose() }) { change, dy ->
        change.consume(); travelled += dy
    }
}

internal object PlayerSwipe {
    const val CLOSE_DP = 120f
    fun closes(dyDp: Float): Boolean = dyDp >= CLOSE_DP
}

/** A value gliding on a spring toward [target], read in the layout or draw phase (nothing recomposes as it moves). */
@Composable
internal fun rememberGlideTo(target: Float, stiffness: Float = 300f, damping: Float = .86f): State<Float> {
    val value = remember { Animatable(target) }
    LaunchedEffect(target) {
        if (Motion.reduced) value.snapTo(target) else value.animateTo(target, spring(dampingRatio = damping, stiffness = stiffness))
    }
    return value.asState()
}

/** A small music note for the mini players with nothing playing. */
@Composable
internal fun IdleNote(tint: Color, size: Dp = 14.dp) = Icon(KetIcons.Music, null, Modifier.size(size), tint = tint)
