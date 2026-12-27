package com.longzhousz.ami.core

import java.text.Normalizer
import java.util.Locale
import kotlin.math.abs

/** Compile once per query. Local library documents are normalized once per immutable snapshot. */
internal class MusicQuery(
    input: String,
) {
    val text = normalize(input)
    private val tokens =
        buildList<String> {
            for (word in text.split(' ').filter(String::isNotEmpty)) {
                if (word.all(Char::isDigit) && isNotEmpty()) add(removeAt(lastIndex) + " " + word) else add(word)
            }
        }.distinct().map(::Token)

    fun matches(document: String): Boolean = tokens.isNotEmpty() && tokens.all { it.matches(document) }

    fun rank(
        title: String,
        artist: String,
    ): Int {
        val name = normalize(title)
        if (text == name) return 3
        if (text.length > name.length && (text.startsWith(name) || text.endsWith(name))) {
            val performer = normalize(artist)
            if (text == "$performer $name" || text == "$name $performer") return 3
        }
        return if (text.isNotEmpty() && name.contains(text)) 2 else 1
    }

    /** Keep only the requested prefix per rank, retaining the source order for ties. */
    fun <T> ranked(
        items: Sequence<T>,
        limit: Int,
        score: (T) -> Int,
    ): List<T> {
        val buckets = List(3) { mutableListOf<T>() }
        for (item in items) {
            val bucket = buckets[score(item) - 1]
            if (bucket.size < limit) bucket.add(item)
            if (buckets.last().size == limit) break
        }
        // Broad searches often put every match in one rank. Its prefix is already bounded and ordered.
        buckets.singleOrNull { it.isNotEmpty() }?.let { return it }
        return buckets
            .asReversed()
            .asSequence()
            .flatten()
            .take(limit)
            .toList()
    }

    private class Token(
        private val text: String,
    ) {
        // Leave the two middle characters out of the prefilter so a transposition can straddle them.
        private val fuzzy = text.length in 4..48 && text.none(Char::isDigit)
        private val prefix = if (fuzzy) text.substring(0, text.length / 2 - 1) else ""
        private val suffix = if (fuzzy) text.substring(text.length / 2 + 1) else ""

        fun matches(document: String): Boolean {
            if (document.contains(text)) return true
            if (!fuzzy || (!document.contains(prefix) && !document.contains(suffix))) return false
            var start = 0
            while (start < document.length) {
                val end = document.indexOf(' ', start).let { if (it < 0) document.length else it }
                val size = end - start
                if (abs(size - text.length) <= 1 && oneEdit(document, start, size)) return true
                start = end + 1
            }
            return false
        }

        /** Compare a word in place instead of allocating substrings for every library row. */
        private fun oneEdit(
            document: String,
            start: Int,
            size: Int,
        ): Boolean {
            val length = minOf(text.length, size)
            var i = 0
            while (i < length && text[i] == document[start + i]) i++
            if (i == length) return true
            val j = start + i
            if (size > text.length) return text.regionMatches(i, document, j + 1, length - i)
            if (size < text.length) return text.regionMatches(i + 1, document, j, length - i)
            if (text.regionMatches(i + 1, document, j + 1, length - i - 1)) return true
            return i + 1 < length && text[i] == document[j + 1] && text[i + 1] == document[j] &&
                text.regionMatches(i + 2, document, j + 2, length - i - 2)
        }
    }

    companion object {
        private val separators = Regex("[^\\p{L}\\p{N}\\p{M}]+")

        fun normalize(value: String): String {
            val folded = Normalizer.normalize(value, Normalizer.Form.NFKC).lowercase(Locale.ROOT)
            for (i in folded.indices) {
                val c = folded[i]
                if (c.isLetterOrDigit()) continue
                if (c == ' ' && i > 0 && i < folded.lastIndex && folded[i - 1] != ' ') continue
                return separators.replace(folded, " ").trim()
            }
            return folded
        }
    }
}

/** Resolve an unquoted 的 using actual track metadata. The whole literal remains a possible title. */
internal class MusicTitleQuery(
    title: String,
    artist: String?,
    splitUnquoted: Boolean,
) {
    private val forms =
        buildList {
            add(MusicQuery.normalize(title) to artist?.let(MusicQuery::normalize))
            if (splitUnquoted && artist == null) {
                for (i in title.indices) {
                    if (title[i] != '的' || i == 0 || i == title.lastIndex) continue
                    add(MusicQuery.normalize(title.substring(i + 1)) to MusicQuery.normalize(title.substring(0, i)))
                }
            }
        }
    val query = listOfNotNull(artist, if (splitUnquoted) title.replace('的', ' ') else title).joinToString(" ").trim().ifEmpty { title }

    fun matches(
        title: String,
        artist: String,
        exact: Boolean = false,
    ): Boolean {
        val name = MusicQuery.normalize(title)
        val performer = MusicQuery.normalize(artist)
        return forms.any { (wanted, by) ->
            (by == null || by == performer) && (name == wanted || (!exact && name.startsWith("$wanted ") && variant.containsMatchIn(name.removePrefix("$wanted "))))
        }
    }

    companion object {
        private val variant = Regex("""^(?:live|remix|acoustic|remaster|demo|instrumental|现场|演唱会|翻唱|重制|伴奏)""")
    }
}
