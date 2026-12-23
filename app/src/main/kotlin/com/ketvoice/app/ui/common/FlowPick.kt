package com.ketvoice.app.ui.common

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/** One part of a StateFlow with its value now, so a composable follows only that part without reading `.value`. */
internal class FlowPick<R>(val flow: Flow<R>, val initial: R)

internal fun <T, R> StateFlow<T>.pick(part: (T) -> R) = FlowPick(map(part).distinctUntilChanged(), part(value))

@Composable
internal fun <R> FlowPick<R>.collectPick(): State<R> = flow.collectAsState(initial)

/** What most of the interface shows of the player: the title, and whether it plays. */
internal data class NowPlaying(val track: com.ketvoice.app.data.Track?, val isPlaying: Boolean, val playWhenReady: Boolean)

/**
 * The player as [NowPlaying] (9.3). The whole state also carries the buffering, the quality, the source and the search for
 * a better one: it changes half a dozen times while a title starts, and each change composed again whatever followed it.
 */
@Composable
internal fun rememberNowPlaying(): State<NowPlaying> = androidx.compose.runtime.remember {
    com.ketvoice.app.player.Player.state.pick { NowPlaying(it.current, it.isPlaying, it.playWhenReady) }
}.collectPick()
