package com.longzhousz.ami

import com.longzhousz.ami.core.MotionTempo
import com.longzhousz.ami.core.experience.ExperiencePage
import com.longzhousz.ami.core.harness.HarnessCapability
import com.longzhousz.ami.core.harness.HarnessEffect
import com.longzhousz.ami.core.harness.HarnessKey
import com.longzhousz.ami.core.harness.MusicOperations
import org.json.JSONArray
import org.json.JSONObject

internal const val READ_RESULT_ALBUM = "read_result_album"
internal const val ONLINE_SEARCH = "online_search"
internal const val ONLINE_PLAY = "online_play"
internal const val PLAYLIST_TOOL = "manage_playlist"
internal const val PLAYLIST_ORDER_REQUIRED = "playlist_order_required"
internal const val WEEKLY_PLAYLIST_TOOL = "weekly_playlist"
internal const val ONLINE_STALE_ACCOUNT = "online_stale_account"
internal const val ONLINE_STALE_RESULTS = "online_stale_results"
internal const val ONLINE_PLAY_ALREADY_DECIDED = "online_play_already_decided"
internal const val ONLINE_PLAY_INTENT_REQUIRED = "online_play_intent_required"
internal const val ONLINE_PLAY_NUMBER_MISMATCH = "online_play_number_mismatch"
internal const val FINISH_AFTER_RESULT = "finishAfterResult"
internal const val READ_MOTION_TEMPO = "read_motion_tempo"
internal const val SET_MOTION_TEMPO = "set_motion_tempo"
internal const val LOAD_SKILL = "load_skill"
internal val experienceSkillIds = listOf("find-and-play-music", "edit-layout")

private fun editableAreas() =
    choices(
        *ExperiencePage.entries
            .filter(ExperiencePage::editable)
            .map(ExperiencePage::id)
            .toTypedArray(),
    )

internal val motionTempoTools =
    listOf(
        ExperienceChatTool(READ_MOTION_TEMPO, "读取设置中保存的全局动效节奏。", objectSchema()),
        ExperienceChatTool(
            SET_MOTION_TEMPO,
            "用户要求修改动效节奏时使用。default 为默认，quick 为快速。系统关闭动画时仍保存偏好。",
            objectSchema(mapOf("tempo" to choices(*MotionTempo.entries.map(MotionTempo::id).toTypedArray())), "tempo"),
            mutation = true,
        ),
    )

