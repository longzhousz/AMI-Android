package com.longzhousz.ami

import com.longzhousz.ami.core.MusicQuery
import com.longzhousz.ami.core.MusicTitleQuery

/** These identify sources, not permissions. Each client resolves availability for the current user. */
object MusicSource {
    const val LOCAL = "local"
    const val NETEASE = "netease"
    const val QQ_MUSIC = "qqmusic"
}

private const val REQUEST_PREFIX = """(?:(?:请你?|麻烦你?)\s*)?(?:帮我\s*)?"""
private const val SOURCE = """本地(?:曲库|音乐库|音乐)?|网易云(?:音乐)?|QQ\s?音乐"""
private const val ENGLISH_SOURCE = """local(?: (?:music )?library| music)?|netease(?: cloud music)?|qq music"""
private const val WHERE = """(?:(?:在|用|从|去)?\s*($SOURCE)(?:里|中|上)?\s*)?"""

private fun sourceId(name: String?): String? =
    when {
        name.isNullOrBlank() -> null
        name.startsWith("本地") || name.startsWith("local", true) -> MusicSource.LOCAL
        name.startsWith("网易云") || name.startsWith("netease", true) -> MusicSource.NETEASE
        name.startsWith("qq", true) -> MusicSource.QQ_MUSIC
        else -> null
    }

private val chineseTrackRequest =
    Regex(
        """^(?:(?:请|麻烦|可以|帮我|那就|那|就)\s*){0,3}(?:给我\s*)?(?:播放|放|播|我想听|听)\s*(?:一下\s*)?""" +
            """(?:(?:刚才|刚刚|最新)\s*)?(?:(?:这|那)?一?批(?:结果)?|(?:搜索|查找)?结果)?(?:里|中)?的?\s*""" +
            """第\s*($COMMAND_NUMBER)\s*(?:首歌?|项|个|条)[。.!！\s吧]*$""",
    )
private val chineseTrackSelection = Regex("""^(?:就|选|就选)?\s*第\s*($COMMAND_NUMBER)\s*(?:首歌?|项|个|条)[。.!！\s吧]*$""")
private val englishTrackOrdinals = listOf("first", "second", "third", "fourth", "fifth", "sixth", "seventh", "eighth", "ninth", "tenth")
private val englishTrackRequest =
    Regex(
        """^(?:please\s+)?play\s+(?:the\s+)?([0-9０-９]{1,4}|${englishTrackOrdinals.joinToString("|")})""" +
            """(?:st|nd|rd|th)?\s+(?:one|track|song|result)(?:\s+from\s+(?:the\s+)?last\s+(?:search|results))?[.!\s]*$""",
        RegexOption.IGNORE_CASE,
    )

/** Parse just the ordinal. The caller must still check the type and identity of the displayed list. */
fun explicitOnlineTrackNumber(input: String): Int? {
    if (input.length !in 3..128) return null
    val chinese = chineseTrackRequest.matchEntire(input) ?: chineseTrackSelection.matchEntire(input)
    if (chinese != null) return commandNumber(chinese.groupValues[1])?.takeIf { it > 0 }
    val ordinal =
        englishTrackRequest
            .matchEntire(input)
            ?.groupValues
            ?.get(1)
            ?.lowercase() ?: return null
    return (commandNumber(ordinal) ?: (englishTrackOrdinals.indexOf(ordinal) + 1)).takeIf { it > 0 }
}

/** A bare number is meaningful only immediately below the list that offered it. */
fun displayedTrackNumber(input: String): Int? = explicitOnlineTrackNumber(input) ?: commandNumber(input)?.takeIf { it > 0 }

