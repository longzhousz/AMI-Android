package com.longzhousz.ami.core.experience

import org.json.JSONArray
import org.json.JSONObject

internal sealed interface ExperienceEdit {
    data class Applied(
        val layout: ExperienceLayout,
    ) : ExperienceEdit

    data class Rejected(
        val code: String,
    ) : ExperienceEdit
}

internal fun ExperienceCatalog.editLayout(
    layout: ExperienceLayout,
    page: ExperiencePage,
    baseline: List<ExperienceComponent>,
    operations: JSONArray,
): ExperienceEdit {
    if (!page.editable) return ExperienceEdit.Rejected("page_read_only")
    if (operations.length() !in 1..ExperienceLimits.OPERATIONS) return ExperienceEdit.Rejected("invalid_operation")
    val current = if (page == ExperiencePage.SHELL) layout.shell else layout.pages[page] ?: baseline
    val occupied = componentIdsOutside(layout, page)
    if (current.size > page.componentLimit) return ExperienceEdit.Rejected("layout_limit")
    for (component in current) {
        if (!occupied.add(component.id)) return ExperienceEdit.Rejected("duplicate_instance")
        if (page !in layout.pages) validationError(page, component)?.let { return ExperienceEdit.Rejected(it) }
    }
    val editor = ExperiencePageEditor(this, page, current, occupied, layout.hiddenSources)
    for (index in 0 until operations.length()) {
        val operation = operations.optJSONObject(index) ?: return ExperienceEdit.Rejected("invalid_operation")
        editor.apply(operation)?.let { return ExperienceEdit.Rejected(it) }
    }
    val pages = if (editor.components == current) layout.pages else layout.pages + (page to editor.components.toList())
    return ExperienceEdit.Applied(layout.copy(pages = pages, hiddenSources = editor.hiddenSources))
}

private fun componentIdsOutside(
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
    hiddenSources: Set<String>,
) {
    val components = initial.map { it.copy(properties = it.properties.toMap()) }.toMutableList()
    var hiddenSources = hiddenSources
        private set

    fun apply(operation: JSONObject): String? {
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
        if (!operation.hasOnlyExperienceFields("op", "id", "type", "properties", "binding", "index", "beforeId", "afterId")) return "invalid_operation"
        if (id in assignedIds) return "duplicate_instance"
        val component = operation.newComponent(id) ?: return "invalid_operation"
        if (page == ExperiencePage.SHELL && component.type == EXPERIENCE_ASSISTANT) return "duplicate_instance"
        if (components.size == page.componentLimit) return "layout_limit"
        catalog.validationError(page, component)?.let { return it }
        place(operation, component)?.let { return it }
        assignedIds.add(id)
        return null
    }

    private fun move(
        operation: JSONObject,
        from: Int,
    ): String? {
        if (!operation.hasOnlyExperienceFields("op", "id", "index", "beforeId", "afterId")) return "invalid_operation"
        return place(operation, components[from], from)
    }

    private fun place(
        operation: JSONObject,
        component: ExperienceComponent,
        from: Int? = null,
    ): String? {
        val to =
            when {
                operation.has("beforeId") || operation.has("afterId") -> operation.readAnchor(from) ?: return "invalid_anchor"
                from != null -> operation.readIndex(components.lastIndex) ?: return "invalid_index"
                operation.has("index") -> operation.readIndex(components.size) ?: return "invalid_index"
                else -> components.size
            }
        if (from != null) components.removeAt(from)
        components.add(to, component)
        return null
    }

    private fun JSONObject.readAnchor(from: Int?): Int? {
        val before = has("beforeId")
        if ((before && has("afterId")) || has("index")) return null
        val anchorId = opt(if (before) "beforeId" else "afterId") as? String ?: return null
        val anchor = components.indexOfFirst { it.id == anchorId }
        if (anchor < 0 || anchor == from) return null
        val afterRemoval = if (from != null && from < anchor) anchor - 1 else anchor
        return if (before) afterRemoval else afterRemoval + 1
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
        return update(index, component)
    }

    private fun remove(
        operation: JSONObject,
        index: Int,
    ): String? {
        if (!operation.hasOnlyExperienceFields("op", "id")) return "invalid_operation"
        val removed = components.removeAt(index)
        if (page == ExperiencePage.SHELL) assignedIds.remove(removed.id)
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
        val instanceOperations = setOf("move", "configure", "replace", "remove", "bind")
        val assistantForbiddenOperations = setOf("replace", "remove", "bind")
    }
}
