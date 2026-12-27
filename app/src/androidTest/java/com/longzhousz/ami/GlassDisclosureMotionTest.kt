package com.longzhousz.ami

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.click
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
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

    @Test fun closingDisclosureIgnoresNewTapsAndAReleaseFromBeforeClosing() {
        var open by mutableStateOf(true)
        var clicks = 0
        compose.setContent {
            Column(Modifier.testTag("panel")) {
                GlassDisclosure(open) {
                    Column {
                        TextButton({ clicks++ }) { Text("选项") }
                        Spacer(Modifier.size(100.dp))
                    }
                }
                Box(Modifier.size(20.dp).testTag("after"))
            }
        }
        val panel = compose.onNodeWithTag("panel")
        val origin = panel.fetchSemanticsNode().boundsInRoot.topLeft
        val target =
            compose
                .onNodeWithText("选项")
                .fetchSemanticsNode()
                .boundsInRoot.center - origin
        compose.mainClock.autoAdvance = false
        panel.performTouchInput { down(target) }
        compose.runOnIdle { open = false }
        compose.mainClock.advanceTimeBy(64)
        compose.onNodeWithText("选项").assertDoesNotExist()
        assertTrue(
            compose
                .onNodeWithTag("after")
                .fetchSemanticsNode()
                .boundsInRoot.top > origin.y + target.y,
        )
        panel.performTouchInput {
            up()
            click(target)
        }
        compose.runOnIdle {
            assertEquals(0, clicks)
            open = true
        }
        compose.mainClock.advanceTimeByFrame()
        panel.performTouchInput { click(target) }
        compose.runOnIdle { assertEquals(1, clicks) }
        panel.performTouchInput { down(target) }
        compose.runOnIdle { open = false }
        compose.mainClock.advanceTimeByFrame()
        compose.runOnIdle { open = true }
        compose.mainClock.advanceTimeByFrame()
        panel.performTouchInput { up() }
        compose.runOnIdle { assertEquals(1, clicks) }
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun closingDisclosureDropsKeyboardActivationAndTabSkipsItsOption() {
        var open by mutableStateOf(true)
        var clicks = 0
        lateinit var input: InputModeManager
        compose.setContent {
            input = LocalInputModeManager.current
            Column(Modifier.testTag("panel")) {
                TextButton({}) { Text("上一个") }
                GlassDisclosure(open) { TextButton({ clicks++ }) { Text("选项") } }
                TextButton({}) { Text("下一个") }
            }
        }
        compose.runOnIdle { input.requestInputMode(InputMode.Keyboard) }
        val option = compose.onNodeWithText("选项")
        option.performSemanticsAction(SemanticsActions.RequestFocus).assertIsFocused()
        option.performKeyInput { pressKey(Key.Enter) }
        compose.runOnIdle { assertEquals(1, clicks) }
        compose.mainClock.autoAdvance = false
        option.performKeyInput { keyDown(Key.Enter) }
        compose.runOnIdle { open = false }
        compose.mainClock.advanceTimeBy(48)
        compose.onNodeWithTag("panel").performKeyInput {
            keyUp(Key.Enter)
            pressKey(Key.Enter)
        }
        compose.runOnIdle { assertEquals(1, clicks) }
        compose.onNodeWithText("上一个").performSemanticsAction(SemanticsActions.RequestFocus).performKeyInput { pressKey(Key.Tab) }
        compose.onNodeWithText("下一个").assertIsFocused()
    }
}
