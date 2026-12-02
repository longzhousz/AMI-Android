package com.longzhousz.ami.data

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.longzhousz.ami.core.ModelProvider
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ChatToolModelPreferenceTest {
    @Test fun savesIndependentLocalChoicesAndKeepsTranslationAndBackupSettingsIntact() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "qa-chat-tools-${System.nanoTime()}"
        val prefs = context.getSharedPreferences(name, Context.MODE_PRIVATE)

        fun reopen() = TranslationModelCatalog(prefs, { null }, FakeDeepSeekApi())
        val provider = ModelProvider.ALIBABA
        val first = "owner/Foo-01"
        val second = "owner/foo-01"
        try {
            val catalog = reopen()
            catalog.selectProvider(provider)
            catalog.select("pinned-translation")
            catalog.selectChatModel(first)
            val original = catalog.state.value
            val exportBefore = PersonalDataBackup.settings(prefs)
            catalog.selectChatModel(first, allowTools = false)
            val off = catalog.state.value
            assertTrue(off.chatGeneration > original.chatGeneration)
            assertTrue(off.sameTranslationConfiguration(original))
            assertEquals(exportBefore, PersonalDataBackup.settings(prefs))
            assertFalse(off.allowsChatTools())
            assertTrue(off.allowsChatTools(second))
            catalog.selectChatModel(second, allowTools = false)
            assertTrue(catalog.state.value.sameTranslationConfiguration(original))
            catalog.selectChatModel(first)
            assertFalse(catalog.state.value.allowsChatTools())

            catalog.selectProvider(ModelProvider.SILICONFLOW)
            catalog.selectChatModel(first)
            assertTrue(catalog.state.value.allowsChatTools())
            catalog.selectProvider(provider)
            val reopened = reopen()
            assertEquals(first, reopened.state.value.chatModel)
            assertEquals("pinned-translation", reopened.state.value.selection)
            assertFalse(reopened.state.value.allowsChatTools(first))
            assertFalse(reopened.state.value.allowsChatTools(second))
            reopened.restore(exportBefore)
            assertFalse(reopened.state.value.allowsChatTools(first))
            reopened.selectChatModel(first, allowTools = true)
            val restored = reopen().state.value
            assertTrue(restored.allowsChatTools(first))
            assertFalse(restored.allowsChatTools(second))
        } finally {
            context.deleteSharedPreferences(name)
        }
    }

    @Test fun fixedTextConnectionsCannotBeEnabledAndKeyChangesKeepRequestRevisionsMonotonic() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "qa-chat-tools-revisions-${System.nanoTime()}"
        val prefs = context.getSharedPreferences(name, Context.MODE_PRIVATE)
        try {
            val catalog = TranslationModelCatalog(prefs, { null }, FakeDeepSeekApi())
            repeat(4) { catalog.selectChatModel("deployment", allowTools = it % 2 == 0) }
            val last = catalog.state.value
            catalog.keyChange(last.provider, writing = true)
            val saving = catalog.state.value
            assertTrue(saving.requestRevision > last.requestRevision)
            assertEquals(last.chatGeneration, saving.chatGeneration)
            catalog.keyChange(last.provider, writing = false, saved = false)
            val failed = catalog.state.value
            assertTrue(failed.requestRevision > saving.requestRevision)
            assertEquals(last.chatGeneration, failed.chatGeneration)
            catalog.keyChange(last.provider, writing = true)
            catalog.keyChange(last.provider, writing = false, saved = true)
            assertTrue(catalog.state.value.chatGeneration > failed.requestRevision)
            val committed = catalog.state.value
            ModelProvider.entries.filterNot { it.supportsTools }.forEach {
                catalog.selectProvider(it)
                catalog.selectChatModel("some-deployment", allowTools = true)
                assertFalse(catalog.state.value.allowsChatTools())
                assertTrue(catalog.state.value.chatGeneration > committed.chatGeneration)
            }
        } finally {
            context.deleteSharedPreferences(name)
        }
    }
}
