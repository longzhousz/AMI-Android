package com.longzhousz.ami

import com.longzhousz.ami.core.durationLabel
import com.longzhousz.ami.core.queueTimeLabel
import org.json.JSONObject

internal fun DisplayedLyricTimes.isCurrent(origin: ExperienceChatContext) = playbackRevision == origin.playbackRevision && lyricRevision == origin.lyricRevision

/** A recycled row or an old song must not turn a tap into a new request to a model. */
internal fun ExperienceChatMessage.allowsPlaybackReply(
    command: PlaybackShortcut?,
    origin: ExperienceChatContext,
    searchNumber: Int? = null,
): Boolean {
    if (accountSession != origin.accountSession) return false
    if (searchNumber != null) return searchResults?.allowsPlayback(origin.searchBatchId, searchNumber) == true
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
            times.isCurrent(origin) && command.query == times.query && command.occurrence?.let(times::shows) == true
        }

        else -> {
            false
        }
    }
}

private fun ExperienceTrackResults.allowsPlayback(
    batch: String?,
    number: Int,
): Boolean {
    val row = tracks.getOrNull(number - 1) ?: return false
    return id == batch && row.kind == "track" && row.available && !row.canOpenInProvider
}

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
