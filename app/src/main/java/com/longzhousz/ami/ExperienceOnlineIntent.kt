package com.longzhousz.ami

import com.longzhousz.ami.core.harness.MusicOperations
import org.json.JSONObject

internal const val SEARCH_SOURCE_CONFLICT = "music_source_conflict"

internal fun ExperienceChatContext.searchTools(source: String?): Map<String, ExperienceChatTool> {
    if (source == null || ONLINE_SEARCH !in tools) return tools
    if (!capabilities.includes(source, MusicOperations.Search)) return tools - ONLINE_SEARCH
    return tools + (ONLINE_SEARCH to musicSearchTool(listOf(source)))
}

/** The model may narrow a query but must never silently widen the user's chosen source. */
internal fun JSONObject.bindSearchSource(source: String?): ExperienceChatReceipt? {
    if (source == null) return null
    if ((has("source") && opt("source") != source) || (source == MusicSource.LOCAL && opt("scope") == "public")) {
        return ExperienceChatReceipt(SEARCH_SOURCE_CONFLICT)
    }
    put("source", source)
    return null
}

internal fun MusicLookup.arguments() =
    JSONObject()
        .put("query", query)
        .put("limit", limit)
        .also { args ->
            source?.let { args.put("source", it) }
            if (album) args.put("kind", "album")
        }

internal fun NamedTrackRequest.arguments() =
    JSONObject()
        .put("query", query)
        .put("limit", 10)
        .also { args -> source?.let { args.put("source", it) } }

internal fun NamedTrackRequest.reliableNumber(results: ExperienceTrackResults): Int? {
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
