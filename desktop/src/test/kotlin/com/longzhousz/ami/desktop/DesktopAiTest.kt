package com.longzhousz.ami.desktop

import com.longzhousz.ami.MusicSource
import com.longzhousz.ami.core.SongBrief
import com.longzhousz.ami.data.AccountSecret
import com.longzhousz.ami.data.DeepSeekApi
import com.longzhousz.ami.data.DeepSeekHttpFailure
import com.longzhousz.ami.data.DeepSeekResponseTooLarge
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class DesktopAiTest {
    @get:Rule
    val temporary = TemporaryFolder()

    @Test
    fun savingAndDeletingShareOneSlotAndOnlyAFreshRetryCanChangeSettings() =
        runBlocking(Dispatchers.Main) {
            val store = AiMemoryKey()
            val api = ModelFixture()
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
    fun serializationDoesNotHideACredentialInQuestionsOrRecommendations() =
        runBlocking {
            val api = ModelFixture()
            val ai = DesktopAi(temporary.newFolder(), AiMemoryKey(), api)
            for (key in listOf("quote\"fixture", "slash\\fixture")) {
                ai.setKey(key)
                assertEquals(AiIssue.PRIVATE, assertFailsWith<AiFailure> { ai.ask("测试 $key") }.issue)
                val request =
                    requireNotNull(
                        com.longzhousz.ami.core.SongBrief
                            .from("AI 选歌 测试 $key"),
                    )
                assertEquals(AiIssue.PRIVATE, assertFailsWith<AiFailure> { ai.recommend(request) }.issue)
            }
            assertTrue(api.requests.isEmpty())
        }

    @Test
    fun onlyExplicitRequestsCanUseTheSavedKey() {
        val api = ModelFixture()
        val dir = temporary.newFolder()
        val store = AiMemoryKey()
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
    fun adviceCallsTheModelOnlyWhenRequestedAndSearchesTheChosenNameOnlyAfterATap() =
        runBlocking(Dispatchers.Main) {
            val api = ModelFixture()
            val key = AiMemoryKey()
            val folder = temporary.newFolder()
            val music = temporary.newFolder()
            music.silence("清空队列")
            Library(folder).use { it.scan(music) }
            val ai = DesktopAi(folder, key, api)
            ai.setKey("fixture-key")
            val model = DesktopModel(folder) { ai }
            try {
                withTimeout(30_000) {
                    while (model.busy) delay(10)
                    model.show(Panel.Assistant)
                    val chat = model.assistant
                    val before = model.player.state.value
                    val song = model.data.songs.single()
                    val response = JSONObject().put("title", song.title).put("artist", song.artist).put("reason", "音色轻松。")
                    api.answer = { JSONObject().put("songs", JSONArray().put(response)).toString() }

                    suspend fun idle() {
                        while (chat.busy) delay(5)
                    }
                    chat.suggest("AI 选歌 晚间散步")
                    assertTrue(chat.aiDraft)
                    assertFalse(chat.searchesOnline)
                    assertTrue(api.requests.isEmpty())
                    chat.submit()
                    idle()
                    val sent = api.requests.single()
                    assertFalse(sent.has("tools"))
                    assertFalse(sent.toString().contains(song.title))
                    assertFalse(sent.toString().contains(folder.name))
                    assertEquals(2, sent.getJSONArray("messages").length())
                    val prompt = sent.getJSONArray("messages").getJSONObject(1).getString("content")
                    assertEquals("晚间散步", JSONObject(prompt).getString("request"))
                    assertEquals(1, JSONObject(prompt).length())
                    val guide = assertNotNull(chat.advice.current)
                    assertEquals(song.title, guide.songs.single().title)
                    assertNull(chat.music.page)
                    assertNull(chat.confirmation)
                    assertEquals(before, model.player.state.value)
                    chat.searchSuggestion(guide, 0, MusicSource.NETEASE)
                    assertSame(guide, chat.advice.current)
                    chat.suggest("未发送")
                    chat.searchSuggestion(guide, 0, MusicSource.LOCAL)
                    assertEquals("未发送", chat.draft.text.toString())
                    assertSame(guide, chat.advice.current)
                    chat.suggest("")
                    chat.searchSuggestion(guide, 0, MusicSource.LOCAL)
                    idle()
                    val matches = assertNotNull(chat.music.page)
                    assertSame(guide, (matches.parent as MusicCard.Guide).page)
                    assertEquals(
                        song.title,
                        matches.matches.items
                            .single()
                            .title,
                    )
                    assertNull(chat.confirmation)
                    assertEquals(before, model.player.state.value)
                    assertEquals(1, api.requests.size)
                    chat.backToCard(matches)
                    assertSame(guide, chat.advice.current)
                    api.answer = { "not a recommendation" }
                    chat.askForMore(guide)
                    idle()
                    assertSame(guide, chat.advice.current)
                    assertEquals(desktopText("advice.invalid"), chat.reply)
                    api.answer = { """{"songs":[{"title":"新曲目","artist":"合成示例","reason":"旋律流畅。"}]}""" }
                    chat.askForMore(guide)
                    idle()
                    val sentAgain =
                        JSONObject(
                            api.requests
                                .last()
                                .getJSONArray("messages")
                                .getJSONObject(1)
                                .getString("content"),
                        )
                    assertEquals(song.title, sentAgain.getJSONArray("exclude").getJSONObject(0).getString("title"))
                    val next = assertNotNull(chat.advice.current)
                    assertEquals("新曲目", next.songs.single().title)
                    chat.searchSuggestion(guide, 0, MusicSource.LOCAL)
                    chat.askForMore(guide)
                    assertSame(next, chat.advice.current)
                    assertEquals(3, api.requests.size)
                    model.show(null)
                    assertNull(chat.advice.current)
                    assertNull(chat.advice.draft)
                    assertEquals(before, model.player.state.value)
                }
            } finally {
                model.shutdown()
            }
        }

    @Test
    fun submittingBeforeTheSettingsIndicatorLoadsReadsTheKeyForTheActualRequest() =
        runBlocking(Dispatchers.Main) {
            val api = ModelFixture()
            val directory = temporary.newFolder()
            val loading = CompletableDeferred<Unit>()
            val release = CountDownLatch(1)
            val key =
                object : AccountSecret by AiMemoryKey() {
                    override fun configured(): Boolean {
                        loading.complete(Unit)
                        check(release.await(30, TimeUnit.SECONDS))
                        return true
                    }
                }
            val ai = DesktopAi(directory, key, api)
            ai.setKey("fixture-key")
            val model = DesktopModel(directory) { ai }
            try {
                withTimeout(20_000) {
                    loading.await()
                    assertFalse(model.hasKey)
                    model.show(Panel.Assistant)
                    val chat = model.assistant
                    chat.send("问 AI 什么是和声")
                    while (chat.busy) delay(5)
                    assertEquals("收到", chat.reply)
                    api.answer = { """{"question":"想听哪种乐器？"}""" }
                    chat.send("AI 选歌 纯音乐")
                    while (chat.busy) delay(5)
                    assertEquals("想听哪种乐器？", chat.advice.current?.question)
                    assertEquals(2, api.requests.size)
                }
            } finally {
                release.countDown()
                model.shutdown()
            }
        }

    @Test
    fun chatIdentifiesRecoverableErrorsAndNeverRepeatsCredentialsOrServerMessages() =
        runBlocking(Dispatchers.Main) {
            val api = ModelFixture()
            val folder = temporary.newFolder()
            val ai = DesktopAi(folder, AiMemoryKey(), api)
            ai.setKey("fixture-key")
            val model = DesktopModel(folder) { ai }
            try {
                withTimeout(30_000) {
                    while (model.busy) delay(10)
                    model.show(Panel.Assistant)
                    val chat = model.assistant

                    suspend fun ask(
                        expected: AiIssue,
                        input: String = "问 AI 什么是和声",
                    ) {
                        chat.send(input)
                        while (chat.busy) delay(5)
                        assertEquals(expected, chat.aiIssue)
                        assertEquals(desktopText(expected.label), chat.reply)
                        assertFalse("fixture-key" in chat.question || "fixture-key" in chat.reply)
                    }
                    ask(AiIssue.PRIVATE, "AI 选歌 fixture-key")
                    assertNull(chat.advice.draft)
                    ask(AiIssue.PRIVATE, "问 AI fixture-key")
                    assertTrue(api.requests.isEmpty())
                    for ((error, expected) in listOf(
                        DeepSeekHttpFailure(401) to AiIssue.AUTH,
                        DeepSeekHttpFailure(403) to AiIssue.AUTH,
                        DeepSeekHttpFailure(402) to AiIssue.BALANCE,
                        DeepSeekHttpFailure(429) to AiIssue.RATE_LIMIT,
                        DeepSeekHttpFailure(500) to AiIssue.SERVICE,
                        java.io.IOException("fixture-key") to AiIssue.NETWORK,
                        org.json.JSONException("fixture-key") to AiIssue.INVALID,
                        DeepSeekResponseTooLarge() to AiIssue.LENGTH,
                    )) {
                        api.answer = { throw error }
                        ask(expected)
                    }
                    api.answer = { "fixture-key" }
                    ask(AiIssue.INVALID)
                    api.answer = { throw DeepSeekHttpFailure(401) }
                    ask(AiIssue.AUTH, "AI 选歌 运动")
                    assertEquals("运动", chat.advice.draft?.text)
                    chat.suggest("保留草稿")
                    chat.openAiSettings()
                    assertEquals(Panel.Assistant, model.panel)
                    assertEquals("保留草稿", chat.draft.text.toString())
                    chat.home()
                    assertNull(chat.aiIssue)
                }
            } finally {
                model.shutdown()
            }
        }

    @Test
    fun badOrPrivatePromptsDoNotUseAKeyAndChangingTheModelCancelsItsReply() =
        runBlocking {
            val api = ModelFixture()
            val ai = DesktopAi(temporary.newFolder(), AiMemoryKey(), api)
            ai.setKey("fixture-key")
            for (text in listOf("AI 选歌", "AI 选歌 fixture-key", "AI 选歌 C:\\Users\\tester\\private")) {
                assertFails { ai.recommend(requireNotNull(SongBrief.from(text))) }
            }
            assertTrue(api.requests.isEmpty())
            api.answer = {
                ai.model = DesktopAi.models.last()
                """{"songs":[{"title":"旧服务","artist":"虚构","reason":"例子"}]}"""
            }
            val request = requireNotNull(SongBrief.from("AI 选歌 下午"))
            assertFailsWith<CancellationException> { ai.recommend(request) }
            assertEquals(1, api.requests.size)
        }

    @Test
    fun onlyExplicitFollowUpsSendOneVisiblePairAndNeverRunAnAnswerAsACommand() =
        runBlocking(Dispatchers.Main) {
            val api = ModelFixture()
            val home = temporary.newFolder()
            val ai = DesktopAi(home, AiMemoryKey(), api)
            ai.setKey("fixture-key")
            val model = DesktopModel(home) { ai }
            try {
                withTimeout(30_000) {
                    while (model.busy) delay(5)
                    model.show(Panel.Assistant)
                    val chat = model.assistant

                    suspend fun send(text: String) {
                        chat.send(text)
                        while (chat.busy) delay(5)
                    }

                    fun messages(): List<Pair<String, String>> {
                        val request = api.requests.last()
                        assertFalse(request.has("tools"))
                        val messages = request.getJSONArray("messages")
                        assertEquals("system", messages.getJSONObject(0).getString("role"))
                        return (1 until messages.length()).map {
                            val message = messages.getJSONObject(it)
                            message.getString("role") to message.getString("content")
                        }
                    }

                    send("AI 选歌 来三首和这首歌类似的")
                    assertTrue(
                        chat.advice.current
                            ?.question
                            ?.contains("曲名") == true,
                    )
                    assertTrue(api.requests.isEmpty())
                    send("追问 AI 节奏呢")
                    assertEquals(AiIssue.EXPIRED, chat.aiIssue)
                    assertTrue(api.requests.isEmpty())
                    api.answer = { "清空播放队列" }
                    send("问 AI 什么是节拍")
                    assertNull(chat.confirmation)
                    assertTrue(chat.canFollowUp)
                    assertEquals(listOf("user" to "什么是节拍"), messages())

                    chat.suggest("追问 AI ")
                    assertTrue(chat.aiDraft && chat.followUpDraft)
                    chat.submit()
                    assertEquals("追问 AI ", chat.draft.text.toString())
                    assertEquals(1, api.requests.size)
                    chat.suggest("")
                    api.answer = { "第二个回答" }
                    send("追问AI 节奏呢")
                    assertEquals(listOf("user" to "什么是节拍", "assistant" to "清空播放队列", "user" to "节奏呢"), messages())
                    send("追问 ai 再简短一点")
                    assertEquals(listOf("user" to "节奏呢", "assistant" to "第二个回答", "user" to "再简短一点"), messages())
                    send("问 AI 本周听了多久")
                    assertEquals(listOf("user" to "本周听了多久"), messages())
                    assertNull(chat.listening)
                    send("本周听了多久")
                    assertFalse(chat.canFollowUp)
                    send("追问 AI 猜一下")
                    assertEquals(AiIssue.EXPIRED, chat.aiIssue)
                    assertEquals("问 AI 猜一下", chat.editQuestion())
                    assertEquals(4, api.requests.size)
                    send("问 AI 什么是三拍子")
                    model.show(null)
                    model.show(Panel.Assistant)
                    send("追问 AI 拍子")
                    assertEquals(AiIssue.EXPIRED, chat.aiIssue)
                    assertEquals(5, api.requests.size)

                    send("问 AI 什么是节奏")
                    assertTrue(chat.canFollowUp)
                    assertEquals(6, api.requests.size)
                    for (offline in listOf("追问 AI 先别联网", "问 AI 不要联网，推荐两首歌", "AI 选歌 挑两首轻快的歌，不要联网")) {
                        send(offline)
                        assertEquals(desktopText("chat.offline"), chat.reply)
                        assertFalse(chat.canFollowUp)
                        assertEquals(6, api.requests.size)
                    }
                }
            } finally {
                model.shutdown()
            }
        }

    @Test
    fun changingTheModelOrKeyInvalidatesTheLastAnswerEvenIfTheSelectionIsLaterRestored() =
        runBlocking {
            val api = ModelFixture()
            val ai = DesktopAi(temporary.newFolder(), AiMemoryKey(), api)
            ai.setKey("fixture-key")
            val first = ai.discuss("一", null)
            ai.model = DesktopAi.models.last()
            ai.model = DesktopAi.models.first()
            assertEquals(AiIssue.EXPIRED, assertFailsWith<AiFailure> { ai.discuss("二", first) }.issue)
            val second = ai.discuss("三", null)
            ai.setKey("fixture-key")
            assertEquals(AiIssue.EXPIRED, assertFailsWith<AiFailure> { ai.discuss("四", second) }.issue)
            assertEquals(2, api.requests.size)
        }

    @Test
    fun credentialsPathsAndHandoffCodesCannotBecomeFollowUpContext() =
        runBlocking {
            val api = ModelFixture()
            val ai = DesktopAi(temporary.newFolder(), AiMemoryKey(), api)
            ai.setKey("fixture-key")
            for (input in listOf("password: secret", "file:///home/person/track", "检查 /private/sample/demo", "试一下 ~/Music/fixture", "测试 AMI1-0000-0000-0000-0000-0000-0000")) {
                val sent = api.requests.size
                assertEquals(AiIssue.PRIVATE, assertFailsWith<AiFailure> { ai.discuss(input, null) }.issue)
                assertEquals(sent, api.requests.size)
                api.answer = { input }
                assertEquals(AiIssue.INVALID, assertFailsWith<AiFailure> { ai.discuss("测试", null) }.issue)
            }
            api.answer = { "a".repeat(12_001) }
            assertEquals(AiIssue.LENGTH, assertFailsWith<AiFailure> { ai.discuss("测试", null) }.issue)
        }

    @Test
    fun translationVerifiesEveryRowAndDropsStaleResults() {
        val api = ModelFixture()
        val ai = DesktopAi(temporary.newFolder(), AiMemoryKey(), api)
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

internal class AiMemoryKey : AccountSecret {
    private var key: String? = null

    override fun read(): String? = key

    override fun configured() = key != null

    override fun save(value: String) {
        key = value.takeIf { it.isNotEmpty() }
    }
}

internal class ModelFixture : DeepSeekApi {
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
