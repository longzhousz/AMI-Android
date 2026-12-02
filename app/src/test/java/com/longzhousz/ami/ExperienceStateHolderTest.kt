package com.longzhousz.ami

import com.longzhousz.ami.core.experience.ExperienceCatalog
import com.longzhousz.ami.core.experience.ExperienceComponent
import com.longzhousz.ami.core.experience.ExperienceDocument
import com.longzhousz.ami.core.experience.ExperienceOutcome
import com.longzhousz.ami.core.experience.ExperiencePage
import com.longzhousz.ami.core.experience.PlayerLeaf
import com.longzhousz.ami.core.experience.defaultPlayerExperienceComponents
import com.longzhousz.ami.core.experience.nativePlayerLeaf
import com.longzhousz.ami.data.ExperienceStore
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class ExperienceStateHolderTest {
    private val library = ExperiencePage.LIBRARY
    private val player = ExperiencePage.PLAYER
    private val baseline = listOf(ExperienceComponent("shelf", "album_shelf", mapOf("source" to "local", "cover" to "compact")))

    @Test(timeout = 10000)
    fun firstEditFromTheNativePlayerIsOneUndoableAtomicOperationAndOnlySaveSurvivesRestart() =
        runBlocking {
            val disk = Disk()
            val catalog = ExperienceCatalog()
            val holder = open(disk, catalog)
            val session = ExperiencePageSession(catalog)
            val defaults = defaultPlayerExperienceComponents(false)
            val access = PlayerEditAccess("track", 1, 1, canFavorite = true, assistantEnabled = true)

            fun show() = session.show(player, "player", defaults, false, holder.revision(), playerAccess = access)

            fun select() {
                show()
                val favorite =
                    requireNotNull(
                        holder.state.value.layout
                            .nativePlayerLeaf(PlayerLeaf.Favorite),
                    )
                assertTrue(session.selectComponent(player, favorite, holder.state.value))
            }
            val move = """{"op":"move","id":"controls.favorite","parentId":"controls.transport","afterId":"controls.play"}"""

            suspend fun edit(
                ops: String,
                preview: Boolean,
            ): ExperienceOutcome {
                val operations = JSONArray(ops)
                val baseline = session.project(holder.state.value).baselineFor(operations)
                return holder.edit(player, baseline, holder.revision(), operations, preview)
            }
            val initial = holder.state.value
            select()
            assertEquals(initial, holder.state.value)
            val bad = """[$move,{"op":"configure","id":"controls.transport","properties":{"gap":"invalid"}}]"""
            assertEquals(ExperienceOutcome("invalid_properties", false, 1, "controls.transport"), edit(bad, true))
            assertEquals(initial, holder.state.value)
            assertTrue(edit("[$move]", true).ok)
            assertEquals(initial.revision + 1, holder.revision())
            val previewed = holder.state.value.layout
            val transport =
                previewed.pages
                    .getValue(player)
                    .filter { it.parentId == "controls.transport" }
                    .map { it.id }
            assertEquals("controls.favorite", transport[transport.indexOf("controls.play") + 1])
            assertEquals(initial.layout, open(disk).state.value.layout)
            assertTrue(holder.cancelPreview(holder.revision()).ok)
            assertEquals(initial.layout, holder.state.value.layout)
            assertNull(session.reconcileSelection(holder.state.value))
            assertEquals(0, disk.attempts.get())

            select()
            assertTrue(edit("[$move]", false).ok)
            assertTrue(holder.undo(holder.revision()).ok)
            assertEquals(initial.layout, holder.state.value.layout)
            select()
            assertTrue(edit("[$move]", false).ok)
            assertTrue(holder.save("原生调位", holder.revision()).ok)
            assertEquals(previewed, open(disk).state.value.layout)
            assertEquals(1, disk.attempts.get())
        }

    @Test(timeout = 10000)
    fun badEditsAndAStaleGuardKeepTheStateAndRevision() =
        runBlocking {
            val disk = Disk()
            val holder = open(disk)
            val initial = holder.state.value
            val badBatch =
                JSONArray(
                    """
                    [
                      {"op":"remove","id":"shelf"},
                      {"op":"add","id":"qq","type":"album_shelf","properties":{"source":"qq"}}
                    ]
                    """.trimIndent(),
                )
            assertEquals(ExperienceOutcome("invalid_properties", false, 1, "qq"), holder.edit(library, baseline, initial.revision, badBatch, preview = false))
            assertEquals(initial, holder.state.value)
            var checks = 0
            val result = holder.edit(library, baseline, initial.revision, largeCover(), preview = false) { ++checks == 1 }
            assertEquals(ExperienceOutcome("stale_page", false), result)
            assertEquals(initial, holder.state.value)
            assertEquals(0, disk.attempts.get())
        }

    @Test(timeout = 10000)
    fun aRepeatedRevisionOnlyAppliesOneOfTwoConcurrentEdits() =
        runBlocking {
            val holder = open(Disk())
            val revision = holder.state.value.revision
            val first = async(Dispatchers.Default) { holder.edit(library, baseline, revision, largeCover(), preview = false) }
            val second = async(Dispatchers.Default) { holder.edit(library, baseline, revision, clearPage(), preview = false) }
            val results = awaitAll(first, second).toSet()
            assertEquals(setOf(ExperienceOutcome("layout_updated", true), ExperienceOutcome("stale_revision", false)), results)
            assertEquals(revision + 1, holder.state.value.revision)
        }

    @Test(timeout = 10000)
    fun aPreviewGroupRestoresItsDraftAndKeepsThePreviousUndo() =
        runBlocking {
            val disk = Disk()
            val holder = open(disk)
            assertTrue(holder.edit(library, baseline, holder.revision(), largeCover(), preview = false).ok)
            val draft = holder.state.value.layout
            assertTrue(holder.edit(library, baseline, holder.revision(), clearPage(), preview = true).ok)
            assertEquals(
                emptyList<ExperienceComponent>(),
                holder.state.value.layout.pages
                    .getValue(library),
            )
            val add = JSONArray("""[{"op":"add","id":"favorites","type":"action_button","binding":"shuffle_local_favorites"}]""")
            assertEquals(ExperienceOutcome("preview_applied", true), holder.edit(library, baseline, holder.revision(), add, preview = false))
            assertTrue(holder.state.value.previewing)
            assertEquals(ExperienceOutcome("preview_cancelled", true), holder.cancelPreview(holder.revision()))
            assertEquals(draft, holder.state.value.layout)
            assertFalse(holder.state.value.previewing)
            assertTrue(holder.state.value.canUndo)

            assertTrue(holder.edit(library, baseline, holder.revision(), clearPage(), preview = true).ok)
            assertTrue(holder.undo(holder.revision()).ok)
            assertEquals(draft, holder.state.value.layout)
            assertTrue(holder.undo(holder.revision()).ok)
            assertTrue(
                holder.state.value.layout.pages
                    .isEmpty(),
            )
            assertFalse(holder.state.value.dirty)
            assertFalse(holder.state.value.canUndo)
            assertEquals(0, disk.attempts.get())
        }

    @Test(timeout = 10000)
    fun deletingAnotherExperiencePreservesPreviewUndoAndTheSavedSelection() =
        runBlocking {
            val disk = Disk()
            val holder = open(disk)
            assertTrue(holder.save("other", holder.revision()).ok)
            val other = requireNotNull(holder.state.value.activeId)
            assertTrue(holder.save("current", holder.revision()).ok)
            val current = requireNotNull(holder.state.value.activeId)
            val original = holder.state.value.layout
            assertTrue(holder.edit(library, baseline, holder.revision(), largeCover(), preview = false).ok)
            val draft = holder.state.value.layout
            assertTrue(holder.edit(library, baseline, holder.revision(), clearPage(), preview = true).ok)
            val before = holder.state.value

            assertTrue(holder.deleteSaved(other, before.revision).ok)
            assertEquals(before.copy(saved = before.saved.filter { it.id == current }, revision = before.revision + 1), holder.state.value)
            val restarted = open(disk)
            assertEquals(current, restarted.state.value.activeId)
            assertEquals(
                listOf(current),
                restarted.state.value.saved
                    .map { it.id },
            )
            assertEquals(original, restarted.state.value.layout)
            assertTrue(holder.cancelPreview(holder.revision()).ok)
            assertEquals(draft, holder.state.value.layout)
            assertTrue(holder.undo(holder.revision()).ok)
            assertEquals(original, holder.state.value.layout)
        }

    @Test(timeout = 10000)
    fun deletingCurrentReturnsToDefaultOnlyAfterTheGuardedWriteSucceeds() =
        runBlocking {
            val disk = Disk()
            val holder = open(disk)
            assertTrue(holder.save("keep", holder.revision()).ok)
            assertTrue(holder.save("remove", holder.revision()).ok)
            val current = requireNotNull(holder.state.value.activeId)
            assertTrue(holder.edit(library, baseline, holder.revision(), largeCover(), preview = true).ok)
            val before = holder.state.value
            val bytes = disk.bytes
            assertEquals("unknown_experience", holder.deleteSaved("default", before.revision).code)
            assertEquals("stale_revision", holder.deleteSaved(current, before.revision - 1).code)
            assertEquals("stale_page", holder.deleteSaved(current, before.revision) { false }.code)
            disk.failWrites = true
            assertEquals("storage_failed", holder.deleteSaved(current, before.revision).code)
            assertEquals(before, holder.state.value)
            assertArrayEquals(bytes, disk.bytes)
            disk.failWrites = false
            assertTrue(holder.deleteSaved(current, before.revision).ok)
            val restarted = open(disk).state.value
            assertNull(restarted.activeId)
            assertEquals(listOf("keep"), restarted.saved.map { it.name })
            assertTrue(restarted.layout.pages.isEmpty())
            assertFalse(holder.state.value.previewing || holder.state.value.canUndo || holder.state.value.dirty)
            assertEquals("unknown_experience", holder.deleteSaved(current, holder.revision()).code)
            val broken = open(Disk("invalid".toByteArray()))
            assertEquals("storage_read_only", broken.deleteSaved(current, broken.revision()).code)
        }

    @Test(timeout = 10000)
    fun namedExperiencesKeepTheirSelectionAndLayoutAcrossRestarts() =
        runBlocking {
            val disk = Disk()
            val holder = open(disk)
            assertTrue(holder.edit(library, baseline, holder.revision(), largeCover(), preview = true).ok)
            assertEquals(ExperienceOutcome("name_required", false), holder.save(null, holder.revision()))
            assertTrue(holder.save("  唱片架  ", holder.revision()).ok)
            val shelf =
                holder.state.value.saved
                    .single()
            assertEquals("唱片架", shelf.name)
            assertFalse(holder.state.value.previewing)
            assertFalse(holder.state.value.dirty)
            val saved = holder.state.value
            assertTrue(saved.canUndo)
            assertEquals(ExperienceOutcome("unchanged", true), holder.activate(shelf.id, saved.revision))
            assertEquals(saved, holder.state.value)

            assertTrue(holder.activate(null, holder.revision()).ok)
            assertTrue(
                holder.state.value.layout.pages
                    .isEmpty(),
            )
            val cover = ExperienceComponent("cover", "cover", mapOf("size" to "large"))
            assertTrue(holder.edit(player, listOf(cover), holder.revision(), JSONArray("""[{"op":"remove","id":"cover"}]"""), preview = false).ok)
            assertEquals(ExperienceOutcome("name_taken", false), holder.save("唱片架", holder.revision()))
            assertTrue(holder.save("练歌", holder.revision()).ok)
            val studio =
                holder.state.value.saved
                    .last()

            val restarted = open(disk)
            assertEquals(studio.id, restarted.state.value.activeId)
            assertEquals(setOf(player), restarted.state.value.layout.pages.keys)
            assertEquals(
                emptyList<ExperienceComponent>(),
                restarted.state.value.layout.pages
                    .getValue(player),
            )
            assertFalse(restarted.state.value.canUndo)
            assertTrue(restarted.activate(shelf.id, restarted.revision()).ok)
            assertTrue(restarted.edit(library, baseline, restarted.revision(), clearPage(), preview = false).ok)
            assertTrue(restarted.state.value.dirty)
            assertEquals(shelf.layout, open(disk).state.value.layout)

            assertTrue(restarted.save(null, restarted.revision()).ok)
            assertEquals(shelf.id, restarted.state.value.activeId)
            assertEquals(
                emptyList<ExperienceComponent>(),
                open(disk)
                    .state.value.layout.pages
                    .getValue(library),
            )
            assertEquals(
                studio,
                restarted.state.value.saved
                    .last(),
            )
            assertTrue(restarted.activate(null, restarted.revision()).ok)
            assertNull(open(disk).state.value.activeId)
        }

    @Test(timeout = 10000)
    fun writeFailureKeepsThePreviewAndThePreviousSelection() =
        runBlocking {
            val disk = Disk()
            val holder = open(disk)
            assertTrue(holder.save("唱片架", holder.revision()).ok)
            val bytes = disk.bytes
            assertTrue(holder.edit(library, baseline, holder.revision(), largeCover(), preview = true).ok)
            val preview = holder.state.value
            disk.failWrites = true
            assertEquals(ExperienceOutcome("storage_failed", false), holder.save(null, holder.revision()))
            assertEquals(preview, holder.state.value)
            assertArrayEquals(bytes, disk.bytes)
            assertEquals(ExperienceOutcome("storage_failed", false), holder.activate(null, holder.revision()))
            assertEquals(preview, holder.state.value)
            assertArrayEquals(bytes, disk.bytes)

            disk.failWrites = false
            assertTrue(holder.save(null, holder.revision()).ok)
            assertEquals(preview.layout, open(disk).state.value.layout)
            assertTrue(holder.undo(holder.revision()).ok)
            assertTrue(
                holder.state.value.layout.pages
                    .isEmpty(),
            )
            assertEquals(preview.layout, open(disk).state.value.layout)
        }

    @Test(timeout = 10000)
    fun savingAPreviewRevertedToTheSavedLayoutStillVerifiesTheWrite() =
        runBlocking {
            val disk = Disk()
            val holder = open(disk)
            assertTrue(holder.edit(library, baseline, holder.revision(), largeCover(), preview = false).ok)
            assertTrue(holder.save("唱片架", holder.revision()).ok)
            val bytes = disk.bytes
            val compactCover = JSONArray("""[{"op":"configure","id":"shelf","properties":{"cover":"compact"}}]""")
            assertTrue(holder.edit(library, baseline, holder.revision(), compactCover, preview = true).ok)
            assertTrue(holder.edit(library, baseline, holder.revision(), largeCover(), preview = true).ok)
            val preview = holder.state.value
            assertTrue(preview.previewing)
            assertFalse(preview.dirty)

            disk.failWrites = true
            assertEquals(ExperienceOutcome("storage_failed", false), holder.save(null, preview.revision))
            assertEquals(preview, holder.state.value)
            assertArrayEquals(bytes, disk.bytes)

            disk.failWrites = false
            assertEquals(ExperienceOutcome("experience_saved", true), holder.save(null, preview.revision))
            assertFalse(holder.state.value.previewing)
            assertEquals(preview.layout, open(disk).state.value.layout)
        }

    @Test(timeout = 10000)
    fun cancellationAfterTheDiskWriteStartsKeepsMemoryAndDiskInSync() =
        runBlocking {
            val entered = CompletableDeferred<Unit>()
            val release = CountDownLatch(1)
            val disk =
                Disk(beforeWrite = {
                    entered.complete(Unit)
                    assertTrue(release.await(5, TimeUnit.SECONDS))
                })
            val holder = open(disk)
            val baseRevision = holder.revision()
            val saving =
                launch {
                    holder.save("练歌", baseRevision)
                    fail("Cancelled caller resumed normally")
                }
            try {
                entered.await()
                saving.cancel()
                assertEquals(baseRevision, holder.revision())
            } finally {
                release.countDown()
            }
            saving.join()
            assertTrue(saving.isCancelled)
            val committed = holder.state.value
            assertEquals(baseRevision + 1, committed.revision)
            assertEquals(committed.activeId, open(disk).state.value.activeId)
            assertEquals("练歌", committed.saved.single().name)
            assertEquals(ExperienceOutcome("stale_revision", false), holder.save("重复提交", baseRevision))
            assertEquals(1, disk.attempts.get())
        }

    @Test(timeout = 10000)
    fun corruptOrUnknownDocumentsOpenTheDefaultInReadOnlyMode() =
        runBlocking {
            val invalidRecords =
                listOf(
                    """{"version":4,"saved":[],"activeId":null}""".toByteArray(),
                    """{"version":1,"saved":[""".toByteArray(),
                    """{"version":1,"saved":[],"activeId":null} trailing""".toByteArray(),
                    byteArrayOf(0xc3.toByte()),
                )
            for (bytes in invalidRecords) {
                val disk = Disk(bytes)
                val holder = open(disk)
                val initial = holder.state.value
                assertTrue(initial.readOnly)
                assertNull(initial.activeId)
                assertTrue(initial.layout.pages.isEmpty())
                assertEquals(ExperienceOutcome("storage_read_only", false), holder.save("测试", initial.revision))
                assertTrue(holder.activate(null, initial.revision).ok)
                assertArrayEquals(bytes, disk.bytes)
                assertEquals(0, disk.attempts.get())
            }
        }

    @Test(timeout = 10000)
    fun aDebugComponentSurvivesLoadingAndSavingWithTheReleaseCatalog() =
        runBlocking {
            val debugCatalog = ExperienceCatalog(includeTrackDuration = true)
            val disk = Disk()
            val debug = open(disk, debugCatalog)
            val addDuration = JSONArray("""[{"op":"add","id":"duration","type":"track_duration"}]""")
            assertTrue(debug.edit(player, emptyList(), debug.revision(), addDuration, preview = false).ok)
            assertTrue(debug.save("练歌", debug.revision()).ok)
            val bytes = disk.bytes
            val duration =
                debug.state.value.layout.pages
                    .getValue(player)
                    .single()
            assertTrue(debugCatalog.isRenderable(player, duration))

            val releaseCatalog = ExperienceCatalog()
            val release = open(disk, releaseCatalog)
            assertFalse(release.state.value.readOnly)
            assertEquals(
                duration,
                release.state.value.layout.pages
                    .getValue(player)
                    .single(),
            )
            assertFalse(releaseCatalog.isRenderable(player, duration))
            assertArrayEquals(bytes, disk.bytes)
            assertEquals(1, disk.attempts.get())

            val changes = JSONArray("""[{"op":"add","id":"cover","type":"cover","index":0}]""")
            assertTrue(release.edit(player, emptyList(), release.revision(), changes, preview = false).ok)
            assertTrue(release.save(null, release.revision()).ok)
            val reloaded =
                open(disk, debugCatalog)
                    .state.value.layout.pages
                    .getValue(player)
            assertEquals(listOf(ExperienceComponent("cover", "cover"), duration), reloaded)
            assertTrue(debugCatalog.isRenderable(player, reloaded.last()))
        }

    @Test(timeout = 10000)
    fun aVersionOneExperienceKeepsItsContentAndSelectionWhenShellChangesAreSaved() =
        runBlocking {
            val old =
                """
                {"version":1,"activeId":"old","saved":[{"id":"old","name":"唱片架","pages":{"library":[
                  {"id":"library_search","type":"action_button","properties":{"label":"本地红心"},"binding":"shuffle_local_favorites"},
                  {"id":"shelf","type":"album_shelf","properties":{"source":"netease","cover":"large"},"binding":null}
                ],"player":[]}}]}
                """.trimIndent().toByteArray()
            val disk = Disk(old)
            val holder = open(disk)
            val initial = holder.state.value
            val original = initial.layout
            assertFalse(initial.readOnly)
            assertEquals("old", initial.activeId)
            assertTrue(original.hasControl("library_search"))
            assertTrue(original.pages.getValue(player).isEmpty())
            assertArrayEquals(old, disk.bytes)

            val operations = JSONArray("""[{"op":"remove","id":"library_search"},{"op":"hide_source","id":"netease"}]""")
            val shell = ExperiencePage.SHELL
            assertEquals(ExperienceOutcome("layout_updated", true), holder.edit(shell, emptyList(), initial.revision, operations, preview = false))
            assertFalse(
                holder.state.value.layout
                    .hasControl("library_search"),
            )
            assertEquals(original.pages.getValue(library), holder.state.value.layout.pages[library])
            assertEquals(ExperienceOutcome("experience_saved", true), holder.save(null, holder.revision()))
            assertEquals(3, JSONObject(requireNotNull(disk.bytes).decodeToString()).getInt("version"))

            val restarted = open(disk).state.value
            assertEquals("old", restarted.activeId)
            assertEquals("唱片架", restarted.saved.single().name)
            assertEquals(holder.state.value.layout, restarted.layout)
            assertFalse(restarted.layout.showsSource("netease"))
            assertEquals(
                "netease",
                restarted.layout.pages
                    .getValue(library)
                    .last()
                    .properties["source"],
            )
        }

    @Test(timeout = 10000)
    fun versionTwoPreviewAndDiskFailureKeepOldBytesUntilAnExplicitTreeSave() =
        runBlocking {
            val old =
                """
                {"version":2,"activeId":"old","saved":[{"id":"old","name":"旧播放器","hiddenSources":["netease"],"pages":{
                  "library":[],"player":[
                    {"id":"native","type":"play_controls","properties":{}},
                    {"id":"first","type":"lyrics","properties":{}},
                    {"id":"second","type":"lyrics","properties":{}},
                    {"id":"future","type":"unavailable","properties":{"style":"legacy"}}
                  ]}}]}
                """.trimIndent().toByteArray()
            val disk = Disk(old)
            val holder = open(disk)
            val original = holder.state.value.layout
            val edit = JSONArray("""[{"op":"expand","id":"native"},{"op":"move","id":"native.favorite","parentId":"native.transport","afterId":"native.play"}]""")

            suspend fun preview() = holder.edit(player, emptyList(), holder.revision(), edit, preview = true)
            assertTrue(preview().ok)
            val tree = holder.state.value.layout
            val transport =
                tree.pages
                    .getValue(player)
                    .filter { it.parentId == "native.transport" }
                    .map { it.id }
            assertEquals("native.favorite", transport[transport.indexOf("native.play") + 1])
            assertEquals(original, open(disk).state.value.layout)
            val extra = JSONArray("""[{"op":"configure","id":"native.transport","properties":{"gap":"tight"}}]""")
            assertTrue(holder.edit(player, emptyList(), holder.revision(), extra, preview = true).ok)
            assertTrue(holder.cancelPreview(holder.revision()).ok)
            assertEquals(original, holder.state.value.layout)
            assertEquals(0, disk.attempts.get())
            assertArrayEquals(old, disk.bytes)

            assertTrue(preview().ok)
            disk.failWrites = true
            val failed = holder.state.value
            assertEquals(ExperienceOutcome("storage_failed", false), holder.save(null, holder.revision()))
            assertEquals(failed, holder.state.value)
            assertArrayEquals(old, disk.bytes)
            disk.failWrites = false
            assertTrue(holder.save(null, holder.revision()).ok)
            val reopened = open(disk)
            assertEquals("old", reopened.state.value.activeId)
            assertEquals(tree, reopened.state.value.layout)
            assertEquals(
                listOf("first", "second", "future"),
                tree.pages
                    .getValue(player)
                    .takeLast(3)
                    .map { it.id },
            )
            assertEquals(setOf("netease"), tree.hiddenSources)
            assertEquals(emptyList<ExperienceComponent>(), tree.pages[library])

            val reset = JSONArray("""[{"op":"reset_page"}]""")
            assertTrue(reopened.edit(player, emptyList(), reopened.revision(), reset, preview = false).ok)
            assertFalse(player in reopened.state.value.layout.pages)
            assertTrue(reopened.undo(reopened.revision()).ok)
            assertEquals(tree, reopened.state.value.layout)
        }

    @Test(timeout = 10000)
    fun shellSourcePreviewUndoAndClearUseOneRevisionAndPersistTheExplicitShell() =
        runBlocking {
            val disk = Disk()
            val holder = open(disk)
            val shell = ExperiencePage.SHELL
            val initial = holder.state.value
            val hide = JSONArray("""[{"op":"hide_source","id":"local"}]""")
            val clear = JSONArray("""[{"op":"clear_optional"},{"op":"hide_source","id":"netease"}]""")
            assertEquals(ExperienceOutcome("layout_updated", true), holder.edit(shell, emptyList(), initial.revision, hide, preview = false))
            val draft = holder.state.value
            var guardChecks = 0
            assertEquals(
                ExperienceOutcome("stale_page", false),
                holder.edit(shell, emptyList(), draft.revision, clear, preview = true) { ++guardChecks == 1 },
            )
            assertEquals(draft, holder.state.value)
            assertEquals(ExperienceOutcome("stale_revision", false), holder.edit(shell, emptyList(), initial.revision, clear, preview = false))
            assertEquals(ExperienceOutcome("preview_applied", true), holder.edit(shell, emptyList(), draft.revision, clear, preview = true))
            assertEquals(draft.revision + 1, holder.revision())
            assertEquals(
                listOf("ami_assistant"),
                holder.state.value.layout.shell
                    .map { it.type },
            )
            assertEquals(setOf("local", "netease"), holder.state.value.layout.hiddenSources)
            assertTrue(holder.cancelPreview(holder.revision()).ok)
            assertEquals(draft.layout, holder.state.value.layout)
            assertTrue(holder.undo(holder.revision()).ok)
            assertEquals(initial.layout, holder.state.value.layout)
            assertEquals(0, disk.attempts.get())

            assertTrue(holder.edit(shell, emptyList(), holder.revision(), clear, preview = false).ok)
            assertTrue(holder.save("只留助手", holder.revision()).ok)
            val saved = open(disk).state.value.layout
            assertEquals(listOf("ami_assistant"), saved.pages.getValue(shell).map { it.type })
            assertEquals(setOf("netease"), saved.hiddenSources)
        }

    @Test
    fun explicitlyEmptyShellStillHasTheRequiredAssistantAndDoesNotRepopulateOptionalControls() {
        val value = """{"version":2,"activeId":"empty","saved":[{"id":"empty","name":"空白","pages":{"shell":[]},"hiddenSources":["fixture_source"]}]}"""
        val saved = ExperienceDocument.decode(value)
        val roundTrip = ExperienceDocument.decode(saved.encode())
        assertEquals(saved, roundTrip)
        val layout = roundTrip.saved.single().layout
        assertTrue(layout.pages.getValue(ExperiencePage.SHELL).isEmpty())
        assertEquals(listOf("ami_assistant"), layout.shell.map { it.type })
        assertFalse(layout.showsSource("fixture_source"))
    }

    private suspend fun CoroutineScope.open(
        disk: Disk,
        catalog: ExperienceCatalog = ExperienceCatalog(),
    ): ExperienceStateHolder = ExperienceStateHolder(this, catalog, disk.store()).also { holder -> holder.state.first { it.ready } }

    private fun ExperienceStateHolder.revision() = state.value.revision

    private fun largeCover() = JSONArray("""[{"op":"configure","id":"shelf","properties":{"cover":"large"}}]""")

    private fun clearPage() = JSONArray("""[{"op":"remove","id":"shelf"}]""")

    private class Disk(
        bytes: ByteArray? = null,
        private val beforeWrite: () -> Unit = {},
    ) {
        @Volatile var bytes = bytes

        @Volatile var failWrites = false

        val attempts = AtomicInteger()

        fun store(): ExperienceStore =
            ExperienceStore({ bytes }, { value ->
                attempts.incrementAndGet()
                beforeWrite()
                if (failWrites) throw IOException()
                bytes = value
            })
    }
}
