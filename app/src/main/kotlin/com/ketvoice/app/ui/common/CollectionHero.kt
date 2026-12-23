package com.ketvoice.app.ui.common

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ketvoice.app.data.AppSettings
import com.ketvoice.app.glass.GlassFusionLayer
import com.ketvoice.app.glass.GlassPanel
import com.ketvoice.app.glass.GlassParams
import com.ketvoice.app.glass.LocalGlassFusion
import com.ketvoice.app.glass.rememberGlassFusion
import com.ketvoice.app.theme.LocalTheme
import com.ketvoice.app.ui.AppUi
import com.ketvoice.app.ui.motion.Motion
import com.ketvoice.app.ui.motion.rememberZoomTarget
import com.ketvoice.app.ui.motion.zoomTarget

/**
 * Side of the floating artwork for a header [width] dp wide. 7.5 (owner: « rends plus grande la cover »): centred,
 * three quarters of a phone's width, as Apple Music, capped on tablets; beside the text on a wide pane.
 */
internal fun heroArtworkSide(width: Float, beside: Boolean, windowHeight: Float = Float.MAX_VALUE): Float =
    if (beside) (width * .32f).coerceIn(120f, 300f)
    // A short window (a phone on its side) keeps the cover within about half its height.
    else minOf((width * .75f).coerceIn(200f, 380f), maxOf(200f, windowHeight * .46f))

/**
 * 7.4 (owner): Downloads and Favourites lead with a bigger cover, as Apple Music: about two thirds of a phone's
 * width (from the page's whole width), bounded on tablets; beside the text on a wide pane.
 */
internal fun libraryArtworkSide(pageWidth: Float, beside: Boolean): Float =
    if (beside) (pageWidth * .34f).coerceIn(160f, 320f) else (pageWidth * .66f).coerceIn(200f, 340f)

/**
 * Scale the artwork starts from when its page was opened from a card: the size of
 * that card relative to the artwork, so the cover seems to keep growing into place.
 */
internal fun heroEntryScale(origin: Rect?, restSidePx: Float): Float =
    if (origin == null || restSidePx <= 0f || origin.width <= 0f) .92f
    else (origin.width / restSidePx).coerceIn(.45f, .98f)

/**
 * The header shared by album, playlist, artist and Downloads: the cover's colours
 * blurred edge to edge, the artwork floating over them, the name and the actions
 * centred below. On a wide pane the artwork sits beside the text.
 */
