package com.longzhousz.ami.core

import com.longzhousz.ami.ListeningQuestion
import com.longzhousz.ami.ListeningSpan
import com.longzhousz.ami.ListeningTopic
import com.longzhousz.ami.MusicLookup
import com.longzhousz.ami.MusicSource
import com.longzhousz.ami.safeMusicText
import java.time.LocalDate
import kotlin.math.roundToInt

/** Both ends are visible calendar dates. SQL uses the following midnight as its exclusive end. */
data class ListeningDates(
    val start: LocalDate,
    val last: LocalDate,
) {
    init {
        require(!last.isBefore(start))
    }

    val label: String get() = if (start == last) start.toString() else "$start 至 $last"
}

data class ListeningDatesPair(
    val selected: ListeningDates,
    val preceding: ListeningDates,
)

fun ListeningSpan.dates(today: LocalDate): ListeningDatesPair {
    val calendar =
        when (this) {
            ListeningSpan.WEEK -> ListeningPeriod(ListeningScale.WEEK, today)
            ListeningSpan.LAST_WEEK -> ListeningPeriod(ListeningScale.WEEK, today.minusWeeks(1))
            ListeningSpan.MONTH -> ListeningPeriod(ListeningScale.MONTH, today)
            ListeningSpan.LAST_MONTH -> ListeningPeriod(ListeningScale.MONTH, today.minusMonths(1))
            ListeningSpan.YEAR -> ListeningPeriod(ListeningScale.YEAR, today)
            ListeningSpan.LAST_YEAR -> ListeningPeriod(ListeningScale.YEAR, today.minusYears(1))
            else -> null
        }
    if (calendar == null) {
        val days =
            when (this) {
                ListeningSpan.DAYS_7 -> 7L
                ListeningSpan.DAYS_30 -> 30L
                else -> 1L
            }
        val last = if (this == ListeningSpan.YESTERDAY) today.minusDays(1) else today
        val start = last.minusDays(days - 1)
        return ListeningDatesPair(ListeningDates(start, last), ListeningDates(start.minusDays(days), last.minusDays(days)))
    }
    val last = minOf(today, calendar.end.minusDays(1))
    val previous = calendar.move(-1)
    val elapsed = last.toEpochDay() - calendar.start.toEpochDay()
    val previousLast = minOf(previous.start.plusDays(elapsed), previous.end.minusDays(1))
    return ListeningDatesPair(ListeningDates(calendar.start, last), ListeningDates(previous.start, previousLast))
}

// Short answers should distinguish a two-minute track from a two-minute, forty-second total.
private fun answerTime(millis: Long): String {
    val seconds = millis / 1000 % 60
    return if (millis in 60_000L until 3_600_000L && seconds > 0L) "${millis / 60_000} 分 $seconds 秒" else listeningTimeLabel(millis)
}

/** An assistant answer never contains a file path, stream URL, device identifier or a playback target. */
data class ListeningEntry(
    val title: String,
    val credit: String,
    val millis: Long,
) {
    val timeLabel get() = answerTime(millis)

    /** The denominator includes all recorded listening, including entries outside the displayed top N. */
    fun shareLabel(totalMillis: Long): String {
        val tenths = (shareOf(totalMillis) * 1000).roundToInt()
        return when {
            totalMillis <= 0L -> "—"
            tenths == 0 && millis > 0L -> "<0.1%"
            tenths == 1000 && millis < totalMillis -> ">99.9%"
            tenths % 10 == 0 -> "${tenths / 10}%"
            else -> "${tenths / 10}.${tenths % 10}%"
        }
    }

    fun shareOf(totalMillis: Long): Float = if (totalMillis > 0L) (millis.toFloat() / totalMillis).coerceIn(0f, 1f) else 0f
}

/** A chart row is evidence about a past listen, never authority to resume a particular recording. */
fun ListeningBrief.rankLookup(
    index: Int,
    source: String,
): MusicLookup? {
    val entry = ranking.getOrNull(index) ?: return null
    val album = question.topic == ListeningTopic.ALBUMS
    if (source !in setOf(MusicSource.LOCAL, MusicSource.NETEASE, MusicSource.QQ_MUSIC)) return null
    if (album && source == MusicSource.QQ_MUSIC) return null
    val title = entry.title.trim()
    if (title.length !in 1..100) return null
    val credit =
        entry.credit
            .trim()
            .takeUnless { it in setOf("多位艺人", "未知艺人") }
            .orEmpty()
    val label = "$credit $title".trim()
    if (!safeMusicText(label) || Handoff.request(label) != null) return null
    return MusicLookup(if (label.length <= 100) label else title, source, album)
}

