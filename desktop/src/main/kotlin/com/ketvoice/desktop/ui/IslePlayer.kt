package com.ketvoice.desktop.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.skiaPaint
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.composed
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
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.compose.ui.util.lerp
import com.ketvoice.app.data.Track
import com.ketvoice.app.ui.motion.Motion
import com.ketvoice.desktop.ui.glass.GlassBackdrop
import com.ketvoice.desktop.ui.glass.GlassStyle
import com.ketvoice.desktop.ui.glass.glass
import com.ketvoice.desktop.ui.glass.glassSource
import com.ketvoice.desktop.ui.glass.rememberGlassBackdrop
import com.ketvoice.desktop.ui.theme.DeskGlyphs
import com.ketvoice.desktop.ui.theme.Ket27Desk
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

/*
 * « Île » (Windows 2.1, the owner's pick): a black pill docked at the top centre of the window, which springs wider
 * under the pointer, and whose shape morphs into the full player when it is clicked: the artwork centred with a
 * soft reflection, the controls as a row of round glass buttons, the lyrics in a frosted panel that slides in from
 * the right while the artwork moves aside. Échap or the chevron folds it back into the pill.
 */

internal object IsleMetrics {
    val REST_W = 280.dp
    val REST_H = 38.dp
    /** In the touch layout the pill at rest is taller, so its play button is a finger's target. */
    val TOUCH_REST_W = 312.dp
    val TOUCH_REST_H = 52.dp
    val OPEN_W = 640.dp
    val OPEN_H = 104.dp
    val OPEN_R = 32.dp
    /** From the window's top. */
    val TOP = 10.dp
    /** How long the pill stays open after the pointer left it. */
    const val LINGER_MS = 380L
    /** In the touch layout, how long a tapped-open pill stays open untouched. */
    const val TOUCH_OPEN_MS = 6_000L

    fun restWidth(touch: Boolean): Dp = if (touch) TOUCH_REST_W else REST_W
    fun restHeight(touch: Boolean): Dp = if (touch) TOUCH_REST_H else REST_H
    fun width(open: Float, openWidth: Dp, touch: Boolean = false): Dp = lerp(restWidth(touch), openWidth, open)
    fun height(open: Float, touch: Boolean = false): Dp = lerp(restHeight(touch), OPEN_H, open)
    fun radius(open: Float, touch: Boolean = false): Dp = lerp(restHeight(touch) / 2, OPEN_R, open)

    private fun lerp(a: Dp, b: Dp, t: Float): Dp = a + (b - a) * t
}

/** The pill: at rest, and open under the pointer (or the keyboard's focus, or a tap in the touch layout). */
@Composable
internal fun IslePill(room: Dp, onOpenPlayer: () -> Unit, modifier: Modifier = Modifier) {
    val shell = LocalShell.current
    val states = playerStates()
    val now by states.now
    val touch = LocalTouchMode.current
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    val focused by source.collectIsFocusedAsState()
    var dragging by remember { mutableStateOf(false) }
    var tapped by remember { mutableStateOf(false) }
    LaunchedEffect(hovered, focused, dragging, tapped, touch) {
        if ((hovered && !touch) || focused || dragging || tapped) shell.islandOpen = true
        else { delay(IsleMetrics.LINGER_MS); shell.islandOpen = false }
    }
    LaunchedEffect(tapped) { if (tapped) { delay(IsleMetrics.TOUCH_OPEN_MS); tapped = false } }
    val open = shell.islandOpen && now.track != null
    val openWidth = min(IsleMetrics.OPEN_W, room - 24.dp).coerceAtLeast(IsleMetrics.REST_W)
    val progress = rememberGlideTo(if (open) 1f else 0f, stiffness = 420f, damping = .74f)
    val showOpen by remember { derivedStateOf { progress.value > .02f } }
    val showRest by remember { derivedStateOf { progress.value < .7f } }
    val accent = rememberArtAccent(now.track, Color.Black)
    val openPlayer by rememberUpdatedState(onOpenPlayer)
    OnDark {
        Box(modifier.padding(top = IsleMetrics.TOP)
            .layout { measurable, _ ->
                val p = progress.value
                val w = IsleMetrics.width(p, openWidth, touch).roundToPx(); val h = IsleMetrics.height(p, touch).roundToPx()
                val placeable = measurable.measure(Constraints.fixed(w, h))
                layout(w, h) { placeable.place(0, 0) }
            }
            .onGloballyPositioned { shell.islandBounds = it.boundsInRoot() }
            .pillSurface { IsleMetrics.radius(progress.value, touch).toPx().also { shell.islandRadius = it } }
            .hoverable(source).focusable(interactionSource = source)
            .onKeyEvent { e -> if (e.type == KeyEventType.KeyUp && (e.key == Key.Enter || e.key == Key.NumPadEnter) && now.track != null) { openPlayer(); true } else false }
            .pointerInput(touch) {
                detectTapGestures { if (touch) tapped = !tapped else if (now.track != null) openPlayer() }
            }
            .testTag("bar")) {
            if (showRest) IsleRest(now, states, accent, Modifier.graphicsLayer { alpha = (1f - progress.value * 1.8f).coerceIn(0f, 1f) },
                shared = !open, onOpenPlayer = onOpenPlayer)
            if (showOpen) IsleOpen(now, states, accent, openWidth, Modifier.graphicsLayer { alpha = ((progress.value - .3f) / .7f).coerceIn(0f, 1f) },
                shared = open, onDrag = { dragging = it }, onOpenPlayer = onOpenPlayer)
        }
    }
}

