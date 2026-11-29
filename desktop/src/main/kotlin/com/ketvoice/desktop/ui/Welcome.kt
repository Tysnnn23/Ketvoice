package com.ketvoice.desktop.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import com.ketvoice.app.data.AppText
import com.ketvoice.app.ui.motion.Motion
import com.ketvoice.desktop.ui.theme.Ket27Desk
import com.ketvoice.desktop.ui.theme.LocalKet

/**
 * The welcome screens of Windows 2.1 (the phone's onboarding, made for a large window): shown once on the first
 * launch, replayed from Settings › À propos. Pages: welcome, the Ketvoice account (sign-in by QR code, optional), the
 * player's style (« Île » or « Verre », two live previews), the look, Ketmix, connections, done. Someone who used an
 * earlier version is shown only the player's style once. Enter or → goes on, ← back, Échap skips; a sideways drag
 * turns the page too. Drawn over the whole shell ([ShellOverlays]).
 */
object Welcome {
    enum class Step { HELLO, ACCOUNT, STYLE, LOOK, KETMIX, CONNECT, DONE }

    /** What a launch shows: everything, the player's style alone (an update), or nothing. */
    enum class Plan { FULL, STYLE_ONLY, NONE }

    /** The rule of the first launch, apart for the tests. */
    fun plan(done: Boolean, styleChosen: Boolean, usedBefore: Boolean): Plan = when {
        done && styleChosen -> Plan.NONE
        done || usedBefore -> if (styleChosen) Plan.NONE else Plan.STYLE_ONLY
        else -> Plan.FULL
    }

    fun steps(plan: Plan): List<Step> = when (plan) {
        Plan.FULL -> Step.entries
        Plan.STYLE_ONLY -> listOf(Step.STYLE)
        Plan.NONE -> emptyList()
    }

    private val prefs by lazy { android.content.Context.app.getSharedPreferences("desktop", android.content.Context.MODE_PRIVATE) }
    private val _plan = mutableStateOf(Plan.NONE)
    val current: Plan get() = _plan.value
    val showing: Boolean get() = _plan.value != Plan.NONE
    /** The index of the page shown in [steps], and which way the last turn went (1 on, -1 back). */
    var index by mutableIntStateOf(0); private set
    var direction by mutableIntStateOf(1); private set
    /** Set when the last page asks for the Connexions page to open as the screens close. */
    var openAfter by mutableStateOf<String?>(null); private set

    val step: Step? get() = steps(_plan.value).getOrNull(index)

    /**
     * At start-up, before anything is written: what this launch shows. [usedBefore] is true when this PC already has
     * Ketvoice's settings from an earlier version (then only the player's style is asked).
     */
    fun prepare(dataDir: java.io.File) {
        val usedBefore = java.io.File(dataDir, "shared_prefs/ketvoice_settings.json").isFile
        val p = runCatching { plan(prefs.getBoolean(DONE, false), prefs.contains(STYLE_KEY), usedBefore) }.getOrDefault(Plan.NONE)
        show(p)
    }

    /** Shows [plan] from its first page (tests, « Revoir l'accueil »). */
    fun show(plan: Plan) { index = 0; direction = 1; openAfter = null; _plan.value = plan }

    fun replay() = show(Plan.FULL)

    fun next() {
        val last = steps(_plan.value).lastIndex
        if (index < last) { direction = 1; index++ } else finish()
    }

    fun back() { if (index > 0) { direction = -1; index-- } }

    /** « Passer » and Échap: done now, with what was chosen so far (the player's style stays as it is). */
    fun skip() = finish()

    /** The style picked here is the listener's choice from now on. */
    fun pick(style: PlayerStyle) = PlayerStylePrefs.set(style)

    /** Leaves for the Connexions page (or [page]) once the screens close. */
    fun finishTo(page: String) { openAfter = page; finish() }

    fun finish() {
        runCatching { prefs.edit { putBoolean(DONE, true); if (!prefs.contains(STYLE_KEY)) putString(STYLE_KEY, PlayerStylePrefs.style.value.key) } }
        _plan.value = Plan.NONE
    }

    /** Taken once by the shell after [finishTo]. */
    fun takeOpenAfter(): String? = openAfter.also { openAfter = null }

