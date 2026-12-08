package com.longzhousz.ami

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.longzhousz.ami.core.experience.*
import com.longzhousz.ami.ui.AmiTheme
import com.longzhousz.ami.ui.EditorDrop
import com.longzhousz.ami.ui.ExperienceGroup
import com.longzhousz.ami.ui.GlassBackdropHost
import com.longzhousz.ami.ui.LocalExperienceGroupReport
import com.longzhousz.ami.ui.compositionEditor
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ExperienceGroupPlacementTest {
    @get:Rule val compose = createComposeRule()

    @Test fun onlyAdjacentVisibleGroupsReceiveSectionSpacingEvenAcrossAWrap() {
        var width by mutableStateOf(120.dp)
        var type by mutableStateOf("row")
        var second by mutableStateOf(true)
        val reports = mutableMapOf<String, Pair<Int, Int>>()
        compose.setContent {
            val parent = ExperienceComponent("outer", type, mapOf("gap" to "compact", "sectionGap" to "spacious"))
            CompositionLocalProvider(LocalExperienceGroupReport provides { id, lines, gap -> reports[id] = lines to gap }) {
                ExperienceGroup(parent, Modifier.width(width)) {
                    ExperienceGroup(ExperienceComponent("one", "row")) { Spacer(Modifier.size(20.dp).testTag("one")) }
                    if (second) ExperienceGroup(ExperienceComponent("two", "row")) { Spacer(Modifier.size(20.dp).testTag("two")) }
                    Box(Modifier.size(20.dp).testTag("leaf"))
                }
            }
        }

        fun bounds(tag: String) = compose.onNodeWithTag(tag).getUnclippedBoundsInRoot()
        assertEquals(32f, (bounds("two").left - bounds("one").right).value, 1f)
        assertEquals(8f, (bounds("leaf").left - bounds("two").right).value, 1f)
        compose.runOnIdle {
            assertEquals(1 to 8, reports["outer"])
            width = 50.dp
        }
        assertEquals(32f, (bounds("two").top - bounds("one").bottom).value, 1f)
        assertEquals(8f, (bounds("leaf").left - bounds("two").right).value, 1f)
        compose.runOnIdle {
            assertEquals(2 to 8, reports["outer"])
            type = "column"
        }
        assertEquals(32f, (bounds("two").top - bounds("one").bottom).value, 1f)
        assertEquals(8f, (bounds("leaf").top - bounds("two").bottom).value, 1f)
        compose.runOnIdle { second = false }
        assertEquals(8f, (bounds("leaf").top - bounds("one").bottom).value, 1f)
    }

    @Test fun legacyNestedCardsKeepJustTheOuterInset() {
        compose.setContent {
            AmiTheme("light") {
                val card = mapOf("surface" to "card")
                ExperienceGroup(ExperienceComponent("outer", "column", card), Modifier.testTag("outer")) {
                    ExperienceGroup(ExperienceComponent("inner", "column", card)) { Spacer(Modifier.size(20.dp).testTag("leaf")) }
                }
            }
        }
        val outer = compose.onNodeWithTag("outer").getUnclippedBoundsInRoot()
        val leaf = compose.onNodeWithTag("leaf").getUnclippedBoundsInRoot()
        assertEquals(12f, (leaf.left - outer.left).value, 1f)
        assertEquals(12f, (outer.bottom - leaf.bottom).value, 1f)
    }

    @Test fun configuredGroupsRenderTheirChosenRolesOverTheSameCover() {
        val evidence = MaterialEvidence.open("group-roles", "image,x,y,argb,red")
        var role by mutableStateOf("plain")
        compose.setContent {
            AmiTheme("light") {
                GlassBackdropHost(Modifier.fillMaxSize(), background = { Box(Modifier.fillMaxSize().background(Color.Black)) }) {
                    ExperienceGroup(ExperienceComponent("group", "column", mapOf("surface" to role)), Modifier.align(Alignment.Center).testTag("surface")) {
                        Spacer(Modifier.size(64.dp))
                    }
                }
            }
        }

        fun center(value: String): Int {
            compose.runOnIdle { role = value }
            val pixels = compose.onNodeWithTag("surface").captureToImage().asAndroidBitmap()
            val x = pixels.width / 2
            val y = pixels.height / 2
            val pixel = pixels.getPixel(x, y)
            evidence?.image(value, pixels)
            evidence?.row("$value.png", x, y, evidenceArgb(pixel), android.graphics.Color.red(pixel))
            return pixel
        }
        assertEquals(android.graphics.Color.BLACK, center("plain"))
        val sampled = listOf("floating", "group", "panel", "solid").map(::center)
        val lightness = sampled.map { android.graphics.Color.red(it) }
        assertTrue("The runtime roles should retain their distinct tints: $lightness", lightness.zipWithNext().all { (a, b) -> a < b })
        assertEquals(sampled.last(), center("card"))
    }

    @Test fun editorChoicesProduceTheSameLayoutAsAssistantOperations() {
        val catalog = ExperienceCatalog()
        val page = ExperiencePage.PLAYER
        val row = ExperienceComponent("buttons", "row")
        val initial = ExperienceLayout(mapOf(page to listOf(row)))
        var layout by mutableStateOf(initial)
        compose.setContent {
            AmiTheme("light") {
                val list = rememberLazyListState()
                val drop = remember { mutableStateOf<EditorDrop?>(null) }
                val rows =
                    compositionEditor(page, layout.pages.getValue(page), catalog.editableTypes(page), ExperienceLayoutState(ready = true, layout = layout), null, list, drop, true) { operation ->
                        layout = (catalog.editLayout(layout, page, emptyList(), JSONArray().put(operation)) as ExperienceEdit.Applied).layout
                    }
                LazyColumn(state = list, content = rows)
            }
        }

        fun choose(
            property: String,
            value: String,
            label: String,
        ) {
            compose.onNodeWithTag("edit-node-buttons").performClick()
            compose.onNodeWithText(property).performScrollTo().performClick()
            compose.onNodeWithTag("choose-$value").assertTextContains(label).performClick()
        }
        choose("组内间距 · 常规 · 12 dp", "spacious", "宽松 · 16 dp")
        choose("组间距 · 沿用组内间距 · 16 dp", "regular", "常规 · 24 dp")
        choose("表面 · 平面", "panel", "文字面板")
        val operations = JSONArray("""[{"op":"configure","id":"buttons","properties":{"gap":"spacious","sectionGap":"regular","surface":"panel"}}]""")
        val expected = (catalog.editLayout(initial, page, emptyList(), operations) as ExperienceEdit.Applied).layout
        compose.runOnIdle { assertEquals(expected, layout) }
    }
}
