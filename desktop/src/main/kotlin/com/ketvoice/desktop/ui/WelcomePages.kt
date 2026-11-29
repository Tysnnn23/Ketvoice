package com.ketvoice.desktop.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.ketvoice.app.account.AccountSession
import com.ketvoice.app.data.AppSettings
import com.ketvoice.app.data.AppText
import com.ketvoice.app.theme.ThemeCodec
import com.ketvoice.app.theme.ThemePresets
import com.ketvoice.app.ui.common.Icon
import com.ketvoice.app.ui.common.KetIcons
import com.ketvoice.app.ui.motion.Motion
import com.ketvoice.desktop.connect.ConnectPrefs
import com.ketvoice.desktop.connect.DiscordPresence
import com.ketvoice.desktop.connect.DiscordStatus
import com.ketvoice.desktop.ui.theme.Ket27Desk
import com.ketvoice.desktop.ui.theme.LocalKet
import kotlin.math.PI
import kotlin.math.sin

/* The pages of the welcome screens (Welcome.kt): a title and a line on top, then what the page lets the listener do. */

@Composable
internal fun WelcomePage(step: Welcome.Step, styleOnly: Boolean) {
    when (step) {
        Welcome.Step.HELLO -> HelloPage()
        Welcome.Step.ACCOUNT -> AccountPage()
        Welcome.Step.STYLE -> StylePage(styleOnly)
        Welcome.Step.LOOK -> LookPage()
        Welcome.Step.KETMIX -> KetmixPage()
        Welcome.Step.CONNECT -> ConnectPage()
        Welcome.Step.DONE -> DonePage()
    }
}

/** A page's title and line, centred. */
@Composable
private fun Heading(title: String, line: String, eyebrow: String? = null) {
    val ket = LocalKet.current
    Column(Modifier.widthIn(max = 760.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        if (eyebrow != null) {
            KText(AppText.t(eyebrow).uppercase(), Ket27Desk.Type.eyebrow, color = ket.accent, translate = false)
            Spacer(Modifier.height(10.dp))
        }
        val base = androidx.compose.material3.LocalTextStyle.current
        Text(AppText.t(title), style = base.merge(Ket27Desk.Type.display), color = ket.label, textAlign = TextAlign.Center, modifier = Modifier.testTag("welcome-title"))
        Spacer(Modifier.height(12.dp))
        Text(AppText.t(line), style = base.merge(Ket27Desk.Type.title3.copy(fontWeight = FontWeight.Normal)), color = ket.secondary, textAlign = TextAlign.Center)
    }
}

/* ── Bienvenue ── */

@Composable
private fun HelloPage() {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        AppMark(112.dp)
        Spacer(Modifier.height(30.dp))
        Heading("Bienvenue sur Ketvoice", "Votre musique, ses paroles et Ketmix, pensés pour Windows.")
        Spacer(Modifier.height(40.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Feature(KetIcons.Lyrics, "Paroles synchronisées", "Mot à mot, en plein écran")
            Feature(KetIcons.Shuffle, "Ketmix", "Des enchaînements de DJ")
            Feature(KetIcons.Download, "Hors ligne", "Vos titres sur ce PC")
        }
    }
}

private val appIcon: ImageBitmap? by lazy {
    runCatching { Welcome::class.java.getResourceAsStream("/icons/ketvoice.png")!!.use { org.jetbrains.skia.Image.makeFromEncoded(it.readBytes()).toComposeImageBitmap() } }.getOrNull()
}

@Composable
private fun AppMark(size: Dp) {
    val ket = LocalKet.current
    val icon = appIcon
    Box(Modifier.size(size).shadow(28.dp, RoundedCornerShape(size * .24f), ambientColor = ket.accent.copy(alpha = .4f), spotColor = Color.Black.copy(alpha = .35f))
        .clip(RoundedCornerShape(size * .24f)).background(Color.Black).testTag("welcome-logo"), contentAlignment = Alignment.Center) {
        if (icon != null) Image(icon, null, Modifier.size(size))
        else KText("K", Ket27Desk.Type.hero, color = Color.White, translate = false)
    }
}

@Composable
private fun Feature(icon: ImageVector, title: String, line: String) {
    val ket = LocalKet.current
    Column(Modifier.width(220.dp).clip(RoundedCornerShape(Ket27Desk.Radius.card)).background(ket.card.copy(alpha = if (ket.dark) .7f else .85f))
        .border(.5.dp, ket.hairline, RoundedCornerShape(Ket27Desk.Radius.card)).padding(20.dp)) {
        Box(Modifier.size(36.dp).clip(RoundedCornerShape(10.dp)).background(ket.accent.copy(alpha = .14f)), contentAlignment = Alignment.Center) {
            Icon(icon, null, Modifier.size(18.dp), tint = ket.accent)
        }
        Spacer(Modifier.height(14.dp))
        KText(title, Ket27Desk.Type.headline)
        Spacer(Modifier.height(2.dp))
        KText(line, Ket27Desk.Type.footnote, color = ket.secondary, maxLines = 2)
    }
}

/* ── Compte ── */

@Composable
private fun AccountPage() {
    val account by AccountSession.state.collectAsState()
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Heading("Votre compte Ketvoice", "Vos favoris, vos playlists et vos réglages sur tous vos appareils. C'est facultatif.", eyebrow = "Compte")
        Spacer(Modifier.height(28.dp))
        Box(Modifier.widthIn(max = 640.dp).fillMaxWidth()) {
            if (account.signedIn) SignedInCard(account.email) else QrSignInCard()
        }
    }
}

