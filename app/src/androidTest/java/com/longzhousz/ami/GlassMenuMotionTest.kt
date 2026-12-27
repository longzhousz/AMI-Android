package com.longzhousz.ami

import androidx.compose.foundation.layout.*
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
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

    private class Menu {
        var expanded by mutableStateOf(false)
        var selected = -1
        lateinit var input: InputModeManager
    }

    private fun showMenu(theme: String): Menu {
        val menu = Menu()
        compose.setContent {
            AmiTheme(theme) {
                // A previous keyboard test can leave Android in keyboard mode. Only the
                // trigger starts in touch mode. The popup still handles real key events.
                val device = LocalInputModeManager.current
                val touch =
                    remember(device) {
                        object : InputModeManager by device {
                            override val inputMode = InputMode.Touch
                        }
                    }
                CompositionLocalProvider(LocalInputModeManager provides touch, LocalMotionEnabled provides true) {
                    Box(Modifier.fillMaxSize().padding(16.dp)) {
                        GlassDropdownMenu(
                            menu.expanded,
                            { menu.expanded = false },
                            trigger = { TextButton({ menu.expanded = true }) { Text("排序") } },
                        ) {
                            menu.input = LocalInputModeManager.current
                            repeat(4) { index ->
                                DropdownMenuItem({ Text("顺序 $index") }, {
                                    menu.selected = index
                                    menu.expanded = false
                                })
                            }
                        }
                    }
                }
            }
        }
        return menu
    }

    private fun startReveal() {
        compose.onNodeWithText("排序").performTouchInput { click() }
        // Window attachment, measurement and animation run on separate frames. Stop at
        // the first frame taller than the trigger, independently of the host frame rate.
        val panels = compose.onAllNodesWithTag("glass-menu-panel", useUnmergedTree = true)
        val panel = compose.onNodeWithTag("glass-menu-panel", useUnmergedTree = true)
        compose.waitUntil(timeoutMillis = 5_000) {
            compose.mainClock.advanceTimeByFrame()
            panels.fetchSemanticsNodes().isNotEmpty() && panel.getUnclippedBoundsInRoot().let { it.bottom - it.top > 56.dp }
        }
        val body = panel.getUnclippedBoundsInRoot()
        val last = compose.onNodeWithText("顺序 3").getUnclippedBoundsInRoot()
        assertTrue("Expected a partial reveal. Panel $body, final row $last", body.bottom < last.top)
    }

    @Test fun pressingAnUnrevealedRowDoesNotSelectItOrDismissTheMenu() {
        val menu = showMenu("light")
        val last = compose.onNodeWithText("顺序 3")
        val panel = compose.onNodeWithTag("glass-menu-panel", useUnmergedTree = true)
        compose.mainClock.autoAdvance = false
        try {
            startReveal()
            last.performTouchInput { click() }
            compose.runOnIdle {
                assertTrue(menu.expanded)
                assertEquals(-1, menu.selected)
            }
            compose.mainClock.advanceTimeBy(600)
            last.performTouchInput { click() }
            compose.mainClock.advanceTimeBy(600)
            compose.runOnIdle { assertEquals(3, menu.selected) }
            panel.assertDoesNotExist()
            startReveal()
            compose.onNode(isPopup()).performTouchInput { click(bottomRight - Offset(40f, 40f)) }
            compose.mainClock.advanceTimeBy(600)
            panel.assertDoesNotExist()
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun switchingToKeyboardDuringRevealShowsTheFocusedDestinationImmediately() {
        val menu = showMenu("dark")
        compose.mainClock.autoAdvance = false
        try {
            startReveal()
            val first = compose.onNodeWithText("顺序 0")
            val last = compose.onNodeWithText("顺序 3")
            val panel = compose.onNodeWithTag("glass-menu-panel", useUnmergedTree = true)
            compose.runOnIdle { menu.input.requestInputMode(InputMode.Keyboard) }
            first.performSemanticsAction(SemanticsActions.RequestFocus)
            first.performKeyInput { pressKey(Key.MoveEnd) }
            compose.mainClock.advanceTimeBy(48)
            last.assertIsFocused()
            assertTrue(panel.getUnclippedBoundsInRoot().bottom >= last.getUnclippedBoundsInRoot().bottom)
            last.performKeyInput { pressKey(Key.Enter) }
            compose.mainClock.advanceTimeBy(600)
            panel.assertDoesNotExist()
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }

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
