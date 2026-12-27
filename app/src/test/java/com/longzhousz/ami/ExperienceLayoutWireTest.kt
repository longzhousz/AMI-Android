package com.longzhousz.ami

import com.longzhousz.ami.core.experience.ExperienceCatalog
import com.longzhousz.ami.core.experience.ExperienceComponent
import com.longzhousz.ami.core.experience.ExperienceLayout
import com.longzhousz.ami.core.experience.ExperienceLimits
import com.longzhousz.ami.core.experience.ExperiencePage
import com.longzhousz.ami.core.experience.ExperiencePageProjection
import com.longzhousz.ami.core.experience.libraryHeader
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExperienceLayoutWireTest {
    private val catalog = ExperienceCatalog(includeTrackDuration = true)

    @Test fun pageBudgetCountsTheEncodedPageAndPreservesEscapedUserText() {
        val label = "现场 \"慢车\" 🎧\n曲库\\专辑 </歌名> }"
        val page = JSONObject().put("selection", JSONObject().put("title", label))

        fun envelope() = JSONObject().put("pageData", page).toString()

        assertEquals(envelope(), page.modelPageData(0))
        page.put("instances", JSONArray()).put("editableInstances", JSONArray())
        val budget = page.toString().length
        val original = envelope()
        assertEquals(original, page.modelPageData(budget))
        val compact = JSONObject(page.modelPageData(budget - 1)).getJSONObject("pageData")
        assertEquals("instance_index", compact.getString("layoutDetail"))
        assertEquals(label, compact.getJSONObject("selection").getString("title"))
        assertEquals(original, envelope())
    }

    @Test fun noArgumentDiscoveryNamesEveryTypeAndPagesThroughEveryFullDescriptor() {
        val all = catalog.describe().getJSONArray("components").types()
        val index = checkNotNull(catalog.describe().catalogWindow(null, 0))
        val encoded = ExperienceChatReceipt("catalog", index).modelPayload(12_000)
        assertTrue(encoded.length <= 12_000)
        val names = JSONObject(encoded).getJSONObject("body").getJSONArray("components").types()
        assertEquals(all, names)
        assertTrue("track_duration" in names)
        for (page in ExperiencePage.entries.filter(ExperiencePage::editable)) {
            val found = mutableListOf<String>()
            var offset = 0
            do {
                val body = checkNotNull(catalog.describe(page).catalogWindow(page, offset))
                val wire = ExperienceChatReceipt("catalog", body).modelPayload(12_000)
                assertTrue(wire.length <= 12_000)
                val details = JSONObject(wire).getJSONObject("body").getJSONArray("components")
                assertTrue((0 until details.length()).all { details.getJSONObject(it).has("properties") })
                found.addAll(details.types())
                offset = body.optInt("nextOffset", -1)
            } while (offset >= 0)
            assertEquals(catalog.describe(page).getJSONArray("components").types(), found)
            assertNull(catalog.describe(page).catalogWindow(page, found.size + 1))
        }
    }

    @Test fun aLargeShellInspectionStillExposesTheRealHeaderAnchors() {
        val layout = ExperienceLayout()
        val header = layout.libraryHeader(true).toJson()
        val shell = ExperiencePageProjection(catalog, ExperiencePage.SHELL, layout, layout.shell, false).describe().put("libraryHeader", header)
        val body = JSONObject(ExperienceChatReceipt("page", shell).modelPayload(3000)).getJSONObject("body")
        assertEquals("instance_index", body.getString("layoutDetail"))
        assertEquals(header.toString(), body.getJSONObject("libraryHeader").toString())
        val detail = inspectExperienceInstance(shell, "library_mode").body
        assertEquals(header.toString(), detail.getJSONObject("libraryHeader").toString())
    }

    @Test fun aMaximumPageRetainsEveryParentAndReceiptAndEachDetailCanBeReadBack() {
        val page = ExperiencePage.PLAYER
        val items =
            buildList {
                add(ExperienceComponent("group", "row"))
                repeat(ExperienceLimits.COMPONENTS_PER_PAGE - 1) { index ->
                    val values = (0 until ExperienceLimits.PROPERTIES).associate { "attribute$it" to "w".repeat(ExperienceLimits.TEXT) }
                    add(ExperienceComponent("future$index", "future_leaf", values, parentId = "group"))
                }
            }
        val area = ExperiencePageProjection(catalog, page, ExperienceLayout(mapOf(page to items)), emptyList(), false)
        val full =
            area
                .describe()
                .put("revision", 7)
                .put("visit", 19)
                .put("area", page.id)
                .put("operationIndex", 4)
                .put("instanceId", "future9")
        assertTrue(full.toString().length > 12_000)
        val payload = ExperienceChatReceipt("invalid_properties", full).modelPayload(12_000)
        assertTrue(payload.length <= 12_000)
        val compact = JSONObject(payload).getJSONObject("body")
        assertEquals(4, compact.getInt("operationIndex"))
        assertEquals("future9", compact.getString("instanceId"))
        assertEquals(7, compact.getInt("revision"))
        assertEquals(19, compact.getInt("visit"))
        assertEquals("instance_index", compact.getString("layoutDetail"))
        val references = compact.getJSONArray("editableInstances")
        assertEquals(items.map { it.id }, (0 until references.length()).map { references.getJSONObject(it).getString("id") })
        assertEquals("group", references.getJSONObject(1).getString("parentId"))
        assertFalse(references.getJSONObject(1).getBoolean("renderable"))
        val last = items.last()
        val detail = inspectExperienceInstance(full, last.id)
        val lookup = JSONObject(detail.modelPayload(12_000)).getJSONObject("body").getJSONObject("instance")
        assertEquals(ExperienceLimits.TEXT, lookup.getJSONObject("properties").getString("attribute0").length)
        assertTrue(lookup.getBoolean("editable"))
        assertFalse(lookup.getBoolean("renderable"))
        assertEquals("unknown_instance", inspectExperienceInstance(full, "missing").code)
        assertNotNull(JSONObject(full.modelPageData(12_000)).getJSONObject("pageData").optJSONArray("editableInstances"))
    }

    @Test fun oversizedMutationIndexRetainsTheRejectedInstanceAndItsLegalDestinations() {
        val page = ExperiencePage.LIBRARY
        val items =
            buildList {
                add(ExperienceComponent("shelf", "album_shelf"))
                repeat(ExperienceLimits.COMPONENTS_PER_PAGE - 1) { add(ExperienceComponent("shortcut$it", "action_button")) }
            }
        val layout = ExperienceLayout(mapOf(page to items))
        val full =
            ExperiencePageProjection(catalog, page, layout, emptyList(), false)
                .describe()
                .put("operationIndex", 3)
                .put("instanceId", "shelf")
                .put("validAreas", JSONArray().put(page.id))
                .put("validParentIds", JSONArray().put(ExperienceLimits.ROOT))
        val budget = 384
        assertTrue(JSONObject(full.modelPageData(budget)).getJSONObject("pageData").toString().length > budget)
        val payload = ExperienceChatReceipt("invalid_placement", full).modelPayload(budget)
        assertTrue(payload.length <= budget)
        val envelope = JSONObject(payload)
        assertEquals("invalid_placement", envelope.getString("code"))
        val header = envelope.getJSONObject("body")
        assertEquals("inspect_page", header.getString("layoutDetail"))
        assertFalse(header.has("editableInstances"))
        assertEquals(3, header.getInt("operationIndex"))
        assertEquals("shelf", header.getString("instanceId"))
        assertEquals(full.getJSONArray("validAreas").toString(), header.getJSONArray("validAreas").toString())
        assertEquals(full.getJSONArray("validParentIds").toString(), header.getJSONArray("validParentIds").toString())
    }

    private fun JSONArray.types(): List<String> = (0 until length()).map { getJSONObject(it).getString("type") }
}