@Composable
private fun SignedInCard(email: String) {
    val ket = LocalKet.current
    SettingsCard {
        Row(Modifier.fillMaxWidth().padding(20.dp).testTag("welcome-signed-in"), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(44.dp).clip(CircleShape).background(ket.accent), contentAlignment = Alignment.Center) {
                Icon(KetIcons.Check, null, Modifier.size(20.dp), tint = Color.White)
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                KText("Connecté", Ket27Desk.Type.headline)
                KText(email, Ket27Desk.Type.subheadline, color = ket.secondary, translate = false)
            }
        }
    }
}

/* ── Style du lecteur ── */

@Composable
private fun StylePage(styleOnly: Boolean) {
    val chosen = PlayerStylePrefs.style.value
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Heading(if (styleOnly) "Nouveau : choisissez votre lecteur" else "Choisissez votre lecteur",
            "Deux façons d'afficher ce qui joue. Vous pourrez changer dans les réglages.", eyebrow = "Lecteur")
        Spacer(Modifier.height(30.dp))
        // The two cards share the window's width: 360 dp each in a small window, up to 620 on a large screen.
        androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            val width = ((maxWidth - 24.dp) / 2).coerceIn(360.dp, 620.dp)
            Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                StyleCard(PlayerStyle.ISLAND, "Île", "Une pastille noire en haut de la fenêtre, qui s'ouvre en lecteur plein écran.", chosen == PlayerStyle.ISLAND, width)
                StyleCard(PlayerStyle.GLASS, "Verre", "Une barre de verre en bas, et un grand lecteur avec les paroles à côté.", chosen == PlayerStyle.GLASS, width)
            }
        }
    }
}

@Composable
private fun StyleCard(style: PlayerStyle, name: String, line: String, chosen: Boolean, width: Dp) {
    val ket = LocalKet.current
    val (source, _) = rememberHover()
    val shape = RoundedCornerShape(Ket27Desk.Radius.card + 4.dp)
    val label = AppText.t(name)
    Column(Modifier.width(width).clip(shape).background(ket.card.copy(alpha = if (ket.dark) .75f else .9f))
        .border(if (chosen) 2.dp else .5.dp, if (chosen) ket.accent else ket.hairline, shape)
        .hoverable(source)
        .clickable { Welcome.pick(style) }
        .semantics(mergeDescendants = true) { role = Role.RadioButton; selected = chosen; contentDescription = label }
        .padding(14.dp).testTag("style:${style.key}")) {
        StylePreview(style, Modifier.fillMaxWidth().height((width - 28.dp) * .62f))
        Row(Modifier.padding(start = 6.dp, end = 6.dp, top = 16.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                KText(name, Ket27Desk.Type.title3)
                Spacer(Modifier.height(4.dp))
                KText(line, Ket27Desk.Type.subheadline, color = ket.secondary, maxLines = 2)
            }
            Spacer(Modifier.width(12.dp))
            Box(Modifier.size(26.dp).clip(CircleShape).background(if (chosen) ket.accent else Color.Transparent)
                .border(if (chosen) 0.dp else 1.5.dp, ket.tertiary, CircleShape), contentAlignment = Alignment.Center) {
                if (chosen) Icon(KetIcons.Check, null, Modifier.size(14.dp), tint = Color.White)
            }
        }
    }
}

/* ── Apparence ── */

private val ACCENTS = listOf(ThemePresets.DEFAULT_ACCENT, 0xFF0A84FFL, 0xFF30B0C7L, 0xFF34C759L, 0xFFFF9F0AL, 0xFFBF5AF2L)

