package com.longzhousz.ami.desktop

import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.ui.text.TextRange
import com.longzhousz.ami.DisplayedQueue
import com.longzhousz.ami.MusicSource
import com.longzhousz.ami.core.ListeningScale
import com.longzhousz.ami.core.PlaybackSnapshot
import com.longzhousz.ami.core.Song
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import kotlin.test.*

class AssistantTest {
    @get:Rule
    val temporary = TemporaryFolder()

    private fun withModel(
        lyricFixture: String = "",
        withFiles: Boolean = false,
        action: suspend DesktopModel.() -> Unit,
    ) = runBlocking {
        val home = temporary.newFolder()
        if (withFiles) {
            val music = temporary.newFolder()
            repeat(12) { music.silence("Song $it") }
            Library(home).use { it.scan(music) }
        }
        withContext(Dispatchers.Main) {
            val model = DesktopModel(home)
            try {
                withTimeout(15_000) {
                    while (model.busy) delay(10)
                    val source = if (lyricFixture.isEmpty()) "" else temporary.newFile("matches.lrc").apply { writeText(lyricFixture) }.path
                    val songs =
                        if (withFiles) {
                            model.data.songs.sortedBy { it.title.substringAfterLast(' ').toInt() }
                        } else {
                            List(12) { Song("id$it", "fixture", folder = "", title = "Song $it", duration = 12_000, lyricsSource = if (it == 0) source else "") }
                        }
                    model.player.restore(PlaybackSnapshot(songs.map(Song::id)), songs)
                    model.player.state.first { it.queue.size == 12 }
                    model.show(Panel.Assistant)
                    model.action()
                }
            } finally {
                model.shutdown()
            }
        }
    }

    private suspend fun Assistant.command(input: String): String {
        send(input)
        while (busy) delay(5)
        return reply
    }

    @Test
    fun searchUsesTheActiveLibraryAndOnlyAnOrdinalOnTheCurrentPageCanChangeTheQueue() =
        withModel(withFiles = true) {
            navigate(Page.Library)
            filter("still browsing")
            val before = player.state.value
            assertEquals(desktopText("music.private"), assistant.command("搜 https://example.invalid/private"))
            assertTrue(assistant.question.isEmpty())
            assistant.command("搜一下 Song")
            val first = assertNotNull(assistant.music.page)
            assertEquals(MusicSource.LOCAL, first.catalog.id)
            assertEquals(12, first.matches.items.size)
            assertEquals(5, first.end)
            assertEquals("still browsing", query)
            assertEquals(Page.Library, page)
            assertEquals(before, player.state.value)
            assertEquals(desktopText("music.number"), assistant.command("第六首"))
            assertSame(first, assistant.music.page)
            assistant.command("下一页")
            val second = assertNotNull(assistant.music.page)
            assertEquals(5, second.offset)
            assertNull(second.item(5))
            assertNull(second.item(11))
            assistant.chooseMusic(first, "播放第1首")
            assertSame(second, assistant.music.page)
            assertEquals(desktopText("music.number"), assistant.command("第一首"))
            assertNull(assistant.confirmation)
            assistant.suggest("我的另一条请求")
            assistant.chooseMusic(second, "播放第6首")
            assertEquals("我的另一条请求", assistant.draft.text.toString())
            assertNull(assistant.confirmation)
            assistant.suggest("")
            val song = assertIs<MusicHit.Track>(second.item(6)).song
            assistant.command("播放第六首")
            val oldTurn = assistant.generation
            assertNotNull(assistant.confirmation)
            assistant.cancel()
            assertSame(second, assistant.music.page)
            assistant.onTurn(oldTurn) { confirm() }
            assertEquals(before, player.state.value)
            assistant.command("第６首加入队尾")
            assertTrue(song.title in assertNotNull(assistant.confirmation))
            assertEquals(before, player.state.value)
            assistant.confirm()
            while (assistant.busy) delay(5)
            assertEquals(before.queue + song.id, player.state.value.queue)
            assertEquals(before.id, player.state.value.id)
            assertEquals("still browsing", query)
        }

