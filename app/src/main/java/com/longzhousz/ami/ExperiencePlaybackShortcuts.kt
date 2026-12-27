package com.longzhousz.ami

import com.longzhousz.ami.core.LYRIC_QUERY_LIMIT
import com.longzhousz.ami.core.durationLabel
import com.longzhousz.ami.core.queueTimeLabel
import org.json.JSONObject

/** Exact, single-purpose requests that can go straight through the registered native tools. */
internal sealed interface PlaybackShortcut {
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
internal fun PlaybackShortcut.isPlaybackQuery(): Boolean =
    when (this) {
        is PlaybackShortcut.Current, is PlaybackShortcut.Queue, is PlaybackShortcut.Page, PlaybackShortcut.Help -> true
        is PlaybackShortcut.Favorite -> liked == null
        is PlaybackShortcut.Lyric -> occurrence == null
        is PlaybackShortcut.Control, is PlaybackShortcut.Line, is PlaybackShortcut.Select, is PlaybackShortcut.Pick, PlaybackShortcut.UndoQueue -> false
    }

internal sealed interface PlaybackPage {
    val query: String
    val previousOffset: Int?
    val nextOffset: Int?

    fun offsetFor(page: PlaybackShortcut.Page): Int? = if (page.forward) nextOffset else previousOffset
}

internal data class DisplayedQueue(
    val batchId: String,
    val tracks: List<QueueReplyTrack>,
    override val query: String = "",
    override val previousOffset: Int? = null,
    override val nextOffset: Int? = null,
) : PlaybackPage

internal data class QueueReplyTrack(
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

internal data class DisplayedLyricTimes(
    override val query: String,
    val positions: List<Long>,
    val playbackRevision: Long,
    val lyricRevision: String?,
    val offset: Int,
    override val previousOffset: Int?,
    override val nextOffset: Int?,
) : PlaybackPage {
    fun isCurrent(origin: ExperienceChatContext) = playbackRevision == origin.playbackRevision && lyricRevision == origin.lyricRevision

    fun shows(number: Int) = number - 1 - offset in positions.indices

    fun label(index: Int) = (offset + index + 1).toString() + ". " + durationLabel(positions[index])
}

/** A recycled row or an old song must not turn a tap into a new request to a model. */
internal fun ExperienceChatMessage.allowsPlaybackReply(
    command: PlaybackShortcut?,
    origin: ExperienceChatContext,
): Boolean {
    if (accountSession != origin.accountSession) return false
    return when (command) {
        is PlaybackShortcut.Select -> {
            command.action == "jump" && displayedQueue?.tracks?.any { it.number == command.number } == true
        }

        is PlaybackShortcut.Page -> {
            val page = playbackPage ?: return false
            command.lyrics == (page is DisplayedLyricTimes) && page.offsetFor(command) != null &&
                (page !is DisplayedLyricTimes || page.isCurrent(origin))
        }

        is PlaybackShortcut.Lyric -> {
            val times = displayedLyrics ?: return false
            times.isCurrent(origin) && command.query == times.query && command.occurrence != null && times.shows(command.occurrence)
        }

        else -> {
            false
        }
    }
}

private val prefix = Regex("""^(?:请帮我|帮我|请|麻烦|please\s+)\s*""")
private val queueFilter = Regex("""^(?:在|从)?(?:当前)?(?:播放)?队列(?:里|中)?\s*(?:搜索|搜一下|查找|找一下|找|搜)\s*(.+)$""")
private const val QUEUE_NAME = """(?:当前)?(?:播放)?队列(?:里|中)?"""
private const val ORDINAL = """第\s*([0-9]{1,7}|[一二两三四五六七八九十]{1,3})\s*"""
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
private val seekTime = Regex("""^(?:跳到|定位到|快进到|seek to)\s*([0-9]{1,5})[:：]([0-5][0-9])$""")
private val seekBy = Regex("""^(快进|前进|快退|后退|回退|倒退)\s*([0-9]{1,5}|[一二两三四五六七八九十]{1,3}|半)\s*(秒钟?|分钟?)$""")
private val lyricLookup = Regex("""^(?:在)?(?:当前|本曲)?歌词(?:里|中)?\s*(?:搜索|查找|找一下|找|搜)\s*(.+)$""")
private val lyricJump = Regex("""^(?:跳到|定位到)\s*(?:第\s*([0-9]{1,7}|[一二两三四五六七八九十]{1,3})\s*(?:处|次)(?:出现的)?)?\s*(?:歌词|唱到|唱)\s*(.+?)(?:的地方|那句)?$""")
private val queueQualifiers = listOf("，", "。", "然后", "接着", "并播放", "并且", "先别", "不要")
private val searchQuotes = mapOf('「' to '」', '“' to '”', '《' to '》', '"' to '"')

internal fun parsePlaybackShortcut(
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
    val (direction, amount, unit) = seekBy.matchEntire(text)?.destructured ?: return null
    val scale = if (unit.startsWith('分')) 60_000L else 1000L
    val distance = if (amount == "半") scale / 2 else (positiveNumber(amount) ?: return null) * scale
    val offset = if (direction == "快进" || direction == "前进") distance else -distance
    return PlaybackShortcut.Control("seek_relative", offsetMs = offset)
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

private fun positiveNumber(text: String): Int? = (text.toIntOrNull() ?: chineseTrackNumber(text.replace('两', '二')))?.takeIf { it > 0 }

internal fun ExperienceChatContext.playbackTool(action: String): ExperienceChatTool? =
    tools.values.firstOrNull { tool ->
        val native = tool.nativeCapability
        native?.providerId == "playback" && native.key.modelTool?.name == action
    }

internal fun ExperienceChatContext.supportsPlayback(command: PlaybackShortcut): Boolean {
    if (selectedInstanceId != null) return false
    return when (command) {
        is PlaybackShortcut.Favorite -> playbackTool(command.tool)?.mutation == (command.liked != null) && playbackTool("playback_status")?.mutation == false
        is PlaybackShortcut.Control -> playbackTool("playback_control")?.mutation == true
        is PlaybackShortcut.Line -> tools["playback_action"]?.mutation == true
        is PlaybackShortcut.Lyric -> if (command.occurrence == null) playbackTool("lyric_positions")?.mutation == false else playbackTool("playback_control")?.mutation == true
        is PlaybackShortcut.Page -> playbackTool(if (command.lyrics) "lyric_positions" else "playback_status")?.mutation == false
        is PlaybackShortcut.Pick -> playbackTool(command.tool)?.mutation == true
        PlaybackShortcut.UndoQueue, is PlaybackShortcut.Select -> playbackTool("queue_control")?.mutation == true && playbackTool("playback_status")?.mutation == false
        else -> playbackTool("playback_status")?.mutation == false
    }
}

/** Build the visible reference only from numbered rows actually readable in this native page. */
internal fun JSONObject.displayedQueue(query: String = ""): DisplayedQueue? {
    val id = opt("queueBatchId") as? String ?: return null
    val tracks = optJSONArray("tracks") ?: return null
    val current = optInt("currentNumber")
    val entries =
        (0 until tracks.length()).mapNotNull { index ->
            val row = tracks.getJSONObject(index)
            val number = row.optInt("number")
            if (number <= 0 || !row.optBoolean("available")) return@mapNotNull null
            val fields = row.labelFields()
            QueueReplyTrack(number, fields.firstOrNull().orEmpty(), number == current, fields.drop(1).joinToString(" · "))
        }
    return DisplayedQueue(
        id,
        entries,
        query,
        previousOffset = previousPageOffset(),
        nextOffset = nextPageOffset(),
    )
}

internal fun ExperienceChatReceipt.playbackPreview(
    current: PlaybackShortcut.Current? = null,
    page: DisplayedQueue? = null,
): ExperienceChatReceipt {
    if (code != "native_result") return this
    if (!body.optBoolean("connected")) return copy(code = "playback_unavailable")
    if (body.optInt("count") == 0) return copy(code = if (body.optInt("hiddenCount") > 0) "queue_all_hidden" else "queue_empty")
    if (current != null) return currentPreview(current)
    val tracks = body.optJSONArray("tracks") ?: return copy(code = "queue_no_matches")
    if (tracks.length() == 0) return copy(code = "queue_no_matches")
    if (page == null) return copy(code = "unavailable_object")
    if (page.tracks.isEmpty()) return copy(code = "queue_page_unavailable")
    return copy(code = if (body.optBoolean("more")) "queue_first_page" else "queue_list", detail = page.tracks.joinToString("\n") { it.displayText() })
}

private fun ExperienceChatReceipt.currentPreview(current: PlaybackShortcut.Current): ExperienceChatReceipt {
    if (current == PlaybackShortcut.Current.QueueTime) return queueTimePreview()
    val row = body.optJSONObject("currentTrack") ?: return copy(code = "unavailable_object")
    if (current == PlaybackShortcut.Current.Quality) return qualityPreview(row)
    val elapsed = durationLabel(body.optLong("positionMs"))
    val total =
        body
            .optLong("durationMs")
            .takeIf { it > 0 }
            ?.let { " / " + durationLabel(it) }
            .orEmpty()
    val status =
        when {
            body.optBoolean("buffering") -> "queue_buffering"
            body.optBoolean("playing") -> "queue_current_track"
            else -> "queue_paused_track"
        }
    return copy(code = status, detail = row.labelFields().joinToString(" · ") + "\n" + elapsed + total)
}

private fun ExperienceChatReceipt.queueTimePreview(): ExperienceChatReceipt {
    if (body.optBoolean("privateFm")) return copy(code = "queue_time_radio")
    val total = body.optLong("totalMs")
    if (total <= 0L) return copy(code = "queue_time_incomplete")
    val label = queueTimeLabel(total)
    val remaining = body.optLong("remainingMs", -1L)
    if (body.optInt("hiddenCount") > 0) return copy(code = "queue_time_visible", detail = label)
    val note =
        when (body.optString("mode")) {
            "one" -> "单曲循环中"
            "shuffle" -> "随机播放中"
            "loop" -> if (remaining in 0L..total) "距队尾约 " + queueTimeLabel(remaining) else ""
            else -> ""
        }
    return copy(code = "queue_time", detail = if (note.isEmpty()) label else "$label\n$note")
}

private fun ExperienceChatReceipt.qualityPreview(row: JSONObject): ExperienceChatReceipt {
    val quality = row.optString("sourceQuality")
    val code =
        when {
            quality.isEmpty() && body.optBoolean("buffering") && row.optString("source") == "netease" -> "quality_loading"
            quality.isEmpty() -> "quality_unknown"
            row.optString("source") == "local" -> "quality_local"
            row.optBoolean("cached") -> "quality_cached"
            else -> "quality_online"
        }
    return copy(code = code, detail = quality)
}

private fun JSONObject.labelFields() = listOf("title", "artist", "album").map { optString(it).trim() }.filter(String::isNotEmpty)

private fun JSONObject.previousPageOffset() = optInt("previousOffset", -1).takeIf { it >= 0 }

private fun JSONObject.nextPageOffset() = optInt("nextOffset").takeIf { it > 0 && optBoolean("more") }

internal fun ExperienceChatReceipt.lyricTimes(
    origin: ExperienceChatContext,
    query: String,
    offset: Int,
): DisplayedLyricTimes? {
    if (code != "native_result") return null
    val times = body.optJSONArray("positionsMs")?.takeIf { it.length() > 0 } ?: return null
    return DisplayedLyricTimes(
        query,
        List(times.length()) { times.getLong(it) },
        origin.playbackRevision,
        origin.lyricRevision,
        offset,
        body.previousPageOffset(),
        body.nextPageOffset(),
    )
}

internal fun ExperienceChatReceipt.lyricPreview(page: DisplayedLyricTimes?): ExperienceChatReceipt {
    if (code != "native_result") return this
    if (page == null) return copy(code = "lyric_no_matches")
    val times = page.positions.indices.joinToString("\n", transform = page::label)
    return copy(code = if (page.offset == 0 && page.nextOffset != null) "lyric_first_page" else "lyric_positions", detail = times)
}

/** A submitted seek names the requested target without claiming the player has reached it. */
internal fun ExperienceChatReceipt.playbackFeedback(): ExperienceChatReceipt {
    val action = body.optString("action")
    return when {
        (code == "line_replayed" || code == "line_positioned") && body.has("positionMs") -> copy(detail = durationLabel(body.getLong("positionMs")))
        code == "native_result" && body.opt("liked") is Boolean -> copy(code = if (body.getBoolean("liked")) "favorite_on" else "favorite_off")
        code == "native_result" && action == "play_next" && body.optBoolean("alreadyNext") -> copy(code = "queue_already_next")
        code != "native_submitted" -> this
        action == "play_next" -> copy(code = "queue_next_submitted")
        action == "remove" -> copy(code = "queue_remove_submitted")
        action == "undo" -> copy(code = "queue_undo_submitted")
        (action == "seek" || action == "seek_relative" || action == "seek_lyric") && body.has("positionMs") -> copy(code = "seek_submitted", detail = durationLabel(body.getLong("positionMs")))
        else -> this
    }
}
