package com.longzhousz.ami

import android.app.UiAutomation
import android.os.Bundle
import android.view.accessibility.AccessibilityNodeInfo
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.longzhousz.ami.ui.AmiTheme
import com.longzhousz.ami.ui.GlassBackdropHost
import com.longzhousz.ami.ui.LibrarySearchField
import com.longzhousz.ami.ui.PersonalLibrarySearchLayout
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LibrarySearchFieldTest {
    @get:Rule val compose = createComposeRule()

    @Test fun searchAndClearTargetsFitThe48DpToolbarAndGrowWithLargerType() {
        val fontScale = mutableFloatStateOf(1f)
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale.floatValue)) {
                AmiTheme("light") {
                    Box(Modifier.fillMaxSize()) {
                        LibrarySearchField("Maple", {}, remember { FocusRequester() }, "搜索曲库", "search") {}
                    }
                }
            }
        }
        val field = compose.onNodeWithTag("search")
        field.assertHeightIsEqualTo(48.dp)
        compose.onNodeWithContentDescription("清空搜索").assertHeightIsEqualTo(48.dp)
        compose.runOnIdle { fontScale.floatValue = 3f }
        val largeBounds = field.getUnclippedBoundsInRoot()
        assertTrue(largeBounds.bottom - largeBounds.top > 48.dp)
    }

    @Test fun enteredQueryKeepsItsSearchScopeAndIndependentClearAction() {
        val scope = "搜索红心歌曲、专辑或艺人"
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val automation = instrumentation.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
        val appPackage = instrumentation.targetContext.packageName
        compose.setContent {
            val query = remember { mutableStateOf("Maple") }
            AmiTheme("light") {
                LibrarySearchField(query.value, { query.value = it }, remember { FocusRequester() }, scope, "search") {}
            }
        }
        val field = compose.onNodeWithTag("search")
        field.assertContentDescriptionEquals(scope).assertTextEquals("Maple")
        // A focus action leaves the caret alone. A touch also schedules cursor placement.
        field.performSemanticsAction(SemanticsActions.RequestFocus).assertIsFocused()

        fun focusedEditor() =
            automation.rootInActiveWindow?.takeIf { it.packageName == appPackage }?.findNode {
                it.packageName == appPackage && it.className == "android.widget.EditText" && it.isEditable && it.isFocused && it.text.toString() == "Maple"
            }
        compose.waitUntil(5_000) { focusedEditor() != null }
        // Let focus and window events settle before selecting text through accessibility.
        automation.waitForIdle(600, 5_000)
        val editor = requireNotNull(focusedEditor())
        val selection =
            Bundle().apply {
                putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, 1)
                putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, 4)
            }
        assertTrue(editor.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, selection))
        compose.waitUntil(5_000) { editor.refresh() && editor.textSelectionStart == 1 && editor.textSelectionEnd == 4 }
        field.assert(SemanticsMatcher.expectValue(SemanticsProperties.TextSelectionRange, TextRange(1, 4)))
        val scopeNode = requireNotNull(editor.findNode { it.contentDescription?.toString() == scope })
        assertTrue(scopeNode.isVisibleToUser)
        assertFalse(scopeNode.isScreenReaderFocusable || scopeNode.isFocusable || scopeNode.isClickable)
        compose.onNodeWithContentDescription("清空搜索").assertHasClickAction()
        val clear = requireNotNull(editor.findNode { it.contentDescription?.toString() == "清空搜索" })
        val clearButton = generateSequence(clear) { it.parent }.first { it.isClickable }
        assertNotEquals(editor, clearButton)
        assertTrue(clearButton.performAction(AccessibilityNodeInfo.ACTION_CLICK))
        field.assert(hasSetTextAction())
        compose.onNodeWithText(scope).assertIsDisplayed()
        compose.onNodeWithContentDescription("清空搜索").assertDoesNotExist()
    }

    private fun AccessibilityNodeInfo.findNode(matches: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? {
        if (matches(this)) return this
        for (index in 0 until childCount) {
            getChild(index)?.findNode(matches)?.let { return it }
        }
        return null
    }

    @Test fun searchGlassSoftensMarksDrawnOnATransparentShelf() {
        compose.setContent {
            AmiTheme("light") {
                GlassBackdropHost(
                    Modifier.size(240.dp, 160.dp).testTag("shelf"),
                    background = { Spacer(Modifier.fillMaxSize().background(Color.White)) },
                ) {
                    PersonalLibrarySearchLayout(
                        Modifier.fillMaxSize(),
                        showToolbar = true,
                        estimatedHeight = 56.dp,
                        header = { LibrarySearchField("", {}, remember { FocusRequester() }, "Find", "search") {} },
                    ) {
                        Canvas(Modifier.fillMaxSize()) {
                            val stripe = 2.dp.toPx()
                            var x = 0f
                            while (x < size.width) {
                                drawRect(Color.Black, Offset(x, 0f), Size(stripe, size.height))
                                x += stripe * 2
                            }
                        }
                    }
                }
            }
        }
        val image = compose.onNodeWithTag("shelf").captureToImage().toPixelMap()

        // The same stripes cross both scan lines. Stay between the hint and any trailing icon.
        fun contrastAt(y: Int): Float {
            val pixels = (image.width * 3 / 5..image.width * 7 / 10).map { x -> image[x, y].red }
            return pixels.max() - pixels.min()
        }

        val bareShelf = contrastAt(image.height * 3 / 4)
        val throughField = contrastAt(image.height / 6)
        assertTrue("Uncovered shelf stripes must be visible: $bareShelf", bareShelf > .8f)
        assertTrue("The field must blur the shelf stripes: $throughField", throughField < bareShelf / 10)
    }
}
