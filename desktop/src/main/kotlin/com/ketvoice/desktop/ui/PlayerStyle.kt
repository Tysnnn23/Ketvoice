package com.ketvoice.desktop.ui

import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.core.content.edit

/** The two player styles of Windows 2.1 (owner's picks from the browser mock-ups): the island at the top, or the glass bar. */
enum class PlayerStyle(val key: String) {
    /** « Île »: a pill at the top centre that morphs into the full player. */
    ISLAND("island"),
    /** « Verre »: a floating glass bar at the bottom and an Apple-Music-like full player. */
    GLASS("glass");

    companion object {
        fun of(key: String?): PlayerStyle = entries.firstOrNull { it.key == key } ?: ISLAND
    }
}

/** Which player style the listener chose (in the welcome screens or in Settings), kept in the desktop preferences. */
object PlayerStylePrefs {
    private val prefs by lazy { android.content.Context.app.getSharedPreferences("desktop", android.content.Context.MODE_PRIVATE) }
    private val _style = mutableStateOf(PlayerStyle.ISLAND)
    private var loaded = false

    val style: State<PlayerStyle> get() = load()._style

    fun set(style: PlayerStyle) {
        load()._style.value = style
        prefs.edit { putString("playerStyle", style.key) }
    }

    @Synchronized private fun load(): PlayerStylePrefs {
        if (!loaded) { loaded = true; _style.value = PlayerStyle.of(prefs.getString("playerStyle", null)) }
        return this
    }
}
