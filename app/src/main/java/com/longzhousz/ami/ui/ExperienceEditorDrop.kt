package com.longzhousz.ami.ui

import com.longzhousz.ami.core.experience.ExperienceComponent
import com.longzhousz.ami.core.experience.ExperienceLimits
import com.longzhousz.ami.core.experience.ExperiencePage
import com.longzhousz.ami.core.experience.canNestOn
import com.longzhousz.ami.core.experience.inTreeOrder
import org.json.JSONObject

internal enum class EditorDropSide { Before, Inside, After }

internal data class EditorDrop(
    val targetId: String,
    val parentId: String?,
    val side: EditorDropSide,
) {
    fun move(id: String): JSONObject =
        JSONObject().put("op", "move").put("id", id).put("parentId", parentId ?: ExperienceLimits.ROOT).apply {
            when (side) {
                EditorDropSide.Before -> put("beforeId", targetId)
                EditorDropSide.After -> put("afterId", targetId)
                EditorDropSide.Inside -> Unit
            }
        }
}

/** Row coordinates come from the current LazyColumn measurement, including font scale and wrapped labels. */
internal fun editorDropAt(
    page: ExperiencePage,
    components: List<ExperienceComponent>,
    dragged: ExperienceComponent,
    target: ExperienceComponent,
    offset: Int,
    height: Int,
    pointerY: Float,
): EditorDrop? {
    if (dragged.id == target.id || pointerY < offset || pointerY >= offset + height) return null
    val fraction = (pointerY - offset) / height
    val side =
        when {
            target.isGroup && dragged.type.canNestOn(page) && fraction in 0.25f..0.75f -> EditorDropSide.Inside
            fraction < 0.5f -> EditorDropSide.Before
            else -> EditorDropSide.After
        }
    val parent = if (side == EditorDropSide.Inside) target.id else target.parentId
    if (parent != dragged.parentId) {
        if (parent != null && !dragged.type.canNestOn(page)) return null
        val relocated = components.map { if (it.id == dragged.id) it.copy(parentId = parent) else it }
        if (relocated.inTreeOrder() == null) return null
    }
    return EditorDrop(target.id, parent, side)
}
