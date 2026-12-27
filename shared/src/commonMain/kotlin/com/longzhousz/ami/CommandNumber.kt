package com.longzhousz.ami

/** Match just the numeric field of an anchored command. Do not rewrite digits in titles or lyrics. */
const val COMMAND_NUMBER = """(?:[0-9０-９]{1,7}|[零〇一二两三四五六七八九十百千万]{1,13})"""

private const val DIGITS = "零一二三四五六七八九"
private val chinesePlace = Regex("""(零?)([一二三四五六七八九])([十百千]?)""")

/** Same seven-digit limit for Arabic digits, full-width digits and spoken Chinese. */
fun commandNumber(input: String): Int? {
    if (input.length !in 1..13) return null
    if (input.all { it in '0'..'9' || it in '０'..'９' }) return input.takeIf { it.length <= 7 }?.toIntOrNull()
    val text = input.replace('〇', '零').replace('两', '二')
    if (text == "零") return 0
    val parts = text.split('万', limit = 2)
    val first = chineseGroup(parts.first()) ?: return null
    if (parts.size == 1) return first
    if (first > 999) return null
    val rest = parts.last()
    val units = if (rest.isEmpty()) 0 else chineseGroup(rest, afterWan = true) ?: return null
    return first * 10_000 + units
}

// A skipped place must be explicit. 一百零二 and 一百二十 are unambiguous, 一百二 is not.
private fun chineseGroup(
    digits: String,
    afterWan: Boolean = false,
): Int? {
    val text = if (!afterWan && digits.startsWith('十')) "一$digits" else digits
    var previous = if (afterWan) 10_000 else 0
    var offset = 0
    var total = 0
    while (offset < text.length) {
        val match = chinesePlace.matchAt(text, offset) ?: return null
        val (zero, digit, unit) = match.destructured
        val place =
            when (unit) {
                "千" -> 1000
                "百" -> 100
                "十" -> 10
                else -> 1
            }
        if (previous != 0 && previous <= place) return null
        if (zero.isNotEmpty() != (previous > 10 * place)) return null
        total += DIGITS.indexOf(digit) * place
        previous = place
        offset = match.range.last + 1
    }
    return total.takeIf { it > 0 }
}