/**
 * The pill's black, its soft shadow and the clip of what is in it, drawn with one path and one paint for its whole
 * life (the size and the corners change while it springs; nothing is allocated per frame).
 */
@Composable
private fun Modifier.pillSurface(radius: androidx.compose.ui.unit.Density.() -> Float): Modifier {
    val path = remember { Path() }
    val shadow = remember {
        androidx.compose.ui.graphics.Paint().apply {
            skiaPaint.apply {
                color = Color.Black.copy(alpha = .38f).toArgb()
                maskFilter = org.jetbrains.skia.MaskFilter.makeBlur(org.jetbrains.skia.FilterBlurMode.NORMAL, 14f)
            }
        }
    }
    return drawWithContent {
        val r = radius().coerceAtMost(size.minDimension / 2f)
        drawIntoCanvas { it.drawRoundRect(0f, 8f, size.width, size.height + 8f, r, r, shadow) }
        path.reset()
        path.addRoundRect(RoundRect(0f, 0f, size.width, size.height, CornerRadius(r)))
        clipPath(path) {
            drawRect(Color.Black)
            this@drawWithContent.drawContent()
        }
    }
}

/** At rest: the cover, the level bars, the title, the time, play-pause and the thin line of progress along its foot. */
@Composable
private fun IsleRest(now: NowPlaying, states: PlayerStates, accent: Color, modifier: Modifier, shared: Boolean, onOpenPlayer: () -> Unit) {
    val player = LocalPlayer.current
    val loading by player.loading.collectAsState()
    val track = now.track
    val touch = LocalTouchMode.current
    val play = if (touch) PlayerTouch.MIN_TARGET else 26.dp
    Box(modifier.size(IsleMetrics.restWidth(touch), IsleMetrics.restHeight(touch)).testTag("island-pill")) {
        Row(Modifier.fillMaxSize().padding(start = 7.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            if (track == null) {
                Spacer(Modifier.width(6.dp)); IdleNote(Color.White.copy(alpha = .6f))
                KText("Rien en lecture", Ket27Desk.Type.footnote, Modifier.padding(start = 10.dp), color = Color.White.copy(alpha = .6f))
                return@Row
            }
            PlayerArt(track, now.playing, if (touch) 34.dp else 24.dp, 7.dp, Modifier.tapOpens(onOpenPlayer), sharedKey = if (shared) "np:cover" else "np:cover-rest", tag = "lcd-artwork")
            Spacer(Modifier.width(9.dp))
            if (loading) Spinner(Modifier.size(14.dp)) else LevelBars(now.playing, accent, Modifier.size(18.dp, 14.dp))
            Spacer(Modifier.width(9.dp))
            Box(Modifier.weight(1f).testTag("lcd")) { KText(track.title, Ket27Desk.Type.footnote, color = Color.White, weight = FontWeight.SemiBold, translate = false) }
            // Marks from features (e.g. a Ketogether room) stay visible on the pill at rest, not only under the pointer.
            IslandMarks.all.forEach { androidx.compose.runtime.key(it.id) { it.content() } }
            Spacer(Modifier.width(8.dp))
            TimeLabel(states.positionMs, now.lengthMs, Ket27Desk.Type.caption2, Color.White.copy(alpha = .7f))
            Spacer(Modifier.width(6.dp))
            Box(Modifier.size(play).clip(CircleShape).background(Color.White.copy(alpha = .14f)), contentAlignment = Alignment.Center) {
                PlayPause(now.playing, { player.toggle() }, play, play * .46f, tint = Color.White)
            }
        }
        if (track != null) Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(start = 18.dp, end = play + 14.dp, bottom = 3.dp).height(2.dp)
            .progressLine(states.positionMs, { now.lengthMs }, Color.White.copy(alpha = .14f), accent).testTag("island-progress"))
    }
}

