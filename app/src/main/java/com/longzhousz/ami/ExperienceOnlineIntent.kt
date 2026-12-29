package com.longzhousz.ami

import org.json.JSONObject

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
