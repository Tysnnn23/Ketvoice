package com.ketvoice.desktop.ui

import androidx.compose.runtime.State
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.mutableStateOf

/**
 * Whether the window is in its touch layout (Windows 2.1): true when Windows is in tablet posture or the listener uses
 * the touch screen, so hit targets grow and hover-only affordances get a touch alternative. Pages read [LocalTouchMode].
 */
object TouchMode {
    private val _active = mutableStateOf(false)
    val active: State<Boolean> get() = _active

    /** Set by the platform detector (or a test). */
    fun set(on: Boolean) { _active.value = on }
}

/** The touch layout flag as the composition sees it (provided at the shell from [TouchMode.active]). */
val LocalTouchMode = compositionLocalOf { false }
