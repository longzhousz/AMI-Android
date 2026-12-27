package com.longzhousz.ami.core

import androidx.media3.common.Player
import com.longzhousz.ami.playback.PlaybackState
import com.longzhousz.ami.playback.playNextDestination
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class QueueSearchTest {
    private val track = Song("a", "file:///test", folder = "fixture", title = "晚风", artist = "北岸", album = "Starlight")
    private val other = track.copy(id = "b", title = "白昼", artist = "晴天", album = "Daylight")
    private val library = LibrarySnapshot(listOf(track, other))

    @Test fun timingCountsEachVisibleOccurrenceAndRejectsIncompleteDurations() =
        runBlocking {
            val ids = listOf("a", "netease:42", "b", "a", "b")
            val rows = QueueRows(ids, queueSourceFilter(setOf("netease")))
            val visits = mutableListOf<String>()
            val songs = mapOf("a" to track.copy(duration = 3_600_000L), "b" to other.copy(duration = 5_000L))
            val result =
                checkNotNull(
                    rows.timing(currentIndex = 3) { id ->
                        visits += id
                        songs.getValue(id)
                    },
                )
            assertEquals(listOf("a", "b", "a", "b"), visits)
            assertEquals(7_210_000L, result.totalMs)
            assertEquals(3_604_000L, result.remainingMs(1_000L))
            assertEquals(3_605_000L, result.remainingMs(-1L))
            assertEquals(5_000L, result.remainingMs(Long.MAX_VALUE))
            assertNull(rows.timing(1, songs::get)?.remainingMs(0L))
            assertEquals("2:00:10", queueTimeLabel(result.totalMs))
            assertEquals("59:59", queueTimeLabel(3_599_999L))
            assertNull(QueueRows(ids, null).timing(read = songs::get))
            assertNull(QueueRows(emptyList(), null).timing { error("empty") })
            assertNull(rows.timing { track })
            assertNull(rows.timing { track.copy(duration = Long.MAX_VALUE) })
        }

    @Test fun searchKeepsOriginalIndicesAndVisibleNumbersWhenSourcesAreHidden() =
        runBlocking {
            val ids = listOf("b", "netease:42", "a", "b", "a")
            val rows = QueueRows(ids, queueSourceFilter(setOf("netease")))
            assertNull(queueSourceFilter(emptySet()))
            assertEquals(1, QueueRows(ids, queueSourceFilter(setOf("local"))).indexForNumber(1))
            assertEquals(0, QueueRows(ids, queueSourceFilter(setOf("local", "netease"))).size)
            assertEquals(4, rows.size)
            assertNull(rows.rowOf(1))
            assertNull(rows.rowOf(-1))
            assertNull(rows.rowOf(5))
            assertNull(rows.rowOf(null))
            assertEquals(3, rows.rowOf(4))
            val matches = searchQueue(rows.size, "Starlgiht 北岸 晚风") { row -> library.songDocument(ids[rows.indexAt(row)]) }
            assertEquals(listOf(1, 3), matches.indices)
            assertEquals(listOf(2, 4), matches.indices.map(rows::indexAt))
            assertEquals(2, rows.indexForNumber(2))
            assertEquals(4, rows.indexForNumber(4))
            assertEquals(2, matches.count)
            assertEquals(2, matches.nextOffset)
            assertEquals(track.searchDocument(), library.withFavorite("a", true).songDocument("a"))
        }

    @Test fun anAssistantPageKeepsSparseQueueNumbersBeyondTheFirstThousand() =
        runBlocking {
            val rows = QueueRows(List(1025) { if (it % 100 == 0) "a" else "b" }, visible = null)
            val document = { index: Int -> library.songDocument(rows.ids[index]) }
            val first = searchQueue(rows.size, "晚风", 0, 10, document)
            assertEquals((0..900 step 100).toList(), first.indices)
            assertEquals(11, first.count)
            assertEquals(10, first.nextOffset)
            val last = searchQueue(rows.size, "晚风", first.nextOffset, 10, document)
            assertEquals(QueueMatches(listOf(1000), 11, 11), last)
            assertEquals(1000, rows.rowOf(1000))
            assertEquals(QueueMatches(emptyList(), 11, 11), searchQueue(rows.size, "晚风", Int.MAX_VALUE, 10, document))
        }

    @Test fun pagingWithoutAQuerySkipsAllMetadataLookupsAndBoundsTheOffset() =
        runBlocking {
            assertEquals(QueueMatches(listOf(10, 11), 12, 12), searchQueue(12, " ", 10, 10) { error("metadata read") })
            assertEquals(QueueMatches(emptyList(), 12, 12), searchQueue(12, "", Int.MAX_VALUE, 10) { error("metadata read") })
            assertEquals(QueueMatches(emptyList(), 0, 0), searchQueue(0, "", 0, 10) { error("metadata read") })
            assertEquals(QueueMatches(emptyList(), 0, 0), searchQueue(5, "晴天") { null })
        }

    @Test fun cancellationStopsScanningAnObsoleteQuery() =
        runBlocking {
            var reads = 0
            val worker =
                launch {
                    searchQueue(10_000, "晚风") {
                        if (++reads == 3) cancel()
                        track.searchDocument()
                    }
                    fail("cancelled results were returned")
                }
            worker.join()
            assertTrue(worker.isCancelled)
            assertTrue(reads in 3..64)
        }

    @Test fun aSupersededLibrarySearchStopsBeforeRankingResults() {
        val cancelled = Job().apply { cancel() }
        assertThrows(CancellationException::class.java) {
            library.search("晚风", onlyFavorites = false, recent = false, context = cancelled)
        }
    }

    @Test fun movingOneOccurrenceAfterTheCurrentTrackPreservesAllOthersAndThePlayingItem() {
        for (count in 2..16) {
            val original = List(count) { it }
            val state = PlaybackState(connected = true, queue = List(count) { "same-id" }, id = "same-id")
            for (current in original) {
                for (index in original) {
                    val destination = state.copy(currentIndex = current).playNextDestination(index)
                    if (current == index) {
                        assertNull(destination)
                        continue
                    }
                    val moved = original.toMutableList()
                    moved.add(requireNotNull(destination), moved.removeAt(index))
                    assertEquals(index, moved[(moved.indexOf(current) + 1) % count])
                    assertEquals(original - index, moved - index)
                    if (index == (current + 1) % count) assertEquals(original, moved)
                }
            }
        }
    }

    @Test fun queueEditsDoNotOverridePlaybackModesOrGuessAStalePosition() {
        val state = PlaybackState(connected = true, queue = listOf("a", "b", "a"), currentIndex = 0, id = "a")
        assertEquals(1, state.playNextDestination(2))
        assertNull(state.copy(connected = false).playNextDestination(2))
        assertNull(state.copy(shuffle = true).playNextDestination(2))
        assertNull(state.copy(repeat = Player.REPEAT_MODE_ONE).playNextDestination(2))
        assertNull(state.copy(repeat = Player.REPEAT_MODE_OFF).playNextDestination(2))
        assertNull(state.copy(currentIndex = null).playNextDestination(2))
        assertNull(state.copy(currentIndex = 3).playNextDestination(2))
        assertNull(state.playNextDestination(-1))
        assertNull(state.playNextDestination(3))
    }
}
