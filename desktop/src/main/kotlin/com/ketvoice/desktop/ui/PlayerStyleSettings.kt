package com.ketvoice.desktop.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.ketvoice.app.ui.motion.Motion
import com.ketvoice.desktop.ui.theme.Ket27Desk
import com.ketvoice.desktop.ui.theme.LocalKet

/**
 * Settings › Lecteur › « Style du lecteur » (Windows 2.1): the Île or the Verre, each shown as a small live picture of
 * the window with its mini player (the title playing, its cover and progress); a click switches the player at once.
 */
@Composable
internal fun PlayerStyleChooser() {
    val chosen = PlayerStylePrefs.style.value
    Column(Modifier.fillMaxWidth().padding(bottom = 12.dp).testTag("player-style")) {
        KText("Style du lecteur", Ket27Desk.Type.subheadline, Modifier.padding(start = 4.dp, bottom = 8.dp), color = LocalKet.current.secondary,
            weight = FontWeight.SemiBold)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            for (style in PlayerStyle.entries) StyleCard(style, style == chosen, Modifier.weight(1f)) { PlayerStylePrefs.set(style) }
        }
    }
}

/** The French name and one line about each style (KText translates them). */
internal object PlayerStyleWords {
    fun name(style: PlayerStyle) = when (style) { PlayerStyle.ISLAND -> "Île"; PlayerStyle.GLASS -> "Verre" }
    fun about(style: PlayerStyle) = when (style) {
        PlayerStyle.ISLAND -> "Une pastille en haut qui s'ouvre en grand lecteur"
        PlayerStyle.GLASS -> "Une barre de verre en bas, paroles à côté de la pochette"
    }
}

@Composable
private fun StyleCard(style: PlayerStyle, chosen: Boolean, modifier: Modifier, onPick: () -> Unit) {
    val ket = LocalKet.current
    val (source, hovered) = rememberHover()
    val ring by animateColorAsState(if (chosen) ket.accent else if (hovered) ket.hairline.copy(alpha = .4f) else ket.hairline,
        if (Motion.reduced) androidx.compose.animation.core.snap() else Motion.Springs.SMOOTH.spec(), label = "style-ring")
    val shape = RoundedCornerShape(16.dp)
    Column(modifier.clip(shape).background(ket.card).border(if (chosen) 2.dp else 1.dp, ring, shape)
        .hoverable(source).clickable(onClick = onPick)
        .semantics { selected = chosen; role = Role.RadioButton }
        .padding(12.dp).testTag("player-style:${style.key}")) {
        StylePreview(style, Modifier.fillMaxWidth().height(132.dp))
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(16.dp).clip(CircleShape).border(1.5.dp, if (chosen) ket.accent else ket.tertiary, CircleShape), contentAlignment = Alignment.Center) {
                if (chosen) Box(Modifier.size(8.dp).clip(CircleShape).background(ket.accent))
            }
            KText(PlayerStyleWords.name(style), Ket27Desk.Type.headline, Modifier.padding(start = 8.dp), weight = FontWeight.SemiBold)
        }
        KText(PlayerStyleWords.about(style), Ket27Desk.Type.footnote, Modifier.padding(top = 2.dp), color = ket.secondary, maxLines = 2)
    }
}

/** A small window: a sidebar, a few cards, and the style's mini player with the title playing and its progress. */
@Composable
private fun StylePreview(style: PlayerStyle, modifier: Modifier) {
    val ket = LocalKet.current
    val states = playerStates()
    val now by states.now
    val accent = rememberArtAccent(now.track, Color.Black)
    Box(modifier.clip(RoundedCornerShape(10.dp)).background(ket.ground).border(.5.dp, ket.hairline, RoundedCornerShape(10.dp))) {
        Row(Modifier.fillMaxSize().padding(6.dp)) {
            Box(Modifier.width(34.dp).fillMaxSize().clip(RoundedCornerShape(6.dp)).background(ket.fill))
            Column(Modifier.padding(start = 8.dp, top = if (style == PlayerStyle.ISLAND) 22.dp else 4.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { repeat(4) { Box(Modifier.size(30.dp).clip(RoundedCornerShape(5.dp)).background(ket.fill)) } }
                Box(Modifier.width(110.dp).height(5.dp).clip(RoundedCornerShape(3.dp)).background(ket.fill))
                Box(Modifier.width(80.dp).height(5.dp).clip(RoundedCornerShape(3.dp)).background(ket.fill))
            }
        }
        when (style) {
            PlayerStyle.ISLAND -> MiniPill(now, states, accent, Modifier.align(Alignment.TopCenter).padding(top = 5.dp))
            PlayerStyle.GLASS -> MiniBar(now, states, accent, Modifier.align(Alignment.BottomCenter).padding(bottom = 6.dp))
        }
    }
}

@Composable
private fun MiniPill(now: NowPlaying, states: PlayerStates, accent: Color, modifier: Modifier) {
    Row(modifier.width(112.dp).height(18.dp).clip(RoundedCornerShape(9.dp)).background(Color.Black).padding(horizontal = 3.dp),
        verticalAlignment = Alignment.CenterVertically) {
        PreviewCover(now, 12.dp, 3.dp)
        LevelBars(now.playing, accent, Modifier.padding(start = 4.dp).size(10.dp, 8.dp), gap = 1.dp)
        Box(Modifier.padding(start = 4.dp).weight(1f).height(3.dp).progressLine(states.positionMs, { now.lengthMs }, Color.White.copy(alpha = .18f), accent, 2.dp))
        Box(Modifier.padding(start = 4.dp).size(10.dp).clip(CircleShape).background(Color.White.copy(alpha = .2f)))
    }
}

@Composable
private fun MiniBar(now: NowPlaying, states: PlayerStates, accent: Color, modifier: Modifier) {
    val ket = LocalKet.current
    Box(modifier.width(150.dp).height(24.dp).clip(RoundedCornerShape(8.dp))
        .background(Brush.verticalGradient(listOf(ket.raised.copy(alpha = .92f), ket.card.copy(alpha = .92f))))
        .border(.5.dp, ket.glassRim, RoundedCornerShape(8.dp))) {
        Row(Modifier.fillMaxSize().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            PreviewCover(now, 16.dp, 4.dp)
            Column(Modifier.padding(start = 5.dp).weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Box(Modifier.width(48.dp).height(3.dp).clip(RoundedCornerShape(2.dp)).background(ket.label.copy(alpha = .7f)))
                Box(Modifier.width(30.dp).height(3.dp).clip(RoundedCornerShape(2.dp)).background(ket.secondary.copy(alpha = .5f)))
            }
            Box(Modifier.size(8.dp).clip(CircleShape).background(ket.label.copy(alpha = .7f)))
            Box(Modifier.padding(start = 4.dp).size(6.dp).clip(CircleShape).background(ket.label.copy(alpha = .5f)))
        }
        Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(2.dp).progressLine(states.positionMs, { now.lengthMs }, Color.Transparent, accent, 2.dp))
    }
}

/** The title's cover in a preview (a note when nothing plays). */
@Composable
private fun PreviewCover(now: NowPlaying, side: Dp, radius: Dp) {
    val ket = LocalKet.current
    Box(Modifier.size(side).clip(RoundedCornerShape(radius)).background(ket.fill)) {
        if (now.track != null) Artwork(CoverSources.track(now.track), side, radius = radius)
    }
}