private val searchStart = Regex("""^$REQUEST_PREFIX(?:只|仅)?$WHERE(?:只)?(搜索|搜一下|搜一搜|搜专辑|搜歌(?![单词手曲])|搜|查找|找一下|找一找|找歌(?![单词手曲])|找专辑|找|查)""", RegexOption.IGNORE_CASE)
private val englishSearchStart = Regex("""^(?:please\s+)?(?:search|find|look up)\s+(?:(?:only\s+)?(?:my\s+)?($ENGLISH_SOURCE)\s+)?(?:for\s+)?""", RegexOption.IGNORE_CASE)
private val queueLookup = Regex("""^$REQUEST_PREFIX(?:在|从)?(?:当前)?(?:播放)?队列(?:里|中)?\s*(?:搜索|搜|查|找|看看|有|还|包含|哪)""")
private val lyricLookupRequest = Regex("""^${REQUEST_PREFIX}在?(?:本曲|当前)?歌词(?:里|中)?\s*(?:搜|查|找)""")
private val readOnlyPhrases =
    Regex(
        """先(?:看看|给我看|让我看|列出)|(?:仅|只)(?:展示|看看|列出|预览|查询)|(?:别|不要|不用|不许|不)(?:自动|直接|马上|开始)?(?:放|播放?|切歌|动队列)""" +
            """|\b(?:(?:do not|don't)\s+play|without playing|show me first|preview only)\b""",
        RegexOption.IGNORE_CASE,
    )

fun requestsReadOnlyPreview(input: String): Boolean =
    readOnlyPhrases.containsMatchIn(input) || searchStart.containsMatchIn(input) || englishSearchStart.containsMatchIn(input) ||
        ("队列" in input && queueLookup.containsMatchIn(input)) ||
        ("歌词" in input && lyricLookupRequest.containsMatchIn(input))

data class MusicLookup(
    val query: String,
    val source: String? = null,
    val album: Boolean = false,
    val limit: Int = 5,
)

private val sourceAfterVerb = Regex("""^($SOURCE)(?:里|中|上)?的?\s*""", RegexOption.IGNORE_CASE)
private val trailingSource = Regex("""\s+(?:on|from|in)\s+(?:my\s+)?($ENGLISH_SOURCE)$""", RegexOption.IGNORE_CASE)
private val queryCount = Regex("""^($COMMAND_NUMBER)\s*(首|张)\s*""")
private val searchKind = Regex("""^(专辑|歌曲|单曲)(?=\s|[《「“":：])""")
private val previewSuffix = Regex("""[，,]\s*(?:只看(?:看)?|先(?:给我)?看看|先别(?:放|播|播放)|(?:不要|不用|不)播放)\s*$""")
private val bareSearchVerbs = setOf("找", "查")
private val nonLiteral =
    Regex(
        """[，。；;？?\n\r]|然后|接着|并且|并播放|再播放|并加入|不要|先别|而不是|适合|推荐|类似|歌单|歌词|歌手|队列|听歌记录|听歌统计|聆听|设置|页面|布局|按钮|指令|密钥|密码|账号|目录|文件夹|我的(?:音乐|收藏|本地|曲库|喜欢)|我喜欢的歌|这[一]?版|那[一]?版|第\s*[0-9０-９零〇一二两三四五六七八九十百千万]+\s*(?:首|项|个|条)""" +
            """|\b(?:and then|then play|and play|do not|don't|without playing|show me first|queue|playlist|lyrics|my (?:library|music|favorites|songs)|local library|settings|page|layout|button|api key|account|password|folder)\b""",
        RegexOption.IGNORE_CASE,
    )

// Search providers need music terms, never a path, link or pasted credential. Quoting must not bypass this check.
private val musicLinksOrControls = Regex("""[\u0000-\u001F\u202A-\u202E\u2066-\u2069]|[a-z]:[/\\]""", RegexOption.IGNORE_CASE)
private val devicePath =
    Regex(
        """(?:^|[^a-z])[a-z]:[/\\]|(?:file|content):/|\\\\|/(?:home|storage|sdcard|data|mnt|users|workspace|private|var|tmp|media|volumes)/|(?:^|[\s《「“"'(])(?:\.{1,2}|~)?/[^/\s]+/""",
        RegexOption.IGNORE_CASE,
    )

fun containsDevicePath(text: String): Boolean = devicePath.containsMatchIn(text)

private val credentialPattern =
    Regex(
        """(?:api[ _-]?key|authorization|music_u|password|token|cookie|密码|密钥)["']?\s*[:=：]|(?:bearer\s+|sk-)[a-z0-9_.-]{12,}""",
        RegexOption.IGNORE_CASE,
    )

