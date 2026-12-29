package com.longzhousz.ami.data

import com.longzhousz.ami.ListeningQuestion
import com.longzhousz.ami.ListeningSpan
import com.longzhousz.ami.ListeningTopic
import com.longzhousz.ami.core.*
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate

/** The existing stats.report scale/anchor request and response stay unchanged. */
internal fun ListeningQuestion.toStatsRequest(): JSONObject = JSONObject().put("window", span.name).put("topic", topic.name).put("limit", limit)

internal fun JSONObject.statsQuestion(): ListeningQuestion? {
    if (length() != 3) return null
    val span = ListeningSpan.entries.firstOrNull { it.name == opt("window") } ?: return null
    val topic = ListeningTopic.entries.firstOrNull { it.name == opt("topic") } ?: return null
    val limit = (opt("limit") as? Int)?.takeIf { it in 1..5 } ?: return null
    return ListeningQuestion(span, topic, limit)
}

internal fun ListeningBrief.toStatsResponse(): JSONObject =
    question
        .toStatsRequest()
        .put("start", dates.selected.start.toString())
        .put("last", dates.selected.last.toString())
        .put("previousStart", dates.preceding.start.toString())
        .put("previousLast", dates.preceding.last.toString())
        .put("totalMillis", figures.totalMillis)
        .put("songs", figures.songs)
        .put("artists", figures.artists)
        .put("albums", figures.albums)
        .put("activeDays", figures.activeDays)
        .put("newSongs", figures.newSongs)
        .put("newMillis", figures.newMillis)
        .put("previousMillis", figures.previousMillis)
        .put("incomplete", incomplete)
        .put("firstDay", started?.toString())
        .put(
            "ranking",
            JSONArray(ranking.map { JSONObject().put("title", it.title).put("credit", it.credit).put("millis", it.millis) }),
        ).apply {
            peaks?.let {
                put("peakDay", it.day.toString())
                put("peakDayMillis", it.dayMillis)
                put("peakHour", it.hour)
                put("peakHourMillis", it.hourMillis)
                put("longestStreak", it.streak)
            }
        }

/** Decode only the native result of stats.report, never JSON supplied by a model. */
internal fun JSONObject.statsBrief(question: ListeningQuestion): ListeningBrief {
    fun date(name: String): LocalDate = LocalDate.parse(getString(name))
    val figures =
        ListeningFigures(
            getLong("totalMillis"),
            getInt("songs"),
            getInt("artists"),
            getInt("albums"),
            getInt("activeDays"),
            getInt("newSongs"),
            getLong("newMillis"),
            (opt("previousMillis") as? Number)?.toLong(),
        )
    val results = getJSONArray("ranking")
    val ranking =
        List(minOf(question.limit, results.length())) { index ->
            val item = results.getJSONObject(index)
            ListeningEntry(item.getString("title"), item.getString("credit"), item.getLong("millis"))
        }
    val peaks = if (has("peakDay")) ListeningPeaks(date("peakDay"), getLong("peakDayMillis"), getInt("peakHour"), getLong("peakHourMillis"), getInt("longestStreak")) else null
    return ListeningBrief(
        question,
        ListeningDatesPair(ListeningDates(date("start"), date("last")), ListeningDates(date("previousStart"), date("previousLast"))),
        figures,
        peaks,
        ranking,
        getBoolean("incomplete"),
        if (has("firstDay")) date("firstDay") else null,
    )
}
