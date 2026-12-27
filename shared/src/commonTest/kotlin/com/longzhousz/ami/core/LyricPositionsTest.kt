package com.longzhousz.ami.core

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LyricPositionsTest {
    private val lines =
        listOf(
            LyricLine(0, "北岸"),
            LyricLine(1500, "A . *"),
            LyricLine(1500, "北岸 North"),
            LyricLine(1500, "北岸"),
            LyricLine(3700, "方向 北岸"),
            LyricLine(4000, "北岸"),
            LyricLine(null, "北岸"),
        )

    @Test fun lineNavigationUsesDistinctTimesAndStopsAtTheTrackBoundary() {
        assertEquals(LyricTargets(null, 0, 1500), lyricTargets(lines, 0, 4000))
        assertEquals(LyricTargets(0, 1500, 3700), lyricTargets(lines, 1500, 4000))
        assertEquals(LyricTargets(0, 1500, 3700), lyricTargets(lines, 3699, 4000))
        assertEquals(LyricTargets(1500, 3700, null), lyricTargets(lines, 4000, 4000))
        assertEquals(LyricTargets(null, null, 1500), lyricTargets(lines.drop(1), 0, 4000))
        assertNull(lyricTargets(lines, 900, 0))
        assertNull(lyricTargets(lines.takeLast(1), 1, 1000))
        assertNull(lyricTargets(lines.drop(1), 1, 1000))
    }

    @Test fun resultsKeepDistinctRealTimestampsAndOriginalLineNumbers() =
        runTest {
            val matches = findLyricPositions(lines, " 北岸 ", 4000)
            assertEquals(3, matches.count)
            assertEquals(listOf(LyricPosition(0, 0, 0), LyricPosition(2, 1500, 0), LyricPosition(4, 3700, 3)), matches.hits)
            assertEquals(listOf(LyricPosition(2, 1500, 3)), findLyricPositions(lines, "nOrTh", 4000).hits)
            assertEquals(1, findLyricPositions(lines, ". *", 4000).count)
        }

    @Test fun anAssistantPageAndTheSameUiOccurrenceHaveTheSameTarget() =
        runTest {
            val all = findLyricPositions(lines, "北岸", 4000)
            val second = findLyricPositions(lines, "北岸", 4000, offset = 1, limit = 1)
            assertEquals(all.count, second.count)
            assertEquals(all.hits[1], second.hits.single())
            assertTrue(findLyricPositions(lines, "北岸", 4000, offset = Int.MAX_VALUE).hits.isEmpty())
        }

    @Test fun invalidQueriesUntimedRowsAndTrackBoundariesNeverInventATarget() =
        runTest {
            for (term in listOf("", "  ", "x".repeat(101), ".*")) assertEquals(0, findLyricPositions(lines, term, 4000).count)
            assertEquals(0, findLyricPositions(lines, "北岸", 0).count)
            assertEquals(0, findLyricPositions(lines.takeLast(2), "北岸", 4000).count)
        }

    @Test fun cancelledSearchStopsBeforeReadingTheRestOfTheDocument() =
        runTest {
            var reads = 0
            val work = Job()
            val rows =
                object : AbstractList<LyricLine>() {
                    override val size = 8000

                    override fun get(index: Int): LyricLine {
                        if (++reads == 8) work.cancel()
                        return LyricLine(index.toLong(), "fixture")
                    }
                }
            val job = launch(work, start = CoroutineStart.UNDISPATCHED) { findLyricPositions(rows, "n", 9000) }
            job.join()
            assertTrue(job.isCancelled)
            assertTrue(reads in 8..34)
        }
}
