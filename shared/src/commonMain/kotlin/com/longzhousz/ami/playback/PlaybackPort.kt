package com.longzhousz.ami.playback

import com.longzhousz.ami.core.Song
import kotlinx.coroutines.flow.StateFlow

// Preserve the repeat values used in the Android playback checkpoint.
private const val REPEAT_ALL = 2
private const val REPEAT_ONE = 1

/** Dispatch on the client thread. Completion is reported through state, including failures. */
interface PlaybackPort {
    val state: StateFlow<PlaybackState>

    fun play(
        songs: List<Song>,
        index: Int = 0,
    )

    fun toggle()

    fun pause()

    fun resume()

    fun next()

    fun previous()

    fun seek(ms: Long)

    fun jump(index: Int)

    fun mode(mode: PlayMode)

    fun currentPosition(expectedId: String? = state.value.id): Long
}

enum class PlayMode(
    val label: String,
    val repeat: Int,
    val shuffle: Boolean = false,
) {
    Loop("列表循环", REPEAT_ALL),
    One("单曲循环", REPEAT_ONE),
    Shuffle("随机播放", REPEAT_ALL, true),
    ;

    companion object {
        fun from(
            shuffle: Boolean,
            repeat: Int,
        ): PlayMode =
            when {
                repeat == REPEAT_ONE -> One
                shuffle -> Shuffle
                repeat == REPEAT_ALL -> Loop
                else -> Loop
            }
    }
}

data class PlaybackState(
    val connected: Boolean = false,
    val id: String? = null,
    val playing: Boolean = false,
    val position: Long = 0,
    val duration: Long = 0,
    val buffering: Boolean = false,
    val shuffle: Boolean = false,
    val repeat: Int = REPEAT_ALL,
    val queue: List<String> = emptyList(),
    val error: String? = null,
    val advancing: Boolean = false,
    val nextId: String? = null,
    val currentIndex: Int? = null,
    val queueRevision: Long = 0L,
)

/** Media3 destinations are final indices. Removing an earlier row shifts the current item left. */
fun PlaybackState.playNextDestination(index: Int): Int? {
    val current = currentIndex ?: return null
    if (!connected || shuffle || repeat != REPEAT_ALL || current !in queue.indices || index !in queue.indices || index == current) return null
    if (current == queue.lastIndex && index == 0) return index
    return if (index < current) current else current + 1
}
