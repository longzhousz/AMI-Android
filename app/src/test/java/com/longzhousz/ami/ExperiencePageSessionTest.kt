package com.longzhousz.ami

import com.longzhousz.ami.core.experience.ExperienceCatalog
import com.longzhousz.ami.core.experience.ExperienceComponent
import com.longzhousz.ami.core.experience.ExperienceLayout
import com.longzhousz.ami.core.experience.ExperienceLayoutState
import com.longzhousz.ami.core.experience.ExperiencePage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExperiencePageSessionTest {
    private val session = ExperiencePageSession(ExperienceCatalog())
    private val player = ExperiencePage.PLAYER
    private val cover = ExperienceComponent("cover", "cover", mapOf("size" to "large"))
    private val stock = listOf(cover)
    private val initial = ExperienceLayoutState(ready = true, revision = 2)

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
}
