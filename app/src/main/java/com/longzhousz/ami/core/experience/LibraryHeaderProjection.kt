package com.longzhousz.ami.core.experience

import org.json.JSONArray
import org.json.JSONObject

private const val SOURCES = "source_switch"
private const val VIEW = "library_mode"
private val libraryHeaderTypes = listOf(SOURCES, VIEW)

internal data class LibraryHeaderControl(
    val type: String,
    val id: String?,
    val hiddenReason: String?,
    val anchorId: String?,
) {
    val visible: Boolean get() = hiddenReason == null
    val restoreId: String? get() = type.takeIf { id == null }

    fun toJson(): JSONObject =
        JSONObject()
            .put("type", type)
            .put("id", id ?: JSONObject.NULL)
            .put("visible", visible)
            .apply {
                hiddenReason?.let { put("hiddenReason", it) }
                anchorId?.let { put("anchorId", it) }
                restoreId?.let { put("restoreId", it) }
            }
}

internal data class LibraryHeaderProjection(
    val controls: List<LibraryHeaderControl>,
) {
    fun toJson(): JSONObject =
        JSONObject()
            .put("area", ExperiencePage.SHELL.id)
            .put("scope", "native_local_library")
            .put("controls", JSONArray(controls.map(LibraryHeaderControl::toJson)))
}

/** This shared header belongs to the native local library, including its browse-original view. */
internal fun ExperienceLayout.libraryHeader(nativeLocalHome: Boolean?): LibraryHeaderProjection {
    val present = shell.filter { it.type in libraryHeaderTypes }
    val ordered = (present.map(ExperienceComponent::type) + libraryHeaderTypes).distinct()
    val paired = canArrangeLibraryHeader()
    val controls =
        ordered.map { type ->
            val id = present.firstOrNull { it.type == type }?.id
            val hiddenReason =
                when {
                    id == null -> "removed"
                    !showsSource("local") -> "source_hidden"
                    type == SOURCES && !showsSource("netease") -> "single_source"
                    nativeLocalHome == null -> "different_surface"
                    !nativeLocalHome -> "header_collapsed"
                    else -> null
                }
            val anchor = if (paired) present.first { it.type != type }.id else null
            LibraryHeaderControl(type, id, hiddenReason, anchor)
        }
    return LibraryHeaderProjection(controls)
}

private fun ExperienceLayout.canArrangeLibraryHeader(): Boolean = hasControl(SOURCES) && hasControl(VIEW) && showsSource("local") && showsSource("netease")

internal fun ExperienceLayout.libraryViewBeforeSources(): Boolean = canArrangeLibraryHeader() && shell.first { it.type in libraryHeaderTypes }.type == VIEW
