package com.longzhousz.ami.core

data class LyricWord(
    val start: Long,
    val end: Long,
    val from: Int,
    val until: Int,
)

data class LyricLine(
    val time: Long?,
    val text: String,
    val words: List<LyricWord> = emptyList(),
)

private val timeField = Regex(""""t"\s*:""")
private val contentField = Regex(""""c"\s*:""")

internal fun isStructuredLine(raw: String) = raw.startsWith('{') && timeField.containsMatchIn(raw) && contentField.containsMatchIn(raw)

internal expect fun parseStructuredLine(raw: String): LyricLine?

fun parseLrc(text: String): List<LyricLine> = Lyrics.parse(text)

object Lyrics {
    private val timestamp = Regex("\\[(\\d+):(\\d{1,2})(?:[.:](\\d{1,3}))?]")
    private val header = Regex("^\\[(ar|ti|al|by|re|ve|length|offset):.*]$", RegexOption.IGNORE_CASE)

    fun parse(raw: String): List<LyricLine> {
        val offset =
            Regex("\\[offset:([+-]?\\d+)]", RegexOption.IGNORE_CASE)
                .find(raw)
                ?.groupValues
                ?.get(1)
                ?.toLongOrNull() ?: 0
        return raw
            .removePrefix("\uFEFF")
            .lineSequence()
            .flatMap { line ->
                val trimmed = line.trim()
                if (isStructuredLine(trimmed)) {
                    val row = parseStructuredLine(trimmed)
                    return@flatMap if (row == null || row.text.isBlank()) emptySequence() else sequenceOf(row.copy(text = row.text.trim()))
                }
                val matches = timestamp.findAll(trimmed).toList()
                val text = timestamp.replace(trimmed, "").trim()
                when {
                    header.matches(trimmed) || text.isBlank() -> {
                        emptySequence()
                    }

                    matches.isEmpty() -> {
                        sequenceOf(LyricLine(null, text))
                    }

                    else -> {
                        matches
                            .mapNotNull { match ->
                                val (min, sec, fraction) = match.destructured
                                val millis = fraction.padEnd(3, '0').take(3).toLongOrNull() ?: 0
                                val minutes = min.toLongOrNull() ?: return@mapNotNull null
                                val seconds = sec.toLongOrNull() ?: return@mapNotNull null
                                val remainder = seconds * 1000 + millis
                                if (minutes > (Long.MAX_VALUE - remainder) / 60_000) return@mapNotNull null
                                val time = minutes * 60_000 + remainder
                                if (offset > Long.MAX_VALUE - time) return@mapNotNull null
                                LyricLine((time + offset).coerceAtLeast(0), text)
                            }.ifEmpty { listOf(LyricLine(null, text)) }
                            .asSequence()
                    }
                }
            }.sortedBy { it.time ?: Long.MAX_VALUE }
            .toList()
    }

    /** Parser output is time-sorted, with untimed lines last. Called from the frame clock. */
    fun active(
        lines: List<LyricLine>,
        position: Long,
    ): Int {
        var low = 0
        var high = lines.lastIndex
        var active = -1
        while (low <= high) {
            val middle = (low + high).ushr(1)
            val time = lines[middle].time
            if (time != null && time <= position) {
                active = middle
                low = middle + 1
            } else {
                high = middle - 1
            }
        }
        return active
    }
}
