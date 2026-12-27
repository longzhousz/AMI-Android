package com.longzhousz.ami.desktop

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

    private fun withModel(action: suspend DesktopModel.() -> Unit) =
        runBlocking {
            withContext(Dispatchers.Main) {
                val model = DesktopModel(temporary.newFolder())
                try {
                    withTimeout(15_000) {
                        while (model.busy) delay(10)
                        val songs = List(12) { Song("id$it", "fixture", folder = "", title = "Song $it", duration = 8_000) }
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
        withModel {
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
    fun displayCommandsNeverSortThePlayingQueue() =
        withModel {
            val queue = player.state.value.queue
            assistant.command("音乐库按时长排序")
            assertEquals(TrackOrder(TrackField.Duration), order)
            assertEquals(Page.Library, page)
            assertEquals(queue, player.state.value.queue)
            assistant.command("恢复音乐库顺序")
            assertNull(order)
            assistant.command("定位当前歌曲")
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
            assertEquals(12, player.queue.value.size)
            show(Panel.Assistant)
            assistant.send("队列")
            show(null)
            delay(30)
            assertEquals(welcome, assistant.reply)
            assertFalse(assistant.busy)
        }

    @Test
    fun queueChangesRequireConfirmationAndCannotBeRetargeted() =
        withModel {
            val initial = player.state.value
            assertContains(assistant.command("队列"), "Song 0")
            assertContains(assistant.command("下一页"), "Song 8")
            assertContains(assistant.command("第一首"), "当前页")
            assistant.command("移除队列第二首")
            assertNotNull(assistant.confirmation)
            assertEquals(12, player.queue.value.size)
            player.edit(2, false, initial)
            player.state.first { it.queueRevision != initial.queueRevision }
            assistant.confirm()
            assertContains(assistant.reply, "已经变化")
            assertEquals("id1", player.queue.value[1].id)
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