    @Test
    fun exactNamedPlaybackMustSurviveASecondReadabilityAndQueueCheck() =
        withModel(withFiles = true) {
            val before = player.state.value
            val song = data.songs.single { it.title == "Song 7" }
            assistant.command("用本地曲库播放《Song 7》")
            assertTrue(song.title in assertNotNull(assistant.confirmation))
            assertEquals(before, player.state.value)
            assertTrue(java.io.File(song.uri).delete())
            assistant.confirm()
            while (assistant.busy) delay(5)
            assertEquals(desktopText("queue.unavailable"), assistant.reply)
            assertEquals(before, player.state.value)
            assistant.command("播放《Song 10》")
            assertNotNull(assistant.confirmation)
            val another = data.songs.first { it.id != before.id && it.id != song.id }
            assertNull(player.enqueue(another, next = false, before))
            assistant.confirm()
            while (assistant.busy) delay(5)
            assertEquals(before.queue + another.id, player.state.value.queue)
            assertFalse(player.state.value.playing)
        }

    @Test
    fun partialNamesAndAlbumRequestsAlwaysOfferChoicesFirst() =
        withModel(withFiles = true) {
            val before = player.state.value
            assistant.command("播放《Song》")
            assertNotNull(assistant.music.page)
            assertNull(assistant.confirmation)
            val album = data.songs.first().album
            assistant.command("在本地找专辑《" + album + "》")
            val parent = assertNotNull(assistant.music.page)
            assertIs<MusicHit.LocalAlbum>(parent.item(1))
            assertEquals(desktopText("music.albumHint"), assistant.command("播放第一首"))
            assistant.command("打开第一张")
            val tracks = assertNotNull(assistant.music.page)
            assertSame(parent, tracks.albums)
            assertIs<MusicHit.Track>(tracks.item(1))
            assistant.command("返回专辑结果")
            assertSame(parent, assistant.music.page)
            assertNull(assistant.confirmation)
            assertEquals(before, player.state.value)
            show(null)
            assertNull(assistant.music.page)
        }

    @Test
    fun noLocalSongsMeansCloudByDefaultButAnExplicitLocalOrUnsupportedSourceNeverFallsBack() =
        withModel {
            assertEquals(MusicSource.NETEASE, activeSource)
            assertEquals(desktopText("music.login"), assistant.command("搜一下晚风"))
            assertTrue(assistant.music.loginRequired)
            assertEquals(desktopText("nav.importFirst"), assistant.command("在本地找《晚风》"))
            assertFalse(assistant.music.loginRequired)
            assertEquals(desktopText("music.unsupported"), assistant.command("在QQ音乐搜晚风"))
            assertNull(assistant.music.page)
            assertNull(assistant.confirmation)
        }

    @Test
    fun firstLaunchGivesALibraryEntryInsteadOfAnEmptyPlaybackProposal() =
        withModel {
            val initial = player.state.value
            val message = desktopText("buttons.noMusic")
            assertEquals(message, assistant.command("从我喜欢安排半小时，叫「夜读」"))
            assertEquals(message, assistant.command("播放这版"))
            assertNull(assistant.confirmation)
            assistant.command("放弃听歌草稿")
            assertNotNull(assistant.confirmation)
            assistant.confirm()
            while (assistant.busy) delay(5)
            assertNull(buttons.state.value.draft)
            assertEquals(initial, player.state.value)
        }