/** Open: the cover, title, artist and album, the seek bar; the heart, the transport, the layout's buttons and « … ». */
@Composable
private fun IsleOpen(now: NowPlaying, states: PlayerStates, accent: Color, width: Dp, modifier: Modifier, shared: Boolean, onDrag: (Boolean) -> Unit,
                     onOpenPlayer: () -> Unit) {
    val track = now.track ?: return
    val player = LocalPlayer.current
    val shell = LocalShell.current
    val loading by player.loading.collectAsState()
    val menu = LocalMenu.current
    val actions = LocalTrackActions.current
    Row(modifier.size(width, IsleMetrics.OPEN_H).padding(start = 14.dp, end = 14.dp).testTag("island-open"), verticalAlignment = Alignment.CenterVertically) {
        PlayerArt(track, now.playing, 76.dp, 14.dp, Modifier.tapOpens(onOpenPlayer), sharedKey = if (shared) "np:cover" else "np:cover-open", tag = "lcd-artwork")
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f).contextMenu(menu) { actions.menu(track) }.tapOpens(onOpenPlayer).testTag("lcd")) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                KText(track.title, Ket27Desk.Type.subheadline, Modifier.weight(1f, fill = false), color = Color.White, weight = FontWeight.SemiBold, translate = false)
                Spacer(Modifier.width(8.dp))
                if (loading) Spinner(Modifier.size(12.dp)) else LevelBars(now.playing, accent, Modifier.size(14.dp, 12.dp), gap = 1.5.dp)
                LosslessFor(Color.White.copy(alpha = .6f))
                MixMark()
                IslandMarks.all.forEach { androidx.compose.runtime.key(it.id) { it.content() } }
            }
            KText(listOf(track.artist, track.album).filter { it.isNotBlank() }.joinToString(" · "), Ket27Desk.Type.footnote,
                color = Color.White.copy(alpha = .62f), translate = false)
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                TimeLabel(states.positionMs, now.lengthMs, Ket27Desk.Type.caption2, Color.White.copy(alpha = .6f))
                SeekBar(states.positionMs, now.lengthMs, Modifier.weight(1f).padding(horizontal = 8.dp), color = Color.White, onDrag = onDrag,
                    touch = LocalTouchMode.current)
                TimeLabel(states.positionMs, now.lengthMs, Ket27Desk.Type.caption2, Color.White.copy(alpha = .6f), remaining = true)
            }
        }
        Spacer(Modifier.width(12.dp))
        LikeButton(track, Color.White.copy(alpha = .86f))
        IsleTransport(now)
        IslandFit.buttons(DeskLayout.barButtons().filter { it != "like" }, width - 220.dp).forEach { BarButton(it, track, Color.White.copy(alpha = .86f)) }
        PlayerMoreButton(track, Color.White.copy(alpha = .86f), size = 32.dp, onLyrics = { shell.toggle("lyrics") }, onQueue = { shell.toggle("queue") })
    }
}

/** The transport of the open pill: the play button a white disc with a dark glyph. */
@Composable
private fun IsleTransport(now: NowPlaying) {
    val player = LocalPlayer.current
    Row(verticalAlignment = Alignment.CenterVertically) {
        KetIconButton(DeskGlyphs.Previous, "Précédent", { player.previous() }, Modifier.magnetic().testTag("previous"), size = hit(36.dp), glyph = 19.dp, tint = Color.White)
        WhitePlay(now.playing, 46.dp)
        KetIconButton(DeskGlyphs.Next, "Suivant", { player.next() }, Modifier.magnetic().testTag("next"), size = hit(36.dp), glyph = 19.dp, tint = Color.White)
    }
}

