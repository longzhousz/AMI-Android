package com.longzhousz.ami.core

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal fun Song.searchDocument(): String = MusicQuery.normalize("$title $album $artist")

internal fun queueSourceFilter(hidden: Set<String>): ((String) -> Boolean)? {
    val online = "netease" !in hidden
    val local = "local" !in hidden
    if (online && local) return null
    return { id -> if (id.startsWith("netease:")) online else local }
}

/** Keep the ordinary unfiltered queue as-is. Hidden sources only affect display numbers. */
internal class QueueRows(
    val ids: List<String>,
    visible: ((String) -> Boolean)?,
) {
    private val indices = visible?.let { show -> ids.indices.filter { show(ids[it]) } }
    val size = indices?.size ?: ids.size

    fun indexAt(row: Int): Int = indices?.get(row) ?: row

    fun indexForNumber(number: Int): Int = indexAt(number - 1)

    fun rowOf(index: Int?): Int? {
        if (index == null || index !in ids.indices) return null
        return (indices?.binarySearch(index) ?: index).takeIf { it >= 0 }
    }
}

/** A single pass over visible occurrences. Never expand the queue into another song list. */
internal suspend fun QueueRows.timing(
    currentIndex: Int? = null,
    read: (String) -> Song?,
): QueueTiming? {
    if (size == 0) return null
    val context = currentCoroutineContext()
    var total = 0L
    var current = 0L
    var throughCurrent = 0L
    for (row in 0 until size) {
        if (row % 64 == 0) context.ensureActive()
        val index = indexAt(row)
        val duration = read(ids[index])?.duration ?: return null
        if (duration <= 0L || duration > Long.MAX_VALUE - total) return null
        total += duration
        if (index == currentIndex) {
            current = duration
            throughCurrent = total
        }
    }
    return QueueTiming(total, current, total - throughCurrent)
}

internal class QueueTiming(
    val totalMs: Long,
    private val current: Long,
    private val following: Long,
) {
    fun remainingMs(position: Long): Long? = if (current > 0L) following + (current - position.coerceIn(0L, current)) else null
}

internal fun queueTimeLabel(ms: Long): String {
    val hour = 3_600_000L
    if (ms < hour) return durationLabel(ms)
    return "${ms / hour}:${durationLabel(ms % hour).padStart(5, '0')}"
}

/** Indices always refer to the input queue, including distinct occurrences of the same track. */
internal data class QueueMatches(
    val indices: List<Int>,
    val count: Int,
    val nextOffset: Int,
)

internal fun queueWindow(
    size: Int,
    offset: Int,
    limit: Int,
): QueueMatches {
    val start = offset.coerceAtMost(size)
    val end = start + minOf(size - start, limit)
    return QueueMatches((start until end).toList(), size, end)
}

/** Page by matching occurrence rather than queue index. A blank query never reads metadata. */
internal suspend fun searchQueue(
    queueSize: Int,
    query: String,
    offset: Int = 0,
    limit: Int = Int.MAX_VALUE,
    document: (Int) -> String?,
): QueueMatches {
    require(queueSize >= 0 && offset >= 0 && limit > 0)
    if (query.isBlank()) return queueWindow(queueSize, offset, limit)
    val term = MusicQuery(query)
    val context = currentCoroutineContext()
    var count = 0
    val indices =
        buildList {
            for (index in 0 until queueSize) {
                if (index % 64 == 0) context.ensureActive()
                val text = document(index) ?: continue
                if (!term.matches(text)) continue
                if (count >= offset && size < limit) add(index)
                count++
            }
        }
    return QueueMatches(indices, count, minOf(offset, count) + indices.size)
}
