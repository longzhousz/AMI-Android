package com.longzhousz.ami.data

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.longzhousz.ami.core.ModelProvider
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.net.HttpURLConnection
import java.net.URI

@RunWith(AndroidJUnit4::class)
class ChatDirectoryUpgradeTest {
    @Test fun replacesTheMixedSiliconFlowCacheWithAChatDirectoryAndKeepsBothChoices() =
        runBlocking {
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            val name = "qa-chat-directory-${System.nanoTime()}"
            val provider = ModelProvider.SILICONFLOW
            val prefs = context.getSharedPreferences(name, Context.MODE_PRIVATE)
            val oldCache = "siliconflow.translationModels.cache.v1"
            try {
                prefs
                    .edit()
                    .putString(TranslationModelCatalog.PROVIDER, provider.id)
                    .putString(oldCache, """{"data":[{"id":"BAAI/bge-large-zh-v1.5"}]}""")
                    .putLong("siliconflow.translationModels.updatedAt", 500L)
                    .putString("siliconflow.chatModel", "my-chat")
                    .putString("siliconflow.translationModels.selection", "my-translation")
                    .apply()
                val paths = mutableListOf<String>()
                val catalog =
                    TranslationModelCatalog(prefs, { "fixture" }, { service ->
                        DeepSeekHttpApi(service) { path ->
                            paths += path
                            object : HttpURLConnection(URI(service.baseUrl + path).toURL()) {
                                override fun connect() = Unit

                                override fun disconnect() = Unit

                                override fun usingProxy() = false

                                override fun getResponseCode() = 200

                                override fun getInputStream() = """{"data":[{"id":"official-chat"}]}""".byteInputStream()
                            }
                        }
                    }, { 501L })

                assertEquals(
                    provider.models,
                    catalog.state.value.models
                        .map { it.id },
                )
                assertEquals(0L, catalog.state.value.updatedAt)
                catalog.refresh()
                assertEquals(listOf("/models?sub_type=chat"), paths)
                assertFalse(prefs.contains(oldCache))
                val reopened = TranslationModelCatalog(prefs, { null }, FakeDeepSeekApi())
                assertEquals(
                    listOf("official-chat"),
                    reopened.state.value.models
                        .map { it.id },
                )
                assertEquals("my-chat", reopened.state.value.chatModel)
                assertEquals("my-translation", reopened.state.value.selection)

                ModelProvider.entries.filter { it != provider && it.supportsModelList }.forEach {
                    catalog.selectProvider(it)
                    catalog.refresh()
                    assertEquals("/models", paths.last())
                }
            } finally {
                context.deleteSharedPreferences(name)
            }
        }
}
