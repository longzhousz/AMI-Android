package com.longzhousz.ami.core.harness

import org.json.JSONArray
import org.json.JSONObject

internal object MusicOperations {
    const val TRACK_TYPE = "track"

    val Search =
        HarnessKey<MusicSearch, MusicSearchPage>(
            name = "music.search",
            effect = HarnessEffect.Read,
            modelTool =
                HarnessModelTool(
                    "online_search",
                    "在可用的音乐来源按关键词查歌并展示原生候选。limit 为 1 到 10，省略时显示 3 项。查询保持当前播放。",
                    musicSchema(
                        mapOf("query" to "string", "limit" to "integer", "source" to "string"),
                        required = "query",
                    ),
                ),
            acceptsResult = { providerId, context, page -> validTracks(providerId, context, page.tracks) },
        ) { _, context, args ->
            (context.caller == HarnessCaller.Bridge || args.query.isNotBlank()) &&
                args.limit in 1..1000 && args.offset in 0..10_000
        }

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
            selection.index in selection.tracks.indices && validTracks(providerId, context, selection.tracks)
        }

    private fun validTracks(
        providerId: String,
        context: HarnessContext,
        tracks: List<MusicCandidate>,
    ): Boolean =
        tracks.size <= 1000 &&
            tracks.all { candidate ->
                candidate.target.providerId == providerId && candidate.target.type == TRACK_TYPE &&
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
)

internal data class MusicSearchPage(
    val tracks: List<MusicCandidate>,
    val nextOffset: Int = 0,
    val more: Boolean = false,
    val native: Any? = null,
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