internal val layoutExperienceTools =
    listOf(
        ExperienceChatTool(
            "get_capabilities",
            "无参数查全部组件类型及适用页面。用 area 查该页面的完整属性、动作与可用性。若有 nextOffset，用同一 area 和该 offset 续读。",
            objectSchema(mapOf("area" to editableAreas(), "offset" to type("integer").put("minimum", 0))),
        ),
        ExperienceChatTool(
            "inspect_page",
            "查看当前显示的 instances、有序的 editableInstances 和 shell、各来源的可见性 sources、当前选中实例、访问轮次和布局修订。" +
                "用 area 指定目标页。libraryHeader 给出本地曲库顶部分段的外壳 ID、实际可见性和相对移动锚点。布局较大时返回实例索引，可传相同 area 和 instanceId 获取完整属性、绑定和可见性。measuredGroups 是实际测量到的组。",
            objectSchema(mapOf("area" to editableAreas(), "instanceId" to type("string"))),
        ),
        ExperienceChatTool(
            LOAD_SKILL,
            "按需查看原生工作流。find-and-play-music 用于找歌和选歌，edit-layout 用于编辑或保存布局。",
            objectSchema(mapOf("name" to choices(*experienceSkillIds.toTypedArray())), "name"),
        ),
        ExperienceChatTool(
            "edit_layout",
            "按最新 visit/revision 成组编辑。省略 area 编辑当前页，指定 area 编辑对应页面的 editableInstances，新增自选唯一短 ID。" +
                "area=shell 编辑 inspect_page 的有序 shell。用相同 id/type add 恢复内置控件。clear_optional 无 id，只保留助手。" +
                "hide_source/show_source 的 id 是已登记来源。用 configure 的 position 改变 ami_assistant 在所有页面的固定位置。icon 和 label 控制外观，空 label 恢复图标。" +
                "row/column 可分组。expand 展开 play_controls 后重新检查实际子项。parentId 指定目标父组，\$root 指页面根。move 和 add 可用 beforeId、afterId 或从 0 开始的最终位置 index。configure 合并属性。" +
                "对页面内容，replace 保留 ID，add 和 bind 可设点击动作，bind 的 null 清除绑定。预览请求用 preview=true。",
            objectSchema(
                mapOf(
                    "visit" to type("integer"),
                    "revision" to type("integer"),
                    "preview" to type("boolean"),
                    "area" to editableAreas(),
                    "operations" to type("array").put("items", editOperationSchema()),
                ),
                "visit",
                "revision",
                "preview",
                "operations",
            ),
            mutation = true,
        ),
        ExperienceChatTool(
            "manage_experience",
            "按用户要求保存、切换或撤销。save 使用最新 revision，可传用户给出的名称。当前体验已命名时可省略 name，未命名且用户没给名称时先询问。" +
                "switch 使用已保存体验 ID，default 还原默认。undo 撤销一组布局变更，cancel_preview 取消预览。",
            objectSchema(
                mapOf(
                    "operation" to choices("save", "switch", "undo", "cancel_preview"),
                    "revision" to type("integer"),
                    "name" to type("string"),
                    "id" to type("string"),
                ),
                "operation",
                "revision",
            ),
            mutation = true,
        ),
        ExperienceChatTool(
            "playback_action",
            "仅在用户明确要现在执行时调用。replay_current_line 定位到本轮发出时的行首，previous_lyric_line 和 next_lyric_line 分别定位到相邻上一句和下一句，保持播放或暂停状态。" +
                "shuffle_local_favorites 用此刻的本地收藏开始随机播放。添加按钮时只编辑布局。",
            objectSchema(mapOf("action" to choices(REPLAY_CURRENT_LINE, PREVIOUS_LYRIC_LINE, NEXT_LYRIC_LINE, SHUFFLE_LOCAL_FAVORITES)), "action"),
            mutation = true,
        ),
    )

internal fun musicSearchTool(sources: List<String> = emptyList()) = MusicOperations.Search.musicTool("online_search_results", sources)

internal fun musicPlayTool() = MusicOperations.PreparePlay.musicTool("online_play_submitted")

internal fun List<HarnessCapability>.includes(
    providerId: String,
    key: HarnessKey<*, *>,
) = any { it.providerId == providerId && it.key === key }

internal fun HarnessCapability.nativeToolName(): String? {
    val model = key.modelTool ?: return null
    if (key.modelBinding == null) return null
    return "native_${providerId.length}_${providerId}_${model.name}".takeIf { it.length <= 64 && TOOL_NAME.matches(it) }
}

internal fun HarnessCapability.nativeTool(): ExperienceChatTool? {
    val name = nativeToolName() ?: return null
    val model = checkNotNull(key.modelTool)
    return ExperienceChatTool(name, "$providerLabel. ${model.description}", model.parameters, key.effect != HarnessEffect.Read, cancellable = true, nativeCapability = this)
}

