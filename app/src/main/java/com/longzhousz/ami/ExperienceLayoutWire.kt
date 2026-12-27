package com.longzhousz.ami

import com.longzhousz.ami.core.experience.ExperiencePage
import org.json.JSONArray
import org.json.JSONObject

private const val CATALOG_PAGE_SIZE = 12

/** The global index keeps every type discoverable. Page-specific requests return the original descriptors. */
internal fun JSONObject.catalogWindow(
    area: ExperiencePage?,
    offset: Int,
): JSONObject? {
    val all = getJSONArray("components")
    if (offset !in 0..all.length()) return null
    val end = if (area == null) all.length() else (offset + CATALOG_PAGE_SIZE).coerceAtMost(all.length())
    val window = JSONArray()
    for (index in offset until end) {
        val component = all.getJSONObject(index)
        window.put(if (area == null) component.onlyFields("type", "pages") else component)
    }
    put("components", window)
    put("componentCount", all.length())
    put("detail", if (area == null) "type_index" else "full")
    if (area != null) put("offset", offset)
    if (end < all.length()) put("nextOffset", end)
    return this
}

internal fun inspectExperienceInstance(
    page: JSONObject,
    id: String,
): ExperienceChatReceipt {
    fun find(field: String): JSONObject? {
        val nodes = page.getJSONArray(field)
        for (index in 0 until nodes.length()) {
            val node = nodes.getJSONObject(index)
            if (node.opt("id") == id) return node
        }
        return null
    }
    val stored = find("editableInstances")
    val visible = find("instances")
    val header = page.onlyFields("page", "presentedPage", "visit", "revision", "layoutReady", "selectedInstanceId").put("instanceId", id)
    val node = stored ?: visible ?: return ExperienceChatReceipt("unknown_instance", header)
    val instance = JSONObject(node.toString()).put("editable", stored != null).put("visible", visible != null)
    visible?.opt("renderable")?.let { instance.put("renderable", it) }
    page.optJSONObject("measuredGroups")?.optJSONObject(id)?.let { instance.put("measuredGroup", it) }
    if (page.optString("page") == ExperiencePage.SHELL.id && id in setOf("source_switch", "library_mode")) {
        page.optJSONObject("libraryHeader")?.let { header.put("libraryHeader", it) }
    }
    return ExperienceChatReceipt("page", header.put("instance", instance))
}

internal fun ExperienceChatReceipt.modelPayload(maxChars: Int): String {
    fun envelope(value: JSONObject) = JSONObject().put("code", code).put("body", value).toString()

    val message = envelope(body)
    if (message.length <= maxChars) return message
    if (body.hasLayoutInstances()) {
        val compact = body.layoutInstanceIndex()
        val withIndex = envelope(compact)
        if (withIndex.length <= maxChars) return withIndex
        val header = body.layoutReceiptHeader()
        if (code == "page") {
            header.put("editableInstances", compact.getJSONArray("editableInstances"))
            header.put("nativeInstances", compact.getJSONArray("nativeInstances"))
            body.optJSONObject("libraryHeader")?.let { header.put("libraryHeader", it) }
            header.put("layoutDetail", "instance_index")
        }
        return envelope(header)
    }
    return JSONObject().put("code", code).put("bodyOmitted", true).toString()
}

private fun JSONObject.pageEnvelope(): String = JSONObject().put("pageData", this).toString()

// The size limit applies to the page alone, excluding the outer field.
private val pageEnvelopeSize = JSONObject().run { pageEnvelope().length - toString().length }

internal fun JSONObject.modelPageData(maxChars: Int): String {
    val full = pageEnvelope()
    return if (hasLayoutInstances() && full.length - pageEnvelopeSize > maxChars) layoutInstanceIndex().pageEnvelope() else full
}

private fun JSONObject.hasLayoutInstances(): Boolean = optJSONArray("instances") != null && optJSONArray("editableInstances") != null

/** Keep the order, tree and native result. Detailed properties remain available through inspect_page(instanceId). */
private fun JSONObject.layoutInstanceIndex(): JSONObject {
    val result = JSONObject()
    for (key in keys()) {
        if (key !in repeatedLayoutFields) result.put(key, opt(key))
    }
    result.put("layoutDetail", "instance_index")
    val editable = getJSONArray("editableInstances")
    val displayed = getJSONArray("instances")
    val visible = (0 until displayed.length()).associate { i -> displayed.getJSONObject(i).let { it.getString("id") to it } }
    val stored = mutableSetOf<String>()
    val index = JSONArray()
    for (i in 0 until editable.length()) {
        val node = editable.getJSONObject(i)
        val id = node.getString("id")
        stored += id
        val entry = node.onlyFields("id", "type", "parentId", "hiddenReason")
        if (id !in visible) entry.put("visible", false)
        if (visible[id]?.opt("renderable") == false) entry.put("renderable", false)
        index.put(entry)
    }
    result.put("editableInstances", index)
    result.put("nativeInstances", JSONArray(visible.filterKeys { it !in stored }.values.map { it.onlyFields("id", "type") }))
    return result
}

private val repeatedLayoutFields = setOf("instances", "editableInstances", "shell")

/** A mutation may affect every item in addition to the page index. Preserve its receipt and reread the page independently. */
private fun JSONObject.layoutReceiptHeader(): JSONObject =
    onlyFields(
        "page",
        "area",
        "presentedPage",
        "visit",
        "revision",
        "applied",
        "preview",
        "dirty",
        "canUndo",
        "selectedInstanceId",
        "operationIndex",
        "instanceId",
        "validAreas",
        "validParentIds",
        "addedInstanceIds",
        "changedInstanceIds",
    ).put("layoutDetail", "inspect_page")

private fun JSONObject.onlyFields(vararg keys: String): JSONObject =
    JSONObject().also { copy ->
        for (key in keys) if (has(key)) copy.put(key, opt(key))
    }
