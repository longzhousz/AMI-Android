package com.longzhousz.ami.desktop

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import kotlin.test.*

@OptIn(ExperimentalComposeUiApi::class)
class AssistantPanelTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test(timeout = 90_000)
    fun withoutAKeyThePanelOffersLocalActionsAndKeepsDraftsBeforeLeavingForSettings() =
        runBlocking(Dispatchers.Main) {
            val home = temporary.newFolder()
            val api = ModelFixture()
            val model = DesktopModel(home) { DesktopAi(home, AiMemoryKey(), api) }
            try {
                withTimeout(20_000) { while (model.busy) delay(10) }
                model.show(Panel.Assistant)
                val chat = model.assistant
                val scene =
                    ImageComposeScene(320, 620, density = Density(1f), coroutineContext = Dispatchers.Main) {
                        DesktopTheme(appearance = Appearance.Dark) {
                            Column(Modifier.fillMaxSize().padding(10.dp)) { AssistantPanel(model) }
                        }
                    }
                try {
                    repeat(3) {
                        delay(5)
                        scene.render(System.nanoTime()).close()
                    }
                    assertNotNull(scene.findAction(desktopText("music.find")))
                    assertNotNull(scene.findAction(desktopText("chat.listening")))
                    assertNull(scene.findAction(desktopText("chat.cloud")))
                    assertNull(scene.findAction(desktopText("advice.title")))
                    val settings = scene.action(desktopText("chat.configure"))
                    chat.suggest("在本地找《清晨》")
                    assertTrue(settings.invoke())
                    assertEquals(Panel.Assistant, model.panel)
                    assertEquals("在本地找《清晨》", chat.draft.text.toString())
                    chat.suggest("")
                    assertTrue(settings.invoke())
                    assertEquals(Setting.Assistant, model.setting)
                    assertTrue(api.requests.isEmpty())
                } finally {
                    scene.close()
                }
            } finally {
                model.shutdown()
            }
        }

    @Test(timeout = 180_000)
    fun narrowAndWidePanelsKeepTheComposerAvailableAndOnlyAcceptChoicesFromTheVisiblePage() =
        runBlocking {
            val home = temporary.newFolder()
            val music = temporary.newFolder()
            repeat(11) { music.silence("晚风 $it") }
            Library(home).use { library ->
                library.scan(music)
                val track = library.snapshot(includeStats = false).songs.single { it.title == "晚风 0" }
                library.recordListening(track, 120_000)
                library.recordListening(track.copy(id = "second-fixture", title = "云上", artist = "北岸"), 40_000)
            }
            withContext(Dispatchers.Main) {
                val ai =
                    DesktopAi(
                        home,
                        AiMemoryKey(),
                        ModelFixture().apply {
                            answer = { request ->
                                if (request.optInt("max_tokens") == 1800) {
                                    "先听鼓点，再试着跟着拍手。"
                                } else {
                                    val row = JSONObject().put("title", "晚风 0").put("artist", "未知艺人").put("reason", "低音带来平缓的起伏。")
                                    JSONObject().put("songs", JSONArray().put(row)).toString()
                                }
                            }
                        },
                    )
                ai.setKey("fixture-key")
                val model = DesktopModel(home) { ai }
                try {
                    withTimeout(20_000) { while (model.busy) delay(10) }
                    model.show(Panel.Assistant)
                    for (width in listOf(320, 480)) {
                        model.assistant.home()
                        checkSearch(model, width)
                    }
                } finally {
                    model.shutdown()
                }
            }
        }

    private suspend fun checkSearch(
        model: DesktopModel,
        width: Int,
    ) {
        val chat = model.assistant
        val height = 620
        val scene =
            ImageComposeScene(width, height, density = Density(1f), coroutineContext = Dispatchers.Main) {
                DesktopTheme(appearance = if (width > 400) Appearance.Light else Appearance.Dark) {
                    Column(Modifier.fillMaxSize().padding(10.dp)) { AssistantPanel(model) }
                }
            }
        try {
            var nanos = System.nanoTime()

            suspend fun render(name: String) {
                // Wait for the request, independent of the speed of software rendering on this machine.
                withTimeout(15_000) { while (chat.busy) delay(8) }
                repeat(3) {
                    delay(1)
                    nanos += 100_000_000L
                    scene.render(nanos).close()
                }
                val field = scene.nodes().single { SemanticsActions.SetText in it.config }
                assertTrue(field.boundsInRoot.height >= 32f && field.boundsInRoot.bottom <= height, name)
            }

            render("welcome")
            scene.replaceInput("搜一下 晚风")
            render("input")
            assertTrue(scene.action(desktopText("chat.send")).invoke())
            render("results")
            val first = desktopText("chat.play").format(1)
            assertNotNull(scene.findAction(first))
            assertEquals(0, chat.music.page?.offset)
            assertTrue(scene.action(desktopText("chat.nextPage")).invoke())
            render("next")
            assertEquals(5, chat.music.page?.offset)
            assertNull(scene.findAction(first))
            assertNull(chat.confirmation)
            assertTrue(scene.action(desktopText("chat.play").format(6)).invoke())
            render("confirm")
            assertNotNull(chat.confirmation)
            assertTrue(
                model.player.state.value.queue
                    .isEmpty(),
            )
            assertTrue(scene.action(desktopText("chat.cancel")).invoke())
            render("cancelled")
            assertEquals(5, chat.music.page?.offset)
            assertNotNull(scene.findAction(desktopText("chat.play").format(6)))
            assertNull(chat.confirmation)
            assertTrue(
                model.player.state.value.queue
                    .isEmpty(),
            )
            scene.checkStats(chat, ::render)
            scene.checkAdvice(chat, ::render)
            scene.checkFollowUp(chat, ::render)
            scene.checkDraftChoices(chat, ::render)
            scene.checkReferences(chat, ::render)
            assertTrue(
                model.player.state.value.queue
                    .isEmpty(),
            )
        } finally {
            scene.close()
        }
    }

    private suspend fun ImageComposeScene.checkStats(
        chat: Assistant,
        render: suspend (String) -> Unit,
    ) {
        chat.home()
        render("welcome-again")
        assertTrue(action(desktopText("chat.listening")).invoke())
        render("listening")
        assertEquals(com.longzhousz.ami.ListeningSpan.WEEK, chat.listening?.question?.span)
        assertTrue(action("上周呢").invoke())
        render("previous-week")
        assertEquals(com.longzhousz.ami.ListeningSpan.LAST_WEEK, chat.listening?.question?.span)
        assertTrue(action("按艺人看").invoke())
        render("artists")
        assertEquals(com.longzhousz.ami.ListeningTopic.ARTISTS, chat.listening?.question?.topic)
        chat.send("近七天听了多久")
        render("ranking")
        val summary = assertNotNull(chat.listening)
        val chartText = nodes().flatMap { it.config.getOrNull(SemanticsProperties.Text).orEmpty() }.map { it.text }
        assertTrue("听了 2 分 40 秒" in chartText)
        assertTrue("75%" in chartText)
        val search = desktopText("chat.chartSearch").format(desktopText("nav.local"), "晚风 0")
        chat.send("第一首")
        render("chart-hint")
        assertSame(summary, chat.listening)
        assertEquals(desktopText("chat.chooseVersion"), chat.reply)
        assertNull(chat.confirmation)
        assertTrue(action(search).invoke())
        render("rank-version")
        assertEquals(
            "晚风 0",
            chat.music.page
                ?.request
                ?.query,
        )
        assertTrue(action(desktopText("chat.chartBack")).invoke())
        render("chart-back")
        assertSame(summary, chat.listening)
    }

    private suspend fun ImageComposeScene.checkAdvice(
        chat: Assistant,
        render: suspend (String) -> Unit,
    ) {
        chat.send("AI 选歌 慢跑")
        render("advice")
        assertNotNull(chat.advice.current)
        assertNotNull(findAction(desktopText("advice.another")))
        assertNotNull(findAction(desktopText("advice.edit")))
        val oldTurn = chat.generation
        val source = desktopText("nav.local")
        assertTrue(action(desktopText("advice.searchLabel").format(source, "未知艺人", "晚风 0")).invoke())
        render("version")
        assertNotNull(chat.music.page)
        assertNull(findAction(desktopText("advice.edit")))
        chat.onTurn(oldTurn) { suggest("不应出现的旧草稿") }
        assertTrue(chat.draft.text.isEmpty())
        assertTrue(action(desktopText("advice.back")).invoke())
        render("guide")
        assertTrue(action(desktopText("advice.edit")).invoke())
        render("edit")
        assertEquals("AI 选歌 慢跑", chat.draft.text.toString())
        chat.suggest("")
    }

    private suspend fun ImageComposeScene.checkFollowUp(
        chat: Assistant,
        render: suspend (String) -> Unit,
    ) {
        chat.send("问 AI 如何听节拍")
        render("music-question")
        val follow = desktopText("chat.followUp")
        assertTrue(action(follow).invoke())
        render("follow")
        assertEquals("追问 AI ", chat.draft.text.toString())

        fun shows(label: String) = nodes().any { it.config.getOrNull(SemanticsProperties.Text)?.any { line -> line.text == desktopText(label) } == true }
        assertTrue(shows("chat.followPending"))
        replaceInput("追问 AI 不要联网，节奏呢")
        render("offline-follow")
        assertTrue(shows("chat.offlinePending"))
        replaceInput("AI 选歌 参考《不要联网》")
        render("quoted-title")
        assertTrue(shows("advice.pending"))
        assertTrue(chat.canFollowUp && !chat.busy)
        chat.suggest("")
        chat.home()
        render("fresh")
        assertNull(findAction(follow))
    }

    private suspend fun ImageComposeScene.checkDraftChoices(
        chat: Assistant,
        render: suspend (String) -> Unit,
    ) {
        chat.send("回声")
        render("unmatched")
        assertTrue(chat.unmatched)
        assertTrue(action(desktopText("chat.byName")).invoke())
        assertEquals("搜一下《回声》", chat.draft.text.toString())
        assertNull(chat.music.page)
        assertTrue(action(desktopText("chat.cloud")).invoke())
        assertEquals("搜一下《回声》", chat.draft.text.toString())
        chat.suggest("")
        assertTrue(action(desktopText("chat.cloud")).invoke())
        assertEquals("问 AI 回声", chat.draft.text.toString())
        assertFalse(chat.canFollowUp)
        chat.suggest("")
        assertTrue(action(desktopText("advice.title")).invoke())
        assertEquals("AI 选歌 回声", chat.draft.text.toString())
        assertNull(chat.advice.current)
        chat.suggest("")
        chat.send("帮助")
        render("help")
        assertTrue(chat.welcome)
        assertFalse(chat.unmatched)
        assertNull(findAction(desktopText("chat.byName")))
    }

    private suspend fun ImageComposeScene.checkReferences(
        chat: Assistant,
        render: suspend (String) -> Unit,
    ) {
        chat.send("AI 选歌 根据我的听歌记录推荐两首")
        render("recent-prompt")
        val prompt = assertNotNull(chat.advice.current)
        assertTrue(prompt.references.isEmpty())
        val promptTurn = chat.generation
        assertTrue(action(desktopText("advice.recent")).invoke())
        render("recent-choices")
        assertNull(findAction(desktopText("advice.recent")))
        val page = assertNotNull(chat.advice.current)
        assertEquals("云上", page.references.single().title)
        val choose = action(desktopText("advice.reference").format("云上", "北岸"))
        chat.suggest("先写完")
        assertTrue(choose.invoke())
        assertEquals("先写完", chat.draft.text.toString())
        chat.suggest("")
        assertTrue(choose.invoke())
        assertEquals("AI 选歌 参考「北岸」的《云上》，根据我的听歌记录推荐两首", chat.draft.text.toString())
        assertSame(page, chat.advice.current)
        assertTrue(chat.aiDraft)
        chat.suggest("")
        chat.home()
        // The prompt is already detached. Replay a delayed action through the same turn guard.
        chat.onTurn(promptTurn) { chooseRecent(prompt) }
        assertTrue(choose.invoke())
        render("after-reference")
        assertFalse(chat.busy)
        assertNull(chat.advice.current)
        assertTrue(chat.draft.text.isEmpty())
    }

    private fun ImageComposeScene.replaceInput(value: String) {
        val field = nodes().single { SemanticsActions.SetText in it.config }
        assertTrue(field.config[SemanticsActions.SetText].action!!.invoke(AnnotatedString(value)))
    }

    private fun ImageComposeScene.action(label: String) = checkNotNull(findAction(label)) { "Unavailable action $label" }

    private fun ImageComposeScene.findAction(label: String): (() -> Boolean)? {
        for (node in nodes()) {
            val action = node.config.getOrNull(SemanticsActions.OnClick) ?: continue
            if (action.label == label ||
                node.config.getOrNull(SemanticsProperties.ContentDescription)?.contains(label) == true ||
                node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == label } == true
            ) {
                return checkNotNull(action.action)
            }
        }
        return null
    }

    private fun ImageComposeScene.nodes(): List<SemanticsNode> =
        buildList {
            fun addNode(node: SemanticsNode) {
                add(node)
                node.children.forEach(::addNode)
            }
            semanticsOwners.forEach { addNode(it.rootSemanticsNode) }
        }
}
