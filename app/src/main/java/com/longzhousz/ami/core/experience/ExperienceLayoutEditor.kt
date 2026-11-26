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
    val current = layout.pages[page] ?: baseline
    val occupied =
        layout.pages
            .filterKeys { it != page }
            .values
            .flatten()
            .mapTo(mutableSetOf(), ExperienceComponent::id)
    if (current.size > ExperienceLimits.COMPONENTS_PER_PAGE) return ExperienceEdit.Rejected("layout_limit")
    for (component in current) {
        if (!occupied.add(component.id)) return ExperienceEdit.Rejected("duplicate_instance")
        if (page !in layout.pages) validationError(page, component)?.let { return ExperienceEdit.Rejected(it) }
    }
    val editor = ExperiencePageEditor(this, page, current, occupied)
    for (index in 0 until operations.length()) {
        val operation = operations.optJSONObject(index) ?: return ExperienceEdit.Rejected("invalid_operation")
        editor.apply(operation)?.let { return ExperienceEdit.Rejected(it) }
    }
    val next = editor.components.toList()
    return ExperienceEdit.Applied(if (next == current) layout else ExperienceLayout(layout.pages + (page to next)))
}

private class ExperiencePageEditor(
    private val catalog: ExperienceCatalog,
    private val page: ExperiencePage,
    initial: List<ExperienceComponent>,
    private val assignedIds: MutableSet<String>,
) {
    val components = initial.map { it.copy(properties = it.properties.toMap()) }.toMutableList()

    fun apply(operation: JSONObject): String? {
        val id = operation.opt("id") as? String ?: return "invalid_operation"
        if (!ExperienceLimits.acceptsId(id)) return "invalid_operation"
        val verb = operation.opt("op") as? String ?: return "invalid_operation"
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

    private fun add(
        operation: JSONObject,
        id: String,
    ): String? {
        if (!operation.hasOnlyExperienceFields("op", "id", "type", "properties", "binding", "index", "beforeId", "afterId")) return "invalid_operation"
        if (id in assignedIds) return "duplicate_instance"
        if (components.size == ExperienceLimits.COMPONENTS_PER_PAGE) return "layout_limit"
        val component = operation.newComponent(id) ?: return "invalid_operation"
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
        components.removeAt(index)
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
    }
}
