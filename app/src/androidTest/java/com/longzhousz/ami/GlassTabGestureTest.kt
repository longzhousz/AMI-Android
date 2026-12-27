package com.longzhousz.ami

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.longzhousz.ami.ui.AmiTheme
import com.longzhousz.ami.ui.GlassTabStrip
import com.longzhousz.ami.ui.LibrarySegments
import com.longzhousz.ami.ui.LocalMotionEnabled
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class GlassTabGestureTest {
    @get:Rule val compose = createComposeRule()

    @Test fun alternateSegmentWaitsForAHoldAndCancelsWithoutCommitting() {
        val changes = mutableListOf<Int>()
        compose.setContent {
            AmiTheme("light") {
                CompositionLocalProvider(LocalMotionEnabled provides true) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        GlassTabStrip(2, 0, { changes += it }, lensTag = "segment-lens") { keyboard ->
                            repeat(2) { Box(keyboard(it).size(88.dp, 48.dp).testTag("segment-$it")) }
                        }
                    }
                }
            }
        }
        val lens = compose.onNodeWithTag("segment-lens", useUnmergedTree = true)
        val alternate = compose.onNodeWithTag("segment-1")
        val target =
            alternate
                .fetchSemanticsNode()
                .boundsInRoot.center.x
        compose.mainClock.autoAdvance = false
        try {
            alternate.performTouchInput { down(center) }
            compose.mainClock.advanceTimeBy(48)
            lens.assertDoesNotExist()
            compose.mainClock.advanceTimeBy(450)
            assertEquals(
                target,
                lens
                    .fetchSemanticsNode()
                    .boundsInRoot.center.x,
                2f,
            )
            alternate.performTouchInput { cancel() }
            compose.mainClock.advanceTimeBy(1200)
            lens.assertDoesNotExist()
            compose.runOnIdle { assertEquals(emptyList<Int>(), changes) }
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }

    @Test fun reducedMotionDragCanReturnToTheOriginalSegmentOrCommitOnRelease() {
        var selection by mutableIntStateOf(0)
        val changes = mutableListOf<Int>()
        compose.setContent {
            AmiTheme("light") {
                CompositionLocalProvider(LocalMotionEnabled provides false) {
                    Box(Modifier.testTag("segments")) {
                        LibrarySegments(listOf("专辑", "歌曲"), selection, listOf("albums", "songs")) {
                            selection = it
                            changes += it
                        }
                    }
                }
            }
        }
        val strip = compose.onNodeWithTag("segments")
        val albums = compose.onNodeWithTag("albums")
        val songs = compose.onNodeWithTag("songs")
        val origin = strip.fetchSemanticsNode().boundsInRoot.topLeft
        val from = albums.fetchSemanticsNode().boundsInRoot.center - origin
        val to = songs.fetchSemanticsNode().boundsInRoot.center - origin
        strip.performTouchInput {
            down(from)
            moveTo(to)
            moveTo(from)
            up()
        }
        albums.assertIsSelected()
        strip.performTouchInput {
            down(from)
            moveTo(to)
        }
        albums.assertIsSelected()
        compose.runOnIdle { assertEquals(emptyList<Int>(), changes) }
        strip.performTouchInput { up() }
        songs.assertIsSelected()
        compose.runOnIdle { assertEquals(listOf(1), changes) }
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun cancelledDragKeepsTheViewAndReleasedDragSelectsTheTabUnderTheFingerInEitherDirection() {
        var direction by mutableStateOf(LayoutDirection.Ltr)
        var selection by mutableIntStateOf(0)
        val changes = mutableListOf<Int>()
        lateinit var inputMode: InputModeManager
        val tags = listOf("albums", "songs")
        compose.setContent {
            inputMode = LocalInputModeManager.current
            AmiTheme("light") {
                CompositionLocalProvider(LocalLayoutDirection provides direction) {
                    Box(Modifier.testTag("segments")) {
                        LibrarySegments(listOf("专辑", "歌曲"), selection, tags) {
                            changes += it
                            selection = it
                        }
                    }
                }
            }
        }
        for (layoutDirection in listOf(LayoutDirection.Ltr, LayoutDirection.Rtl)) {
            compose.runOnIdle {
                direction = layoutDirection
                selection = 0
                changes.clear()
            }
            val strip = compose.onNodeWithTag("segments")
            val albums = compose.onNodeWithTag("albums")
            val songs = compose.onNodeWithTag("songs")
            val origin = strip.fetchSemanticsNode().boundsInRoot.topLeft
            val from = albums.fetchSemanticsNode().boundsInRoot.center - origin
            val to = songs.fetchSemanticsNode().boundsInRoot.center - origin
            strip.performTouchInput {
                down(from)
                moveTo(to)
                cancel()
            }
            albums.assertIsSelected()
            compose.runOnIdle { assertEquals(emptyList<Int>(), changes) }
            strip.performTouchInput { swipe(from, to, durationMillis = 280) }
            songs.assertIsSelected().assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab))
            albums.assertIsNotSelected()
            compose.runOnIdle { assertEquals(listOf(1), changes) }
            albums.performClick().assertIsSelected()
            compose.runOnIdle { inputMode.requestInputMode(InputMode.Keyboard) }
            albums.performSemanticsAction(SemanticsActions.RequestFocus).assertIsFocused()
            albums.performKeyInput {
                pressKey(if (layoutDirection == LayoutDirection.Ltr) Key.DirectionRight else Key.DirectionLeft)
            }
            songs.assertIsSelected().assertIsFocused()
            songs.performKeyInput { pressKey(Key.MoveHome) }
            albums.assertIsSelected().assertIsFocused()
        }
    }
}
