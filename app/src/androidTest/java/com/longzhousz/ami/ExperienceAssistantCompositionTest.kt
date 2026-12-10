package com.longzhousz.ami

import android.accessibilityservice.AccessibilityService
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.lifecycle.ViewModelStore
import androidx.test.espresso.Espresso.closeSoftKeyboard
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.longzhousz.ami.core.experience.ExperienceDocument
import com.longzhousz.ami.core.experience.ExperienceLayout
import com.longzhousz.ami.core.experience.ExperiencePage
import com.longzhousz.ami.core.experience.NamedExperience
import com.longzhousz.ami.data.ExperienceChatCall
import com.longzhousz.ami.data.ExperienceChatClient
import com.longzhousz.ami.data.ExperienceChatReply
import com.longzhousz.ami.data.ExperienceStore
import com.longzhousz.ami.data.LocalLibraryFixture
import com.longzhousz.ami.data.TranslationClient
import com.longzhousz.ami.ui.AmiApp
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ExperienceAssistantCompositionTest {
    @get:Rule val compose = createComposeRule()

    @Test fun previewingPanelShortcutsKeepsTheConversationComposerAndRecoveryControls() {
        val client =
            ExperienceChatClient { _, messages, _ ->
                val last = messages.last()
                if (last.getString("role") != "tool") {
                    return@ExperienceChatClient ExperienceChatReply(
                        toolCalls = listOf(ExperienceChatCall("inspect-panel", "inspect_page", """{"area":"assistant"}""")),
                    )
                }
                val result = JSONObject(last.getString("content"))
                if (last.getString("tool_call_id") == "arrange-panel") return@ExperienceChatClient ExperienceChatReply("可以查看预览。")
                assertEquals("page", result.getString("code"))
                val page = result.getJSONObject("body")
                assertEquals("assistant", page.getString("page"))
                val fixed = page.getJSONArray("fixedControls")
                assertTrue((0 until fixed.length()).any { fixed.getString(it) == "assistant_handle" })
                val editable = page.getJSONArray("editableInstances")
                val title = (0 until editable.length()).map(editable::getJSONObject).single { it.getString("type") == "assistant_title" }
                val add =
                    JSONObject()
                        .put("op", "add")
                        .put("id", "assistant_edit_1")
                        .put("type", "assistant_edit")
                        .put("beforeId", title.getString("id"))
                val args =
                    JSONObject()
                        .put("area", "assistant")
                        .put("visit", page.getLong("visit"))
                        .put("revision", page.getLong("revision"))
                        .put("preview", true)
                        .put("operations", JSONArray().put(add))
                ExperienceChatReply(toolCalls = listOf(ExperienceChatCall("arrange-panel", "edit_layout", args.toString())))
            }
        fixture(client, enabled = true) { model ->
            val original = model.experiences.state.value.layout
            compose.onNodeWithTag("experience-open").performClick()
            val request = "把面板编辑按钮放在标题上方，先预览"
            compose.onNodeWithTag("experience-input").performTextReplacement(request)
            compose.onNodeWithContentDescription("发送").assertIsEnabled().performClick()
            compose.waitUntil(10_000) { model.experiences.state.value.previewing && !model.experienceChat.state.value.running }

            val snapshot = model.experiences.state.value
            val projection = model.experienceRuntime.editorPage(ExperiencePage.ASSISTANT, snapshot)
            assertEquals(listOf("assistant_edit_1", "assistantTitle"), projection.displayedInstances.map { it.id })
            val fixed = projection.describe().getJSONArray("fixedControls")
            val fixedIds = (0 until fixed.length()).map(fixed::getString)
            assertTrue(fixedIds.containsAll(listOf("assistant_history", "assistant_composer", "assistant_manage", "assistant_handle")))
            assertFalse("assistant_close" in fixedIds)
            assertTrue(projection.editableInstances.none { it.id in fixedIds })
            val grip = compose.onNodeWithTag("experience-panel-handle")
            grip.assertIsDisplayed().assert(SemanticsMatcher.keyIsDefined(SemanticsActions.Dismiss))
            closeSoftKeyboard()
            compose.onNodeWithTag("experience-history").performScrollToIndex(0)
            val shortcut = compose.onNodeWithTag("assistant-edit-page").assertIsDisplayed().assertHasClickAction()
            val title = compose.onNode(hasText("AMI 助手") and SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
            assertTrue(shortcut.getUnclippedBoundsInRoot().top < title.getUnclippedBoundsInRoot().top)
            compose.onNodeWithTag("experience-history").assertIsDisplayed()
            compose.onNodeWithTag("experience-input").assertIsDisplayed().assertIsEnabled()
            compose.onNodeWithContentDescription("发送").assertExists()
            compose.onNodeWithTag("experience-close").assertDoesNotExist()
            val history = model.experienceChat.state.value.messages
            assertTrue(history.any { it.kind == ExperienceChatMessageKind.USER && it.text == request })

            shortcut.performClick()
            compose.onNodeWithTag("experience-editor-list").assertIsDisplayed()
            compose.onNodeWithTag("experience-editor-library").assertIsSelected()
            grip.assertIsDisplayed().assertHasClickAction()
            backTo("experience-default-choice")
            compose.onNodeWithTag("experience-edit-layout").performScrollTo().assertIsDisplayed()
            backTo("experience-input")
            compose.onNodeWithTag("experience-input").assertIsDisplayed()
            grip.assertIsDisplayed()
            compose.onNodeWithTag("experience-cancel-preview").performClick()
            compose.waitUntil(10_000) { !model.experiences.state.value.previewing }
            assertEquals(original, model.experiences.state.value.layout)
            compose.onNodeWithTag("assistant-edit-page").assertDoesNotExist()
            assertEquals(history, model.experienceChat.state.value.messages)

            compose.onNodeWithTag("experience-manage").performClick()
            compose.onNodeWithTag("experience-edit-layout").performScrollTo().performClick()
            compose
                .onNodeWithTag("experience-editor-assistant")
                .performScrollTo()
                .assertIsDisplayed()
                .performClick()
                .assertIsSelected()
            compose.onNodeWithText("预览编辑").performClick()
            compose.onNodeWithTag("experience-editor-list").performScrollToNode(hasText("添加组件"))
            compose.onNodeWithText("添加组件").performClick()
            compose.onNodeWithTag("choose-assistant_edit").performClick()
            compose.waitUntil(10_000) { model.experiences.state.value.previewing && !model.experienceRuntime.management.value.running }
            val move = hasContentDescription("上移编辑当前页面")
            compose.onNodeWithTag("experience-editor-list").performScrollToNode(move)
            compose.onNode(move).performClick()
            compose.waitUntil(10_000) {
                model.experiences.state.value.layout.pages[ExperiencePage.ASSISTANT]
                    ?.firstOrNull()
                    ?.id == "assistant_edit_1"
            }
            compose.onNodeWithText("查看页面").performClick()
            val manual = model.experienceRuntime.editorPage(ExperiencePage.ASSISTANT, model.experiences.state.value)
            assertEquals(projection.displayedInstances, manual.displayedInstances)
            compose.onNodeWithTag("experience-history").performScrollToIndex(0)
            compose.onNodeWithTag("assistant-edit-page").assertIsDisplayed()
            compose.onNodeWithTag("experience-cancel-preview").performClick()
            compose.waitUntil(10_000) { !model.experiences.state.value.previewing }
            assertEquals(original, model.experiences.state.value.layout)
            backTo("experience-open")
            compose.onNodeWithTag("experience-panel").assertDoesNotExist()
            compose.onNodeWithTag("experience-open").assertIsDisplayed()
        }
    }

    @Test fun offlineSettingsCanRestoreAnExperienceWithEmptyPanelAndShell() {
        val empty = ExperienceLayout(mapOf(ExperiencePage.ASSISTANT to emptyList(), ExperiencePage.SHELL to emptyList()))
        val saved = ExperienceDocument(listOf(NamedExperience("empty", "空白面板", empty)), "empty")
        fixture(ExperienceChatClient { _, _, _ -> error("Offline recovery called the model") }, enabled = false, saved = saved) { model ->
            assertFalse(model.hasKey.value)
            compose.onNodeWithTag("experience-open").assertDoesNotExist()
            compose.onNodeWithContentDescription("设置").performClick()
            compose.onNodeWithText("我的体验").performScrollTo().performClick()
            compose.onNodeWithTag("experience-default-choice").performClick()
            compose.waitUntil(10_000) { model.experiences.state.value.activeId == null }
            val restored = model.experiences.state.value
            assertNull(restored.layout.pages[ExperiencePage.ASSISTANT])
            assertEquals(
                listOf("assistant_title"),
                model.experienceRuntime
                    .editorPage(ExperiencePage.ASSISTANT, restored)
                    .displayedInstances
                    .map { it.type },
            )
            compose.onNodeWithTag("experience-panel-handle").performClick()
            compose.onNodeWithContentDescription("曲库").assertIsDisplayed()
            compose.onNodeWithContentDescription("设置").assertIsDisplayed()
        }
    }

    private fun backTo(targetTag: String) {
        assertTrue(InstrumentationRegistry.getInstrumentation().uiAutomation.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK))
        compose.waitUntil(5_000) { compose.onAllNodesWithTag(targetTag).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun fixture(
        client: ExperienceChatClient,
        enabled: Boolean,
        saved: ExperienceDocument = ExperienceDocument(),
        test: (AmiViewModel) -> Unit,
    ) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val app = instrumentation.targetContext.applicationContext as AmiApplication
        LocalLibraryFixture(app).use { fixture ->
            val repository = fixture.repository
            if (enabled) repository.secrets.save("panel-fixture")
            repository.prefs
                .edit()
                .putBoolean("assistantButtonEnabled", enabled)
                .apply()
            runBlocking { fixture.load() }
            val owner = ViewModelStore()
            var bytes = saved.encode().toByteArray()
            val mounted = mutableStateOf(true)
            lateinit var model: AmiViewModel
            try {
                instrumentation.runOnMainSync {
                    model =
                        AmiViewModel(
                            app,
                            { repo, catalog -> TranslationClient(repo, catalog) },
                            experienceChatClient = client,
                            readExperienceKey = { if (enabled) "panel-fixture" else null },
                            experienceStore = ExperienceStore({ bytes }, { bytes = it }),
                            repository = repository,
                        )
                    owner.put("assistant-composition", model)
                }
                compose.waitUntil(10_000) { model.experiences.state.value.ready }
                compose.setContent { if (mounted.value) AmiApp(model, {}, {}, {}, {}, {}) }
                test(model)
            } finally {
                compose.runOnIdle { mounted.value = false }
                compose.waitForIdle()
                instrumentation.runOnMainSync { owner.clear() }
            }
        }
    }
}