@Composable
internal fun CollectionHero(
    cover: String?,
    top: Dp,
    title: String,
    modifier: Modifier = Modifier,
    eyebrow: String? = null,
    titleTag: String? = null,
    subtitle: String? = null,
    onSubtitle: (() -> Unit)? = null,
    meta: String? = null,
    explicit: Boolean = false,
    round: Boolean = false,
    beside: Boolean = false,
    artworkTag: String? = null,
    artworkSide: Dp? = null,
    bleed: Dp = 0.dp,
    titleSlot: (@Composable (centred: Boolean) -> Unit)? = null,
    /** 7.3: the artwork's own colour for its soft shadow (Apple Music); black when unknown. */
    shadowTint: Color? = null,
    /** False when something else (a Canvas) already fills the space behind the header. */
    ambient: Boolean = true,
    artwork: @Composable BoxScope.() -> Unit,
    actions: @Composable ColumnScope.() -> Unit
) {
    val theme = LocalTheme.current
    val density = LocalDensity.current
    val behind: @Composable (@Composable BoxScope.() -> Unit) -> Unit = { body ->
        if (ambient) CollectionAmbient(cover, modifier.fillMaxWidth(), bleed = bleed, content = body)
        else Box(modifier.fillMaxWidth(), content = body)
    }
    behind {
        // 7.5 (owner): the header scrolls away with the list, as Downloads and Favourites (7.4): no shrink, no fade.
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val side = artworkSide ?: heroArtworkSide(maxWidth.value, beside,
                androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp.toFloat()).dp
            val shape: Shape = if (round) CircleShape else RoundedCornerShape(if (side < 140.dp) 16.dp else 24.dp)
            // The page opened from a card: the artwork continues that movement into its place.
            val origin = remember { AppUi.revealOrigin.value }
            // 6.0.0: the touched cover itself flies into this place (ui/motion/CoverZoom); the artwork then
            // stays still under it instead of growing on its own.
            val zoom = rememberZoomTarget(if (round) 0.dp else if (side < 140.dp) 16.dp else 24.dp, round)
            val entry = remember { Animatable(if (Motion.reduced || zoom.flying) 1f else heroEntryScale(origin, with(density) { side.toPx() })) }
            LaunchedEffect(Unit) { entry.animateTo(1f, Motion.gentleSpring()) }
            val frame: @Composable () -> Unit = {
                Box(Modifier.size(side).zoomTarget(zoom)
                    .graphicsLayer { scaleX = entry.value; scaleY = entry.value; alpha = zoom.alpha() }
                    .shadow(if (side < 140.dp) 10.dp else if (shadowTint != null) 34.dp else 26.dp, shape,
                        ambientColor = (shadowTint ?: Color.Black).copy(alpha = if (shadowTint != null) .60f else .40f),
                        spotColor = (shadowTint ?: Color.Black).copy(alpha = if (shadowTint != null) .85f else .55f))
                    .clip(shape).background(theme.card)
                    .then(if (artworkTag != null) Modifier.testTag(artworkTag) else Modifier),
                    contentAlignment = Alignment.Center, content = artwork)
            }
            // 7.5 (owner: « resserre un peu les textes »): the name, the artist and the details read as one block, as
            // Apple Music sets them. The artist link stays a 48 dp target: Compose widens a small target's touch
            // area to the minimum around it, over the words above and below, which take no touch.
            val identity: @Composable ColumnScope.(Boolean) -> Unit = { centred ->
                val align = if (centred) TextAlign.Center else TextAlign.Start
                if (eyebrow != null) Text(eyebrow, color = theme.secondary, fontSize = 12.sp, fontWeight = FontWeight.Medium,
                    letterSpacing = 1.sp, lineHeight = 16.sp, textAlign = align, modifier = Modifier.padding(bottom = 2.dp))
                // An artist may be named by a signature or a logo instead of plain text.
                if (titleSlot != null) titleSlot(centred)
                else Text(title, localize = false, color = theme.onBackground, fontSize = if (side < 140.dp) 22.sp else 28.sp,
                    fontWeight = FontWeight.Bold, letterSpacing = (-.7).sp, lineHeight = if (side < 140.dp) 26.sp else 32.sp,
                    maxLines = 3, overflow = TextOverflow.Ellipsis, textAlign = align,
                    modifier = Modifier.asHeading().then(if (titleTag != null) Modifier.testTag(titleTag) else Modifier))
                if (!subtitle.isNullOrBlank()) Text(subtitle, localize = false, color = theme.accent, fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold, lineHeight = 21.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = align,
                    modifier = Modifier.padding(top = 2.dp).then(if (onSubtitle != null) Modifier.clip(RoundedCornerShape(10.dp))
                        .clickable(role = Role.Button, onClick = onSubtitle) else Modifier)
                        .padding(horizontal = if (onSubtitle != null) 8.dp else 0.dp, vertical = if (onSubtitle != null) 2.dp else 0.dp))
                if (!meta.isNullOrBlank() || explicit) Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (!meta.isNullOrBlank()) Text(meta, localize = false, color = theme.secondary, fontSize = 13.sp,
                        lineHeight = 17.sp, textAlign = align)
                    if (explicit) EBadge()
                }
            }
            if (beside) Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, top = top + 8.dp, bottom = 20.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                frame()
                Column(Modifier.weight(1f)) {
                    identity(false)
                    Spacer(Modifier.height(14.dp))
                    actions()
                }
            } else Column(Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, top = top + 4.dp, bottom = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally) {
                frame()
                Spacer(Modifier.height(18.dp))
                identity(true)
                Spacer(Modifier.height(14.dp))
                actions()
            }
        }
    }
}

/**
 * Play and Shuffle as one control group. In Liquid 27 the two capsules are a single
 * body of glass: pressing either one pulls a bridge of liquid between them, and they
 * part again when the finger lifts.
 */
@Composable
internal fun CollectionActionPair(
    onPlay: () -> Unit,
    onShuffle: () -> Unit,
    modifier: Modifier = Modifier,
    playLabel: String = "Lire",
    enabled: Boolean = true,
    playTag: String? = null,
    shuffleTag: String? = null,
    minHeight: Dp = 56.dp,
    stacked: Boolean = false
) {
    val theme = LocalTheme.current
    val fusion = rememberGlassFusion()
    val playTouch = remember { MutableInteractionSource() }
    val shuffleTouch = remember { MutableInteractionSource() }
    val playPressed by playTouch.collectIsPressedAsState()
    val shufflePressed by shuffleTouch.collectIsPressedAsState()
    val reach = with(LocalDensity.current) { 22.dp.toPx() }
    val pull by animateFloatAsState(if ((playPressed || shufflePressed) && !Motion.reduced) 1f else 0f,
        if (Motion.reduced) snap() else spring(dampingRatio = .62f, stiffness = 300f), label = "action-pair-fusion")
    fusion.strengthPx = pull.coerceIn(0f, 1.15f) * reach
    Box(modifier.fillMaxWidth()) {
        GlassFusionLayer(fusion, theme.isDark, Modifier.matchParentSize())
        // Each capsule consumes the fusion on its own branch, so both report to the same body.
        val play: @Composable (Modifier) -> Unit = { place ->
            CompositionLocalProvider(LocalGlassFusion provides fusion) {
                GlassCapsuleButton(playLabel, KetIcons.Play, onPlay, place, prominent = true,
                    enabled = enabled, tag = playTag, minHeight = minHeight, interactions = playTouch)
            }
        }
        val shuffle: @Composable (Modifier) -> Unit = { place ->
            CompositionLocalProvider(LocalGlassFusion provides fusion) {
                GlassCapsuleButton("Aléatoire", KetIcons.Shuffle, onShuffle, place,
                    enabled = enabled, tag = shuffleTag, minHeight = minHeight, interactions = shuffleTouch)
            }
        }
        // Side by side, or one above the other when large text would not fit two labels.
        if (stacked) Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            play(Modifier.fillMaxWidth()); shuffle(Modifier.fillMaxWidth())
        } else Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            play(Modifier.weight(1f)); shuffle(Modifier.weight(1f))
        }
    }
}

