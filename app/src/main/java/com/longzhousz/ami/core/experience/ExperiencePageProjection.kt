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
    private val favoriteSource: String? = null,
    private val favoriteSource: String? = null,
) {
    private val custom = layout.pages[page]?.takeUnless { stockOnly }
    private val customPlayer = if (page == ExperiencePage.PLAYER && !stockOnly) catalog.projectCustomPlayer(layout) else null
    val editable = page.editable && !stockOnly
    val displayedInstances = customPlayer?.instances?.map { it.component } ?: catalog.visibleTree(page, custom ?: stock, ::visible)
    val editableInstances =
        when {
            !editable -> emptyList()
            custom != null -> custom
            else -> stock.filter { catalog.isRenderable(page, it) }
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
            ).put(
                "editableInstances",
                JSONArray(
                    editableInstances.map {
                        it.toJson().put("visible", it in displayedInstances).apply {
                            if (it !in displayedInstances) put("hiddenReason", hiddenReason(it))
                        }
                    },
                ),
            )

    private fun hiddenReason(component: ExperienceComponent): String =
        when {
            !layout.showsPageContent(page) -> "page_hidden"
            component.contentSource?.let(layout::showsSource) == false -> "source_hidden"
            !showsFavoriteSlot(component, favoriteSource) -> "different_source"
            component.isGroup -> "empty_or_hidden_group"
            else -> "control_or_parent_hidden"
        }

    private fun visible(component: ExperienceComponent): Boolean {
        if (!layout.showsPageContent(page) || !layout.showsSurfaceSlot(page, component) || !showsFavoriteSlot(component, favoriteSource)) return false
        if (component.contentSource?.let(layout::showsSource) == false) return false
        return when (component.type) {
            "native_library", "native_favorites" -> catalog.sourceIds.any(layout::showsSource)
            "native_album" -> layout.showsAlbumDetail()
            "cover" -> layout.hasControl("player_cover")
            "lyrics" -> layout.hasControl("player_lyrics")
            "play_controls" -> layout.hasPlayerControls(lyricsToggleAvailable = layout.hasControl("player_lyrics") && layout.hasControl("player_cover"))
            else -> true
        }
    }

    private fun fixedControls(): List<String> =
        buildList {
            if (page != ExperiencePage.OTHER) add("ami_assistant")
            if (page == ExperiencePage.ASSISTANT) addAll(listOf("assistant_history", "assistant_composer", "assistant_manage", "assistant_close"))
            if (page == ExperiencePage.LIBRARY && custom != null && layout.hasControl("open_native_library") && catalog.sourceIds.any(layout::showsSource)) {
                add("open_native_library")
            }
            if (page == ExperiencePage.LIBRARY && stockOnly && layout.hasControl("return_to_custom_library")) add("return_to_custom_library")
            if (page == ExperiencePage.PLAYER && (layout.hasControl("player_close") || layout.hasControl("player_more"))) add("player_header")
        }
}

/** Drop descendants of hidden/unavailable parents, then drop groups whose children all vanished. */
private fun ExperienceCatalog.visibleTree(
    page: ExperiencePage,
    components: List<ExperienceComponent>,
    visible: (ExperienceComponent) -> Boolean,
): List<ExperienceComponent> {
    val groups = mutableSetOf<String>()
    val candidates =
        components.filter { component ->
            val shown = (component.parentId == null || component.parentId in groups) && visible(component)
            if (shown && component.isGroup && isRenderable(page, component)) groups.add(component.id)
            shown
        }
    val parents = mutableSetOf<String?>()
    return candidates
        .asReversed()
        .filter { component ->
            val shown = component.id !in groups || component.id in parents
            if (shown) parents.add(component.parentId)
            shown
        }.asReversed()
}

private val albumControls = setOf("album_content", "album_back", "album_cover", "album_metadata")

internal fun ExperienceLayout.showsAlbumDetail(): Boolean = albumControls.any(::hasControl)

internal class ExperiencePlayerProjection(
    val instances: List<Instance>,
) {
    val lyricsIndex = instances.indexOfFirst { it.renderable && it.component.type == "lyrics" }

    data class Instance(
        val component: ExperienceComponent,
        val renderable: Boolean,
    )
}

internal fun ExperienceCatalog.projectCustomPlayer(layout: ExperienceLayout): ExperiencePlayerProjection? {
    val page = ExperiencePage.PLAYER
    val components = layout.pages[page] ?: return null
    if (!layout.showsPageContent(page)) return ExperiencePlayerProjection(emptyList())

    val leaves =
        visibleTree(page, components) { component ->
            component.contentSource?.let(layout::showsSource) != false &&
                when (component.type) {
                    "cover" -> layout.hasControl("player_cover")
                    "lyrics" -> layout.hasControl("player_lyrics")
                    else -> layout.showsPlayerLeaf(component)
                }
        }
    val lyricsAvailable = leaves.any { it.type == "lyrics" && isRenderable(page, it) }
    val visible =
        visibleTree(page, leaves) { component ->
            when (component.type) {
                "play_controls" -> layout.hasPlayerControls(lyricsAvailable)
                "lyrics_jump" -> lyricsAvailable
                else -> true
            }
        }
    return ExperiencePlayerProjection(visible.map { ExperiencePlayerProjection.Instance(it, isRenderable(page, it)) })
}

private val playerControls = setOf("player_title", "player_timeline", "player_favorite", "player_translation")
internal val PlayerTransportTypes = setOf("player_previous", "player_play", "player_next", "player_mode", "player_queue")

internal fun ExperienceLayout.playerTransportTypes(): List<String> =
    if (hasControl("player_transport")) {
        shell.mapNotNull { component -> component.type.takeIf { it in PlayerTransportTypes } }
    } else {
        emptyList()
    }

private fun ExperienceLayout.hasPlayerControls(lyricsToggleAvailable: Boolean): Boolean =
    playerControls.any(::hasControl) ||
        (hasControl("player_lyrics_toggle") && lyricsToggleAvailable) ||
        playerTransportTypes().isNotEmpty()
