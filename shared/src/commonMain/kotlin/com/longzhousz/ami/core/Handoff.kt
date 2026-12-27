package com.longzhousz.ami.core

import com.longzhousz.ami.playback.PlaybackState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.math.abs

internal expect fun handoffDigest(text: String): Long

/** Temporary UI input. Its string representation never includes the user's code. */
class HandoffRequest(
    val code: String = "",
)

enum class HandoffAction { Start, Select, Append, Replace }

sealed interface HandoffMatch {
    data object Invalid : HandoffMatch

    data object Missing : HandoffMatch

    data object Ambiguous : HandoffMatch
}

/** Only built from the receiver's own local collection. Never a serialized Song or URI. */
class HandoffPlan internal constructor(
    val song: Song,
    val positionMs: Long,
    val action: HandoffAction,
    val index: Int,
    private val expected: PlaybackState,
) : HandoffMatch {
    fun current(
        state: PlaybackState,
        local: Song?,
    ): Boolean =
        state.connected && expected.connected && state.queueRevision == expected.queueRevision &&
            state.id == expected.id && state.currentIndex == expected.currentIndex && state.queue == expected.queue &&
            local?.id == song.id && local.uri == song.uri && local.start == song.start &&
            local.end == song.end && local.duration == song.duration && local.title == song.title &&
            local.artist == song.artist && local.lyricsVersion == song.lyricsVersion
}

// AMI1 encodes a 60-bit title/artist tag, 20-bit duration (s), 25-bit position (100 ms)
// and 15-bit typing check. This is a local lookup hint, never an authorization token.
object Handoff {
    const val MAX_INPUT = 64
    private const val MAX_MS = 604_800_000L
    private const val PREFIX = "AMI1"
    private const val DIGITS = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"
    private val spaces = Regex("\\s+")

    private fun text(raw: String) = normalizeNfkc(raw).trim().lowercase().replace(spaces, " ")

    private fun tag(song: Song): Long {
        val title = text(song.title)
        return handoffDigest("${title.length}:${title}${text(song.artist)}")
    }

    private fun seconds(duration: Long) = ((duration + 500) / 1000).coerceAtLeast(1)

    private fun digits(
        value: Long,
        count: Int,
    ): String =
        buildString {
            for (i in count - 1 downTo 0) append(DIGITS[((value ushr (i * 5)) and 31).toInt()])
        }

    private fun number(value: String) = value.fold(0L) { total, c -> total * 32 + DIGITS.indexOf(c) }

    private fun checkDigits(body: String) = digits(handoffDigest(PREFIX + body), 3)

    private val pastedCode = Regex("""AMI1(?:[-\s]*[A-Z0-9]){24}""", RegexOption.IGNORE_CASE)

    fun request(input: String): HandoffRequest? {
        // Recognize pasted codes before the assistant adds a message or contacts a model.
        pastedCode.find(input)?.let { return HandoffRequest(it.value.take(MAX_INPUT + 1)) }
        if (input.contains("AMI1-", ignoreCase = true)) return HandoffRequest(input.take(MAX_INPUT + 1))
        return when (input.trim().removePrefix("请").trim()) {
            "接力播放", "打开接力播放", "播放接力", "打开播放接力", "跨设备接力" -> HandoffRequest()
            else -> null
        }
    }

    fun canSend(song: Song): Boolean =
        song.title.isNotBlank() && song.duration in 1..MAX_MS && !song.id.startsWith("netease:") &&
            !song.uri.startsWith("ami-cloud:") && !song.uri.startsWith("https:", true) && !song.uri.startsWith("http:", true)

    fun code(
        song: Song,
        positionMs: Long,
    ): String? {
        if (!canSend(song) || positionMs !in 0 until song.duration) return null
        val body = digits(tag(song), 12) + digits(seconds(song.duration), 4) + digits(positionMs / 100, 5)
        return PREFIX + "-" + (body + checkDigits(body)).chunked(4).joinToString("-")
    }

    private data class Ticket(
        val tag: Long,
        val seconds: Long,
        val position: Long,
    )

    private fun parse(input: String): Ticket? {
        if (input.length !in 28..MAX_INPUT || input.any { it.code > 127 }) return null
        val compact = input.filterNot { it == '-' || it.isWhitespace() }.uppercase()
        if (compact.length != 28 || !compact.startsWith(PREFIX)) return null
        val payload =
            compact
                .drop(PREFIX.length)
                .replace('I', '1')
                .replace('L', '1')
                .replace('O', '0')
        if (payload.any { it !in DIGITS } || checkDigits(payload.take(21)) != payload.takeLast(3)) return null
        val duration = number(payload.substring(12, 16))
        val position = number(payload.substring(16, 21)) * 100
        if (duration !in 1..MAX_MS / 1000 || position >= minOf(MAX_MS, duration * 1000 + 500)) return null
        return Ticket(number(payload.take(12)), duration, position)
    }

    suspend fun match(
        input: String,
        local: List<Song>,
        state: PlaybackState,
    ): HandoffMatch =
        withContext(Dispatchers.Default) {
            val ticket = parse(input) ?: return@withContext HandoffMatch.Invalid
            var found: Song? = null
            for ((index, song) in local.withIndex()) {
                if (index % 128 == 0) ensureActive()
                if (!canSend(song) || abs(seconds(song.duration) - ticket.seconds) > 2) continue
                if (tag(song) != ticket.tag) continue
                if (found != null && found.id != song.id) return@withContext HandoffMatch.Ambiguous
                found = song
            }
            val song = found ?: return@withContext HandoffMatch.Missing
            val position = ticket.position.coerceAtMost(song.duration - 1)
            val index = state.currentIndex?.takeIf { state.queue.getOrNull(it) == song.id } ?: state.queue.indexOf(song.id)
            when {
                state.queue.isEmpty() -> HandoffPlan(song, position, HandoffAction.Start, 0, state)
                state.queue.any { it.startsWith("netease:") } -> HandoffPlan(song, position, HandoffAction.Replace, 0, state)
                index >= 0 -> HandoffPlan(song, position, HandoffAction.Select, index, state)
                else -> HandoffPlan(song, position, HandoffAction.Append, state.queue.size, state)
            }
        }
}
