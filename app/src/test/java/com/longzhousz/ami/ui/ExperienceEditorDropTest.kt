package com.longzhousz.ami.ui

import com.longzhousz.ami.core.experience.*
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ExperienceEditorDropTest {
    private val page = ExperiencePage.PLAYER
    private val headings = ExperienceComponent("heading", "column")
    private val favorite = ExperienceComponent("favorite", "favorite_toggle", parentId = headings.id)
    private val row = ExperienceComponent("controls", "row")
    private val play = ExperienceComponent("play", "play_pause", parentId = row.id)
    private val nodes = listOf(headings, favorite, row, play)

    @Test fun measuredLowerHalfMovesFavoriteAfterPlayInADifferentGroup() {
        val destination = requireNotNull(editorDropAt(page, nodes, favorite, play, offset = 136, height = 124, pointerY = 242f))
        val operation = destination.move(favorite.id)
        val edited = ExperienceCatalog().editLayout(ExperienceLayout(mapOf(page to nodes)), page, emptyList(), JSONArray().put(operation)) as ExperienceEdit.Applied
        val members =
            edited.layout.pages
                .getValue(page)
                .filter { it.parentId == row.id }
        assertEquals(listOf(play.id, favorite.id), members.map { it.id })
        assertEquals(EditorDropSide.Before, editorDropAt(page, nodes, favorite, play, 136, 124, 150f)?.side)
        assertNull(editorDropAt(page, nodes, favorite, play, 136, 124, 260f))
    }

    @Test fun groupCenterAcceptsMembersAndGroupEdgesUseTheParent() {
        val empty = nodes.filterNot { it == play }
        val inside = requireNotNull(editorDropAt(page, empty, favorite, row, 160, 80, 200f))
        assertEquals(row.id, inside.move(favorite.id).getString("parentId"))
        assertEquals(EditorDropSide.Inside, inside.side)
        val outside = requireNotNull(editorDropAt(page, empty, favorite, row, 160, 80, 166f))
        assertEquals(ExperienceLimits.ROOT, outside.move(favorite.id).getString("parentId"))
        assertEquals(row.id, outside.move(favorite.id).getString("beforeId"))
    }

    @Test fun invalidDropsCannotEnterDescendantsOrExceedDepthOrNestAnAlbumShelf() {
        assertNull(editorDropAt(page, nodes, headings, favorite, 0, 96, 90f))
        assertNull(editorDropAt(page, nodes, favorite, favorite, 0, 96, 90f))
        val nested = ExperienceComponent("nested", "row", parentId = row.id)
        val deep = ExperienceComponent("deep", "column", parentId = nested.id)
        assertNull(editorDropAt(page, nodes + nested + deep, headings, deep, 0, 96, 48f))
        val shelf = ExperienceComponent("albums", "album_shelf")
        val action = ExperienceComponent("shuffle", "action_button", parentId = row.id)
        assertNull(editorDropAt(ExperiencePage.LIBRARY, listOf(shelf, row, action), shelf, action, 0, 96, 90f))
    }
}
