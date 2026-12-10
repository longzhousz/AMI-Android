package com.longzhousz.ami

import com.longzhousz.ami.core.experience.ExperienceCatalog
import com.longzhousz.ami.core.experience.ExperienceComponent
import com.longzhousz.ami.core.experience.ExperienceEdit
import com.longzhousz.ami.core.experience.ExperienceLayout
import com.longzhousz.ami.core.experience.ExperienceLayoutState
import com.longzhousz.ami.core.experience.ExperiencePage
import com.longzhousz.ami.core.experience.ExperiencePageDefaults
import com.longzhousz.ami.core.experience.PlayerLeaf
import com.longzhousz.ami.core.experience.defaultPlayerExperienceComponents
import com.longzhousz.ami.core.experience.editLayout
import com.longzhousz.ami.core.experience.nativePlayerLeaf
import com.longzhousz.ami.core.experience.projectCustomPlayer
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExperiencePageSessionTest {
    private val catalog = ExperienceCatalog()
    private val session = ExperiencePageSession(catalog)
    private val player = ExperiencePage.PLAYER
    private val cover = ExperienceComponent("cover", "cover", mapOf("size" to "large"))
    private val stock = listOf(cover)
    private val initial = ExperienceLayoutState(ready = true, revision = 2)

    private val nativeAccess = PlayerEditAccess("first", 1, 2, canFavorite = true, assistantEnabled = true)

    @Test fun nativeLeafSelectionsExposeTheSameIdsAsExplicitExpansionWithoutChangingTheOriginalPage() {
        val occupied = listOf("controls", "cover", "controls_1.favorite", "controls_1.transport", "lyrics").map { ExperienceComponent(it, "album_shelf") }
        val snapshot = initial.copy(layout = ExperienceLayout(mapOf(ExperiencePage.LIBRARY to occupied)))
        val native = defaultPlayerExperienceComponents(false)
        session.show(player, "player", native, false, snapshot.revision, playerAccess = nativeAccess)
        val before = session.project(snapshot)
        val composite = before.editableInstances.single { it.type == "play_controls" }
        for (leaf in listOf(PlayerLeaf.Previous, PlayerLeaf.Play, PlayerLeaf.Next, PlayerLeaf.Favorite)) {
            val target = checkNotNull(snapshot.layout.nativePlayerLeaf(leaf))
            assertFalse(session.selectComponent(player, target.copy(parentId = "wrong"), snapshot))
            assertTrue(session.selectComponent(player, target, snapshot))
            assertEquals(target, session.selectedComponent.value)
            val view = session.project(snapshot)
            assertEquals("native_default", view.describe().getString("layoutMode"))
            assertTrue(view.describe().getBoolean("nativeSelection"))
            assertEquals(target, view.selectableInstance(target.id))
        }
        val view = session.project(snapshot)
        assertFalse(view.displayedInstances.any { it.type in setOf("row", "column", "lyrics") })
        val expandedLyrics = view.editableInstances.single { it.type == "lyrics" }
        val hidden = inspectExperienceInstance(view.describe(), expandedLyrics.id).body.getJSONObject("instance")
        assertFalse(hidden.getBoolean("visible"))
        assertEquals("on_first_edit", hidden.getString("hiddenReason"))
        val favorite = requireNotNull(session.selectedComponent.value)
        val play = view.editableInstances.single { it.type == PlayerLeaf.Play.type }
        val move = """{"op":"move","id":"${favorite.id}","parentId":"${play.parentId}","afterId":"${play.id}"}"""
        val normal = JSONArray("[$move]")
        val explicit = JSONArray("""[{"op":"expand","id":"${composite.id}"},$move]""")
        val result = catalog.editLayout(snapshot.layout, player, view.baselineFor(normal), normal) as ExperienceEdit.Applied
        assertEquals(result, catalog.editLayout(snapshot.layout, player, view.baselineFor(explicit), explicit))
        assertEquals(
            play.parentId,
            result.layout.pages
                .getValue(player)
                .single { it.id == favorite.id }
                .parentId,
        )
        assertEquals(occupied, result.layout.pages[ExperiencePage.LIBRARY])
        assertNull(catalog.projectCustomPlayer(snapshot.layout))
        session.clearSelection()
        assertEquals(before.editableInstances, session.project(snapshot).editableInstances)
        assertFalse(session.project(snapshot).describe().has("nativeSelection"))
    }

    @Test fun nativeLyricsViewKeepsItsRealVisibleNodesAndLimitsDirectSelectionToSupportedControls() {
        val occupied = listOf("controls", "lyrics", "controls_1.play").map { ExperienceComponent(it, "album_shelf") }
        val layout = ExperienceLayout(mapOf(ExperiencePage.LIBRARY to occupied))
        val snapshot = initial.copy(layout = layout)
        val stockLyrics = ExperiencePageDefaults(lyricsVisible = true).stock(player, layout)
        session.show(player, "player", stockLyrics, false, snapshot.revision, playerAccess = nativeAccess)
        val play = requireNotNull(layout.nativePlayerLeaf(PlayerLeaf.Play))
        assertTrue(session.selectComponent(player, play, snapshot))
        val view = session.project(snapshot)
        assertTrue(view.displayedInstances.none { it.type == "row" || it.type == "column" })
        assertEquals("lyrics_1", view.displayedInstances.single { it.type == "lyrics" }.id)
        assertEquals("controls_1.play_1", view.selectableInstance(play.id)?.id)
        for (leaf in listOf(PlayerLeaf.Title, PlayerLeaf.Timeline, PlayerLeaf.Queue, PlayerLeaf.Translation)) {
            assertNull(layout.nativePlayerLeaf(leaf))
            assertFalse(session.selectComponent(player, view.displayedInstances.single { it.type == leaf.type }, snapshot))
        }
        assertEquals(play, session.selectedComponent.value)
        val lyricsOnly = layout.copy(pages = layout.pages + (ExperiencePage.SHELL to layout.shell.filterNot { it.type == "player_cover" }))
        assertTrue(ExperiencePageDefaults().stock(player, lyricsOnly).any { it.type == "lyrics" })
    }

    @Test fun nativePlayerSelectionExpiresOnMediaPermissionVisitOrUnappliedRevisionChanges() {
        val native = defaultPlayerExperienceComponents(false)
        val favorite = checkNotNull(initial.layout.nativePlayerLeaf(PlayerLeaf.Favorite))

        fun show(access: PlayerEditAccess) = session.show(player, "player", native, false, initial.revision, playerAccess = access)
        show(nativeAccess)
        val unselectedVisit = session.visit
        show(nativeAccess.copy(songId = "another"))
        assertEquals(unselectedVisit, session.visit)
        show(nativeAccess)
        for (newAccess in listOf(nativeAccess.copy(songId = "second"), nativeAccess.copy(mediaSelectionRevision = 2), nativeAccess.copy(account = 4), nativeAccess.copy(canFavorite = false), nativeAccess.copy(assistantEnabled = false))) {
            show(nativeAccess)
            assertTrue(session.selectComponent(player, favorite, initial))
            val originalVisit = session.visit
            assertFalse(session.playerCurrent(newAccess))
            show(newAccess)
            assertTrue(session.visit > originalVisit)
            assertNull(session.selectedComponent.value)
            assertFalse(session.project(initial).describe().has("nativeSelection"))
            if (!newAccess.canFavorite || !newAccess.assistantEnabled) assertFalse(session.selectComponent(player, favorite, initial))
        }
        show(nativeAccess)
        assertTrue(session.selectComponent(player, favorite, initial))
        assertNull(session.reconcileSelection(initial.copy(revision = initial.revision + 1)))
        assertFalse(session.selectComponent(player, favorite, initial.copy(readOnly = true)))
        val explicit = initial.copy(layout = ExperienceLayout(mapOf(player to listOf(ExperienceComponent("legacy", "play_controls")))))
        assertFalse(session.selectComponent(player, favorite, explicit))
        assertNull(explicit.layout.nativePlayerLeaf(PlayerLeaf.Favorite))
    }

    @Test
    fun groupReportsUseTheVisibleSurfaceRouteAndRevisionAndRetainTheResolvedStyle() {
        val row = ExperienceComponent("controls", "row", mapOf("gap" to "compact", "sectionGap" to "spacious", "surface" to "card"))
        val snapshot = initial.copy(layout = ExperienceLayout(mapOf(player to listOf(row, cover.copy(parentId = row.id)))))
        session.show(player, "player", stock, false, snapshot.revision)

        fun measurements() = session.measuredGroups(session.project(snapshot), snapshot.revision)
        session.reportGroupLayout(ExperiencePage.LIBRARY, snapshot.revision, row.id, 9, 12, "player")
        session.reportGroupLayout(player, snapshot.revision - 1, row.id, 9, 12, "player")
        session.reportGroupLayout(player, snapshot.revision, row.id, 9, 12, "other")
        assertEquals(0, measurements().length())
        session.reportGroupLayout(player, snapshot.revision, row.id, 2, 8, "player")
        val measured = measurements().getJSONObject(row.id)
        assertEquals(2, measured.getInt("lines"))
        assertEquals(8, measured.getInt("gapDp"))
        assertEquals(32, measured.getInt("sectionGapDp"))
        assertEquals("solid", measured.getString("surface"))
        session.show(player, "another-player-route", stock, false, snapshot.revision)
        assertEquals(0, measurements().length())
    }

    @Test
    fun offscreenFirstEditsUseTheSameNativeViewModesAndRetainBothFavoriteSources() {
        val defaults = ExperiencePageDefaults(localAlbumShelf = false, lyricsVisible = true, favoriteSource = "local")
        val library = ExperiencePage.LIBRARY
        val favorites = ExperiencePage.FAVORITES
        session.show(ExperiencePage.SETTINGS, "settings", emptyList(), false, initial.revision, defaults)
        val away = session.project(initial, favorites)
        assertFalse(away.displayedInstances.any { it.type == "favorite_artwork" })
        assertTrue(away.editableInstances.any { it.type == "favorite_artwork" })
        assertTrue(session.project(initial, library).editableInstances.isEmpty())
        assertTrue(session.project(initial, player).editableInstances.any { it.type == "lyrics" })
        session.show(favorites, "favorites", defaults.stock(favorites, initial.layout), false, initial.revision, defaults)
        assertEquals(away.editableInstances, session.project(initial).editableInstances)
        assertEquals(away.displayedInstances, session.project(initial).displayedInstances)
    }

    @Test
    fun selectionRequiresThePresentedRevisionAndTheExactEditableInstance() {
        session.show(player, "player", stock, stockOnly = false, revision = initial.revision)
        assertFalse(session.selectComponent(ExperiencePage.LIBRARY, cover, initial))
        assertFalse(session.selectComponent(player, cover.copy(properties = mapOf("size" to "small")), initial))
        assertFalse(session.selectComponent(player, cover, initial.copy(readOnly = true)))
        val later = initial.copy(revision = 3)
        assertFalse(session.selectComponent(player, cover, later))
        assertNull(session.selectedComponent.value)

        session.show(player, "player", stock, stockOnly = false, revision = later.revision)
        assertTrue(session.selectComponent(player, cover, later))
        assertEquals(cover, session.selectedComponent.value)
        session.clearSelection()
        assertNull(session.selectedComponent.value)
    }

    @Test
    fun selectionUsesTheLatestPropertiesAndClearsAfterRemovalOrNavigation() {
        session.show(player, "player", stock, stockOnly = false, revision = initial.revision)
        assertTrue(session.selectComponent(player, cover, initial))
        val visit = session.visit

        val smallCover = cover.copy(properties = mapOf("size" to "small"))
        val configured = initial.copy(revision = 3, layout = ExperienceLayout(mapOf(player to listOf(smallCover))))
        assertEquals(smallCover, session.reconcileSelection(configured))
        assertEquals(smallCover, session.selectedComponent.value)
        assertEquals(visit, session.visit)
        val removed = configured.copy(revision = 4, layout = ExperienceLayout(mapOf(player to emptyList())))
        assertNull(session.reconcileSelection(removed))
        assertNull(session.reconcileSelection(configured))

        session.show(player, "player", stock, stockOnly = false, revision = configured.revision)
        assertTrue(session.selectComponent(player, smallCover, configured))
        session.show(ExperiencePage.SETTINGS, "settings", emptyList(), stockOnly = false, revision = configured.revision)
        session.show(player, "player", stock, stockOnly = false, revision = configured.revision)
        assertTrue(session.visit > visit)
        assertNull(session.reconcileSelection(configured))
    }

    @Test
    fun hidingASelectedSourceClearsSelectionAndPreservesTheStoredEditTarget() {
        val library = ExperiencePage.LIBRARY
        val shelf = ExperienceComponent("shelf", "album_shelf", mapOf("source" to "local"))
        val layout = ExperienceLayout(mapOf(library to listOf(shelf)))
        val shown = initial.copy(layout = layout)
        session.show(library, "local", emptyList(), stockOnly = false, revision = shown.revision)
        assertTrue(session.selectComponent(library, shelf, shown))

        val hidden = shown.copy(layout = layout.copy(hiddenSources = setOf("local")), revision = shown.revision + 1)
        assertNull(session.reconcileSelection(hidden))
        val projection = session.project(hidden)
        assertTrue(projection.displayedInstances.isEmpty())
        assertEquals(listOf(shelf), projection.editableInstances)
        assertNull(session.selectedComponent.value)
    }

    @Test
    fun fixedComponentsAndUnavailablePlaceholdersCannotBeSelected() {
        val library = ExperiencePage.LIBRARY
        val native = ExperienceComponent("library", "native_library")
        val shelf = ExperienceComponent("shelf", "album_shelf")
        session.show(library, "local", listOf(native), stockOnly = false, revision = initial.revision)
        assertFalse(session.selectComponent(library, native, initial))
        session.show(library, "local", listOf(shelf), stockOnly = true, revision = initial.revision)
        assertFalse(session.selectComponent(library, shelf, initial))

        val unavailable = ExperienceComponent("duration", "track_duration")
        val saved = initial.copy(layout = ExperienceLayout(mapOf(player to listOf(unavailable))))
        session.show(player, "player", stock, stockOnly = false, revision = saved.revision)
        assertFalse(session.selectComponent(player, unavailable, saved))
        assertFalse(session.selectComponent(player, unavailable.copy(type = "unavailable"), saved))
        assertEquals(listOf(unavailable), session.project(saved).editableInstances)
    }

    @Test
    fun hidingTheOnlyLyricsSourceHidesTheEmptyControlsRowButKeepsTheSavedInputs() {
        val lyrics = ExperienceComponent("words", "lyrics", mapOf("source" to "local"))
        val controls = ExperienceComponent("controls", "play_controls")
        val components = listOf(controls, lyrics)
        val layout = playerLayout(components, "player_content", "player_lyrics_toggle", "player_lyrics", "player_close")
        session.show(player, "player", stock, stockOnly = false, revision = initial.revision)

        val hidden = layout.copy(hiddenSources = setOf("local"))
        val inspected = session.project(initial.copy(layout = hidden))
        assertTrue(inspected.displayedInstances.isEmpty())
        assertEquals(components, inspected.editableInstances)
        assertEquals(0, inspected.describe().getJSONArray("instances").length())
        assertEquals("player_header", inspected.describe().getJSONArray("fixedControls").getString(1))

        // The legacy lyrics item keeps its source property and unavailable row when visible.
        val shown = session.project(initial.copy(layout = layout))
        assertEquals(listOf(lyrics), shown.displayedInstances)
        assertFalse(
            shown
                .describe()
                .getJSONArray("instances")
                .getJSONObject(0)
                .getBoolean("renderable"),
        )
        assertEquals(-1, catalog.projectCustomPlayer(layout)?.lyricsIndex)
        assertNull(shown.selectableInstance(lyrics.id))
    }

    @Test
    fun customProjectionKeepsOrderAndUsesTheFinalLyricsIndex() {
        val duration = ExperienceComponent("future", "track_duration")
        val lyrics = ExperienceComponent("words", "lyrics")
        val localAction = ExperienceComponent("local-action", "action_button", binding = SHUFFLE_LOCAL_FAVORITES)
        val controls = ExperienceComponent("controls", "play_controls")
        val components = listOf(cover, localAction, controls, lyrics, duration)
        val layout = playerLayout(components, "player_content", "player_lyrics", "player_transport", "player_next")
        session.show(player, "player", stock, stockOnly = false, revision = initial.revision)
        val shown = initial.copy(layout = layout)
        assertTrue(session.selectComponent(player, localAction, shown))

        val hidden = layout.copy(hiddenSources = setOf("local"))
        val snapshot = shown.copy(layout = hidden)
        val inspected = session.project(snapshot)
        val rendered = requireNotNull(catalog.projectCustomPlayer(hidden))
        assertEquals(listOf(controls, lyrics, duration), inspected.displayedInstances)
        assertEquals(inspected.displayedInstances, rendered.instances.map { it.component })
        assertEquals(1, rendered.lyricsIndex)
        assertNull(session.reconcileSelection(snapshot))
        assertEquals(components, inspected.editableInstances)
        assertEquals(listOf(localAction, controls, lyrics, duration), session.project(shown).displayedInstances)

        val withoutContent = playerLayout(components, "player_lyrics", "player_transport", "player_next")
        assertTrue(session.project(shown.copy(layout = withoutContent)).displayedInstances.isEmpty())
        assertTrue(requireNotNull(catalog.projectCustomPlayer(withoutContent)).instances.isEmpty())
    }

    @Test
    fun nativePlayerKeepsItsArtworkLyricsToggleAndNativeBrowseRemainsReadOnly() {
        val controls = ExperienceComponent("controls", "play_controls")
        val nativeStock = listOf(cover, controls)
        val layout = playerLayout(emptyList(), "player_content", "player_cover", "player_lyrics", "player_lyrics_toggle")
        val native = initial.copy(layout = layout.copy(pages = layout.pages - player))
        session.show(player, "player", nativeStock, stockOnly = false, revision = native.revision)
        val defaultPage = session.project(native)
        assertEquals(nativeStock, defaultPage.displayedInstances)
        assertEquals(nativeStock, defaultPage.editableInstances)
        assertEquals("native_default", defaultPage.describe().getString("layoutMode"))
        assertNull(catalog.projectCustomPlayer(native.layout))

        val library = ExperiencePage.LIBRARY
        val stock = listOf(ExperienceComponent("library", "native_library"))
        session.show(library, "library", stock, stockOnly = true, revision = initial.revision)
        val browsed = session.project(initial)
        assertEquals(stock, browsed.displayedInstances)
        assertTrue(browsed.editableInstances.isEmpty())
        assertEquals("native_browse", browsed.describe().getString("layoutMode"))
        assertEquals("return_to_custom_library", browsed.describe().getJSONArray("fixedControls").getString(1))
    }

    private fun playerLayout(
        components: List<ExperienceComponent>,
        vararg controls: String,
    ) = ExperienceLayout(mapOf(player to components, ExperiencePage.SHELL to controls.map { ExperienceComponent(it, it) }))
}