    @Test
    fun spokenMovesAndVolumeRecognizeOnlyCompleteCommands() =
        withModel {
            val initial = player.state.value
            assertEquals(desktopText("queue.outside"), assistant.command("把队列第一万二千首移到第三首"))
            assertEquals(desktopText("queue.outside"), assistant.command("把队列第一百二首移到第三首"))
            assertNull(assistant.confirmation)
            assistant.command("把队列第１２首移到第三首")
            assertContains(assertNotNull(assistant.confirmation), "第 12 首「Song 11」移到第 3 首")
            assistant.cancel()
            assertEquals(initial, player.state.value)
            assistant.command("音量调到百分之六十")
            assertEquals(.6f, volume)
            for (input in listOf("音量调到百分之六十七％", "音量一百一", "音量调到一百零二", "不要把音量设为八十", "音量百分之九十？")) {
                assistant.command(input)
                assertEquals(.6f, volume, input)
            }
            assistant.command("把音量调到３５％")
            assertEquals(.35f, volume)
            assistant.command("音量零")
            assertEquals(0f, volume)
        }

    @Test
    fun ordinalMovesRespectConfirmationCurrentSongUndoAndStaleNumbers() =
        withModel {
            val initial = player.state.value
            assertEquals(desktopText("queue.outside"), assistant.command("队列第13首移到第1首"))
            assertEquals(desktopText("queue.fixed"), assistant.command("把队列第一首移到第三首"))
            assertEquals(desktopText("queue.same"), assistant.command("把队列第2首移到第2首"))
            assertNull(assistant.confirmation)
            assistant.command("请把播放队列的第三首移到第一首")
            assertContains(assertNotNull(assistant.confirmation), "Song 2")
            assertEquals(initial, player.state.value)
            assistant.confirm()
            val changed = player.state.first { it.queueRevision != initial.queueRevision }
            assertEquals(1, changed.currentIndex)
            assertEquals(listOf("id2", "id0", "id1"), changed.queue.take(3))
            assistant.command("撤销队列调整")
            assistant.confirm()
            val restored = player.state.first { it.queueRevision != changed.queueRevision }
            assertEquals(initial.queue, restored.queue)
            assistant.command("把队列第 3 首移至第 5 首")
            assertNotNull(assistant.confirmation)
            player.edit(3, false, restored)
            val edited = player.state.first { it.queueRevision != restored.queueRevision }
            assistant.confirm()
            while (assistant.busy) delay(5)
            assertContains(assistant.reply, "已经变化")
            assertEquals(edited.queue, player.state.value.queue)
        }

    @Test
    fun draftShowsCloudIntentAndProtectsPastedHandoffs() =
        withModel {
            val code = "AMI1-4NCE-DX34-SSGF-0063-000M-21EC"
            assistant.suggest("问 AI ")
            assertTrue(assistant.aiDraft)
            assistant.draft.setTextAndPlaceCursorAtEnd("问ai 这是一个问题")
            assertTrue(assistant.aiDraft)
            assistant.draft.setTextAndPlaceCursorAtEnd("问 AI $code")
            assertFalse(assistant.aiDraft)
            assistant.submit()
            assertEquals(code, handoff?.code)
            assertEquals("", assistant.draft.text.toString())
            assertEquals(desktopText("handoff.title"), assistant.question)
            assertFalse(assistant.reply.contains(code))
        }

    @Test
    fun refreshTargetsOnlyTheActiveQueryAndKeepsDraftInput() =
        withModel {
            assistant.command("队列里找 Song 1")
            val hits = assertNotNull(assistant.results)
            val initial = player.state.value
            player.edit(1, false, initial)
            player.state.first { it.queueRevision != initial.queueRevision }
            assertFalse(assistant.valid(hits))
            assistant.suggest("歌词找 ")
            assistant.refresh(hits)
            while (assistant.busy) delay(5)
            val newHits = assertNotNull(assistant.results)
            assertTrue(assistant.valid(newHits))
            assertEquals(2, newHits.count)
            assertEquals("歌词找 ", assistant.draft.text.toString())
            assistant.refresh(hits)
            assertSame(newHits, assistant.results)
        }

