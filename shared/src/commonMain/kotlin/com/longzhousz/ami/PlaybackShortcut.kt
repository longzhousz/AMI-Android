package com.longzhousz.ami

import com.longzhousz.ami.core.LYRIC_QUERY_LIMIT
import com.longzhousz.ami.core.durationLabel

const val REPLAY_CURRENT_LINE = "replay_current_line"
const val PREVIOUS_LYRIC_LINE = "previous_lyric_line"
const val NEXT_LYRIC_LINE = "next_lyric_line"

/** Exact, single-purpose requests that can go straight through the registered native tools. */
sealed interface PlaybackShortcut {
    data class Control(
        val action: String,
        val mode: String? = null,
        val positionMs: Long? = null,
        val offsetMs: Long? = null,
    ) : PlaybackShortcut

    enum class Current : PlaybackShortcut { Progress, Quality, QueueTime }

    data class Favorite(
        val liked: Boolean? = null,
    ) : PlaybackShortcut {
        val tool get() = if (liked == null) "favorite_read" else "favorite_set"
    }

    enum class Line(
        val action: String,
    ) : PlaybackShortcut {
        Previous(PREVIOUS_LYRIC_LINE),
        Replay(REPLAY_CURRENT_LINE),
        Next(NEXT_LYRIC_LINE),
    }

    data object UndoQueue : PlaybackShortcut

    data object Help : PlaybackShortcut

    data class Lyric(
        val query: String,
        val occurrence: Int? = null,
    ) : PlaybackShortcut

    data class Queue(
        val query: String,
    ) : PlaybackShortcut

    data class Page(
        val forward: Boolean,
        val lyrics: Boolean = false,
    ) : PlaybackShortcut

    /** A short numbered reply must never be re-resolved against a fresh queue or an older search. */
    data class Pick(
        val page: PlaybackPage,
        val number: Int,
    ) : PlaybackShortcut {
        val tool get() = if (page is DisplayedQueue) "queue_control" else "playback_control"
    }

    data class Select(
        val number: Int,
        val action: String,
    ) : PlaybackShortcut
}

/** Preserve read-only intent if a component selection or an unavailable tool sends this turn to the model. */
fun PlaybackShortcut.isPlaybackQuery(): Boolean =
    when (this) {
        is PlaybackShortcut.Current, is PlaybackShortcut.Queue, is PlaybackShortcut.Page, PlaybackShortcut.Help -> true
        is PlaybackShortcut.Favorite -> liked == null
        is PlaybackShortcut.Lyric -> occurrence == null
        is PlaybackShortcut.Control, is PlaybackShortcut.Line, is PlaybackShortcut.Select, is PlaybackShortcut.Pick, PlaybackShortcut.UndoQueue -> false
    }

sealed interface PlaybackPage {
    val query: String
    val previousOffset: Int?
    val nextOffset: Int?

    fun offsetFor(page: PlaybackShortcut.Page): Int? = if (page.forward) nextOffset else previousOffset
}

data class DisplayedQueue(
    val batchId: String,
    val tracks: List<QueueReplyTrack>,
    override val query: String = "",
    override val previousOffset: Int? = null,
    override val nextOffset: Int? = null,
) : PlaybackPage

data class QueueReplyTrack(
    val number: Int,
    val title: String,
    val current: Boolean,
    val subtitle: String = "",
) {
    fun displayText(): String {
        val label = if (subtitle.isEmpty()) title else "$title · $subtitle"
        return (if (current) "● " else "") + "$number. $label"
    }
}

data class DisplayedLyricTimes(
    override val query: String,
    val positions: List<Long>,
    val playbackRevision: Long,
    val lyricRevision: String?,
    val offset: Int,
    override val previousOffset: Int?,
    override val nextOffset: Int?,
) : PlaybackPage {
    fun shows(number: Int) = number - 1 - offset in positions.indices

    fun label(index: Int) = (offset + index + 1).toString() + ". " + durationLabel(positions[index])
}

private val prefix = Regex("""^(?:请帮我|帮我|请|麻烦|please\s+)\s*""")
private val queueFilter = Regex("""^(?:在|从)?(?:当前)?(?:播放)?队列(?:里|中)?\s*(?:搜索|搜一下|查找|找一下|找|搜)\s*(.+)$""")
private const val QUEUE_NAME = """(?:当前)?(?:播放)?队列(?:里|中)?"""
private const val ORDINAL = """第\s*($COMMAND_NUMBER)\s*"""
private const val TRACK_NUMBER = """${ORDINAL}首(?:歌)?"""
private val queuePick = Regex("""(?:播放|切到|跳到|听|放|播)?\s*(?:刚才的?|刚刚的?)?\s*$TRACK_NUMBER""")
private val lyricPick = Regex("""(?:跳到|定位到|重听)?\s*$ORDINAL(?:处|次)""")
private const val QUEUE_ORDINAL = """${QUEUE_NAME}的?\s*$TRACK_NUMBER"""
private val queueActions =
    listOf(
        Regex("""(?:播放|跳到|切到)\s*$QUEUE_ORDINAL""") to "jump",
        Regex("""(?:把|将)?\s*$QUEUE_ORDINAL\s*(?:排到下一首|排在下一首|放到下一首|下一首播放)""") to "play_next",
        Regex("""移除\s*$QUEUE_ORDINAL""") to "remove",
        Regex("""从$QUEUE_NAME\s*移除\s*$TRACK_NUMBER""") to "remove",
        Regex("""(?:把|将)?\s*$QUEUE_ORDINAL\s*移除""") to "remove",
    )
