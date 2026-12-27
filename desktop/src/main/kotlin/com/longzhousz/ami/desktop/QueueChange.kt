package com.longzhousz.ami.desktop

import com.longzhousz.ami.core.Song
import com.longzhousz.ami.playback.PlayMode
import com.longzhousz.ami.playback.PlaybackState

internal data class EditedQueue(
    val songs: List<Song>,
    val index: Int,
)

/** Indices are occurrence positions. A missing source inserts, a missing destination removes. */
internal data class QueueChange(
    val song: Song,
    val from: Int?,
    val to: Int?,
) {
    fun inverse() = QueueChange(song, to, from)

    private fun applicable(
        rows: List<Song>,
        selected: Int,
        undoFirstInsert: Boolean,
    ): Boolean {
        val validCursor = if (rows.isEmpty()) selected == -1 else selected in rows.indices
        if (!validCursor || from == to) return false
        if (from != null && rows.getOrNull(from) != song) return false
        if (from == selected) return undoFirstInsert && rows.size == 1 && to == null
        val last = if (from == null) rows.size else rows.lastIndex
        return to == null || to in 0..last
    }

    fun applyTo(
        rows: List<Song>,
        selected: Int,
        undoFirstInsert: Boolean = false,
    ): EditedQueue? {
        if (!applicable(rows, selected, undoFirstInsert)) return null
        var active = selected
        val edited = ArrayList<Song>(rows.size + if (from == null) 1 else 0)
        edited.addAll(rows)
        if (from != null) {
            edited.removeAt(from)
            if (from < active) active--
        }
        if (to != null) {
            edited.add(to, song)
            if (to <= active) active++
        }
        return EditedQueue(edited, if (edited.isEmpty()) -1 else active.coerceAtLeast(0))
    }
}

internal fun PlaybackState.enqueueProblem(
    song: Song,
    next: Boolean,
): String? {
    if (song.neteaseId != null || id?.startsWith("netease:") == true) return desktopText("queue.local")
    if (!next || queue.isEmpty()) return null
    if (shuffle || repeat != PlayMode.Loop.repeat) return desktopText("queue.loop")
    val at = currentIndex ?: return desktopText("queue.changed")
    if (queue.size > 1 && queue[(at + 1) % queue.size] == song.id) return desktopText("queue.alreadyNext")
    return null
}
