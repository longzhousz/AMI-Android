package com.longzhousz.ami.desktop

import com.longzhousz.ami.data.AccountSecret
import com.longzhousz.ami.data.DeepSeekApi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DesktopAiTest {
    @get:Rule
    val temporary = TemporaryFolder()

    private class MemoryKey : AccountSecret {
        private var key: String? = null

        override fun read(): String? = key

        override fun configured() = key != null

        override fun save(value: String) {
            key = value.takeIf { it.isNotEmpty() }
        }
    }

    private class Fixture : DeepSeekApi {
        val requests = mutableListOf<JSONObject>()
        var answer: (JSONObject) -> String = { "收到" }

        override suspend fun models(apiKey: String): String = error("不应在后台刷新模型")

        override suspend fun complete(
            apiKey: String,
            body: JSONObject,
        ): String {
            assertEquals("fixture-key", apiKey)
            assertFalse(body.toString().contains(apiKey))
            requests += body
            return answer(body)
        }
    }

    @Test
    fun savingAndDeletingShareOneSlotAndOnlyAFreshRetryCanChangeSettings() =
        runBlocking(Dispatchers.Main) {
            val store = MemoryKey()
            val api = Fixture()
            val folder = temporary.newFolder()
            val settings = DesktopModel(folder) { DesktopAi(folder, store, api) }
            val previous = DesktopAi.models.first()
            val desired = DesktopAi.models.last()
            try {
                withTimeout(15_000) {
                    val rejected = CompletableDeferred<Boolean>()
                    var extraWrites = 0
                    settings.configure("invalid input", desired) { rejected.complete(it) }
                    settings.configure(null, desired) { extraWrites++ }
                    assertEquals(ModelUpdate.Save, settings.modelUpdate)
                    assertFalse(rejected.await())
                    assertFalse(settings.hasKey)
                    assertEquals(previous, settings.aiModel)
                    assertFalse(folder.resolve("deepseek-model.txt").exists())

                    val saved = CompletableDeferred<Boolean>()
                    settings.configure("fixture-key", desired) { saved.complete(it) }
                    settings.configure("", previous) { extraWrites++ }
                    assertTrue(saved.await())
                    assertTrue(settings.hasKey)
                    assertEquals(desired, settings.aiModel)
                    assertEquals("fixture-key", store.read())

                    val removed = CompletableDeferred<Boolean>()
                    settings.configure("", desired) { removed.complete(it) }
                    settings.configure("another-fixture", previous) { extraWrites++ }
                    assertEquals(ModelUpdate.Remove, settings.modelUpdate)
                    assertTrue(removed.await())
                    assertFalse(settings.hasKey)
                    assertFalse(store.configured())
                    assertEquals(0, extraWrites)
                    assertEquals(desired, settings.aiModel)
                    assertTrue(api.requests.isEmpty())
                }
            } finally {
                settings.shutdown()
            }
        }

    @Test
    fun onlyExplicitRequestsCanUseTheSavedKey() {
        val api = Fixture()
        val dir = temporary.newFolder()
        val store = MemoryKey()
        val ai = DesktopAi(dir, store, api)
        runBlocking {
            assertFails { ai.ask("请推荐古典乐") }
            ai.setKey("fixture-key")
            assertFails { ai.ask("C:\\Users\\tester\\Music\\Example.mp3") }
            assertFails { ai.ask("fixture-key") }
            assertFails { ai.model = "http://invalid.example" }
            ai.model = DesktopAi.models.last()
            assertTrue(api.requests.isEmpty())
            assertEquals("收到", ai.ask("介绍一下弦乐四重奏"))
            assertEquals(ai.model, DesktopAi(dir, store, api).model)
            val sent = api.requests.single()
            assertEquals(ai.model, sent.getString("model"))
            assertFalse(sent.has("tools"))
            assertEquals(2, sent.getJSONArray("messages").length())
            assertEquals("介绍一下弦乐四重奏", sent.getJSONArray("messages").getJSONObject(1).getString("content"))
            ai.setKey("")
            assertFalse(ai.hasKey())
            assertFails { ai.ask("继续") }
            assertEquals(1, api.requests.size)
        }
    }

    @Test
    fun translationVerifiesEveryRowAndDropsStaleResults() {
        val api = Fixture()
        val ai = DesktopAi(temporary.newFolder(), MemoryKey(), api)
        ai.setKey("fixture-key")
        val original = List(52) { "fixture-$it" }
        val translated = List(52) { "译文-$it" }
        runBlocking {
            api.answer = { body ->
                val prompt = body.getJSONArray("messages").getJSONObject(1).getString("content")
                val input = JSONArray(prompt.substringAfterLast('\n'))
                for (i in 0 until input.length()) {
                    val row = input.getJSONObject(i)
                    row.put("translated", translated[row.getInt("index")])
                }
                input.toString()
            }
            assertEquals(translated, ai.translate(original))
            assertEquals(2, api.requests.size)
            api.answer = { """[{"index":0,"original":"modified","translated":"译文"}]""" }
            assertFails { ai.translate(listOf("fixture")) }
            api.answer = {
                ai.setKey("")
                "迟到的回复"
            }
            assertFailsWith<CancellationException> { ai.ask("继续") }
        }
    }
}