    /** The keys while the screens show: Enter / → on, ← back, Échap skips, 1 / 2 pick a player; the rest stays with them. */
    fun key(e: KeyEvent): Boolean {
        // Tab still moves the focus between the page's controls.
        if (e.key == Key.Tab) return false
        if (e.type != KeyEventType.KeyDown || e.isCtrlPressed || e.isAltPressed) return true
        when (e.key) {
            Key.Enter, Key.NumPadEnter, Key.DirectionRight -> next()
            Key.DirectionLeft -> back()
            Key.Escape -> skip()
            else -> if (step == Step.STYLE && e.key == Key.One) pick(PlayerStyle.ISLAND)
                else if (step == Step.STYLE && e.key == Key.Two) pick(PlayerStyle.GLASS)
        }
        return true
    }

    /** Draws the screens over the shell, and « Revoir l'accueil » in Settings › À propos (from Main, and from tests). */
    fun register() {
        ShellOverlays.register(ShellOverlays.Overlay("welcome", order = 1000) { WelcomeLayer() })
        SettingsSections.register(SettingsSections.Section("welcome", "Accueil", after = "À propos", rows = listOf("Revoir l'accueil")) {
            SettingsCard {
                Row(Modifier.fillMaxWidth().height(TouchSizes.row(44.dp, 52.dp)).settingTarget("Revoir l'accueil")
                    .clickable { replay() }.padding(horizontal = 16.dp).testTag("welcome-replay"), verticalAlignment = Alignment.CenterVertically) {
                    KText("Revoir l'accueil", Ket27Desk.Type.subheadline, Modifier.weight(1f), color = LocalKet.current.accent)
                }
            }
        })
    }

    /** Tests: as on a PC that never saw the screens (nothing stored is touched). */
    internal fun reset() { _plan.value = Plan.NONE; index = 0; direction = 1; openAfter = null }

    const val DONE = "onboardingDone"
    /** The key [PlayerStylePrefs] keeps the style under: present once the listener chose. */
    const val STYLE_KEY = "playerStyle"
}

/** The screens over the window, fading in and out; the pages turn sideways. */
@Composable
internal fun BoxScope.WelcomeLayer() {
    val nav = LocalNavigator.current
    androidx.compose.runtime.LaunchedEffect(Welcome.showing) {
        if (!Welcome.showing) Welcome.takeOpenAfter()?.let { nav.root(Route.Extra(it)) }
    }
    AnimatedVisibility(Welcome.showing, Modifier.matchParentSize(),
        enter = fadeIn(tween(Motion.duration(360))) + scaleIn(tween(Motion.duration(420)), initialScale = .985f),
        exit = fadeOut(tween(Motion.duration(300)))) {
        WelcomeFrame()
    }
}