    @Test
    fun draftsSurviveRefocusAndQuickActionsAndCannotCrossSessions() =
        withModel {
            val input = "队列里找 Song"
            val draft = assistant.draft
            draft.setTextAndPlaceCursorAtEnd(input)
            draft.edit { selection = TextRange(2, 5) }
            val focus = assistant.focusRevision
            show(Panel.Assistant)
            assertTrue(assistant.focusRevision > focus)
            assistant.suggest("问 AI ")
            assertEquals(input, assistant.draft.text.toString())
            assistant.command("播放进度")
            assertEquals(TextRange(2, 5), assistant.draft.selection)
            assistant.submit()
            while (assistant.busy) delay(5)
            assertEquals(input, assistant.question)
            assertEquals("", assistant.draft.text.toString())
            val old = assistant.draft
            old.setTextAndPlaceCursorAtEnd(input)
            show(null)
            old.setTextAndPlaceCursorAtEnd(input)
            show(Panel.Assistant)
            assertEquals("", assistant.draft.text.toString())
            assertNull(assistant.results)
            assertTrue(assistant.welcome)
        }

    @Test
    fun clickingSearchHitsUsesOriginalQueueNumbersAndRechecksBeforeConfirmation() =
        withModel {
            assistant.command("队列里找 Song 1")
            val result = assertNotNull(assistant.results)
            val tracks = assertIs<DisplayedQueue>(result.page).tracks
            assertEquals(listOf(2, 11, 12), tracks.map { it.number })
            assistant.activate(result, 3, ResultAction.Remove)
            assertNull(assistant.confirmation)
            assistant.activate(result, 11, ResultAction.Next)
            assertContains(assertNotNull(assistant.confirmation), "Song 10")
            assertEquals("id1", player.snapshot.tracks[1].id)
            assistant.confirm()
            player.state.first { it.queue[1] == "id10" }
            assistant.command("撤销队列调整")
            assistant.confirm()
            player.state.first { it.queue[1] == "id1" }
            assertEquals(12, player.snapshot.tracks.size)
        }

    @Test
    fun paginationAndStaleResultsCannotTriggerANewConfirmation() =
        withModel {
            assistant.command("队列")
            val first = assertNotNull(assistant.results)
            assistant.more(first, true)
            while (assistant.busy) delay(5)
            val last = assertNotNull(assistant.results)
            assertEquals(8, last.offset)
            assertEquals(12, last.count)
            assistant.activate(first, 3, ResultAction.Remove)
            assertSame(last, assistant.results)
            assistant.more(last, false)
            while (assistant.busy) delay(5)
            val repeat = assertNotNull(assistant.results)
            assertEquals(first.page, repeat.page)
            assistant.activate(first, 3, ResultAction.Remove)
            assertNull(assistant.confirmation)
            assistant.activate(repeat, 3, ResultAction.Remove)
            val oldTurn = assistant.generation
            assertNotNull(assistant.confirmation)
            show(null)
            show(Panel.Assistant)
            assistant.command("移除队列第二首")
            assistant.onTurn(oldTurn) { confirm() }
            assertContains(assertNotNull(assistant.confirmation), "Song 1")
            assistant.cancel()
            assertEquals(12, player.snapshot.tracks.size)
        }

    @Test
    fun queueEditInvalidatesVisiblePageAndCannotMoveTheWrongSong() =
        withModel {
            assistant.command("队列")
            val first = assertNotNull(assistant.results)
            val initial = player.state.value
            player.edit(2, false, initial)
            player.state.first { it.queueRevision != initial.queueRevision }
            assistant.activate(first, 3, ResultAction.Next)
            assertContains(assistant.reply, "已经变化")
            assertNull(assistant.confirmation)
            assertEquals("id3", player.snapshot.tracks[2].id)
        }

    @Test
    fun lyricResultsSeekToTheSelectedOccurrenceOnLaterPages() =
        withModel((0..9).joinToString("\n") { "[00:0$it.00]测试位置 $it" }) {
            while (lyrics.size != 10) delay(10)
            assistant.command("歌词找 位置")
            val first = assertNotNull(assistant.results)
            assistant.more(first, true)
            while (assistant.busy) delay(5)
            val hits = assertNotNull(assistant.results)
            assertEquals(listOf("测试位置 8", "测试位置 9"), hits.excerpts)
            assistant.activate(first, 4)
            assertSame(hits, assistant.results)
            assistant.activate(hits, 10)
            player.state.first { it.position == 9_000L }
            assertFalse(player.state.value.playing)
        }

