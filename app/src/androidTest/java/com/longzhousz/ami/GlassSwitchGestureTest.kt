package com.longzhousz.ami

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.longzhousz.ami.ui.AmiTheme
import com.longzhousz.ami.ui.AssistantVisibilitySetting
import com.longzhousz.ami.ui.GlassSwitchThumb
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class GlassSwitchGestureTest {
    @get:Rule val compose = createComposeRule()

    @Test fun thumbFollowsTheFingerAndOnlyReleasedDragsChangeTheSingleSwitchInEitherDirection() {
        var direction by mutableStateOf(LayoutDirection.Ltr)
        var checked by mutableStateOf(false)
        val values = mutableListOf<Boolean>()
        compose.setContent {
            AmiTheme("light") {
                CompositionLocalProvider(LocalLayoutDirection provides direction) {
                    AssistantVisibilitySetting(checked) {
                        values += it
                        checked = it
                    }
                }
            }
        }
        val row = compose.onNodeWithTag("settings-assistant-toggle")
        val track = compose.onNodeWithTag("glass-switch-track", useUnmergedTree = true)
        val thumb = compose.onNodeWithTag("glass-switch-thumb", useUnmergedTree = true)
        track.assertHeightIsEqualTo(48.dp).assertHasNoClickAction()
        compose.onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch)).assertCountEquals(1)
        for (layout in listOf(LayoutDirection.Ltr, LayoutDirection.Rtl)) {
            compose.runOnIdle {
                direction = layout
                checked = false
                values.clear()
            }
            val sign = if (layout == LayoutDirection.Ltr) 1 else -1
            val initialX = thumb.getUnclippedBoundsInRoot().let { (it.left + it.right) / 2 }
            track.performTouchInput {
                down(Offset(centerX - sign * 10.dp.toPx(), centerY))
                moveBy(Offset(sign * 12.dp.toPx(), 0f))
            }
            row.assertIsOff()
            val center = thumb.getUnclippedBoundsInRoot().let { (it.left + it.right) / 2 }
            val moved = (center - initialX) * sign
            assertTrue("Thumb should stop between the two ends, moved $moved", moved in 8.dp..16.dp)
            track.performTouchInput { cancel() }
            row.assertIsOff()
            compose.runOnIdle { assertTrue(values.isEmpty()) }
            track.performTouchInput {
                swipe(Offset(centerX - sign * 10.dp.toPx(), centerY), Offset(centerX + sign * 10.dp.toPx(), centerY), 240)
            }
            row.assertIsOn()
            compose.runOnIdle { assertEquals(listOf(true), values) }
            row.performClick().assertIsOff()
            track.performTouchInput { click() }
            row.assertIsOn()
            compose.runOnIdle { assertEquals(listOf(true, false, true), values) }
        }
    }

    @Test fun disabledAndVerticalDragsDoNotChangeTheValueOrBlockTheList() {
        var enabled by mutableStateOf(false)
        var changes = 0
        lateinit var scroll: androidx.compose.foundation.ScrollState
        compose.setContent {
            AmiTheme("dark") {
                scroll = rememberScrollState()
                Column(Modifier.fillMaxSize().verticalScroll(scroll)) {
                    Row(
                        Modifier.fillMaxWidth().toggleable(false, enabled, role = Role.Switch) { changes++ }.testTag("switch-row"),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("测试开关", Modifier.weight(1f))
                        GlassSwitchThumb(false, enabled) { changes++ }
                    }
                    Spacer(Modifier.height(1800.dp))
                }
            }
        }
        val track = compose.onNodeWithTag("glass-switch-track", useUnmergedTree = true)
        compose.onNodeWithTag("switch-row").assertIsNotEnabled()
        track.performTouchInput { swipeRight() }
        compose.runOnIdle {
            assertEquals(0, changes)
            enabled = true
        }
        track.performTouchInput {
            swipe(Offset(centerX, bottom - 2f), Offset(centerX + 2f, top + 2f), 240)
        }
        compose.runOnIdle {
            assertTrue(scroll.value > 0)
            assertEquals(0, changes)
        }
    }
}