@Composable
private fun LookPage() {
    val ket = LocalKet.current
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Heading("Votre style", "Le thème et la couleur d'accent. Tout le reste se règle dans Personnalisation.", eyebrow = "Apparence")
        Spacer(Modifier.height(30.dp))
        Column(Modifier.widthIn(max = 760.dp).fillMaxWidth().clip(RoundedCornerShape(Ket27Desk.Radius.card)).background(ket.card)
            .padding(24.dp), verticalArrangement = Arrangement.spacedBy(22.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                KText("Apparence", Ket27Desk.Type.headline, Modifier.weight(1f))
                Choice(listOf("Automatique", "Clair", "Sombre"), AppSettings.themeMode.value, "welcome-mode") { AppSettings.themeMode.value = it }
            }
            Column {
                KText("Thème", Ket27Desk.Type.headline)
                Spacer(Modifier.height(12.dp))
                val current = ThemePresets.matching(ThemeCodec.parse(AppSettings.themeColors.value), AppSettings.accentArgb.value)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    ThemePresets.all.forEach { p -> PresetChip(p, current?.id == p.id) }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                KText("Couleur d'accent", Ket27Desk.Type.headline, Modifier.weight(1f))
                ACCENTS.forEach { argb -> Swatch(argb, AppSettings.accentArgb.value == argb) }
            }
        }
    }
}

/** A row of choices in a capsule (the window's segmented control). */
@Composable
private fun Choice(labels: List<String>, selected: Int, tag: String, onSelect: (Int) -> Unit) {
    val ket = LocalKet.current
    Row(Modifier.clip(RoundedCornerShape(10.dp)).background(ket.fill).padding(3.dp).testTag(tag)) {
        labels.forEachIndexed { i, label ->
            val on = i == selected
            Box(Modifier.height(TouchSizes.of(32.dp, 44.dp)).clip(RoundedCornerShape(8.dp)).background(if (on) ket.raised else Color.Transparent)
                .clickable { onSelect(i) }.padding(horizontal = 16.dp).testTag("$tag:$i"), contentAlignment = Alignment.Center) {
                KText(label, Ket27Desk.Type.subheadline, color = if (on) ket.label else ket.secondary, weight = if (on) FontWeight.SemiBold else FontWeight.Normal)
            }
        }
    }
}

@Composable
private fun PresetChip(preset: com.ketvoice.app.theme.ThemePreset, chosen: Boolean) {
    val ket = LocalKet.current
    val side = (preset.colors ?: ThemePresets.ket27).side(ket.dark)
    fun c(rgb: Int) = Color(0xFF000000.toInt() or rgb)
    Column(Modifier.width(92.dp).clip(RoundedCornerShape(12.dp)).clickable { com.ketvoice.app.theme.Personalization.applyPreset(preset) }
        .padding(4.dp).testTag("welcome-preset:${preset.id}"), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(width = 84.dp, height = 58.dp).clip(RoundedCornerShape(10.dp)).background(c(side.background))
            .border(if (chosen) 2.dp else .5.dp, if (chosen) ket.accent else ket.hairline, RoundedCornerShape(10.dp)).padding(8.dp)) {
            Box(Modifier.fillMaxWidth().height(18.dp).clip(RoundedCornerShape(5.dp)).background(c(side.surface)))
            Box(Modifier.align(Alignment.BottomStart).size(width = 30.dp, height = 5.dp).clip(CircleShape).background(c(side.text)))
            Box(Modifier.align(Alignment.BottomEnd).size(12.dp).clip(CircleShape).background(Color(preset.accent.toInt())))
        }
        KText(preset.name, Ket27Desk.Type.caption, Modifier.padding(top = 6.dp), color = if (chosen) ket.label else ket.secondary,
            weight = if (chosen) FontWeight.SemiBold else FontWeight.Normal, translate = preset.id != "oled")
    }
}

@Composable
private fun Swatch(argb: Long, chosen: Boolean) {
    val ket = LocalKet.current
    val colour = Color(argb.toInt())
    Box(Modifier.padding(start = 10.dp).size(TouchSizes.of(30.dp, 44.dp)).clip(CircleShape).border(if (chosen) 2.dp else 0.dp, if (chosen) ket.label else Color.Transparent, CircleShape)
        .padding(4.dp).clip(CircleShape).background(colour).clickable { AppSettings.accentArgb.value = argb }
        .semantics { selected = chosen; role = Role.RadioButton; contentDescription = "#%06X".format(argb.toInt() and 0xFFFFFF) }
        .testTag("welcome-accent:%06X".format(argb.toInt() and 0xFFFFFF)))
}

/* ── Ketmix ── */

@Composable
private fun KetmixPage() {
    val ket = LocalKet.current
    val on = AppSettings.automix.value
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Heading("Ketmix", "La fin d'un titre se mêle au début du suivant, sur le temps, comme chez un DJ.", eyebrow = "Lecture")
        Spacer(Modifier.height(30.dp))
        Column(Modifier.widthIn(max = 640.dp).fillMaxWidth().clip(RoundedCornerShape(Ket27Desk.Radius.card)).background(ket.card)) {
            MixPicture(on, Modifier.fillMaxWidth().height(150.dp))
            Hairline()
            ToggleRow("Ketmix (BETA)", on, "welcome-ketmix") { AppSettings.automix.value = it }
            KText("Ketmix analyse le rythme et la tonalité des titres sur ce PC. Vous pouvez l'éteindre à tout moment depuis la file d'attente.",
                Ket27Desk.Type.footnote, Modifier.padding(horizontal = 16.dp, vertical = 12.dp), color = ket.secondary, maxLines = 3)
        }
    }
}

