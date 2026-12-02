package com.longzhousz.ami.core.harness

import com.longzhousz.ami.core.MusicTitleQuery
import org.json.JSONArray
import org.json.JSONObject

internal object MusicOperations {
    const val TRACK_TYPE = "track"

    const val ALBUM_TYPE = "album"

    val Search =
        HarnessKey<MusicSearch, MusicSearchPage>(
            name = "music.search",
            effect = HarnessEffect.Read,
            modelTool =
                HarnessModelTool(
                    "online_search",
                    "查找曲目或专辑（kind=track 或 album）。默认依次查个人曲库、红心收藏、公开目录。仅明确要求全站时用 scope=public。limit 为 1 到 10，省略时显示 3 项。查询保持当前播放。",
                    musicSchema(
                        mapOf("query" to "string", "limit" to "integer", "source" to "string", "kind" to "string", "scope" to "string"),
                        required = "query",
                    ),
                ),
            acceptsResult = { providerId, context, page -> validObjects(providerId, context, page.tracks, TRACK_TYPE) },
        ) { _, context, args ->
            (context.caller == HarnessCaller.Bridge || args.query.isNotBlank()) &&
                args.limit in 1..1000 && args.offset in 0..10_000
        }

    val LibrarySearch =
        HarnessKey<MusicSearch, MusicSearchPage>(
            "music.library_search",
            HarnessEffect.Read,
            acceptsResult = { provider, ctx, page -> validObjects(provider, ctx, page.tracks) },
        )

    val AlbumSearch =
        HarnessKey<MusicSearch, MusicSearchPage>(
            "music.album_search",
            HarnessEffect.Read,
            acceptsResult = { provider, ctx, page -> validObjects(provider, ctx, page.tracks, ALBUM_TYPE) },
        )

    val AlbumTracks =
        HarnessKey<MusicCandidate, MusicSearchPage>(
            "music.album_tracks",
            HarnessEffect.Read,
            acceptsResult = { provider, ctx, page -> validObjects(provider, ctx, page.tracks, TRACK_TYPE) },
        ) { provider, ctx, album -> validObjects(provider, ctx, listOf(album), ALBUM_TYPE) }

    val PreparePlay =
        HarnessKey<MusicSelection, MusicCommit>(
            name = "music.play",
            effect = HarnessEffect.Playback,
            modelTool =
                HarnessModelTool(
                    "online_play",
                    "仅在当前用户轮明确要求按序号播放已展示的曲目时调用。用 musicSearch 的 batchId 和用户指定的 1 开始序号 number。" +
                        "没有当前批次时可省略 batchId 查看原因。无法播放指定项时停止。",
                    musicSchema(mapOf("batchId" to "string", "number" to "integer"), required = "number"),
                ),
        ) { providerId, context, selection ->
            selection.index in selection.tracks.indices && validObjects(providerId, context, selection.tracks, TRACK_TYPE)
        }

    private fun validObjects(
        providerId: String,
        context: HarnessContext,
        tracks: List<MusicCandidate>,
        type: String? = null,
    ): Boolean =
        tracks.size <= 1000 &&
            tracks.all { candidate ->
                candidate.target.providerId == providerId && (candidate.target.type == TRACK_TYPE || candidate.target.type == ALBUM_TYPE) &&
                    (type == null || candidate.target.type == type) &&
                    candidate.target.account == context.account && candidate.target.id.isNotBlank()
            }

    private fun musicSchema(
        properties: Map<String, String>,
        required: String,
    ): JSONObject =
        JSONObject()
            .put("type", "object")
            .put("properties", JSONObject(properties.mapValues { JSONObject().put("type", it.value) }))
            .put("required", JSONArray(listOf(required)))
            .put("additionalProperties", false)
}

internal data class MusicSearch(
    val query: String,
    val limit: Int = 1000,
    val offset: Int = 0,
    val kind: String = MusicOperations.TRACK_TYPE,
    val tier: MusicTier = MusicTier.Public,
    val named: MusicTitleQuery? = null,
)

internal enum class MusicTier { Personal, Favorites, Public }

internal data class MusicSearchPage(
    val tracks: List<MusicCandidate>,
    val nextOffset: Int = 0,
    val more: Boolean = false,
    val native: Any? = null,
    val incomplete: Boolean = false,
)

internal data class MusicCandidate(
    val target: HarnessObject,
    val title: String,
    val artist: String,
    val album: String,
    val available: Boolean,
    val native: Any? = null,
)

internal data class MusicSelection(
    val tracks: List<MusicCandidate>,
    val index: Int,
)

internal fun interface MusicCommit {
    fun commit(): HarnessResult<Unit>
}