    @Test
    fun handoffCommandOffersTheDialogWithoutChangingPlayback() =
        withModel {
            val before = player.state.value
            assertEquals(desktopText("handoff.about"), assistant.command("请打开接力播放"))
            assertNotNull(handoff)
            assertEquals(before, player.state.value)
            closeHandoff()
            assertNull(handoff)
            val code = "AMI1-4NCE-DX34-SSGF-0063-000M-21EC"
            assertEquals(desktopText("handoff.about"), assistant.command("问 AI $code"))
            assertEquals(code, handoff?.code)
            assertEquals(desktopText("handoff.title"), assistant.question)
            closeHandoff()
            assertEquals(before, player.state.value)
        }

    @Test
    fun assistantOpensAndClosesStudioWithoutChangingPlaybackAndSearchReturnsToLibrary() =
        withModel(withFiles = true) {
            while (active == null) delay(5)
            val song = player.state.value.id
            assertEquals(desktopText("player.opened"), assistant.command("打开播放页"))
            assertTrue(immersive)
            assertEquals(desktopText("player.closed"), assistant.command("收起播放页"))
            assertFalse(immersive)
            show(Panel.Lyrics)
            showPlayer(true)
            assertNull(panel)
            navigate(Page.Stats)
            assertFalse(immersive)
            focusSearch()
            assertTrue(searchRequested)
            assertEquals(Page.Library, page)
            assertEquals(song, player.state.value.id)
            assertFalse(player.state.value.playing)
        }

    @Test
    fun assistantUsesCloudCategoriesAndPromptsForMusicBeforeLocalCommands() =
        withModel {
            val queue = player.state.value.queue
            for (command in listOf("打开歌曲", "打开艺人", "音乐库按时长排序", "恢复音乐库顺序")) {
                assertEquals(desktopText("nav.importFirst"), assistant.command(command))
            }
            assertNull(order)
            assistant.command("打开专辑")
            assertEquals(Page.Online, page)
            assertTrue(cloudAlbums)
            assistant.command("打开歌单")
            assertEquals(Page.Online, page)
            assertFalse(cloudAlbums)
            assistant.command("打开我喜欢")
            assertEquals(Page.CloudLikes, page)
            assistant.command("打开曲库")
            assertEquals(Page.Online, page)
            assertEquals(queue, player.state.value.queue)
        }

    @Test
    fun visibleDestinationsAndAppearanceUseTheSameLocalIntentsAsClicks() =
        withModel(withFiles = true) {
            val queue = player.state.value.queue
            assistant.command("打开歌曲")
            assertEquals(Page.Library, page)
            assistant.command("打开我喜欢")
            assertEquals(Page.Likes, page)
            assistant.command("打开曲库")
            assertEquals(Page.Library, page)
            assistant.command("打开外观")
            assertEquals(Setting.Appearance, setting)
            assistant.command("切换到深色主题")
            assertEquals(Appearance.Dark, options.appearance)
            assistant.command("切换到跟随系统")
            assertEquals(Appearance.System, options.appearance)
            assistant.command("显示助手入口")
            assertTrue(options.assistantShortcut)
            assistant.command("隐藏助手入口")
            assertFalse(options.assistantShortcut)
            assistant.command("查看本周聆听")
            assertEquals(Page.Stats, page)
            assertEquals(ListeningScale.WEEK, period?.scale)
            assistant.command("查看累计聆听")
            assertNull(period)
            assertEquals(queue, player.state.value.queue)
            assertNull(assistant.confirmation)
        }

    @Test
    fun displayCommandsNeverSortThePlayingQueue() =
        withModel(withFiles = true) {
            val queue = player.state.value.queue
            assistant.command("音乐库按时长排序")
            assertEquals(TrackOrder(TrackField.Duration), order)
            assertEquals(Page.Library, page)
            assertEquals(queue, player.state.value.queue)
            assistant.command("恢复音乐库顺序")
            assertNull(order)
            assistant.command("定位当前歌曲")
            assertEquals(player.state.value.id, locateId)
        }

