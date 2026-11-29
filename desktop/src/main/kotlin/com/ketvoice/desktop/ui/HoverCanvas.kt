package com.ketvoice.desktop.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import com.ketvoice.app.data.AppSettings
import com.ketvoice.app.data.CanvasRepo
import com.ketvoice.app.data.MediaOverrides
import com.ketvoice.app.data.Track
import com.ketvoice.app.ui.motion.Motion
import kotlinx.coroutines.delay
import java.io.File

/**
 * Canvas on hover (Windows 2.1): a title's cover in a list or a grid plays its Canvas in its own place, size and shape
 * (square, the cover's corners; centre-cropped, never a 9:16 picture) once the pointer has rested on the title for
 * [HoverCanvas.DELAY_MS], and fades back to the cover when it leaves. One plays at a time in the whole window.
 */
@Stable
class HoverCanvasState(private val delayMs: Long = HoverCanvas.DELAY_MS) {
    /** The title the pointer is waiting on, and since when. */
    var pending: String? = null; private set
    private var since = 0L
    /** The one title whose Canvas plays, or null. */
    var active by mutableStateOf<String?>(null); private set

    /** The pointer came onto [key] at [now]: it waits (the one before stops at once). */
    fun enter(key: String, now: Long) {
        pending = key; since = now
        if (active != null && active != key) active = null
    }

    /** The pointer left [key]: its wait is cancelled, its Canvas stops. */
    fun exit(key: String) {
        if (pending == key) pending = null
        if (active == key) active = null
    }

    /** At [now], the waiting title starts once it has waited long enough; returns the one playing. */
    fun tick(now: Long): String? {
        val p = pending ?: return active
        if (now - since >= delayMs) { active = p; pending = null }
        return active
    }

    /** [key]'s wait is over (the composition's own clock said so): it plays, if the pointer is still on it. */
    fun ready(key: String) { if (pending == key) { active = key; pending = null } }

    fun isActive(key: String): Boolean = active == key

    fun clear() { pending = null; active = null }
}

object HoverCanvas {
    const val DELAY_MS = 250L
    const val FADE_IN_MS = 280
    const val FADE_OUT_MS = 220

    /** The window's one hover Canvas. */
    val state = HoverCanvasState()

    /**
     * Whether a hover may play a Canvas at all: Canvas on in the settings, motion not reduced, no performance mode or
     * battery saver, the mouse layout (a finger does not hover), and the title's Canvas not switched off by the owner.
     */
    fun allowed(canvasOn: Boolean, reducedMotion: Boolean, performance: Boolean, batterySaver: Boolean, touch: Boolean,
                disabledForTitle: Boolean): Boolean =
        canvasOn && !reducedMotion && !performance && !batterySaver && !touch && !disabledForTitle

    /**
     * The decode box for a square place of [px] pixels: a centre crop of a 9:16 (or 16:9) video needs its short side at
     * [px], so the long side may reach 16/9 of it; never more than that, so a thumbnail stays a small decode.
     */
    fun decodeSide(px: Int): Int = (px.coerceAtLeast(16) * 16 + 8) / 9

    /** The Canvas file on this computer for [track], or for [album] (its album's), or null. */
    internal fun file(paths: Map<String, String>, track: Track?, album: AlbumRef?): String? {
        val own = track?.let { paths[it.id] }?.takeIf { !it.startsWith("https://") && File(it).isFile }
        if (own != null) return own
        val a = album ?: return null
        return runCatching { CanvasRepo.albumFile(a.title, a.artist)?.absolutePath }.getOrNull()
    }
}

/** Whether a hover Canvas may play now for [track] (see [HoverCanvas.allowed]). */
@Composable
internal fun hoverCanvasAllowed(track: Track?): Boolean = HoverCanvas.allowed(
    canvasOn = AppSettings.animatedArtwork.value,
    reducedMotion = Motion.reduced,
    performance = AppSettings.highPerformanceMode.value,
    batterySaver = com.ketvoice.desktop.platform.PowerSaver.on.value,
    touch = LocalTouchMode.current,
    disabledForTitle = track != null && runCatching { MediaOverrides.canvasDisabled(track) }.getOrDefault(false),
)

/**
 * The Canvas laid over a cover while [hovered] (call it inside the cover's clipped box, after the picture): it waits
 * [HoverCanvas.DELAY_MS], asks for the Canvas when there is none on this computer yet, then fades in at the cover's
 * exact size and shape; it fades out when the pointer leaves, and its decoder is released.
 */
@Composable
internal fun BoxScope.HoverCanvasLayer(track: Track?, album: AlbumRef?, hovered: Boolean, sidePx: Int) {
    val key = track?.id ?: album?.let { "album:${it.title}|${it.artist}" } ?: return
    val allowed = hoverCanvasAllowed(track)
    val state = HoverCanvas.state
    LaunchedEffect(key, hovered && allowed) {
        if (!(hovered && allowed)) { state.exit(key); return@LaunchedEffect }
        state.enter(key, System.currentTimeMillis())
        delay(HoverCanvas.DELAY_MS)
        state.ready(key)
        // A title not on this computer yet: its Canvas is fetched once, and plays if the pointer is still there.
        if (state.isActive(key) && track != null && HoverCanvas.file(CanvasRepo.paths.value, track, null) == null) CanvasRepo.request(track)
    }
    androidx.compose.runtime.DisposableEffect(key) { onDispose { state.exit(key) } }
    val active = state.isActive(key) && hovered && allowed
    // Only the hovered cover follows the Canvas files (a list of covers does not recompose when one arrives).
    val path = if (active) HoverCanvas.file(CanvasRepo.paths.collectAsState().value, track, album) else null
    // What is drawn: the file while it plays, kept through its fade-out, then dropped (its decoder with it).
    var shown by androidx.compose.runtime.remember(key) { mutableStateOf<String?>(null) }
    LaunchedEffect(path) {
        if (path != null) shown = path
        else if (shown != null) { delay(Motion.duration(HoverCanvas.FADE_OUT_MS).toLong() + 40L); shown = null }
    }
    val alpha by animateFloatAsState(if (path != null && shown != null) 1f else 0f,
        tween(Motion.duration(if (path != null) HoverCanvas.FADE_IN_MS else HoverCanvas.FADE_OUT_MS)), label = "hover-canvas")
    val file = shown ?: return
    Box(Modifier.matchParentSize().graphicsLayer { this.alpha = alpha }.testTag("hover-canvas")) {
        CanvasVideo(file, playing = path != null, modifier = Modifier.fillMaxSize(), decodeSide = HoverCanvas.decodeSide(sidePx))
    }
}