/** Play-pause on a white disc (the Île's main button). */
@Composable
internal fun WhitePlay(playing: Boolean, size: Dp) {
    val player = LocalPlayer.current
    Box(Modifier.size(hit(size)), contentAlignment = Alignment.Center) {
        Box(Modifier.size(size).clip(CircleShape).background(Color.White).magnetic(), contentAlignment = Alignment.Center) {
            PlayPause(playing, { player.toggle() }, size, size * .44f, tint = Color.Black)
        }
    }
}

/** A tap that opens the full player (the cover, the title), leaving the other gestures to what is under it. */
private fun Modifier.tapOpens(onOpen: () -> Unit): Modifier = composed {
    val open by rememberUpdatedState(onOpen)
    pointerInput(Unit) { detectTapGestures { open() } }
}

/** The full Île: the pill's black opening into the cover's colours, the stage in the middle, the lyrics panel on the right. */
@Composable
internal fun IsleFull(onClose: () -> Unit) {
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
        FieldGround(track, now.playing, backdrop)
        // The pill's black, fading out as its shape opens into the window.
        Box(Modifier.fillMaxSize().drawBehind { drawRect(Color.Black, alpha = (1f - (unfold.value - .3f) / .5f).coerceIn(0f, 1f)) })
        OnDark {
            // What is inside drops in from the pill as it opens.
            Column(Modifier.fillMaxSize().graphicsLayer {
                val p = unfold.value
                alpha = ((p - .25f) / .75f).coerceIn(0f, 1f); translationY = -(1f - p) * 36.dp.toPx()
            }.testTag("isle-full")) {
                PlayerTopBar(track, DeskGlyphs.ChevronUp, onClose, lyricsOn, hasLyrics, offline)
                BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                    val panel = IsleLayout.panelWidth(maxWidth)
                    val side = IsleLayout.artSide(maxWidth, maxHeight, panel)
                    val shift = rememberGlideTo(if (lyricsOn) 1f else 0f)
                    IsleStage(track, now, states, side, Modifier.align(Alignment.Center).offset {
                        IntOffset((-(panel + IsleLayout.GAP).toPx() / 2f * shift.value).roundToInt(), 0)
                    })
                    IsleLyricsPanel(track, backdrop, lyricsOn, panel, Modifier.align(Alignment.CenterEnd))
                }
            }
            Box(Modifier.align(Alignment.TopEnd)) { QueueSideSheet(backdrop, states.positionMs) }
        }
    }
}

/** The measures of the full Île, by the room under its bar. */
internal object IsleLayout {
    val GAP = 28.dp

    /** The lyrics panel: about 38 % of the window, between 340 and 560 dp. */
    fun panelWidth(width: Dp): Dp = (width * .38f).coerceIn(340.dp, 560.dp)

    /** The artwork: as large as the room under it leaves for the title and the controls, at most 420 dp, never under the panel. */
    fun artSide(width: Dp, height: Dp, panel: Dp): Dp =
        minOf(height - 300.dp, 420.dp, width - panel - GAP * 2 - 80.dp).coerceAtLeast(160.dp)
}

/** The cover's colours slowly drifting under a veil (the glass of the lyrics panel and the queue sheet bends them). */
@Composable
internal fun FieldGround(track: Track, playing: Boolean, backdrop: GlassBackdrop, veil: Float = .30f) {
    val colors = rememberCoverColors(CoverSources.track(track))
    val ground = androidx.compose.ui.graphics.lerp(colors?.first ?: Color(0xFF2C2C2E), Color.Black, .45f)
    Box(Modifier.fillMaxSize().background(ground).glassSource(backdrop)) {
        CoverFlowBackground(CoverSources.track(track), playing)
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = veil)))
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = .12f), Color.Transparent, Color.Black.copy(alpha = .34f)))))
    }
}

