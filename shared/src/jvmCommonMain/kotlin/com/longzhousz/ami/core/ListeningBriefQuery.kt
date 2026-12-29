package com.longzhousz.ami.core

import com.longzhousz.ami.ListeningQuestion
import com.longzhousz.ami.ListeningTopic
import java.time.LocalDate

/** The Android and desktop databases share these listening counters. Execute both reads in one snapshot. */
class ListeningBriefQuery(
    private val question: ListeningQuestion,
    today: LocalDate,
) {
    private val dates = question.span.dates(today)
    private val selected = dates.selected
    private val previous = dates.preceding

    val bounds =
        arrayOf(
            selected.start.toEpochDay().toString(),
            selected.last
                .plusDays(1)
                .toEpochDay()
                .toString(),
            previous.start.toEpochDay().toString(),
            previous.last
                .plusDays(1)
                .toEpochDay()
                .toString(),
            unknownListeningArtistKey,
            UNKNOWN_LISTENING_ALBUM_KEY,
        )

    val totalsSql =
        """
        WITH heard AS (
            SELECT track,SUM(millis) AS elapsed FROM listening_song_day
            WHERE day>=?1 AND day<?2 GROUP BY track
        ), days AS (
            SELECT day,SUM(millis) AS elapsed FROM listening_song_day
            WHERE day>=?1 AND day<?2 GROUP BY day
        ), hours AS (
            SELECT hour,SUM(millis) AS elapsed FROM listening_hour
            WHERE day>=?1 AND day<?2 GROUP BY hour
        ), streaks AS (
            SELECT day-ROW_NUMBER() OVER(ORDER BY day) AS series FROM days
        )
        SELECT COALESCE(SUM(h.elapsed),0) AS total,
            COUNT(*) AS songs,
            COUNT(DISTINCT NULLIF(t.artist_key,?5)) AS artists,
            COUNT(DISTINCT NULLIF(t.album_key,?6)) AS albums,
            COUNT(CASE WHEN t.first_day>=?1 AND t.first_day<?2 THEN 1 END) AS discoveries,
            COALESCE(SUM(CASE WHEN t.first_day>=?1 AND t.first_day<?2 THEN h.elapsed ELSE 0 END),0) AS discovered,
            (SELECT COUNT(*) FROM days) AS active_days,
            (SELECT COALESCE(MIN(first_day),-1) FROM listening_tracks) AS started,
            COALESCE((SELECT incomplete FROM listening_status WHERE singleton=1),0) AS incomplete,
            (SELECT COALESCE(SUM(millis),0) FROM listening_song_day WHERE day>=?3 AND day<?4) AS earlier,
            (SELECT day FROM days ORDER BY elapsed DESC,day LIMIT 1) AS peak_day,
            (SELECT MAX(elapsed) FROM days) AS day_elapsed,
            (SELECT hour FROM hours ORDER BY elapsed DESC,hour LIMIT 1) AS peak_hour,
            (SELECT MAX(elapsed) FROM hours) AS hour_elapsed,
            (SELECT COUNT(*) FROM streaks GROUP BY series ORDER BY COUNT(*) DESC LIMIT 1) AS streak
        FROM heard h JOIN listening_tracks t ON t.id=h.track
        """.trimIndent()

    fun summary(
        pendingLoss: Boolean = false,
        read: (String) -> Long,
    ): ListeningBrief {
        val first = read("started").takeIf { it >= 0L }?.let(LocalDate::ofEpochDay)
        val incomplete = pendingLoss || read("incomplete") != 0L
        val earlier = if (!incomplete && first != null && first <= previous.start) read("earlier") else null
        val figures =
            ListeningFigures(
                totalMillis = read("total"),
                songs = read("songs").toInt(),
                artists = read("artists").toInt(),
                albums = read("albums").toInt(),
                activeDays = read("active_days").toInt(),
                newSongs = read("discoveries").toInt(),
                newMillis = read("discovered"),
                previousMillis = earlier,
            )
        val peaks =
            if (question.topic == ListeningTopic.HABITS && figures.totalMillis > 0L) {
                ListeningPeaks(
                    day = LocalDate.ofEpochDay(read("peak_day")),
                    dayMillis = read("day_elapsed"),
                    hour = read("peak_hour").toInt(),
                    hourMillis = read("hour_elapsed"),
                    streak = read("streak").toInt(),
                )
            } else {
                null
            }
        return ListeningBrief(question, dates, figures, peaks, incomplete = incomplete, started = first)
    }

    val rankBounds: Array<String> get() =
        bounds.take(2).toTypedArray() +
            when (question.topic) {
                ListeningTopic.ARTISTS -> arrayOf(unknownListeningArtistKey)
                ListeningTopic.ALBUMS -> arrayOf(UNKNOWN_LISTENING_ALBUM_KEY)
                else -> emptyArray()
            }

    /** Fixed identifiers only. Ties follow My Listening's stable music, artist or album key. */
    fun rankingSql(brief: ListeningBrief): String? {
        if (brief.figures.totalMillis == 0L) return null
        val title: String
        val credit: String
        val key: String
        val filter: String
        when (question.topic) {
            ListeningTopic.SONGS, ListeningTopic.SUMMARY, ListeningTopic.DISCOVERIES -> {
                title = "t.title"
                credit = "t.artist"
                key = "t.music_key"
                filter = if (question.topic == ListeningTopic.DISCOVERIES) "AND t.first_day>=?1 AND t.first_day<?2" else ""
            }

            ListeningTopic.ARTISTS -> {
                title = "MAX(t.artist)"
                credit = "''"
                key = "t.artist_key"
                filter = "AND t.artist_key<>?3"
            }

            ListeningTopic.ALBUMS -> {
                title = "MAX(t.album)"
                credit = "CASE WHEN COUNT(DISTINCT t.artist_key)>1 THEN '多位艺人' ELSE MAX(t.artist) END"
                key = "t.album_key"
                filter = "AND t.album_key<>?3"
            }

            else -> {
                return null
            }
        }
        val limit = if (question.topic == ListeningTopic.SUMMARY) 1 else question.limit
        return """SELECT $title,$credit,SUM(s.millis) AS elapsed
            FROM listening_song_day s JOIN listening_tracks t ON t.id=s.track
            WHERE s.day>=?1 AND s.day<?2 $filter
            GROUP BY $key ORDER BY elapsed DESC,$key LIMIT $limit"""
    }
}
