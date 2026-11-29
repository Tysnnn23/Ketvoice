package com.ketvoice.desktop.ui

import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.compose.ui.util.lerp
import com.ketvoice.app.data.Track
import com.ketvoice.desktop.ui.glass.GlassBackdrop
import com.ketvoice.desktop.ui.glass.GlassStyle
import com.ketvoice.desktop.ui.glass.glass
import com.ketvoice.desktop.ui.glass.rememberGlassBackdrop
import com.ketvoice.desktop.ui.theme.DeskGlyphs
import com.ketvoice.desktop.ui.theme.Ket27Desk
import com.ketvoice.desktop.ui.theme.LocalKet
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

/*
 * « Verre » (Windows 2.1, the owner's pick): a floating glass bar centred at the bottom of the window (never its whole
 * width) that widens under the pointer, and an Apple-Music-like full player: the artwork's colours drifting behind,
 * the artwork on the left with the title and the controls under it and the synced lyrics large on the right; without
 * lyrics the artwork stays large in the middle.
 */

internal object GlassMetrics {
    val REST_W = 600.dp
    val OPEN_W = 760.dp
    val HEIGHT = 64.dp
    val RADIUS = 20.dp
    const val LINGER_MS = 380L
    const val TOUCH_OPEN_MS = 6_000L

    fun width(open: Float, rest: Dp, wide: Dp): Dp = rest + (wide - rest) * open
}

/** The bar: cover, title and artist, play and next; open, the heart, the volume, the layout's buttons and « … ». */
@Composable
internal fun GlassBar(backdrop: GlassBackdrop?, room: Dp, onOpenPlayer: () -> Unit, modifier: Modifier = Modifier) {
    val ket = LocalKet.current
    val shell = LocalShell.current
    val states = playerStates()
    val now by states.now
    val touch = LocalTouchMode.current
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    val focused by source.collectIsFocusedAsState()
    var tapped by remember { mutableStateOf(false) }
    LaunchedEffect(hovered, focused, tapped, touch) {
        if ((hovered && !touch) || focused || tapped) shell.islandOpen = true
        else { delay(GlassMetrics.LINGER_MS); shell.islandOpen = false }
    }
    LaunchedEffect(tapped) { if (tapped) { delay(GlassMetrics.TOUCH_OPEN_MS); tapped = false } }
    val open = shell.islandOpen && now.track != null
    val rest = min(GlassMetrics.REST_W, room - 24.dp).coerceAtLeast(320.dp)
    val wide = min(GlassMetrics.OPEN_W, room - 24.dp).coerceAtLeast(rest)
    val progress = rememberGlideTo(if (open) 1f else 0f, stiffness = 420f, damping = .8f)
    val extras by remember { derivedStateOf { progress.value > .02f } }
    val openPlayer by rememberUpdatedState(onOpenPlayer)
    val accent = rememberArtAccent(now.track, if (ket.dark) Color(0xFF1C1C1E) else Color.White)
    val shape = RoundedCornerShape(GlassMetrics.RADIUS)
    Box(modifier
        .layout { measurable, _ ->
            val w = GlassMetrics.width(progress.value, rest, wide).roundToPx(); val h = GlassMetrics.HEIGHT.roundToPx()
            val placeable = measurable.measure(Constraints.fixed(w, h))
            layout(w, h) { placeable.place(0, 0) }
        }
        .onGloballyPositioned { shell.islandBounds = it.boundsInRoot(); shell.islandRadius = GlassMetrics.RADIUS.value * it.size.height / GlassMetrics.HEIGHT.value }
        .glassShadow(GlassMetrics.RADIUS, 22.dp)
        .glass(backdrop, GlassMetrics.RADIUS, ket.glassTint, GlassStyle.Island, rim = ket.glassRim)
        .clip(shape)
        .hoverable(source).focusable(interactionSource = source)
        .onKeyEvent { e -> if (e.type == KeyEventType.KeyUp && (e.key == Key.Enter || e.key == Key.NumPadEnter) && now.track != null) { openPlayer(); true } else false }
        .pointerInput(touch) { detectTapGestures { if (touch) tapped = !tapped else if (now.track != null) openPlayer() } }
        .testTag("bar")) {
        Row(Modifier.fillMaxSize().padding(start = 9.dp, end = 12.dp).testTag("glass-bar"), verticalAlignment = Alignment.CenterVertically) {
            GlassBarTrack(now, onOpenPlayer, Modifier.weight(1f))
            if (extras && now.track != null) Row(Modifier.graphicsLayer { alpha = ((progress.value - .25f) / .75f).coerceIn(0f, 1f) },
                verticalAlignment = Alignment.CenterVertically) {
                LikeButton(now.track)
            }
            // At rest play and next; « précédent » joins them once the bar opens (always under a finger).
            if (now.track != null) Transport(now, 42.dp, 34.dp, ket.label, scopeKeys = false, previous = extras || touch)
            if (extras && now.track != null) Row(Modifier.graphicsLayer { alpha = ((progress.value - .25f) / .75f).coerceIn(0f, 1f) },
                verticalAlignment = Alignment.CenterVertically) {
                Spacer(Modifier.width(6.dp))
                VolumeRow(ket.label, width = 84.dp)
                IslandFit.buttons(DeskLayout.barButtons().filter { it != "like" }, wide - 260.dp).forEach { BarButton(it, now.track) }
                PlayerMoreButton(now.track, ket.label.copy(alpha = .86f), size = 32.dp, onLyrics = { shell.toggle("lyrics") }, onQueue = { shell.toggle("queue") })
            }
        }
        if (now.track != null) Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(2.5.dp)
            .progressLine(states.positionMs, { now.lengthMs }, ket.label.copy(alpha = .08f), accent, 2.5.dp).testTag("island-progress"))
    }
}

