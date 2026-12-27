package com.longzhousz.ami

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.longzhousz.ami.core.AudioQuality
import com.longzhousz.ami.core.Lyrics
import com.longzhousz.ami.core.Song
import com.longzhousz.ami.core.SongLyrics
import com.longzhousz.ami.core.experience.ExperienceLayout
import com.longzhousz.ami.core.experience.ExperiencePage
import com.longzhousz.ami.playback.PlaybackState
import com.longzhousz.ami.ui.AmiTheme
import com.longzhousz.ami.ui.PlayerActions
import com.longzhousz.ami.ui.PlayerContent
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class LyricsPresentationTest {
    @get:Rule val compose = createComposeRule()
    private val phrases =
        listOf(
            "风从海面吹来",
            "把昨天轻轻翻过",
            "光落在你经过的地方",
            "我们沿着晚风，走向下一场日落",
            "把每个平凡的瞬间，唱成一首温柔的歌",
            "遠い街の灯りが、静かな夜に溶けてゆく",
            "Let the quiet moments carry us home",
            "还有未曾说完的故事",
            "留给明天慢慢听",
            "让这首歌，陪你走远一些",
        )
    private val raw = phrases.mapIndexed { i, text -> "[00:${(i * 6).toString().padStart(2, '0')}.00]$text" }.joinToString("\n")
    private val translations =
        listOf(
            "A breeze arrives from the sea",
            "Gently turn the page on yesterday",
            "Light falls where you have been",
            "Follow the evening breeze into another sunset",
            "Turn the ordinary into a gentle song",
            "远处的灯光，融入安静的夜色",
            "让安静的时光，带我们回家",
            "There are stories still to tell",
            "Listen slowly tomorrow",
            "May this song stay with you",
        )
    private val song =
        Song(
            "presentation",
            "file:///unused",
            folder = "qa",
            title = "光经过的地方",
            artist = "AMI · 听见日常",
            album = "晚风与回声",
            duration = 90000,
            format = "FLAC",
            lyrics = raw,
        )

    @Test fun genuineWordsBrightenWithoutMovingTheLineAndFreezeWithTheClock() {
        val document = SongLyrics("[00:01]风 经过 窗边\n[00:08]下一句", wordTimed = "[1000,6000](1000,2000,0)风 (3000,2000,0)经过 (5000,2000,0)窗边")
        val position = mutableLongStateOf(1000)
        compose.setContent {
            AmiTheme("dark") {
                PlayerContent(
                    song.copy(lyrics = document.original),
                    PlaybackState(position = 1000, duration = 90000),
                    null,
                    false,
                    PlayerActions(),
                    lyricPosition = { position.longValue },
                    preparedLines = document.lines,
                    lyricsPage = remember { mutableStateOf(true) },
                )
            }
        }
        // The clickable lyric row merges descendants for accessibility; inspect the actual text.
        compose.onNodeWithTag("word-timed-lyric", useUnmergedTree = true).assertIsDisplayed()

        fun brightness(): Double {
            val image = compose.onNodeWithTag("word-timed-lyric", useUnmergedTree = true).captureToImage().asAndroidBitmap()
            var sum = 0L
            var count = 0
            for (y in 0 until image.height step 2) {
                for (x in 0 until image.width step 2) {
                    val pixel = image.getPixel(x, y)
                    sum += ((pixel shr 16) and 255) + ((pixel shr 8) and 255) + (pixel and 255)
                    count++
                }
            }
            return sum.toDouble() / count / 3
        }
        val bounds = compose.onNodeWithTag("lyric-0").fetchSemanticsNode().boundsInRoot
        val dim = brightness()
        compose.runOnIdle { position.longValue = 6800 }
        val bright = brightness()
        assertTrue("Real word timing must change the visible text", bright > dim + 2)
        assertEquals(bounds, compose.onNodeWithTag("lyric-0").fetchSemanticsNode().boundsInRoot)
        compose.mainClock.advanceTimeBy(2000)
        assertEquals("A frozen playback clock must not keep animating words", bright, brightness(), .5)
        compose.runOnIdle { position.longValue = 4000 }
        screenshot("lyrics-word-timing")
    }

    @Test fun bilingualLyricsFollowSeekAndRespectManualBrowsing() {
        val position = mutableLongStateOf(13000)
        var sought = -1L
        compose.setContent {
            AmiTheme("light") {
                PlayerContent(
                    song,
                    PlaybackState(position = position.longValue, duration = 90000),
                    translations,
                    false,
                    PlayerActions(seek = {
                        sought = it
                        position.longValue = it
                    }),
                    lyricsPage = remember { mutableStateOf(true) },
                )
            }
        }
        compose.onNodeWithTag("lyric-2").assertIsSelected().assertIsDisplayed()
        compose.onNodeWithText(translations[2]).assertIsDisplayed()
        assertAnchored(2)
        screenshot("lyrics-immersive")
        compose.onNodeWithTag("lyric-3").performClick()
        compose.runOnIdle { assertEquals(18000, sought) }
        compose.onNodeWithTag("lyric-3").assertIsSelected()
        compose.onNodeWithTag("lyrics-list").performTouchInput { swipeUp() }
        compose.onNodeWithText("回到当前句").assertIsDisplayed()
        compose.runOnIdle { position.longValue = 6000 }
        compose.onNodeWithText("回到当前句").assertIsDisplayed().performClick()
        compose.onNodeWithTag("lyric-1").assertIsSelected().assertIsDisplayed()
        assertAnchored(1)
        compose.onNodeWithContentDescription("隐藏译文").performClick()
        compose.onNodeWithText(translations[1]).assertDoesNotExist()
        compose.onNodeWithTag("lyric-1").assertIsDisplayed()
        compose.onNodeWithContentDescription("切换到封面").performClick()
        compose.onNodeWithTag("player-cover").assertIsDisplayed()
        compose.onNodeWithContentDescription("切换到歌词").performClick()
        compose.onNodeWithTag("lyric-1").assertIsDisplayed()
        compose.onNodeWithTag("playback-seek").performSemanticsAction(SemanticsActions.SetProgress) { it(42000f) }
        compose.runOnIdle { assertEquals(42000, sought) }
        compose.onNodeWithTag("lyric-7").assertIsSelected().assertIsDisplayed()
    }

    @Test fun translationDefaultsToNeteaseAndLongPressCanChooseAi() {
        var displayed by mutableStateOf<List<String>?>(null)
        var busy by mutableStateOf(false)
        var aiCalls = 0
        var neteaseCalls = 0
        compose.setContent {
            AmiTheme("dark") {
                PlayerContent(
                    song,
                    PlaybackState(position = 0, duration = 90000),
                    displayed,
                    busy,
                    PlayerActions(
                        translate = {
                            aiCalls++
                            displayed = translations
                        },
                        neteaseTranslation = {
                            neteaseCalls++
                            displayed = listOf("网易云的译文") + translations.drop(1)
                        },
                    ),
                    lyricsPage = remember { mutableStateOf(true) },
                )
            }
        }
        compose.onNodeWithContentDescription("翻译歌词").performClick()
        compose.onNodeWithText("网易云的译文").assertIsDisplayed()
        assertEquals(1, neteaseCalls)
        assertEquals(0, aiCalls)
        compose.onNodeWithContentDescription("隐藏译文").performTouchInput { longClick() }
        compose.onNodeWithText("AI 智能翻译").assertIsDisplayed()
        screenshot("translation-sources", system = true)
        compose.onNodeWithText("AI 智能翻译").performClick()
        compose.onNodeWithText(translations.first()).assertIsDisplayed()
        assertEquals(1, aiCalls)
        compose.runOnIdle { busy = true }
        compose.onNodeWithContentDescription("隐藏译文").performTouchInput { longClick() }
        compose.onNodeWithText("AI 智能翻译").assertIsNotEnabled()
        compose.onNodeWithText("网易云译文").performClick()
        assertEquals(2, neteaseCalls)
    }

    @Test fun choosingNeteaseFromTheCoverOpensTheLyricPage() {
        var displayed by mutableStateOf<List<String>?>(null)
        compose.setContent {
            AmiTheme("dark") {
                PlayerContent(
                    song,
                    PlaybackState(position = 0, duration = 90000),
                    displayed,
                    false,
                    PlayerActions(neteaseTranslation = { displayed = listOf("网易云的译文") + translations.drop(1) }),
                    lyricsPage = remember { mutableStateOf(false) },
                )
            }
        }
        compose.onNodeWithTag("player-cover").assertIsDisplayed()
        compose.onNodeWithContentDescription("翻译歌词").performTouchInput { longClick() }
        compose.onNodeWithText("网易云译文").performClick()
        compose.onNodeWithText("网易云的译文").assertIsDisplayed()
    }

    @Test fun narrowScreenAndLargeFontsKeepLongLyricsAndControlsReadable() {
        val longLine = "我们沿着晚风，把每一个平凡的瞬间，慢慢唱成一首温柔的歌。"
        val largeSong = song.copy(lyrics = "[00:00.00]$longLine\n[00:30.00]还有未曾说完的故事")
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, 1.5f)) {
                AmiTheme("dark") {
                    Box(Modifier.width(320.dp).fillMaxHeight()) {
                        PlayerContent(
                            largeSong,
                            PlaybackState(
                                position = 1000,
                                duration = 90000,
                            ),
                            listOf("Let all the ordinary moments become a gentle song.", ""),
                            false,
                            PlayerActions(),
                            lyricsPage =
                                remember {
                                    mutableStateOf(true)
                                },
                        )
                    }
                }
            }
        }
        val layouts = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText(longLine, useUnmergedTree = true).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        assertTrue("Long text must wrap rather than truncate", layouts.single().lineCount >= 3)
        assertFalse(layouts.single().didOverflowHeight)
        assertFalse(layouts.single().didOverflowWidth)
        compose.onNodeWithContentDescription("播放").assertIsDisplayed()
        compose.onNodeWithContentDescription("播放队列").assertIsDisplayed()
        compose.onNodeWithContentDescription("隐藏译文").assertIsDisplayed()
        screenshot("lyrics-large-font")
    }

    @Test fun seekingWhileBrowsingFollowsTheNewLineBeforeThePlayerAcknowledgesIt() {
        val position = mutableLongStateOf(13000)
        var requested = -1L
        compose.setContent {
            AmiTheme("dark") {
                PlayerContent(
                    song,
                    PlaybackState(duration = 90000),
                    null,
                    false,
                    PlayerActions(seek = { requested = it }),
                    lyricPosition = { position.longValue },
                    lyricsPage = remember { mutableStateOf(true) },
                )
            }
        }
        compose.onNodeWithTag("lyrics-list").performTouchInput { swipeUp() }
        compose.onNodeWithText("回到当前句").assertIsDisplayed()
        compose.mainClock.autoAdvance = false
        compose.onNodeWithTag("playback-seek").performSemanticsAction(SemanticsActions.SetProgress) { it(42000f) }
        compose.mainClock.advanceTimeBy(600)
        assertEquals(42000L, requested)
        compose.onNodeWithTag("lyric-7").assertIsSelected().assertIsDisplayed()
        compose.onNodeWithText("回到当前句").assertDoesNotExist()
        // A late, unrelated position must not pull the viewport back to the old verse.
        compose.runOnIdle { position.longValue = 18000 }
        compose.mainClock.advanceTimeBy(300)
        compose.onNodeWithTag("lyric-7").assertIsSelected()
        compose.runOnIdle { position.longValue = 42000 }
        compose.mainClock.autoAdvance = true
        compose.onNodeWithTag("lyric-7").assertIsSelected().assertIsDisplayed()
    }

    @Test fun untimedLyricsStayReadableWithoutFalseHighlightOrSeek() {
        val credit = """{"t":-1,"c":[{"tx":"作词: "},{"tx":"词作者"}]}"""
        val plain = song.copy(lyrics = "$credit\n这是一段没有时间轴的歌词\n可以从容地阅读")
        compose.setContent {
            AmiTheme("light") { PlayerContent(plain, PlaybackState(), null, false, PlayerActions(), lyricsPage = remember { mutableStateOf(true) }) }
        }
        compose.onNodeWithTag("lyric-0").assertIsNotSelected().assertIsNotEnabled()
        compose.onNodeWithText("作词: 词作者").assertIsDisplayed()
        compose.onNodeWithText(credit).assertDoesNotExist()
        compose.onNodeWithText("暂无时间轴 · 可自由滚动阅读").assertIsDisplayed()
        screenshot("lyrics-untimed")
    }

    @Test fun playerFindsRepeatedLyricsAndSeeksOnlyTheTappedLine() {
        val stage = song.copy(lyrics = "[00:01]北岸起点\n[00:07]第二段\n[00:36.500]再次到北岸\n北岸没有时间轴")
        val lines = Lyrics.parse(stage.lyrics)
        val seeks = mutableListOf<Long>()
        val position = mutableLongStateOf(7100)
        compose.setContent {
            AmiTheme("dark") {
                PlayerContent(
                    stage,
                    PlaybackState(duration = 90000),
                    null,
                    false,
                    PlayerActions(seek = {
                        seeks += it
                        position.longValue = it
                    }),
                    lyricPosition = { position.longValue },
                    preparedLines = lines,
                )
            }
        }
        compose.onNodeWithContentDescription("歌词选项").performClick()
        compose.onNodeWithText("查找本曲歌词").assertIsDisplayed().performClick()
        val input = compose.onNodeWithTag("lyric-search-input")
        input.performTextInput("不存在")
        compose.waitUntil(5000) { compose.onAllNodesWithText("本曲没有匹配的歌词").fetchSemanticsNodes().isNotEmpty() }
        input.performTextReplacement("北岸")
        compose.waitUntil(5000) { compose.onAllNodesWithText("找到 2 处").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("lyric-hit-0").assert(hasText("0:01"))
        compose.onNodeWithTag("lyric-hit-3").assertDoesNotExist()
        compose.runOnIdle { assertTrue(seeks.isEmpty()) }
        compose.onNodeWithTag("lyric-hit-2").assert(hasText("0:36")).performClick()
        compose.onNodeWithTag("lyric-search-surface").assertDoesNotExist()
        compose.onNodeWithTag("lyric-2").assertIsSelected().assertIsDisplayed()
        compose.runOnIdle { assertEquals(listOf(36_500L), seeks) }
    }

    @Test fun lyricSearchIsDismissedWhenTheSongOrVisibleControlsChange() {
        var track by mutableStateOf(song)
        val lines = Lyrics.parse(song.lyrics)
        val defaults = ExperienceLayout()
        var layout by mutableStateOf(defaults)
        val seeks = mutableListOf<Long>()
        compose.setContent {
            AmiTheme("dark") {
                PlayerContent(track, PlaybackState(), null, false, PlayerActions(seek = { seeks += it }), preparedLines = lines, layout = layout)
            }
        }

        fun openSearch() {
            compose.onNodeWithContentDescription("歌词选项").performClick()
            compose.onNodeWithText("查找本曲歌词").performClick()
            compose.onNodeWithTag("lyric-search-input").performTextInput("风")
            compose.onNodeWithTag("lyric-search-surface").assertIsDisplayed()
        }
        openSearch()
        compose.runOnIdle { track = song.copy(id = "other-track") }
        compose.onNodeWithTag("lyric-search-surface").assertDoesNotExist()
        for (control in listOf("player_content", "player_lyrics", "player_more")) {
            openSearch()
            compose.runOnIdle {
                layout = ExperienceLayout(pages = mapOf(ExperiencePage.SHELL to defaults.shell.filterNot { it.type == control }))
            }
            compose.onNodeWithTag("lyric-search-surface").assertDoesNotExist()
            compose.runOnIdle { layout = defaults }
            compose.onNodeWithTag("lyric-search-surface").assertDoesNotExist()
        }
        compose.runOnIdle { assertTrue(seeks.isEmpty()) }
    }

    @Test fun cloudPlayerUsesIconsAndShowsTheCurrentSourceQualityInItsMenu() {
        val quality = mutableStateOf<AudioQuality?>(null)
        compose.setContent {
            AmiTheme("dark") {
                PlayerContent(
                    song.copy(
                        id = "netease:123",
                        uri = "ami-cloud://song/123",
                    ),
                    PlaybackState(buffering = quality.value == null),
                    null,
                    false,
                    PlayerActions(),
                    audioQuality = { quality.value },
                    lyricsPage =
                        remember {
                            mutableStateOf(true)
                        },
                )
            }
        }
        compose.onNodeWithText("封面").assertDoesNotExist()
        compose.onNodeWithText("翻译").assertDoesNotExist()
        compose.onNodeWithText("队列").assertDoesNotExist()
        compose.onNodeWithContentDescription("切换到封面").assertIsDisplayed()
        compose.onNodeWithContentDescription("翻译歌词").assertIsDisplayed()
        compose.onNodeWithContentDescription("播放队列").assertIsDisplayed()
        compose.onNodeWithContentDescription("歌词选项").performClick()
        compose.onNodeWithText("正在获取音质信息…").assertIsDisplayed().assertHasNoClickAction()
        val resolved = AudioQuality("netease:123", "lossless", "flac", 986000)
        compose.runOnIdle { quality.value = resolved }
        compose.onNodeWithText("当前音质").assertIsDisplayed().assertHasNoClickAction()
        compose.onNodeWithText("无损 · FLAC · 986 kbps").assertIsDisplayed()
        compose.onNodeWithText("已自动选择最高可用音质").assertIsDisplayed()
        compose.onNodeWithText("正在获取音质信息…").assertDoesNotExist()
        compose.runOnIdle { quality.value = resolved.copy(cached = true) }
        compose.onNodeWithText("来自常听歌曲缓存").assertIsDisplayed()
        compose.onNodeWithText("已自动选择最高可用音质").assertDoesNotExist()
        compose.runOnIdle { quality.value = resolved.copy(id = "netease:other") }
        compose.onNodeWithText("暂不可知").assertIsDisplayed()
        compose.onNodeWithText("无损 · FLAC · 986 kbps").assertDoesNotExist()
    }

    @Test fun localQualityIsReadOnlyAndLeavesTheLyricsActionAvailable() {
        var importRequested = false
        compose.setContent {
            AmiTheme("dark") {
                PlayerContent(song, PlaybackState(), null, false, PlayerActions(lyricFile = { importRequested = true }))
            }
        }
        compose.onNodeWithContentDescription("歌词选项").performClick()
        compose.onNodeWithText("FLAC · 本地文件").assertIsDisplayed().assertHasNoClickAction()
        compose.onNodeWithText("已自动选择最高可用音质").assertDoesNotExist()
        compose.onNodeWithText("为这首歌导入歌词").assertIsDisplayed().performClick()
        assertTrue(importRequested)
    }

    private fun assertAnchored(index: Int) {
        compose.waitForIdle()
        val stage = compose.onNodeWithTag("lyrics-stage").fetchSemanticsNode().boundsInRoot
        val line = compose.onNodeWithTag("lyric-$index").fetchSemanticsNode().boundsInRoot
        assertTrue("Active paragraph must be inside the reading viewport", line.top >= stage.top && line.top < stage.top + stage.height * .5f)
    }

    private fun screenshot(
        name: String,
        system: Boolean = false,
    ) {
        compose.waitForIdle()
        val bitmap = if (system) requireNotNull(InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()) else compose.onRoot().captureToImage().asAndroidBitmap()
        val directory = File(InstrumentationRegistry.getInstrumentation().targetContext.filesDir, "qa").apply { mkdirs() }
        File(directory, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