fun containsCredential(text: String): Boolean = credentialPattern.containsMatchIn(text)

fun safeMusicText(input: String): Boolean = !musicLinksOrControls.containsMatchIn(input) && !containsDevicePath(input) && !containsCredential(input)

fun containsPrivateMusicTerms(input: String): Boolean =
    !safeMusicText(input) &&
        (searchStart.containsMatchIn(input) || englishSearchStart.containsMatchIn(input) || namedPlay.containsMatchIn(input) || englishNamedPlay.containsMatchIn(input))

private val quotes = mapOf('《' to '》', '「' to '」', '“' to '”', '"' to '"')
private val artistAndTitle = Regex("""^(.{1,48}?)\s*的\s*([《「“"].+)$""")

private fun unquote(text: String): String? {
    val closing = quotes[text.firstOrNull()] ?: return null
    if (text.length < 3 || text.last() != closing) return null
    return text.substring(1, text.lastIndex).trim().takeIf { it.isNotEmpty() && closing !in it && text.first() !in it }
}

private fun literalText(text: String): Boolean = text.isNotBlank() && text.none { it in quotes || it in quotes.values } && !nonLiteral.containsMatchIn(text)

private fun searchTerms(text: String): String? {
    unquote(text)?.let { return it }
    val split = artistAndTitle.matchEntire(text) ?: return text.takeIf(::literalText)
    val artist = split.groupValues[1].trim().takeIf(::literalText) ?: return null
    val title = unquote(split.groupValues[2]) ?: return null
    return "$artist $title"
}

private data class SearchTarget(
    val text: String,
    val source: String?,
)

private fun searchTarget(
    text: String,
    prefix: String?,
): SearchTarget? {
    val leading = sourceAfterVerb.find(text)
    val trailing = trailingSource.find(text)
    val source = sourceId(prefix)
    if (listOfNotNull(leading, trailing, source).size > 1) return null
    val qualifier = leading ?: trailing ?: return SearchTarget(text, source)
    return SearchTarget(text.removeRange(qualifier.range).trim(), sourceId(qualifier.groupValues[1]))
}

/** A short, literal music query. Leave constraints, multi-step instructions and other tools to the conversation. */
fun parseMusicLookup(input: String): MusicLookup? {
    if (input.length !in 2..160 || !safeMusicText(input)) return null
    val chinese = searchStart.find(input)
    val start = chinese ?: englishSearchStart.find(input) ?: return null
    val text =
        input
            .substring(start.value.length)
            .trim()
            .trimEnd('。', '！', '!')
            .replace(previewSuffix, "")
            .trim()
    val target = searchTarget(text, start.groupValues[1]) ?: return null
    return target.lookup(chinese?.groupValues?.get(2))
}

private fun SearchTarget.specificQuery(
    count: MatchResult?,
    kind: String?,
) = source != null || text.firstOrNull() in quotes || count != null || kind != null

private fun SearchTarget.lookup(verb: String?): MusicLookup? {
    val count = queryCount.find(text)
    val limit = if (count == null) 5 else commandNumber(count.groupValues[1])?.takeIf { it in 1..10 } ?: return null
    val remaining = text.removePrefix(count?.value.orEmpty())
    val kind = searchKind.find(remaining)?.value
    if (verb in bareSearchVerbs && !specificQuery(count, kind)) return null
    val query = searchTerms(remaining.removePrefix(kind.orEmpty()).trimStart(' ', '：', ':')) ?: return null
    if (query.length !in 1..100 || MusicQuery.normalize(query).isEmpty()) return null
    val album = verb == "找专辑" || verb == "搜专辑" || kind == "专辑" || count?.groupValues?.get(2) == "张"
    if ((album && count?.groupValues?.get(2) == "首") || (album && kind in setOf("歌曲", "单曲"))) return null
    return MusicLookup(query, source, album, limit)
}

data class NamedTrackRequest(
    val title: String,
    val artist: String?,
    val source: String?,
    val splitUnquoted: Boolean = false,
) {
    val target = MusicTitleQuery(title, artist, splitUnquoted)
    val query get() = target.query
}

