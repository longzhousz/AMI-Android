package com.longzhousz.ami.core.experience

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExperienceTreeTest {
    private val catalog = ExperienceCatalog()
    private val page = ExperiencePage.PLAYER
    private val group = ExperienceComponent("outer", "column")
    private val buttons = ExperienceComponent("buttons", "row", parentId = group.id)
    private val play = ExperienceComponent("pause", "play_pause", parentId = buttons.id)
    private val like = ExperienceComponent("fav", "favorite_toggle")
    private val initial = ExperienceLayout(mapOf(page to listOf(group, buttons, play, like)))

    @Test fun expandingTheNativeCoverKeepsItsLyricDestinationWhileExplicitLayoutsKeepTheirChoices() {
        val stock = defaultPlayerExperienceComponents(lyricsVisible = false)
        val expand = JSONArray("""[{"op":"expand","id":"controls"}]""")
        val taken = ExperienceLayout(mapOf(ExperiencePage.LIBRARY to listOf(ExperienceComponent("lyrics", "album_shelf"))))
        val native = (catalog.editLayout(taken, page, stock, expand) as ExperienceEdit.Applied).layout
        val projected = requireNotNull(catalog.projectCustomPlayer(native))
        assertEquals("lyrics_1", projected.instances[projected.lyricsIndex].component.id)
        assertTrue(projected.instances.any { it.component.type == "lyrics_jump" })
        val custom = taken.copy(pages = taken.pages + (page to stock))
        val explicit = (catalog.editLayout(custom, page, stock, expand) as ExperienceEdit.Applied).layout
        val respected = requireNotNull(catalog.projectCustomPlayer(explicit))
        assertEquals(-1, respected.lyricsIndex)
        assertFalse(respected.instances.any { it.component.type == "lyrics_jump" })
    }

    @Test fun anchorsUseTheDestinationParentAndSubtreesMoveTogether() {
        val edited =
            edit(
                """[{"op":"move","id":"fav","parentId":"buttons","afterId":"pause"},
                {"op":"add","id":"text","type":"track_title","parentId":"outer","beforeId":"buttons"},
                {"op":"move","id":"buttons","parentId":"${ExperienceLimits.ROOT}","beforeId":"outer"}]""",
            ) as ExperienceEdit.Applied
        assertEquals(
            listOf("buttons", "pause", "fav", "outer", "text"),
            edited.layout.pages
                .getValue(page)
                .map { it.id },
        )
        assertNull(
            edited.layout.pages
                .getValue(page)
                .first()
                .parentId,
        )
        val removed = edit("""[{"op":"remove","id":"buttons"}]""", edited.layout) as ExperienceEdit.Applied
        assertEquals(
            listOf("outer", "text"),
            removed.layout.pages
                .getValue(page)
                .map { it.id },
        )
    }

    @Test fun cyclesForeignAnchorsUnsupportedPropertiesAndDepthAreAtomic() {
        val cases =
            listOf(
                """{"op":"move","id":"outer","parentId":"buttons"}""" to "layout_cycle",
                """{"op":"move","id":"fav","afterId":"pause"}""" to "invalid_anchor",
                """{"op":"move","id":"fav","parentId":"pause"}""" to "invalid_parent",
                """{"op":"move","id":"fav","parentId":"missing"}""" to "invalid_parent",
                """{"op":"configure","id":"buttons","properties":{"gap":"huge"}}""" to "invalid_properties",
                """{"op":"replace","id":"buttons","type":"lyrics"}""" to "group_not_empty",
            )
        for ((invalid, reason) in cases) {
            val edits = """[{"op":"configure","id":"outer","properties":{"gap":"tight"}},$invalid]"""
            assertEquals(ExperienceEdit.Rejected(reason, 1, JSONObject(invalid).getString("id")), edit(edits))
            assertTrue(
                initial.pages
                    .getValue(page)
                    .first()
                    .properties
                    .isEmpty(),
            )
        }
        val deep = """[{"op":"add","id":"third","type":"row","parentId":"buttons"},
            {"op":"add","id":"fourth","type":"row","parentId":"third"},
            {"op":"move","id":"fav","parentId":"fourth"}]"""
        assertEquals(ExperienceEdit.Rejected("layout_depth", 2, "fav"), edit(deep))
    }

    @Test fun emptyGroupsAndHiddenLeavesDisappearFromTheSameQueryAndPlayerProjection() {
        val layout = initial.copy(pages = initial.pages + (ExperiencePage.SHELL to listOf("player_content", "player_favorite").map { ExperienceComponent(it, it) }))
        val projection = ExperiencePageProjection(catalog, page, layout, emptyList(), false)
        assertEquals(listOf(like), projection.displayedInstances)
        assertEquals(listOf(like), catalog.projectCustomPlayer(layout)?.instances?.map { it.component })
        assertEquals(4, projection.editableInstances.size)
        val detail = projection.describe().getJSONArray("editableInstances").getJSONObject(2)
        assertEquals("buttons", detail.getString("parentId"))
        assertFalse(detail.getBoolean("visible"))
        assertTrue(detail.has("hiddenReason"))
    }

    @Test fun nativeSlotsAreRootedAndSingletonWhilePlayerLeavesCanRepeat() {
        val album = ExperiencePage.ALBUM
        val slots = defaultSurfaceComponents(album)
        val songList = slots.single { it.type == "collection_songs" }
        val duplicate = """[{"op":"add","type":"${songList.type}","id":"another"}]"""
        assertEquals(ExperienceEdit.Rejected("duplicate_component", 0, "another"), catalog.editLayout(ExperienceLayout(), album, slots, JSONArray(duplicate)))
        assertEquals(ExperienceEdit.Rejected("invalid_placement", 0, "group"), catalog.editLayout(ExperienceLayout(), album, slots, JSONArray("""[{"op":"add","id":"group","type":"row"}]""")))
        val multiple = edit("""[{"op":"add","id":"favAgain","type":"favorite_toggle","parentId":"buttons"}]""") as ExperienceEdit.Applied
        assertEquals(
            2,
            multiple.layout.pages
                .getValue(page)
                .count { it.type == "favorite_toggle" },
        )
    }

    @Test fun samplesReplaceThePageWithoutPublishingPartialEditsOrTouchingOtherPages() {
        val sample = edit("""[{"op":"player_sample","name":"commute"}]""") as ExperienceEdit.Applied
        assertEquals(playerExperienceSamples.getValue("commute"), sample.layout.pages[page])
        val conflicting = sample.layout.copy(pages = sample.layout.pages + (ExperiencePage.LIBRARY to listOf(ExperienceComponent("play", "album_shelf"))))
        assertEquals(ExperienceEdit.Rejected("duplicate_instance", 0, "play"), edit("""[{"op":"player_sample","name":"lyrics_first"}]""", conflicting))
        assertEquals(sample.layout.pages[page], conflicting.pages[page])
    }

    @Test fun disconnectedCyclesAndBrokenNativeSlotIdentityCannotEnterTheWorkingDocument() {
        fun document(
            page: ExperiencePage,
            nodes: List<ExperienceComponent>,
        ): String {
            val value = NamedExperience("sample", "异常布局", ExperienceLayout(mapOf(page to nodes)))
            return ExperienceDocument(listOf(value), "sample").encode()
        }

        val invalid =
            listOf(
                document(page, listOf(group.copy(parentId = "buttons"), buttons)),
                document(page, listOf(group, play.copy(parentId = "missing"))),
                document(ExperiencePage.ALBUM, listOf(ExperienceComponent("one", "collection_songs"), ExperienceComponent("two", "collection_songs"))),
            )
        for (record in invalid) {
            assertTrue(runCatching { ExperienceDocument.decode(record) }.isFailure)
        }
        // A newer native leaf may carry properties this build cannot render. Its envelope survives unchanged.
        val future = ExperienceComponent("unknown", "future_leaf", mapOf("style" to "v4"), parentId = group.id)
        val restored =
            ExperienceDocument
                .decode(document(page, listOf(future, group)))
                .saved
                .single()
                .layout
        assertEquals(listOf(group, future), restored.pages[page])
        val player = requireNotNull(catalog.projectCustomPlayer(restored))
        assertEquals(future, player.instances.last().component)
        assertFalse(player.instances.last().renderable)
    }

    @Test fun boundedDeepPageSurvivesTheMaximumBatchProjectionAndDocumentRoundTrip() {
        val nodes =
            buildList {
                add(group)
                add(buttons)
                add(ExperienceComponent("inner", "column", parentId = buttons.id))
                repeat(ExperienceLimits.COMPONENTS_PER_PAGE - size) { add(ExperienceComponent("label$it", "track_title", parentId = "inner")) }
            }
        val layout = ExperienceLayout(mapOf(page to nodes))
        val batch = JSONArray()
        repeat(ExperienceLimits.OPERATIONS) { batch.put(JSONObject().put("op", "move").put("id", "label$it").put("index", 0)) }
        val edited = (catalog.editLayout(layout, page, emptyList(), batch) as ExperienceEdit.Applied).layout
        val document = ExperienceDocument(listOf(NamedExperience("bounded", "边界", edited)), "bounded")
        val encoded = document.encode()
        assertEquals(ExperienceLimits.COMPONENTS_PER_PAGE, catalog.projectCustomPlayer(edited)?.instances?.size)
        assertEquals(document, ExperienceDocument.decode(encoded))

        // Report the bounded fixture to the JVM test result. Timing is evidence, never a pass threshold.
        fun medianMicros(block: () -> Unit): Long {
            repeat(10) { block() }
            val samples =
                LongArray(50) {
                    val start = System.nanoTime()
                    block()
                    (System.nanoTime() - start) / 1_000
                }
            return samples.sortedArray()[samples.size / 2]
        }
        val editUs = medianMicros { catalog.editLayout(layout, page, emptyList(), batch) }
        val projectUs = medianMicros { catalog.projectCustomPlayer(edited) }
        val codecUs = medianMicros { ExperienceDocument.decode(document.encode()) }
        println("layoutFixture nodes=${nodes.size} depth=${ExperienceLimits.DEPTH} ops=${batch.length()} bytes=${encoded.toByteArray().size} editUs=$editUs projectUs=$projectUs codecUs=$codecUs")
    }

    private fun edit(
        operations: String,
        layout: ExperienceLayout = initial,
    ): ExperienceEdit = catalog.editLayout(layout, page, emptyList(), JSONArray(operations))
}