/** The stage: the artwork and its reflection, the title, the seek bar, the round glass buttons, the volume and Ketmix. */
@Composable
private fun IsleStage(track: Track, now: NowPlaying, states: PlayerStates, side: Dp, modifier: Modifier) {
    val player = LocalPlayer.current
    val touch = LocalTouchMode.current
    val width = maxOf(side, 520.dp)
    Column(modifier.width(width), horizontalAlignment = Alignment.CenterHorizontally) {
        val still = rememberPlayerCanvas(track) == null
        Box(Modifier.size(side)) {
            // The still cover's reflection; none under a Canvas (it would not move with it).
            if (decorative && still) ArtReflection(track, side, 22.dp, Modifier.offset { IntOffset(0, (side + 8.dp).roundToPx()) })
            PlayerArt(track, now.playing, side, 22.dp, Modifier.swipeTitles(touch, { player.next() }, { player.previous() }), shadow = 36.dp, tag = "full-art")
        }
        Spacer(Modifier.height(28.dp))
        KText(track.title, Ket27Desk.Type.title2, color = Color.White, translate = false, weight = FontWeight.Bold)
        KText(listOf(track.artist, track.album).filter { it.isNotBlank() }.joinToString(" · "), Ket27Desk.Type.subheadline,
            Modifier.padding(top = 2.dp), color = Color.White.copy(alpha = .66f), translate = false)
        Spacer(Modifier.height(16.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            TimeLabel(states.positionMs, now.lengthMs, Ket27Desk.Type.caption, Color.White.copy(alpha = .6f), Modifier.width(44.dp))
            SeekBar(states.positionMs, now.lengthMs, Modifier.weight(1f), touch = touch)
            TimeLabel(states.positionMs, now.lengthMs, Ket27Desk.Type.caption, Color.White.copy(alpha = .6f), Modifier.width(48.dp).padding(start = 8.dp), remaining = true)
        }
        Spacer(Modifier.height(14.dp))
        IsleButtons(track, now)
        Spacer(Modifier.height(14.dp))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            VolumeRow(Color.White, width = 110.dp)
            KetmixLine(states.positionMs, Color.White)
            KetmixSwitch()
        }
        FullPlayerSlots.all.forEach { androidx.compose.runtime.key(it.id) { it.content(null, false) } }
    }
}

/** The row of round glass buttons: heart, shuffle, previous, play (a white disc), next, repeat, lyrics. */
@Composable
private fun IsleButtons(track: Track, now: NowPlaying) {
    val player = LocalPlayer.current
    val well = hit(44.dp)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        RoundWell(well) { LikeButton(track, Color.White, size = well, glyph = 18.dp, tag = "full-like") }
        RoundWell(well) { ShuffleButton(now, Color.White, well) }
        RoundWell(hit(52.dp)) {
            KetIconButton(DeskGlyphs.Previous, "Précédent", { player.previous() }, Modifier.testTag("previous"), size = hit(52.dp), glyph = 22.dp, tint = Color.White)
        }
        WhitePlay(now.playing, 72.dp)
        RoundWell(hit(52.dp)) {
            KetIconButton(DeskGlyphs.Next, "Suivant", { player.next() }, Modifier.testTag("next"), size = hit(52.dp), glyph = 22.dp, tint = Color.White)
        }
        RoundWell(well) { RepeatButton(now, Color.White, well) }
        RoundWell(well) { PlayerMoreButton(track, Color.White, size = well, onLyrics = { FullPlayerLyrics.shown.value = !FullPlayerLyrics.shown.value },
            onQueue = { QueueSheet.open.value = !QueueSheet.open.value }, tag = "full-more") }
    }
}

/** The lyrics in a frosted panel that slides in from the right, the voice level at its side. */
@Composable
private fun IsleLyricsPanel(track: Track, backdrop: GlassBackdrop, shown: Boolean, width: Dp, modifier: Modifier) {
    AnimatedVisibility(shown, modifier.fillMaxHeight(),
        enter = if (Motion.reduced) fadeIn(androidx.compose.animation.core.snap()) else slideInHorizontally(Motion.Springs.SHEET.spec()) { it / 2 } + fadeIn(Motion.Springs.SMOOTH.spec()),
        exit = if (Motion.reduced) fadeOut(androidx.compose.animation.core.snap()) else slideOutHorizontally(Motion.Springs.DISMISS.spec()) { it / 2 } + fadeOut(Motion.Springs.DISMISS.spec())) {
        Row(Modifier.width(width).fillMaxHeight().padding(end = 24.dp, bottom = 24.dp, top = 4.dp).glassShadow(28.dp, 22.dp)
            .glass(backdrop, 28.dp, Color.Black.copy(alpha = .22f), GlassStyle.Panel, rim = Color.White.copy(alpha = .18f))
            .padding(start = 22.dp, end = 8.dp, top = 14.dp).testTag("isle-lyrics")) {
            CascadeLyrics(track, LyricsLook.Full, Modifier.weight(1f).fillMaxHeight())
            Box(Modifier.fillMaxHeight().padding(start = 6.dp), contentAlignment = Alignment.Center) { DeskVoiceSlider(track, onDark = true) }
        }
    }
}
