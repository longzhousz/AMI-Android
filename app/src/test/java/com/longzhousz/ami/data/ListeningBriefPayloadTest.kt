package com.longzhousz.ami.data

import com.longzhousz.ami.ListeningQuestion
import com.longzhousz.ami.ListeningSpan
import com.longzhousz.ami.ListeningTopic
import com.longzhousz.ami.core.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

class ListeningBriefPayloadTest {
    @Test
    fun strictWindowsAndTopicsAreRequiredAndResultsStayAggregate() {
        val date = LocalDate.of(2026, 12, 29)
        val question = ListeningQuestion(ListeningSpan.DAYS_30, ListeningTopic.SONGS)
        val request = question.toStatsRequest()
        assertEquals(question, JSONObject(request.toString()).statsQuestion())
        for (key in listOf("window", "topic", "limit")) {
            assertNull(question.toStatsRequest().apply { remove(key) }.statsQuestion())
        }
        for (invalid in listOf(0, 6, -1, 2.5, "3", true, Int.MAX_VALUE, 100000000000L, JSONObject.NULL)) {
            assertNull(question.toStatsRequest().put("limit", invalid).statsQuestion())
        }
        assertNull(question.toStatsRequest().put("topic", "title,uri").statsQuestion())
        assertNull(question.toStatsRequest().put("window", "20261230").statsQuestion())
        assertNull(question.toStatsRequest().put("anchor", date.toString()).statsQuestion())
        val brief =
            ListeningBrief(
                question,
                question.span.dates(date),
                ListeningFigures(14_000, 2, 2, 2, 1, 1, 1_000, null),
                ranking = listOf(ListeningEntry("冬日", "南岸", 13_000), ListeningEntry("落日", "北岸", 1_000)),
                incomplete = true,
                started = date.minusDays(8),
            )
        val aggregate = JSONObject(brief.toStatsResponse().toString())
        assertEquals(brief, aggregate.statsBrief(question))
        assertFalse(aggregate.has("previousMillis"))
        assertFalse(aggregate.has("origin"))
        val first = aggregate.getJSONArray("ranking").getJSONObject(0)
        assertEquals(setOf("title", "credit", "millis"), first.keys().asSequence().toSet())
        val habits =
            brief.copy(
                question = question.copy(topic = ListeningTopic.HABITS),
                ranking = emptyList(),
                incomplete = false,
                peaks = ListeningPeaks(date, 14_000, 18, 14_000, 1),
                figures = brief.figures.copy(previousMillis = 0),
            )
        assertEquals(habits, JSONObject(habits.toStatsResponse().toString()).statsBrief(habits.question))
    }
}
