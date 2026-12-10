package com.longzhousz.ami

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.longzhousz.ami.core.ModelProvider
import com.longzhousz.ami.core.TranslationModel
import com.longzhousz.ami.data.TranslationModelState
import com.longzhousz.ami.ui.AmiTheme
import com.longzhousz.ami.ui.ChatModelChoiceDialog
import com.longzhousz.ami.ui.TranslationModelDialog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ChatModelDirectoryTest {
    @get:Rule val compose = createComposeRule()

    @Test fun selectsRemoteModelsAndKeepsPendingChoiceWhenTheDirectoryChanges() {
        val provider = ModelProvider.SILICONFLOW
        val remote = (1..200).map { TranslationModel("remote-$it", "目录型号 $it") }
        val state = mutableStateOf(TranslationModelState(remote, provider.defaultModel, provider = provider, chatModel = remote.last().id))
        var saved: String? = null
        compose.setContent { AmiTheme("light") { ChatModelChoiceDialog(state.value, { id, _ -> saved = id }, {}) } }

        compose.onNodeWithText(remote.last().name).assertIsDisplayed().assertIsSelected()
        compose.onNodeWithText("目录型号 150").assertDoesNotExist()
        compose.onNodeWithTag("chat-model-dialog").performScrollToKey("remote-150")
        compose.onNodeWithText("目录型号 150").performClick()
        compose.runOnIdle { state.value = state.value.copy(models = emptyList()) }
        compose.onNodeWithTag("chat-model-dialog").performScrollToKey("remote-150")
        compose.onNodeWithText("remote-150").assertIsSelected()
        compose.onNodeWithText(provider.defaultModel).assertExists()
        compose.onNodeWithText("保存").performClick()
        assertEquals("remote-150", saved)
    }

    @Test fun editingAPreviouslySavedManualIdSurvivesDirectoryRefresh() {
        val provider = ModelProvider.MOONSHOT
        val savedModel = "private-model"
        val state = mutableStateOf(TranslationModelState(emptyList(), provider.defaultModel, provider = provider, chatModel = savedModel))
        var saved: String? = null
        compose.setContent { AmiTheme("dark") { ChatModelChoiceDialog(state.value, { id, _ -> saved = id }, {}) } }

        compose.onNode(hasSetTextAction()).assertTextContains(savedModel).performTextReplacement("new-deployment")
        compose.runOnIdle { state.value = state.value.copy(models = listOf(TranslationModel(savedModel))) }
        compose.onNode(hasSetTextAction()).assertTextContains("new-deployment").performImeAction()
        compose.runOnIdle { assertNull(saved) }
        compose
            .onNodeWithText("保存")
            .assertIsDisplayed()
            .assertIsEnabled()
            .performSemanticsAction(SemanticsActions.OnClick)
        compose.runOnIdle { assertEquals("new-deployment", saved) }
    }

    @Test fun toolChoiceFollowsTheExactModelAndOnlyCommitsOnSave() {
        val provider = ModelProvider.ALIBABA
        val custom = "owner/my-text-model"
        val model =
            mutableStateOf(
                TranslationModelState(emptyList(), provider.defaultModel, provider = provider, chatModel = custom, textOnlyChatModels = setOf(custom)),
            )
        val restoration = StateRestorationTester(compose)
        val saves = mutableListOf<Pair<String, Boolean>>()
        val open = mutableStateOf(true)
        restoration.setContent {
            AmiTheme("dark") {
                if (open.value) ChatModelChoiceDialog(model.value, { id, tools -> saves += id to tools }, { open.value = false })
            }
        }

        val toggle = compose.onNodeWithText("允许此模型操作 AMI")
        val list = compose.onNodeWithTag("chat-model-dialog")

        fun showToggle() = list.performScrollToNode(hasText("允许此模型操作 AMI"))
        showToggle()
        toggle.assertIsOff().performClick()
        restoration.emulateSavedInstanceStateRestore()
        showToggle()
        toggle.assertIsOn()
        compose.onNodeWithText("取消").performClick()
        assertEquals(emptyList<Pair<String, Boolean>>(), saves)
        compose.runOnIdle { open.value = true }
        showToggle()
        toggle.assertIsOff()
        compose.runOnIdle { model.value = model.value.copy(textOnlyChatModels = emptySet()) }
        toggle.assertIsOn()
        list.performScrollToKey(provider.defaultModel)
        compose.onNodeWithText(provider.defaultModel).performClick()
        showToggle()
        toggle.assertIsOn().performClick()
        compose.onNodeWithText("保存").performClick()
        assertEquals(listOf(provider.defaultModel to false), saves)
    }

    @Test fun aFixedTextServiceExplainsItsCapabilitiesWithoutAnEnabledSwitch() {
        val provider = ModelProvider.BAICHUAN
        val model = TranslationModelState(emptyList(), provider.defaultModel, provider = provider)
        var saved: Pair<String, Boolean>? = null
        compose.setContent { AmiTheme("light") { ChatModelChoiceDialog(model, { id, tools -> saved = id to tools }, {}) } }
        compose.onNodeWithText("此连接支持文字对话与翻译。").assertIsDisplayed()
        compose.onNodeWithText("允许此模型操作 AMI").assertDoesNotExist()
        compose.onNodeWithText("保存").performClick()
        assertEquals(provider.defaultModel to false, saved)
    }

    @Test fun literalCustomTranslationModelAndHandTypedDraftRemainIndependentAfterRecreation() {
        val state =
            TranslationModelState(
                listOf(TranslationModel("custom", "目录中的型号")),
                selection = "custom",
                provider = ModelProvider.ALIBABA,
            )
        val restoration = StateRestorationTester(compose)
        var saved: String? = null
        restoration.setContent { AmiTheme("light") { TranslationModelDialog(state, false, {}, {}, { saved = it }, {}) } }

        val preset = compose.onNodeWithText("目录中的型号")
        val manual = compose.onNodeWithText("手动输入模型 ID")
        preset.assertIsSelected()
        manual.assertIsNotSelected()
        compose.onNodeWithTag("custom-model-id").assertDoesNotExist()
        manual.performClick()
        compose.onNodeWithTag("custom-model-id").performTextReplacement("hand-typed-id")
        preset.performScrollTo().performClick()
        compose.onNodeWithText("保存").performClick()
        assertEquals("custom", saved)
        manual.performScrollTo().performClick()
        restoration.emulateSavedInstanceStateRestore()
        manual.assertIsSelected()
        preset.performScrollTo().assertIsNotSelected()
        compose.onNodeWithTag("custom-model-id").performScrollTo().assertTextContains("hand-typed-id")
        compose.onNodeWithText("保存").performClick()
        assertEquals("hand-typed-id", saved)
    }
}
