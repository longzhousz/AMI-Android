package com.longzhousz.ami

import org.json.JSONArray
import org.json.JSONObject

internal val experienceTools =
    listOf(
        ExperienceChatTool(
            "get_capabilities",
            "查应用已安装的组件、属性、数据来源、动作与当前可用性。在选用组件类型、数据或绑定前查询。",
            objectSchema(),
        ),
        ExperienceChatTool(
            "inspect_page",
            "查看当前显示的 instances、固定控件 fixedControls、有序的 editableInstances、selectedInstanceId、revision、preview、dirty 和当前体验名称。" +
                "曲库首次有效编辑进入自定义显示，打开普通曲库的固定入口会保留。native_browse 表示从该入口进入的只读浏览视图。",
            objectSchema(),
        ),
        ExperienceChatTool(
            "edit_layout",
            "在当前曲库或播放页成组修改布局。每组一次通过校验。使用最近的 visit 和 revision。" +
                "现有目标和锚点取自 editableInstances。允许引用本组前面已添加的实例。新增时自选唯一的短 ID。" +
                "add 省略位置会追加。相对放置用 beforeId 或 afterId 指向实例 ID。也可单独使用从 0 起的 index，move 的 index 是最终位置。" +
                "configure 合并属性，replace 保留实例 ID。add 或 bind 可设点击动作，bind 的 null 清除绑定。" +
                "明确要求新增按钮即可调用，预览请求用 preview=true。绑定留待用户点按。",
            objectSchema(
                mapOf(
                    "visit" to type("integer"),
                    "revision" to type("integer"),
                    "preview" to type("boolean"),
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
            "仅在用户明确要现在执行时调用。replay_current_line 定位到本轮发出时的行首并保持播放或暂停状态。" +
                "shuffle_local_favorites 用此刻的本地收藏开始随机播放。添加按钮时只编辑布局。",
            objectSchema(mapOf("action" to choices(REPLAY_CURRENT_LINE, SHUFFLE_LOCAL_FAVORITES)), "action"),
            mutation = true,
        ),
    )

private fun editOperationSchema() =
    objectSchema(
        mapOf(
            "op" to choices("add", "move", "configure", "replace", "remove", "bind"),
            "id" to type("string"),
            "type" to type("string"),
            "index" to type("integer"),
            "beforeId" to type("string"),
            "afterId" to type("string"),
            "properties" to type("object").put("additionalProperties", type("string")),
            "binding" to JSONObject().put("type", JSONArray(listOf("string", "null"))),
        ),
        "op",
        "id",
    )

private fun type(name: String) = JSONObject().put("type", name)

private fun choices(vararg values: String) = type("string").put("enum", JSONArray(values.toList()))

private fun objectSchema(
    properties: Map<String, JSONObject> = emptyMap(),
    vararg required: String,
) = type("object")
    .put("properties", JSONObject(properties))
    .put("required", JSONArray(required.toList()))
    .put("additionalProperties", false)