data class ListeningFigures(
    val totalMillis: Long,
    val songs: Int,
    val artists: Int,
    val albums: Int,
    val activeDays: Int,
    val newSongs: Int,
    val newMillis: Long,
    val previousMillis: Long?,
)

private fun ListeningFigures.collectionLabel(): String =
    listOfNotNull(
        "$songs 首歌",
        "$artists 位艺人".takeIf { artists > 0 },
        "$albums 张专辑".takeIf { albums > 0 },
        "$activeDays 个听歌日".takeIf { activeDays > 0 },
    ).joinToString(" · ")

data class ListeningPeaks(
    val day: LocalDate,
    val dayMillis: Long,
    val hour: Int,
    val hourMillis: Long,
    val streak: Int,
)

data class ListeningBrief(
    val question: ListeningQuestion,
    val dates: ListeningDatesPair,
    val figures: ListeningFigures,
    val peaks: ListeningPeaks? = null,
    val ranking: List<ListeningEntry> = emptyList(),
    val incomplete: Boolean = false,
    val started: LocalDate? = null,
) {
    val title get() = question.span.label + " · " + question.topic.label
    val rankingLabel get() =
        when (question.topic) {
            ListeningTopic.SUMMARY -> "听得最久的歌"
            ListeningTopic.DISCOVERIES -> "初听排行 · 按实际时长"
            else -> "按实际时长排序"
        }

    val headline get() =
        when {
            question.topic == ListeningTopic.COUNTS -> "没有逐次播放记录"
            figures.totalMillis == 0L -> "这段时间没有聆听记录"
            question.topic == ListeningTopic.DISCOVERIES -> "初听 ${figures.newSongs} 首 · ${answerTime(figures.newMillis)}"
            else -> "听了 ${answerTime(figures.totalMillis)}"
        }

    val explanation get() =
        buildList {
            if (question.topic == ListeningTopic.COUNTS) add("AMI 只累计实际播放时长，不能据此推算播放次数。")
            if (figures.totalMillis > 0) {
                if (question.topic == ListeningTopic.COUNTS || question.topic == ListeningTopic.DISCOVERIES) add("总时长 ${answerTime(figures.totalMillis)}")
                add(figures.collectionLabel())
                if (figures.activeDays > 1) add("听歌日平均 ${answerTime(figures.totalMillis / figures.activeDays)}")
                if (question.topic == ListeningTopic.DISCOVERIES) add("初听指 AMI 在这段时间首次记录到的歌。")
                if (ranking.isEmpty() && question.topic in setOf(ListeningTopic.ARTISTS, ListeningTopic.ALBUMS)) add("歌曲署名信息不足，暂时排不出榜单。")
                if (peaks != null) {
                    add("最长连续 ${peaks.streak} 天")
                    add("听得最久的一天是 ${peaks.day}，共 ${answerTime(peaks.dayMillis)}")
                    if (peaks.hourMillis > 0) add("听歌时长最高的时段是 ${peaks.hour}:00–${peaks.hour + 1}:00，累计 ${answerTime(peaks.hourMillis)}")
                }
            }
            if (question.topic == ListeningTopic.COMPARISON || (question.topic == ListeningTopic.SUMMARY && figures.previousMillis != null)) add(comparison())
        }

    val caution: String? get() =
        when {
            incomplete -> "有部分记录缺失，以上仅统计已保存的时长。"
            started == null -> "开始听歌后，就能在这里查看统计。"
            started > dates.selected.last -> "AMI 从 $started 才有记录。"
            started > dates.selected.start -> "这段时间从 $started 开始有记录。"
            else -> null
        }

    private fun comparison(): String {
        val earlier = figures.previousMillis ?: return "上期或本期记录不足，暂不比较。"
        val before = dates.preceding.label
        val delta = figures.totalMillis - earlier
        return when {
            earlier == 0L -> "上期（$before）没有听歌记录。"
            delta > 0 -> "比 $before 多听了 ${answerTime(delta)}"
            delta < 0 -> "比 $before 少听了 ${answerTime(-delta)}"
            else -> "与 $before 听歌时长相同。"
        }
    }
}