/** The bar's left part: the cover (a click opens the player) and the title and artist with their marks. */
@Composable
private fun GlassBarTrack(now: NowPlaying, onOpenPlayer: () -> Unit, modifier: Modifier) {
    val ket = LocalKet.current
    val track = now.track
    val menu = LocalMenu.current
    val actions = LocalTrackActions.current
    val loading by LocalPlayer.current.loading.collectAsState()
    val open by rememberUpdatedState(onOpenPlayer)
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        PlayerArt(track, now.playing, 46.dp, 10.dp, Modifier.pointerInput(Unit) { detectTapGestures { open() } }, tag = "lcd-artwork")
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f).then(if (track != null) Modifier.contextMenu(menu) { actions.menu(track) } else Modifier).testTag("lcd")) {
            if (track == null) { KText("Aucune lecture en cours", Ket27Desk.Type.subheadline, color = ket.secondary); return@Column }
            Row(verticalAlignment = Alignment.CenterVertically) {
                KText(track.title, Ket27Desk.Type.subheadline, Modifier.weight(1f, fill = false), weight = FontWeight.SemiBold, translate = false)
                LosslessFor()
                MixMark()
                IslandMarks.all.forEach { androidx.compose.runtime.key(it.id) { it.content() } }
                if (loading) Spinner(Modifier.padding(start = 6.dp).size(14.dp))
            }
            KText(track.artist, Ket27Desk.Type.footnote, color = ket.secondary, translate = false)
        }
    }
}

/** The Lossless or Hi-Res mark from the engine's real format. */
@Composable
internal fun LosslessFor(tint: Color = LocalKet.current.secondary) {
    val format by LocalPlayer.current.format.collectAsState()
    format?.takeIf { it.lossless }?.let { LosslessMark(it.hiRes, tint) }
}