/** Two titles as waveforms: with Ketmix the end of the first crosses into the second; without, one stops and the other starts. */
@Composable
private fun MixPicture(on: Boolean, modifier: Modifier) {
    val ket = LocalKet.current
    val t = if (Motion.reduced) 0f else rememberInfiniteTransition(label = "mix").animateFloat(0f, 1f,
        infiniteRepeatable(tween(2400, easing = LinearEasing), RepeatMode.Restart), label = "mix-t").value
    val a = ket.accent
    val b = ket.label.copy(alpha = .55f)
    Canvas(modifier.padding(horizontal = 24.dp, vertical = 22.dp).testTag("welcome-mix")) {
        val bars = 64
        val w = size.width / bars
        val mid = size.height / 2
        for (i in 0 until bars) {
            val x = i * w
            val f = i / (bars - 1f)
            val wave = .35f + .65f * ((sin((i * .55f + t * 2f * PI.toFloat())) + 1f) / 2f) * (.6f + .4f * sin(i * 1.7f).let { it * it })
            // How loud each title is here: with Ketmix they cross over the middle third, else they meet at the middle.
            val first = if (on) (1f - ((f - .33f) / .34f).coerceIn(0f, 1f)) else if (f < .5f) 1f else 0f
            val second = if (on) ((f - .33f) / .34f).coerceIn(0f, 1f) else if (f >= .5f) 1f else 0f
            val h1 = mid * .9f * wave * first
            val h2 = mid * .9f * wave * second
            if (h1 > .5f) drawRoundRect(a, Offset(x + w * .18f, mid - h1), Size(w * .64f, h1), CornerRadius(w * .32f))
            if (h2 > .5f) drawRoundRect(b, Offset(x + w * .18f, mid), Size(w * .64f, h2), CornerRadius(w * .32f))
        }
    }
}

/* ── Connexions ── */

@Composable
private fun ConnectPage() {
    val ket = LocalKet.current
    val account by AccountSession.state.collectAsState()
    val discord by DiscordPresence.status.collectAsState()
    val lastfm = ConnectPrefs.lastfmUser.value
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Heading("Vos services", "Montrez ce que vous écoutez sur Discord et gardez vos écoutes sur Last.fm. C'est facultatif.", eyebrow = "Connexions")
        Spacer(Modifier.height(28.dp))
        Column(Modifier.widthIn(max = 640.dp).fillMaxWidth()) {
            SettingsCard {
                ServiceRow("D", Color(0xFF5865F2), "Discord", AppText.t(when {
                    !ConnectPrefs.discord.value -> "Désactivé"
                    discord == DiscordStatus.CONNECTED -> "Connecté à Discord"
                    else -> "En attente de Discord · le statut s'affiche pendant la lecture"
                }), discord == DiscordStatus.CONNECTED && ConnectPrefs.discord.value, "welcome-discord")
                Hairline()
                ToggleRow("Statut Discord pendant la lecture", ConnectPrefs.discord.value, "welcome-discord-presence") {
                    ConnectPrefs.set(ConnectPrefs.discord, "discord", it)
                }
            }
            Spacer(Modifier.height(12.dp))
            SettingsCard {
                ServiceRow("as", Color(0xFFD51007), "Last.fm", AppText.t(when {
                    !account.signedIn -> "Connectez-vous à votre compte Ketvoice pour lier Last.fm."
                    lastfm.isBlank() -> "Non connecté"
                    else -> "Connecté"
                }), lastfm.isNotBlank(), "welcome-lastfm")
            }
            Spacer(Modifier.height(18.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                CapsuleButton("Ouvrir Connexions", KetIcons.Link, { Welcome.finishTo(ConnectUi.PAGE) }, filled = false, accent = ket.accent,
                    modifier = Modifier.testTag("welcome-open-connections"))
            }
        }
    }
}

/* ── Prêt ── */

@Composable
private fun DonePage() {
    val ket = LocalKet.current
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(96.dp).clip(CircleShape).background(ket.accent), contentAlignment = Alignment.Center) {
            Icon(KetIcons.Check, null, Modifier.size(44.dp), tint = Color.White)
        }
        Spacer(Modifier.height(30.dp))
        Heading("Tout est prêt", "Bonne écoute. Vous retrouverez cet accueil dans Réglages › À propos.")
    }
}
