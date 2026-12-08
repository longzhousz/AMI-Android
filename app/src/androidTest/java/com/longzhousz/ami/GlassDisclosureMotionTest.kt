package com.longzhousz.ami

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.longzhousz.ami.ui.GlassAlertDialog
import com.longzhousz.ami.ui.GlassDialogHost
import com.longzhousz.ami.ui.GlassDisclosure
import com.longzhousz.ami.ui.LocalGlassBackdrop
import com.longzhousz.ami.ui.LocalWindowGlassBackdrop
import com.longzhousz.ami.ui.SettingsEditorDialog
import com.longzhousz.ami.ui.rememberGlassLayer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class GlassDisclosureMotionTest {
    @get:Rule val compose = createComposeRule()

    @Test fun dialogKeepsOneWindowWhenClosingReverses() {
        var visible by mutableStateOf(true)
        var confirms = 0
        compose.setContent {
            GlassDialogHost(visible) {
                GlassAlertDialog(
                    onDismissRequest = { visible = false },
                    confirmButton = {
                        TextButton({
                            confirms++
                            visible = false
                        }) { Text("确认") }
                    },
                )
            }
        }
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        compose.onNodeWithText("确认").performClick()
        compose.mainClock.advanceTimeBy(64)
        compose.onAllNodes(isDialog()).assertCountEquals(1)
        compose.onNodeWithText("确认").assertDoesNotExist()
        compose.runOnIdle { visible = true }
        compose.mainClock.advanceTimeBy(300)
        compose.onAllNodes(isDialog()).assertCountEquals(1)
        compose.onNodeWithText("确认").assertExists()
        compose.runOnIdle { visible = false }
        compose.mainClock.advanceTimeBy(350)
        compose.onAllNodes(isDialog()).assertCountEquals(0)
        compose.runOnIdle { assertEquals(1, confirms) }
    }

    @Test fun nestedEditorSamplesItsParentDialogAndPublishesItsOwnResult() {
        compose.setContent {
            val page = rememberGlassLayer()
            CompositionLocalProvider(LocalWindowGlassBackdrop provides page) {
                GlassAlertDialog(onDismissRequest = {}, confirmButton = {}, text = {
                    val alert = requireNotNull(LocalWindowGlassBackdrop.current)
                    val alertMaterial = LocalGlassBackdrop.current
                    SideEffect {
                        assertNotSame(page, alert)
                        assertSame(page.inPopup, alertMaterial)
                    }
                    SettingsEditorDialog({}, "编辑", false, {}, {}) {
                        val editor = requireNotNull(LocalWindowGlassBackdrop.current)
                        val editorMaterial = LocalGlassBackdrop.current
                        SideEffect {
                            assertNotSame(alert, editor)
                            assertSame(alert.inPopup, editorMaterial)
                        }
                    }
                })
            }
        }
        compose.onNodeWithText("编辑").assertExists()
    }

    @Test fun disclosureMovesFollowingRowAndReversesFromItsCurrentHeight() {
        var open by mutableStateOf(false)
        compose.setContent {
            Column {
                GlassDisclosure(open) { Spacer(Modifier.size(120.dp)) }
                Box(Modifier.size(20.dp).testTag("next-row"))
            }
        }
        val row = compose.onNodeWithTag("next-row")
        val closedTop = row.fetchSemanticsNode().boundsInRoot.top
        compose.mainClock.autoAdvance = false
        compose.runOnIdle { open = true }
        compose.mainClock.advanceTimeBy(96)
        val partialTop = row.fetchSemanticsNode().boundsInRoot.top
        assertTrue(partialTop > closedTop)
        compose.runOnIdle { open = false }
        compose.mainClock.advanceTimeByFrame()
        assertTrue(row.fetchSemanticsNode().boundsInRoot.top > closedTop)
        compose.mainClock.advanceTimeBy(350)
        assertEquals(closedTop, row.fetchSemanticsNode().boundsInRoot.top, .1f)
    }
}
