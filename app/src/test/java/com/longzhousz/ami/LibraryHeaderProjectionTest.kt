package com.longzhousz.ami

import com.longzhousz.ami.core.experience.ExperienceCatalog
import com.longzhousz.ami.core.experience.ExperienceDocument
import com.longzhousz.ami.core.experience.ExperienceEdit
import com.longzhousz.ami.core.experience.ExperienceLayout
import com.longzhousz.ami.core.experience.ExperiencePage
import com.longzhousz.ami.core.experience.ExperiencePageProjection
import com.longzhousz.ami.core.experience.editLayout
import com.longzhousz.ami.core.experience.libraryHeader
import com.longzhousz.ami.core.experience.libraryViewBeforeSources
import com.longzhousz.ami.data.ExperienceStore
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LibraryHeaderProjectionTest {
    private val catalog = ExperienceCatalog()
    private val shell = ExperiencePage.SHELL
    private val source = "source_switch"
    private val view = "library_mode"

    @Test
    fun offscreenPresetsKeepBothAnchorsWhileSingleSourceHidesTheSwitcher() {
        val layout = edit(ExperienceLayout(), """{"op":"move","id":"$view","beforeId":"$source"}""")
        val reversed = layout.libraryHeader(nativeLocalHome = true)
        assertEquals(listOf(view, source), reversed.controls.map { it.id })
        assertEquals(listOf(source, view), reversed.controls.map { it.anchorId })
        assertTrue(layout.libraryViewBeforeSources())
        val wire = reversed.toJson()
        assertEquals("shell", wire.getString("area"))
        assertEquals("native_local_library", wire.getString("scope"))
        assertTrue(wire.getJSONArray("controls").getJSONObject(0).getBoolean("visible"))

        val singleSource = layout.copy(hiddenSources = setOf("netease"))
        val controls = singleSource.libraryHeader(true).controls
        assertTrue(controls[0].visible)
        assertEquals("single_source", controls[1].hiddenReason)
        assertTrue(controls.all { it.anchorId == null && it.restoreId == null })
        assertFalse(singleSource.libraryViewBeforeSources())
        assertTrue(singleSource.copy(hiddenSources = emptySet()).libraryViewBeforeSources())

        val collapsed = layout.libraryHeader(false).controls
        assertTrue(collapsed.all { it.hiddenReason == "header_collapsed" && !it.visible })
        assertEquals(listOf(source, view), collapsed.map { it.anchorId })

        val offscreen = layout.libraryHeader(null).controls
        assertTrue(offscreen.all { it.hiddenReason == "different_surface" && !it.visible })
        assertEquals(listOf(source, view), offscreen.map { it.anchorId })
        assertTrue(
            layout
                .copy(hiddenSources = setOf("local"))
                .libraryHeader(true)
                .controls
                .none { it.visible },
        )
    }

    @Test
    fun shellDetailAndIndexShareNativeVisibilityAndKeepSelectorsUsedOnOtherPages() {
        fun assertReported(
            layout: ExperienceLayout,
            presence: Boolean?,
            id: String,
            reason: String? = null,
        ) {
            val shellView = ExperiencePageProjection(catalog, shell, layout, layout.shell, false, nativeLibraryHeaderVisible = presence)
            assertEquals(reason == null, shellView.displayedInstances.any { it.id == id })
            val page = shellView.describe()
            val detail = inspectExperienceInstance(page, id).body.getJSONObject("instance")
            val index = JSONObject(page.modelPageData(1)).getJSONObject("pageData").getJSONArray("editableInstances")
            val entry = (0 until index.length()).map(index::getJSONObject).single { it.getString("id") == id }
            assertTrue(detail.getBoolean("editable"))
            for (node in listOf(detail, entry)) {
                assertEquals(reason == null, node.optBoolean("visible", true))
                assertEquals(reason, node.opt("hiddenReason"))
            }
        }

        val layout = ExperienceLayout()
        for (id in listOf(source, view)) {
            assertReported(layout, true, id)
            assertReported(layout, false, id, "header_collapsed")
            assertReported(layout, null, id)
        }
        val localOnly = layout.copy(hiddenSources = setOf("netease"))
        for (presence in listOf(true, false, null)) assertReported(localOnly, presence, source, "single_source")
        assertReported(localOnly, true, view)
        val cloudOnly = layout.copy(hiddenSources = setOf("local"))
        assertReported(cloudOnly, null, source, "source_hidden")
        assertReported(cloudOnly, null, view)
    }

    @Test
    fun oldEmptyShellCanRestoreEachControlAndOnlyPresentControlsHaveInstanceIds() {
        val old = """{"version":2,"activeId":"empty","saved":[{"id":"empty","name":"空白","pages":{"shell":[]},"hiddenSources":[]}]}"""
        val empty =
            ExperienceDocument
                .decode(old)
                .saved
                .single()
                .layout
        val projection = empty.libraryHeader(true)
        assertEquals(listOf(source, view), projection.controls.map { it.restoreId })
        assertTrue(projection.controls.all { it.id == null && it.anchorId == null && it.hiddenReason == "removed" })
        assertEquals(listOf("ami_assistant"), empty.shell.map { it.id })

        val restored = edit(empty, """{"op":"add","id":"$view","type":"$view"},{"op":"add","id":"$source","type":"$source"}""")
        assertTrue(restored.libraryViewBeforeSources())
        val removed = edit(restored, """{"op":"remove","id":"$view"}""")
        assertFalse(removed.libraryViewBeforeSources())
        val items = removed.libraryHeader(true).controls
        assertEquals(listOf(source, null), items.map { it.id })
        assertEquals(view, items.last().restoreId)
        assertNull(items.first().anchorId)
        val readded = edit(removed, """{"op":"add","id":"$view","type":"$view"}""")
        assertEquals(listOf(source, view), readded.libraryHeader(true).controls.map { it.id })
    }

    @Test(timeout = 10000)
    fun previewCancelUndoAndSaveShareOneShellMoveAndPreserveOldContentWithTheSameId() =
        runBlocking {
            val old = """{"version":1,"activeId":"old","saved":[{"id":"old","name":"旧曲库","pages":{"library":[{"id":"$view","type":"album_shelf","properties":{}}]}}]}""".toByteArray()
            var bytes = old
            val store = ExperienceStore({ bytes }, { bytes = it })

            suspend fun open() = ExperienceStateHolder(this, catalog, store).also { holder -> holder.state.first { it.ready } }

            val holder = open()
            val initial = holder.state.value
            val original = initial.layout
            assertFalse(original.libraryViewBeforeSources())
            assertFalse(shell in original.pages)
            val nodes = original.libraryHeader(true).controls
            val target = nodes.single { it.type == view }
            val operations = JSONArray("""[{"op":"move","id":"${target.id}","beforeId":"${target.anchorId}"}]""")

            suspend fun move(preview: Boolean) = holder.edit(shell, emptyList(), holder.state.value.revision, operations, preview)
            assertEquals("stale_page", holder.edit(shell, emptyList(), initial.revision, operations, true) { false }.code)
            assertEquals(initial, holder.state.value)
            assertEquals("preview_applied", move(true).code)
            val preview = holder.state.value
            assertEquals(initial.revision + 1, preview.revision)
            assertTrue(preview.layout.libraryViewBeforeSources())
            assertEquals(original.pages[ExperiencePage.LIBRARY], preview.layout.pages[ExperiencePage.LIBRARY])
            assertEquals("stale_revision", holder.edit(shell, emptyList(), initial.revision, operations, true).code)
            assertEquals("preview_cancelled", holder.cancelPreview(preview.revision).code)
            assertEquals(original, holder.state.value.layout)
            assertEquals("layout_updated", move(false).code)
            assertEquals("layout_undone", holder.undo(holder.state.value.revision).code)
            assertEquals(original, holder.state.value.layout)
            assertEquals(original, open().state.value.layout)
            assertArrayEquals(old, bytes)

            assertEquals("preview_applied", move(true).code)
            assertEquals("experience_saved", holder.save(null, holder.state.value.revision).code)
            val saved = open().state.value
            assertEquals("old", saved.activeId)
            assertEquals(preview.layout, saved.layout)
        }

    private fun edit(
        layout: ExperienceLayout,
        operations: String,
    ): ExperienceLayout = (catalog.editLayout(layout, shell, emptyList(), JSONArray("[$operations]")) as ExperienceEdit.Applied).layout
}
