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
        }.distinct()

    fun matches(document: String): Boolean = tokens.isNotEmpty() && tokens.all { document.contains(it) || nearWord(it, document) }

    fun rank(
        title: String,
        artist: String,
    ): Int {
        val name = normalize(title)
        val performer = normalize(artist)
        return when (text) {
            name, "$performer $name", "$name $performer" -> 3
            else -> if (text.isNotEmpty() && name.contains(text)) 2 else 1
        }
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
        return buckets
            .asReversed()
            .asSequence()
            .flatten()
            .take(limit)
            .toList()
    }

    private fun nearWord(
        token: String,
        document: String,
    ): Boolean {
        if (token.length !in 4..48 || token.any(Char::isDigit)) return false
        // An edit can affect only one of the two halves. Avoid edit-distance work on unrelated records.
        val mid = token.length / 2
        if (!document.contains(token.substring(0, mid - 1)) && !document.contains(token.substring(mid + 1))) return false
        return document.splitToSequence(' ').any { word -> abs(word.length - token.length) <= 1 && oneEdit(token, word) }
    }

    companion object {
        private val separators = Regex("[^\\p{L}\\p{N}\\p{M}]+")

        fun normalize(value: String): String = separators.replace(Normalizer.normalize(value, Normalizer.Form.NFKC).lowercase(Locale.ROOT), " ").trim()

        private fun oneEdit(
            first: String,
            second: String,
        ): Boolean {
            val short = if (first.length <= second.length) first else second
            val long = if (first.length <= second.length) second else first
            val different = short.indices.firstOrNull { short[it] != long[it] } ?: return true
            if (short.length != long.length) return short.regionMatches(different, long, different + 1, short.length - different)
            val rest = short.length - different - 1
            return short.regionMatches(different + 1, long, different + 1, rest) ||
                (
                    rest > 0 && short[different] == long[different + 1] && short[different + 1] == long[different] &&
                        short.regionMatches(different + 2, long, different + 2, rest - 1)
                )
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
