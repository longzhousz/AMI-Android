package com.longzhousz.ami.desktop

import com.longzhousz.ami.core.Song
import org.junit.Test
import kotlin.test.*

class QueueChangeTest {
    private val song = Song(id = "one", title = "One", uri = "one.wav", folder = "")
    private val duplicate = song.copy()
    private val other = song.copy(id = "two")
    private val rows = listOf(duplicate, song, other, song.copy(), other.copy())

    @Test
    fun movesAndRemovalsPreserveThePlayingOccurrenceAndAreReversibleAtEveryBoundary() {
        for (cursor in rows.indices) {
            for (from in rows.indices) {
                for (to in rows.indices.toList() + null) {
                    val edit = QueueChange(rows[from], from, to)
                    if (from == cursor || from == to) {
                        assertNull(edit.applyTo(rows, cursor))
                    } else {
                        val changed = assertNotNull(edit.applyTo(rows, cursor))
                        assertSame(rows[cursor], changed.songs[changed.index])
                        if (to != null) assertSame(rows[from], changed.songs[to])
                        val restored = assertNotNull(edit.inverse().applyTo(changed.songs, changed.index))
                        assertEquals(cursor, restored.index)
                        rows.indices.forEach { assertSame(rows[it], restored.songs[it]) }
                    }
                }
            }
        }
    }

    @Test
    fun duplicateInsertionsAtEitherSideOfTheCurrentItemUndoByPosition() {
        for (cursor in rows.indices) {
            for (to in 0..rows.size) {
                val copy = song.copy()
                val edit = QueueChange(copy, null, to)
                val changed = assertNotNull(edit.applyTo(rows, cursor))
                assertSame(copy, changed.songs[to])
                assertSame(rows[cursor], changed.songs[changed.index])
                val restored = assertNotNull(edit.inverse().applyTo(changed.songs, changed.index))
                assertEquals(cursor, restored.index)
                rows.indices.forEach { assertSame(rows[it], restored.songs[it]) }
            }
        }
    }

    @Test
    fun rejectsStaleSourcesInvalidPositionsAndClearingANormalSelection() {
        assertNull(QueueChange(other, 0, 2).applyTo(rows, 1))
        assertNull(QueueChange(song, -1, 0).applyTo(rows, 1))
        assertNull(QueueChange(song, 1, rows.size).applyTo(rows, 0))
        assertNull(QueueChange(song, null, rows.size + 1).applyTo(rows, 1))
        assertNull(QueueChange(song, 0, null).applyTo(listOf(song), 0))
        assertNull(QueueChange(song, null, 0).applyTo(rows, -1))
        assertNull(QueueChange(song, null, null).applyTo(rows, 1))
    }
}
