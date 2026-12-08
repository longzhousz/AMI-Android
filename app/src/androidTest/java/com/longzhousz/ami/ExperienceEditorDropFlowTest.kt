package com.longzhousz.ami

import android.view.ViewConfiguration
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.longzhousz.ami.core.experience.ExperienceCatalog
import com.longzhousz.ami.core.experience.ExperienceComponent
import com.longzhousz.ami.core.experience.ExperienceEdit
import com.longzhousz.ami.core.experience.ExperienceLayout
import com.longzhousz.ami.core.experience.ExperienceLayoutState
import com.longzhousz.ami.core.experience.ExperiencePage
import com.longzhousz.ami.core.experience.editLayout
import com.longzhousz.ami.ui.AmiTheme
import com.longzhousz.ami.ui.EditorDrop
import com.longzhousz.ami.ui.EditorDropSide
import com.longzhousz.ami.ui.compositionEditor
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ExperienceEditorDropFlowTest {
    @get:Rule val compose = createComposeRule()

    private val page = ExperiencePage.PLAYER
    private val catalog = ExperienceCatalog()
    private val headings = ExperienceComponent("headings", "column")
    private val favorite = ExperienceComponent("favorite", "favorite_toggle", parentId = headings.id)
    private val controls = ExperienceComponent("controls", "row")

    private val longLabel = "随机播放本地收藏里适合独自散步时听的歌并从下一首继续"
    private val shortcut = ExperienceComponent("shortcut", "action_button", mapOf("label" to longLabel), parentId = controls.id)
    private val next = ExperienceComponent("next", "next_track", parentId = controls.id)
    private val empty = ExperienceComponent("empty", "column")
    private val initial = listOf(headings, favorite, controls, shortcut, next, empty)
    private var layout by mutableStateOf(ExperienceLayout(mapOf(page to initial)))
    private val operations = mutableListOf<JSONObject>()
    private val drop = mutableStateOf<EditorDrop?>(null)

    @Test fun draggingAcrossUnequalRowsUsesTheirMeasuredHalvesAndAnEmptyGroupCenter() {
        showEditor()
        exercisePlacements { target, side ->
            val rows = compose.runOnIdle { layout.pages.getValue(page) }
            val first = minOf(rows.indexOfFirst { it.id == favorite.id }, rows.indexOfFirst { it.id == target.id })
            compose.onNodeWithTag("drop-editor").performScrollToIndex(first + 1)
            val source = compose.onNodeWithTag("edit-node-" + favorite.id)
            val from = source.fetchSemanticsNode().boundsInRoot
            val to = compose.onNodeWithTag("edit-node-" + target.id).fetchSemanticsNode().boundsInRoot
            if (target == shortcut) assertTrue("The fixture must contain unequal measured row heights", to.height > from.height + 2f)
            val fraction =
                when (side) {
                    EditorDropSide.Before -> .40f
                    EditorDropSide.After -> .80f
                    EditorDropSide.Inside -> .50f
                }
            val dy = to.top + to.height * fraction - from.center.y
            val prior = compose.runOnIdle { operations.size }
            source.performTouchInput {
                down(center)
                advanceEventTime(ViewConfiguration.getLongPressTimeout().toLong() + 100)
                moveBy(Offset(0f, 1f))
                moveTo(Offset(centerX, centerY + dy), delayMillis = 80)
            }
            // Holding displays the actual drop target. Only releasing may change the layout.
            compose.runOnIdle {
                assertEquals(prior, operations.size)
                assertEquals(target.id, drop.value?.targetId)
                assertEquals(side, drop.value?.side)
            }
            source.performTouchInput { up() }
        }
    }

    @Test fun accessibilityMenusMoveAcrossGroupsBeforeAfterAndIntoEmptyGroups() {
        showEditor()
        exercisePlacements { target, side ->
            val menu =
                when (side) {
                    EditorDropSide.Before -> "移到组件之前"
                    EditorDropSide.After -> "移到组件之后"
                    EditorDropSide.Inside -> "移入分组"
                }
            val source = "edit-node-" + favorite.id
            compose.onNodeWithTag("drop-editor").performScrollToNode(hasTestTag(source))
            compose.onNodeWithTag(source).performSemanticsAction(SemanticsActions.OnClick)
            compose.onNodeWithText(menu).performScrollTo().performSemanticsAction(SemanticsActions.OnClick)
            val targetLabel = if (target == empty) "纵向组 · empty" else longLabel
            compose
                .onNodeWithTag("choose-" + target.id)
                .performScrollTo()
                .assertTextEquals(targetLabel)
                .performSemanticsAction(SemanticsActions.OnClick)
        }
    }

    @Test fun uniqueComponentsShowOnlyTheirTitleAndDuplicatesExposeTheirInstance() {
        showEditor()
        val list = compose.onNodeWithTag("drop-editor")

        fun row(id: String): SemanticsNodeInteraction {
            val tag = "edit-node-$id"
            list.performScrollToNode(hasTestTag(tag))
            return compose.onNodeWithTag(tag)
        }
        row(headings.id).assertTextEquals("纵向组 · headings")
        compose.onNodeWithContentDescription("下移纵向组 · headings").assertHasClickAction()
        row(empty.id).assertTextEquals("纵向组 · empty")
        row(controls.id).assertTextEquals("横向组").performClick()
        compose.onNodeWithText(controls.id).assertIsDisplayed()
    }

    private fun showEditor() {
        compose.setContent {
            AmiTheme("light") {
                val list = rememberLazyListState(initialFirstVisibleItemIndex = 1)
                val state = ExperienceLayoutState(ready = true, layout = layout)
                Box {
                    val rows =
                        compositionEditor(page, state.layout.pages.getValue(page), catalog.editableTypes(page), state, null, list, drop, true) { operation ->
                            val result = catalog.editLayout(layout, page, emptyList(), JSONArray().put(operation))
                            assertTrue("Editor operation rejected: $result", result is ExperienceEdit.Applied)
                            operations += operation
                            layout = (result as ExperienceEdit.Applied).layout
                        }
                    LazyColumn(
                        Modifier.width(260.dp).testTag("drop-editor"),
                        state = list,
                        contentPadding = PaddingValues(vertical = 4.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                        content = rows,
                    )
                }
            }
        }
    }

    private fun exercisePlacements(move: (ExperienceComponent, EditorDropSide) -> Unit) {
        move(shortcut, EditorDropSide.After)
        assertPlacement(1, controls.id, listOf(shortcut.id, favorite.id, next.id), after = shortcut.id)
        move(shortcut, EditorDropSide.Before)
        assertPlacement(2, controls.id, listOf(favorite.id, shortcut.id, next.id), before = shortcut.id)
        move(empty, EditorDropSide.Inside)
        assertPlacement(3, empty.id, listOf(favorite.id))
    }

    private fun assertPlacement(
        count: Int,
        parent: String,
        order: List<String>,
        before: String? = null,
        after: String? = null,
    ) {
        compose.runOnIdle {
            val nodes = layout.pages.getValue(page)
            assertEquals(parent, nodes.single { it.id == favorite.id }.parentId)
            assertEquals(order, nodes.filter { it.parentId == parent }.map { it.id })
            assertNull(drop.value)
            assertEquals(count, operations.size)
            val operation = operations.last()
            assertEquals("move", operation.getString("op"))
            assertEquals(favorite.id, operation.getString("id"))
            assertEquals(parent, operation.getString("parentId"))
            assertEquals(before, operation.opt("beforeId"))
            assertEquals(after, operation.opt("afterId"))
        }
    }
}
