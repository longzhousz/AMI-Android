package com.longzhousz.ami

import com.longzhousz.ami.core.MusicQuery
import com.longzhousz.ami.core.MusicTitleQuery

private val chineseTrackRequest =
    Regex(
        """^(?:(?:请|麻烦|可以|帮我|那就|那|就)\s*){0,3}(?:给我\s*)?(?:播放|放|播|我想听|听)\s*(?:一下\s*)?""" +
            """(?:(?:刚才|刚刚|上次|最新|最早|前面)\s*)?(?:(?:这|那|上一)?(?:一)?批(?:结果)?(?:里|中)?(?:的)?|结果|的)?\s*""" +
            """第\s*([0-9]{1,4}|[一二两三四五六七八九十]{1,3})\s*(?:首|项|个|条)(?:[，,]?\s*只播一次)?[。.!！?？\s吧吗]*$""",
    )
private val chineseTrackSelection = Regex("""^第\s*([0-9]{1,4}|[一二两三四五六七八九十]{1,3})\s*(?:首|项|个|条)[。.!！\s]*$""")
private val englishTrackRequest =
    Regex(
        """^(?:please\s+)?play\s+(?:the\s+)?([0-9]{1,4}|first|second|third|fourth|fifth|sixth|seventh|eighth|ninth|tenth)""" +
            """(?:st|nd|rd|th)?\s+(?:one|track|song|result)(?:\s+from\s+(?:the\s+)?(?:last|previous)\s+(?:search|results))?[.!?\s]*$""",
        RegexOption.IGNORE_CASE,
    )
private val englishTrackOrdinals = listOf("first", "second", "third", "fourth", "fifth", "sixth", "seventh", "eighth", "ninth", "tenth")
private const val CHINESE_DIGITS = "零一二三四五六七八九"
private val readOnlyPhrases = listOf("先看看", "先给我看", "先让我看", "先列出", "仅展示", "只展示", "只看看", "先别放", "不要播放", "不播放", "别播放")

private val searchOnlyRequest = Regex("""^(?:(?:请|帮我|请帮我)\s*)?(?:搜索|查找|找一下|找歌|找专辑|搜一下|只查|只搜|search\b|find\b|look up\b)""", RegexOption.IGNORE_CASE)
private val queueLookup = Regex("""^(?:(?:请|帮我|请帮我)\s*)?(?:在|从)?(?:当前)?(?:播放)?队列(?:里|中)?\s*(?:搜索|搜|查|找|看看|有|还|包含|哪)""")
private val lyricLookupRequest = Regex("""^(?:(?:请|帮我|请帮我)\s*)?在?(?:本曲|当前)?歌词(?:里|中)?\s*(?:搜|查|找)""")

internal fun explicitOnlineTrackNumber(input: String): Int? {
    if (input.length > 128) return null
    (chineseTrackRequest.matchEntire(input) ?: chineseTrackSelection.matchEntire(input))?.groupValues?.get(1)?.let { number ->
        return number.toIntOrNull() ?: chineseTrackNumber(number.replace('两', '二'))
    }
    val ordinal =
        englishTrackRequest
            .matchEntire(input)
            ?.groupValues
            ?.get(1)
            ?.lowercase() ?: return null
    return ordinal.toIntOrNull() ?: (englishTrackOrdinals.indexOf(ordinal) + 1).takeIf { it > 0 }
}

internal fun chineseTrackNumber(number: String): Int? {
    val parts = number.split('十', limit = 2)
    if (parts.size == 1) return trackDigit(number)
    val tens = if (parts[0].isEmpty()) 1 else trackDigit(parts[0]) ?: return null
    val units = if (parts[1].isEmpty()) 0 else trackDigit(parts[1]) ?: return null
    return tens * 10 + units
}

private fun trackDigit(text: String): Int? = text.singleOrNull()?.let { CHINESE_DIGITS.indexOf(it).takeIf { digit -> digit >= 0 } }

internal fun requestsReadOnlyPreview(input: String): Boolean =
    readOnlyPhrases.any(input::contains) || searchOnlyRequest.containsMatchIn(input) ||
        ("队列" in input && queueLookup.containsMatchIn(input)) ||
        ("歌词" in input && lyricLookupRequest.containsMatchIn(input))