internal fun playlistTool(sources: List<String>) =
    ExperienceChatTool(
        PLAYLIST_TOOL,
        "管理指定来源的自建歌单。list 列出歌单，可用 offset 翻页；read 用 ref 读取有序歌曲。create 用 name；rename 用 ref 和 name。" +
            "add 用 ref 以及同来源已展示歌曲的 batchId、number，仅核对是否收录。用户指定所选歌曲的相对顺序时用 add_ordered，传 ref、batchId 和按指定顺序排列的 numbers，" +
            "例如 [2,1]。原生会把所选歌曲作为一组追加，读回，必要时重排并再次核对。只需完成这一操作时可用 finishAfterResult=true。" +
            "对话附件 selectedTracks 使用 create_selected（可选 name）或 add_selected（需要 ref），将该来源全部附件按原顺序写入并核对，无需搜索。" +
            "remove/play 用 ref、read 返回的 trackBatch、number。" +
            "若用户指定在旧歌曲之间的位置，读回后用 reorder 移到对应位置，再用 read 核对。reorder 用 ref、trackBatch 和全部从 1 开始的序号 order。" +
            "delete 用 ref，等待用户点确认。只按本轮明确意图写入或播放。",
        objectSchema(
            mapOf(
                "source" to choices(*sources.toTypedArray()),
                "operation" to choices("list", "read", "create", "rename", "add", "add_ordered", "create_selected", "add_selected", "remove", "reorder", "delete", "play"),
                "name" to type("string"),
                "offset" to type("integer"),
                "ref" to type("string"),
                "batchId" to type("string"),
                "number" to type("integer"),
                "numbers" to
                    type("array")
                        .put("items", type("integer"))
                        .put("minItems", 1)
                        .put("maxItems", 10)
                        .put("uniqueItems", true),
                "trackBatch" to type("string"),
                "order" to type("array").put("items", type("integer")),
                FINISH_AFTER_RESULT to type("boolean"),
            ),
            "source",
            "operation",
        ),
        mutation = true,
        cancellable = true,
    )

internal fun weeklyPlaylistTool(sources: List<String>) =
    ExperienceChatTool(
        WEEKLY_PLAYLIST_TOOL,
        "按本周实际收听时长为指定来源整理最多 10 首。preview 用 source 和用户给的歌单 name，只生成草稿。" +
            "choose 用 draft、歌曲行 number 和候选 choice，choice=0 跳过。apply 用 draft，等待原生确认。" +
            "部分失败可再次用同一 draft 申请确认。",
        objectSchema(
            mapOf(
                "operation" to choices("preview", "choose", "apply"),
                "source" to choices(*sources.toTypedArray()),
                "name" to type("string"),
                "draft" to type("string"),
                "number" to type("integer"),
                "choice" to type("integer"),
            ),
            "operation",
        ),
        mutation = true,
        cancellable = true,
    )

private val TOOL_NAME = Regex("[a-zA-Z0-9_-]+")

private fun HarnessKey<*, *>.musicTool(
    receipt: String,
    sources: List<String> = emptyList(),
): ExperienceChatTool {
    val model = checkNotNull(modelTool)
    val parameters =
        JSONObject(
            model.parameters,
            model.parameters
                .keys()
                .asSequence()
                .toList()
                .toTypedArray(),
        )
    val originalProperties = parameters.getJSONObject("properties")
    val properties =
        JSONObject(
            originalProperties,
            originalProperties
                .keys()
                .asSequence()
                .toList()
                .toTypedArray(),
        )
    properties.put(FINISH_AFTER_RESULT, type("boolean"))
    if (sources.isNotEmpty()) properties.put("source", choices(*sources.toTypedArray()))
    return ExperienceChatTool(model.name, model.description, parameters.put("properties", properties), effect != HarnessEffect.Read, receipt)
}

private fun editOperationSchema() =
    objectSchema(
        mapOf(
            "op" to choices("add", "move", "configure", "replace", "remove", "bind", "hide_source", "show_source", "clear_optional", "expand", "reset_page", "player_sample"),
            "id" to type("string"),
            "type" to type("string"),
            "index" to type("integer"),
            "beforeId" to type("string"),
            "parentId" to type("string"),
            "name" to choices("commute", "lyrics_first"),
            "afterId" to type("string"),
            "properties" to type("object").put("additionalProperties", type("string")),
            "binding" to JSONObject().put("type", JSONArray(listOf("string", "null"))),
        ),
        "op",
    )

internal fun type(name: String) = JSONObject().put("type", name)

internal fun choices(vararg values: String) = type("string").put("enum", JSONArray(values.toList()))

internal fun objectSchema(
    properties: Map<String, JSONObject> = emptyMap(),
    vararg required: String,
) = type("object")
    .put("properties", JSONObject(properties))
    .put("required", JSONArray(required.toList()))
    .put("additionalProperties", false)
