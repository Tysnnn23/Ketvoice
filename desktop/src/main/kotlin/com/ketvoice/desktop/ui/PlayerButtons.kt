package com.ketvoice.desktop.ui

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.max
import com.ketvoice.app.data.AppSettings
import com.ketvoice.app.data.Track
import com.ketvoice.app.ui.common.Icon
import com.ketvoice.app.ui.common.Ket27Glyphs
import com.ketvoice.app.ui.common.KetIcons
import com.ketvoice.app.ui.motion.Motion
import com.ketvoice.desktop.ui.theme.DeskGlyphs
import com.ketvoice.desktop.ui.theme.Ket27Desk
import com.ketvoice.desktop.ui.theme.LocalKet

/*
 * The players' buttons (Windows 2.1, from the 2.0 island): the ones Settings › Disposition puts in the mini player
 * ([DeskLayout.barButtons]), the heart, Ketmix's switch and the « Mix en cours » mark. Each is as large as a finger
 * needs in the touch layout ([hit]).
 */

/** A hit target: [size], or 44 dp at least in the touch layout. */
@Composable
internal fun hit(size: Dp): Dp = if (LocalTouchMode.current) max(size, PlayerTouch.MIN_TARGET) else size

internal object PlayerTouch {
    /** The smallest target a finger hits reliably (Windows' and Apple's guidance). */
    val MIN_TARGET = 44.dp
}

/** How many of the mini player's right-hand buttons fit its width; the queue always stays (it opens the panel). */
internal object IslandFit {
    /** Room for every button and the compact player's. */
    val FULL = 560.dp

    fun buttons(ids: List<String>, width: Dp): List<String> {
        val room = ((width - 300.dp) / 32.dp).toInt().coerceAtLeast(1)
        if (ids.size <= room) return ids
        val keep = ids.take(room).toMutableList()
        if ("queue" in ids && "queue" !in keep) keep[keep.lastIndex] = "queue"
        return keep
    }
}

/** One of the mini player's right-hand buttons ([DeskLayout.barButtons]). */
@Composable
internal fun BarButton(id: String, track: Track?, tint: Color = Color.Unspecified) {
    val shell = LocalShell.current
    when (id) {
        "lyrics" -> KetIconButton(KetIcons.Lyrics, "Paroles", { shell.toggle("lyrics") }, active = shell.panel == "lyrics", glyph = 17.dp,
            modifier = Modifier.magnetic().testTag("toggle-lyrics"), size = hit(32.dp), tint = tint)
        "queue" -> KetIconButton(DeskGlyphs.Queue, "À suivre", { shell.toggle("queue") }, active = shell.panel == "queue", glyph = 17.dp,
            modifier = Modifier.magnetic().testTag("toggle-queue"), size = hit(32.dp), tint = tint)
        "account" -> DevicesButton()
        "output" -> OutputButton(tint)
        "like" -> LikeButton(track, tint)
        "playlist" -> PlaylistButton(track, tint)
        "download" -> DownloadButton(track, tint)
    }
}

/** The heart: a burst of the accent when it turns on. */
@Composable
internal fun LikeButton(track: Track?, tint: Color = Color.Unspecified, size: Dp = 32.dp, glyph: Dp = 17.dp, tag: String = "bar-like") {
    val ket = LocalKet.current
    val library = LocalLibrary.current
    val liked by library.favourites.collectAsState()
    val on = track != null && liked.any { it.id == track.id }
    val pop = rememberPop(on)
    KetIconButton(if (on) Ket27Glyphs.HeartFilled else Ket27Glyphs.Heart,
        if (on) "Retirer des favoris" else "J'aime", { track?.let(library::toggleFavourite) }, active = on, glyph = glyph, size = hit(size),
        tint = tint, enabled = track != null,
        modifier = Modifier.likeBurst(on, ket.accent).graphicsLayer { scaleX = pop.value; scaleY = pop.value }.testTag(tag))
}

@Composable
private fun PlaylistButton(track: Track?, tint: Color) {
    val menu = LocalMenu.current
    val actions = LocalTrackActions.current
    var at by remember { mutableStateOf(IntOffset.Zero) }
    Box(Modifier.androidxPosition { at = it }) {
        KetIconButton(KetIcons.Plus, "Ajouter à une playlist", {
            track?.let { t -> menu.open(actions.playlistChoices(t), IntOffset(at.x - 180, at.y - 8), from = IntOffset(at.x + 16, at.y)) }
        }, glyph = 17.dp, size = hit(32.dp), tint = tint, modifier = Modifier.testTag("bar-playlist"))
    }
}

