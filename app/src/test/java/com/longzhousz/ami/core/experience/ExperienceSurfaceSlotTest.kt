package com.longzhousz.ami.core.experience

import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ExperienceSurfaceSlotTest {
    private val page = ExperiencePage.FAVORITES
    private val catalog = ExperienceCatalog()

    @Test fun firstEditFromLocalFavoritePageKeepsTheHiddenCloudWallAndItsScope() {
        val stock = defaultSurfaceComponents(page)
        val layout = ExperienceLayout()
        val local = ExperiencePageProjection(catalog, page, layout, stock, false, "local")
        assertFalse(local.displayedInstances.any { it.type == "favorite_artwork" })
        assertTrue(local.editableInstances.any { it.type == "favorite_artwork" })
        val edit = catalog.editLayout(layout, page, local.editableInstances, JSONArray("""[{"op":"move","id":"favorite_heading","afterId":"favorite_songs"}]""")) as ExperienceEdit.Applied
        for (source in listOf("local", "netease")) {
            val projected = ExperiencePageProjection(catalog, page, edit.layout, stock, false, source)
            assertEquals(edit.layout.surfaceSlots(page, source), projected.displayedInstances)
            assertEquals(source == "netease", projected.displayedInstances.any { it.type == "favorite_artwork" })
            assertEquals("favorite_heading", projected.displayedInstances.last().type)
        }
    }

    @Test fun explicitWallScopePermitsLocalArtworkWithoutChangingSourceVisibility() {
        val stock = defaultSurfaceComponents(page)
        val edit = catalog.editLayout(ExperienceLayout(), page, stock, JSONArray("""[{"op":"configure","id":"favorite_artwork","properties":{"scope":"local"}}]""")) as ExperienceEdit.Applied
        assertTrue(edit.layout.showsSlot(page, "favorite_artwork", "local"))
        assertFalse(edit.layout.showsSlot(page, "favorite_artwork", "netease"))
        assertFalse(edit.layout.copy(hiddenSources = setOf("local")).showsSlot(page, "favorite_artwork", "local"))
    }
}
