package com.ketvoice.desktop.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.ketvoice.app.data.AppSettings
import com.ketvoice.app.data.Track
import com.ketvoice.app.theme.CoverLegibility
import com.ketvoice.app.ui.common.Icon
import com.ketvoice.app.ui.common.KetIcons
import com.ketvoice.app.ui.motion.Motion
import com.ketvoice.desktop.ketmix.DesktopAutomix
import com.ketvoice.desktop.ui.glass.GlassBackdrop
import com.ketvoice.desktop.ui.glass.GlassStyle
import com.ketvoice.desktop.ui.glass.glass
import com.ketvoice.desktop.ui.theme.DeskGlyphs
import com.ketvoice.desktop.ui.theme.Ket27Desk
import com.ketvoice.desktop.ui.theme.KetColors
import com.ketvoice.desktop.ui.theme.LocalKet

/*
 * Pieces both player styles of Windows 2.1 share: white ink over dark surfaces, the cover's accent, the transport,
 * the « … » menu, the Ketmix line and the queue as a side sheet.
 */

/** [content] in the dark palette (white words, light hover wells) whatever the window's theme: the Île's black and the full players' colour fields. */
@Composable
internal fun OnDark(content: @Composable () -> Unit) {
    val accent = LocalKet.current.accent
    val dark = remember(accent) { KetColors.of(dark = true, accent = accent) }
    CompositionLocalProvider(LocalKet provides dark, LocalContentColor provides Color.White, content = content)
}

/** The cover's own colour made readable on [ground] (the level bars, the progress), or the window's accent while it loads. */
@Composable
internal fun rememberArtAccent(track: Track?, ground: Color): Color {
    val fallback = LocalKet.current.accent
    val colors = rememberCoverColors(CoverSources.track(track)) ?: return fallback
    return remember(colors, ground) { CoverLegibility.readableAccent(colors.second, ground, ground, minimum = 3f) }
}

/** The previous / play-pause / next group of a player, sized for [big] (the play button) and touch. */
@Composable
internal fun Transport(now: NowPlaying, big: Dp, side: Dp, tint: Color = Color.White, filledPlay: Boolean = false, scopeKeys: Boolean = true,
                       modifier: Modifier = Modifier, previous: Boolean = true) {
    val player = LocalPlayer.current
    val scope = if (scopeKeys) LocalPlayerScope.current else null
    val enabled = now.track != null
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        if (previous) KetIconButton(DeskGlyphs.Previous, "Précédent", { player.previous() }, Modifier.shared("np:prev", scope).magnetic().testTag("previous"),
            size = hit(side), glyph = side * .56f, tint = tint, enabled = enabled)
        Box(Modifier.shared("np:play", scope).magnetic()) { PlayPause(now.playing, { player.toggle() }, hit(big), big * .5f, tint = tint, filled = filledPlay) }
        KetIconButton(DeskGlyphs.Next, "Suivant", { player.next() }, Modifier.shared("np:next", scope).magnetic().testTag("next"),
            size = hit(side), glyph = side * .56f, tint = tint, enabled = enabled)
    }
}

/** Shuffle with its pop. */
@Composable
internal fun ShuffleButton(now: NowPlaying, tint: Color, size: Dp = 36.dp, modifier: Modifier = Modifier) {
    val player = LocalPlayer.current
    val pop = rememberPop(now.shuffle)
    KetIconButton(KetIcons.Shuffle, "Lecture aléatoire", { player.setShuffle(!now.shuffle) }, active = now.shuffle, tint = tint, size = hit(size),
        glyph = size * .47f, modifier = modifier.graphicsLayer { scaleX = pop.value; scaleY = pop.value }.testTag("shuffle"))
}

/** Repeat: off, all, one, with its pop. */
@Composable
internal fun RepeatButton(now: NowPlaying, tint: Color, size: Dp = 36.dp, modifier: Modifier = Modifier) {
    val player = LocalPlayer.current
    val pop = rememberPop(now.repeating)
    KetIconButton(if (now.repeatOne) DeskGlyphs.RepeatOne else DeskGlyphs.Repeat, "Répéter", {
        when { now.repeatOne -> player.setRepeat(false, false); now.repeatAll -> player.setRepeat(true, false); else -> player.setRepeat(false, true) }
    }, active = now.repeating, tint = tint, size = hit(size), glyph = size * .47f,
        modifier = modifier.graphicsLayer { scaleX = pop.value; scaleY = pop.value }.testTag("repeat"))
}

