package com.longzhousz.ami.core

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal const val LYRIC_QUERY_LIMIT = 100

/** A command stays relative to the line visible when it was sent, even after model latency. */
internal data class LyricTargets(
    val previous: Long?,
    val current: Long?,
    val next: Long?,
)

internal fun lyricTargets(
    lines: List<LyricLine>,
    position: Long,
    duration: Long,
): LyricTargets? {
    if (duration <= 0 || lines.firstOrNull()?.time == null) return null

    fun timeAt(index: Int) = lines.getOrNull(index)?.time?.takeIf { it in 0 until duration }

    // active() returns the last line at a timestamp. The previous distinct time is
    // the one active just before it, regardless of parallel original/translation lines.
    val active = Lyrics.active(lines, position.coerceIn(0, duration - 1))
    val current = timeAt(active)
    val previous = current?.takeIf { it > 0 }?.let { timeAt(Lyrics.active(lines, it - 1)) }
    val next = timeAt(active + 1)
    return if (current == null && next == null) null else LyricTargets(previous, current, next)
}

/** The original line index also identifies any aligned translation. No lyric text is copied. */
internal data class LyricPosition(
    val line: Int,
    val timeMs: Long,
    val matchStart: Int,
)

internal data class LyricPositions(
    val hits: List<LyricPosition>,
    val count: Int,
)

/** Search one already-loaded, time-sorted document. Two rows at one timestamp share a seek target. */
internal suspend fun findLyricPositions(
    lines: List<LyricLine>,
    query: String,
    duration: Long,
    offset: Int = 0,
    limit: Int = Int.MAX_VALUE,
): LyricPositions {
    require(offset >= 0 && limit > 0)
    val term = query.trim()
    if (term.length !in 1..LYRIC_QUERY_LIMIT || duration <= 0) return LyricPositions(emptyList(), 0)
    val context = currentCoroutineContext()
    var count = 0
    var previous = -1L
    val hits =
        buildList {
            for ((index, line) in lines.withIndex()) {
                if (index % 32 == 0) context.ensureActive()
                val time = line.time ?: continue
                if (time !in 0 until duration || time == previous) continue
                val start = line.text.indexOf(term, ignoreCase = true)
                if (start < 0) continue
                previous = time
                if (count >= offset && size < limit) add(LyricPosition(index, time, start))
                count++
            }
        }
    return LyricPositions(hits, count)
}