@Composable
private fun WelcomeFrame() {
    val ket = LocalKet.current
    val plan = Welcome.current.takeIf { it != Welcome.Plan.NONE } ?: remember { Welcome.Plan.FULL }
    val steps = Welcome.steps(plan)
    // Clicks never reach the shell under the screens.
    Box(Modifier.fillMaxSize().background(ket.ground.copy(alpha = 1f)).welcomeWash(ket.accent, ket.dark)
        .pointerInput(Unit) { detectTapGestures { } }.testTag("welcome")) {
        Column(Modifier.fillMaxSize().padding(horizontal = 40.dp, vertical = 28.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            WelcomeTop(steps.size > 1)
            Box(Modifier.weight(1f).fillMaxWidth().swipePages(), contentAlignment = Alignment.Center) { WelcomePages(plan) }
            WelcomeBottom(steps)
        }
    }
}

/** A quiet wash of the accent from the top left corner, under everything. */
private fun Modifier.welcomeWash(accent: Color, dark: Boolean): Modifier = drawBehind {
    val r = size.maxDimension * .75f
    drawRect(Brush.radialGradient(listOf(accent.copy(alpha = if (dark) .16f else .10f), Color.Transparent), Offset(size.width * .12f, 0f), r))
    drawRect(Brush.radialGradient(listOf(accent.copy(alpha = if (dark) .07f else .05f), Color.Transparent), Offset(size.width, size.height), r))
}

/** A sideways drag (finger or mouse) turns the page. */
private fun Modifier.swipePages(): Modifier = pointerInput(Unit) {
    var dx = 0f
    detectHorizontalDragGestures(onDragStart = { dx = 0f }, onDragEnd = {
        val far = 96.dp.toPx()
        if (dx < -far) Welcome.next() else if (dx > far) Welcome.back()
    }) { _, amount -> dx += amount }
}

@Composable
private fun WelcomeTop(several: Boolean) {
    val ket = LocalKet.current
    Row(Modifier.fillMaxWidth().widthIn(max = 1180.dp).height(44.dp), verticalAlignment = Alignment.CenterVertically) {
        KText("Ketvoice", Ket27Desk.Type.headline, color = ket.label, translate = false, weight = androidx.compose.ui.text.font.FontWeight.Bold)
        Spacer(Modifier.weight(1f))
        if (several && Welcome.step != Welcome.Step.DONE) KetTextLink("Passer", "welcome-skip") { Welcome.skip() }
    }
}

@Composable
private fun WelcomeBottom(steps: List<Welcome.Step>) {
    val ket = LocalKet.current
    val step = Welcome.step
    val last = Welcome.index == steps.lastIndex
    Row(Modifier.fillMaxWidth().widthIn(max = 1180.dp).height(64.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f)) {
            if (Welcome.index > 0) CapsuleButton("Retour", null, { Welcome.back() }, filled = false, accent = ket.accent, modifier = Modifier.testTag("welcome-back"))
        }
        if (steps.size > 1) Dots(steps.size, Welcome.index)
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
            val label = when {
                steps.size == 1 -> "Valider"
                step == Welcome.Step.ACCOUNT -> "Plus tard"
                last -> "Commencer"
                else -> "Continuer"
            }
            CapsuleButton(label, null, { Welcome.next() }, filled = true, accent = ket.accent, modifier = Modifier.testTag("welcome-next"))
        }
    }
}

/** Where the listener is: a dot per page, the current one long. */
@Composable
private fun Dots(count: Int, at: Int) {
    val ket = LocalKet.current
    val label = AppText.t("Étape") + " ${at + 1} / $count"
    Row(Modifier.semantics { contentDescription = label }.testTag("welcome-dots"), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
        repeat(count) { i ->
            val w by animateDpAsState(if (i == at) 24.dp else 7.dp, if (Motion.reduced) androidx.compose.animation.core.snap() else spring(dampingRatio = .8f, stiffness = 500f))
            Box(Modifier.size(width = w, height = 7.dp).clip(RoundedCornerShape(50)).background(if (i == at) ket.accent else ket.label.copy(alpha = .18f)))
        }
    }
}

/** The page of [plan] at [Welcome.index], sliding in from the side it comes from (a cross-fade with reduced motion). */
@Composable
private fun WelcomePages(plan: Welcome.Plan) {
    val steps = Welcome.steps(plan)
    val shown = steps.getOrNull(Welcome.index) ?: steps.lastOrNull() ?: return
    AnimatedContent(shown, Modifier.fillMaxSize(), transitionSpec = {
        val forward = Welcome.direction >= 0
        if (Motion.reduced) fadeIn(tween(0)).togetherWith(fadeOut(tween(0)))
        else (slideInHorizontally(spring(dampingRatio = .92f, stiffness = 340f)) { w -> if (forward) w / 6 else -w / 6 } + fadeIn(tween(320, 60)))
            .togetherWith(slideOutHorizontally(spring(dampingRatio = 1f, stiffness = 420f)) { w -> if (forward) -w / 8 else w / 8 } + fadeOut(tween(200)))
    }, contentAlignment = Alignment.Center, label = "welcome-page") { step ->
        // Centred, and scrolling when a small window or large text cannot hold the page.
        androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxSize().testTag("welcome-page:${step.name.lowercase()}")) {
            Column(Modifier.fillMaxWidth().verticalScroll(androidx.compose.foundation.rememberScrollState()).heightIn(min = maxHeight).padding(vertical = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                WelcomePage(step, styleOnly = plan == Welcome.Plan.STYLE_ONLY)
            }
        }
    }
}
