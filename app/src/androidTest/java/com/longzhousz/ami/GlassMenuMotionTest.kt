package com.longzhousz.ami

import androidx.compose.foundation.layout.*
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.longzhousz.ami.ui.AmiTheme
import com.longzhousz.ami.ui.GlassDropdownMenu
import com.longzhousz.ami.ui.GlassMenuKind
import com.longzhousz.ami.ui.LocalMotionEnabled
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class GlassMenuMotionTest {
    @get:Rule val compose = createComposeRule()

    @Test fun selectorInsideDialogKeepsItsWindowAndReversesAnInterruptedClose() {
        var expanded by mutableStateOf(false)
        var chosen = -1
        compose.setContent {
            AmiTheme("light") {
                Dialog(onDismissRequest = {}) {
                    GlassDropdownMenu(
                        expanded,
                        { expanded = false },
                        kind = GlassMenuKind.Select,
                        onReopen = { expanded = true },
                        trigger = { TextButton({ expanded = true }, Modifier.size(96.dp, 48.dp)) { Text("选项") } },
                    ) {
                        repeat(12) { index ->
                            DropdownMenuItem({ Text("项目 $index") }, {
                                chosen = index
                                expanded = false
                            })
                        }
                    }
                }
            }
        }
        val panel = compose.onNodeWithTag("glass-menu-panel", useUnmergedTree = true)
        compose.onNodeWithText("选项").performClick()
        val fullHeight = panel.getUnclippedBoundsInRoot().let { it.bottom - it.top }
        compose.mainClock.autoAdvance = false
        compose.runOnIdle { expanded = false }
        compose.mainClock.advanceTimeBy(128)
        val halfway = panel.getUnclippedBoundsInRoot().let { it.bottom - it.top }
        assertTrue("The exit must pass through an intermediate height", halfway > 48.dp && halfway < fullHeight)
        compose.runOnIdle { expanded = true }
        compose.mainClock.advanceTimeBy(32)
        val resumed = panel.getUnclippedBoundsInRoot().let { it.bottom - it.top }
        assertTrue("The same popup must reverse from its current frame", resumed > 48.dp && resumed < fullHeight)
        compose.mainClock.autoAdvance = true
        compose.onNodeWithText("项目 11").performScrollTo().performClick()
        compose.runOnIdle { assertEquals(11, chosen) }
        panel.assertDoesNotExist()
    }

    @Test fun rtlGlassItemsAndTouchTargetsStayInsideTheSamePanel() {
        var expanded by mutableStateOf(false)
        var activated = false
        var triggerRight = Float.NaN
        var menuRight = Float.NaN
        compose.setContent {
            AmiTheme("light") {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                    Box(Modifier.fillMaxSize().padding(16.dp), contentAlignment = AbsoluteAlignment.BottomRight) {
                        GlassDropdownMenu(
                            expanded,
                            { expanded = false },
                            modifier = Modifier.onGloballyPositioned { menuRight = it.localToScreen(Offset(it.size.width.toFloat(), 0f)).x },
                            trigger = {
                                TextButton(
                                    { expanded = true },
                                    Modifier.width(192.dp).onGloballyPositioned { triggerRight = it.localToScreen(Offset(it.size.width.toFloat(), 0f)).x },
                                ) { Text("RTL") }
                            },
                        ) {
                            DropdownMenuItem({ Text("选择") }, {
                                activated = true
                                expanded = false
                            }, Modifier.testTag("rtl-item"))
                        }
                    }
                }
            }
        }
        compose.onNodeWithText("RTL").performClick()
        val panel = compose.onNodeWithTag("glass-menu-panel", useUnmergedTree = true).getUnclippedBoundsInRoot()
        val row = compose.onNodeWithTag("rtl-item")
        val hit = row.getUnclippedBoundsInRoot()
        compose.runOnIdle { assertEquals("RTL aligns the menu to the trigger's right edge", triggerRight, menuRight, 1f) }
        assertTrue("Interactive row must be inside the glass panel", hit.left >= panel.left && hit.right <= panel.right && hit.top >= panel.top && hit.bottom <= panel.bottom)
        row.performTouchInput { click() }
        compose.runOnIdle { assertTrue(activated) }
    }

    @Test fun reducedMotionOpensAndClosesWithoutAnIntermediatePanel() {
        var expanded by mutableStateOf(false)
        compose.setContent {
            AmiTheme("dark") {
                CompositionLocalProvider(LocalMotionEnabled provides false) {
                    GlassDropdownMenu(expanded, { expanded = false }, trigger = { TextButton({ expanded = true }) { Text("更多") } }) {
                        DropdownMenuItem({ Text("完成") }, { expanded = false })
                    }
                }
            }
        }
        compose.onNodeWithText("更多").performClick()
        compose.onNodeWithText("完成").assertIsDisplayed().performClick()
        compose.onNodeWithTag("glass-menu-panel", useUnmergedTree = true).assertDoesNotExist()
    }
}
