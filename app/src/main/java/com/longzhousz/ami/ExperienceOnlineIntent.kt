package com.longzhousz.ami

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

private fun chineseTrackNumber(number: String): Int? {
    val parts = number.split('十', limit = 2)
    if (parts.size == 1) return trackDigit(number)
    val tens = if (parts[0].isEmpty()) 1 else trackDigit(parts[0]) ?: return null
    val units = if (parts[1].isEmpty()) 0 else trackDigit(parts[1]) ?: return null
    return tens * 10 + units
}

private fun trackDigit(text: String): Int? = text.singleOrNull()?.let { CHINESE_DIGITS.indexOf(it).takeIf { digit -> digit >= 0 } }

internal fun requestsReadOnlyPreview(input: String): Boolean = readOnlyPhrases.any(input::contains)
