package com.ketvoice.desktop.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.lerp
import androidx.core.content.edit

/**
 * Whether the window is in its touch layout (Windows 2.1): true when Windows is in tablet posture or the listener uses
 * the touch screen, so hit targets grow and hover-only affordances get a touch alternative. Pages read [LocalTouchMode].
 * « Disposition tactile » ([TouchPreference], Settings › Windows) can force it on or off; « Automatique » (the default)
 * follows what [set] is told, so a PC without a touch screen keeps its look exactly.
 */
object TouchMode {
    private val _detected = mutableStateOf(false)
    private val prefs by lazy { android.content.Context.app.getSharedPreferences("desktop", android.content.Context.MODE_PRIVATE) }
    // Created with the stored value (never written while the composition reads it).
    private val _preference by lazy { mutableStateOf(runCatching { TouchPreference.of(prefs.getString(KEY, null)) }.getOrDefault(TouchPreference.AUTO)) }

    /** The layout the window shows: what was detected, unless the listener forced it. */
    val active: State<Boolean> = derivedStateOf { TouchDetect.layout(_preference.value, _detected.value) }

    /** What the detector last said (tablet posture or touch use), before the setting. */
    val detected: State<Boolean> get() = _detected

    /** Set by the platform detector (or a test). */
    fun set(on: Boolean) { _detected.value = on }

    /** « Disposition tactile ». */
    val preference: State<TouchPreference> get() = _preference

    fun setPreference(p: TouchPreference) {
        _preference.value = p
        runCatching { prefs.edit { putString(KEY, p.key) } }
    }

    /** Tests: back to « Automatique » (not stored), nothing detected. */
    internal fun reset() { _preference.value = TouchPreference.AUTO; _detected.value = false }

    private const val KEY = "touchLayout"
}

/** « Disposition tactile »: « Automatique », « Toujours », « Jamais ». */
enum class TouchPreference(val key: String, val label: String) {
    AUTO("auto", "Automatique"), ALWAYS("always", "Toujours"), NEVER("never", "Jamais");

    companion object {
        fun of(key: String?): TouchPreference = entries.firstOrNull { it.key == key } ?: AUTO
    }
}

/**
 * The detection rules, apart from Windows for the tests: the tablet posture (`GetSystemMetrics(SM_CONVERTIBLESLATEMODE)`
 * is 0 in slate mode; Windows 10's tablet mode is `TabletMode` = 1 in the registry), touch use ([TouchUse]) and the
 * setting.
 */
object TouchDetect {
    /** `SM_CONVERTIBLESLATEMODE`. */
    const val SM_CONVERTIBLESLATEMODE = 0x2003

    /** The slate metric: 0 means the keyboard is folded away or detached (Windows reports 1 in laptop posture). */
    fun slate(metric: Int?): Boolean = metric == 0

    /** HKCU\…\ImmersiveShell\TabletMode (Windows 10): 1 is tablet mode, anything else or missing is not. */
    fun tabletMode(registry: Int?): Boolean = registry == 1

    /**
     * Whether Windows says the PC is held as a tablet. [convertible] is false on PCs that never fold (the metric then
     * reads 0 on some desktops), so only a convertible's slate metric counts.
     */
    fun posture(convertible: Boolean, metric: Int?, registry: Int?): Boolean = (convertible && slate(metric)) || tabletMode(registry)

    /** The layout for the setting and what was detected. */
    fun layout(preference: TouchPreference, detected: Boolean): Boolean = when (preference) {
        TouchPreference.ALWAYS -> true
        TouchPreference.NEVER -> false
        TouchPreference.AUTO -> detected
    }
}

/**
 * Whether the listener is using the touch screen: on at the first touch, off again once the mouse has moved for a
 * while ([mouseForMs] of movement, at least [mouseMoves] events, a pause longer than [gapMs] starting over), so a
 * stray mouse event a touch screen sends after a tap never flips the layout back.
 */
class TouchUse(private val mouseForMs: Long = 1_500, private val mouseMoves: Int = 8, private val gapMs: Long = 600) {
    var touching = false; private set
    private var since = -1L
    private var last = -1L
    private var moves = 0

    /** A touch pointer went down or moved at [now]. */
    fun touch(now: Long): Boolean { touching = true; since = -1L; moves = 0; return touching }

    /** The mouse moved at [now]; returns whether touch use goes on. */
    fun mouse(now: Long): Boolean {
        if (!touching) return false
        if (since < 0 || now - last > gapMs) { since = now; moves = 0 }
        moves++; last = now
        if (moves >= mouseMoves && now - since >= mouseForMs) { touching = false; since = -1L }
        return touching
    }

    fun reset() { touching = false; since = -1L; last = -1L; moves = 0 }
}

/** The touch layout flag as the composition sees it (provided at the shell from [TouchMode.active]). */
val LocalTouchMode = compositionLocalOf { false }

/** How far the window is into its touch layout, 0 (mouse) to 1 (touch), sprung so sizes grow smoothly when it switches. */
val LocalTouchProgress = compositionLocalOf { 0f }

/** Sizes that grow in the touch layout, following [LocalTouchProgress]. */
object TouchSizes {
    /** The smallest a touch target gets (Windows and Apple both ask for about 44). */
    val TARGET = 44.dp()
    /** Text grows a little in the touch layout. */
    const val TEXT_SCALE = 1.08f

    /** [mouse] in the mouse layout, [touch] in the touch layout, in between while it switches. */
    @Composable fun of(mouse: Dp, touch: Dp): Dp = lerp(mouse, touch, LocalTouchProgress.current)

    /** At least [TARGET] in the touch layout. */
    @Composable fun target(mouse: Dp): Dp = of(mouse, maxOf(mouse, TARGET))

    /** A list row's height: [mouse], or at least [touch] in the touch layout. */
    @Composable fun row(mouse: Dp, touch: Dp): Dp = of(mouse, maxOf(mouse, touch))

    private fun Int.dp(): Dp = Dp(this.toFloat())
}
