package com.longzhousz.ami.core.experience

import org.json.JSONArray
import org.json.JSONObject

internal class ExperienceCatalog(
    includeTrackDuration: Boolean = false,
    additionalComponents: List<ComponentType> = emptyList(),
    additionalSources: Map<String, Source> = emptyMap(),
) {
    private val sources = defaultSources + additionalSources
    val sourceIds: List<String> = sources.keys.toList()
    val sourceNames: Map<String, String> = sources.mapValues { (_, source) -> source.name }

    init {
        require(additionalSources.keys.none(defaultSources::containsKey) && additionalSources.keys.all(ExperienceLimits::acceptsId))
    }

    private val types =
        buildList {
            add(
                ComponentType(
                    "album_shelf",
                    "按来源展示专辑封面和专辑详情入口。",
                    setOf(ExperiencePage.LIBRARY),
                    properties =
                        mapOf(
                            "source" to Property("专辑集合来源", "local", listOf("local", "netease")),
                            "cover" to Property("专辑封面大小", "compact", listOf("compact", "large")),
                        ),
                    reads = listOf("local_albums", "netease_favorite_albums"),
                ),
            )
            add(
                ComponentType(
                    "cover",
                    "显示当前曲目的封面。",
                    setOf(ExperiencePage.PLAYER),
                    properties = mapOf("size" to Property("封面大小", "medium", listOf("small", "medium", "large"))),
                    reads = listOf("current_track"),
                ),
            )
            add(
                ComponentType(
                    "lyrics",
                    "显示当前曲目的歌词。有真实时间轴时可跟随播放。",
                    setOf(ExperiencePage.PLAYER),
                    reads = listOf("current_lyric_line"),
                ),
            )
            add(ComponentType("play_controls", "显示原生播放控件。", setOf(ExperiencePage.PLAYER)))
            add(
                ComponentType(
                    "action_button",
                    "点按后执行绑定的音乐动作。",
                    setOf(ExperiencePage.LIBRARY, ExperiencePage.PLAYER),
                    properties = mapOf("label" to Property("按钮文案", "快捷操作")),
                    clickActions = actions.keys,
                ),
            )
            add(ComponentType("native_library", "原生曲库与浏览入口。", setOf(ExperiencePage.LIBRARY), editable = false))
            add(ComponentType("native_favorites", "原生的我喜欢页面。", setOf(ExperiencePage.FAVORITES), editable = false))
            add(ComponentType("native_album", "原生专辑详情。", setOf(ExperiencePage.ALBUM), editable = false))
            add(ComponentType("native_settings", "原生设置与系统授权入口。", setOf(ExperiencePage.SETTINGS), editable = false))

            addAll(groupComponents)
            addAll(playerLeafComponents)
            addAll(assistantLayoutTypes)
            addAll(surfaceComponentTypes)

            for ((id, name) in experienceControlNames) {
                val properties = if (id == EXPERIENCE_ASSISTANT) experienceAssistantProperties else emptyMap()
                add(ComponentType(id, name, setOf(ExperiencePage.SHELL), properties = properties))
            }

            val registered = if (includeTrackDuration) additionalComponents + trackDuration else additionalComponents
            for (component in registered) {
                require(none { it.id == component.id })
                validateRegistration(component)
                add(component)
            }
        }.also { registered -> require(registered.distinctBy(ComponentType::id).size == registered.size) }
            .associateBy(ComponentType::id)

    fun editableTypes(page: ExperiencePage): List<ComponentType> = types.values.filter { it.editable && page in it.pages }

    fun describe(page: ExperiencePage? = null): JSONObject =
        JSONObject()
            .put("version", 2)
            .put(
                "limits",
                JSONObject()
                    .put("nodes", ExperienceLimits.COMPONENTS_PER_PAGE)
                    .put("shellNodes", ExperienceLimits.SHELL_COMPONENTS)
                    .put("depth", ExperienceLimits.DEPTH)
                    .put("operations", ExperienceLimits.OPERATIONS),
            ).put("rootParent", ExperienceLimits.ROOT)
            .put("page", page?.id ?: JSONObject.NULL)
            .put("pages", JSONArray(ExperiencePage.entries.map(::describePage)))
            .put("components", JSONArray(types.values.filter { page == null || page in it.pages }.map(ComponentType::describe)))
            .put("sources", JSONArray(sources.map { (id, source) -> source.describe(id).put("capabilities", JSONArray(source.reads)) }))
            .put("capabilities", JSONArray(capabilities.map { (id, capability) -> capability.describe(id) }))
            .put("actions", JSONArray(actions.map { (id, action) -> action.describe(id).put("event", "click") }))

    fun hasSource(id: String): Boolean = id in sources

    fun describeSourceVisibility(layout: ExperienceLayout): JSONArray = JSONArray(sourceIds.map { id -> JSONObject().put("id", id).put("name", sourceNames.getValue(id)).put("visible", layout.showsSource(id)) })

    /** A saved instance can outlive the native component or a property option it uses. */
    fun isRenderable(
        page: ExperiencePage,
        component: ExperienceComponent,
    ): Boolean = validationError(page, component) == null

    internal fun validationError(
        page: ExperiencePage,
        component: ExperienceComponent,
    ): String? {
        val type = types[component.type] ?: return "unknown_component"
        return when {
            !type.editable || page !in type.pages -> "invalid_placement"
            component.parentId != null && !component.type.canNestOn(page) -> "invalid_placement"
            !ExperienceLimits.acceptsId(component.id) -> "invalid_operation"
            page == ExperiencePage.SHELL && component.id != component.type -> "invalid_operation"
            component.properties.any { (key, value) -> type.properties[key]?.accepts(value) != true } -> "invalid_properties"
            component.binding != null && component.binding !in type.clickActions -> "invalid_binding"
            else -> null
        }
    }

    private fun describePage(page: ExperiencePage): JSONObject =
        JSONObject()
            .put("id", page.id)
            .put("editable", page.editable)
            .put(
                "container",
                if (page in groupPages) {
                    "tree"
                } else if (page.editable) {
                    "ordered"
                } else {
                    "native"
                },
            )

    private fun validateRegistration(component: ComponentType) {
        require(ExperienceLimits.acceptsId(component.id))
        require(component.editable && component.pages.isNotEmpty() && component.pages.all(ExperiencePage::editable))
        require(ExperiencePage.SHELL !in component.pages)
        require(component.properties.all { (key, property) -> ExperienceLimits.acceptsId(key) && property.accepts(property.default) })
        require(component.reads.all(capabilities::containsKey) && component.clickActions.all(actions::containsKey))
    }

    data class ComponentType(
        val id: String,
        val description: String,
        val pages: Set<ExperiencePage>,
        val properties: Map<String, Property> = emptyMap(),
        val reads: List<String> = emptyList(),
        val clickActions: Set<String> = emptySet(),
        val editable: Boolean = true,
    ) {
        fun describe(): JSONObject =
            JSONObject()
                .put("type", id)
                .put("version", 1)
                .put("description", description)
                .put("pages", JSONArray(pages.map(ExperiencePage::id)))
                .put("editable", editable)
                .put("acceptsChildren", id == "row" || id == "column")
                .put("rootOnly", pages.none(id::canNestOn))
                .put("singleInstance", pages.all { it in nativeSlotPages || it == ExperiencePage.SHELL })
                .put("properties", JSONObject(properties.mapValues { (_, property) -> property.describe() }))
                .put("reads", JSONArray(reads))
                .put("events", if (clickActions.isEmpty()) JSONObject() else JSONObject().put("click", JSONArray(clickActions)))
                .apply { if (id == EXPERIENCE_ASSISTANT) put("required", true) }
    }

    data class Property(
        val description: String,
        val default: String,
        val options: List<String> = emptyList(),
        val allowEmpty: Boolean = false,
    ) {
        fun accepts(value: String): Boolean =
            if (options.isEmpty()) {
                (allowEmpty && value.isEmpty()) || ExperienceLimits.acceptsText(value)
            } else {
                value in options
            }

        fun describe(): JSONObject =
            JSONObject()
                .put("description", description)
                .put("default", default)
                .apply {
                    if (options.isEmpty()) {
                        put("type", "string")
                        put("maxLength", ExperienceLimits.TEXT)
                    } else {
                        put("type", "enum")
                        put("allowedValues", JSONArray(options))
                    }
                }
    }

    private data class Capability(
        val description: String,
        val requires: List<String> = emptyList(),
    ) {
        fun describe(id: String): JSONObject = JSONObject().put("id", id).put("description", description).put("requires", JSONArray(requires))
    }

    data class Source(
        val name: String,
        val description: String,
        val reads: List<String> = emptyList(),
        val requires: List<String> = emptyList(),
    ) {
        fun describe(id: String): JSONObject = Capability(description, requires).describe(id).put("name", name)
    }

    private companion object {
        val trackDuration = ComponentType("track_duration", "显示当前曲目的总时长。", setOf(ExperiencePage.PLAYER), reads = listOf("current_track"))

        val defaultSources =
            mapOf(
                "local" to Source("本地", "已导入的本地曲库。", listOf("local_albums", "local_favorites")),
                "netease" to Source("网易云", "当前登录的网易云个人曲库。", listOf("netease_favorite_albums", "netease_favorites"), listOf("netease_sign_in")),
            )
        val capabilities =
            mapOf(
                "current_track" to Capability("当前播放曲目与界面可用的曲目信息。"),
                "current_lyric_line" to Capability("当前曲目随播放时间变化的歌词行及真实行首时间。", listOf("current_track", "timed_lyrics")),
                "local_albums" to Capability("本地曲库的专辑。", listOf("local")),
                "local_favorites" to Capability("当前本地收藏歌曲。", listOf("local")),
                "netease_favorite_albums" to Capability("当前网易云账号收藏的专辑。", listOf("netease")),
                "netease_favorites" to Capability("当前网易云账号的我喜欢歌曲。", listOf("netease")),
            )
        val actions =
            mapOf(
                "replay_current_line" to Capability("用执行时的当前歌词行跳回真实行首。", listOf("current_lyric_line", "seekable_playback")),
                "previous_lyric_line" to Capability("跳到当前歌曲上一句歌词的起点，保持播放或暂停状态。", listOf("current_lyric_line", "seekable_playback")),
                "next_lyric_line" to Capability("跳到当前歌曲下一句歌词的起点，保持播放或暂停状态。", listOf("current_lyric_line", "seekable_playback")),
                "shuffle_local_favorites" to Capability("用执行时的本地收藏建立随机播放队列。", listOf("local_favorites")),
            )
    }
}