@Composable
private fun DownloadButton(track: Track?, tint: Color) {
    val library = LocalLibrary.current
    val downloads by library.downloads.collectAsState()
    val done = track != null && downloads.any { it.track.id == track.id && it.done }
    KetIconButton(if (done) KetIcons.Check else KetIcons.Download, if (done) "Téléchargé" else "Télécharger",
        { if (track != null && downloads.none { it.track.id == track.id }) library.download(track) }, glyph = 17.dp, size = hit(32.dp), tint = tint,
        modifier = Modifier.testTag("bar-download"))
}

/** « Sortie audio »: Windows' playback devices through Java Sound; a pick moves the music there at once and is remembered. */
@Composable
internal fun OutputButton(tint: Color = Color.Unspecified) {
    val menu = LocalMenu.current
    var at by remember { mutableStateOf(IntOffset.Zero) }
    val chosen by com.ketvoice.desktop.audio.DesktopOutput.chosen.collectAsState()
    Box(Modifier.androidxPosition { at = it }) {
        KetIconButton(DeskGlyphs.Output, "Sortie audio", {
            menu.open(outputMenu(chosen), IntOffset(at.x - 180, at.y - 8), from = IntOffset(at.x + 16, at.y))
        }, glyph = 17.dp, size = hit(32.dp), active = chosen != null, tint = tint, modifier = Modifier.testTag("output"))
    }
}

/** Windows' playback devices as menu items (the output button and the players' « … »). */
internal fun outputMenu(chosen: String?): List<MenuItem> =
    HeadphoneEqLogic.outputItems(com.ketvoice.desktop.audio.DesktopOutput.devices.value, chosen, com.ketvoice.desktop.audio.DesktopOutput::choose)

/** Ketmix on or off: the whole little capsule toggles, a small switch shows it; a right click opens Ketmix Studio. */
@Composable
internal fun KetmixSwitch() {
    val ket = LocalKet.current
    val on = AppSettings.automix.value
    val knob by animateDpAsState(if (on) 11.dp else 1.dp,
        if (Motion.reduced) androidx.compose.animation.core.snap() else spring(dampingRatio = .6f, stiffness = 700f))
    val (source, hovered) = rememberHover()
    val menu = LocalMenu.current
    Tooltip(if (on) "Ketmix actif" else "Ketmix désactivé") {
        Row(Modifier.height(hit(24.dp)).clip(RoundedCornerShape(12.dp)).background(if (hovered) ket.hover else ket.fill.copy(alpha = ket.fill.alpha * .6f))
            .contextMenu(menu) { listOf(MenuItem("Ketmix Studio", DeskGlyphs.Ketmix, "open-studio", translate = false) { com.ketvoice.desktop.ketmix.KetmixStudioDesk.openNext() }) }
            .hoverable(source).clickable { AppSettings.automix.value = !on }.padding(horizontal = 8.dp).testTag("ketmix"),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Icon(DeskGlyphs.Ketmix, null, Modifier.size(12.dp), tint = if (on) ket.accent else ket.secondary)
            KText("Ketmix", Ket27Desk.Type.caption2, color = if (on) ket.label else ket.secondary, translate = false, weight = FontWeight.SemiBold)
            Box(Modifier.size(22.dp, 12.dp).clip(RoundedCornerShape(6.dp)).background(if (on) ket.accent else ket.hairline).testTag("ketmix-switch")) {
                Box(Modifier.padding(start = knob, top = 1.dp).size(10.dp).clip(CircleShape).background(Color.White))
            }
        }
    }
}

/** « Mix en cours » beside the title while Ketmix plays two titles together. */
@Composable
internal fun MixMark() {
    val ui by com.ketvoice.desktop.ketmix.DesktopAutomix.ui.collectAsState()
    if (ui.phase != com.ketvoice.desktop.ketmix.DesktopAutomix.Phase.Mixing) return
    val ket = LocalKet.current
    Row(Modifier.padding(start = 6.dp).clip(RoundedCornerShape(5.dp)).background(ket.accent.copy(alpha = .16f))
        .padding(horizontal = 5.dp, vertical = 1.dp).testTag("mix-badge"), verticalAlignment = Alignment.CenterVertically) {
        Icon(DeskGlyphs.Ketmix, null, Modifier.size(9.dp), tint = ket.accent)
        KText("Mix en cours", Ket27Desk.Type.caption2.copy(fontSize = Ket27Desk.Type.caption2.fontSize * .82f), Modifier.padding(start = 3.dp),
            color = ket.accent, weight = FontWeight.SemiBold)
    }
}
