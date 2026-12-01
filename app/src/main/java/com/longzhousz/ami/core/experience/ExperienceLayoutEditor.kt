package com.longzhousz.ami.core.experience

import org.json.JSONArray
import org.json.JSONObject

internal sealed interface ExperienceEdit {
    data class Applied(
        val layout: ExperienceLayout,
    ) : ExperienceEdit

    data class Rejected(
        val code: String,
        val operationIndex: Int? = null,
        val instanceId: String? = null,
    ) : ExperienceEdit
}

internal fun ExperienceCatalog.editLayout(
    layout: ExperienceLayout,
    page: ExperiencePage,
    baseline: List<ExperienceComponent>,
    operations: JSONArray,
    sourceError: (String) -> String? = { null },
): ExperienceEdit {
    if (!page.editable) return ExperienceEdit.Rejected("page_read_only")
    if (operations.length() !in 1..ExperienceLimits.OPERATIONS) return ExperienceEdit.Rejected("invalid_operation")
    val single = operations.optJSONObject(0)?.takeIf { operations.length() == 1 }
    if (single?.opt("op") == "reset_page" && single.hasOnlyExperienceFields("op")) {
        return ExperienceEdit.Applied(layout.copy(pages = layout.pages - page))
    }
    val current = if (page == ExperiencePage.SHELL) layout.shell else layout.pages[page] ?: baseline
    val occupied = componentIdsOutside(layout, page)
    if (single?.opt("op") == "player_sample") {
        return applyPlayerSample(page, single, layout, occupied)
    }
    if (current.size > page.componentLimit) return ExperienceEdit.Rejected("layout_limit")
    for (component in current) {
        if (!occupied.add(component.id)) return ExperienceEdit.Rejected("duplicate_instance")
        if (page !in layout.pages) validationError(page, component)?.let { return ExperienceEdit.Rejected(it) }
    }
    val editor = ExperiencePageEditor(this, page, current, occupied, layout)
    for (index in 0 until operations.length()) {
        val operation = operations.optJSONObject(index) ?: return ExperienceEdit.Rejected("invalid_operation", index)
        editor.rejection(operation, index, sourceError)?.let { return it }
    }
    val pages = if (editor.components == current) layout.pages else layout.pages + (page to editor.components.toList())
    return ExperienceEdit.Applied(layout.copy(pages = pages, hiddenSources = editor.hiddenSources))
}

private fun ExperienceCatalog.applyPlayerSample(
    page: ExperiencePage,
    operation: JSONObject,
    layout: ExperienceLayout,
    occupied: MutableSet<String>,
): ExperienceEdit {
    if (page != ExperiencePage.PLAYER) return ExperienceEdit.Rejected("invalid_placement", 0)
    if (!operation.hasOnlyExperienceFields("op", "name")) return ExperienceEdit.Rejected("invalid_operation", 0)
    val sample = playerExperienceSamples[operation.opt("name") as? String] ?: return ExperienceEdit.Rejected("invalid_operation", 0)
    if (sample.size > page.componentLimit || sample.inTreeOrder() != sample) return ExperienceEdit.Rejected("layout_limit", 0)
    for (component in sample) {
        if (!occupied.add(component.id)) return ExperienceEdit.Rejected("duplicate_instance", 0, component.id)
        validationError(page, component)?.let { return ExperienceEdit.Rejected(it, 0, component.id) }
    }
    return ExperienceEdit.Applied(layout.copy(pages = layout.pages + (page to sample)))
}

internal fun componentIdsOutside(
    layout: ExperienceLayout,
    page: ExperiencePage,
): MutableSet<String> {
    // Shell IDs are scoped to their own edit area so older content IDs can keep their identity.
    if (page == ExperiencePage.SHELL) return mutableSetOf()
    return layout.pages
        .filterKeys { it != page && it != ExperiencePage.SHELL }
        .values
        .flatten()
        .mapTo(mutableSetOf(), ExperienceComponent::id)
}

