package com.longzhousz.ami.core.experience

import org.json.JSONObject

internal enum class ExperiencePage {
    LIBRARY,
    FAVORITES,
    ALBUM,
    PLAYER,
    SETTINGS,
    OTHER,
    ;

    val id: String get() = name.lowercase()
    val editable: Boolean get() = this == LIBRARY || this == PLAYER
}

internal data class ExperienceComponent(
    val id: String,
    val type: String,
    val properties: Map<String, String> = emptyMap(),
    val binding: String? = null,
) {
    fun toJson(): JSONObject =
        JSONObject()
            .put("id", id)
            .put("type", type)
            .put("properties", JSONObject(properties))
            .put("binding", binding ?: JSONObject.NULL)
}

internal data class ExperienceLayout(
    val pages: Map<ExperiencePage, List<ExperienceComponent>> = emptyMap(),
)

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
)

internal object ExperienceLimits {
    const val COMPONENTS_PER_PAGE = 12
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
