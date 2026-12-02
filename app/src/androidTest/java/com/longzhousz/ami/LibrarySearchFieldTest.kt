package com.longzhousz.ami

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.longzhousz.ami.ui.AmiTheme
import com.longzhousz.ami.ui.GlassBackdropHost
import com.longzhousz.ami.ui.LibrarySearchField
import com.longzhousz.ami.ui.PersonalLibrarySearchLayout
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LibrarySearchFieldTest {
    @get:Rule val compose = createComposeRule()

    @Test fun enteredQueryKeepsItsSearchScopeAndIndependentClearAction() {
        val scope = "搜索红心歌曲、专辑或艺人"
        compose.setContent {
            val query = remember { mutableStateOf("Maple") }
            AmiTheme("light") {
                LibrarySearchField(query.value, { query.value = it }, remember { FocusRequester() }, scope, "search") {}
            }
        }
        val field = compose.onNodeWithTag("search")
        field.assertContentDescriptionEquals(scope).assertTextEquals("Maple")
        compose.onNodeWithContentDescription("清空搜索").assertHasClickAction().performClick()
        field.assert(hasSetTextAction())
        compose.onNodeWithText(scope).assertIsDisplayed()
        compose.onNodeWithContentDescription("清空搜索").assertDoesNotExist()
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