private class ExperiencePageEditor(
    private val catalog: ExperienceCatalog,
    private val page: ExperiencePage,
    initial: List<ExperienceComponent>,
    private val assignedIds: MutableSet<String>,
    private val layout: ExperienceLayout,
) {
    val components = initial.map { it.copy(properties = it.properties.toMap()) }.toMutableList()
    var hiddenSources = layout.hiddenSources
        private set

    fun rejection(
        operation: JSONObject,
        index: Int,
        sourceError: (String) -> String?,
    ): ExperienceEdit.Rejected? {
        val source = operation.optJSONObject("properties")?.opt("source") as? String
        val error = apply(operation) ?: source?.let(sourceError) ?: return null
        val id = (operation.opt("id") as? String)?.takeIf(ExperienceLimits::acceptsId)
        return ExperienceEdit.Rejected(error, index, id)
    }

    private fun apply(operation: JSONObject): String? {
        val verb = operation.opt("op") as? String ?: return "invalid_operation"
        return if (page == ExperiencePage.SHELL) {
            when (verb) {
                "clear_optional" -> clearOptional(operation)
                "hide_source", "show_source" -> changeSourceVisibility(operation, hide = verb == "hide_source")
                else -> applyInstance(operation, verb)
            }
        } else {
            applyInstance(operation, verb)
        }
    }

    private fun applyInstance(
        operation: JSONObject,
        verb: String,
    ): String? {
        val id = operation.opt("id") as? String ?: return "invalid_operation"
        if (!ExperienceLimits.acceptsId(id)) return "invalid_operation"
        if (page == ExperiencePage.SHELL && id == EXPERIENCE_ASSISTANT && verb in assistantForbiddenOperations) return "assistant_required"
        if (verb == "add") return add(operation, id)
        if (verb !in instanceOperations) return "invalid_operation"
        val index = components.indexOfFirst { it.id == id }
        if (index < 0) return "unknown_instance"
        return when (verb) {
            "move" -> move(operation, index)
            "configure" -> configure(operation, index)
            "replace" -> replace(operation, id, index)
            "remove" -> remove(operation, index)
            "bind" -> bind(operation, index)
            "expand" -> expand(operation, index)
            else -> "invalid_operation"
        }
    }

    private fun clearOptional(operation: JSONObject): String? {
        if (!operation.hasOnlyExperienceFields("op")) return "invalid_operation"
        components.removeAll { it.type != EXPERIENCE_ASSISTANT }
        assignedIds.retainAll(setOf(EXPERIENCE_ASSISTANT))
        return null
    }

    private fun changeSourceVisibility(
        operation: JSONObject,
        hide: Boolean,
    ): String? {
        if (!operation.hasOnlyExperienceFields("op", "id")) return "invalid_operation"
        val id = operation.opt("id") as? String ?: return "invalid_operation"
        if (!catalog.hasSource(id)) return "unknown_source"
        hiddenSources = if (hide) hiddenSources + id else hiddenSources - id
        return null
    }

    private fun add(
        operation: JSONObject,
        id: String,
    ): String? {
        if (!operation.hasOnlyExperienceFields("op", "id", "type", "properties", "binding", "parentId", "index", "beforeId", "afterId")) return "invalid_operation"
        if (id in assignedIds) return "duplicate_instance"
        val component = operation.newComponent(id) ?: return "invalid_operation"
        if (page == ExperiencePage.SHELL && component.type == EXPERIENCE_ASSISTANT) return "duplicate_instance"
        if (duplicateSlot(component)) return "duplicate_component"
        if (components.size >= page.componentLimit) return "layout_limit"
        catalog.validationError(page, component)?.let { return it }
        place(operation, component)?.let { return it }
        assignedIds.add(id)
        return null
    }

    private fun move(
        operation: JSONObject,
        from: Int,
    ): String? {
        if (!operation.hasOnlyExperienceFields("op", "id", "parentId", "index", "beforeId", "afterId")) return "invalid_operation"
        return place(operation, components[from], from)
    }

    private fun place(
        operation: JSONObject,
        component: ExperienceComponent,
        from: Int? = null,
    ): String? {
        val parent = if (operation.has("parentId")) operation.opt("parentId") as? String ?: return "invalid_parent" else component.parentId
        val parentId = parent.takeUnless { it == ExperienceLimits.ROOT }
        if (parentId != null) validateParent(component, parentId)?.let { return it }
        val siblings = components.filter { it.parentId == parentId && it.id != component.id }
        val index =
            when {
                operation.has("beforeId") || operation.has("afterId") -> operation.anchorIndex(siblings) ?: return "invalid_anchor"
                operation.has("index") -> operation.readIndex(siblings.size) ?: return "invalid_index"
                from != null && !operation.has("parentId") -> return "invalid_index"
                else -> siblings.size
            }
        val relocated = component.copy(parentId = parentId)
        if (from != null) components.removeAt(from)
        val nextSibling = siblings.getOrNull(index)
        components.add(if (nextSibling == null) components.size else components.indexOf(nextSibling), relocated)
        return normalize()
    }

    private fun validateParent(
        component: ExperienceComponent,
        parentId: String,
    ): String? =
        when {
            !component.type.canNestOn(page) -> "invalid_placement"
            components.none { it.id == parentId && it.isGroup } -> "invalid_parent"
            parentId in descendantIds(component.id) -> "layout_cycle"
            else -> null
        }

    private fun normalize(): String? {
        val ordered = components.inTreeOrder() ?: return "layout_depth"
        if (ordered !== components) {
            components.clear()
            components.addAll(ordered)
        }
        return null
    }

    private fun descendantIds(id: String): Set<String> {
        val ids = mutableSetOf(id)
        // The working list is in pre-order after every operation.
        for (component in components) {
            if (component.parentId in ids) ids.add(component.id)
        }
        return ids
    }

    private fun JSONObject.anchorIndex(siblings: List<ExperienceComponent>): Int? {
        val before = has("beforeId")
        if ((before && has("afterId")) || has("index")) return null
        val anchorId = opt(if (before) "beforeId" else "afterId") as? String ?: return null
        val anchor = siblings.indexOfFirst { it.id == anchorId }
        return if (anchor < 0) {
            null
        } else if (before) {
            anchor
        } else {
            anchor + 1
        }
    }

    private fun configure(
        operation: JSONObject,
        index: Int,
    ): String? {
        if (!operation.hasOnlyExperienceFields("op", "id", "properties")) return "invalid_operation"
        val properties = operation.optJSONObject("properties")?.readExperienceProperties() ?: return "invalid_properties"
        val current = components[index]
        return update(index, current.copy(properties = current.properties + properties))
    }

    private fun replace(
        operation: JSONObject,
        id: String,
        index: Int,
    ): String? {
        if (!operation.hasOnlyExperienceFields("op", "id", "type", "properties", "binding")) return "invalid_operation"
        val component = operation.newComponent(id) ?: return "invalid_operation"
        if (!component.isGroup && components.any { it.parentId == id }) return "group_not_empty"
        if (duplicateSlot(component)) return "duplicate_component"
        return update(index, component.copy(parentId = components[index].parentId))
    }

    private fun duplicateSlot(component: ExperienceComponent): Boolean = page in nativeSlotPages && components.any { it.type == component.type && it.id != component.id }

    private fun expand(
        operation: JSONObject,
        index: Int,
    ): String? {
        if (!operation.hasOnlyExperienceFields("op", "id")) return "invalid_operation"
        val previous = components[index]
        if (page != ExperiencePage.PLAYER || previous.type != "play_controls" || !catalog.isRenderable(page, previous)) return "invalid_placement"
        val expanded = expandedPlayerControls(previous, layout, if (page in layout.pages) emptySet() else assignedIds)
        val lyrics = stockLyricsTarget()
        val total = components.size - 1 + expanded.size + if (lyrics == null) 0 else 1
        if (total > page.componentLimit) return "layout_limit"
        for (component in expanded) {
            if (component.id != previous.id && !assignedIds.add(component.id)) return "duplicate_instance"
            catalog.validationError(page, component)?.let { return it }
        }
        components.removeAt(index)
        components.addAll(index, expanded)
        if (lyrics != null) {
            assignedIds.add(lyrics.id)
            components.add(lyrics)
        }
        return normalize()
    }

    // The stock cover page toggles into lyrics without a layout instance; keep that destination on first expansion.
    private fun stockLyricsTarget(): ExperienceComponent? {
        if (page in layout.pages || !layout.hasControl("player_lyrics") || !layout.hasControl("player_lyrics_toggle") || !layout.hasControl("player_cover")) return null
        if (components.none { it.type == "cover" } || components.any { it.type == "lyrics" }) return null
        var id = "lyrics"
        var suffix = 0
        while (id in assignedIds) id = "lyrics_${++suffix}"
        return ExperienceComponent(id, "lyrics")
    }

    private fun remove(
        operation: JSONObject,
        index: Int,
    ): String? {
        if (!operation.hasOnlyExperienceFields("op", "id")) return "invalid_operation"
        val removed = descendantIds(components[index].id)
        components.removeAll { it.id in removed }
        if (page == ExperiencePage.SHELL) assignedIds.removeAll(removed)
        return null
    }

    private fun bind(
        operation: JSONObject,
        index: Int,
    ): String? {
        if (!operation.hasOnlyExperienceFields("op", "id", "binding") || !operation.has("binding")) return "invalid_operation"
        val binding = operation.opt("binding") as? String
        if (binding == null && !operation.isNull("binding")) return "invalid_binding"
        return update(index, components[index].copy(binding = binding))
    }

    private fun update(
        index: Int,
        component: ExperienceComponent,
    ): String? {
        catalog.validationError(page, component)?.let { return it }
        components[index] = component
        return null
    }

    private fun JSONObject.readIndex(max: Int): Int? =
        when (val value = opt("index")) {
            is Int -> value.takeIf { it in 0..max }
            is Long -> value.takeIf { it in 0L..max.toLong() }?.toInt()
            else -> null
        }

    private fun JSONObject.newComponent(id: String): ExperienceComponent? {
        val type = opt("type") as? String ?: return null
        val properties = if (has("properties")) optJSONObject("properties")?.readExperienceProperties() ?: return null else emptyMap()
        val binding = opt("binding") as? String
        if (binding == null && !isNull("binding")) return null
        return ExperienceComponent(id, type, properties, binding)
    }

    private companion object {
        val instanceOperations = setOf("move", "configure", "replace", "remove", "bind", "expand")
        val assistantForbiddenOperations = setOf("replace", "remove", "bind")
    }
}
