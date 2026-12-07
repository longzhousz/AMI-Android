package com.longzhousz.ami

import androidx.lifecycle.ViewModelStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.longzhousz.ami.core.ModelProvider
import com.longzhousz.ami.data.ExperienceChatClient
import com.longzhousz.ami.data.ExperienceChatReply
import com.longzhousz.ami.data.FakeDeepSeekApi
import com.longzhousz.ami.data.LocalLibraryFixture
import com.longzhousz.ami.data.TranslationClient
import com.longzhousz.ami.data.TranslationModelCatalog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class ModelKeyConversationTest {
    @Test fun disablingToolsInAnotherWindowDropsThePreviousTurnAndSendsOnlyText() =
        runBlocking {
            val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as AmiApplication
            LocalLibraryFixture(app).use { fixture ->
                val repo = fixture.repository
                repo.modelCatalog.selectProvider(ModelProvider.ALIBABA)
                val entered = CompletableDeferred<Boolean>()
                val release = CompletableDeferred<Unit>()
                val finished = CompletableDeferred<Unit>()
                val plainRequest = CompletableDeferred<Pair<Int, Boolean>>()
                val client =
                    ExperienceChatClient { _, messages, tools ->
                        if (messages.last().optString("content") == "第一轮") {
                            entered.complete(tools.isNotEmpty())
                            withContext(NonCancellable) {
                                release.await()
                                finished.complete(Unit)
                            }
                            ExperienceChatReply("过期回复")
                        } else {
                            plainRequest.complete(tools.size to messages.any { "第一轮" in it.optString("content") })
                            ExperienceChatReply("文字回复")
                        }
                    }
                withContext(Dispatchers.Main) {
                    val windows = ViewModelStore()

                    fun window(name: String) = AmiViewModel(app, { library, catalog -> TranslationClient(library, catalog) }, experienceChatClient = client, readExperienceKey = { "synthetic-key" }, repository = repo).also { windows.put(name, it) }
                    try {
                        val writer = window("writer")
                        val observer = window("observer")
                        val original = observer.translationModels.state.value
                        withTimeout(10_000) {
                            observer.experienceChat.send("第一轮")
                            assertTrue(entered.await())
                            writer.selectChatModel(original.chatModel, false)
                            release.complete(Unit)
                            finished.await()
                            observer.experienceChat.state.first { !it.running && it.messages.isEmpty() }
                            assertTrue(original.sameTranslationConfiguration(writer.translationModels.state.value))
                            observer.experienceChat.send("聊聊音乐")
                            assertEquals(0 to false, plainRequest.await())
                            val reply = observer.experienceChat.state.first { !it.running }
                            assertTrue(reply.messages.any { it.text == "文字回复" })
                            assertFalse(reply.messages.any { it.text == "过期回复" })
                        }
                    } finally {
                        release.complete(Unit)
                        windows.clear()
                    }
                }
            }
        }

    @Test fun anotherWindowCannotReadTheReplacementWithTheOldConversationIdentity() =
        runBlocking {
            val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as AmiApplication
            LocalLibraryFixture(app).use { fixture ->
                val repo = fixture.repository
                val provider = ModelProvider.ALIBABA
                repo.modelCatalog.selectProvider(provider)
                val secret = repo.modelSecret(provider)
                secret.save("first-fixture-key")
                val owner = ViewModelStore()

                fun window(name: String) =
                    AmiViewModel(app, { repository, catalog -> TranslationClient(repository, catalog) }, repository = repo)
                        .also { owner.put(name, it) }
                val (writer, observer) = withContext(Dispatchers.Main) { window("writer") to window("observer") }
                try {
                    val original = observer.translationModels.state.value
                    withTimeout(5_000) { observer.hasKey.first { it } }
                    val (saving, reading) =
                        synchronized(secret) {
                            val write = async(Dispatchers.Main) { writer.saveProviderKey(provider, "replacement-fixture-key") }
                            // Hold the real store before its disk write while the other window requests the old identity.
                            runBlocking { withTimeout(5_000) { repo.modelCatalog.state.first { it.updatingKey } } }
                            val read = async(start = CoroutineStart.UNDISPATCHED) { observer.playback.readChatKey(original) }
                            assertFalse(read.isCompleted)
                            write to read
                        }
                    assertTrue(saving.await())
                    assertTrue(runCatching { reading.await() }.exceptionOrNull() is CancellationException)
                    assertEquals("replacement-fixture-key", observer.playback.readChatKey(observer.translationModels.state.value))
                    assertTrue(withContext(Dispatchers.Main) { writer.saveProviderKey(provider, "") })
                    assertFalse(withTimeout(5_000) { observer.hasKey.first { !it } })
                } finally {
                    withContext(Dispatchers.Main) { owner.clear() }
                }
            }
        }

    @Test fun cancellingTheSavingPageCommitsTheKeyWithoutStartingAModelRefresh() =
        runBlocking {
            val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as AmiApplication
            LocalLibraryFixture(app).use { fixture ->
                val repo = fixture.repository
                val provider = ModelProvider.DEEPSEEK
                val secret = repo.modelSecret(provider)
                val api = FakeDeepSeekApi()
                val catalog = TranslationModelCatalog(repo.prefs, { secret.read() }, api)
                val owner = ViewModelStore()
                val model =
                    withContext(Dispatchers.Main) {
                        AmiViewModel(app, { library, models -> TranslationClient(library, models) }, { catalog }, repository = repo)
                            .also { owner.put("test", it) }
                    }
                try {
                    val saving =
                        synchronized(secret) {
                            val write = async(Dispatchers.Main) { model.saveProviderKey(provider, "fixture-key") }
                            runBlocking { withTimeout(5_000) { catalog.state.first { it.updatingKey } } }
                            write.cancel()
                            write
                        }
                    saving.join()
                    withTimeout(5_000) { model.hasKey.first { it } }
                    assertEquals("fixture-key", secret.read())
                    assertFalse(catalog.state.value.updatingKey)
                    assertNull(model.message.value)
                    assertEquals(0, api.listCalls)
                } finally {
                    withContext(Dispatchers.Main) { owner.clear() }
                }
            }
        }

    @Test fun failedKeyReplacementKeepsTheConversationUntilTheReplacementSucceeds() =
        runBlocking {
            val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as AmiApplication
            LocalLibraryFixture(app).use { fixture ->
                val provider = ModelProvider.ALIBABA
                fixture.repository.modelCatalog.selectProvider(provider)
                fixture.repository.modelSecret(provider).save("first-fixture-key")
                val requests = mutableListOf<Pair<String, List<String>>>()
                val client =
                    ExperienceChatClient { key, messages, _ ->
                        requests += key to messages.map { it.optString("content") }
                        ExperienceChatReply("回复 ${requests.size}")
                    }
                withContext(Dispatchers.Main) {
                    val owner = ViewModelStore()
                    val model =
                        AmiViewModel(app, { repo, catalog -> TranslationClient(repo, catalog) }, experienceChatClient = client, repository = fixture.repository)
                            .also { owner.put("test", it) }

                    suspend fun send(input: String) {
                        model.experienceChat.send(input)
                        withTimeout(10_000) { model.experienceChat.state.first { !it.running } }
                    }
                    try {
                        send("第一段对话")
                        val original = model.experienceChat.state.value.messages
                        assertTrue(original.any { it.text == "回复 1" })
                        val blockedWrite = File(fixture.directory, "model-${provider.id}.enc.new")
                        assertTrue(blockedWrite.mkdir())
                        assertFalse(model.saveProviderKey(provider, "replacement-fixture-key"))
                        assertEquals(original, model.experienceChat.state.value.messages)
                        send("继续上一段")
                        assertEquals("first-fixture-key", requests.last().first)
                        assertTrue(requests.last().second.any { it.contains("第一段对话") })
                        // AtomicFile.openRead may already have removed its failed temporary write.
                        if (blockedWrite.exists()) assertTrue(blockedWrite.delete())
                        assertTrue(model.saveProviderKey(provider, "replacement-fixture-key"))
                        assertTrue(
                            model.experienceChat.state.value.messages
                                .isEmpty(),
                        )
                        send("新对话")
                        assertEquals("replacement-fixture-key", requests.last().first)
                        assertFalse(requests.last().second.any { it.contains("第一段对话") })
                    } finally {
                        owner.clear()
                    }
                }
            }
        }
}
