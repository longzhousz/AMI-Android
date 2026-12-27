package com.longzhousz.ami

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.longzhousz.ami.core.ModelProvider
import com.longzhousz.ami.core.TranslationModel
import com.longzhousz.ami.core.TranslationModels
import com.longzhousz.ami.data.TranslationModelState
import com.longzhousz.ami.ui.AmiTheme
import com.longzhousz.ami.ui.ModelKeyDialog
import com.longzhousz.ami.ui.ProviderChoiceDialog
import com.longzhousz.ami.ui.TranslationModelDialog
import com.longzhousz.ami.ui.TranslationStyleEditor
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class TranslationModelDialogTest {
    @get:Rule val compose = createComposeRule()

    @Test fun compactStyleEditorKeepsTheVisibleFieldFocusedAndTheMultilineSelectionEditable() {
        val compact = mutableStateOf(false)
        val draft = mutableStateOf(TextFieldValue("甲\n乙"))
        compose.setContent {
            AmiTheme("light") {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = 2f)) {
                    Box(Modifier.size(315.dp, if (compact.value) 92.dp else 290.dp)) {
                        TranslationStyleEditor(draft.value, { draft.value = it }, compact.value, {})
                    }
                }
            }
        }
        val field = compose.onNode(hasSetTextAction())
        field.performScrollTo().performClick()
        field.performSemanticsAction(SemanticsActions.SetSelection) { select -> assertTrue(select(2, 3, false)) }
        compose.runOnIdle { compact.value = true }
        field.assertIsDisplayed().assertIsFocused().assert(SemanticsMatcher.expectValue(SemanticsProperties.TextSelectionRange, TextRange(2, 3)))
        assertTrue(field.fetchSemanticsNode().boundsInRoot.height >= with(compose.density) { 56.dp.toPx() })
        compose.onNodeWithText("恢复默认风格").assertDoesNotExist()
        field.performTextInput("丙\n丁")
        compose.runOnIdle { compact.value = false }
        field.assertTextEquals("甲\n丙\n丁")
        compose.onNodeWithText("恢复默认风格").performScrollTo().assertIsDisplayed()
    }

    @Test fun reopeningProviderListStartsWithTheCurrentChoiceInView() {
        val current = ModelProvider.entries.last()
        val first = ModelProvider.entries.first()
        var selected: ModelProvider? = null
        compose.setContent { AmiTheme("light") { ProviderChoiceDialog(current, { selected = it }, {}) } }
        compose.onNodeWithText(current.displayName).assertIsDisplayed().assertIsSelected()
        compose.onNodeWithTag("model-providers").performScrollToKey(first.id)
        compose.onNodeWithText(first.displayName).performClick()
        assertEquals(first, selected)
    }

    @Test fun failedKeySaveKeepsTheDraftForRetry() {
        val provider = ModelProvider.ALIBABA
        val firstWrite = CompletableDeferred<Boolean>()
        var attempts = 0
        var closed = false
        compose.setContent {
            AmiTheme("light") {
                ModelKeyDialog(provider, false, { target, value ->
                    assertEquals(provider, target)
                    assertEquals("local-fixture", value)
                    if (++attempts == 1) firstWrite.await() else true
                }) { closed = true }
            }
        }
        val field = compose.onNode(hasSetTextAction())
        field.assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Password))
        field.performTextInput("local-fixture")
        field.performImeAction()
        compose.runOnIdle { assertEquals(0, attempts) }
        val save = compose.onNodeWithText("加密保存")
        val original = save.fetchSemanticsNode()
        val width = original.boundsInRoot.width
        val click = requireNotNull(save.fetchSemanticsNode().config[SemanticsActions.OnClick].action)
        compose.runOnIdle {
            click()
            click()
        }
        save.assertIsNotEnabled().assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "保存中"))
        assertEquals(original.id, save.fetchSemanticsNode().id)
        assertEquals(width, save.fetchSemanticsNode().boundsInRoot.width, 1f)
        compose.onNodeWithText("取消").assertIsNotEnabled()
        compose.runOnIdle {
            assertEquals(1, attempts)
            firstWrite.complete(false)
        }
        compose.onNodeWithText("保存失败，请重试").assertExists()
        save.assertIsEnabled().assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "重新保存"))
        assertEquals(original.id, save.fetchSemanticsNode().id)
        assertEquals(width, save.fetchSemanticsNode().boundsInRoot.width, 1f)
        assertFalse(closed)
        save.performClick()
        compose.runOnIdle { assertTrue(closed) }
        assertEquals(2, attempts)
    }

    @Test fun cancellingOrRestoringTheCredentialDialogDropsTheDraftWithoutWriting() {
        val restore = StateRestorationTester(compose)
        val open = mutableStateOf(true)
        var writes = 0
        restore.setContent {
            AmiTheme("light") {
                if (open.value) {
                    ModelKeyDialog(ModelProvider.SPARK, true, { _, _ ->
                        writes++
                        true
                    }) { open.value = false }
                }
            }
        }
        val field = compose.onNode(hasSetTextAction())
        val save = compose.onNodeWithText("加密保存")
        field.performTextInput("fixture-only")
        field.performImeAction()
        save.assertIsEnabled()
        compose.onNodeWithContentDescription("清空输入的密钥").performClick()
        save.assertIsNotEnabled()
        compose.runOnIdle { assertEquals(0, writes) }
        field.performTextInput("fresh-draft")
        compose.onNodeWithText("取消").performClick()
        compose.runOnIdle { open.value = true }
        save.assertIsNotEnabled()
        field.performTextInput("second-fixture")
        restore.emulateSavedInstanceStateRestore()
        save.assertIsNotEnabled()
        field.assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Password))
        compose.runOnIdle { assertEquals(0, writes) }
    }

    @Test fun largeDirectoryKeepsSelectedModelFirstAndLoadsDistantRowsOnDemand() {
        val options = (1..200).map { TranslationModel("fixture-$it") }
        val last = options.last().id
        val state = TranslationModelState(options, last, provider = com.longzhousz.ami.core.ModelProvider.ALIBABA)
        var saved: String? = null
        compose.setContent { AmiTheme("light") { TranslationModelDialog(state, false, {}, {}, { saved = it }, {}) } }
        compose.onNodeWithText(last).assertIsDisplayed()
        compose.onNodeWithText("fixture-180").assertDoesNotExist()
        compose.onNodeWithTag("translation-model-dialog").performScrollToKey("fixture-180")
        compose.onNodeWithText("fixture-180").performClick()
        compose.onNodeWithText("保存").performClick()
        assertEquals("fixture-180", saved)
    }

    @Test fun refreshingOfficialChoicesPreservesTheManualDraftUntilSaved() {
        val state = mutableStateOf(TranslationModelState(TranslationModels.defaults, TranslationModels.AUTO_FLASH, updatedAt = 1_792_857_600_000L))
        var selection: String? = null
        var refreshes = 0
        var updates: Boolean? = null
        compose.setContent {
            AmiTheme("dark") { TranslationModelDialog(state.value, true, { refreshes++ }, { updates = it }, { selection = it }, {}) }
        }
        compose.onNodeWithText("立即更新预设").performScrollTo().performClick()
        assertEquals(1, refreshes)
        compose.onNodeWithText("手动选择").performScrollTo().performClick()
        compose.onNodeWithText("手动输入模型 ID").performScrollTo().performClick()
        compose.onNodeWithTag("custom-model-id").performScrollTo().performTextInput("future-translation-model")
        compose.runOnIdle { state.value = state.value.copy(models = listOf(TranslationModel("deepseek-flash", "DeepSeek-V5-Flash"))) }
        compose.onNodeWithTag("custom-model-id").assertTextContains("future-translation-model").performImeAction()
        compose.runOnIdle { assertNull(selection) }
        compose
            .onNodeWithText("保存")
            .assertIsDisplayed()
            .assertIsEnabled()
            .performSemanticsAction(SemanticsActions.OnClick)
        compose.runOnIdle { assertEquals("future-translation-model", selection) }
        assertEquals(true, updates)
    }

    @Test fun missingKeyAndFailedRefreshKeepOfflineChoicesAvailableAndCancelHasNoEffects() {
        var saved = false
        compose.setContent {
            AmiTheme("dark") {
                TranslationModelDialog(
                    TranslationModelState(
                        TranslationModels.defaults,
                        TranslationModels.AUTO_FLASH,
                        error = "更新失败：网络暂不可用。已保留现有预设。",
                    ),
                    false,
                    {},
                    { saved = true },
                    { saved = true },
                    {},
                )
            }
        }
        compose.onNodeWithText("立即更新预设").performScrollTo().assertIsNotEnabled()
        compose.onNodeWithText("更新失败：网络暂不可用。已保留现有预设。").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("自动跟随最新 Flash").performScrollTo().performClick()
        compose.onNodeWithText("保存").assertIsEnabled()
        compose.onNodeWithTag("automatic-model-updates").performScrollTo().performClick()
        compose.onNodeWithText("取消").performClick()
        assertFalse(saved)
    }

    @Test fun officialLatestModelNameAndRefreshStatusAreReadable() {
        val state =
            TranslationModelState(
                listOf(
                    TranslationModel("deepseek-flash", "DeepSeek-V4.1-Flash"),
                    TranslationModel("deepseek-v4-pro", "DeepSeek-V4-Pro"),
                ),
                TranslationModels.AUTO_FLASH,
                updatedAt = 1_792_857_600_000L,
            )
        compose.setContent { AmiTheme("dark") { TranslationModelDialog(state, true, {}, {}, {}, {}) } }
        compose.onNodeWithText("自动跟随最新 Flash").performScrollTo().assertIsDisplayed()
        compose.onAllNodesWithText("DeepSeek-V4.1-Flash").onFirst().assertIsDisplayed()
        val bitmap = compose.onNodeWithTag("translation-model-dialog").captureToImage().asAndroidBitmap()
        val root = File(InstrumentationRegistry.getInstrumentation().targetContext.filesDir, "qa").apply { mkdirs() }
        File(root, "translation-models.png").outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
    }
}
