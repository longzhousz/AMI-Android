package com.longzhousz.ami

import android.accessibilityservice.AccessibilityService
import android.app.UiAutomation
import android.net.Uri
import android.view.WindowInsets
import android.view.accessibility.AccessibilityNodeInfo
import android.view.inspector.WindowInspector
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelStore
import androidx.test.espresso.Espresso.closeSoftKeyboard
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import com.longzhousz.ami.core.ListeningBrief
import com.longzhousz.ami.core.ListeningEntry
import com.longzhousz.ami.core.ListeningFigures
import com.longzhousz.ami.core.MotionTempo
import com.longzhousz.ami.core.Song
import com.longzhousz.ami.core.SongBrief
import com.longzhousz.ami.core.dates
import com.longzhousz.ami.core.experience.ExperiencePage
import com.longzhousz.ami.core.harness.HarnessCapability
import com.longzhousz.ami.core.harness.HarnessEffect
import com.longzhousz.ami.core.harness.HarnessFailure
import com.longzhousz.ami.core.harness.HarnessKey
import com.longzhousz.ami.core.harness.HarnessModelBinding
import com.longzhousz.ami.core.harness.HarnessModelTool
import com.longzhousz.ami.core.harness.HarnessObject
import com.longzhousz.ami.core.harness.HarnessOperation
import com.longzhousz.ami.core.harness.HarnessProvider
import com.longzhousz.ami.core.harness.HarnessReconciliation
import com.longzhousz.ami.core.harness.HarnessResult
import com.longzhousz.ami.core.harness.HarnessWritePolicy
import com.longzhousz.ami.core.harness.MusicCandidate
import com.longzhousz.ami.core.harness.MusicOperations
import com.longzhousz.ami.core.harness.MusicSearchPage
import com.longzhousz.ami.data.CloudMusic
import com.longzhousz.ami.data.ExperienceChatCall
import com.longzhousz.ami.data.ExperienceChatClient
import com.longzhousz.ami.data.ExperienceChatCode
import com.longzhousz.ami.data.ExperienceChatFailure
import com.longzhousz.ami.data.ExperienceChatReply
import com.longzhousz.ami.data.ExperienceStore
import com.longzhousz.ami.data.LibraryRepository
import com.longzhousz.ami.data.LocalLibraryFixture
import com.longzhousz.ami.data.NeteaseTransport
import com.longzhousz.ami.data.QqMusicSongPage
import com.longzhousz.ami.data.TranslationClient
import com.longzhousz.ami.playback.PlayMode
import com.longzhousz.ami.ui.AmiApp
import com.longzhousz.ami.ui.AmiTheme
import com.longzhousz.ami.ui.AssistantHistory
import com.longzhousz.ami.ui.AssistantPlaybackExamples
import com.longzhousz.ami.ui.AssistantReadingState
import com.longzhousz.ami.ui.ExperienceLayoutEditor
import com.longzhousz.ami.ui.SettingsScreen
import com.longzhousz.ami.ui.SettingsSection
import com.longzhousz.ami.ui.rememberAssistantReadingState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.time.LocalDate
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs

