package com.longzhousz.ami

import com.longzhousz.ami.core.ListeningBrief
import com.longzhousz.ami.core.ListeningBriefQuery
import com.longzhousz.ami.core.ListeningDates
import com.longzhousz.ami.core.ListeningDatesPair
import com.longzhousz.ami.core.ListeningEntry
import com.longzhousz.ami.core.ListeningFigures
import com.longzhousz.ami.core.dates
import com.longzhousz.ami.core.rankLookup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class ListeningDatesTest {
    @Test
    fun partialWeeksMonthsAndLeapYearsCompareTheSameNumberOfCalendarDaysCappedAtMonthEnd() {
        fun days(
            first: String,
            last: String = first,
        ) = ListeningDates(LocalDate.parse(first), LocalDate.parse(last))

        fun verify(
            span: ListeningSpan,
            now: String,
            expected: ListeningDates,
            previous: ListeningDates,
        ) = assertEquals("$span at $now", ListeningDatesPair(expected, previous), span.dates(LocalDate.parse(now)))
        verify(ListeningSpan.TODAY, "2027-01-01", days("2027-01-01"), days("2026-12-31"))
        verify(ListeningSpan.YESTERDAY, "2024-03-01", days("2024-02-29"), days("2024-02-28"))
        verify(ListeningSpan.WEEK, "2025-01-01", days("2024-12-30", "2025-01-01"), days("2024-12-23", "2024-12-25"))
        verify(ListeningSpan.LAST_WEEK, "2025-01-02", days("2024-12-23", "2024-12-29"), days("2024-12-16", "2024-12-22"))
        verify(ListeningSpan.MONTH, "2024-03-31", days("2024-03-01", "2024-03-31"), days("2024-02-01", "2024-02-29"))
        verify(ListeningSpan.LAST_MONTH, "2024-03-31", days("2024-02-01", "2024-02-29"), days("2024-01-01", "2024-01-29"))
        verify(ListeningSpan.YEAR, "2024-12-31", days("2024-01-01", "2024-12-31"), days("2023-01-01", "2023-12-31"))
        verify(ListeningSpan.LAST_YEAR, "2026-01-01", days("2025-01-01", "2025-12-31"), days("2024-01-01", "2024-12-30"))
        verify(ListeningSpan.DAYS_7, "2025-01-02", days("2024-12-27", "2025-01-02"), days("2024-12-20", "2024-12-26"))
        verify(ListeningSpan.DAYS_30, "2024-03-02", days("2024-02-02", "2024-03-02"), days("2024-01-03", "2024-02-01"))
    }

    @Test
    fun anUnknownOrIncompleteBaselineIsNotAZeroAndNeverAdvertisesGrowth() {
        val today = LocalDate.of(2026, 11, 11)
        val query = ListeningBriefQuery(ListeningQuestion(ListeningSpan.WEEK, ListeningTopic.COMPARISON), today)

        fun ask(
            started: Long,
            lost: Boolean = false,
            pendingLoss: Boolean = false,
            earlier: Long = 60_000L,
        ) = query.summary(pendingLoss) { column ->
            when (column) {
                "started" -> started
                "incomplete" -> if (lost) 1 else 0
                "total" -> 360_000L
                "earlier" -> earlier
                else -> 1L
            }
        }
        for (brief in listOf(ask(-1), ask(today.toEpochDay()), ask(0, true), ask(0, pendingLoss = true))) {
            assertNull(brief.figures.previousMillis)
            assertFalse(brief.explanation.any { "多听" in it })
            assertTrue(brief.explanation.any { "不足" in it })
        }
        assertTrue(ask(0).explanation.any { "多听了 5 分钟" in it })
        assertTrue(ask(0, earlier = 0L).explanation.any { "没有听歌记录" in it })
    }

    @Test
    fun shortAnswersKeepSecondsAndRankingSharesIncludeRowsNotShown() {
        val question = ListeningQuestion(ListeningSpan.TODAY, ListeningTopic.SUMMARY)
        val entry = ListeningEntry("日落", "北岸", 120_000)
        val figures = ListeningFigures(160_800, 2, 1, 1, 1, 0, 0, 90_000)
        val result = ListeningBrief(question, question.span.dates(LocalDate.of(2026, 10, 4)), figures, ranking = listOf(entry))
        assertEquals("听了 2 分 40 秒", result.headline)
        assertTrue(result.explanation.any { "多听了 1 分 10 秒" in it })
        assertEquals("2 分钟", entry.timeLabel)
        assertEquals("74.6%", entry.shareLabel(figures.totalMillis))
        assertEquals("100%", entry.shareLabel(entry.millis))
        assertEquals("—", entry.shareLabel(0))
        assertEquals("<0.1%", entry.copy(millis = 1).shareLabel(figures.totalMillis))
        assertEquals(">99.9%", entry.shareLabel(entry.millis + 1))
        assertEquals("不足 1 秒", entry.copy(millis = 10).timeLabel)
        assertEquals("59 分 59 秒", entry.copy(millis = 3_599_999).timeLabel)
        assertEquals("1 小时", entry.copy(millis = 3_600_000).timeLabel)
    }

    @Test
    fun rankingLookupsUseOnlySafeDisplayNamesAndAnExplicitlyChosenSource() {
        fun query(
            topic: ListeningTopic,
            title: String,
            credit: String,
            source: String = MusicSource.LOCAL,
            index: Int = 0,
        ): MusicLookup? {
            val question = ListeningQuestion(ListeningSpan.TODAY, topic)
            val date = LocalDate.of(2026, 10, 4)
            val data =
                ListeningBrief(
                    question,
                    question.span.dates(date),
                    ListeningFigures(120_000, 1, 1, 1, 1, 0, 0, null),
                    ranking = listOf(ListeningEntry(title, credit, 120_000)),
                )
            return data.rankLookup(index, source)
        }
        assertEquals(MusicLookup("南岸 晨光", MusicSource.LOCAL), query(ListeningTopic.SONGS, "晨光", "南岸"))
        assertEquals(MusicLookup("余晖", MusicSource.NETEASE, album = true), query(ListeningTopic.ALBUMS, "余晖", "多位艺人", MusicSource.NETEASE))
        assertEquals("新歌", query(ListeningTopic.DISCOVERIES, "新歌", "未知艺人")?.query)
        assertEquals("南岸", query(ListeningTopic.ARTISTS, "南岸", "")?.query)
        assertEquals("清空队列", query(ListeningTopic.SUMMARY, "清空队列", "")?.query)
        assertNull(query(ListeningTopic.ALBUMS, "专辑", "艺人", MusicSource.QQ_MUSIC))
        assertNull(query(ListeningTopic.SONGS, "秘密", "某人", index = 1))
        assertNull(query(ListeningTopic.SONGS, "秘密", "某人", source = "web"))
        assertNull(query(ListeningTopic.SONGS, "https://example.invalid", "某人"))
        assertNull(query(ListeningTopic.SONGS, "有效标题", "C:\\private\\file"))
        assertNull(query(ListeningTopic.SONGS, "有效标题", "API_KEY: placeholder"))
        assertNull(query(ListeningTopic.SONGS, "长".repeat(101), ""))
    }

    @Test
    fun playbackCountsAreNeverEstimatedFromTrackTotals() {
        val question = ListeningQuestion(ListeningSpan.TODAY, ListeningTopic.COUNTS)
        val brief = ListeningBrief(question, question.span.dates(LocalDate.of(2026, 10, 4)), ListeningFigures(420_000, 3, 2, 2, 1, 1, 30_000, null))
        assertTrue("没有逐次" in brief.headline)
        assertTrue(brief.explanation.any { "7 分钟" in it })
        assertFalse(brief.explanation.any { "3 次" in it })
    }
}