private val seekTime = Regex("""^(?:跳到|定位到|快进到|seek to)\s*([0-9０-９]{1,5})[:：]([0-5０-５][0-9０-９])$""")
private val seekAmount = Regex("""(跳到|定位到|快进到|快进|前进|快退|后退|回退|倒退)\s*(.+)""")
private val singleTimeUnit = Regex("""($COMMAND_NUMBER|半)\s*(秒钟?|分钟?)""")
private val minutesAndSeconds = Regex("""($COMMAND_NUMBER)\s*分钟?\s*(?:半|($COMMAND_NUMBER)\s*秒钟?)""")
private val lyricLookup = Regex("""^(?:在)?(?:当前|本曲)?歌词(?:里|中)?\s*(?:搜索|查找|找一下|找|搜)\s*(.+)$""")
private val lyricJump = Regex("""^(?:跳到|定位到)\s*(?:$ORDINAL(?:处|次)(?:出现的)?)?\s*(?:歌词|唱到|唱)\s*(.+?)(?:的地方|那句)?$""")
private val queueQualifiers = listOf("，", "。", "然后", "接着", "并播放", "并且", "先别", "不要")
private val searchQuotes = mapOf('「' to '」', '“' to '”', '《' to '》', '"' to '"')

fun parsePlaybackShortcut(
    input: String,
    page: PlaybackPage? = null,
): PlaybackShortcut? {
    if (input.length !in 2..128) return null
    val text =
        input
            .trim()
            .lowercase()
            .removePrefix("请你")
            .replaceFirst(prefix, "")
            .trimEnd('。', '!', '！')
            .trim()
    val question = text.trimEnd('?', '？').trimEnd()
    if (page != null && (question == "下一页" || question == "上一页")) {
        return PlaybackShortcut.Page(question == "下一页", lyrics = page is DisplayedLyricTimes)
    }
    when (question) {
        "播放指令", "查看播放指令", "播放帮助", "有哪些播放指令" -> return PlaybackShortcut.Help
        "当前歌曲红心状态", "查看当前歌曲红心状态", "这首歌有红心吗", "这首歌加过红心吗" -> return PlaybackShortcut.Favorite()
        "现在播放的是什么", "现在放的是什么歌", "现在在放什么", "这是什么歌", "当前播放", "播放进度", "播放到哪了", "now playing" -> return PlaybackShortcut.Current.Progress
        "当前音质", "查看当前音质", "播放音质", "现在是什么音质", "这首歌是什么音质", "这首歌的音质" -> return PlaybackShortcut.Current.Quality
        "队列时长", "查看队列时长", "播放队列时长", "队列总时长", "播放队列总时长", "队列剩余时长", "队列还剩多久", "播放队列还剩多久", "到队尾还有多久" -> return PlaybackShortcut.Current.QueueTime
        "队列", "当前队列", "播放队列", "查看队列", "查看播放队列", "看看播放队列", "队列里有哪些歌", "播放队列里有哪些歌", "show queue" -> return PlaybackShortcut.Queue("")
        "队列下一页", "播放队列下一页", "继续看队列" -> return PlaybackShortcut.Page(true)
        "队列上一页", "播放队列上一页" -> return PlaybackShortcut.Page(false)
        "歌词下一页", "继续看歌词位置" -> return PlaybackShortcut.Page(forward = true, lyrics = true)
        "歌词上一页" -> return PlaybackShortcut.Page(forward = false, lyrics = true)
    }
    if (question != text) return parsePlaybackTarget(question)?.takeIf(PlaybackShortcut::isPlaybackQuery)
    return when (text) {
        "给这首歌加红心", "给当前歌曲加红心", "给这首歌点红心", "给当前歌曲点红心", "把当前这首加红心", "把这首歌加红心" -> PlaybackShortcut.Favorite(true)
        "取消这首歌的红心", "取消当前歌曲的红心", "取消当前歌曲红心" -> PlaybackShortcut.Favorite(false)
        "暂停", "暂停一下", "暂停播放", "pause" -> PlaybackShortcut.Control("pause")
        "继续播放", "恢复播放", "resume" -> PlaybackShortcut.Control("resume")
        "下一首", "切到下一首", "播放下一首", "next track" -> PlaybackShortcut.Control("next")
        "上一首", "切到上一首", "播放上一首", "previous track" -> PlaybackShortcut.Control("previous")
        "列表循环", "切换到列表循环" -> PlaybackShortcut.Control("mode", "loop")
        "单曲循环", "切换到单曲循环" -> PlaybackShortcut.Control("mode", "one")
        "随机播放", "切换到随机播放" -> PlaybackShortcut.Control("mode", "shuffle")
        "再听这句", "再听一遍这句", "重听这句", "重听这一句", "重听当前歌词" -> PlaybackShortcut.Line.Replay
        "上一句", "上一句歌词", "跳到上一句", "重听上一句", "回到上一句" -> PlaybackShortcut.Line.Previous
        "下一句", "下一句歌词", "跳到下一句" -> PlaybackShortcut.Line.Next
        "撤销队列操作", "撤销上次队列操作", "撤销刚才的队列操作", "撤销队列调整", "撤销刚才的队列调整", "undo queue change" -> PlaybackShortcut.UndoQueue
        else -> page?.pick(text) ?: parsePlaybackTarget(text)
    }
}