/**
 * The bar that floats over a collection page. Once the header has scrolled away
 * ([collapse] reaches 1) it shows the name in a glass capsule and a small Play, so
 * the page can still be named and started from anywhere in the list.
 */
@Composable
internal fun CollectionTopBar(
    title: String,
    /** How far the page's header has gone; read while drawing, so that scrolling composes nothing here (9.3). */
    collapse: () -> Float,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    onPlay: (() -> Unit)? = null,
    titleTag: String? = null,
    trailing: @Composable RowScope.() -> Unit = {}
) {
    val theme = LocalTheme.current
    val shown by remember(collapse) { derivedStateOf { collapse() > 0f } }
    val half by remember(collapse) { derivedStateOf { collapse() >= .5f } }
    Row(modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        GlassBackButton(onBack)
        Box(Modifier.weight(1f)) {
            if (shown) GlassPanel(Modifier.fillMaxWidth().graphicsLayer { alpha = collapse().coerceIn(0f, 1f) }
                .then(if (titleTag != null) Modifier.testTag(titleTag) else Modifier)
                .then(if (!half) Modifier.clearAndSetSemantics {} else Modifier),
                RoundedCornerShape(24.dp), GlassParams.pill(dark = theme.isDark)) {
                Text(title, localize = false, color = theme.onBackground, fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                        .wrapContentHeight(Alignment.CenterVertically).padding(horizontal = 16.dp, vertical = 8.dp))
            }
        }
        if (onPlay != null) CollapsedPlayButton(collapse, onPlay, theme.accent, 48.dp, 22.dp)
        trailing()
    }
}

/**
 * The Play button that joins a page's bar once its header has gone. [collapse] is read while drawing: only becoming
 * usable composes it (9.3: read in composition, it ran the whole album, artist and playlist pages again at each frame).
 */
@Composable
internal fun CollapsedPlayButton(collapse: () -> Float, onPlay: () -> Unit, tint: Color, side: androidx.compose.ui.unit.Dp,
                                 icon: androidx.compose.ui.unit.Dp, label: String = "Lecture") {
    val ready by remember(collapse) { derivedStateOf { collapse() >= .98f } }
    Box(Modifier.graphicsLayer { alpha = collapse().coerceIn(0f, 1f) }.then(if (!ready) Modifier.clearAndSetSemantics {} else Modifier)) {
        LiquidGlassButton(onPlay, Modifier.size(side), enabled = ready) {
            Icon(KetIcons.Play, label, tint = tint, modifier = Modifier.size(icon))
        }
    }
}

/**
 * A segmented choice whose selection slides from one segment to the next. It sits in a page's
 * content, so the selection is a plain fill, not glass (7.1).
 */
@Composable
internal fun GlassSegmentedControl(labels: List<String>, selected: Int, onSelect: (Int) -> Unit,
                                   modifier: Modifier = Modifier, tag: String? = null) {
    val theme = LocalTheme.current
    val tick = com.ketvoice.app.ui.motion.rememberHaptics()
    BoxWithConstraints(modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(theme.card).padding(4.dp)
        .selectableGroup().then(if (tag != null) Modifier.testTag(tag) else Modifier)) {
        val count = labels.size.coerceAtLeast(1)
        val segment = maxWidth / count
        val x by animateDpAsState(segment * selected.coerceIn(0, count - 1),
            if (Motion.reduced) snap() else spring(dampingRatio = .78f, stiffness = 420f), label = "segment-lens")
        // The selected segment: a plain fill on the card, not glass (content, 7.1).
        Box(Modifier.offset(x = x).width(segment).height(44.dp).clip(RoundedCornerShape(14.dp))
            .background(plainFill(theme.isDark)))
        Row(Modifier.fillMaxWidth()) {
            labels.forEachIndexed { index, label ->
                val active = selected == index
                Box(Modifier.weight(1f).height(44.dp).clip(RoundedCornerShape(14.dp))
                    .selectable(active, role = Role.Tab) {
                        // Ket 27: each segment chosen is felt, as on iOS.
                        if (!active) tick(com.ketvoice.app.ui.motion.Haptics.Kind.Tick)
                        onSelect(index)
                    }, contentAlignment = Alignment.Center) {
                    Text(label, color = if (active) theme.onBackground else theme.secondary, fontSize = 14.sp,
                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium, maxLines = 1,
                        overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}