private val namedPlay = Regex("""^$REQUEST_PREFIX(?:只|仅)?$WHERE(?:播放|我想听|放一首|来一首)\s*(.+?)[。！!]*$""", RegexOption.IGNORE_CASE)
private val englishNamedPlay = Regex("""^(?:please\s+)?play\s+(.+?)[.!]*$""", RegexOption.IGNORE_CASE)

/** Keep the user's source restriction even when a multi-step request needs a model.
 * Only a source qualifying the verb counts. A provider's name inside a title is literal.
 */
fun requestedSearchSource(input: String): String? {
    val search = searchStart.find(input) ?: englishSearchStart.find(input)
    val named = if (search == null) namedPlay.matchEntire(input) else null
    val english = if (search == null && named == null) englishNamedPlay.matchEntire(input) else null
    val after =
        when {
            search != null -> input.substring(search.value.length)
            named != null -> named.groupValues[2]
            english != null -> english.groupValues[1]
            else -> return null
        }
    val prefix = (search ?: named)?.groupValues?.get(1)
    sourceId(prefix)?.let { return it }
    val terms = after.trim().trimEnd('。', '!', '！', '?', '？', '.')
    val qualifier = sourceAfterVerb.find(terms) ?: trailingSource.find(terms) ?: return null
    return sourceId(qualifier.groupValues[1])
}

private val trackByArtist = Regex("""^("[^"]+"|“[^”]+”|.+?)\s+by\s+(.+)$""", RegexOption.IGNORE_CASE)
private val chinesePlaybackReference =
    Regex(
        """(?:(?:刚才|刚刚|现在|当前)(?:播放|选中)?的?)?(?:[上下这那]一?(?:首(?:歌曲?)?|曲|个|条)|歌曲?|音乐|曲目)(?:吧|一下)?""" +
            """|(?:刚才|刚刚|现在|当前)的?|(?:我的|本地)?收藏(?:的)?(?:歌曲?|音乐|歌单)?""",
    )
private val englishPlaybackReference =
    Regex(
        """(?:(?:the\s+)?(?:next|previous|current|selected)|this|that)(?:\s+(?:one|track|song|result))?|it|(?:the\s+)?(?:${englishTrackOrdinals.joinToString("|")}|[0-9]+(?:st|nd|rd|th)?)(?:\s+(?:one|track|song|result))?""",
        RegexOption.IGNORE_CASE,
    )

fun explicitNamedTrackRequest(input: String): NamedTrackRequest? {
    if (input.length !in 3..128 || !safeMusicText(input)) return null
    val chinese = namedPlay.matchEntire(input)
    val english = if (chinese == null) englishNamedPlay.matchEntire(input) ?: return null else null
    if (explicitOnlineTrackNumber(input) != null) return null
    val target = if (chinese != null) searchTarget(chinese.groupValues[2].trim(), chinese.groupValues[1]) else searchTarget(english!!.groupValues[1].trim(), null)
    return target?.namedTrack(chinese != null)
}

private fun literalTrack(text: String) =
    literalText(text) && !readOnlyPhrases.containsMatchIn(text) &&
        !chinesePlaybackReference.matches(text) && !englishPlaybackReference.matches(text)

private fun SearchTarget.namedTrack(chinese: Boolean): NamedTrackRequest? {
    // Only a complete, balanced title may contain instruction words such as "不要播放".
    val whole = unquote(text)
    val split =
        when {
            whole != null -> null
            chinese -> artistAndTitle.matchEntire(text)
            else -> trackByArtist.matchEntire(text)
        }
    val raw = split?.groupValues?.get(if (chinese) 2 else 1) ?: text
    val quoted = whole ?: unquote(raw)
    if (quoted == null && !literalTrack(raw)) return null
    val artist = split?.groupValues?.get(if (chinese) 1 else 2)?.trim()
    if (artist != null && (!literalText(artist) || readOnlyPhrases.containsMatchIn(artist))) return null
    val title = quoted ?: raw
    val named = NamedTrackRequest(title, artist, source, splitUnquoted = chinese && quoted == null && '的' in title)
    return named.takeIf { it.query.length in 1..100 && MusicQuery.normalize(title).isNotEmpty() }
}