private fun PlaybackPage.pick(text: String): PlaybackShortcut.Pick? {
    val pattern = if (this is DisplayedQueue) queuePick else lyricPick
    val ordinal = pattern.matchEntire(text)?.groupValues?.get(1) ?: return null
    return PlaybackShortcut.Pick(this, positiveNumber(ordinal) ?: return null)
}

private fun parsePlaybackTarget(text: String): PlaybackShortcut? = parseSeekRequest(text) ?: parseLyricRequest(text) ?: parseQueueRequest(text)

private fun parseSeekRequest(text: String): PlaybackShortcut.Control? {
    seekTime.matchEntire(text)?.destructured?.let { (minutes, seconds) ->
        return PlaybackShortcut.Control("seek", positionMs = (minutes.toLong() * 60 + seconds.toLong()) * 1000)
    }
    val (direction, amount) = seekAmount.matchEntire(text)?.destructured ?: return null
    val time = spokenTimeMs(amount) ?: return null
    if (direction.endsWith("到")) return PlaybackShortcut.Control("seek", positionMs = time)
    if (time == 0L) return null
    val offset = if (direction == "快进" || direction == "前进") time else -time
    return PlaybackShortcut.Control("seek_relative", offsetMs = offset)
}

private fun spokenTimeMs(text: String): Long? {
    singleTimeUnit.matchEntire(text)?.let {
        val (amount, unit) = it.destructured
        val scale = if (unit.startsWith('分')) 60_000L else 1000L
        if (amount == "半") return scale / 2
        val value = commandNumber(amount)?.takeIf { number -> number <= 99_999 } ?: return null
        return value * scale
    }
    val (minutes, seconds) = minutesAndSeconds.matchEntire(text)?.destructured ?: return null
    val whole = commandNumber(minutes)?.takeIf { it <= 99_999 } ?: return null
    val remainder =
        when {
            seconds.isEmpty() -> 30
            seconds.length == 2 && seconds.first() in "零〇" && seconds.last() in "一二两三四五六七八九" -> commandNumber(seconds.takeLast(1))
            else -> commandNumber(seconds)?.takeIf { it < 60 }
        } ?: return null
    return (whole * 60L + remainder) * 1000
}

private fun parseQueueRequest(text: String): PlaybackShortcut? {
    if ("队列" !in text) return null
    val lookup = queueFilter.matchEntire(text)?.groupValues?.get(1)
    if (lookup != null) {
        val title = searchPhrase(lookup, 100, requireQuotes = queueQualifiers.any(lookup::contains)) ?: return null
        return PlaybackShortcut.Queue(title)
    }
    for ((pattern, action) in queueActions) {
        val ordinal = pattern.matchEntire(text)?.groupValues?.get(1) ?: continue
        return PlaybackShortcut.Select(positiveNumber(ordinal) ?: return null, action)
    }
    return null
}

/** Only a single pair of quotes can make punctuation or command words part of a literal title. */
private fun searchPhrase(
    raw: String,
    limit: Int,
    requireQuotes: Boolean,
): String? {
    val quoted = raw.length >= 2 && searchQuotes[raw.first()] == raw.last()
    if (requireQuotes && !quoted) return null
    val term = (if (quoted) raw.substring(1, raw.lastIndex) else raw).trim()
    return term.takeIf { it.length in 1..limit && it.none { c -> c in searchQuotes || c in searchQuotes.values } }
}

/** A jump requires one quoted phrase so additional instructions cannot be mistaken for lyrics. */
private fun parseLyricRequest(text: String): PlaybackShortcut.Lyric? {
    if ("歌词" !in text && '唱' !in text) return null
    val jump = lyricJump.matchEntire(text)
    val raw = jump?.groupValues?.get(2) ?: lyricLookup.matchEntire(text)?.groupValues?.get(1) ?: return null
    val term = searchPhrase(raw, LYRIC_QUERY_LIMIT, requireQuotes = jump != null) ?: return null
    if (jump == null) return PlaybackShortcut.Lyric(term)
    val ordinal = jump.groupValues[1]
    return PlaybackShortcut.Lyric(term, if (ordinal.isEmpty()) 1 else positiveNumber(ordinal) ?: return null)
}

private fun positiveNumber(text: String): Int? = commandNumber(text)?.takeIf { it > 0 }
