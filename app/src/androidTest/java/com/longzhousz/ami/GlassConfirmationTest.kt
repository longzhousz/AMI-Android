package com.longzhousz.ami

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.LayoutDirection
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.longzhousz.ami.ui.AmiTheme
import com.longzhousz.ami.ui.GlassSlideToConfirm
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class GlassConfirmationTest {
    @get:Rule val compose = createComposeRule()

    @Test fun mirroredSlideCompletesOnceAndPendingRemovesAccessibleActions() {
        var pending by mutableStateOf(false)
        var confirmations = 0
        compose.setContent {
            AmiTheme("dark") {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                    GlassSlideToConfirm("确认", "处理中", pending, Modifier.testTag("confirm")) {
                        confirmations++
                        pending = true
                    }
                }
            }
        }
        val slider = compose.onNodeWithTag("confirm")
        slider.performTouchInput { swipe(Offset(right - 2f, centerY), Offset(2f, centerY)) }
        slider.assertIsNotEnabled().assertHasNoClickAction().assert(SemanticsMatcher.keyNotDefined(SemanticsActions.SetProgress))
        compose.onNodeWithText("处理中").assertIsDisplayed()
        slider.performTouchInput { swipe(Offset(right - 2f, centerY), Offset(2f, centerY)) }
        compose.runOnIdle {
            assertEquals(1, confirmations)
            pending = false
        }
        slider.performSemanticsAction(SemanticsActions.SetProgress) { it(.8f) }
        compose.runOnIdle { assertEquals(1, confirmations) }
        slider.performSemanticsAction(SemanticsActions.SetProgress) { it(1f) }
        compose.runOnIdle { assertEquals(2, confirmations) }
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun keyboardCanReturnToStartAndCompleteWithoutDragging() {
        var confirmations = 0
        compose.setContent {
            AmiTheme("light") {
                GlassSlideToConfirm("确认", "处理中", false, Modifier.testTag("confirm")) { confirmations++ }
            }
        }
        val slider = compose.onNodeWithTag("confirm")
        slider.performSemanticsAction(SemanticsActions.RequestFocus).assertIsFocused()
        slider.performKeyInput {
            pressKey(Key.DirectionRight)
            pressKey(Key.MoveHome)
        }
        compose.runOnIdle { assertEquals(0, confirmations) }
        slider.performKeyInput { pressKey(Key.MoveEnd) }
        compose.runOnIdle { assertEquals(1, confirmations) }
    }
}
