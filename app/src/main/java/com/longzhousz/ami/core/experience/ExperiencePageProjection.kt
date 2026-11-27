package com.longzhousz.ami.core.experience

import org.json.JSONArray
import org.json.JSONObject

/** The ordered edit input and the instance data exposed to the assistant for one page. */
internal class ExperiencePageProjection(
    private val catalog: ExperienceCatalog,
    val page: ExperiencePage,
    private val layout: ExperienceLayout,
    stock: List<ExperienceComponent>,
    private val stockOnly: Boolean,
) {
    private val custom = layout.pages[page]?.takeUnless { stockOnly }
    val editable = page.editable && !stockOnly
    val displayedInstances = (custom ?: stock).filter(::visible)
    val editableInstances =
        when {
            !editable -> emptyList()
            custom != null -> custom
            else -> displayedInstances.filter { catalog.isRenderable(page, it) }
        }

    fun selectableInstance(id: String): ExperienceComponent? = displayedInstances.firstOrNull { it.id == id && it in editableInstances && catalog.isRenderable(page, it) }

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
            .put("shell", JSONArray(layout.shell.map(ExperienceComponent::toJson)))
            .put("sources", catalog.describeSourceVisibility(layout))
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

    private fun visible(component: ExperienceComponent): Boolean {
        if (!layout.showsPageContent(page)) return false
        if (component.contentSource?.let(layout::showsSource) == false) return false
        return when (component.type) {
            "native_library", "native_favorites" -> catalog.sourceIds.any(layout::showsSource)
            "native_album" -> albumControls.any(layout::hasControl)
            "cover" -> layout.hasControl("player_cover")
            "lyrics" -> layout.hasControl("player_lyrics")
            "play_controls" -> hasPlayerControls()
            else -> true
        }
    }

    private fun hasPlayerControls(): Boolean =
        playerControls.any(layout::hasControl) ||
            (layout.hasControl("player_lyrics_toggle") && layout.hasControl("player_lyrics") && hasLyricsToggleTarget()) ||
            (layout.hasControl("player_transport") && playerTransport.any(layout::hasControl))

    private fun hasLyricsToggleTarget(): Boolean = custom?.any { it.type == "lyrics" } ?: layout.hasControl("player_cover")

    private fun fixedControls(): List<String> =
        buildList {
            if (page != ExperiencePage.OTHER) add("ami_assistant")
            if (page == ExperiencePage.LIBRARY && custom != null && layout.hasControl("open_native_library") && catalog.sourceIds.any(layout::showsSource)) {
                add("open_native_library")
            }
            if (page == ExperiencePage.LIBRARY && stockOnly && layout.hasControl("return_to_custom_library")) add("return_to_custom_library")
            if (page == ExperiencePage.PLAYER && (layout.hasControl("player_close") || layout.hasControl("player_more"))) add("player_header")
        }

    private companion object {
        val albumControls = setOf("album_content", "album_back", "album_cover", "album_metadata")
        val playerControls = setOf("player_title", "player_timeline", "player_favorite", "player_translation")
        val playerTransport = setOf("player_previous", "player_play", "player_next", "player_mode", "player_queue")
    }
}
