package com.longzhousz.ami.core.experience

import org.json.JSONObject

internal enum class ExperiencePage {
    LIBRARY,
    FAVORITES,
    ALBUM,
    PLAYER,
    SETTINGS,
    LISTENING,
    ASSISTANT,
    QUEUE,
    TRACK_ROW,
    SEARCH,
    OTHER,
    SHELL,
    ;

    val id: String get() = name.lowercase()
    val editable: Boolean get() = this != OTHER
    val componentLimit: Int get() = if (this == SHELL) ExperienceLimits.SHELL_COMPONENTS else ExperienceLimits.COMPONENTS_PER_PAGE
}

internal data class ExperienceComponent(
    val id: String,
    val type: String,
    val properties: Map<String, String> = emptyMap(),
    val binding: String? = null,
    val parentId: String? = null,
) {
    val isGroup: Boolean get() = type == "row" || type == "column"

    val contentSource: String?
        get() = properties["source"] ?: "local".takeIf { type == "album_shelf" || binding == "shuffle_local_favorites" }

    fun toJson(): JSONObject =
        JSONObject()
            .put("id", id)
            .put("type", type)
            .put("properties", JSONObject(properties))
            .put("binding", binding ?: JSONObject.NULL)
            .apply { if (parentId != null) put("parentId", parentId) }
}

internal data class ExperienceLayout(
    val pages: Map<ExperiencePage, List<ExperienceComponent>> = emptyMap(),
    val hiddenSources: Set<String> = emptySet(),
) {
    val shell: List<ExperienceComponent> = pages[ExperiencePage.SHELL]?.withRequiredAssistant() ?: experienceControlDefaults

    private val controls = shell.mapTo(HashSet(), ExperienceComponent::type)

    fun hasControl(type: String): Boolean = type in controls

    fun showsSource(id: String): Boolean = id !in hiddenSources

    fun showsPageContent(page: ExperiencePage): Boolean =
        when (page) {
            ExperiencePage.LIBRARY -> hasControl("library_content")
            ExperiencePage.FAVORITES -> hasControl("favorites_content")
            ExperiencePage.SETTINGS -> hasControl("settings_content")
            ExperiencePage.PLAYER -> hasControl("player_content")
            else -> true
        }
}

internal data class NamedExperience(
    val id: String,
    val name: String,
    val layout: ExperienceLayout,
)

internal data class ExperienceLayoutState(
    val ready: Boolean = false,
    val readOnly: Boolean = false,
    val revision: Long = 0L,
    val layout: ExperienceLayout = ExperienceLayout(),
    val saved: List<NamedExperience> = emptyList(),
    val activeId: String? = null,
    val previewing: Boolean = false,
    val canUndo: Boolean = false,
    val dirty: Boolean = false,
) {
    val hasUnsavedChanges: Boolean get() = previewing || dirty
}

internal data class ExperienceOutcome(
    val code: String,
    val ok: Boolean,
    val operationIndex: Int? = null,
    val instanceId: String? = null,
)

internal object ExperienceLimits {
    const val ROOT = "\$root"
    const val DEPTH = 4
    const val COMPONENTS_PER_PAGE = 32
    const val SHELL_COMPONENTS = 64
    const val OPERATIONS = 24
    const val SAVED = 16
    const val TEXT = 48
    const val PROPERTIES = 8
    const val FILE_BYTES = 512 * 1024

    private val identifier = Regex("[A-Za-z][A-Za-z0-9_.-]{0,39}")
    private val privateText = Regex("(?:\\bsk[-_]|\\bBearer\\s+|\\bnetease:\\d)", RegexOption.IGNORE_CASE)

    fun acceptsId(value: String): Boolean = identifier.matches(value) && !privateText.containsMatchIn(value)

    fun acceptsText(value: String): Boolean = value.isNotBlank() && acceptsPropertyValue(value)

    fun acceptsPropertyValue(value: String): Boolean =
        value.length <= TEXT &&
            value.none { it.isISOControl() || it in "/\\=@" } &&
            Charsets.UTF_8.newEncoder().canEncode(value) &&
            !privateText.containsMatchIn(value)
}

internal fun JSONObject.hasOnlyExperienceFields(vararg allowed: String): Boolean = keys().asSequence().all { it in allowed }

internal fun JSONObject.readExperienceProperties(): Map<String, String>? {
    if (length() > ExperienceLimits.PROPERTIES) return null
    return buildMap {
        for (key in keys()) {
            val value = opt(key) as? String ?: return null
            if (!ExperienceLimits.acceptsId(key) || !ExperienceLimits.acceptsPropertyValue(value)) return null
            put(key, value)
        }
    }
}
