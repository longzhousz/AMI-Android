package com.longzhousz.ami

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.longzhousz.ami.core.LyricLine
import com.longzhousz.ami.core.Song
import com.longzhousz.ami.core.durationLabel
import com.longzhousz.ami.playback.PlayMode
import com.longzhousz.ami.playback.PlaybackState
import com.longzhousz.ami.ui.AmiTheme
import com.longzhousz.ami.ui.LocalVisualsActive
import com.longzhousz.ami.ui.PlayerActions
import com.longzhousz.ami.ui.PlayerContent
import com.longzhousz.ami.ui.PlayerSheet
import com.longzhousz.ami.ui.PlayerTimeline
import com.longzhousz.ami.ui.rememberPlaybackClock
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PlayerMotionTest {
    @get:Rule val compose = createComposeRule()

    @Test fun playbackClockSleepsUnderTheQueueAndResumesAtTheLivePosition() {
        var visible by mutableStateOf(true)
        var playback by mutableStateOf(PlaybackState(id = "a", position = 100, advancing = true))
        var livePosition = 510L
        var reads = 0
        lateinit var clock: LongState
        compose.mainClock.autoAdvance = false
        compose.setContent {
            CompositionLocalProvider(LocalVisualsActive provides visible) {
                clock =
                    rememberPlaybackClock(playback) {
                        reads++
                        livePosition
                    }
            }
        }
        compose.mainClock.advanceTimeBy(96)
        compose.runOnIdle {
            assertEquals(510L, clock.longValue)
            assertTrue(reads > 1)
            visible = false
        }
        compose.mainClock.advanceTimeBy(64)
        val hiddenReads =
            compose.runOnIdle {
                livePosition = 16_200L
                reads
            }
        compose.mainClock.advanceTimeBy(800)
        compose.runOnIdle {
            assertEquals(hiddenReads, reads)
            visible = true
        }
        compose.mainClock.advanceTimeBy(64)
        compose.runOnIdle {
            assertEquals(16_200L, clock.longValue)
            playback = PlaybackState(id = "b", advancing = false)
            livePosition = 802L
        }
        compose.mainClock.advanceTimeBy(64)
        val pausedReads =
            compose.runOnIdle {
                assertEquals(802L, clock.longValue)
                reads
            }
        compose.mainClock.advanceTimeBy(800)
        compose.runOnIdle { assertEquals(pausedReads, reads) }
        compose.mainClock.autoAdvance = true
    }

    @Test fun playbackDiagnosticsAreOnlyExposedOnFailureAndCopiedAfterExplicitTap() {
        val report = "song=1234\nandroid/jyeffect: api=200 source=404 url=none trial=false"
        val context =
            androidx.test.platform.app.InstrumentationRegistry
                .getInstrumentation()
                .targetContext
        var failed by mutableStateOf(false)
        val song = Song("netease:1234", "ami-cloud://song/1234", folder = "qa", title = "音源诊断", duration = 90000)
        compose.setContent {
            AmiTheme("dark") {
                PlayerContent(
                    song,
                    PlaybackState(),
                    null,
                    false,
                    PlayerActions(
                        diagnose =
                            if (failed) {
                                {
                                    com.longzhousz.ami.ui
                                        .copyPlaybackDiagnostics(context, report)
                                }
                            } else {
                                null
                            },
                    ),
                )
            }
        }
        compose.onNodeWithContentDescription("歌词选项").performClick()
        compose.onNodeWithText("复制播放诊断").assertDoesNotExist()
        androidx.test.espresso.Espresso
            .pressBack()
        compose.runOnIdle { failed = true }
        compose.onNodeWithContentDescription("歌词选项").performClick()
        compose.onNodeWithText("复制播放诊断").assertIsDisplayed().performClick()
        compose.runOnIdle {
            val text =
                context
                    .getSystemService(android.content.ClipboardManager::class.java)
                    .primaryClip!!
                    .getItemAt(0)
                    .text
                    .toString()
            assertTrue(text.contains(report))
            assertTrue(text.contains("AMI "))
            assertTrue(text.contains("Android "))
            assertFalse(text.contains("MUSIC_U"))
            assertFalse(text.contains("https://"))
        }
    }

    @Test fun transportHasOneModeMenuWithFourNamedChoicesAndOneQueueEntry() {
        var playback by mutableStateOf(PlaybackState())
        var queues = 0
        val song = Song("transport", "file:///unused", folder = "qa", title = "控制与留白", duration = 90000)
        compose.setContent {
            AmiTheme("dark") {
                PlayerContent(
                    song,
                    playback,
                    null,
                    false,
                    PlayerActions(mode = { playback = playback.copy(repeat = it.repeat, shuffle = it.shuffle) }, queue = { queues++ }),
                )
            }
        }
        compose.onAllNodesWithContentDescription("播放队列").assertCountEquals(1)
        compose.onNodeWithContentDescription("开启随机播放").assertDoesNotExist()
        for (mode in PlayMode.entries) {
            val current = PlayMode.from(playback.shuffle, playback.repeat)
            compose.onNodeWithContentDescription("播放模式：${current.label}").performClick()
            PlayMode.entries.forEach { compose.onNodeWithText(it.label).assertIsDisplayed() }
            compose.onNodeWithText("顺序播放").assertDoesNotExist()
            compose.onNodeWithText("播完队列后停止").assertDoesNotExist()
            compose.onNodeWithText("播完队列后从头继续").assertDoesNotExist()
            compose.onNodeWithText(mode.label).performClick()
            compose.onNodeWithContentDescription("播放模式：${mode.label}").assertIsDisplayed()
        }
        val play = compose.onNodeWithContentDescription("播放").fetchSemanticsNode().boundsInRoot
        val row = compose.onNodeWithTag("player-transport").fetchSemanticsNode().boundsInRoot
        assertEquals("Primary playback control remains centered", row.center.x, play.center.x, 2f)
        compose.onNodeWithContentDescription("播放队列").performClick()
        compose.runOnIdle { assertEquals(1, queues) }
    }

    private fun sheet(
        visible: MutableState<Boolean>,
        onDismiss: () -> Unit = {},
    ) {
        compose.setContent {
            AmiTheme("dark") {
                Box(Modifier.fillMaxSize()) {
                    if (visible.value) {
                        PlayerSheet(null, {
                            visible.value = false
                            onDismiss()
                        }) { close, drag ->
                            Column(Modifier.fillMaxSize().background(Color.DarkGray)) {
                                Box(
                                    Modifier
                                        .fillMaxWidth()
                                        .height(160.dp)
                                        .then(drag)
                                        .testTag("test-drag-handle"),
                                )
                                TextButton(close) { Text("收起") }
                            }
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
    }

    @Test fun shortSlowDragFollowsTheFingerAndSpringsBack() {
        var dismissed = 0
        sheet(mutableStateOf(true)) { dismissed++ }
        val start =
            compose
                .onNodeWithTag("player-sheet")
                .fetchSemanticsNode()
                .boundsInRoot.top
        compose.onNodeWithTag("test-drag-handle").performTouchInput {
            down(center)
            moveBy(Offset(0f, 80f), delayMillis = 300)
        }
        val dragged =
            compose
                .onNodeWithTag("player-sheet")
                .fetchSemanticsNode()
                .boundsInRoot.top
        assertTrue("The surface must move before the finger is released", dragged > start + 40f)
        compose.onNodeWithTag("test-drag-handle").performTouchInput {
            advanceEventTime(400)
            up()
        }
        compose.waitForIdle()
        assertEquals(
            start,
            compose
                .onNodeWithTag("player-sheet")
                .fetchSemanticsNode()
                .boundsInRoot.top,
            1f,
        )
        assertEquals(0, dismissed)
    }

    @Test fun reversingALongDragKeepsThePlayerOpen() {
        var dismissed = 0
        sheet(mutableStateOf(true)) { dismissed++ }
        val start =
            compose
                .onNodeWithTag("player-sheet")
                .fetchSemanticsNode()
                .boundsInRoot.top
        compose.onNodeWithTag("test-drag-handle").performTouchInput {
            down(center)
            moveBy(Offset(0f, 300f), delayMillis = 250)
        }
        assertTrue(
            compose
                .onNodeWithTag("player-sheet")
                .fetchSemanticsNode()
                .boundsInRoot.top > start + 200f,
        )
        compose.onNodeWithTag("test-drag-handle").performTouchInput {
            moveBy(Offset(0f, -290f), delayMillis = 250)
            advanceEventTime(400)
            up()
        }
        compose.waitForIdle()
        assertEquals(
            start,
            compose
                .onNodeWithTag("player-sheet")
                .fetchSemanticsNode()
                .boundsInRoot.top,
            1f,
        )
        assertEquals(0, dismissed)
    }

    @Test fun downwardFlingDismissesOnceAndThePlayerCanReopen() {
        val visible = mutableStateOf(true)
        var dismissed = 0
        sheet(visible) { dismissed++ }
        compose.onNodeWithTag("test-drag-handle").performTouchInput {
            swipe(center, Offset(centerX, height + 400f), durationMillis = 250)
        }
        compose.onNodeWithTag("player-sheet").assertDoesNotExist()
        assertEquals(1, dismissed)
        compose.runOnIdle { visible.value = true }
        compose.onNodeWithTag("player-sheet").assertIsDisplayed()
        compose.onNodeWithText("收起").performClick()
        compose.onNodeWithTag("player-sheet").assertDoesNotExist()
        assertEquals(2, dismissed)
    }

    @Test fun catchingTheClosingAnimationAndDraggingUpCancelsDismissal() {
        var dismissed = 0
        sheet(mutableStateOf(true)) { dismissed++ }
        compose.mainClock.autoAdvance = false
        compose.onNodeWithText("收起").performClick()
        compose.mainClock.advanceTimeBy(64)
        val closingTop =
            compose
                .onNodeWithTag("player-sheet")
                .fetchSemanticsNode()
                .boundsInRoot.top
        assertTrue("The closing animation must still be in flight", closingTop > 0f)
        compose.onNodeWithTag("test-drag-handle").performTouchInput {
            down(center)
            moveBy(Offset(0f, -closingTop - 20f), delayMillis = 200)
            advanceEventTime(400)
            up()
        }
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        compose.onNodeWithTag("player-sheet").assertIsDisplayed()
        assertEquals(
            0f,
            compose
                .onNodeWithTag("player-sheet")
                .fetchSemanticsNode()
                .boundsInRoot.top,
            1f,
        )
        assertEquals(0, dismissed)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun seekLensWidensOnStationaryContactAndPreservesKeyboardAndScreenReaderActions() {
        var position by mutableLongStateOf(5000L)
        compose.setContent { AmiTheme("dark") { PlayerTimeline("lens", 10000, false, { position }, { position = it }) } }
        val slider = compose.onNodeWithTag("playback-seek")
        val lens = compose.onNodeWithTag("playback-seek-lens", useUnmergedTree = true)
        val resting = lens.fetchSemanticsNode().boundsInRoot
        slider.performTouchInput { down(center) }
        compose.waitForIdle()
        val held = lens.fetchSemanticsNode().boundsInRoot
        assertTrue("Holding the thumb opens a wide lens", held.width > resting.width * 2f)
        assertEquals(resting.center.x, held.center.x, 1f)
        slider.performTouchInput { up() }
        compose.waitForIdle()
        assertEquals(resting.width, lens.fetchSemanticsNode().boundsInRoot.width, 1f)
        slider.performSemanticsAction(SemanticsActions.SetProgress) { it(4000f) }
        compose.runOnIdle { assertEquals(4000L, position) }
        slider.performSemanticsAction(SemanticsActions.RequestFocus)
        slider.performKeyInput { pressKey(Key.DirectionRight) }
        compose.runOnIdle { assertEquals(4100L, position) }
    }

    @Test fun longTrackUpdatesItsTimeWithinOnePixelAndExposesTheLivePositionOnFocus() {
        val position = mutableLongStateOf(900L)
        compose.setContent {
            AmiTheme("dark") {
                PlayerTimeline("long-track", 3_600_000L, false, { position.longValue }, {})
            }
        }
        val slider = compose.onNodeWithTag("playback-seek")
        compose.onNodeWithText("0:00").assertIsDisplayed()
        compose.runOnIdle { position.longValue = 1_001L }
        compose.onNodeWithText("0:01").assertIsDisplayed()
        compose.runOnIdle { position.longValue = 1_125L }
        slider.performSemanticsAction(SemanticsActions.RequestFocus)
        val progress = slider.fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo]
        assertEquals(1_125f, progress.current, 0f)
        compose.runOnIdle { position.longValue = 0L }
        compose.onNodeWithText("0:00").assertIsDisplayed()
    }

    @Test fun accessibleSeekStepsReadTheLatestPositionAndStayInsideTheTrack() {
        var position by mutableLongStateOf(20_000L)
        var enabled by mutableStateOf(true)
        compose.setContent {
            AmiTheme("dark") {
                PlayerTimeline("steps", 60_000L, false, { position }, { position = it }, seekEnabled = enabled)
            }
        }
        val slider = compose.onNodeWithTag("playback-seek")
        val steps = slider.fetchSemanticsNode().config[SemanticsActions.CustomActions]
        val back = steps.single { it.label == "后退 15 秒" }
        val forward = steps.single { it.label == "快进 15 秒" }
        compose.runOnIdle {
            position = 47_230L
            assertTrue(forward.action())
            assertEquals(59_999L, position)
            assertTrue(back.action())
            assertEquals(44_999L, position)
            position = 42L
            assertTrue(back.action())
            assertEquals(0L, position)
            enabled = false
        }
        slider.assertIsNotEnabled().assert(SemanticsMatcher.keyNotDefined(SemanticsActions.CustomActions))
    }

    @Test fun accessibilityMovesByTimedLineWithoutRepeatingAnIdenticalTimestamp() {
        var position by mutableLongStateOf(0L)
        var lines by mutableStateOf(listOf(LyricLine(1500L, "第一句"), LyricLine(1500L, "同一时间"), LyricLine(4600L, "下一句")))
        compose.setContent {
            AmiTheme("dark") {
                PlayerTimeline("lyric-steps", 8000L, false, { position }, { position = it }, previewLines = lines)
            }
        }
        val slider = compose.onNodeWithTag("playback-seek")
        val steps = slider.fetchSemanticsNode().config[SemanticsActions.CustomActions]
        val previous = steps.single { it.label == "上一句歌词" }
        val next = steps.single { it.label == "下一句歌词" }
        compose.runOnIdle {
            assertTrue(next.action())
            assertEquals(1500L, position)
            assertTrue(next.action())
            assertEquals(4600L, position)
            assertFalse(next.action())
            assertTrue(previous.action())
            assertEquals(1500L, position)
            assertFalse(previous.action())
            lines = listOf(LyricLine(null, "没有时间"))
        }
        assertEquals(2, slider.fetchSemanticsNode().config[SemanticsActions.CustomActions].size)
    }

    @Test fun interruptedScrubDoesNotSeekAReplacementOrAnotherCopyOfTheSameSong() {
        var playing by mutableIntStateOf(0)
        val ids = listOf("first", "second", "second")
        val seeks = mutableListOf<Int>()
        compose.setContent {
            val index = playing
            val id = ids[index]
            val song = Song(id, "file:///unused", folder = "qa", title = id, duration = 90_000L)
            AmiTheme("dark") {
                PlayerContent(
                    song,
                    PlaybackState(id = id, currentIndex = index, queue = ids, duration = song.duration),
                    null,
                    false,
                    PlayerActions(seek = { seeks += index }),
                    lyricPosition = { 2_000L },
                )
            }
        }
        val slider = compose.onNodeWithTag("playback-seek")
        for (next in 1..2) {
            slider.performTouchInput {
                down(Offset(width * .25f, centerY))
                moveTo(Offset(width * .66f, centerY), delayMillis = 180)
            }
            assertTrue(slider.fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].current > 40_000f)
            compose.runOnIdle { playing = next }
            slider.performTouchInput {
                moveTo(Offset(width * .89f, centerY), delayMillis = 220)
                up()
            }
            compose.runOnIdle { assertEquals(emptyList<Int>(), seeks) }
            assertEquals(2_000f, slider.fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].current, 0f)
        }
        slider.performTouchInput { click(Offset(width * .4f, centerY)) }
        compose.runOnIdle { assertEquals(listOf(2), seeks) }
    }

    @Test fun cancellingAScrubClearsItsPreviewWithoutSeeking() {
        val seeks = mutableListOf<Long>()
        compose.setContent {
            AmiTheme("dark") {
                PlayerTimeline("song", 90_000L, false, { 2_000L }, { seeks += it })
            }
        }
        val slider = compose.onNodeWithTag("playback-seek")
        slider.performTouchInput {
            down(Offset(width * .25f, centerY))
            moveTo(Offset(width * .75f, centerY), delayMillis = 180)
        }
        assertTrue(slider.fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].current > 50_000f)
        slider.performTouchInput { cancel() }
        compose.runOnIdle { assertEquals(emptyList<Long>(), seeks) }
        assertEquals(2_000f, slider.fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].current, 0f)
        slider.performTouchInput { click(Offset(width * .4f, centerY)) }
        compose.runOnIdle { assertEquals(1, seeks.size) }
    }

    @Test fun scrubbingKeepsTheThumbUnderTheFingerAndSeeksOnlyOnRelease() {
        val position = mutableLongStateOf(1000)
        var seeks = 0
        var target = 0L
        val song = Song("scrub", "file:///unused", folder = "qa", title = "拖动进度", duration = 90000)
        compose.setContent {
            AmiTheme("dark") {
                PlayerContent(
                    song,
                    PlaybackState(duration = 90000),
                    null,
                    false,
                    PlayerActions(seek = {
                        seeks++
                        target = it
                    }),
                    lyricPosition = { position.longValue },
                    preparedLines = listOf(LyricLine(50_000, "目标句"), LyricLine(null, "未定时")),
                )
            }
        }
        compose.onNodeWithTag("playback-seek").performTouchInput {
            down(Offset(width * .25f, centerY))
            moveTo(Offset(width * .75f, centerY), delayMillis = 200)
        }
        compose.runOnIdle {
            position.longValue = 5000
            assertEquals(0, seeks)
        }
        val dragged =
            compose
                .onNodeWithTag("playback-seek")
                .fetchSemanticsNode()
                .config[SemanticsProperties.ProgressBarRangeInfo]
                .current
        assertTrue("A playback tick must not override the user's preview", dragged > 50000f)
        val preview = hasText("+" + durationLabel(dragged.toLong() - 1000), substring = true) and hasText("目标句", substring = true)
        compose.onNode(preview).assertIsDisplayed()
        compose.onNodeWithTag("playback-seek").performTouchInput { up() }
        compose.onNode(preview).assertDoesNotExist()
        compose.runOnIdle {
            assertEquals(1, seeks)
            assertTrue(target > 50000)
        }
    }

    @Test fun repeatedCloseRequestsDismissThePanelOnlyOnce() {
        val visible = mutableStateOf(true)
        var dismissals = 0
        sheet(visible) { dismissals++ }
        compose.mainClock.autoAdvance = false
        compose.onNodeWithText("收起").performClick()
        compose.onNodeWithText("收起").performClick()
        compose.mainClock.advanceTimeBy(2000)
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        assertEquals(1, dismissals)
        compose.onNodeWithTag("player-sheet").assertDoesNotExist()
    }

    @Test fun anEarlierSeekAcknowledgementCannotMoveTheNewPreviewBack() {
        val position = mutableLongStateOf(1000)
        val requests = mutableListOf<Long>()
        val song = Song("rapid-seek", "file:///unused", folder = "qa", title = "Rapid seek", duration = 90000)
        compose.setContent {
            AmiTheme("dark") {
                PlayerContent(
                    song,
                    PlaybackState(duration = 90000),
                    null,
                    false,
                    PlayerActions(seek = { requests += it }),
                    lyricPosition = { position.longValue },
                )
            }
        }
        compose.onNodeWithTag("playback-seek").performTouchInput { click(Offset(width * .75f, centerY)) }
        compose.onNodeWithTag("playback-seek").performTouchInput { click(Offset(width * .30f, centerY)) }
        assertEquals(2, requests.size)
        compose.runOnIdle { position.longValue = requests[0] }
        val progress = compose.onNodeWithTag("playback-seek").fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo]
        assertEquals(requests[1].toFloat(), progress.current, 1000f)
        compose.runOnIdle { position.longValue = requests[1] }
        assertEquals(
            requests[1].toFloat(),
            compose
                .onNodeWithTag("playback-seek")
                .fetchSemanticsNode()
                .config[SemanticsProperties.ProgressBarRangeInfo]
                .current,
            1000f,
        )
    }
}
