package com.longzhousz.ami

import org.json.JSONObject

internal const val INSPECTION_ONLY = "inspection_only"

internal val ExperienceChatTool.operationName: String
    get() = nativeCapability?.key?.modelTool?.name ?: name

/** The model can suggest a write but cannot grant itself permission for one. */
internal enum class RequestedChanges(
    val guidance: String,
) {
    NORMAL(""),
    INSPECT("\n这轮仅可读取和解释。禁止写入、导航、播放、翻译、开始扫描和申请执行确认。"),
    PREVIEW("\n这轮只允许查询或预览。布局必须使用 preview=true，周歌单仅可 preview。禁止保存、播放、清理和申请执行确认。"),
    ;

    fun advertises(tool: ExperienceChatTool) = !tool.mutation || allowed(tool.operationName, null)

    fun permits(
        name: String,
        arguments: JSONObject,
    ): Boolean = allowed(name, arguments)

    // Omit write-only tools before sending schemas. Always check actual arguments at execution.
    private fun allowed(
        name: String,
        arguments: JSONObject?,
    ): Boolean {
        if (this == NORMAL) return true
        return when (name) {
            PLAYLIST_TOOL -> arguments == null || arguments.opt("operation") in setOf("list", "read")
            SYSTEM_TOOL -> arguments == null || arguments.opt("operation") in setOf("stats_week", "cache_preview")
            WEEKLY_PLAYLIST_TOOL -> this == PREVIEW && (arguments == null || arguments.opt("operation") == "preview")
            "edit_layout" -> this == PREVIEW && (arguments == null || arguments.opt("preview") == true)
            else -> false
        }
    }
}

private val noChanges =
    Regex(
        """(?:先|只|仅|仅仅)(?:给我|让我|帮我)?(?:看一?看|看下|查看|查一?下|查询|展示|列出|列一下|说明|解释|读一下|告诉我|分析|说说)""" +
            """|(?:不要|别|不许|禁止|不必|暂不|先不)(?:帮我|直接|自动|真的|实际)?(?:更改|改动|修改|变更|改|动|执行|操作|应用|写入|提交|删除|清理|清空)""" +
            """|只读|只给(?:个|我)?(?:方案|建议|说明)|\b(?:read[ -]?only|just (?:list|explain|show)|(?:do not|don't|without) (?:edit|change|modify|delete|changing|editing|deleting))\b""",
        RegexOption.IGNORE_CASE,
    )
private val onlyPreview =
    Regex(
        """(?:先|只|仅)(?:给我|让我|帮我)?(?:看下|看看|看一下)?预览|(?:不要|别|不许|不必|先不|暂不|不)(?:直接|自动)?保存|\b(?:preview only|only preview|without saving|do not save|don't save)\b""",
        RegexOption.IGNORE_CASE,
    )

internal fun requestedChanges(input: String): RequestedChanges {
    val text = input.trim()
    return when {
        noChanges.containsMatchIn(text) -> RequestedChanges.INSPECT
        onlyPreview.containsMatchIn(text) -> RequestedChanges.PREVIEW
        else -> RequestedChanges.NORMAL
    }
}