    @Test
    fun locatingAnUnindexedSongWithoutLocalMusicOpensTheQueue() =
        withModel {
            assistant.command("定位当前歌曲")
            assertEquals(Page.Online, page)
            assertEquals(Panel.Queue, panel)
        }

    @Test
    fun floatingCommandsReuseTheExistingPlayerAndKeepAPathBackToTheMainWindow() =
        withModel {
            val track = player.state.value.id
            assistant.command("打开桌面歌词")
            assertTrue(desktopLyrics)
            assistant.command("放大桌面歌词")
            assertEquals(30, options.captionSize)
            assistant.command("单行桌面歌词")
            assertFalse(options.secondLine)
            assistant.command("取消迷你窗口置顶")
            assertFalse(options.pinned)
            assistant.command("迷你播放器")
            assertTrue(mini)
            assertNull(panel)
            show(Panel.Assistant)
            assertFalse(mini)
            assertTrue(desktopLyrics)
            assistant.command("关闭桌面歌词")
            assertFalse(lyricsLocked || desktopLyrics)
            assertEquals(track, player.state.value.id)
            assertFalse(player.state.value.playing)
        }

    @Test
    fun closingPanelCancelsPendingConfirmationAndPageLookup() =
        withModel {
            val welcome = assistant.reply
            assistant.command("移除队列第二首")
            assertNotNull(assistant.confirmation)
            show(null)
            assistant.confirm()
            assertNull(assistant.confirmation)
            assertEquals(12, player.snapshot.tracks.size)
            show(Panel.Assistant)
            assistant.send("队列")
            show(null)
            delay(30)
            assertEquals(welcome, assistant.reply)
            assertFalse(assistant.busy)
        }

    @Test
    fun queueChangesRequireConfirmationAndCannotBeRetargeted() =
        withModel(withFiles = true) {
            val initial = player.state.value
            assertContains(assistant.command("队列"), "Song 0")
            assertContains(assistant.command("下一页"), "Song 8")
            assertContains(assistant.command("第一首"), "当前页")
            assistant.command("移除队列第二首")
            assertNotNull(assistant.confirmation)
            assertEquals(12, player.snapshot.tracks.size)
            player.edit(2, false, initial)
            player.state.first { it.queueRevision != initial.queueRevision }
            assistant.confirm()
            assertContains(assistant.reply, "已经变化")
            assertEquals("Song 1", player.snapshot.tracks[1].title)
            assertEquals(initial.queue[1], player.snapshot.tracks[1].id)
            assistant.command("撤销队列操作")
            assertNotNull(assistant.confirmation)
            assistant.confirm()
            player.state.first { it.queue.size == 12 }
            assertEquals(initial.queue, player.state.value.queue)
        }

    @Test
    fun localControlsWorkWithoutAnAiKeyAndFavoritesCanBeCancelled() =
        withModel {
            assistant.command("音量 35%")
            assertEquals(.35f, volume)
            assertContains(assistant.command("静音"), "静音")
            assertEquals(0f, volume)
            assistant.command("恢复音量")
            assertEquals(.35f, volume)
            assistant.command("输出切换到 系统默认")
            assertNotNull(assistant.confirmation)
            assistant.cancel()
            assistant.command("音量 200%")
            assertEquals(.35f, volume)
            assertContains(assistant.command("从我喜欢安排 30 分钟，必选「示例曲」"), "必选曲")
            assertNull(assistant.confirmation)
            assistant.command("打开设置")
            assertEquals(Page.Settings, page)
            assistant.command("给这首歌加红心")
            assertNotNull(assistant.confirmation)
            assistant.cancel()
            assertNull(assistant.confirmation)
            assertContains(assistant.command("问 AI 这个词是什么意思"), "模型密钥")
            assertContains(assistant.command("当前播放"), "Song 0")
        }
}