/**
 * The players' « … »: the player's own entries (lyrics, queue, the mini-lecteur, full screen, the audio output) above
 * the title's menu (Settings › Disposition's order, with its nested « Ajouter à une playlist »). The menu is glass,
 * grows out of the button and is driven by the keyboard (arrows, Enter, Escape; → opens a submenu).
 */
@Composable
internal fun PlayerMoreButton(track: Track?, tint: Color, size: Dp = 36.dp, onLyrics: (() -> Unit)? = null, onQueue: (() -> Unit)? = null,
                              tag: String = "player-more") {
    val menu = LocalMenu.current
    val actions = LocalTrackActions.current
    val chosen by com.ketvoice.desktop.audio.DesktopOutput.chosen.collectAsState()
    val at = remember { arrayOf(androidx.compose.ui.geometry.Offset.Zero, androidx.compose.ui.geometry.Offset.Zero) }
    Box(Modifier.onGloballyPositioned { at[0] = it.positionInWindow(); at[1] = androidx.compose.ui.geometry.Offset(it.size.width.toFloat(), it.size.height.toFloat()) }) {
        KetIconButton(KetIcons.More, "Plus d'options", {
            val t = track ?: return@KetIconButton
            val items = PlayerMenu.items(onLyrics, onQueue, outputMenu(chosen)) + listOf(MenuItem("-")) + actions.menu(t)
            val below = IntOffset((at[0].x + at[1].x - 240).toInt(), (at[0].y + at[1].y + 6).toInt())
            menu.open(items, below, from = IntOffset((at[0].x + at[1].x / 2).toInt(), (at[0].y + at[1].y / 2).toInt()), glass = true)
        }, Modifier.testTag(tag), size = hit(size), glyph = size * .5f, tint = tint, enabled = track != null)
    }
}

/** The player's own part of its « … » menu. */
internal object PlayerMenu {
    fun items(onLyrics: (() -> Unit)?, onQueue: (() -> Unit)?, outputs: List<MenuItem>): List<MenuItem> = listOfNotNull(
        onLyrics?.let { MenuItem("Paroles", KetIcons.Lyrics, "player-lyrics", action = it) },
        onQueue?.let { MenuItem("File d'attente", DeskGlyphs.Queue, "player-queue", action = it) },
        MenuItem("Mini-lecteur", DeskGlyphs.Compact, "player-compact") { MiniPlayer.toggle() },
        MenuItem("Plein écran", DeskGlyphs.EnterFullScreen, "player-fullscreen") { PlayerFullScreen.on.value = true },
        if (outputs.isEmpty()) null else MenuItem("Sortie audio", DeskGlyphs.Output, "player-output", children = outputs),
    )
}

/**
 * Ketmix's line in the players: « Ketmix · Mélange dans 0:42 » while a transition waits, « Préparation du mix… »,
 * « Mix en cours »; just « Ketmix » when it is on and has nothing planned; nothing when it is off. The countdown
 * reads the position for itself (once a second).
 */
@Composable
internal fun KetmixLine(position: () -> Long, tint: Color, modifier: Modifier = Modifier) {
    if (!AppSettings.automix.value) return
    val ui by DesktopAutomix.ui.collectAsState()
    Row(modifier.testTag("ketmix-line"), verticalAlignment = Alignment.CenterVertically) {
        Icon(DeskGlyphs.Ketmix, null, Modifier.size(12.dp), tint = LocalKet.current.accent)
        KText("Ketmix", Ket27Desk.Type.footnote, Modifier.padding(start = 6.dp), color = tint, weight = FontWeight.SemiBold, translate = false)
        val words = when (ui.phase) {
            DesktopAutomix.Phase.Preparing -> "Préparation du mix…"
            DesktopAutomix.Phase.Mixing -> "Mix en cours"
            DesktopAutomix.Phase.Ready -> if (ui.atMs >= 0) "Mélange dans" else "Transition prête"
            DesktopAutomix.Phase.Idle -> null
        } ?: return@Row
        KText(" · ", Ket27Desk.Type.footnote, color = tint.copy(alpha = .6f), translate = false)
        KText(words, Ket27Desk.Type.footnote, color = tint.copy(alpha = .78f))
        if (ui.phase == DesktopAutomix.Phase.Ready && ui.atMs >= 0) {
            val at = ui.atMs
            TimeLabel({ (at - position()).coerceAtLeast(0) }, 0L, Ket27Desk.Type.footnote, tint.copy(alpha = .78f), Modifier.padding(start = 4.dp))
        }
    }
}