internal data class NamedTrackRequest(
    val title: String,
    val artist: String?,
    val source: String?,
    val splitUnquoted: Boolean = false,
) {
    val target = MusicTitleQuery(title, artist, splitUnquoted)
    val query get() = target.query

    fun arguments() =
        org.json
            .JSONObject()
            .put("query", query)
            .put("limit", 10)
            .also { args -> source?.let { args.put("source", it) } }

    fun reliableNumber(results: ExperienceTrackResults): Int? {
        if (results.incomplete) return null
        val matches =
            results.tracks.withIndex().filter { (_, row) ->
                row.kind == "track" && (source == null || row.source == source) && target.matches(row.title, row.artist)
            }
        return matches
            .singleOrNull()
            ?.takeIf { target.matches(it.value.title, it.value.artist, exact = true) }
            ?.index
            ?.plus(1)
    }
}

private val namedPlay = Regex("""^(?:(?:请|帮我|麻烦|请帮我)\s*)?(?:(?:在|用|从)\s*(本地曲库|本地|网易云音乐|网易云|QQ音乐|QQ 音乐)\s*)?(?:播放|我想听|放一首|来一首)\s*(.+?)[。！!]*$""", RegexOption.IGNORE_CASE)
private val quotedName = Regex("""^(?:(.{1,48}?)\s*的\s*)?《([^《》]{1,96})》$""")
private val englishNamedPlay = Regex("""^(?:please\s+)?play\s+(.+?)(?:\s+by\s+(.+?))?[.!]*$""", RegexOption.IGNORE_CASE)
private val queueReference = Regex("""^(?:当前)?(?:播放)?队列(?:里|中|的|第|$)|^(?:(?:the|my) )?queue\b|\b(?:in|from) (?:the |my )?queue\b""", RegexOption.IGNORE_CASE)
private val chinesePlaybackReference =
    Regex(
        """(?:(?:刚才|刚刚|现在|当前)(?:播放|选中)?的?)?(?:[上下这那]一?(?:首(?:歌曲?)?|曲|个|条)|第\s*[0-9零一二两三四五六七八九十百千]+\s*(?:首|项|个|条)(?:歌曲?)?|歌曲?|音乐|曲目)(?:吧|一下)?""" +
            """|(?:刚才|刚刚|现在|当前)的?|(?:我的|本地)?收藏(?:的)?(?:歌曲?|音乐|歌单)?""",
    )
private val englishPlaybackReference =
    Regex(
        """(?:(?:the\s+)?(?:next|previous|current|selected)|this|that)(?:\s+(?:one|track|song|result))?|it|the\s+(?:${englishTrackOrdinals.joinToString("|")}|[0-9]+(?:st|nd|rd|th)?)""",
        RegexOption.IGNORE_CASE,
    )
private val playbackQualifier = Regex("""[，。；;\n]|然后|接着|不要|先别|而不是|\b(?:do not|don't|without playing|show me first)\b""", RegexOption.IGNORE_CASE)

private fun reservedPlaybackTarget(target: String): Boolean {
    val literal = target.trimEnd('。', '.', '!', '！', '?', '？')
    return target.any { it in "《》" } || playbackQualifier.containsMatchIn(target) || chinesePlaybackReference.matches(literal) || englishPlaybackReference.matches(literal)
}

internal fun explicitNamedTrackRequest(input: String): NamedTrackRequest? {
    if (input.length !in 3..128) return null
    val chinese = namedPlay.matchEntire(input)
    val english = if (chinese == null) englishNamedPlay.matchEntire(input) ?: return null else null
    if (requestsReadOnlyPreview(input) || explicitOnlineTrackNumber(input) != null) return null
    val target = (chinese?.groupValues?.get(2) ?: english!!.groupValues[1]).trim()
    if (queueReference.containsMatchIn(target)) return null
    val quoted = quotedName.matchEntire(target)
    if (quoted == null && reservedPlaybackTarget(target)) return null
    val artist = (quoted?.groupValues?.get(1) ?: english?.groupValues?.get(2)).orEmpty().trim().ifBlank { null }
    val title = (quoted?.groupValues?.get(2) ?: target).trim()
    val source =
        when (chinese?.groupValues?.get(1)?.lowercase()) {
            "本地", "本地曲库" -> "local"
            "网易云", "网易云音乐" -> "netease"
            "qq音乐", "qq 音乐" -> com.longzhousz.ami.data.QQ_MUSIC_SKILLS_SOURCE
            else -> null
        }
    return NamedTrackRequest(title, artist, source, splitUnquoted = chinese != null && quoted == null && '的' in title).takeIf { it.query.length in 1..100 && MusicQuery.normalize(title).isNotEmpty() }
}
