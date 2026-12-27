package com.longzhousz.ami.ui

import androidx.compose.animation.core.withInfiniteAnimationFrameNanos
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.LongState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.longzhousz.ami.playback.PlaybackState
import com.longzhousz.ami.playback.PlayerConnection
import kotlinx.coroutines.isActive

/** A UI-local clock. Read its value in a draw lambda or the smallest progress composable. */
@Composable
internal fun rememberPlaybackClock(
    player: PlayerConnection,
    playback: PlaybackState,
    enabled: Boolean = true,
): LongState = rememberPlaybackClock(playback, enabled) { player.currentPosition(playback.id) }

@Composable internal fun rememberPlaybackClock(
    playback: PlaybackState,
    enabled: Boolean = true,
    position: () -> Long,
): LongState {
    val read by rememberUpdatedState(position)
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val clock = remember(playback.id) { mutableLongStateOf(playback.position) }
    if (enabled && LocalVisualsActive.current) {
        LaunchedEffect(lifecycle, playback) {
            lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                clock.longValue = read()
                if (playback.advancing) {
                    while (isActive) {
                        // Let Compose's test clock identify this as an infinite frame observer.
                        withInfiniteAnimationFrameNanos { clock.longValue = read() }
                    }
                }
            }
        }
    }
    return clock
}