/** Whether the full player's queue sheet is open (Q, its button); it closes with the full player. */
internal object QueueSheet {
    val open = mutableStateOf(false)
}

/**
 * « File d'attente » as a side sheet over the full player: frosted glass from the right edge, with what plays, what
 * follows (drag the grip to reorder, × to remove), the history and the Ketmix line. One blur for the whole sheet.
 */
@Composable
internal fun QueueSideSheet(backdrop: GlassBackdrop?, position: () -> Long, modifier: Modifier = Modifier) {
    val open = QueueSheet.open.value
    AnimatedVisibility(open, modifier.fillMaxHeight(),
        enter = if (Motion.reduced) fadeIn(androidx.compose.animation.core.snap()) else slideInHorizontally(Motion.Springs.SHEET.spec()) { it } + fadeIn(),
        exit = if (Motion.reduced) fadeOut(androidx.compose.animation.core.snap()) else slideOutHorizontally(Motion.Springs.DISMISS.spec()) { it } + fadeOut()) {
        val shape = RoundedCornerShape(26.dp)
        Column(Modifier.width(380.dp).fillMaxHeight().padding(top = 76.dp, end = 18.dp, bottom = 18.dp).glassShadow(26.dp, 24.dp)
            .glass(backdrop, 26.dp, Color.Black.copy(alpha = .34f), GlassStyle.Panel, rim = Color.White.copy(alpha = .18f))
            .clip(shape).testTag("queue-sheet")) {
            Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 10.dp, top = 14.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                KText("File d'attente", Ket27Desk.Type.title3, Modifier.weight(1f), color = Color.White)
                KetIconButton(KetIcons.Close, "Fermer", { QueueSheet.open.value = false }, Modifier.testTag("queue-sheet-close"), size = hit(32.dp),
                    glyph = 14.dp, tint = Color.White.copy(alpha = .8f))
            }
            KetmixLine(position, Color.White, Modifier.padding(start = 20.dp, bottom = 4.dp))
            Box(Modifier.weight(1f).fillMaxWidth()) { QueuePanel() }
        }
    }
}

/** A round glass-like button of the Île's full player: a light fill and a hairline (no blur of its own). */
@Composable
internal fun RoundWell(size: Dp, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Box(modifier.size(size).clip(CircleShape).background(Color.White.copy(alpha = .09f)).border(.6.dp, Color.White.copy(alpha = .16f), CircleShape),
        contentAlignment = Alignment.Center) { content() }
}

/** Title and artist of a player, with the lossless and Ketmix marks after the title. */
@Composable
internal fun TitleLines(track: Track, titleStyle: androidx.compose.ui.text.TextStyle, artistStyle: androidx.compose.ui.text.TextStyle,
                        modifier: Modifier = Modifier, center: Boolean = false, marks: Boolean = true, maxTitleLines: Int = 1) {
    val player = LocalPlayer.current
    val format by player.format.collectAsState()
    val scope = LocalPlayerScope.current
    Column(modifier, horizontalAlignment = if (center) Alignment.CenterHorizontally else Alignment.Start) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            KText(track.title, titleStyle, Modifier.weight(1f, fill = false).shared("np:title", scope, text = true), weight = FontWeight.SemiBold,
                translate = false, maxLines = maxTitleLines)
            if (marks) {
                format?.takeIf { it.lossless }?.let { LosslessMark(it.hiRes) }
                MixMark()
                IslandMarks.all.forEach { androidx.compose.runtime.key(it.id) { it.content() } }
            }
        }
        KText(track.artist, artistStyle, Modifier.shared("np:artist", scope, text = true), color = LocalKet.current.secondary, translate = false)
    }
}

/** Under reduced motion or the performance mode, the full players drop their decorative extras. */
internal val decorative: Boolean get() = !Motion.reduced && !AppSettings.highPerformanceMode.value

/** Whether [track] has lines to show (timed or not), once the feed has them. */
@Composable
internal fun rememberHasLyrics(track: Track?): Boolean {
    val feed = LocalLyricsFeed.current
    androidx.compose.runtime.LaunchedEffect(track?.id) { track?.let { feed.load(it) } }
    val repo by feed.state.collectAsState()
    val has by remember(track?.id) { derivedStateOf { track != null && repo.trackId == track.id && repo.lines.isNotEmpty() } }
    return has
}
