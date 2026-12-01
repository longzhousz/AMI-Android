package com.longzhousz.ami.core.experience

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

class ExperienceGroupStyleTest {
    private val catalog = ExperienceCatalog()
    private val page = ExperiencePage.PLAYER
    private val row = ExperienceComponent("buttons", "row")
    private val initial = ExperienceLayout(mapOf(page to listOf(row)))

    @Test fun editableAndAdvertisedValuesResolveToTheSameNativeStyles() {
        val advertised = catalog.describe(page).getJSONArray("components")
        val rowSpec = (0 until advertised.length()).map(advertised::getJSONObject).first { it.getString("type") == row.type }.getJSONObject("properties")
        val manual = catalog.editableTypes(page).single { it.id == row.type }.properties

        fun options(key: String): List<String> {
            val values = rowSpec.getJSONObject(key).getJSONArray("allowedValues")
            return (0 until values.length()).map(values::getString).also { assertEquals(manual.getValue(key).options, it) }
        }
        assertEquals(listOf(4, 8, 12, 16, 24), options("gap").map { apply(mapOf("gap" to it)).groupStyle.gapDp })
        assertEquals(listOf(4, 16, 24, 32), options("sectionGap").map { apply(mapOf("gap" to "tight", "sectionGap" to it)).groupStyle.sectionGapDp })
        assertEquals(ExperienceSurfaceRole.entries + ExperienceSurfaceRole.Solid, options("surface").map { apply(mapOf("surface" to it)).groupStyle.surface })
    }

    @Test fun legacyGapsAndCardRemainStableAcrossReadEditAndSave() {
        for ((token, dp) in listOf("tight" to 4, "compact" to 8, "regular" to 12, "section" to 24)) {
            val legacy = row.copy(properties = mapOf("gap" to token, "surface" to "card"))
            val saved = NamedExperience("legacy", "旧卡片", ExperienceLayout(mapOf(page to listOf(legacy))))
            val document = ExperienceDocument(listOf(saved), saved.id)
            val restored =
                ExperienceDocument
                    .decode(document.encode())
                    .saved
                    .single()
                    .layout
            assertEquals(
                ExperienceGroupStyle(dp, dp, ExperienceSurfaceRole.Solid),
                restored.pages
                    .getValue(page)
                    .single()
                    .groupStyle,
            )
            val updated = apply(mapOf("align" to "end"), restored)
            assertEquals(legacy.properties + ("align" to "end"), updated.properties)
            assertEquals(legacy.groupStyle, updated.groupStyle)
        }
    }

    private fun apply(
        properties: Map<String, String>,
        layout: ExperienceLayout = initial,
    ): ExperienceComponent {
        val operation = JSONObject().put("op", "configure").put("id", row.id).put("properties", JSONObject(properties))
        val applied = catalog.editLayout(layout, page, emptyList(), JSONArray().put(operation)) as ExperienceEdit.Applied
        return applied.layout.pages
            .getValue(page)
            .single()
    }
}