/** The full Verre: the drifting colours, the artwork and its controls, and the lyrics on the right when the title has some. */
@Composable
internal fun GlassFull(onClose: () -> Unit) {
    val states = playerStates()
    val now by states.now
    val track = now.track ?: run { LaunchedEffect(Unit) { onClose() }; return }
    val shell = LocalShell.current
    val unfold = rememberUnfold()
    val backdrop = rememberGlassBackdrop()
    val hasLyrics = rememberHasLyrics(track)
    val lyricsOn = FullPlayerLyrics.shown.value && hasLyrics
    val offline = rememberOffline()
    LaunchedEffect(Unit) { com.ketvoice.desktop.library.StudioContent.touch() }
    Box(Modifier.fillMaxSize().morphFrom({ shell.islandBounds }, { shell.islandRadius }, unfold)
        .swipeDownToClose(LocalTouchMode.current, onClose).testTag("full-player")) {
        FieldGround(track, now.playing, backdrop, veil = .24f)
        OnDark {
            Column(Modifier.fillMaxSize().graphicsLayer { alpha = ((unfold.value - .2f) / .8f).coerceIn(0f, 1f) }.testTag("glass-full")) {
                PlayerTopBar(track, DeskGlyphs.ChevronDown, onClose, lyricsOn, hasLyrics, offline)
                BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                    val layout = GlassLayout.of(maxWidth, maxHeight)
                    val split = rememberGlideTo(if (lyricsOn) 1f else 0f, stiffness = 260f, damping = .9f)
                    val lyricsShown by remember { derivedStateOf { split.value > .01f } }
                    GlassControls(track, now, states, layout.column, Modifier.layout { measurable, constraints ->
                        val placeable = measurable.measure(constraints.copy(minWidth = 0, minHeight = 0))
                        val x = lerp(layout.centreX.toPx(), layout.leftX.toPx(), split.value).roundToInt()
                        layout(constraints.maxWidth, constraints.maxHeight) { placeable.place(x, (constraints.maxHeight - placeable.height) / 2) }
                    })
                    if (lyricsShown) Row(Modifier.fillMaxHeight().padding(start = layout.lyricsX, end = 40.dp, bottom = 24.dp).graphicsLayer {
                        alpha = split.value; translationX = (1f - split.value) * 80.dp.toPx()
                    }.testTag("glass-lyrics")) {
                        CascadeLyrics(track, LyricsLook.Full, Modifier.weight(1f).fillMaxHeight())
                        Box(Modifier.fillMaxHeight().padding(start = 12.dp), contentAlignment = Alignment.Center) { DeskVoiceSlider(track, onDark = true) }
                    }
                }
            }
            Box(Modifier.align(Alignment.TopEnd)) { QueueSideSheet(backdrop, states.positionMs) }
        }
    }
}

/** Where the full Verre puts its column: centred alone, or on the left with the lyrics from [lyricsX]. */
internal class GlassLayout(val column: Dp, val centreX: Dp, val leftX: Dp, val lyricsX: Dp) {
    companion object {
        fun of(width: Dp, height: Dp): GlassLayout {
            val column = minOf(width * .36f, 480.dp, height - 290.dp).coerceAtLeast(240.dp)
            val left = (width * .07f).coerceIn(32.dp, 120.dp)
            return GlassLayout(column, (width - column) / 2, left, left + column + (width * .05f).coerceIn(40.dp, 96.dp))
        }
    }
}

/** The artwork, the title with the heart and « … », the seek bar, the transport, the volume and Ketmix. */
@Composable
private fun GlassControls(track: Track, now: NowPlaying, states: PlayerStates, width: Dp, modifier: Modifier) {
    val player = LocalPlayer.current
    val touch = LocalTouchMode.current
    Column(modifier.width(width)) {
        PlayerArt(track, now.playing, width, 16.dp, Modifier.swipeTitles(touch, { player.next() }, { player.previous() }), shadow = 40.dp, tag = "full-art")
        Spacer(Modifier.height(24.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    KText(track.title, Ket27Desk.Type.title3, Modifier.weight(1f, fill = false), color = Color.White, weight = FontWeight.Bold, translate = false)
                    LosslessFor(Color.White.copy(alpha = .6f))
                    MixMark()
                }
                KText(track.artist, Ket27Desk.Type.subheadline, color = Color.White.copy(alpha = .66f), translate = false)
            }
            LikeButton(track, Color.White.copy(alpha = .86f), size = 36.dp, glyph = 19.dp, tag = "full-like")
            PlayerMoreButton(track, Color.White.copy(alpha = .86f), onLyrics = { FullPlayerLyrics.shown.value = !FullPlayerLyrics.shown.value },
                onQueue = { QueueSheet.open.value = !QueueSheet.open.value }, tag = "full-more")
        }
        Spacer(Modifier.height(14.dp))
        SeekBar(states.positionMs, now.lengthMs, Modifier.fillMaxWidth(), touch = touch)
        SeekTimes(states.positionMs, now.lengthMs, Ket27Desk.Type.caption2, Color.White.copy(alpha = .55f))
        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            ShuffleButton(now, Color.White.copy(alpha = .8f))
            Transport(now, 64.dp, 48.dp, Color.White)
            RepeatButton(now, Color.White.copy(alpha = .8f))
        }
        Spacer(Modifier.height(12.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            VolumeRow(Color.White, Modifier.weight(1f), width = 140.dp)
            KetmixLine(states.positionMs, Color.White)
        }
        FullPlayerSlots.all.forEach { androidx.compose.runtime.key(it.id) { it.content(null, false) } }
    }
}
