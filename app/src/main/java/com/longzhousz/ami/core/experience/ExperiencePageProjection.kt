package com.longzhousz.ami.core.experience

import org.json.JSONArray
import org.json.JSONObject

/** The ordered edit input and the instance data exposed to the assistant for one page. */
internal class ExperiencePageProjection(
    private val catalog: ExperienceCatalog,
    val page: ExperiencePage,
    layout: ExperienceLayout,
    stock: List<ExperienceComponent>,
    private val stockOnly: Boolean,
) {
    private val custom = layout.pages[page]?.takeUnless { stockOnly }
    val editable = page.editable && !stockOnly
    val displayedInstances = custom ?: stock
    val editableInstances =
        when {
            !editable -> emptyList()
            custom != null -> custom
            else -> stock.filter { catalog.isRenderable(page, it) }
        }

    fun selectableInstance(id: String): ExperienceComponent? = editableInstances.firstOrNull { it.id == id && catalog.isRenderable(page, it) }

    fun describe(): JSONObject =
        JSONObject()
            .put("page", page.id)
            .put("editable", editable)
            .put(
                "layoutMode",
                if (custom != null) {
                    "custom"
                } else if (stockOnly) {
                    "native_browse"
                } else {
                    "native_default"
                },
            ).put("firstEditShowsCustom", editable && custom == null)
            .put("fixedControls", JSONArray(fixedControls()))
            .put(
                "instances",
                JSONArray(
                    displayedInstances.map { component ->
                        component
                            .toJson()
                            .put("editable", component in editableInstances)
                            .put("renderable", custom == null || catalog.isRenderable(page, component))
                    },
                ),
            ).put("editableInstances", JSONArray(editableInstances.map { JSONObject().put("id", it.id).put("type", it.type) }))

    private fun fixedControls(): List<String> =
        buildList {
            if (page != ExperiencePage.OTHER) add("ami_assistant")
            if (page == ExperiencePage.LIBRARY && custom != null) add("open_native_library")
            if (page == ExperiencePage.LIBRARY && stockOnly) add("return_to_custom_library")
            if (page == ExperiencePage.PLAYER) add("player_header")
        }
}
