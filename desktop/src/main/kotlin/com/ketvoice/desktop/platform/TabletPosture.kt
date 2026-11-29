package com.ketvoice.desktop.platform

import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import com.ketvoice.desktop.ui.TouchDetect
import com.ketvoice.desktop.ui.TouchMode
import com.ketvoice.desktop.ui.TouchUse
import com.sun.jna.platform.win32.Advapi32Util
import com.sun.jna.platform.win32.User32
import com.sun.jna.platform.win32.WinReg
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Windows' tablet posture and touch use, fed to [TouchMode] (Windows 2.1). The window has no message hook of its own in
 * Kotlin (the media DLL owns its window procedure), so the slate metric, Windows 10's tablet-mode switch and the battery
 * saver are read every [POLL_MS] off the UI thread: three cheap calls, and a change shows within two seconds. Off
 * Windows (and headless) nothing is detected; tests drive [TouchMode.set] and [TouchSignals] directly.
 */
object TabletPosture {
    const val POLL_MS = 2_000L
    private const val TABLET_KEY = "Software\\Microsoft\\Windows\\CurrentVersion\\ImmersiveShell"
    /** `SM_DIGITIZER` (94): bit `NID_INTEGRATED_TOUCH` (1) or `NID_EXTERNAL_TOUCH` (2) means a touch screen. */
    private const val SM_DIGITIZER = 94

    /** Starts the readings on [scope] (Windows only). */
    fun start(scope: CoroutineScope) {
        if (!Os.isWindows) return
        scope.launch(Dispatchers.IO) {
            val touchScreen = runCatching { (User32.INSTANCE.GetSystemMetrics(SM_DIGITIZER) and 0x3) != 0 }.getOrDefault(false)
            AppLog.i("touch", "touch screen: $touchScreen")
            while (isActive) {
                val metric = runCatching { User32.INSTANCE.GetSystemMetrics(TouchDetect.SM_CONVERTIBLESLATEMODE) }.getOrNull()
                val tablet = runCatching {
                    if (Advapi32Util.registryValueExists(WinReg.HKEY_CURRENT_USER, TABLET_KEY, "TabletMode"))
                        Advapi32Util.registryGetIntValue(WinReg.HKEY_CURRENT_USER, TABLET_KEY, "TabletMode") else null
                }.getOrNull()
                val posture = TouchDetect.posture(touchScreen, metric, tablet)
                val saver = PowerSaver.read()
                withContext(Dispatchers.Main) { TouchSignals.posture(posture); PowerSaver.set(saver) }
                delay(POLL_MS)
            }
        }
    }
}

/**
 * The two sources of the touch layout together: the tablet posture and touch use ([TouchUse]); [TouchMode] gets
 * either. Called on the UI thread.
 */
object TouchSignals {
    private var posture = false
    private val use = TouchUse()

    fun posture(on: Boolean) { if (on != posture) { posture = on; publish() } }

    /** A pointer event of the window: [touch] for a finger or a pen, else the mouse. */
    fun pointer(touch: Boolean, now: Long = System.currentTimeMillis()) {
        val was = use.touching
        if (touch) use.touch(now) else use.mouse(now)
        if (use.touching != was) publish()
    }

    private fun publish() = TouchMode.set(posture || use.touching)

    /** Tests. */
    internal fun reset() { posture = false; use.reset(); TouchMode.set(false) }
}

/** Windows' battery saver (« Économiseur de batterie »): Canvas on hover stays still while it is on. */
object PowerSaver {
    private val _on = mutableStateOf(false)
    val on: State<Boolean> get() = _on

    fun set(on: Boolean) { if (_on.value != on) _on.value = on }

    /** `SYSTEM_POWER_STATUS.SystemStatusFlag` is 1 while the battery saver is on (Windows 10 and later). */
    internal fun saverOn(flag: Int): Boolean = flag == 1

    internal fun read(): Boolean = runCatching {
        val status = com.ketvoice.app.stems.StemModel.PowerStatus()
        Kernel.api.GetSystemPowerStatus(status) && saverOn(status.SystemStatusFlag.toInt() and 0xff)
    }.getOrDefault(false)

    @Suppress("FunctionName")
    private interface Kernel : com.sun.jna.Library {
        fun GetSystemPowerStatus(status: com.ketvoice.app.stems.StemModel.PowerStatus): Boolean
        companion object { val api: Kernel by lazy { com.sun.jna.Native.load("kernel32", Kernel::class.java) } }
    }
}
