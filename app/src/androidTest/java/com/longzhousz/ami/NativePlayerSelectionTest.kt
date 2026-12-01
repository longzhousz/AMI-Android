package com.longzhousz.ami

import android.app.UiAutomation
import android.view.accessibility.AccessibilityNodeInfo
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.longzhousz.ami.core.Song
import com.longzhousz.ami.core.experience.ExperienceComponent
import com.longzhousz.ami.playback.PlaybackState
import com.longzhousz.ami.ui.AmiTheme
import com.longzhousz.ami.ui.AssistantReturnFocus
import com.longzhousz.ami.ui.LocalAssistantReturnFocus
import com.longzhousz.ami.ui.PlayerActions
import com.longzhousz.ami.ui.PlayerContent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class NativePlayerSelectionTest {
    @get:Rule val compose = createComposeRule()

    private val song = Song("native-selection", "file:///unused", folder = "qa", title = "现场组件", duration = 90_000)
    private val controls =
        mapOf(
            "加入喜欢" to ExperienceComponent("controls.favorite", "favorite_toggle", parentId = "controls.track"),
            "上一首" to ExperienceComponent("controls.previous", "previous_track", parentId = "controls.transport"),
            "播放" to ExperienceComponent("controls.play", "play_pause", parentId = "controls.transport"),
            "下一首" to ExperienceComponent("controls.next", "next_track", parentId = "controls.transport"),
        )

    @Test fun touchAndAccessibilitySelectTheSameFourNativeButtonsWithoutTriggeringTheirActions() {
        val clicks = mutableListOf<String>()
        val selections = mutableListOf<ExperienceComponent>()
        val focus = AssistantReturnFocus()
        val actions = recordingActions(clicks)
        compose.setContent {
            CompositionLocalProvider(LocalAssistantReturnFocus provides focus) {
                AmiTheme("dark") {
                    PlayerContent(song, PlaybackState(), null, false, actions, onSelectComponent = { selections += it })
                }
            }
        }
        for ((label, component) in controls) {
            val button = compose.onNodeWithContentDescription(label).assertIsDisplayed().assertHasClickAction()
            val bounds = button.getUnclippedBoundsInRoot()
            assertTrue(bounds.right - bounds.left >= 48.dp && bounds.bottom - bounds.top >= 48.dp)
            val config = button.fetchSemanticsNode().config
            assertEquals(Role.Button, config[SemanticsProperties.Role])
            assertEquals("选中并打开 AMI 助手", config[SemanticsActions.OnLongClick].label)

            repeat(2) { button.performTouchInput { longClick() } }
            button.performSemanticsAction(SemanticsActions.OnLongClick) { assertTrue(it()) }
            compose.runOnIdle {
                assertEquals(listOf(component, component, component), selections)
                assertEquals("player:${component.id}", focus.origin)
                assertTrue(clicks.isEmpty())
            }
            button.performTouchInput { click() }
            compose.runOnIdle {
                assertEquals(listOf(label), clicks)
                assertEquals(3, selections.size)
                clicks.clear()
                selections.clear()
            }
        }
    }

    @Test fun platformAccessibilityLongClickSelectsTheFavoriteWithoutFavoriting() {
        val clicks = mutableListOf<String>()
        val selections = mutableListOf<ExperienceComponent>()
        val actions = recordingActions(clicks)
        compose.setContent {
            AmiTheme("dark") {
                PlayerContent(song, PlaybackState(), null, false, actions, onSelectComponent = { selections += it })
            }
        }
        compose.waitForIdle()
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val automation = instrumentation.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
        var favorite: AccessibilityNodeInfo? = null
        compose.waitUntil(10_000) {
            val root = automation.rootInActiveWindow
            favorite = root?.takeIf { it.packageName == instrumentation.targetContext.packageName }?.favoriteAccessibilityButton()
            favorite != null
        }
        val button = checkNotNull(favorite)
        val longClick = button.actionList.single { it.id == AccessibilityNodeInfo.ACTION_LONG_CLICK }
        assertEquals("选中并打开 AMI 助手", longClick.label.toString())
        assertTrue(button.performAction(longClick.id))
        compose.runOnIdle {
            assertEquals(listOf(controls.getValue("加入喜欢")), selections)
            assertTrue(clicks.isEmpty())
        }
    }

    private fun AccessibilityNodeInfo.favoriteAccessibilityButton(): AccessibilityNodeInfo? {
        if (contentDescription?.toString() == "加入喜欢" || text?.toString() == "加入喜欢") {
            // Compose may expose the icon's accessible name on a child of the actionable button.
            return generateSequence(this) { it.parent }.firstOrNull { it.isClickable }
        }
        for (index in 0 until childCount) {
            getChild(index)?.favoriteAccessibilityButton()?.let { return it }
        }
        return null
    }

    @Test fun disablingAssistantPreservesNativeActionsAndTheirChangingLabels() {
        var assistantEnabled by mutableStateOf(true)
        var liked by mutableStateOf(false)
        var playing by mutableStateOf(false)
        var selections = 0
        var skips = 0
        compose.setContent {
            AmiTheme("dark") {
                PlayerContent(
                    song.copy(favorite = liked),
                    PlaybackState(playing = playing),
                    null,
                    false,
                    PlayerActions(favorite = { liked = !liked }, toggle = { playing = !playing }, previous = { skips-- }, next = { skips++ }),
                    onSelectComponent = if (assistantEnabled) { _ -> selections++ } else null,
                )
            }
        }
        compose.runOnIdle { assistantEnabled = false }
        for (label in controls.keys) compose.onNodeWithContentDescription(label).assert(noSelection)
        compose.onNodeWithContentDescription("加入喜欢").performTouchInput { click() }
        compose.onNodeWithContentDescription("取消喜欢").assertIsDisplayed().assert(noSelection)
        compose.onNodeWithContentDescription("播放").performTouchInput { click() }
        compose.onNodeWithContentDescription("暂停").assertIsDisplayed().assert(noSelection)
        compose.onNodeWithContentDescription("下一首").performTouchInput { click() }
        compose.runOnIdle {
            assertEquals(1, skips)
            assertEquals(0, selections)
            assistantEnabled = true
        }
        compose.onNodeWithContentDescription("取消喜欢").performTouchInput { longClick() }
        compose.onNodeWithContentDescription("暂停").performSemanticsAction(SemanticsActions.OnLongClick) { assertTrue(it()) }
        compose.runOnIdle {
            assertTrue(liked && playing)
            assertEquals(2, selections)
        }
    }

    @Test fun disabledButtonsAndExternalPlaybackRespectNativePermissions() {
        val clicks = mutableListOf<String>()
        val active = recordingActions(clicks)
        var actions by mutableStateOf(active)
        compose.setContent {
            AmiTheme("dark") {
                PlayerContent(song, PlaybackState(), null, false, actions, onSelectComponent = { error("Unavailable selection: ${it.id}") })
            }
        }
        compose.runOnIdle { actions = active.copy(canFavorite = false, canPrevious = false, canToggle = false, canNext = false) }
        for (label in controls.keys) {
            val button = compose.onNodeWithContentDescription(label).assertIsNotEnabled().assert(noSelection)
            button.performTouchInput { longClick() }
            button.performTouchInput { click() }
        }
        compose.runOnIdle {
            assertTrue(clicks.isEmpty())
            actions = active.copy(external = true, canPrevious = false)
        }
        compose.onNodeWithContentDescription("加入喜欢").assertDoesNotExist()
        compose.onNodeWithContentDescription("上一首").assertIsNotEnabled().assert(noSelection)
        for (label in listOf("播放", "下一首")) {
            compose
                .onNodeWithContentDescription(label)
                .assertIsEnabled()
                .assert(noSelection)
                .performTouchInput { click() }
        }
        compose.runOnIdle { assertEquals(listOf("播放", "下一首"), clicks) }
    }

    private val noSelection = SemanticsMatcher.keyNotDefined(SemanticsActions.OnLongClick)

    private fun recordingActions(clicked: MutableList<String>) =
        PlayerActions(
            favorite = { clicked += "加入喜欢" },
            previous = { clicked += "上一首" },
            toggle = { clicked += "播放" },
            next = { clicked += "下一首" },
        )
}
