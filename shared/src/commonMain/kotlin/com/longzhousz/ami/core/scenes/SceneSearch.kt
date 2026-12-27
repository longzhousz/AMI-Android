package com.longzhousz.ami.core.scenes

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** The picker and the assistant see the same recordings in source order. */
enum class ScenePick { Pin, Unpin, Exclude, Include, Replace }

private val spaces = Regex("""\s+""")

suspend fun SceneDraft.findTracks(
    query: String,
    action: ScenePick? = null,
    offset: Int = 0,
    limit: Int = Int.MAX_VALUE,
): List<SceneTrackRef> {
    val subset =
        when (action) {
            ScenePick.Unpin -> pinned
            ScenePick.Include -> excluded
            else -> null
        }
    val blocked =
        when (action) {
            ScenePick.Pin -> pinned
            ScenePick.Exclude -> excluded
            ScenePick.Replace -> tracks.mapTo(hashSetOf()) { it.ref }.apply { addAll(excluded) }
            else -> emptySet()
        }
    // Match inexpensive literal terms first without changing the order of the results.
    val terms =
        query
            .trim()
            .takeIf { it.isNotEmpty() }
            ?.split(spaces)
            ?.map(::SceneTerm)
            ?.sortedBy(SceneTerm::ignoreCase)
    if (subset != null) {
        return subset.matchingPage(offset, limit) { ref ->
            ref.takeIf { terms == null || candidates[ref]?.matches(terms) == true }
        }
    }
    return candidates.values.matchingPage(offset, limit) { track ->
        track.ref.takeIf { it !in blocked && (terms == null || track.matches(terms)) }
    }
}

private class SceneTerm(
    val text: String,
) {
    // Retain Unicode case matching even for pairs with asymmetric mappings, such as ß and ẞ.
    val ignoreCase = text.any { it.isSurrogate() || it.isUpperCase() || it.isLowerCase() || it.category == CharCategory.TITLECASE_LETTER }
}

private fun SceneTrack.matches(terms: List<SceneTerm>): Boolean =
    terms.all {
        title.contains(it.text, it.ignoreCase) || artist.contains(it.text, it.ignoreCase) || album.contains(it.text, it.ignoreCase)
    }

suspend fun List<SceneSourceRef>.findSources(
    query: String,
    offset: Int = 0,
    limit: Int = Int.MAX_VALUE,
): List<SceneSourceRef> {
    val term = query.trim()
    if (term.isEmpty()) {
        val start = offset.coerceAtMost(size)
        return subList(start, start + limit.coerceAtMost(size - start))
    }
    return matchingPage(offset, limit) { source -> source.takeIf { it.title.contains(term, true) } }
}

/** Stop once the caller's page is full. Check cancellation even if nothing matches. */
private suspend inline fun <T, R : Any> Iterable<T>.matchingPage(
    offset: Int,
    limit: Int,
    select: (T) -> R?,
): List<R> {
    val context = currentCoroutineContext()
    var skip = offset
    return buildList {
        for ((index, item) in this@matchingPage.withIndex()) {
            if (index % 64 == 0) context.ensureActive()
            val match = select(item) ?: continue
            if (skip > 0) skip-- else add(match)
            if (size == limit) break
        }
    }
}