@RunWith(AndroidJUnit4::class)
class AmiExperienceFlowTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun motionTempoToolsShareAppearanceSettingsAndRejectInvalidOrStaleRequests() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as AmiApplication
        LocalLibraryFixture(app).use { fixture ->
            withModel(ExperienceChatClient { _, _, _ -> error("Local settings tools use no network") }, keyAvailable = false, fixtureRepository = fixture.repository) { model, _ ->
                compose.setContent { AmiTheme("system") { SettingsScreen(model, {}, {}, {}, {}) } }
                compose.onNodeWithText("外观").performScrollTo().performClick()
                val runtime = model.experienceRuntime
                val origin =
                    compose.runOnIdle {
                        runtime.setAssistantVisible(true)
                        runtime.context()
                    }
                val read = origin.tools.getValue("read_motion_tempo")
                val write = origin.tools.getValue("set_motion_tempo")
                assertFalse(read.mutation)
                assertTrue(write.mutation)
                val allowed =
                    write.parameters
                        .getJSONObject("properties")
                        .getJSONObject("tempo")
                        .getJSONArray("enum")
                assertEquals(setOf("default", "quick"), (0 until allowed.length()).map { allowed.getString(it) }.toSet())

                fun call(
                    tool: ExperienceChatTool,
                    args: JSONObject = JSONObject(),
                ) = runBlocking(Dispatchers.Main) { runtime.execute(tool.name, args, origin) }

                val initial = call(read)
                assertEquals("motion_tempo_default", initial.code)
                assertEquals("default", initial.body.getString("tempo"))
                val quick = call(write, JSONObject().put("tempo", "quick"))
                assertEquals("motion_tempo_quick", quick.code)
                assertEquals("quick", quick.body.getString("tempo"))
                compose.onNodeWithText("快速").performScrollTo().assertIsSelected()
                assertEquals("quick", fixture.repository.prefs.getString(MotionTempo.PREFERENCE_KEY, null))

                val invalid =
                    listOf(
                        JSONObject(),
                        JSONObject().put("tempo", "Quick"),
                        JSONObject().put("tempo", "turbo"),
                        JSONObject().put("tempo", true),
                        JSONObject().put("tempo", JSONObject.NULL),
                        JSONObject().put("tempo", "default").put("unknown", true),
                    )
                invalid.forEach { assertEquals("invalid_arguments", call(write, it).code) }
                assertEquals("invalid_arguments", call(read, JSONObject().put("tempo", "default")).code)
                assertEquals(MotionTempo.Quick, fixture.repository.motionTempo.value)
                assertEquals("motion_tempo_default", call(write, JSONObject().put("tempo", "default")).code)
                compose.onNodeWithText("默认").performScrollTo().assertIsSelected()
                compose.onNodeWithText("快速").performScrollTo().performClick()
                assertEquals("quick", call(read).body.getString("tempo"))

                val pending = runBlocking(Dispatchers.Main) { runtime.prepareMutation(write.name, JSONObject().put("tempo", "default"), origin) }
                compose.runOnIdle {
                    runtime.setAssistantVisible(false)
                    runtime.setAssistantVisible(true)
                }
                assertEquals("stale_page", runBlocking(Dispatchers.Main) { pending() }.code)
                assertEquals("stale_page", call(read).code)
                assertEquals(MotionTempo.Quick, fixture.repository.motionTempo.value)
                assertEquals("quick", fixture.repository.prefs.getString(MotionTempo.PREFERENCE_KEY, null))
            }
        }
    }

    @Test
    fun albumSelectionsCreateTheReviewedPlaylistInOrderWithoutAModelKey() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as AmiApplication
        LocalLibraryFixture(app).use { fixture ->
            withModel(ExperienceChatClient { _, _, _ -> error("Explicit selection needs no model") }, keyAvailable = false, fixtureRepository = fixture.repository) { model, originals ->
                val evidence = MaterialEvidence.open("album-selection", "image")

                fun capture(name: String) {
                    if (evidence == null) return
                    compose.waitForIdle()
                    // UiAutomation captures the system-composited Dialog and Popup windows.
                    InstrumentationRegistry.getInstrumentation().uiAutomation.waitForIdle(600, 5_000)
                    evidence.screen(name)
                }
                val tracks =
                    originals.mapIndexed { index, song ->
                        song.copy(
                            id =
                                com.longzhousz.ami.core
                                    .digest("album-chat-$index"),
                            title = "选曲 $index",
                            album = "长按选曲测试",
                            track = index + 1,
                        )
                    }
                tracks.forEach(fixture.repository.db::upsert)
                fixture.repository.reload()
                compose.setContent { AmiApp(model, {}, {}, {}, {}, {}) }
                compose.waitUntil(10_000) { compose.onAllNodesWithText(tracks.first().album).fetchSemanticsNodes().isNotEmpty() }
                compose.onNodeWithText(tracks.first().album).performClick()
                listOf(2, 0, 2, 1).forEachIndexed { step, index ->
                    compose.onNodeWithTag("local-album-tracks").performScrollToKey(tracks[index].id)
                    val row = compose.onNode(hasText(tracks[index].title) and hasAnyAncestor(hasTestTag("local-album-tracks")))
                    row.assertIsDisplayed().performSemanticsAction(SemanticsActions.OnLongClick)
                    if (step == 0) capture("track-menu")
                    compose.onNodeWithText("添加到对话").performClick()
                    compose.onNodeWithTag("experience-panel").assertDoesNotExist()
                }
                compose.onNodeWithTag("experience-open").performClick()
                compose.onNodeWithText("已选 3 首歌").performClick()
                capture("review")
                compose.onNodeWithContentDescription("移除第 2 首《选曲 0》").performClick()
                compose.onNodeWithContentDescription("返回对话").performClick()
                compose.closeAssistant()
                compose.onNodeWithTag("experience-open").performClick()
                compose.onNodeWithText("已选 2 首歌").assertIsDisplayed()
                capture("chat")
                val instruction = "把这些歌整理成歌单"
                compose.onNodeWithTag("experience-input").performClick().performTextInput(instruction)
                tapSendAboveTheKeyboard()
                compose.runOnIdle {
                    assertTrue(
                        "The touch must submit the selected songs",
                        model.experienceChat.state.value.messages
                            .any { it.kind == ExperienceChatMessageKind.USER && it.text.contains(instruction) },
                    )
                }
                compose.waitUntil(15_000) {
                    model.experienceChat.state.value
                        .let { !it.running && it.messages.isNotEmpty() }
                }
                val store = fixture.repository.localPlaylists
                val members =
                    runBlocking {
                        val playlist = store.load().playlists.single()
                        store.select(playlist.id)
                        store.load().selected!!.members
                    }
                assertEquals(listOf(tracks[2].id, tracks[1].id), members.map { it.song?.id })
                compose.onNodeWithText("已选 2 首歌").assertDoesNotExist()
            }
        }
    }

    @Test
    fun selectedTrackReviewRestoresTheDraftAndTypingAfterSystemBack() =
        withAssistantEvidence("selected-track-typing") { model, evidence ->
            val session = model.cloud.likes.value.session
            val sample = Song("selection", "", folder = "", title = "同名曲", album = "现场合辑")
            compose.runOnIdle {
                repeat(20) { index ->
                    model.experienceChat.addTrack(session, sample.copy(id = "selection-$index", artist = "艺人 ${index + 1}"))
                }
            }
            val input = compose.onNodeWithTag("experience-input")
            val draft = "按我选的顺序"
            input.performClick().performTextInput(draft)
            input.performSemanticsAction(SemanticsActions.SetSelection) { set -> assertTrue(set(2, 2, false)) }
            compose.waitUntil(5_000) { imeVisible() }
            val picker = compose.onNodeWithTag("experience-review-tracks").assertIsDisplayed().assertContentDescriptionEquals("已选 20 首歌")
            val send = compose.onNodeWithContentDescription("发送").assertIsDisplayed().assertIsEnabled()
            val bounds = input.getUnclippedBoundsInRoot()
            val action = picker.getUnclippedBoundsInRoot()
            assertTrue(action.bottom <= bounds.top || action.right <= bounds.left)
            assertTrue(bounds.right <= send.getUnclippedBoundsInRoot().left)

            fun capture(name: String) {
                if (evidence == null) return
                InstrumentationRegistry.getInstrumentation().uiAutomation.waitForIdle(600, 5_000)
                evidence.screen(name)
            }
            capture("typing")
            picker.performClick()
            compose.waitUntil(5_000) { !imeVisible() }
            val review = compose.onNodeWithTag("experience-track-review").assertIsDisplayed()
            compose.onAllNodes(isDialog()).assertCountEquals(1)
            input.assertDoesNotExist()
            capture("review")
            review.performScrollToKey("selection-19")
            compose.onNodeWithContentDescription("移除第 20 首《同名曲》").performClick()
            assertEquals(19, model.experienceChat.state.value.selectedTracks.size)
            pressSystemBack(dialog = true)
            // Android can report the IME before the restored input has been laid out.
            compose.waitUntil(5_000) { imeVisible() && input.isDisplayed() }
            input
                .assertIsDisplayed()
                .assertIsFocused()
                .assertTextContains(draft)
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.TextSelectionRange, TextRange(2)))
            compose.onNodeWithTag("experience-review-tracks").assertContentDescriptionEquals("已选 19 首歌")
            capture("typing-restored")
        }

    @Test
    fun assistantShowsSearchCandidatesInNativeOrderWithVersionMetadata() {
        val results =
            ExperienceTrackResults(
                "fixture-batch",
                listOf(
                    ExperienceTrackRow("晴天", "合成艺人甲", "现场专辑甲", true),
                    ExperienceTrackRow("晴天", "合成艺人乙", "现场专辑乙", false),
                    ExperienceTrackRow("晴天", "合成艺人丙", "现场专辑丙", true),
                ),
            )
        val chat = ExperienceChatState(listOf(ExperienceChatMessage(ExperienceChatMessageKind.SEARCH_RESULTS, "", searchResults = results, id = 1)))
        compose.setContent {
            AmiTheme("light") {
                Surface { AssistantHistory(chat, Modifier.fillMaxSize()) }
            }
        }
        val positions =
            results.tracks.mapIndexed { index, track ->
                compose
                    .onNodeWithTag("experience-search-result-${index + 1}")
                    .assertIsDisplayed()
                    .assertTextContains("${index + 1}. ${track.title}")
                    .assertTextContains("${track.artist} · ${track.album}")
                    .getUnclippedBoundsInRoot()
                    .top
            }
        assertTrue(positions.zipWithNext().all { (above, below) -> above < below })
        compose.onNodeWithTag("experience-search-result-2").assertTextContains("暂不可播")
    }

    @Test
    fun assistantKeepsReceiptsVisibleAndDoesNotInviteRepeatingAnInterruptedOperation() {
        val problem =
            ExperienceChatMessage(
                ExperienceChatMessageKind.STATUS,
                "",
                ExperienceChatCode.NETWORK_ERROR,
                id = 3,
                accountSession = 81L,
                recovery = ChatRecovery.REVIEW,
            )
        val receipt = ExperienceChatMessage(ExperienceChatMessageKind.RECEIPT, "此项已应用", "layout_applied", id = 2)
        val state = mutableStateOf(ExperienceChatState(listOf(receipt, problem)))
        var edits = 0
        compose.setContent {
            AmiTheme("dark") {
                Surface {
                    AssistantHistory(state.value, Modifier.fillMaxSize(), retry = { edits++ })
                }
            }
        }
        compose.onNodeWithText("此项已应用", substring = true).assertExists()
        compose.onNodeWithText("连接中断，请检查网络。").assertExists()
        compose.onNodeWithText("本轮已有操作结果", substring = true).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("编辑后重试").assertDoesNotExist()
        compose.runOnIdle {
            state.value = ExperienceChatState(listOf(problem.copy(id = 4, code = ExperienceChatCode.INVALID_RESPONSE, recovery = ChatRecovery.EDIT)))
        }
        compose.onNodeWithText("这次回复无法使用", substring = true).assertExists()
        compose.onNodeWithText("编辑后重试").performScrollTo().performClick()
        compose.runOnIdle { assertEquals(1, edits) }
    }

    @Test
    fun offlineExamplesDoNotAdvertiseTheModelAndModelExamplesRequireASend() {
        val configured = mutableStateOf(false)
        val draft = mutableListOf<String>()
        val similar =
            requireNotNull(
                com.longzhousz.ami.core
                    .similarMusicDraft("夜航", "南岸"),
            )
        compose.setContent {
            AmiTheme("dark") {
                Surface { AssistantPlaybackExamples(modelReady = configured.value, similarDraft = similar, fillDraft = { draft += it }) }
            }
        }
        compose.onNodeWithText("点选填入，无需密钥").assertIsDisplayed()
        compose.onNodeWithText("AI 选歌", substring = true).assertDoesNotExist()
        compose.onNodeWithText("听点相似的").assertDoesNotExist()
        compose.onNodeWithText("本周听了多久").performClick()
        compose.onNodeWithText("搜一下《晚风》").performClick()
        compose.runOnIdle {
            assertEquals(listOf("本周听了多久", "搜一下《晚风》"), draft)
            configured.value = true
        }
        compose.onNodeWithText("点选填入，无需密钥").assertDoesNotExist()
        compose.onNodeWithText("AI 选歌 适合专注的器乐").performClick()
        compose.runOnIdle { assertEquals("AI 选歌 适合专注的器乐", draft.last()) }
        compose.onNodeWithText("听点相似的").performClick()
        compose.runOnIdle { assertEquals(similar, draft.last()) }
    }

    @Test
    fun adviceOffersLocalReferencesOnlyAsDraftActionsOnTheLatestCard() {
        val origin = ExperienceChatContext(1, 1, JSONObject())
        val brief = requireNotNull(SongBrief.from("AI 选歌 根据我的听歌记录挑三首"))
        val guide = requireNotNull(brief.clarification())
        val source = ExperienceChatMessage(ExperienceChatMessageKind.ASSISTANT, "", id = 1, accountSession = 1, advice = AdviceOptions(guide, origin))
        val state = mutableStateOf(ExperienceChatState(listOf(source)))
        val chosen = mutableListOf<Pair<Long, String>>()
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale = 1.6f)) {
                AmiTheme("dark") {
                    Surface {
                        AssistantHistory(state.value, Modifier.fillMaxSize(), replyEnabled = true, onMessageReply = { card, command -> chosen += card.id to command })
                    }
                }
            }
        }
        compose
            .onNodeWithText(CHOOSE_RECENT)
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()
        val current =
            requireNotNull(
                SongBrief.from("AI 选歌 参考当前这首歌")?.clarification {
                    com.longzhousz.ami.core
                        .Song("fixture", "file:///fixture", folder = "private", title = "清晨", artist = "北岸")
                },
            )
        val card = source.copy(id = 2, advice = AdviceOptions(current, origin))
        compose.runOnIdle {
            assertEquals(listOf(1L to CHOOSE_RECENT), chosen)
            state.value = ExperienceChatState(listOf(source, card))
        }
        compose.onNodeWithText(CHOOSE_RECENT).assertDoesNotExist()
        compose
            .onNodeWithText("用《清晨》· 北岸 作参考")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()
        compose.onNodeWithText(NEW_SUGGESTIONS).assertDoesNotExist()
        compose.runOnIdle {
            assertEquals(2L to "选第1首作参考", chosen.last())
            state.value = ExperienceChatState(listOf(card, ExperienceChatMessage(ExperienceChatMessageKind.USER, "下一轮", id = 3)))
        }
        compose.onNodeWithText("用《清晨》· 北岸 作参考").assertDoesNotExist()
    }

    @Test
    fun assistantMarksSuggestionsAsUnverifiedAndSearchesOnlyTheSourceIChoose() {
        val origin =
            ExperienceChatContext(
                1,
                1,
                JSONObject(),
                capabilities =
                    listOf(
                        HarnessCapability(MusicSource.LOCAL, "本地", MusicOperations.Search),
                        HarnessCapability(MusicSource.NETEASE, "网易云", MusicOperations.Search),
                    ),
            )
        val brief = requireNotNull(SongBrief.from("AI 选歌 慢跑时听"))
        val guide = requireNotNull(brief.parse("""{"songs":[{"title":"清空队列","artist":"合成歌手","reason":"适合慢跑。"}]}"""))
        val source =
            ExperienceChatMessage(
                ExperienceChatMessageKind.ASSISTANT,
                "",
                id = 1,
                accountSession = 1,
                advice = AdviceOptions(guide, origin),
            )
        val state = mutableStateOf(ExperienceChatState(listOf(source)))
        val enabled = mutableStateOf(false)
        val chosen = mutableListOf<Pair<Long, String>>()
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale = 1.6f)) {
                AmiTheme("light") {
                    Surface {
                        AssistantHistory(
                            state.value,
                            Modifier.fillMaxSize(),
                            replyEnabled = enabled.value,
                            onMessageReply = { card, command -> chosen += card.id to command },
                        )
                    }
                }
            }
        }
        compose.onNodeWithTag("assistant-advice-card").assertExists()
        compose.onNodeWithText("模型建议", substring = true).assertExists()
        compose.onNodeWithText("在本地找版本").assertIsNotEnabled()
        compose.onNodeWithText(NEW_SUGGESTIONS).assertIsNotEnabled()
        compose.runOnIdle { enabled.value = true }
        compose.onNodeWithText("网易云").performScrollTo().performClick()
        compose.onNodeWithText("在本地找版本").assertDoesNotExist()
        compose
            .onNodeWithContentDescription("在网易云查找 合成歌手 的《清空队列》")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()
        compose.runOnIdle {
            assertEquals(listOf(1L to "在网易云查第1条推荐的版本"), chosen)
            state.value = ExperienceChatState(listOf(source, ExperienceChatMessage(ExperienceChatMessageKind.STATUS, "", "online_search_empty", id = 2, parentCardId = 1)))
        }
        compose.onNodeWithText(EDIT_SUGGESTIONS).performScrollTo().performClick()
        compose.onNodeWithText(NEW_SUGGESTIONS).performScrollTo().performClick()
        compose.runOnIdle {
            assertEquals(listOf(1L to EDIT_SUGGESTIONS, 1L to NEW_SUGGESTIONS), chosen.takeLast(2))
            state.value = ExperienceChatState(listOf(source, ExperienceChatMessage(ExperienceChatMessageKind.USER, "下一次", id = 3)))
        }
        compose.onNodeWithText(NEW_SUGGESTIONS).assertDoesNotExist()
        compose.onNodeWithText("在网易云找版本").assertDoesNotExist()
    }

    @Test
    fun assistantListeningAnswersKeepDatesAndFollowUpsAtLargeFontSize() {
        val question = ListeningQuestion(ListeningSpan.WEEK, ListeningTopic.SONGS)
        val brief =
            ListeningBrief(
                question,
                question.span.dates(LocalDate.of(2026, 10, 7)),
                ListeningFigures(160_000, 2, 1, 1, 2, 1, 120_000, null),
                ranking = listOf(ListeningEntry("合成歌曲", "合成歌手", 120_000)),
                incomplete = true,
            )
        val result =
            ExperienceChatMessage(
                ExperienceChatMessageKind.RECEIPT,
                "",
                "system_stats_ready",
                id = 1,
                listening = brief,
                listeningSources = listOf(CardSource(MusicSource.LOCAL, "本地"), CardSource(MusicSource.NETEASE, "网易云")),
            )
        val state = mutableStateOf(ExperienceChatState(listOf(result)))
        val enabled = mutableStateOf(false)
        val chosen = mutableListOf<Pair<Long, String>>()
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale = 1.7f)) {
                AmiTheme("dark") {
                    Surface {
                        AssistantHistory(
                            state.value,
                            Modifier.fillMaxSize(),
                            replyEnabled = enabled.value,
                            onMessageReply = { source, text -> chosen += source.id to text },
                        )
                    }
                }
            }
        }
        compose.onNodeWithText(brief.dates.selected.label).assertExists()
        compose.onNodeWithText("听了 2 分 40 秒").assertExists()
        compose.onNodeWithText("75%", useUnmergedTree = true).assertExists()
        compose.onNodeWithText("合成歌曲", useUnmergedTree = true).assertExists()
        compose.onNodeWithText(requireNotNull(brief.caution)).assertExists()
        compose
            .onNodeWithText("按艺人看")
            .performScrollTo()
            .assertIsDisplayed()
            .assertIsNotEnabled()
        val search = "查找第 1 项《合成歌曲》"
        compose.onNodeWithContentDescription(search).assertIsNotEnabled()
        compose.runOnIdle { enabled.value = true }
        compose.onNodeWithContentDescription(search).performScrollTo().performClick()
        compose.onNodeWithText("在本地查找").performScrollTo().assertIsDisplayed()
        compose.runOnIdle { assertTrue(chosen.isEmpty()) }
        compose.onNodeWithText("在网易云查找").performScrollTo().performClick()
        compose.onNodeWithText("按艺人看").performScrollTo().performClick()
        compose.runOnIdle {
            assertEquals(listOf(1L to "在网易云查聆听排行第1项", 1L to "按艺人看"), chosen)
            state.value = ExperienceChatState(listOf(result, ExperienceChatMessage(ExperienceChatMessageKind.USER, "继续", id = 2)))
        }
        compose.onNodeWithText("按艺人看").assertDoesNotExist()
        compose.onNodeWithContentDescription(search).assertDoesNotExist()
    }

    @Test
    fun onlyTheCurrentPlayableVersionOffersAPlaybackReply() {
        val result =
            ExperienceTrackResults(
                "search-batch",
                listOf(
                    ExperienceTrackRow("月光", "南岸", "现场版", false),
                    ExperienceTrackRow("月光", "北岸", "录音室版", true),
                ),
            )
        val source = ExperienceChatMessage(ExperienceChatMessageKind.SEARCH_RESULTS, "", searchResults = result, id = 1)
        val choose = ExperienceChatMessage(ExperienceChatMessageKind.RECEIPT, "", "music_named_choose", id = 2, continuedSearchId = result.id)
        val chat = mutableStateOf(ExperienceChatState(listOf(source, choose)))
        val replies = mutableListOf<Pair<Long, String>>()
        compose.setContent {
            AmiTheme("dark") {
                Surface {
                    AssistantHistory(
                        chat.value,
                        Modifier.fillMaxSize(),
                        onMessageReply = { message, command -> replies += message.id to command },
                        replyEnabled = true,
                    )
                }
            }
        }
        compose.onNodeWithTag("experience-search-result-1").assertHasNoClickAction()
        val playable = compose.onNodeWithTag("experience-search-result-2")
        playable.assertHasClickAction().assertTextContains("北岸 · 录音室版").performClick()
        compose.runOnIdle {
            assertEquals(listOf(1L to "播放第2首"), replies)
            chat.value = ExperienceChatState(chat.value.messages + ExperienceChatMessage(ExperienceChatMessageKind.ASSISTANT, "另一轮对话", id = 3))
        }
        playable.assertHasNoClickAction()
    }

    @Test
    fun assistantOpensTheOfficialPageForTheTappedCandidate() {
        val results =
            ExperienceTrackResults(
                "qq-batch",
                listOf("合成艺人甲", "合成艺人乙").map { ExperienceTrackRow("同名歌曲", it, "", available = false, canOpenInProvider = true) },
                "QQ 音乐",
            )
        val chat = ExperienceChatState(listOf(ExperienceChatMessage(ExperienceChatMessageKind.SEARCH_RESULTS, "", searchResults = results, id = 7)))
        val selections = mutableListOf<Triple<Long, String, Int>>()
        compose.setContent {
            AmiTheme("light") {
                Surface { AssistantHistory(chat, Modifier.fillMaxSize()) { id, batch, number -> selections += Triple(id, batch, number) } }
            }
        }
        compose.onNodeWithTag("experience-search-result-2").assertTextContains("合成艺人乙")
        compose.onNodeWithTag("experience-open-result-2", useUnmergedTree = true).assertHasClickAction().performClick()
        compose.runOnIdle { assertEquals(listOf(Triple(7L, "qq-batch", 2)), selections) }
    }

    @Test
    fun shrinkingTheAssistantKeepsTheLatestReplyVisibleUnlessReadingHistory() {
        val messages = (1L..40L).map { ExperienceChatMessage(ExperienceChatMessageKind.ASSISTANT, "合成回复 $it", id = it) }
        val chat = ExperienceChatState(messages)
        val reading = AssistantReadingState()
        val panelHeight = mutableStateOf(420.dp)
        compose.setContent {
            AmiTheme("light") {
                Box(Modifier.fillMaxSize()) { AssistantHistory(chat, Modifier.height(panelHeight.value), reading) }
            }
        }
        val latest = compose.onNodeWithTag("experience-message-${messages.last().id}")
        latest.assertIsDisplayed()
        compose.waitUntil(5_000) { reading.position.latestReadId == messages.last().id && reading.position.atEnd }
        compose.runOnIdle { panelHeight.value = 220.dp }
        latest.awaitReplyDisplayed()

        compose.onNodeWithTag("experience-history").performScrollToIndex(5)
        compose.waitUntil(5_000) { !reading.position.atEnd }
        val anchor = compose.runOnIdle { reading.position }
        compose.runOnIdle { panelHeight.value = 160.dp }
        compose.onNodeWithTag("experience-message-${anchor.messageId}").assertIsDisplayed()
        compose.runOnIdle { assertEquals(anchor, reading.position) }
    }

    @Test
    fun repeatedRepliesKeepTheReadingAnchorThroughAppendPanelReopenAndRestore() {
        val messages = (1L..80L).map { ExperienceChatMessage(ExperienceChatMessageKind.ASSISTANT, "合成回复 $it", id = it) }
        val last = messages.last()
        val chat = mutableStateOf(ExperienceChatState(messages))
        val shown = mutableStateOf(true)
        val restoration = StateRestorationTester(compose)
        lateinit var reading: AssistantReadingState
        restoration.setContent {
            val state = rememberAssistantReadingState("fixture-session")
            SideEffect { reading = state }
            if (shown.value) {
                AmiTheme("light") { Surface { AssistantHistory(chat.value, Modifier.fillMaxSize(), state) } }
            }
        }
        compose.onNodeWithTag("experience-message-${last.id}").assertIsDisplayed()
        compose.runOnIdle {
            chat.value = chat.value.copy(messages = chat.value.messages + last.copy(id = last.id + 1))
        }
        compose.onNodeWithTag("experience-message-${last.id + 1}").assertIsDisplayed()

        val history = compose.onNodeWithTag("experience-history")
        history.performScrollToIndex(8)
        history.performTouchInput { swipeUp(startY = height * .60f, endY = height * .53f, durationMillis = 600) }
        compose.waitUntil(5_000) { !reading.position.atEnd }
        val anchor = compose.runOnIdle { reading.position }
        repeat(2) { index ->
            compose.runOnIdle {
                chat.value = chat.value.copy(messages = chat.value.messages + last.copy(id = last.id + 2 + index))
            }
            compose.onNodeWithText("查看新消息").assertIsDisplayed()
            compose.runOnIdle {
                assertEquals(anchor.messageId, reading.position.messageId)
                assertTrue(abs(anchor.offset - reading.position.offset) <= 1)
            }
        }
        compose.runOnIdle { shown.value = false }
        history.assertDoesNotExist()
        compose.runOnIdle { shown.value = true }
        history.assertIsDisplayed()
        restoration.emulateSavedInstanceStateRestore()
        compose.runOnIdle {
            assertEquals(anchor.messageId, reading.position.messageId)
            assertTrue(abs(anchor.offset - reading.position.offset) <= 1)
        }
        compose.onNodeWithText("查看新消息").performClick()
        compose.onNodeWithTag("experience-message-${last.id + 3}").assertIsDisplayed()
        compose.onNodeWithText("查看新消息").assertDoesNotExist()
    }

    @Test
    fun systemNavigationReachesTheNativeImportEntry() {
        val launched = AtomicBoolean()
        withModel(SystemNavigationModel("import")) { model, _ ->
            compose.setContent { AmiApp(model, { launched.set(true) }, {}, {}, {}, {}) }
            openAssistant(model, ExperiencePage.LIBRARY)
            sendNavigationRequest(model, "打开本地音乐文件夹授权")
            compose.waitUntil(5_000) { launched.get() }
            compose.onNodeWithTag("experience-panel").assertDoesNotExist()
        }
    }

    @Test
    fun assistantButtonDefaultsOffAndCanBeToggledFromSettings() =
        LocalLibraryFixture(InstrumentationRegistry.getInstrumentation().targetContext).use { fixture ->
            assertFalse(fixture.repository.secrets.configured())
            withModel(ExperienceChatClient { _, _, _ -> error("Settings called the model") }, keyAvailable = false, assistantPreference = null, fixtureRepository = fixture.repository) { model, _ ->
                compose.setContent { AmiApp(model, {}, {}, {}, {}, {}) }
                compose.onNodeWithTag("experience-open").assertDoesNotExist()
                compose.onNodeWithContentDescription("设置").performClick()
                compose.onNodeWithText("AMI 助手").performScrollTo().performClick()
                val toggle = compose.onNodeWithTag("settings-assistant-toggle")
                toggle.assertIsOff().performClick()
                compose.onNodeWithTag("experience-open").assertIsDisplayed().performClick()
                compose.onNode(hasText("设置模型密钥") or hasContentDescription("设置模型密钥")).assertIsDisplayed().performClick()
                compose.onNodeWithTag("experience-panel").assertDoesNotExist()
                compose.onNodeWithTag("settings-assistant").assertIsDisplayed()
                compose.onNodeWithTag("experience-open").assertIsNotFocused()
                compose.onNodeWithContentDescription("返回设置").performClick()
                compose.onNodeWithText("存储与数据").performScrollTo().performClick()
                compose.onNodeWithTag("experience-open").performClick()
                compose.onNode(hasText("设置模型密钥") or hasContentDescription("设置模型密钥")).assertIsDisplayed().performClick()
                compose.onNodeWithTag("settings-assistant").assertIsDisplayed()
                assertTrue(model.repository.prefs.getBoolean("assistantButtonEnabled", false))
                toggle.assertIsOn().performClick()
                compose.onNodeWithTag("experience-open").assertDoesNotExist()
                compose.onNodeWithText("DeepSeek API Key").assertIsDisplayed()
                assertFalse(model.repository.prefs.getBoolean("assistantButtonEnabled", true))
            }
        }

    @Test
    fun assistantUpdateLeavesTheCurrentSettingsSubpageForNativeUpdateFeedback() =
        withModel(SystemNavigationModel("update")) { model, _ ->
            compose.setContent { AmiApp(model, {}, {}, {}, {}, {}, initialPage = 2) }
            compose.onNodeWithText("存储与数据").performClick()
            compose.onNodeWithText("备份与恢复").assertIsDisplayed()
            openAssistant(model, ExperiencePage.SETTINGS)
            sendNavigationRequest(model, "检查可安装的应用更新")
            compose.onNodeWithText("当前构建不支持应用内更新").assertIsDisplayed()
            compose.onNodeWithText("备份与恢复").assertDoesNotExist()
        }

    @Test
    fun accountShortcutReturnsToTheSameAlbumAfterSavedStateRestoration() =
        withModel(SystemNavigationModel("login")) { model, songs ->
            val revision = model.experiences.state.value.revision
            val addShelf = JSONArray("""[{"op":"add","id":"shelf","type":"album_shelf","properties":{"source":"local"}}]""")
            assertTrue(runBlocking { model.experiences.edit(ExperiencePage.LIBRARY, emptyList(), revision, addShelf, preview = false).ok })
            val album =
                model.repository.library.value.albums
                    .first { it.songs.any { song -> song.id == songs.first().id } }
            val restoration = StateRestorationTester(compose)
            restoration.setContent { AmiApp(model, {}, {}, {}, {}, {}) }
            compose.onNodeWithTag("experience-component:shelf:album:${album.key}").performClick()
            val tracks = compose.onNodeWithTag("local-album-tracks")
            tracks.assertIsDisplayed()
            openAssistant(model, ExperiencePage.ALBUM)
            sendNavigationRequest(model, "打开网易云账号设置")
            compose.onNodeWithTag("experience-panel").assertDoesNotExist()
            compose.onNodeWithTag("settings-accounts").assertIsDisplayed()

            restoration.emulateSavedInstanceStateRestore()
            compose.onNodeWithTag("settings-accounts").assertIsDisplayed()
            compose.onNodeWithContentDescription("返回上一页").performClick()
            tracks.assertIsDisplayed()
            tracks.performScrollToNode(hasText(songs.first().title))
            compose.onNodeWithText(songs.first().title).assertIsDisplayed()
            openAssistant(model, ExperiencePage.ALBUM)
            sendNavigationRequest(model, "再打开账号设置")
            compose.onNodeWithTag("settings-accounts").assertIsDisplayed()
            val shell = model.experiences.state.value
            val removal = JSONArray(listOf("album_cover", "album_content", "album_metadata", "album_back").map { JSONObject().put("op", "remove").put("id", it) })
            assertTrue(runBlocking { model.experiences.edit(ExperiencePage.SHELL, shell.layout.shell, shell.revision, removal, preview = false).ok })
            compose.onNodeWithContentDescription("返回上一页").performClick()
            tracks.assertDoesNotExist()
            compose.onNodeWithTag("experience-component:shelf:album:${album.key}").assertIsDisplayed()
        }

    @Test
    fun systemBackRestoresThePlayerOnlyWhileACurrentSongIsAvailable() =
        withModel(SystemNavigationModel("login")) { model, songs ->
            fun openAccountsFromPlayer(message: String) {
                openAssistant(model, ExperiencePage.PLAYER)
                sendNavigationRequest(model, message)
                compose.onNodeWithTag("settings-accounts").assertIsDisplayed()
            }
            compose.setContent { AmiApp(model, {}, {}, {}, {}, {}) }
            compose.waitUntil(10_000) { model.player.state.value.connected }
            compose.runOnIdle { model.play(listOf(songs.first())) }
            compose.waitUntil(10_000) { model.player.state.value.id == songs.first().id }
            compose.onNodeWithTag("mini-player").performClick()
            val player = compose.onNodeWithTag("full-player")
            player.assertIsDisplayed()
            openAccountsFromPlayer("打开账号设置")
            player.assertDoesNotExist()
            pressSystemBack(dialog = false)
            compose.waitUntil(5_000) { compose.onAllNodesWithTag("full-player").fetchSemanticsNodes().isNotEmpty() }
            player.assertIsDisplayed()
            assertEquals(songs.first().id, model.player.state.value.id)

            openAccountsFromPlayer("再次打开账号设置")
            compose.runOnIdle { model.player.clear() }
            compose.waitUntil(10_000) { model.playback.currentSong.value == null }
            pressSystemBack(dialog = false)
            compose.waitUntil(5_000) { compose.onAllNodesWithTag("settings-accounts").fetchSemanticsNodes().isEmpty() }
            compose.onNodeWithTag("settings-accounts").assertDoesNotExist()
            player.assertDoesNotExist()
            openAssistant(model, ExperiencePage.LIBRARY)
            compose.closeAssistant()
        }

    @Test
    fun accountsDialogBackStaysInSettingsBeforeReturningToTheSourceSection() =
        withModel(SystemNavigationModel("login")) { model, _ ->
            compose.setContent { AmiApp(model, {}, {}, {}, {}, {}, initialPage = 2) }
            compose.onNodeWithText("存储与数据").performClick()
            val storage = compose.onNodeWithTag("settings-storage")
            storage.assertIsDisplayed()
            openAssistant(model, ExperiencePage.SETTINGS)
            sendNavigationRequest(model, "打开账号设置")
            val accounts = compose.onNodeWithTag("settings-accounts")
            accounts.assertIsDisplayed()
            compose.onNodeWithText("网易云账号").performClick()
            compose.onNode(isDialog()).assertIsDisplayed()

            pressSystemBack(dialog = true)
            compose.waitUntil(5_000) { compose.onAllNodes(isDialog()).fetchSemanticsNodes().isEmpty() }
            compose.onNode(isDialog()).assertDoesNotExist()
            accounts.assertIsDisplayed()
            pressSystemBack(dialog = false)
            compose.waitUntil(5_000) { compose.onAllNodesWithTag("settings-storage").fetchSemanticsNodes().isNotEmpty() }
            storage.assertIsDisplayed()
        }

    @Test
    fun visibleAccountsShortcutUsesLatestCallbackForSystemAndToolbarBack() =
        withModel(SystemNavigationModel("login"), keyAvailable = false) { model, _ ->
            val calls = CopyOnWriteArrayList<String>()
            val exit = mutableStateOf<() -> Unit>({ calls += "initial" })
            compose.setContent {
                AmiTheme("light") {
                    SettingsScreen(model, {}, {}, {}, {}, initialSection = SettingsSection.ACCOUNTS, onExitAccountsShortcut = exit.value)
                }
            }
            val accounts = compose.onNodeWithTag("settings-accounts")
            accounts.assertIsDisplayed()
            compose.runOnIdle { exit.value = { calls += "system" } }
            pressSystemBack(dialog = false)
            compose.waitUntil(5_000) { calls.isNotEmpty() }
            compose.runOnIdle { assertEquals(listOf("system"), calls) }

            accounts.assertIsDisplayed()
            compose.runOnIdle { exit.value = { calls += "toolbar" } }
            compose.onNodeWithContentDescription("返回上一页").performClick()
            compose.runOnIdle { assertEquals(listOf("system", "toolbar"), calls) }
        }

    private fun sendNavigationRequest(
        model: AmiViewModel,
        message: String,
    ) {
        sendWithoutKeyboard(model, message)
        compose.waitUntil(5_000) {
            compose.onAllNodesWithTag("experience-panel").fetchSemanticsNodes().isEmpty() && backWindowReady(dialog = false)
        }
    }

    private fun pressSystemBack(dialog: Boolean? = null) {
        if (dialog != null) compose.waitUntil(5_000) { backWindowReady(dialog) }
        // Dispatch to the focused Android window, including native dialogs and the IME.
        assertTrue(InstrumentationRegistry.getInstrumentation().uiAutomation.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK))
        compose.waitForIdle()
    }

    @Test
    fun namedPlaySelectsTheRequestedArtistInMedia3AndAmbiguousLookupKeepsTheQueue() {
        val modelCalls = AtomicInteger()
        val client =
            ExperienceChatClient { _, messages, _ ->
                modelCalls.incrementAndGet()
                if (messages.last().optString("role") == "tool") {
                    ExperienceChatReply("查询完成")
                } else {
                    ExperienceChatReply(toolCalls = listOf(ExperienceChatCall("lookup", ONLINE_SEARCH, JSONObject().put("query", "晴夜列车").toString())))
                }
            }
        val publicReads = AtomicInteger()
        val directory =
            HarnessProvider(
                "external-fixture",
                "外站",
                listOf(
                    HarnessOperation(MusicOperations.Search) { context, request ->
                        publicReads.incrementAndGet()
                        val rows =
                            if (request.query in setOf("外站曲目", "未授权版本")) {
                                val page = if (request.query == "外站曲目") QqMusicSongPage("https://i2.y.qq.com/a/song/fixture") else null
                                listOf(MusicCandidate(HarnessObject("external-fixture", "track", request.query, context.account), request.query, "北岸", "", available = page != null, native = page))
                            } else {
                                emptyList()
                            }
                        HarnessResult.Complete(MusicSearchPage(rows))
                    },
                ),
            )
        withModel(client, providers = listOf(directory)) { model, songs ->
            val seeded =
                songs.mapIndexed { index, song ->
                    song.copy(title = if (index == 0) "夜的第七章" else "晴夜列车", artist = if (index == 1) "北岸" else "南岸")
                }
            seeded.forEach(model.repository.db::upsert)
            model.repository.reload()
            compose.setContent { AmiApp(model, {}, {}, {}, {}, {}) }
            compose.waitUntil(10_000) {
                model.player.state.value.connected && model.repository.library.value.songsById[seeded[1].id]
                    ?.artist == "北岸"
            }
            compose.runOnIdle { model.play(listOf(seeded[0]), 0) }
            compose.waitUntil(10_000) { model.player.state.value.id == seeded[0].id && model.player.state.value.playing }
            openAssistant(model, ExperiencePage.LIBRARY)
            // A paused, distinguishable original queue makes a spurious resume or replace observable.
            compose.runOnIdle { model.player.toggle() }
            compose.waitUntil(10_000) { !model.player.state.value.playing }

            fun assertOriginal() {
                val state = model.player.state.value
                assertEquals(listOf(seeded[0].id), state.queue)
                assertFalse(state.playing)
            }
            send(model, "搜索晴夜列车")
            assertEquals(0, modelCalls.get())
            assertEquals(
                2,
                model.experienceChat.state.value.messages
                    .last { it.searchResults != null }
                    .searchResults!!
                    .tracks.size,
            )
            assertOriginal()
            send(model, "播放《晴夜列车》")
            assertEquals(
                "music_named_choose",
                model.experienceChat.state.value.messages
                    .last()
                    .code,
            )
            assertOriginal()
            assertEquals(0, publicReads.get())
            for ((title, code) in listOf("外站曲目" to MUSIC_SOURCE_CANNOT_PLAY, "未授权版本" to "online_track_unavailable", "查无此歌" to "online_search_empty")) {
                send(model, "播放《$title》")
                assertEquals(
                    code,
                    model.experienceChat.state.value.messages
                        .last()
                        .code,
                )
                assertOriginal()
            }
            assertEquals(3, publicReads.get())
            val callsBeforePlay = modelCalls.get()
            send(model, "播放北岸的《晴夜列车》")
            assertEquals(
                "online_play_submitted",
                model.experienceChat.state.value.messages
                    .last()
                    .code,
            )
            compose.waitUntil(10_000) { model.player.state.value.id == seeded[1].id && model.player.state.value.playing }
            compose.waitUntil(5_000) { compose.runOnIdle { model.player.currentPosition(seeded[1].id) > 100L } }
            compose.runOnIdle {
                val state = model.player.state.value
                android.util.Log.i("AmiDiscoveryQA", "fixtureTrack=${seeded.indexOfFirst { it.id == state.id }} playing=${state.playing} positionMs=${model.player.currentPosition(seeded[1].id)}")
            }
            assertEquals(listOf(seeded[1].id), model.player.state.value.queue)
            send(model, "播放夜的第七章")
            compose.waitUntil(10_000) { model.player.state.value.id == seeded[0].id && model.player.state.value.playing }
            send(model, "播放北岸的晴夜列车")
            compose.waitUntil(10_000) { model.player.state.value.id == seeded[1].id && model.player.state.value.playing }
            assertEquals(callsBeforePlay, modelCalls.get())
        }
    }

    @Test
    fun localSearchAndListeningQuestionsWorkThroughTheComposerWithoutAKey() =
        LocalLibraryFixture(InstrumentationRegistry.getInstrumentation().targetContext).use { fixture ->
            withModel(ExperienceChatClient { _, _, _ -> error("Local questions called a model") }, keyAvailable = false, fixtureRepository = fixture.repository) { model, songs ->
                compose.setContent { AmiApp(model, {}, {}, {}, {}, {}) }
                openAssistant(model, ExperiencePage.LIBRARY)
                val chat = model.experienceChat.state
                sendWithoutKeyboard(model, "只在本地找《Agent fixture 2》")
                val matches = checkNotNull(chat.value.currentSearch()?.searchResults)
                assertEquals(songs[2].title, matches.tracks.single().title)
                assertEquals(MusicSource.LOCAL, matches.tracks.single().source)

                sendWithoutKeyboard(model, "9")
                assertEquals(
                    "online_invalid_number",
                    chat.value.messages
                        .last()
                        .code,
                )
                assertEquals(
                    matches.id,
                    chat.value
                        .currentSearch()
                        ?.searchResults
                        ?.id,
                )

                sendWithoutKeyboard(model, "本周听了多久")
                val report =
                    checkNotNull(
                        chat.value.messages
                            .last()
                            .listening,
                    )
                assertEquals(ListeningSpan.WEEK, report.question.span)
                assertNull(chat.value.currentSearch())
                compose.onNodeWithTag("assistant-listening-card").assertExists()

                sendWithoutKeyboard(model, "按艺人看")
                val artists =
                    checkNotNull(
                        chat.value.messages
                            .last()
                            .listening,
                    )
                assertEquals(ListeningTopic.ARTISTS, artists.question.topic)
                assertEquals(report.question.span, artists.question.span)
                assertFalse(chat.value.messages.any { it.code == "online_play_submitted" })

                val input = compose.onNodeWithTag("experience-input")
                val notice = compose.onNodeWithText("本次不联网，消息只留在本机。")
                input.performTextReplacement("AI 选歌 散步，不要联网")
                notice.assertIsDisplayed()
                input.performTextReplacement("AI 选歌 参考《不要联网》")
                notice.assertDoesNotExist()
                assertEquals(
                    artists,
                    chat.value.messages
                        .last()
                        .listening,
                )
            }
        }

    @Test
    fun assistantExamplesSelectOnlyTheSearchTermAndRequireAnExplicitSend() =
        LocalLibraryFixture(InstrumentationRegistry.getInstrumentation().targetContext).use { fixture ->
            withModel(ExperienceChatClient { _, _, _ -> error("Local help called a model") }, keyAvailable = false, fixtureRepository = fixture.repository) { model, _ ->
                compose.setContent { AmiApp(model, {}, {}, {}, {}, {}) }
                openAssistant(model, ExperiencePage.LIBRARY)
                val lyrics = "在歌词里找「晚风」"
                val queue = "在队列里找《晚风》"
                compose.onNodeWithText(lyrics).assertDoesNotExist()
                compose.onNodeWithText("更多指令").performScrollTo().performClick()
                compose.onNodeWithText("当前音质").performScrollTo().assertIsDisplayed()
                compose.onNodeWithText("收起指令").performScrollTo().performClick()
                compose.onNodeWithText(lyrics).assertDoesNotExist()

                fun choose(text: String) {
                    compose.onNodeWithText(text).performScrollTo().performClick()
                    compose.onNodeWithTag("experience-input").assertTextEquals(text).assertIsFocused()
                    val draft = compose.runOnIdle { checkNotNull(model.experienceChat.draft.value) }
                    assertEquals("晚风", draft.text.substring(draft.selectionStart, draft.selectionEnd))
                }
                compose.onNodeWithText("更多指令").performScrollTo().performClick()
                choose(lyrics)
                assertTrue(
                    model.experienceChat.state.value.messages
                        .isEmpty(),
                )
                send(model, "播放指令")
                assertEquals(
                    "playback_help",
                    model.experienceChat.state.value.messages
                        .last()
                        .code,
                )
                choose(queue)
                assertEquals(2, model.experienceChat.state.value.messages.size)
            }
        }

    @Test
    fun boundLyricButtonsUseTheirActionNamesAndPreservePauseWithoutAKey() =
        LocalLibraryFixture(InstrumentationRegistry.getInstrumentation().targetContext).use { fixture ->
            withModel(ExperienceChatClient { _, _, _ -> error("Local buttons called a model") }, keyAvailable = false, fixtureRepository = fixture.repository, audioSeconds = 60) { model, songs ->
                val operations =
                    JSONArray(
                        """[
                        {"op":"add","id":"back","type":"action_button","binding":"previous_lyric_line"},
                        {"op":"add","id":"again","type":"action_button","binding":"replay_current_line","properties":{"label":"再听一遍"}},
                        {"op":"add","id":"ahead","type":"action_button","binding":"next_lyric_line"}
                    ]""",
                    )
                val revision = model.experiences.state.value.revision
                assertTrue(runBlocking { model.experiences.edit(ExperiencePage.PLAYER, emptyList(), revision, operations, preview = false).ok })
                compose.setContent { AmiApp(model, {}, {}, {}, {}, {}) }
                compose.waitUntil(10_000) { model.player.state.value.connected }
                compose.runOnIdle {
                    model.play(songs)
                    model.player.pause()
                }
                compose.waitUntil(10_000) {
                    model.lyrics.value.document
                        ?.lines
                        ?.size == 2 &&
                        model.player.state.value
                            .run { id == songs.first().id && !playing && duration > 0 }
                }
                compose.runOnIdle { model.player.seek(1500L) }
                compose.waitUntil(10_000) { model.player.state.value.position == 1500L }
                compose.onNodeWithTag("mini-player").performClick()

                fun press(
                    label: String,
                    expectedPosition: Long,
                ) {
                    compose.onNodeWithText(label).performScrollTo().performClick()
                    compose.waitUntil(10_000) {
                        model.player.state.value
                            .run { position == expectedPosition && !playing }
                    }
                }
                press("再听一遍", 1000L)
                press("上一句歌词", 200L)
                press("下一句歌词", 1000L)
                assertEquals(songs.map { it.id }, model.player.state.value.queue)
            }
        }

    @Test
    fun assistantPlaybackAndQueueSearchWorkWithoutAModelKey() =
        LocalLibraryFixture(InstrumentationRegistry.getInstrumentation().targetContext).use { fixture ->
            withModel(ExperienceChatClient { _, _, _ -> error("Local commands called a model") }, keyAvailable = false, fixtureRepository = fixture.repository, audioSeconds = 60) { model, songs ->
                compose.setContent { AmiApp(model, {}, {}, {}, {}, {}) }
                compose.waitUntil(10_000) { model.player.state.value.connected }
                compose.runOnIdle {
                    model.play(listOf(songs[0], songs[1], songs[0], songs[2]), 0)
                    model.player.pause()
                }
                compose.waitUntil(10_000) {
                    model.player.state.value
                        .run { currentIndex == 0 && duration >= 20_000 && !playing }
                }
                openAssistant(model, ExperiencePage.LIBRARY)
                compose.onNodeWithTag("experience-input").assertIsDisplayed().assertIsEnabled()
                compose.onNode(hasText("设置模型密钥") or hasContentDescription("设置模型密钥")).assertIsDisplayed()
                compose.onNodeWithText("播放进度").performScrollTo().performClick()
                compose.onNodeWithTag("experience-input").assertTextEquals("播放进度")
                compose.onNodeWithText("查看播放队列").assertDoesNotExist()
                compose.runOnIdle {
                    assertTrue(
                        model.experienceChat.state.value.messages
                            .isEmpty(),
                    )
                }
                submitDraft(model, "播放进度")
                compose.onNodeWithText("查看播放队列").assertDoesNotExist()
                compose.runOnIdle {
                    val quick = model.experienceRuntime.playbackContext(PlaybackShortcut.Current.Progress)
                    assertEquals(0, quick.info.length())
                    assertNull(quick.searchBatchId)
                    assertTrue(quick.tools.values.all { it.name == "playback_action" || it.nativeCapability?.providerId == "playback" })
                    assertTrue(
                        model.experienceRuntime
                            .context()
                            .info
                            .has("page"),
                    )
                }
                send(model, "这首歌是什么音质？")
                compose.onNodeWithText("本地文件\nWAV").awaitReplyDisplayed()
                assertEquals(
                    "WAV",
                    model.experienceChat.state.value.messages
                        .last()
                        .text,
                )
                assertFalse(model.player.state.value.playing)
                send(model, "给这首歌加红心")
                compose.onNodeWithText("这首歌已加红心").awaitReplyDisplayed()
                assertTrue(
                    model.repository.library.value.songsById
                        .getValue(songs[0].id)
                        .favorite,
                )
                send(model, "这首歌有红心吗？")
                assertEquals(
                    "favorite_on",
                    model.experienceChat.state.value.messages
                        .last()
                        .code,
                )
                send(model, "取消这首歌的红心")
                compose.onNodeWithText("这首歌未加红心").awaitReplyDisplayed()
                assertFalse(
                    model.repository.library.value.songsById
                        .getValue(songs[0].id)
                        .favorite,
                )
                assertFalse(model.player.state.value.playing)
                send(model, "队列下一页")
                val missingPage =
                    model.experienceChat.state.value.messages
                        .last()
                assertEquals("queue_page_missing", missingPage.code)
                compose.onNodeWithText("请先查看或搜索播放队列").awaitReplyDisplayed()
                send(model, "定位到0:20")
                compose.waitUntil(10_000) { model.player.state.value.position == 20_000L }
                send(model, "后退五秒")
                compose.waitUntil(10_000) {
                    model.player.state.value
                        .run { position == 15_000L && !playing }
                }
                send(model, "播放进度")
                assertTrue(
                    model.experienceChat.state.value.messages
                        .last()
                        .text
                        .contains("0:15 / 1:00"),
                )
                send(model, "切换到列表循环")
                send(model, "队列还剩多久？")
                compose.onNodeWithText("队列总时长\n4:00\n距队尾约 3:45").awaitReplyDisplayed()
                assertFalse(model.player.state.value.playing)
                compose.waitUntil(10_000) { model.lyrics.value.document != null && model.lyrics.value.songId == songs[0].id }
                send(model, "在歌词里找「s」")
                assertEquals(
                    "1. 0:00\n2. 0:01",
                    model.experienceChat.state.value.messages
                        .last()
                        .text,
                )
                assertEquals(15_000L, model.player.state.value.position)
                send(model, "跳到第三次出现的歌词「s」")
                val missingLyric =
                    model.experienceChat.state.value.messages
                        .last()
                assertEquals("lyric_occurrence_missing", missingLyric.code)
                compose.onNodeWithText("没有找到指定的这一次，请先查找歌词位置").awaitReplyDisplayed()
                assertEquals(15_000L, model.player.state.value.position)
                send(model, "在歌词里找「s」")
                compose
                    .onNodeWithTag("assistant-lyric-2")
                    .performScrollTo()
                    .assertIsDisplayed()
                    .performClick()
                compose.waitUntil(10_000) { !model.experienceChat.state.value.running }
                compose.waitUntil(10_000) {
                    model.player.state.value
                        .run { position == 1000L && !playing }
                }
                send(model, "快进五秒")
                compose.waitUntil(10_000) { model.player.state.value.position == 6000L }
                send(model, "重听这一句")
                compose.waitUntil(10_000) {
                    model.player.state.value
                        .run { position == 1000L && !playing }
                }
                send(model, "上一句")
                compose.waitUntil(10_000) {
                    model.player.state.value
                        .run { position == 200L && !playing }
                }
                send(model, "上一句")
                compose.onNodeWithText("前面没有带时间的歌词了").awaitReplyDisplayed()
                send(model, "下一句")
                compose.waitUntil(10_000) {
                    model.player.state.value
                        .run { position == 1000L && !playing }
                }
                send(model, "下一句")
                compose.onNodeWithText("后面没有带时间的歌词了").awaitReplyDisplayed()
                send(model, "在队列里找《Agent fixture 0》")
                compose
                    .onNodeWithTag("assistant-queue-1")
                    .awaitReplyDisplayed()
                    .assertIsSelected()
                    .assertTextContains("1. ${songs[0].title}")
                    .assertTextContains("${songs[0].artist} · ${songs[0].album}")
                assertEquals(
                    listOf(1, 3),
                    model.experienceChat.state.value.messages
                        .last()
                        .displayedQueue
                        ?.tracks
                        ?.map { it.number },
                )
                compose
                    .onNodeWithTag("assistant-queue-3")
                    .performScrollTo()
                    .assertIsDisplayed()
                    .performClick()
                compose.waitUntil(10_000) { model.player.state.value.currentIndex == 2 }
                compose.onNodeWithTag("assistant-queue-3").assertDoesNotExist()
                assertFalse(model.hasKey.value)
            }
        }

    @Test
    fun assistantPageButtonsKeepAbsoluteNumbersForLyricsAndRepeatedSongs() =
        LocalLibraryFixture(InstrumentationRegistry.getInstrumentation().targetContext).use { fixture ->
            val lyrics = (0..11).joinToString("\n") { "[00:${it.toString().padStart(2, '0')}]Repeat" }
            withModel(
                ExperienceChatClient { _, _, _ -> error("Local pages called a model") },
                keyAvailable = false,
                fixtureRepository = fixture.repository,
                audioSeconds = 60,
                firstLyrics = lyrics,
            ) { model, songs ->
                compose.setContent { AmiApp(model, {}, {}, {}, {}, {}) }
                compose.waitUntil(10_000) { model.player.state.value.connected }
                compose.runOnIdle {
                    model.play(List(12) { songs[it % songs.size] }, 0)
                    model.player.pause()
                }
                compose.waitUntil(10_000) {
                    val playback = model.player.state.value
                    playback.currentIndex == 0 && !playback.playing && playback.duration >= 20_000 && model.lyrics.value.document
                        ?.lines
                        ?.size == 12
                }
                openAssistant(model, ExperiencePage.LIBRARY)
                send(model, "在歌词里找「Repeat」")
                compose.onNodeWithTag("assistant-lyric-1").awaitReplyDisplayed()
                compose.onNodeWithText("查看新消息").assertDoesNotExist()
                compose.onNodeWithText("歌词下一页").performScrollTo().performClick()
                compose.waitUntil(10_000) { !model.experienceChat.state.value.running }
                compose.onNodeWithText("歌词上一页").assertExists()
                compose
                    .onNodeWithTag("assistant-lyric-11")
                    .performScrollTo()
                    .assertIsDisplayed()
                    .performClick()
                compose.waitUntil(10_000) {
                    model.player.state.value
                        .run { position == 10_000L && !playing }
                }
                // A delayed tool uses the line that was current when the user sent the request.
                val visit = compose.runOnIdle { model.experienceRuntime.context() }
                compose.runOnIdle { model.player.seek(1_000L) }
                compose.waitUntil(10_000) { model.player.state.value.position == 1_000L }
                val delayed =
                    runBlocking {
                        withContext(Dispatchers.Main) { model.experienceRuntime.execute("playback_action", JSONObject().put("action", PREVIOUS_LYRIC_LINE), visit) }
                    }
                assertEquals("line_positioned", delayed.code)
                assertEquals(9_000L, delayed.body.getLong("positionMs"))
                compose.waitUntil(10_000) {
                    model.player.state.value
                        .run { position == 9_000L && !playing }
                }
                send(model, "在歌词里找「Repeat」")
                send(model, "下一页")
                send(model, "跳到第十二处")
                compose.waitUntil(10_000) {
                    model.player.state.value
                        .run { position == 11_000L && !playing }
                }
                // A page of unavailable IDs must still let the user reach later, readable songs.
                val missing = List(10) { songs[0].copy(id = "missing-$it") }
                compose.runOnIdle {
                    model.play(missing + listOf(songs[1], songs[1]), 10)
                    model.player.pause()
                }
                compose.waitUntil(10_000) { model.player.state.value.currentIndex == 10 && !model.player.state.value.playing }
                send(model, "查看播放队列")
                val unavailablePage =
                    model.experienceChat.state.value.messages
                        .last()
                assertEquals("queue_page_unavailable", unavailablePage.code)
                compose.onNodeWithText("这一页的歌曲暂不可用").awaitReplyDisplayed()
                compose.onNodeWithText("队列下一页").performScrollTo().performClick()
                compose.waitUntil(10_000) { !model.experienceChat.state.value.running }
                compose.onNodeWithText("队列上一页").assertExists()
                compose
                    .onNodeWithTag("assistant-queue-12")
                    .performScrollTo()
                    .assertIsDisplayed()
                    .performClick()
                compose.waitUntil(10_000) { model.player.state.value.currentIndex == 11 }
                send(model, "查看播放队列")
                send(model, "下一页")
                send(model, "播放第十一首")
                compose.waitUntil(10_000) { model.player.state.value.currentIndex == 10 }
                assertFalse(model.hasKey.value)
            }
        }

    @Test
    fun undoFromTheQueueAndAssistantPreservesThePausedOccurrence() =
        LocalLibraryFixture(InstrumentationRegistry.getInstrumentation().targetContext).use { fixture ->
            withModel(ExperienceChatClient { _, _, _ -> error("Undo called a model") }, keyAvailable = false, fixtureRepository = fixture.repository, audioSeconds = 60) { model, songs ->
                val queue = listOf(songs[0], songs[1], songs[0], songs[2])
                val original = queue.map(Song::id)
                compose.setContent { AmiApp(model, {}, {}, {}, {}, {}) }
                compose.waitUntil(10_000) { model.player.state.value.connected }
                compose.runOnIdle {
                    model.play(queue, 1)
                    model.player.mode(PlayMode.Loop)
                    model.player.pause()
                }

                fun awaitQueue(
                    ids: List<String>,
                    index: Int,
                ) {
                    compose.waitUntil(10_000) {
                        model.player.state.value
                            .run { this.queue == ids && currentIndex == index && id == songs[1].id && !playing }
                    }
                }
                awaitQueue(original, 1)
                compose.onNodeWithTag("mini-player").performClick()
                compose.onNodeWithContentDescription("播放队列").performClick()
                compose.onNodeWithTag("queue-track-0").performTouchInput { longClick() }
                compose.onNodeWithText("从队列移除").performClick()
                awaitQueue(original.drop(1), 0)
                compose.onNodeWithText("撤销").assertIsDisplayed().performClick()
                awaitQueue(original, 1)
                compose.onNodeWithTag("queue-track-3").performTouchInput { longClick() }
                compose.onNodeWithText("下一首播放").performClick()
                awaitQueue(listOf(original[0], original[1], original[3], original[2]), 1)
                compose.onNodeWithContentDescription("关闭播放队列").performClick()
                openAssistant(model, ExperiencePage.PLAYER)
                send(model, "撤销上次队列操作")
                awaitQueue(original, 1)
                send(model, "撤销上次队列操作")
                compose.onNodeWithText("当前没有可撤销的队列操作").assertIsDisplayed()
                awaitQueue(original, 1)
                send(model, "移除队列第2首")
                compose.onNodeWithText("这首歌正在播放").assertIsDisplayed()
                awaitQueue(original, 1)
                send(model, "从队列移除第一首")
                awaitQueue(original.drop(1), 0)
                send(model, "撤销上次队列操作")
                awaitQueue(original, 1)
            }
        }

    @Test
    fun assistantPlaybackCommandsAndFavoritesReachNativeState() =
        // Opening the assistant and its keyboard can outlast the six-second track on a cold emulator.
        withModel(PlaybackModel(), audioSeconds = 60) { model, songs ->
            compose.setContent { AmiApp(model, {}, {}, {}, {}, {}) }
            compose.waitUntil(10_000) { model.player.state.value.connected }
            compose.runOnIdle {
                model.play(listOf(songs[0], songs[1], songs[0], songs[2]), 0)
            }
            compose.waitUntil(10_000) { model.player.state.value.id == songs.first().id && model.player.state.value.playing }
            openAssistant(model, ExperiencePage.LIBRARY)

            send(model, "暂停一下")
            compose.waitUntil(10_000) { !model.player.state.value.playing }
            assertEquals(0, model.player.state.value.currentIndex)

            send(model, "下一首")
            compose.waitUntil(10_000) { model.player.state.value.id == songs[1].id }

            send(model, "给现在这首本地歌加红心")
            assertTrue(
                model.repository.library.value.songsById
                    .getValue(songs[1].id)
                    .favorite,
            )
            assertFalse(
                model.repository.library.value.songsById
                    .getValue(songs[0].id)
                    .favorite,
            )

            send(model, "把队列第三首挪到第二位")
            val expected = listOf(songs[0].id, songs[0].id, songs[1].id, songs[2].id)
            compose.waitUntil(10_000) { model.player.state.value.queue == expected }
            assertEquals(songs[1].id, model.player.state.value.id)

            runBlocking(Dispatchers.IO) { model.library.agentActions.execute("player.jump", JSONObject().put("index", 1)) }
            compose.waitUntil(10_000) { model.player.state.value.currentIndex == 1 && model.player.state.value.playing }
            val legacy = runBlocking(Dispatchers.IO) { model.library.agentActions.execute("queue.get", JSONObject()) }.data!!
            assertEquals(1, legacy.getInt("currentIndex"))
            val queueIds = legacy.getJSONArray("songIds")
            assertEquals(expected, List(queueIds.length()) { queueIds.getString(it) })
            runBlocking(Dispatchers.IO) { model.library.agentActions.execute("player.pause", JSONObject()) }
            compose.waitUntil(10_000) { !model.player.state.value.playing }

            val status =
                runBlocking {
                    withContext(Dispatchers.Main) { model.experienceRuntime.execute("native_8_playback_playback_status", JSONObject(), model.experienceRuntime.context()) }
                }
            compose.runOnIdle { model.player.remove(songs[2].id) }
            compose.waitUntil(10_000) { model.player.state.value.queue == expected.dropLast(1) }
            val stale =
                runBlocking {
                    withContext(Dispatchers.Main) {
                        val remove = JSONObject().put("action", "remove").put("queueBatchId", status.body.getString("queueBatchId")).put("number", 1)
                        model.experienceRuntime.execute("native_8_playback_queue_control", remove, model.experienceRuntime.context())
                    }
                }
            assertEquals("stale_reference", stale.code)
            assertEquals(expected.dropLast(1), model.player.state.value.queue)

            send(model, "在本地找 Agent fixture 2")
            send(model, "把刚才找到的第一首加入队列")
            compose.waitUntil(10_000) { model.player.state.value.queue == expected }
        }

    @Test
    fun draggingTheHandleMovesBothSurfacesAndCanSettleBackOrFlingClosed() =
        withAssistantEvidence("panel-handle") { model, evidence ->
            val panel = compose.onNodeWithTag("experience-panel")
            val handle = compose.onNodeWithTag("experience-panel-handle")
            val toolbar = compose.onNodeWithTag("experience-manage")
            val initial = panel.fetchSemanticsNode().boundsInRoot
            val actionsTop = toolbar.fetchSemanticsNode().boundsInRoot.top
            val visit = compose.runOnIdle { model.experienceRuntime.context().assistantVisit }
            handle.performTouchInput {
                down(center)
                repeat(3) { moveBy(Offset(0f, initial.height * .035f), delayMillis = 80) }
            }
            val shift = panel.fetchSemanticsNode().boundsInRoot.top - initial.top
            assertTrue("The panel should follow while the pointer is still down", shift > 1f)
            assertEquals(shift, toolbar.fetchSemanticsNode().boundsInRoot.top - actionsTop, 1f)
            evidence?.screen("short-drag-held")
            handle.performTouchInput {
                advanceEventTime(250)
                up()
            }
            assertEquals(initial.top, panel.fetchSemanticsNode().boundsInRoot.top, 1f)
            evidence?.screen("short-drag-restored")

            handle.performTouchInput { swipe(center, center + Offset(64.dp.toPx(), 0f), durationMillis = 200) }
            assertEquals(initial.top, panel.fetchSemanticsNode().boundsInRoot.top, 1f)
            handle.performTouchInput {
                down(center)
                repeat(4) { moveBy(Offset(0f, initial.height * .14f), delayMillis = 60) }
                cancel()
            }
            assertEquals(initial.top, panel.fetchSemanticsNode().boundsInRoot.top, 1f)
            assertTrue(model.experienceRuntime.hasAssistantVisit(visit))
            handle.performTouchInput { swipe(center, center + Offset(0f, 96.dp.toPx()), durationMillis = 72) }
            panel.assertDoesNotExist()
            val launcher = compose.onNodeWithTag("experience-open").assertIsDisplayed()
            compose.waitUntil(5_000) { isFocused().matches(launcher.fetchSemanticsNode()) }
            launcher.assertIsFocused()
            evidence?.screen("fling-dismissed")
            compose.runOnIdle {
                assertFalse(model.experienceRuntime.hasAssistantVisit(visit))
                assertEquals(visit + 1, model.experienceRuntime.context().assistantVisit)
                assertEquals(
                    ExperiencePage.LIBRARY.id,
                    model.experienceRuntime
                        .context()
                        .info
                        .getString("page"),
                )
            }
        }

    @Test
    fun removingTheAssistantTitleKeepsTheGripHistoryAndUnsentDraftReachable() =
        withModel(ExperienceChatClient { _, _, _ -> error("Unexpected chat request") }) { model, _ ->
            compose.setContent { AmiApp(model, {}, {}, {}, {}, {}) }
            openAssistant(model, ExperiencePage.LIBRARY)
            val title = compose.onNode(hasText("AMI 助手") and hasAnyAncestor(hasTestTag("experience-panel")))
            title.assertIsDisplayed()
            compose.onNodeWithTag("experience-manage").performClick()
            compose.onNodeWithTag("experience-edit-layout").performClick()
            compose.onNodeWithTag("experience-editor-assistant").performScrollTo().performClick()
            val editTitle = "edit-node-assistantTitle"
            compose.onNodeWithTag("experience-editor-list").performScrollToNode(hasTestTag(editTitle))
            compose.onNodeWithTag(editTitle).performClick()
            compose.onNodeWithText("移除组件").performScrollTo().performClick()
            compose.waitUntil(5_000) {
                model.experiences.state.value.layout.pages[ExperiencePage.ASSISTANT]
                    ?.isEmpty() == true
            }
            compose.onNodeWithText("查看页面").performScrollTo().performClick()
            val projection = model.experienceRuntime.editorPage(ExperiencePage.ASSISTANT, model.experiences.state.value)
            assertTrue(projection.editableInstances.isEmpty())
            val fixed = projection.describe().getJSONArray("fixedControls")
            assertTrue((0 until fixed.length()).any { fixed.getString(it) == "assistant_handle" })
            title.assertDoesNotExist()
            val grip = compose.onNodeWithTag("experience-panel-handle")
            grip.assertIsDisplayed().assert(SemanticsMatcher.keyIsDefined(SemanticsActions.Dismiss))
            compose.onNodeWithTag("experience-history").assertIsDisplayed()
            val input = compose.onNodeWithTag("experience-input")
            val draft = "标题已收起，继续这段草稿"
            input.performTextReplacement(draft)
            closeSoftKeyboard()
            val panel = compose.onNodeWithTag("experience-panel")
            val distance = panel.fetchSemanticsNode().boundsInRoot.height * .65f
            grip.performTouchInput { swipe(center, center + Offset(0f, distance), durationMillis = 500) }
            panel.assertDoesNotExist()
            openAssistant(model, ExperiencePage.LIBRARY)
            title.assertDoesNotExist()
            grip.assertIsDisplayed()
            input.assertIsDisplayed().assertTextContains(draft)
            compose.onNodeWithTag("experience-undo").performClick()
            title.assertIsDisplayed()
            input.assertTextContains(draft)
        }

    @Test
    fun aReverseDragCanCatchTheClosingPanelWithoutEndingItsVisit() =
        withAssistantEvidence("panel-reverse") { model, evidence ->
            val handle = compose.onNodeWithTag("experience-panel-handle")
            val panel = compose.onNodeWithTag("experience-panel")
            val initial = panel.fetchSemanticsNode().boundsInRoot
            val visit = compose.runOnIdle { model.experienceRuntime.context().assistantVisit }
            compose.mainClock.autoAdvance = false
            try {
                handle.performTouchInput { swipe(center, center + Offset(0f, initial.height * .60f), durationMillis = 500) }
                compose.mainClock.advanceTimeBy(32)
                val displaced = panel.fetchSemanticsNode().boundsInRoot.top - initial.top
                assertTrue(displaced > initial.height * .3f)
                evidence?.screen("closing-before-reverse")
                handle.performTouchInput {
                    down(center)
                    repeat(4) { moveBy(Offset(0f, -displaced / 4), delayMillis = 40) }
                    advanceEventTime(200)
                    up()
                }
            } finally {
                compose.mainClock.autoAdvance = true
            }
            assertEquals(initial.top, panel.fetchSemanticsNode().boundsInRoot.top, 1f)
            assertTrue(model.experienceRuntime.hasAssistantVisit(visit))
            evidence?.screen("restored-after-reverse")
        }

    @Test
    fun readingOlderMessagesThenDraggingClosedRestoresTheirOffsetAndTheUnsentDraft() {
        val pendingReply = CompletableDeferred<Unit>()
        val lastPrompt = "继续整理合成曲目"
        val client =
            ExperienceChatClient { _, messages, _ ->
                if (messages.last().optString("content") == lastPrompt) pendingReply.await()
                ExperienceChatReply("合成曲目说明")
            }
        withAssistantEvidence("panel-reading", client) { model, evidence ->
            repeat(7) { send(model, "第 ${it + 1} 首合成曲目") }
            val input = compose.onNodeWithTag("experience-input")
            input.performTextReplacement(lastPrompt)
            compose.onNodeWithContentDescription("发送").performClick()
            compose.waitUntil(5_000) { model.experienceChat.state.value.running }
            val draft = "再给我找一首"
            input.performTextReplacement(draft)
            if (imeVisible()) pressSystemBack()
            val history = compose.onNodeWithTag("experience-history")
            val messages = model.experienceChat.state.value.messages
            val index = messages.indexOfFirst { it.text == "第 3 首合成曲目" }
            val message = compose.onNodeWithTag("experience-message-${messages[index].id}")
            history.performScrollToKey(messages[index].id)

            fun offset() = (message.getUnclippedBoundsInRoot().top - history.getUnclippedBoundsInRoot().top).value

            val initial = offset()
            history.performTouchInput { swipeDown(startY = height * .4f, endY = height * .5f, durationMillis = 600) }
            val scrolled = offset()
            assertTrue("Scrolling the history should move the old message inside the stationary panel", scrolled > initial + 1f)
            evidence?.screen("anchor-before-dismiss")
            val height =
                compose
                    .onNodeWithTag("experience-panel")
                    .fetchSemanticsNode()
                    .boundsInRoot.height
            compose.onNodeWithTag("experience-panel-handle").performTouchInput { swipe(center, center + Offset(0f, height * .66f), durationMillis = 600) }
            compose.onNodeWithTag("experience-panel").assertDoesNotExist()
            assertTrue(model.experienceChat.state.value.running)
            pendingReply.complete(Unit)
            compose.waitUntil(5_000) { !model.experienceChat.state.value.running }
            openAssistant(model, ExperiencePage.LIBRARY)
            message.assertIsDisplayed()
            assertEquals(scrolled, offset(), 1f)
            input.assertTextContains(draft)
            val settled = model.experienceChat.state.value.messages
            assertEquals(messages, settled.take(messages.size))
            assertEquals("合成曲目说明", settled.last().text)
            compose.onNodeWithText("查看新消息").assertIsDisplayed()
            evidence?.screen("reopened-with-anchor-and-draft")
        }
    }

    @Test
    fun systemBackHidesTheImeBeforeThePanelAndSemanticDismissPreservesTheDraft() =
        withAssistantEvidence("panel-ime") { model, evidence ->
            val input = compose.onNodeWithTag("experience-input")
            val draft = "写到这里"
            input.performClick().performTextInput(draft)
            compose.waitUntil(5_000) { imeVisible() }
            val visit = compose.runOnIdle { model.experienceRuntime.context().assistantVisit }
            pressSystemBack()
            compose.waitUntil(5_000) { !imeVisible() }
            input.assertIsDisplayed().assertIsFocused().assertTextContains(draft)
            assertTrue(model.experienceRuntime.hasAssistantVisit(visit))
            evidence?.screen("back-hid-ime")
            input.performClick()
            compose.waitUntil(5_000) { imeVisible() }
            input.performSemanticsAction(SemanticsActions.SetSelection) { select -> assertTrue(select(2, 2, false)) }
            evidence?.screen("ime-open-with-selection")
            compose.onNodeWithTag("experience-panel-handle").performSemanticsAction(SemanticsActions.Dismiss)
            compose.onNodeWithTag("experience-panel").assertDoesNotExist()
            compose.waitUntil(5_000) { !imeVisible() }
            openAssistant(model, ExperiencePage.LIBRARY)
            input.assertTextContains(draft).assert(SemanticsMatcher.expectValue(SemanticsProperties.TextSelectionRange, TextRange(2)))
            evidence?.screen("reopened-with-selection")
            pressSystemBack(dialog = true)
            compose.waitUntil(5_000) { compose.onAllNodesWithTag("experience-panel").fetchSemanticsNodes().isEmpty() }
            compose.onNodeWithTag("experience-panel").assertDoesNotExist()
        }

    private fun tapSendAboveTheKeyboard() {
        compose.waitUntil(5_000) { imeVisible() }
        // Insets are animated by the native window after Compose has already finished its frame.
        InstrumentationRegistry.getInstrumentation().uiAutomation.waitForIdle(400, 5_000)
        val send = compose.onNodeWithContentDescription("发送").assertIsDisplayed().assertIsEnabled()
        val hit = send.fetchSemanticsNode().boundsInWindow
        val keyboardTop =
            compose.runOnIdle {
                val dialog = WindowInspector.getGlobalWindowViews().first { it.hasWindowFocus() && it.rootWindowInsets?.isVisible(WindowInsets.Type.ime()) == true }
                dialog.height - dialog.rootWindowInsets.getInsets(WindowInsets.Type.ime()).bottom
            }
        assertTrue("Send hitbox ${hit.top}..${hit.bottom} must stay above IME at $keyboardTop", hit.height > 0 && hit.bottom <= keyboardTop + 1)
        send.performTouchInput { click() }
    }

    private fun backWindowReady(dialog: Boolean): Boolean =
        compose.runOnIdle {
            val activity = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).singleOrNull() ?: return@runOnIdle false
            WindowInspector.getGlobalWindowViews().any { view ->
                (view !== activity.window.decorView) == dialog && view.hasWindowFocus() && view.rootWindowInsets?.isVisible(WindowInsets.Type.ime()) == false
            }
        }

    private fun imeVisible(): Boolean =
        compose.runOnIdle {
            WindowInspector.getGlobalWindowViews().any { view ->
                view.hasWindowFocus() && view.rootWindowInsets?.isVisible(WindowInsets.Type.ime()) == true
            }
        }

    @Test
    fun confirmationOwnsDragsAndRetiringItsVisitDiscardsTheWriteExactlyOnce() {
        val writes = AtomicInteger()
        val key =
            HarnessKey<Unit, Unit>(
                "write",
                HarnessEffect.Write,
                HarnessModelTool("write", "确认合成写入", JSONObject().put("type", "object")),
                HarnessModelBinding({ Unit }, { JSONObject() }),
                requiresConfirmation = true,
            )
        val operation =
            HarnessOperation(
                key,
                write = HarnessWritePolicy({ origin, _ -> HarnessObject("fixture", "item", "one", origin.account) }, { "one" }, { _, _ -> HarnessReconciliation.NotApplied }),
            ) { _, _ ->
                writes.incrementAndGet()
                HarnessResult.Complete(Unit)
            }
        val client = ExperienceChatClient { _, _, _ -> ExperienceChatReply(toolCalls = listOf(ExperienceChatCall("request", "native_7_fixture_write", "{}"))) }
        withModel(client, providers = listOf(HarnessProvider("fixture", "测试", listOf(operation)))) { model, _ ->
            compose.setContent { AmiApp(model, {}, {}, {}, {}, {}) }
            openAssistant(model, ExperiencePage.LIBRARY)
            val origin = compose.runOnIdle { model.experienceRuntime.context() }
            sendWithoutKeyboard(model, "请求一次合成写入")
            val prompt = compose.onNodeWithText("确认合成写入")
            prompt.assertIsDisplayed().performTouchInput { swipe(center, center + Offset(0f, 100.dp.toPx()), durationMillis = 180) }
            prompt.assertIsDisplayed()
            assertTrue(model.experienceRuntime.acceptsConfirmations(origin))
            compose.runOnIdle { model.setAssistantEnabled(false) }
            compose.onNodeWithTag("experience-panel").assertDoesNotExist()
            prompt.assertDoesNotExist()
            compose.waitUntil(5_000) {
                model.experienceChat.state.value.messages
                    .any { it.code == HarnessFailure.CANCELLED }
            }
            assertFalse(model.experienceRuntime.acceptsConfirmations(origin))
            compose.runOnIdle { model.setAssistantEnabled(true) }
            openAssistant(model, ExperiencePage.LIBRARY)
            prompt.assertDoesNotExist()
            compose.runOnIdle { model.experienceChat.finishConfirmation(true) }
            assertEquals(
                1,
                model.experienceChat.state.value.messages
                    .count { it.code == HarnessFailure.CANCELLED },
            )
            assertEquals(0, writes.get())

            compose.onNodeWithTag("experience-manage").performClick()
            compose.runOnIdle { model.experienceChat.send("再请求一次合成写入") }
            compose.waitUntil(5_000) { model.experienceChat.state.value.confirmationLabel != null }
            prompt.assertIsDisplayed()
            // The assistant and its confirmation are both dialogs. Visibility alone does not
            // mean Android has routed the global back action to the second window yet.
            val window = (prompt.fetchSemanticsNode().root as ViewRootForTest).view
            compose.waitUntil(5_000) {
                compose.runOnIdle { window.hasWindowFocus() && window.rootWindowInsets?.isVisible(WindowInsets.Type.ime()) == false }
            }
            pressSystemBack()
            compose.waitUntil(5_000) {
                model.experienceChat.state.value.messages
                    .count { it.code == HarnessFailure.CANCELLED } == 2
            }
            prompt.assertDoesNotExist()
            compose.onNodeWithTag("experience-edit-layout").assertIsDisplayed()
            assertEquals(0, writes.get())
        }
    }

    @Test
    fun centeredPanelGripSupportsTapAndLeavesManagementBackReachable() =
        withModel(ExperienceChatClient { _, _, _ -> error("Empty assistant called the model") }, keyAvailable = false) { model, _ ->
            compose.setContent { AmiApp(model, {}, {}, {}, {}, {}) }
            openAssistant(model, ExperiencePage.LIBRARY)
            val panel = compose.onNodeWithTag("experience-panel").getUnclippedBoundsInRoot()
            val manage = compose.onNodeWithTag("experience-manage").getUnclippedBoundsInRoot()
            val grip = compose.onNodeWithTag("experience-panel-handle")
            val hit = grip.getUnclippedBoundsInRoot()
            assertEquals((panel.left + panel.right).value / 2, (hit.left + hit.right).value / 2, .5f)
            assertEquals(panel.top.value, hit.top.value, .5f)
            assertTrue(hit.right - hit.left >= 48.dp && hit.bottom - hit.top >= 48.dp && hit.right <= manage.left)
            compose.onNodeWithTag("experience-close").assertDoesNotExist()
            grip.performTouchInput { click() }
            compose.onNodeWithTag("experience-panel").assertDoesNotExist()
            openAssistant(model, ExperiencePage.LIBRARY)
            compose.onNodeWithTag("experience-page").assertDoesNotExist()
            compose.onNodeWithText("想怎么听歌？").assertDoesNotExist()
            compose.onNodeWithText("发送时，DeepSeek 会收到", substring = true).assertDoesNotExist()

            compose.onNodeWithTag("experience-manage").performClick()
            compose.onNodeWithTag("experience-panel-back").performClick()
            compose.onNodeWithTag("experience-manage").assertIsDisplayed().performClick()
            compose.onNodeWithTag("experience-edit-layout").performClick()
            compose.onNodeWithTag("experience-panel-handle").assertIsDisplayed().assertHasClickAction()
            val editor = compose.onNodeWithTag("experience-editor-list")
            compose.waitUntil(5_000) { editor.isDisplayed() }
            pressSystemBack()
            val editLayout = compose.onNodeWithTag("experience-edit-layout")
            compose.waitUntil(5_000) { editLayout.isDisplayed() }
            editor.assertDoesNotExist()
            compose.closeAssistant()
            compose.onNodeWithTag("experience-panel").assertDoesNotExist()
            compose.onNodeWithTag("experience-open").assertIsDisplayed()
        }

    @Test
    fun hidingLocalWhileBrowsingACustomShelfAlbumKeepsTheAssistantAvailable() =
        withModel(ExperienceChatClient { _, _, _ -> error("Offline editing called the model") }, keyAvailable = false) { model, songs ->
            val revision = model.experiences.state.value.revision
            val addShelf = JSONArray("""[{"op":"add","id":"shelf","type":"album_shelf","properties":{"source":"local"}}]""")
            assertTrue(runBlocking { model.experiences.edit(ExperiencePage.LIBRARY, emptyList(), revision, addShelf, preview = false).ok })
            compose.setContent { AmiApp(model, {}, {}, {}, {}, {}) }
            val album =
                model.repository.library.value.albums
                    .first { it.songs.any { song -> song.id == songs.first().id } }
            compose.onNodeWithTag("experience-component:shelf:album:${album.key}").performClick()
            openEditor(model, ExperiencePage.ALBUM)
            changeLayout(model, "experience-source-local")
            compose.closeAssistant()
            compose.onNodeWithTag("local-album-tracks").assertDoesNotExist()
            compose.onNodeWithTag("experience-component:shelf:album:${album.key}").assertDoesNotExist()
            compose.onAllNodesWithTag("experience-open").assertCountEquals(1)
            openAssistant(model, ExperiencePage.LIBRARY)
            compose.closeAssistant()
        }

    @Test
    fun layoutEditorSourceLabelAndSwitchShareOneToggle() =
        withModel(ExperienceChatClient { _, _, _ -> error("Offline editing called the model") }, keyAvailable = false) { model, _ ->
            val applying = mutableStateOf(false)
            compose.setContent {
                AmiTheme("light") {
                    ExperienceLayoutEditor(
                        model.experiences.state
                            .collectAsState()
                            .value,
                        model.experienceRuntime,
                        null,
                        applying.value,
                        null,
                        null,
                        false,
                        {},
                    )
                }
            }
            val tag = hasTestTag("experience-source-local")
            val row = compose.onNode(tag)
            val switchRole = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch)
            compose.onAllNodes(switchRole and (tag or hasAnyAncestor(tag)), useUnmergedTree = true).assertCountEquals(1)
            row.assert(switchRole).assertTextEquals(model.experienceRuntime.sourceNames.getValue("local")).assertIsOn()
            val height = row.fetchSemanticsNode().size.height
            val minimumHeight = with(compose.density) { 48.dp.roundToPx() }
            assertTrue("Source switch height was ${height}px, expected at least ${minimumHeight}px", height >= minimumHeight)
            val initialRevision = model.experiences.state.value.revision
            row.performTouchInput { click(Offset(12.dp.toPx(), centerY)) }
            compose.waitUntil(10_000) { model.experiences.state.value.revision > initialRevision && !model.experienceRuntime.management.value.running }
            row.assertIsOff()
            row.performTouchInput { click(Offset(width - 20.dp.toPx(), centerY)) }
            compose.waitUntil(10_000) { model.experiences.state.value.revision > initialRevision + 1 && !model.experienceRuntime.management.value.running }
            row.assertIsOn()
            compose.runOnIdle { applying.value = true }
            row.assertIsNotEnabled().performTouchInput { click(center) }
            compose.runOnIdle { assertEquals(initialRevision + 2, model.experiences.state.value.revision) }
        }

    @Test
    fun offlineLayoutEditorHidesSourcesAndRecoversAnEmptyExperience() =
        withModel(ExperienceChatClient { _, _, _ -> error("Offline editing called the model") }, keyAvailable = false) { model, songs ->
            compose.setContent { AmiApp(model, {}, {}, {}, {}, {}) }
            val album =
                model.repository.library.value.albums
                    .first { it.songs.any { song -> song.id == songs.first().id } }
            compose.onNodeWithTag("local-album:${album.key}").assertIsDisplayed()
            compose.runOnIdle {
                model.player.mode(PlayMode.One)
                model.play(songs, 0)
            }
            compose.waitUntil(10_000) { model.player.state.value.id == songs.first().id && model.player.state.value.playing }
            openEditor(model, ExperiencePage.LIBRARY)

            changeLayout(model, "experience-source-local")
            assertFalse(
                model.experiences.state.value.layout
                    .showsSource("local"),
            )
            assertTrue(
                model.experiences.state.value.layout
                    .showsSource("netease"),
            )
            compose.closeAssistant()
            compose.onNodeWithTag("local-album:${album.key}").assertDoesNotExist()
            compose.onNodeWithTag("mini-player").assertDoesNotExist()
            assertEquals(songs.first().id, model.player.state.value.id)
            assertTrue(model.player.state.value.playing)

            openEditor(model, ExperiencePage.LIBRARY)
            changeLayout(model, "experience-source-netease")
            changeLayout(model, "experience-source-local")
            assertFalse(
                model.experiences.state.value.layout
                    .showsSource("netease"),
            )
            assertTrue(
                model.experiences.state.value.layout
                    .showsSource("local"),
            )
            changeLayout(model, "experience-assistant-position-bottom_start")
            compose.closeAssistant()
            val bottomAnchor = assistantBounds()
            compose.onNodeWithTag("local-album:${album.key}").assertIsDisplayed()
            compose.onNodeWithTag("mini-player").performClick()
            assertEquals(bottomAnchor, assistantBounds())
            compose.onNodeWithContentDescription("收起播放页").performClick()
            compose.onNodeWithContentDescription("设置").performClick()
            assertEquals(bottomAnchor, assistantBounds())
            openEditor(model, ExperiencePage.SETTINGS)

            changeLayout(model, "experience-assistant-position-toolbar")
            val beforeClear = model.experiences.state.value.revision
            compose.onNodeWithTag("experience-editor-list").performScrollToNode(hasTestTag("experience-editor-clear"))
            compose.onNodeWithTag("experience-editor-clear").performClick()
            compose.onNodeWithTag("experience-editor-confirm-clear").performClick()
            compose.waitUntil(10_000) { model.experiences.state.value.revision > beforeClear }
            assertEquals(
                listOf("ami_assistant"),
                model.experiences.state.value.layout.shell
                    .map { it.type },
            )
            compose.closeAssistant()
            compose.onAllNodesWithTag("experience-open").assertCountEquals(1)
            compose.onNodeWithContentDescription("曲库").assertDoesNotExist()
            compose.onNodeWithContentDescription("设置").assertDoesNotExist()
            assertTrue(model.player.state.value.playing)

            compose.runOnIdle { model.setAssistantEnabled(false) }
            compose.onNodeWithTag("experience-open").assertDoesNotExist()
            compose.onNodeWithContentDescription("设置").performClick()
            compose.onNodeWithText("AMI 助手").performScrollTo().performClick()
            compose.onNodeWithTag("settings-assistant-toggle").assertIsOff().performClick()

            openAssistant(model, ExperiencePage.SETTINGS)
            compose.onNodeWithTag("experience-manage").performClick()
            compose.onNodeWithTag("experience-manage-save").performClick()
            compose.onNodeWithTag("experience-save-name").performTextReplacement("仅对话")
            compose.onNodeWithTag("experience-save-confirm").performClick()
            compose.waitUntil(10_000) {
                model.experiences.state.value.saved
                    .any { it.name == "仅对话" }
            }
            val saved =
                model.experiences.state.value.saved
                    .single()
            assertEquals(listOf("ami_assistant"), saved.layout.shell.map { it.type })
            assertFalse(saved.layout.showsSource("netease"))
            compose.waitUntil(10_000) {
                !model.experienceRuntime.management.value.running && compose.onAllNodesWithTag("experience-save-confirm").fetchSemanticsNodes().isEmpty()
            }

            compose.onNodeWithTag("experience-edit-layout").performClick()
            compose.onNodeWithTag("experience-editor-navigation").performClick()
            changeLayout(model, "experience-control-bottom_navigation")
            changeLayout(model, "experience-control-navigation_library")
            compose.closeAssistant()
            compose.onNodeWithContentDescription("曲库").assertIsDisplayed()
            openAssistant(model, ExperiencePage.LIBRARY)
            compose.onNodeWithTag("experience-manage").performClick()
            compose.onNodeWithTag("experience-default-choice").performClick()
            compose.waitUntil(10_000) { model.experiences.state.value.activeId == null }
            compose.closeAssistant()
            compose.onNodeWithContentDescription("曲库").assertIsDisplayed()
            compose.onNodeWithContentDescription("设置").assertIsDisplayed()
        }

    @Test
    fun closingAssistantRestoresTheSelectedInstanceAndFallsBackAfterRemoval() =
        withModel(ExperienceChatClient { _, _, _ -> error("Offline selection called the model") }, keyAvailable = false) { model, _ ->
            val page = ExperiencePage.LIBRARY
            val add = JSONArray()
            for (id in listOf("first", "second")) {
                add.put(
                    JSONObject()
                        .put("op", "add")
                        .put("id", id)
                        .put("type", "action_button")
                        .put("properties", JSONObject().put("label", "听一首")),
                )
            }
            val revision = model.experiences.state.value.revision
            assertTrue(runBlocking { model.experiences.edit(page, emptyList(), revision, add, preview = false).ok })
            compose.setContent { AmiApp(model, {}, {}, {}, {}, {}) }
            val selected = compose.onNodeWithTag("experience-component:second")
            selected.performSemanticsAction(SemanticsActions.OnLongClick) { assertTrue(it()) }
            compose.closeAssistant()
            compose.waitUntil(5_000) { isFocused().matches(selected.fetchSemanticsNode()) }
            selected.assertIsFocused()
            compose.onNodeWithTag("experience-component:first").assertIsNotFocused()

            selected.performTouchInput { longClick() }
            compose.onNodeWithTag("experience-panel").assertIsDisplayed()
            val state = model.experiences.state.value
            val remove = JSONArray().put(JSONObject().put("op", "remove").put("id", "second"))
            assertTrue(runBlocking { model.experiences.edit(page, state.layout.pages.getValue(page), state.revision, remove, preview = false).ok })
            compose.closeAssistant()
            selected.assertDoesNotExist()
            val entry = compose.onNodeWithTag("experience-open")
            compose.waitUntil(5_000) { isFocused().matches(entry.fetchSemanticsNode()) }
            entry.assertIsFocused()
        }

    @Test
    fun sameConversationFromFourDestinationsDiscoversAndMovesNativeComponent() =
        withModel(ScriptedModel(), audioSeconds = 60) { model, songs ->
            compose.setContent { AmiApp(model, {}, {}, {}, {}, {}) }
            val libraryAnchor = assistantBounds()
            openAssistant(model, ExperiencePage.LIBRARY)
            send(model, "看看这个曲库")
            compose.closeAssistant()

            val album =
                model.repository.library.value.albums
                    .first { it.songs.any { song -> song.id == songs.first().id } }
            compose.onNodeWithTag("local-album:${album.key}").performClick()
            assertEquals(libraryAnchor, assistantBounds())
            openAssistant(model, ExperiencePage.ALBUM)
            compose.onNodeWithText("看看这个曲库").assertIsDisplayed()
            compose.closeAssistant()

            compose.onNodeWithText(songs.first().title).performClick()
            compose.waitUntil(10_000) { model.player.state.value.id == songs.first().id }
            compose.runOnIdle { model.player.mode(PlayMode.One) }
            compose.onNodeWithTag("mini-player").performClick()
            assertEquals(libraryAnchor, assistantBounds())
            openAssistant(model, ExperiencePage.PLAYER)
            send(model, "给我放个复听的按钮，再把一首歌有多长搁在封面底下")
            send(model, "把刚才那个按钮挪到上面")
            compose.closeAssistant()
            // The list retains its cover anchor when the new button moves above it.
            compose.waitUntil(5_000) { backWindowReady(dialog = false) }
            compose.onNodeWithTag("experience-player-layout").performScrollToKey("again")
            compose.onNodeWithText("再听这句").assertIsDisplayed().performTouchInput { longClick() }
            compose.onNodeWithTag("experience-panel").assertIsDisplayed()
            compose.onNodeWithText("正在调整：再听这句").assertDoesNotExist()
            assertEquals("again", compose.runOnIdle { model.experienceRuntime.context().selectedInstanceId })
            send(model, "把这个挪到时长下面")
            send(model, "把这份布局保存为练歌")
            val playerVisit = compose.runOnIdle { model.experienceRuntime.context() }
            compose.closeAssistant()

            val layout =
                model.experiences.state.value.layout.pages
                    .getValue(ExperiencePage.PLAYER)
            assertEquals(listOf("cover", "duration", "again", "controls"), layout.map { it.id })
            assertEquals(REPLAY_CURRENT_LINE, layout[2].binding)
            assertNull(compose.runOnIdle { model.experienceRuntime.selectedComponent.value })
            assertEquals(
                "练歌",
                model.experiences.state.value.saved
                    .single()
                    .name,
            )
            compose.onNodeWithTag("experience-player-layout").performScrollToKey("again")
            compose.onNodeWithText("再听这句").assertIsDisplayed()
            assertEquals(songs.first().id, model.player.state.value.id)
            assertTrue(model.player.state.value.playing)

            compose.onNodeWithContentDescription("收起播放页").performClick()
            compose.onNodeWithContentDescription("设置").performClick()
            assertEquals(libraryAnchor, assistantBounds())
            openAssistant(model, ExperiencePage.SETTINGS)
            compose.onNodeWithTag("experience-history").performScrollToNode(hasText("把这份布局保存为练歌"))
            compose.onNodeWithText("把这份布局保存为练歌").assertIsDisplayed()
            val stale =
                runBlocking {
                    withContext(Dispatchers.Main) {
                        model.experienceRuntime.execute("edit_layout", JSONObject(), playerVisit)
                    }
                }
            assertEquals("stale_page", stale.code)
            assertEquals(layout, model.experiences.state.value.layout.pages[ExperiencePage.PLAYER])
            compose.closeAssistant()

            compose.onNodeWithContentDescription("我喜欢").performClick()
            assertEquals(libraryAnchor, assistantBounds())
            openAssistant(model, ExperiencePage.FAVORITES)
            compose.closeAssistant()
        }

    @Test
    fun dismissedAssistantCannotEditOrSaveFromItsOldVisitOnTheSamePage() {
        var writes = 0
        withModel(ExperienceChatClient { _, _, _ -> error("unused client") }, beforeExperienceWrite = { writes++ }) { model, _ ->
            compose.setContent { AmiApp(model, {}, {}, {}, {}, {}) }
            openAssistant(model, ExperiencePage.LIBRARY)
            val runtime = model.experienceRuntime
            val old = compose.runOnIdle { runtime.context() }
            val before = model.experiences.state.value
            val player = ExperiencePage.PLAYER.id
            val edit =
                JSONObject()
                    .put("area", player)
                    .put("revision", before.revision)
                    .put("visit", old.pageVisit)
                    .put("preview", true)
                    .put("operations", JSONArray("""[{"op":"player_sample","name":"commute"}]"""))
            val save = JSONObject().put("operation", "save").put("revision", before.revision).put("name", "旧窗口")

            fun execute(
                tool: String,
                args: JSONObject,
                origin: ExperienceChatContext,
            ) = runBlocking { withContext(Dispatchers.Main) { runtime.execute(tool, args, origin) } }

            compose.closeAssistant()
            assertEquals("stale_page", execute("edit_layout", edit, old).code)
            assertEquals("stale_page", execute("manage_experience", save, old).code)
            assertEquals(before, model.experiences.state.value)
            assertEquals(0, writes)

            openAssistant(model, ExperiencePage.LIBRARY)
            val fresh = compose.runOnIdle { runtime.context() }
            assertEquals(old.pageVisit, fresh.pageVisit)
            assertNotEquals(old.assistantVisit, fresh.assistantVisit)
            assertEquals("stale_page", execute("edit_layout", edit, old).code)
            val inspection = execute("inspect_page", JSONObject().put("area", player), fresh)
            assertEquals("page", inspection.code)
            assertEquals(player, inspection.body.getString("page"))
            assertEquals(ExperiencePage.LIBRARY.id, inspection.body.getString("presentedPage"))
            val stale = execute("edit_layout", JSONObject(edit.toString()).put("revision", before.revision + 1), fresh)
            assertEquals("stale_revision", stale.code)
            assertEquals(player, stale.body.getString("area"))
            assertEquals(player, stale.body.getString("page"))
            assertEquals(before, model.experiences.state.value)
            assertEquals("preview_applied", execute("edit_layout", edit, fresh).code)
            assertEquals(0, writes)
        }
    }

    @Test
    fun nativeLibraryHeaderMovesThroughChatAndManualPreviewWithoutChangingTheSourceOrView() {
        val writes = AtomicInteger()
        val network = AtomicInteger()
        var saved: ByteArray? = null
        val store =
            ExperienceStore({ saved }, { bytes ->
                saved = bytes
                writes.incrementAndGet()
            })
        val client =
            ExperienceChatClient { _, messages, _ ->
                val last = messages.last()
                if (last.optString("role") != "tool") {
                    ExperienceChatReply(toolCalls = listOf(ExperienceChatCall("read-header", "inspect_page", "{}")))
                } else {
                    val receipt = JSONObject(last.getString("content"))
                    if (receipt.getString("code") == "preview_applied") {
                        ExperienceChatReply("已把专辑和歌曲放在来源上方。")
                    } else {
                        check(receipt.getString("code") == "page")
                        val page = receipt.getJSONObject("body")
                        val header = page.getJSONObject("libraryHeader")
                        val controls = header.getJSONArray("controls")
                        val view = (0 until controls.length()).map(controls::getJSONObject).single { it.getString("type") == "library_mode" }
                        val source = (0 until controls.length()).map(controls::getJSONObject).single { it.getString("type") == "source_switch" }
                        check(view.getBoolean("visible") && source.getBoolean("visible") && view.getString("anchorId") == source.getString("id"))
                        val move = JSONObject().put("op", "move").put("id", view.getString("id")).put("beforeId", view.getString("anchorId"))
                        val args =
                            JSONObject()
                                .put("area", header.getString("area"))
                                .put("visit", page.getLong("visit"))
                                .put("revision", page.getLong("revision"))
                                .put("preview", true)
                                .put("operations", JSONArray().put(move))
                        ExperienceChatReply(toolCalls = listOf(ExperienceChatCall("move-view", "edit_layout", args.toString())))
                    }
                }
            }
        withHeaderLibrary(network) { repo ->
            withModel(client, store = store, fixtureRepository = repo) { model, songs ->
                val page = ExperiencePage.LIBRARY
                val original = model.experiences.state.value
                compose.setContent { AmiApp(model, {}, {}, {}, {}, {}) }
                val songView = compose.onNodeWithTag("library-mode-songs")
                songView.performClick()
                compose.onNodeWithText(songs[1].title).assertIsDisplayed()
                assertLibraryHeaderOrder(viewFirst = false)
                assertLibraryHeaderTraversal("本地", "专辑")
                openAssistant(model, page)
                val visit = compose.runOnIdle { model.experienceRuntime.context() }
                send(model, "把专辑和歌曲的切换放到本地和网易云的上面，先预览")
                val preview = model.experiences.state.value
                assertTrue(preview.previewing)
                assertEquals(original.revision + 1, preview.revision)
                assertEquals(
                    listOf("library_mode", "source_switch"),
                    preview.layout.shell
                        .map { it.id }
                        .filter { it == "library_mode" || it == "source_switch" },
                )
                compose.closeAssistant()
                assertLibraryHeaderOrder(viewFirst = true)
                assertLibraryHeaderTraversal("专辑", "本地")
                songView.assertIsSelected()
                compose.onNodeWithTag("library-source-local").assertIsSelected()
                assertEquals(0, network.get())
                assertEquals(0, writes.get())

                openAssistant(model, page)
                compose.onNodeWithTag("experience-cancel-preview").performClick()
                compose.waitUntil(10_000) { model.experiences.state.value.layout == original.layout }
                compose.closeAssistant()
                assertLibraryHeaderOrder(viewFirst = false)
                assertEquals(0, writes.get())

                openEditor(model, page)
                compose.onNodeWithTag("experience-editor-library").performClick()
                changeLayout(model, "library-header-move-library_mode")
                val manual = model.experiences.state.value
                assertTrue(manual.previewing)
                assertEquals(preview.layout, manual.layout)
                compose.closeAssistant()
                assertLibraryHeaderOrder(viewFirst = true)
                songView.assertIsSelected()
                compose.onNodeWithTag("library-source-local").assertIsSelected()
                assertEquals(0, network.get())

                compose.onNodeWithContentDescription("搜索本地音乐").performClick()
                val field = compose.onNodeWithTag("library-search")
                field.assertIsFocused().performTextInput(songs[1].title)
                val result = hasText(songs[1].title) and hasAnyAncestor(hasTestTag("unified-search-results"))
                compose.waitUntil(10_000) { compose.onAllNodes(result).fetchSemanticsNodes().isNotEmpty() }
                compose.onNode(result).assertIsDisplayed()
                field.performImeAction()
                compose.onNodeWithContentDescription("收起搜索").performClick()
                compose.onNodeWithTag("library-source-cloud").performClick()
                compose.onNodeWithTag("library-source-cloud").assertIsSelected()
                compose.onNodeWithText("登录网易云").assertIsDisplayed()
                songView.assertDoesNotExist()
                openAssistant(model, page)
                assertNotEquals(visit.pageVisit, compose.runOnIdle { model.experienceRuntime.context().pageVisit })
                val oldMove =
                    JSONObject()
                        .put("area", "shell")
                        .put("visit", visit.pageVisit)
                        .put("revision", manual.revision)
                        .put("preview", true)
                        .put("operations", JSONArray().put(JSONObject().put("op", "move").put("id", "source_switch").put("beforeId", "library_mode")))
                val stale = runBlocking { withContext(Dispatchers.Main) { model.experienceRuntime.execute("edit_layout", oldMove, visit) } }
                assertEquals("stale_page", stale.code)
                assertEquals(manual, model.experiences.state.value)
                compose.closeAssistant()
                compose.onNodeWithTag("library-source-local").performClick()
                songView.assertIsSelected()
                compose.onNodeWithText(songs.first().title).assertIsDisplayed()
                compose.onNodeWithTag("library-mode-albums").performClick()
                compose.onNodeWithTag("local-album-grid").assertIsDisplayed()
                assertEquals(0, writes.get())

                openAssistant(model, page)
                compose.onNodeWithTag("experience-quick-save").performClick()
                compose.onNodeWithTag("experience-save-name").performTextReplacement("我的曲库顶部")
                compose.onNodeWithTag("experience-save-confirm").performClick()
                compose.waitUntil(10_000) { !model.experiences.state.value.hasUnsavedChanges }
                assertEquals(1, writes.get())
                assertEquals(manual.layout, runBlocking { store.load() }?.saved?.single()?.layout)
                compose.onNodeWithTag("experience-manage").performClick()
                compose.onNodeWithTag("experience-undo").performClick()
                compose.waitUntil(10_000) { model.experiences.state.value.layout == original.layout }
                compose.closeAssistant()
                assertLibraryHeaderOrder(viewFirst = false)
            }
        }
    }

    @Test
    fun offlineLibraryHeaderRestoresBothControlsAndOmitsTheSourceWhenOnlyLocalIsEnabled() {
        val network = AtomicInteger()
        val client = ExperienceChatClient { _, _, _ -> error("Offline editor requested a model") }
        withHeaderLibrary(network) { repo ->
            withModel(client, keyAvailable = false, fixtureRepository = repo) { model, songs ->
                val library = ExperiencePage.LIBRARY
                compose.setContent { AmiApp(model, {}, {}, {}, {}, {}) }
                openEditor(model, library)
                compose.onNodeWithTag("experience-editor-library").performClick()
                changeLayout(model, "library-header-move-library_mode")
                compose.closeAssistant()
                assertLibraryHeaderOrder(viewFirst = true)
                openEditor(model, library)
                compose.onNodeWithTag("experience-editor-entry").performClick()
                changeLayout(model, "experience-source-netease")
                compose.closeAssistant()
                compose.onNodeWithTag("library-source-local").assertDoesNotExist()
                compose.onNodeWithTag("library-source-cloud").assertDoesNotExist()
                compose.onNodeWithTag("library-mode-songs").assertHasClickAction().performSemanticsAction(SemanticsActions.OnClick) { assertTrue(it()) }
                compose.onNodeWithText(songs[1].title).assertIsDisplayed()

                openAssistant(model, library)
                val runtime = model.experienceRuntime
                val info = runBlocking { withContext(Dispatchers.Main) { runtime.execute("inspect_page", JSONObject(), runtime.context()) } }
                val controls = info.body.getJSONObject("libraryHeader").getJSONArray("controls")
                val source = (0 until controls.length()).map(controls::getJSONObject).single { it.getString("type") == "source_switch" }
                assertFalse(source.getBoolean("visible"))
                assertEquals("single_source", source.getString("hiddenReason"))
                assertFalse(source.has("anchorId"))
                compose.onNodeWithTag("experience-manage").performClick()
                compose.onNodeWithTag("experience-edit-layout").performClick()
                compose.onNodeWithTag("experience-editor-entry").performClick()
                changeLayout(model, "experience-source-netease")
                compose.closeAssistant()
                assertLibraryHeaderOrder(viewFirst = true)
                compose.onNodeWithTag("library-mode-songs").assertIsSelected()
                repo.db.transaction {
                    repeat(42) { index ->
                        repo.db.upsert(songs[1].copy(id = "header-scroll-$index", title = "Scroll fixture $index"))
                    }
                }
                repo.reload()
                val firstTitle =
                    repo.library.value
                        .search("", onlyFavorites = false, recent = false)
                        .songs
                        .first()
                        .title
                val list = compose.onNodeWithTag("library-song-list")
                list.performScrollToIndex(30)
                list.dragLibraryContentBy(72.dp)
                compose.onNodeWithText(firstTitle).assertDoesNotExist()
                compose.onNodeWithContentDescription("曲库").performTouchInput { doubleClick() }
                compose.onNodeWithText(firstTitle).assertIsDisplayed()
                assertLibraryHeaderOrder(viewFirst = true)
                assertEquals(0, network.get())
            }
        }
    }

    private fun withHeaderLibrary(
        network: AtomicInteger,
        test: (LibraryRepository) -> Unit,
    ) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val transport =
            NeteaseTransport(open = {
                network.incrementAndGet()
                throw IOException("Unexpected request from local library fixture")
            })
        LocalLibraryFixture(context) { base -> LibraryRepository(base) { CloudMusic(it, true, transport) } }.use { fixture ->
            test(fixture.repository)
        }
    }

    private fun assertLibraryHeaderOrder(viewFirst: Boolean) {
        val local = compose.onNodeWithTag("library-source-local").assertIsDisplayed()
        val albums = compose.onNodeWithTag("library-mode-albums").assertIsDisplayed()
        val role = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)
        local.assert(role).assertHasClickAction()
        albums.assert(role).assertHasClickAction()
        val source = local.fetchSemanticsNode().boundsInRoot
        val view = albums.fetchSemanticsNode().boundsInRoot
        if (viewFirst) {
            assertTrue("The view selector should be above the source", view.bottom <= source.top)
        } else {
            assertTrue("The source should be above the view selector", source.bottom <= view.top)
        }
        compose.onNodeWithText("歌单").assertDoesNotExist()
        compose.onNodeWithContentDescription("搜索本地音乐").assertIsDisplayed()
    }

    private fun assertLibraryHeaderTraversal(
        firstLabel: String,
        secondLabel: String,
    ) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val automation = instrumentation.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)

        val labels = setOf("本地", "网易云", "专辑", "歌曲")
        val tabs = linkedMapOf<String, AccessibilityNodeInfo>()

        fun collect(node: AccessibilityNodeInfo) {
            val label = node.text?.toString() ?: node.contentDescription?.toString()
            if (label in labels) {
                // Android exposes the selected Compose tab as selected and focusable, with no click action.
                val tab = generateSequence(node) { it.parent }.firstOrNull { it.isSelected || it.isClickable || it.isFocusable }
                if (label != null && tab != null) tabs.putIfAbsent(label, tab)
            }
            for (index in 0 until node.childCount) node.getChild(index)?.let(::collect)
        }

        compose.waitUntil(10_000) {
            tabs.clear()
            automation.rootInActiveWindow?.takeIf { it.packageName == instrumentation.targetContext.packageName }?.let(::collect)
            tabs.keys == labels
        }
        val first = tabs.getValue(firstLabel)
        val second = tabs.getValue(secondLabel)

        fun precedes(
            left: AccessibilityNodeInfo,
            right: AccessibilityNodeInfo,
        ): Boolean =
            generateSequence(left.traversalBefore) { it.traversalBefore }.take(64).any { it == right } ||
                generateSequence(right.traversalAfter) { it.traversalAfter }.take(64).any { it == left }

        assertFalse("Platform traversal reverses $firstLabel and $secondLabel", precedes(second, first))
        if (!precedes(first, second)) {
            // Without an explicit relationship these two non-overlapping groups use their accessibility tree order.
            assertTrue("Android tab order: ${tabs.keys}", tabs.keys.indexOf(firstLabel) < tabs.keys.indexOf(secondLabel))
        }
    }

    @Test
    fun stockFavoriteMovesAfterPlayFromTheSameTouchSelectionInChatAndManualEditing() {
        val writes = AtomicInteger()
        val client =
            ExperienceChatClient { _, messages, _ ->
                if (messages.last().optString("role") == "tool") {
                    ExperienceChatReply("已预览。")
                } else {
                    val page = messages.pageData()
                    val args = moveSelectedAfterPlay(page.getString("selectedInstanceId"), page.getLong("visit"), page.getLong("revision"))
                    ExperienceChatReply(toolCalls = listOf(ExperienceChatCall("move-selected", "edit_layout", args.toString())))
                }
            }
        withModel(client, beforeExperienceWrite = { writes.incrementAndGet() }, audioSeconds = 60) { model, songs ->
            val player = ExperiencePage.PLAYER
            val original = model.experiences.state.value
            assertNull(original.layout.pages[player])
            showStockPlayer(model, songs)
            val heart = compose.onNodeWithContentDescription("加入喜欢")

            fun selectFavorite() {
                heart.assertIsDisplayed().performTouchInput { longClick() }
                compose.onNodeWithTag("experience-panel").assertIsDisplayed()
                assertEquals("controls.favorite", compose.runOnIdle { model.experienceRuntime.context().selectedInstanceId })
                assertEquals(
                    "favorite_toggle",
                    model.experienceRuntime.selectedComponent.value
                        ?.type,
                )
                compose.onNodeWithTag("experience-adjust-selected").assertIsDisplayed()
                assertFixturePlayback(model, songs)
            }

            selectFavorite()
            compose.closeAssistant()
            assertNull(model.experienceRuntime.selectedComponent.value)
            assertEquals(original, model.experiences.state.value)
            assertEquals(0, writes.get())
            selectFavorite()
            val playbackPass =
                compose.runOnIdle {
                    val pass = model.player.mediaRevision
                    model.player.seek(songs.first().duration - 300L)
                    pass
                }
            compose.waitUntil(10_000) { compose.runOnIdle { model.player.mediaRevision != playbackPass } }
            assertEquals("controls.favorite", compose.runOnIdle { model.experienceRuntime.context().selectedInstanceId })
            send(model, "把这个放到播放键右侧，先预览")
            val preview = model.experiences.state.value
            assertTrue(preview.previewing)
            assertEquals(original.revision + 1, preview.revision)
            val transport =
                preview.layout.pages
                    .getValue(player)
                    .filter { it.parentId == "controls.transport" }
                    .map { it.id }
            assertEquals(listOf("controls.play", "controls.favorite"), transport.windowed(2).single { it.first() == "controls.play" })
            compose.closeAssistant()
            assertFavoriteRightOfPlay()
            assertFixturePlayback(model, songs)

            openAssistant(model, player)
            compose.onNodeWithTag("experience-cancel-preview").performClick()
            compose.waitUntil(10_000) { model.experiences.state.value.layout == original.layout }
            compose.closeAssistant()
            compose.onNodeWithTag("experience-player-layout").assertDoesNotExist()
            assertEquals(0, writes.get())

            val beforeManual = model.experiences.state.value.revision
            selectFavorite()
            compose.onNodeWithTag("experience-adjust-selected").performClick()
            chooseAfterPlay()
            compose.waitUntil(10_000) { model.experiences.state.value.previewing }
            val manual = model.experiences.state.value
            assertEquals(beforeManual + 1, manual.revision)
            assertEquals(preview.layout, manual.layout)
            compose.closeAssistant()
            assertFavoriteRightOfPlay()
            assertFixturePlayback(model, songs)
            assertEquals(0, writes.get())

            openAssistant(model, player)
            compose.onNodeWithTag("experience-quick-save").performClick()
            compose.onNodeWithTag("experience-save-name").performTextReplacement("原生喜欢右移")
            compose.onNodeWithTag("experience-save-confirm").performClick()
            compose.waitUntil(10_000) { !model.experiences.state.value.hasUnsavedChanges }
            assertEquals(
                manual.layout,
                model.experiences.state.value.saved
                    .single()
                    .layout,
            )
            assertEquals(1, writes.get())
            compose.onNodeWithTag("experience-manage").performClick()
            compose.onNodeWithTag("experience-undo").performClick()
            compose.waitUntil(10_000) { model.experiences.state.value.layout == original.layout }
            compose.closeAssistant()
            compose.onNodeWithTag("experience-player-layout").assertDoesNotExist()
            heart.assertIsDisplayed()
            assertFixturePlayback(model, songs)
        }
    }

    @Test
    fun offlineStockSelectionOpensTheManualMenuAndAnOldTurnCannotEditTheNextSong() {
        val writes = AtomicInteger()
        val client = ExperienceChatClient { _, _, _ -> error("Offline selection called the model") }
        withModel(client, beforeExperienceWrite = { writes.incrementAndGet() }, keyAvailable = false, audioSeconds = 60) { model, songs ->
            showStockPlayer(model, songs, index = 1)
            compose.runOnIdle { model.player.pause() }
            compose.waitUntil(10_000) { !model.player.state.value.playing }
            val initial = model.experiences.state.value
            val heart = compose.onNodeWithContentDescription("加入喜欢")
            heart.performSemanticsAction(SemanticsActions.OnLongClick) { assertTrue(it()) }
            compose.onNodeWithTag("experience-panel").assertIsDisplayed()
            assertEquals("controls.favorite", compose.runOnIdle { model.experienceRuntime.context().selectedInstanceId })
            compose.onNodeWithTag("experience-adjust-selected").assertIsEnabled().performClick()
            compose.onNodeWithText("移到组件之后").performScrollTo().assertIsDisplayed()
            compose.onNodeWithText("完成").performClick()
            compose.closeAssistant()
            assertEquals(initial, model.experiences.state.value)
            assertFixturePlayback(model, songs, index = 1, playing = false)

            heart.performTouchInput { longClick() }
            val old = compose.runOnIdle { model.experienceRuntime.context() }
            assertEquals("controls.favorite", old.selectedInstanceId)
            compose.runOnIdle { model.player.jump(2) }
            compose.waitUntil(10_000) { model.player.state.value.id == songs[2].id && model.experienceRuntime.selectedComponent.value == null }
            compose.onNodeWithTag("experience-adjust-selected").assertDoesNotExist()
            val args = moveSelectedAfterPlay(checkNotNull(old.selectedInstanceId), old.pageVisit, initial.revision)
            val stale = runBlocking { withContext(Dispatchers.Main) { model.experienceRuntime.execute("edit_layout", args, old) } }
            assertEquals("stale_page", stale.code)
            assertEquals(initial, model.experiences.state.value)
            assertFixturePlayback(model, songs, index = 2)
            assertEquals(0, writes.get())
        }
    }

    private fun moveSelectedAfterPlay(
        selectedId: String,
        visit: Long,
        revision: Long,
    ): JSONObject {
        val move =
            JSONObject()
                .put("op", "move")
                .put("id", selectedId)
                .put("parentId", "controls.transport")
                .put("afterId", "controls.play")
        return JSONObject()
            .put("visit", visit)
            .put("revision", revision)
            .put("preview", true)
            .put("operations", JSONArray().put(move))
    }

    private fun showStockPlayer(
        model: AmiViewModel,
        songs: List<Song>,
        index: Int = 0,
    ) {
        compose.setContent { AmiApp(model, {}, {}, {}, {}, {}) }
        compose.waitUntil(10_000) { model.player.state.value.connected }
        compose.runOnIdle { model.play(songs, index) }
        compose.waitUntil(10_000) { model.player.state.value.playing && model.player.state.value.id == songs[index].id }
        compose.runOnIdle { model.player.mode(PlayMode.One) }
        compose.onNodeWithTag("mini-player").performClick()
        compose.onNodeWithTag("full-player").assertIsDisplayed()
        compose.onNodeWithTag("experience-player-layout").assertDoesNotExist()
    }

    private fun assertFavoriteRightOfPlay() {
        // Scrolling to the 48 dp favorite alone can leave the larger play button clipped.
        compose.onNodeWithTag("experience-player-layout").performScrollToNode(hasTestTag("experience-player-controls.transport"))
        compose.onNodeWithTag("experience-player-controls.transport").performScrollTo()
        val heart =
            compose
                .onNodeWithContentDescription("加入喜欢")
                .assertIsDisplayed()
                .fetchSemanticsNode()
                .boundsInRoot
        val play =
            compose
                .onNodeWithContentDescription("暂停")
                .assertIsDisplayed()
                .fetchSemanticsNode()
                .boundsInRoot
        assertEquals(play.center.y, heart.center.y, 1f)
        assertTrue(heart.left >= play.right)
    }

    private fun chooseAfterPlay() {
        compose
            .onNodeWithText("移到组件之后")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()
        val target = "choose-controls.play"
        compose.waitUntil(5_000) { compose.onAllNodesWithTag(target).fetchSemanticsNodes().isNotEmpty() }
        compose
            .onNodeWithTag(target)
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()
    }

    private fun assertFixturePlayback(
        model: AmiViewModel,
        songs: List<Song>,
        index: Int = 0,
        playing: Boolean = true,
    ) {
        val playback = model.player.state.value
        assertEquals(songs.map { it.id }, playback.queue)
        assertEquals(songs[index].id, playback.id)
        assertEquals(playing, playback.playing)
        assertFalse(
            model.repository.library.value.songsById
                .getValue(songs[index].id)
                .favorite,
        )
    }

    @Test
    fun manualAndAssistantMoveTheSameFavoriteWhileTheLegacyExperienceKeepsPlaying() {
        val legacy = """{"version":2,"activeId":"commuter","saved":[{"id":"commuter","name":"通勤","pages":{"player":[{"id":"controls","type":"play_controls","properties":{}}]},"hiddenSources":["netease"]}]}""".toByteArray()
        val file = File.createTempFile("experience-layout-", ".json", InstrumentationRegistry.getInstrumentation().targetContext.cacheDir)
        val operations = """[{"op":"expand","id":"controls"},{"op":"move","id":"controls.favorite","parentId":"controls.transport","afterId":"controls.play"}]"""
        val client =
            ExperienceChatClient { _, messages, _ ->
                if (messages.last().optString("role") == "tool") {
                    ExperienceChatReply("已预览。")
                } else {
                    val page = messages.pageData()
                    val args =
                        JSONObject()
                            .put("visit", page.getLong("visit"))
                            .put("revision", page.getLong("revision"))
                            .put("preview", true)
                            .put("operations", JSONArray(operations))
                    ExperienceChatReply(toolCalls = listOf(ExperienceChatCall("move", "edit_layout", args.toString())))
                }
            }

        fun readStore() = ExperienceStore(file::readBytes, file::writeBytes)
        try {
            file.writeBytes(legacy)
            withModel(client, store = readStore()) { model, songs ->
                val player = ExperiencePage.PLAYER
                val original = model.experiences.state.value.layout
                compose.setContent { AmiApp(model, {}, {}, {}, {}, {}) }
                compose.waitUntil(10_000) { model.player.state.value.connected }
                compose.runOnIdle { model.play(songs) }
                compose.waitUntil(10_000) { model.player.state.value.playing && model.player.state.value.id == songs.first().id }
                compose.runOnIdle { model.player.mode(PlayMode.One) }
                compose.onNodeWithTag("mini-player").performClick()
                openAssistant(model, player)
                send(model, "把喜欢放到播放右边，先预览")
                val assistant = model.experiences.state.value
                assertTrue(assistant.previewing)
                val transport =
                    assistant.layout.pages
                        .getValue(player)
                        .filter { it.parentId == "controls.transport" }
                        .map { it.id }
                assertEquals("controls.favorite", transport[transport.indexOf("controls.play") + 1])
                compose.onNodeWithTag("experience-cancel-preview").performClick()
                compose.waitUntil(10_000) { model.experiences.state.value.layout == original }
                assertArrayEquals(legacy, file.readBytes())
                compose.closeAssistant()

                openEditor(model, player)
                compose
                    .onNodeWithTag("experience-editor-player")
                    .performScrollTo()
                    .assertIsDisplayed()
                    .performClick()
                    .assertIsSelected()
                compose.onNodeWithText("预览编辑").performClick()

                fun editNode(id: String) {
                    val tag = "edit-node-$id"
                    compose.onNodeWithTag("experience-editor-list").performScrollToNode(hasTestTag(tag))
                    compose.onNodeWithTag(tag).performClick()
                }
                editNode("controls")
                compose.onNodeWithTag("expand-controls").performClick()
                compose.waitUntil(10_000) { model.experiences.state.value.previewing }
                editNode("controls.favorite")
                chooseAfterPlay()
                compose.waitUntil(10_000) { model.experiences.state.value.layout == assistant.layout }
                compose.closeAssistant()
                assertFavoriteRightOfPlay()
                assertEquals(songs.map { it.id }, model.player.state.value.queue)
                assertEquals(songs.first().id, model.player.state.value.id)
                assertFalse(
                    model.repository.library.value.songsById
                        .getValue(songs.first().id)
                        .favorite,
                )
                compose.onNodeWithContentDescription("加入喜欢").performClick()
                compose.waitUntil(10_000) {
                    model.repository.library.value.songsById
                        .getValue(songs.first().id)
                        .favorite
                }
                val position = compose.runOnIdle { model.player.currentPosition(songs.first().id) }
                compose.waitUntil(5_000) { runBlocking(Dispatchers.Main) { model.player.currentPosition(songs.first().id) } != position }
                assertTrue(model.player.state.value.playing)

                openAssistant(model, player)
                compose.onNodeWithTag("experience-quick-save").performClick()
                compose.waitUntil(10_000) { !model.experiences.state.value.hasUnsavedChanges }
                val reloaded = checkNotNull(runBlocking { readStore().load() })
                assertEquals("commuter", reloaded.activeId)
                assertEquals(assistant.layout, reloaded.saved.single().layout)
                assertEquals(3, JSONObject(file.readText()).getInt("version"))
                compose.onNodeWithTag("experience-manage").performClick()
                compose.onNodeWithTag("experience-undo").performClick()
                compose.waitUntil(10_000) { model.experiences.state.value.layout == original }
                assertEquals(songs.first().id, model.player.state.value.id)
                assertTrue(model.player.state.value.playing)
            }
        } finally {
            file.delete()
        }
    }

    @Test
    fun unconfirmedSaveKeepsPreviewAvailableForNativeSaveAndRetry() {
        val failFirstWrite = AtomicBoolean(true)
        val writeStarted = CountDownLatch(1)
        val finishWrite = CountDownLatch(1)
        val unsupportedClaim = "已经把唱片架保存好了。"
        val client =
            ExperienceChatClient { _, messages, _ ->
                when (messages.last { it.optString("role") == "user" }.getString("content")) {
                    "就这样吧" -> ExperienceChatReply(unsupportedClaim)
                    "以后都用这个布局" -> throw ExperienceChatFailure(ExperienceChatCode.NETWORK_ERROR)
                    else -> previewShelf(messages)
                }
            }
        withModel(client, beforeExperienceWrite = {
            if (failFirstWrite.getAndSet(false)) throw IOException()
            writeStarted.countDown()
            check(finishWrite.await(25, TimeUnit.SECONDS))
        }) { model, _ ->
            val restoration = StateRestorationTester(compose)
            restoration.setContent { AmiApp(model, {}, {}, {}, {}, {}) }

            fun request(message: String) = sendWithoutKeyboard(model, message)
            openAssistant(model, ExperiencePage.LIBRARY)

            request("先预览唱片架")
            compose.closeAssistant()
            compose.onNodeWithText("打开普通曲库").performClick()
            openAssistant(model, ExperiencePage.LIBRARY)
            compose.onNodeWithTag("experience-cancel-preview").performClick()
            compose.waitUntil(10_000) { !model.experiences.state.value.hasUnsavedChanges }
            request("再预览唱片架")
            compose.closeAssistant()
            compose.onNodeWithText("打开普通曲库").assertIsDisplayed()
            openAssistant(model, ExperiencePage.LIBRARY)
            compose.onNodeWithText("正在预览").assertIsDisplayed()
            val preview = model.experiences.state.value
            assertTrue(preview.previewing)
            request("就这样吧")
            assertEquals(preview, model.experiences.state.value)
            compose.onNodeWithTag("experience-panel-handle").performSemanticsAction(SemanticsActions.Expand)
            val reply =
                model.experienceChat.state.value.messages
                    .single { it.text == unsupportedClaim }
            compose.onNodeWithTag("experience-history").performScrollToKey(reply.id)
            compose.onNodeWithText(unsupportedClaim).assertIsDisplayed()
            compose.onNodeWithText("收起助手说明").assertDoesNotExist()
            assertTrue(model.experiences.state.value.hasUnsavedChanges)
            compose.onNodeWithTag("experience-quick-save").assertIsDisplayed().assertIsEnabled()

            request("以后都用这个布局")
            assertEquals(
                ExperienceChatCode.NETWORK_ERROR,
                model.experienceChat.state.value.messages
                    .last()
                    .code,
            )
            assertEquals(preview, model.experiences.state.value)
            compose.onNodeWithTag("experience-quick-save").performClick()
            val name = compose.onNodeWithTag("experience-save-name")
            name.assertIsFocused().performImeAction()
            assertTrue(failFirstWrite.get())
            name.performTextReplacement("手动唱片架")
            restoration.emulateSavedInstanceStateRestore()
            name.assertIsFocused().assert(hasText("手动唱片架")).performImeAction()
            compose.waitUntil(10_000) { compose.onAllNodesWithText("体验未保存，请稍后重试").fetchSemanticsNodes().isNotEmpty() }
            compose.mainClock.advanceTimeBy(3_200)
            compose.onNodeWithText("体验未保存，请稍后重试").assertIsDisplayed()
            assertEquals(preview, model.experiences.state.value)

            try {
                compose
                    .onNodeWithTag("experience-save-confirm")
                    .assertIsDisplayed()
                    .assertIsEnabled()
                    .performSemanticsAction(SemanticsActions.OnClick)
                compose.waitUntil(10_000) { writeStarted.count == 0L }
                compose.onNodeWithText("取消").assertIsDisplayed().performSemanticsAction(SemanticsActions.OnClick)
                compose.closeAssistant()
                openAssistant(model, ExperiencePage.LIBRARY)
                compose.onNodeWithTag("experience-quick-save").assertIsNotEnabled()
            } finally {
                finishWrite.countDown()
            }
            compose.waitUntil(10_000) { model.experiences.state.value.activeId != null }
            compose.onNodeWithTag("experience-management-result").assertTextEquals("体验已保存")
            compose.mainClock.advanceTimeBy(3_200)
            compose.onNodeWithTag("experience-management-result").assertDoesNotExist()
            val saved = model.experiences.state.value
            assertEquals(preview.revision + 1, saved.revision)
            assertFalse(saved.hasUnsavedChanges)
            assertEquals(preview.layout, saved.saved.single().layout)
            assertEquals("手动唱片架", saved.saved.single().name)

            compose.onNodeWithTag("experience-manage").performClick()
            val savedChoice = compose.onNodeWithTag("experience-choice-${saved.activeId}")
            savedChoice.performClick()
            compose.waitUntil(10_000) {
                model.experienceRuntime.management.value.outcome
                    ?.code == "unchanged"
            }
            compose.onNodeWithTag("experience-undo").performClick()
            compose.waitUntil(10_000) { model.experiences.state.value.dirty }
            assertTrue(
                model.experiences.state.value.layout.pages
                    .isEmpty(),
            )
            compose.onNodeWithTag("experience-default-choice").performClick()
            compose.waitUntil(10_000) { model.experiences.state.value.activeId == null }
            assertTrue(
                model.experiences.state.value.layout.pages
                    .isEmpty(),
            )
            savedChoice.performClick()
            compose.waitUntil(10_000) { model.experiences.state.value.activeId == saved.activeId }
            assertEquals(preview.layout, model.experiences.state.value.layout)
            compose.closeAssistant()
            compose.onNodeWithText("打开普通曲库").assertIsDisplayed()
        }
    }

    private fun previewShelf(messages: List<JSONObject>): ExperienceChatReply {
        if (messages.last().optString("role") == "tool") return ExperienceChatReply("可以先看看唱片架。")
        val page = messages.pageData()
        val arguments =
            JSONObject()
                .put("visit", page.getLong("visit"))
                .put("revision", page.getLong("revision"))
                .put("preview", true)
                .put("operations", JSONArray("""[{"op":"add","id":"fixture_shelf","type":"album_shelf","properties":{"source":"local","cover":"large"}}]"""))
        return ExperienceChatReply(toolCalls = listOf(ExperienceChatCall("edit", "edit_layout", arguments.toString())))
    }

    @Test
    fun nativeActionsCheckTheSongAndReadLocalFavoritesAtExecution() =
        withModel(ExperienceChatClient { _, _, _ -> error("offline fixture") }) { model, songs ->
            compose.setContent { AmiApp(model, {}, {}, {}, {}, {}) }
            compose.waitUntil(10_000) { model.player.state.value.connected }
            compose.runOnIdle { model.play(songs) }
            compose.waitUntil(10_000) {
                model.lyrics.value.document
                    ?.lines
                    ?.size == 2 && model.player.state.value.duration > 0
            }

            fun playAt(
                index: Int,
                position: Long,
            ) {
                compose.runOnIdle {
                    if (model.player.state.value.id != songs[index].id) model.player.jump(index)
                    model.player.pause()
                }
                compose.waitUntil(10_000) {
                    model.player.state.value.id == songs[index].id && !model.player.state.value.playing && model.player.state.value.duration > 0 &&
                        model.lyrics.value.songId == songs[index].id && model.lyrics.value.document != null
                }
                compose.runOnIdle { model.player.seek(position) }
                compose.waitUntil(10_000) {
                    runBlocking { withContext(Dispatchers.Main) { model.player.currentPosition(songs[index].id) } } == position
                }
            }

            fun playback(
                action: String,
                origin: ExperienceChatContext? = null,
            ): ExperienceChatReceipt =
                runBlocking {
                    withContext(Dispatchers.Main) {
                        val runtime = model.experienceRuntime
                        runtime.execute("playback_action", JSONObject().put("action", action), origin ?: runtime.context())
                    }
                }

            fun replayTo(position: Long) {
                val result = playback(REPLAY_CURRENT_LINE)
                assertEquals("line_replayed", result.code)
                assertEquals(position, result.body.getLong("positionMs"))
                assertEquals(false, result.body.getBoolean("playRequested"))
                compose.waitUntil(10_000) {
                    !model.player.state.value.playing && runBlocking { withContext(Dispatchers.Main) { model.player.currentPosition() } } == position
                }
            }

            playAt(0, 1_500)
            replayTo(1_000L)
            playAt(0, 600)
            replayTo(200L)
            val old = runBlocking { withContext(Dispatchers.Main) { model.experienceRuntime.context() } }

            playAt(1, 1_500)
            assertEquals("stale_song", playback(REPLAY_CURRENT_LINE, old).code)
            replayTo(900L)

            playAt(2, 1_500)
            assertEquals("no_timed_lyric_line", playback(REPLAY_CURRENT_LINE).code)
            assertEquals(1_500L, runBlocking { withContext(Dispatchers.Main) { model.player.currentPosition() } })
            assertEquals("local_favorites_empty", playback(SHUFFLE_LOCAL_FAVORITES).code)
            assertEquals(songs.map { it.id }, model.player.state.value.queue)

            model.repository.db.favorite(songs[1].id, true)
            model.repository.reload()
            assertEquals("local_shuffle_started", playback(SHUFFLE_LOCAL_FAVORITES).code)
            compose.waitUntil(10_000) { model.player.state.value.queue == listOf(songs[1].id) && model.player.state.value.shuffle }
        }

    @Test
    fun historyScrollMovesTheTitleWithItsMessagesAndOnlyTheNewTurnOpensItsExplanation() =
        withModel(
            ExperienceChatClient { _, messages, _ ->
                val request = messages.last { it.optString("role") == "user" }.getString("content")
                ExperienceChatReply((1..16).joinToString("\n") { "$request · 合成说明 $it" })
            },
        ) { model, _ ->
            val restoration = StateRestorationTester(compose)
            restoration.setContent { AmiApp(model, {}, {}, {}, {}, {}) }
            openAssistant(model, ExperiencePage.LIBRARY)
            val history = compose.onNodeWithTag("experience-history")
            val title = compose.onNode(hasText("AMI 助手") and SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))

            fun reply(text: String) = compose.onNodeWithText("$text · 合成说明 1", substring = true)
            sendWithoutKeyboard(model, "第一轮")
            reply("第一轮").assertIsDisplayed()
            compose.onNodeWithText("收起助手说明").assertDoesNotExist()
            compose.onNodeWithContentDescription("收起助手说明").assertDoesNotExist()
            restoration.emulateSavedInstanceStateRestore()
            reply("第一轮").assertIsDisplayed()
            history.performScrollToIndex(0)
            title.assertIsDisplayed()

            val titleTop = title.getUnclippedBoundsInRoot().top
            val historyBounds = history.getUnclippedBoundsInRoot()
            val manageBounds = compose.onNodeWithTag("experience-manage").getUnclippedBoundsInRoot()
            assertTrue(manageBounds.bottom <= historyBounds.top)
            val firstMessage = compose.onNodeWithTag("experience-message-${model.experienceChat.state.value.messages.first().id}")
            val messageTop = firstMessage.getUnclippedBoundsInRoot().top
            val evidence = MaterialEvidence.open("panel-title", "state,titleTopDp")
            evidence?.row("start", titleTop.value)
            evidence?.screen("title-visible")
            history.performTouchInput { swipeUp(startY = height * .7f, endY = height * .7f - 24.dp.toPx(), durationMillis = 620) }
            val travel = titleTop - title.getUnclippedBoundsInRoot().top
            assertTrue("The heading should move with the finger", travel > 1.dp)
            assertEquals(travel.value, (messageTop - firstMessage.getUnclippedBoundsInRoot().top).value, 1f)
            history.performTouchInput { swipeUp(startY = height * .8f, endY = height * .35f, durationMillis = 380) }
            title.assertIsNotDisplayed()
            assertEquals(historyBounds, history.getUnclippedBoundsInRoot())
            evidence?.screen("title-scrolled")
            compose.onNodeWithTag("experience-panel-handle").assertIsDisplayed()
            compose.onNodeWithTag("experience-input").assertIsDisplayed()
            history.performScrollToIndex(0)
            title.assertIsDisplayed()
            assertEquals(titleTop.value, title.getUnclippedBoundsInRoot().top.value, 1f)

            sendWithoutKeyboard(model, "第二轮")
            try {
                compose.waitUntil(5_000) { reply("第二轮").isDisplayed() }
            } finally {
                evidence?.screen("new-turn")
            }
            reply("第二轮").assertIsDisplayed()
            history.performScrollToNode(hasTestTag("experience-assistant-detail"))
            reply("第一轮").assertDoesNotExist()
            compose.onNodeWithTag("experience-assistant-detail").performClick()
            reply("第一轮").assertIsDisplayed()
            compose.closeAssistant()
            openAssistant(model, ExperiencePage.LIBRARY)
            val lastId =
                model.experienceChat.state.value.messages
                    .last()
                    .id
            history.performScrollToNode(hasTestTag("experience-message-$lastId"))
            reply("第二轮").assertDoesNotExist()
            compose.onNode(hasTestTag("experience-assistant-detail") and hasAnyAncestor(hasTestTag("experience-message-$lastId"))).performClick()
            reply("第二轮").assertIsDisplayed()
        }

    @Test
    fun longPressAndAccessibilityDeleteOnlyTheConfirmedExperienceAcrossDiskReopen() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val directory =
            java.nio.file.Files
                .createTempDirectory(context.cacheDir.toPath(), "manager-delete")
                .toFile()
        val isolated =
            object : android.content.ContextWrapper(context) {
                override fun getApplicationContext(): android.content.Context = this

                override fun getNoBackupFilesDir() = directory
            }
        try {
            withModel(ExperienceChatClient { _, _, _ -> error("Deletion is offline") }, keyAvailable = false, store = ExperienceStore(isolated)) { model, _ ->
                val holder = model.experiences
                runBlocking { listOf("Keep", "Other", "Active").forEach { assertTrue(holder.save(it, holder.state.value.revision).ok) } }
                val entries =
                    holder.state.value.saved
                        .associate { it.name to it.id }

                fun choice(name: String) = compose.onNodeWithTag("experience-choice-${entries.getValue(name)}")

                fun document() = runBlocking { checkNotNull(ExperienceStore(isolated).load()) }
                compose.setContent { AmiApp(model, {}, {}, {}, {}, {}, initialPage = 2) }
                compose.onNodeWithText("我的体验").performScrollTo().performClick()
                compose.onNodeWithTag("experience-default-choice").assert(SemanticsMatcher.keyNotDefined(SemanticsActions.OnLongClick))
                choice("Other").performClick()
                compose.waitUntil(5_000) { holder.state.value.activeId == entries["Other"] }
                choice("Active").performClick()
                compose.waitUntil(5_000) { holder.state.value.activeId == entries["Active"] }
                runBlocking {
                    assertTrue(
                        holder
                            .edit(
                                ExperiencePage.ASSISTANT,
                                com.longzhousz.ami.core.experience.assistantLayoutDefaults,
                                holder.state.value.revision,
                                JSONArray("""[{"op":"remove","id":"assistantTitle"}]"""),
                                preview = true,
                            ).ok,
                    )
                }
                val preview = holder.state.value
                choice("Other").performTouchInput { longClick() }
                compose.onNodeWithText("删除「Other」").performClick()
                compose.onNodeWithText("取消").performClick()
                assertEquals(preview, holder.state.value)
                assertEquals(3, document().saved.size)
                choice("Other").performSemanticsAction(SemanticsActions.OnLongClick)
                compose.onNodeWithText("删除「Other」").performClick()
                compose.onNodeWithTag("experience-delete-confirm").performClick()
                compose.waitUntil(5_000) { holder.state.value.saved.size == 2 }
                assertTrue(holder.state.value.previewing)
                assertEquals(preview.layout, holder.state.value.layout)
                assertEquals(entries["Active"], document().activeId)
                compose.onNodeWithTag("experience-management-result").assertTextEquals("体验已删除")
                compose.closeAssistant()
                compose.onNodeWithText("我的体验").performScrollTo().performClick()
                compose.onNodeWithTag("experience-management-result").assertDoesNotExist()
                choice("Active").performSemanticsAction(SemanticsActions.OnLongClick)
                compose.onNodeWithText("删除「Active」").performClick()
                compose.onNodeWithText("当前未保存的调整也会丢弃", substring = true).assertIsDisplayed()
                compose.onNodeWithTag("experience-delete-confirm").performClick()
                compose.waitUntil(5_000) { holder.state.value.activeId == null }
                compose.onNodeWithTag("experience-default-choice").assertIsSelected()
                compose.onNodeWithTag("experience-management-result").assertTextEquals("体验已删除")
                compose.mainClock.advanceTimeBy(3_200)
                compose.onNodeWithTag("experience-management-result").assertDoesNotExist()
                assertFalse(holder.state.value.hasUnsavedChanges)
                val reopened = document()
                assertNull(reopened.activeId)
                assertEquals(listOf("Keep"), reopened.saved.map { it.name })
            }
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun platformActionsCollapseThePanelAndOpenTheNamedDeletionMenu() =
        withModel(ExperienceChatClient { _, _, _ -> error("Accessibility management is offline") }, keyAvailable = false) { model, _ ->
            val name = "Studio platform"
            runBlocking { assertTrue(model.experiences.save(name, model.experiences.state.value.revision).ok) }
            compose.setContent { AmiApp(model, {}, {}, {}, {}, {}) }
            openAssistant(model, ExperiencePage.LIBRARY)
            val instrumentation = InstrumentationRegistry.getInstrumentation()
            val automation = instrumentation.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)

            fun platformAction(
                label: String,
                id: Int,
            ) {
                var button: AccessibilityNodeInfo? = null
                compose.waitUntil(10_000) {
                    val root = automation.rootInActiveWindow
                    if (root?.packageName == instrumentation.targetContext.packageName) {
                        fun find(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
                            if (node.actionList.any { it.id == id && it.label?.toString() == label }) return node
                            for (index in 0 until node.childCount) node.getChild(index)?.let { child -> find(child)?.let { return it } }
                            return null
                        }
                        button = find(root)
                    }
                    button != null
                }
                assertTrue(requireNotNull(button).performAction(id))
            }
            platformAction("收起助手", AccessibilityNodeInfo.ACTION_CLICK)
            compose.onNodeWithTag("experience-panel").assertDoesNotExist()
            openAssistant(model, ExperiencePage.LIBRARY)
            platformAction("收起助手", AccessibilityNodeInfo.ACTION_DISMISS)
            compose.onNodeWithTag("experience-panel").assertDoesNotExist()
            openAssistant(model, ExperiencePage.LIBRARY)
            compose.onNodeWithTag("experience-manage").performClick()
            platformAction("删除「$name」", AccessibilityNodeInfo.ACTION_LONG_CLICK)
            compose.onNodeWithText("删除「$name」").assertIsDisplayed().performClick()
            compose.onNodeWithText("取消").performClick()
            assertEquals(
                listOf(name),
                model.experiences.state.value.saved
                    .map { it.name },
            )
        }

    @Test
    fun settingsExperienceManagerUsesReadableRoles() = checkManagerRoute(fromPlayer = false)

    @Test
    fun fullPlayerExperienceManagerUsesReadableRoles() = checkManagerRoute(fromPlayer = true)

    private fun checkManagerRoute(fromPlayer: Boolean) {
        val saving = AtomicBoolean()
        val release = CountDownLatch(1)
        withModel(ExperienceChatClient { _, _, _ -> error("Management is offline") }, keyAvailable = false, beforeExperienceWrite = {
            if (saving.get()) check(release.await(60, TimeUnit.SECONDS))
        }) { model, songs ->
            val originalTheme = model.theme.value
            val holder = model.experiences
            try {
                compose.runOnIdle { model.setTheme("system") }
                runBlocking {
                    for (name in listOf("Studio A", "Studio B")) assertTrue(holder.save(name, holder.state.value.revision).ok)
                    assertTrue(
                        holder
                            .edit(
                                ExperiencePage.ASSISTANT,
                                com.longzhousz.ami.core.experience.assistantLayoutDefaults,
                                holder.state.value.revision,
                                JSONArray("""[{"op":"remove","id":"assistantTitle"}]"""),
                                preview = true,
                            ).ok,
                    )
                }
                compose.setContent { AmiApp(model, {}, {}, {}, {}, {}, initialPage = if (fromPlayer) 0 else 2) }
                if (fromPlayer) {
                    compose.runOnIdle { model.play(songs) }
                    compose.waitUntil(10_000) { model.player.state.value.id == songs.first().id }
                    compose.runOnIdle { model.player.pause() }
                    compose.onNodeWithTag("mini-player").performClick()
                    openAssistant(model, ExperiencePage.PLAYER)
                    compose.onNodeWithTag("experience-manage").performClick()
                } else {
                    compose.onNodeWithText("我的体验").performScrollTo().performClick()
                }
                val route = if (fromPlayer) "player" else "settings"
                val failures = managerContrastFailures(compose, route).toMutableList()
                val row = compose.onNodeWithTag("experience-choice-${holder.state.value.saved.first().id}")
                compose.mainClock.autoAdvance = false
                try {
                    row.performTouchInput { down(center) }
                    compose.mainClock.advanceTimeBy(150)
                    failures += managerContrastFailures(compose, "$route-pressed")
                } finally {
                    row.performTouchInput { cancel() }
                    compose.mainClock.autoAdvance = true
                }
                saving.set(true)
                compose.runOnIdle { model.experienceRuntime.manageInUi("save", null, holder.state.value.revision) }
                compose.waitUntil(5_000) { model.experienceRuntime.management.value.running }
                compose.onNodeWithTag("experience-manage-save").assertIsNotEnabled()
                failures += managerContrastFailures(compose, "$route-busy")
                assertTrue("Actual manager text and icon contrast: $failures", failures.isEmpty())
            } finally {
                release.countDown()
                compose.waitUntil(10_000) { !model.experienceRuntime.management.value.running }
                compose.runOnIdle { model.setTheme(originalTheme) }
            }
        }
    }

    private fun openAssistant(
        model: AmiViewModel,
        page: ExperiencePage,
    ) {
        compose.onNodeWithTag("experience-open").performClick()
        compose.onNodeWithTag("experience-panel").assertIsDisplayed()
        assertEquals(
            page.id,
            compose.runOnIdle {
                model.experienceRuntime
                    .context()
                    .info
                    .getString("page")
            },
        )
    }

    private fun openEditor(
        model: AmiViewModel,
        page: ExperiencePage,
    ) {
        openAssistant(model, page)
        compose.onNodeWithTag("experience-manage").performClick()
        compose.onNodeWithTag("experience-edit-layout").performClick()
    }

    private fun assistantBounds(): Rect {
        compose.onAllNodesWithTag("experience-open").assertCountEquals(1)
        return compose
            .onNodeWithTag("experience-open")
            .assertIsDisplayed()
            .fetchSemanticsNode()
            .boundsInRoot
    }

    private fun changeLayout(
        model: AmiViewModel,
        tag: String,
    ) {
        val previous = model.experiences.state.value.revision
        compose.onNodeWithTag("experience-editor-list").performScrollToNode(hasTestTag(tag))
        compose.onNodeWithTag(tag).performClick()
        compose.waitUntil(10_000) { model.experiences.state.value.revision > previous && !model.experienceRuntime.management.value.running }
    }

    private fun androidx.compose.ui.test.junit4.ComposeContentTestRule.closeAssistant() {
        onNodeWithTag("experience-panel-handle").performClick()
        // The visit stays active until dismissal settles so a reverse drag can keep it open.
        waitUntil(5_000) { onAllNodesWithTag("experience-panel").fetchSemanticsNodes().isEmpty() }
    }

    private fun SemanticsNodeInteraction.awaitReplyDisplayed(): SemanticsNodeInteraction {
        // The reply can finish before the IME resize and the history list's next layout.
        compose.waitUntil(5_000) { isDisplayed() }
        return assertIsDisplayed()
    }

    private fun send(
        model: AmiViewModel,
        message: String,
    ) {
        compose.onNodeWithTag("experience-input").performTextReplacement(message)
        submitDraft(model, message)
    }

    private fun sendWithoutKeyboard(
        model: AmiViewModel,
        message: String,
    ) {
        compose.runOnIdle { model.experienceChat.updateDraft(model.cloud.likes.value.session, message, message.length, message.length) }
        submitDraft(model, message)
    }

    private fun submitDraft(
        model: AmiViewModel,
        message: String,
    ) {
        compose.onNodeWithContentDescription("发送").assertIsEnabled().performSemanticsAction(SemanticsActions.OnClick) { click ->
            assertTrue(click())
            assertEquals(
                message,
                model.experienceChat.state.value.messages
                    .lastOrNull { it.kind == ExperienceChatMessageKind.USER }
                    ?.text,
            )
        }
        compose.waitUntil(10_000) {
            val chat = model.experienceChat.state.value
            !chat.running && chat.messages.lastOrNull { it.kind == ExperienceChatMessageKind.USER }?.text == message
        }
    }

    private fun withAssistantEvidence(
        scenario: String,
        client: ExperienceChatClient = ExperienceChatClient { _, _, _ -> error("Unexpected chat request") },
        test: (AmiViewModel, MaterialEvidence?) -> Unit,
    ) {
        val evidence = MaterialEvidence.open(scenario, "image")
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as AmiApplication
        // Whole-device frames include the library behind the Dialog. Keep it on a fixture-only database.
        val fixture = evidence?.let { LocalLibraryFixture(app) }
        fixture.use {
            withModel(client, fixtureRepository = fixture?.repository) { model, _ ->
                val mounted = mutableStateOf(true)
                compose.setContent { if (mounted.value) AmiApp(model, {}, {}, {}, {}, {}) }
                try {
                    openAssistant(model, ExperiencePage.LIBRARY)
                    test(model, evidence)
                } finally {
                    compose.runOnIdle { mounted.value = false }
                    compose.waitForIdle()
                }
            }
        }
    }

    private fun withModel(
        client: ExperienceChatClient,
        beforeExperienceWrite: () -> Unit = {},
        keyAvailable: Boolean = true,
        assistantPreference: Boolean? = true,
        providers: List<HarnessProvider> = emptyList(),
        store: ExperienceStore? = null,
        fixtureRepository: LibraryRepository? = null,
        audioSeconds: Int = 6,
        firstLyrics: String = "[00:00.200]First\n[00:01.000]Second",
        test: (AmiViewModel, List<Song>) -> Unit,
    ) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val app = instrumentation.targetContext.applicationContext as AmiApplication
        val repo = fixtureRepository ?: app.repository
        val audio = File.createTempFile("experience-test-", ".wav", app.cacheDir)
        val fixture = Uri.parse("content://com.longzhousz.ami.test.fixtures/document/album.wav")
        app.contentResolver.openInputStream(fixture)!!.use { input -> audio.outputStream().use { input.copyTo(it) } }
        if (audioSeconds != 6) {
            // album.wav is a silent 44.1 kHz, mono, 16-bit PCM fixture with a 44-byte header.
            // Extend this test's temporary copy so a single-track repeat cannot invalidate the selected control.
            val dataBytes = 44_100 * 2 * audioSeconds
            RandomAccessFile(audio, "rw").use { file ->
                file.setLength(44L + dataBytes)
                file.seek(4)
                file.writeInt(Integer.reverseBytes(36 + dataBytes))
                file.seek(40)
                file.writeInt(Integer.reverseBytes(dataBytes))
            }
        }
        val songs =
            listOf(firstLyrics, "[00:00.400]First\n[00:00.900]Second", "Untimed").mapIndexed { index, lyrics ->
                Song("experience-test-$index", Uri.fromFile(audio).toString(), folder = "experience-test", title = "Agent fixture $index", album = "Agent fixture album", duration = audioSeconds * 1_000L, lyrics = lyrics, format = "WAV")
            }
        val addedKey = keyAvailable && !repo.secrets.configured()
        val assistantSetting = "assistantButtonEnabled"
        val previousAssistant = repo.prefs.getBoolean(assistantSetting, false).takeIf { repo.prefs.contains(assistantSetting) }
        val owner = ViewModelStore()
        var raw: ByteArray? = null
        var activeModel: AmiViewModel? = null
        try {
            repo.prefs
                .edit()
                .apply {
                    if (assistantPreference == null) remove(assistantSetting) else putBoolean(assistantSetting, assistantPreference)
                }.apply()
            if (addedKey) repo.secrets.save("fixture-key")
            songs.forEach(repo.db::upsert)
            repo.load()
            repo.reload()
            instrumentation.runOnMainSync {
                activeModel =
                    AmiViewModel(
                        app,
                        { repo, catalog -> TranslationClient(repo, catalog) },
                        experienceChatClient = client,
                        harnessProviders = providers,
                        repository = repo,
                        readExperienceKey = { if (keyAvailable) "fixture-key" else null },
                        experienceStore =
                            store ?: ExperienceStore({ raw }, {
                                beforeExperienceWrite()
                                raw = it
                            }),
                    )
                owner.put("experience-test", checkNotNull(activeModel))
            }
            val model = checkNotNull(activeModel)
            compose.waitUntil(10_000) { !repo.loading.value && model.experiences.state.value.ready }
            test(model, songs)
        } finally {
            activeModel?.let { model ->
                instrumentation.runOnMainSync {
                    model.player.pause()
                    songs.forEach { model.player.remove(it.id) }
                    owner.clear()
                }
            }
            songs.forEach { repo.db.remove(it.id) }
            repo.reload()
            audio.delete()
            if (addedKey) repo.secrets.save("")
            repo.prefs
                .edit()
                .apply {
                    if (previousAssistant == null) remove(assistantSetting) else putBoolean(assistantSetting, previousAssistant)
                }.apply()
        }
    }

    private class SystemNavigationModel(
        private val destination: String,
    ) : ExperienceChatClient {
        override suspend fun complete(
            apiKey: String,
            messages: List<JSONObject>,
            tools: List<JSONObject>,
        ): ExperienceChatReply =
            if (messages.last().optString("role") == "tool") {
                ExperienceChatReply("已交给应用操作")
            } else {
                ExperienceChatReply(
                    null,
                    listOf(
                        ExperienceChatCall(
                            "native-system",
                            SYSTEM_TOOL,
                            JSONObject().put("operation", "open_native").put("destination", destination).toString(),
                        ),
                    ),
                )
            }
    }

    private class PlaybackModel : ExperienceChatClient {
        override suspend fun complete(
            apiKey: String,
            messages: List<JSONObject>,
            tools: List<JSONObject>,
        ): ExperienceChatReply {
            val turn = messages.last { it.optString("role") == "user" }.getString("content")
            val receipt =
                messages
                    .last()
                    .takeIf { it.optString("role") == "tool" }
                    ?.getString("content")
                    ?.let(::JSONObject)
            if (receipt?.optString("code") == "native_submitted") return ExperienceChatReply("已交给播放器。")
            if (receipt?.optString("code") == "online_search_results") return ExperienceChatReply("请看搜索结果。")
            val body = receipt?.optJSONObject("body")
            if (body?.optBoolean("liked") == true) return ExperienceChatReply("已加红心。")
            return when (turn) {
                "暂停一下" -> {
                    call(tools, "playback_control", JSONObject().put("action", "pause"))
                }

                "下一首" -> {
                    call(tools, "playback_control", JSONObject().put("action", "next"))
                }

                "给现在这首本地歌加红心" -> {
                    if (body == null) return call(tools, "playback_status", JSONObject())
                    assertEquals("local", body.getJSONObject("currentTrack").getString("source"))
                    assertFalse(body.has("songId"))
                    call(tools, "favorite_set", JSONObject().put("batchId", body.getString("queueBatchId")).put("number", body.getInt("currentNumber")).put("liked", true))
                }

                "把队列第三首挪到第二位" -> {
                    if (body == null) return call(tools, "playback_status", JSONObject())
                    call(
                        tools,
                        "queue_control",
                        JSONObject()
                            .put("action", "move")
                            .put("queueBatchId", body.getString("queueBatchId"))
                            .put("number", 3)
                            .put("destination", 2),
                    )
                }

                "在本地找 Agent fixture 2" -> {
                    ExperienceChatReply(toolCalls = listOf(ExperienceChatCall("find", "online_search", """{"query":"Agent fixture 2","source":"local"}""")))
                }

                "把刚才找到的第一首加入队列" -> {
                    val origin = messages.pageData()
                    val batch = origin.getJSONObject("musicSearch").getString("batchId")
                    call(tools, "queue_add", JSONObject().put("batchId", batch).put("number", 1))
                }

                else -> {
                    error("Unexpected playback fixture request")
                }
            }
        }

        private fun call(
            tools: List<JSONObject>,
            name: String,
            args: JSONObject,
        ): ExperienceChatReply {
            val prefix = "native_8_playback_"
            val full = tools.map { it.getJSONObject("function").getString("name") }.single { it == "$prefix$name" }
            return ExperienceChatReply(toolCalls = listOf(ExperienceChatCall(name, full, args.toString())))
        }
    }

    private class ScriptedModel : ExperienceChatClient {
        override suspend fun complete(
            apiKey: String,
            messages: List<JSONObject>,
            tools: List<JSONObject>,
        ): ExperienceChatReply {
            val turn = messages.last { it.optString("role") == "user" }.getString("content")
            val result =
                messages
                    .last()
                    .takeIf { it.optString("role") == "tool" }
                    ?.getString("content")
                    ?.let(::JSONObject)
            val page = messages.pageData()
            if (turn == "把这份布局保存为练歌") {
                if (result?.optString("code") == "experience_saved") return ExperienceChatReply("等你继续调整。")
                return tool("save", "manage_experience", JSONObject().put("operation", "save").put("name", "练歌").put("revision", page.getLong("revision")))
            }
            val operations =
                when {
                    turn == "看看这个曲库" -> {
                        return ExperienceChatReply("等你继续调整。")
                    }

                    result?.optString("code") == "layout_updated" -> {
                        return ExperienceChatReply("等你继续调整。")
                    }

                    turn == "把这个挪到时长下面" -> {
                        val target = page.getString("selectedInstanceId")
                        assertEquals("again", target)
                        JSONArray().put(JSONObject().put("op", "move").put("id", target).put("afterId", "duration"))
                    }

                    turn.contains("搁在封面底下") && result == null -> {
                        return tool("catalog", "get_capabilities", JSONObject())
                    }

                    turn.contains("搁在封面底下") -> {
                        assertTrue(
                            result
                                ?.getJSONObject("body")
                                ?.getJSONArray("components")
                                .toString()
                                .contains("track_duration"),
                        )
                        JSONArray("""[{"op":"add","id":"duration","type":"track_duration","index":1},{"op":"add","id":"again","type":"action_button","properties":{"label":"再听这句"},"binding":"replay_current_line"}]""")
                    }

                    else -> {
                        val history = messages.last { it.optString("role") == "user" && it.optString("content").startsWith("""{"nativeReceipts":""") }
                        val receipt = JSONObject(history.getString("content")).getJSONArray("nativeReceipts").getJSONObject(0)
                        assertEquals("layout_updated", receipt.getString("code"))
                        val added = receipt.getJSONArray("addedInstanceIds")
                        val button = (0 until added.length()).map(added::getString).single { it == "again" }
                        JSONArray().put(JSONObject().put("op", "move").put("id", button).put("index", 0))
                    }
                }
            assertEquals("player", page.getString("page"))
            val arguments =
                JSONObject()
                    .put("visit", page.getLong("visit"))
                    .put("revision", page.getLong("revision"))
                    .put("preview", false)
                    .put("operations", operations)
            return tool("edit", "edit_layout", arguments)
        }

        private fun tool(
            id: String,
            name: String,
            arguments: JSONObject,
        ) = ExperienceChatReply(toolCalls = listOf(ExperienceChatCall(id, name, arguments.toString())))
    }
}

private fun List<JSONObject>.pageData(): JSONObject {
    val snapshot = single { it.optString("role") == "user" && it.optString("content").startsWith("""{"pageData":""") }
    return JSONObject(snapshot.getString("content")).getJSONObject("pageData")
}
