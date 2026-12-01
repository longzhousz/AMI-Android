package com.longzhousz.ami

import android.os.Bundle
import android.os.SystemClock
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.longzhousz.ami.core.Song
import com.longzhousz.ami.core.experience.ExperienceCatalog
import com.longzhousz.ami.core.experience.ExperienceComponent
import com.longzhousz.ami.core.experience.ExperienceEdit
import com.longzhousz.ami.core.experience.ExperienceLayout
import com.longzhousz.ami.core.experience.ExperienceLayoutState
import com.longzhousz.ami.core.experience.ExperienceLimits
import com.longzhousz.ami.core.experience.ExperiencePage
import com.longzhousz.ami.core.experience.editLayout
import com.longzhousz.ami.core.experience.projectCustomPlayer
import com.longzhousz.ami.playback.PlaybackState
import com.longzhousz.ami.ui.AmiTheme
import com.longzhousz.ami.ui.AssistantClearance
import com.longzhousz.ami.ui.ExperienceGroup
import com.longzhousz.ami.ui.LocalAssistantClearance
import com.longzhousz.ami.ui.LocalExperienceGroupReport
import com.longzhousz.ami.ui.PlayerActions
import com.longzhousz.ami.ui.PlayerContent
import com.longzhousz.ami.ui.PlayerFavorite
import com.longzhousz.ami.ui.defaultPlayerExperienceComponents
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ExperiencePlayerLayoutTest {
    @get:Rule val compose = createComposeRule()

    private val catalog = ExperienceCatalog(includeTrackDuration = true)
    private val player = ExperiencePage.PLAYER

    private val song =
        Song(
            "experience",
            "file:///unused",
            folder = "qa",
            title = "练歌",
            artist = "AMI",
            album = "晚风",
            duration = 160_000L,
            lyrics = "[00:00]晚风\n[00:10]回声",
        )

    @Test fun reorderingAndShrinkingComponentsKeepsTheActionClickable() {
        val cover = ExperienceComponent("cover", "cover", mapOf("size" to "medium"))
        val action = ExperienceComponent("replay", "action_button", mapOf("label" to "再听这句"))
        val duration = ExperienceComponent("duration", "track_duration")
        val unavailable = ExperienceComponent("optional", "unavailable")
        val components = mutableStateOf(listOf(cover, action, duration, unavailable))
        val clicked = mutableListOf<ExperienceComponent>()
        val selected = mutableListOf<ExperienceComponent>()
        compose.setContent {
            AmiTheme("dark") {
                PlayerContent(
                    song,
                    PlaybackState(duration = 123_000L),
                    null,
                    false,
                    PlayerActions(),
                    customPlayer = catalog.projectCustomPlayer(ExperienceLayout(mapOf(player to components.value))),
                    onExperienceAction = { clicked += it },
                    onSelectComponent = { selected += it },
                )
            }
        }

        val artwork = compose.onNodeWithTag("experience-player-cover")
        val button = compose.onNodeWithText("再听这句")
        val time = compose.onNodeWithText("曲目时长 2:03")
        val medium = artwork.getUnclippedBoundsInRoot()
        assertEquals((medium.right - medium.left).value, (medium.bottom - medium.top).value, .5f)
        assertTrue(medium.bottom < button.getUnclippedBoundsInRoot().top)
        assertTrue(button.getUnclippedBoundsInRoot().bottom < time.getUnclippedBoundsInRoot().top)
        compose.onNodeWithText("组件暂不可用").assertIsDisplayed().assert(SemanticsMatcher.keyNotDefined(SemanticsActions.OnLongClick))
        val coverImage = compose.onNodeWithContentDescription("歌曲封面")
        assertEquals("选中并打开 AMI 助手", coverImage.fetchSemanticsNode().config[SemanticsActions.OnLongClick].label)
        coverImage.performSemanticsAction(SemanticsActions.OnLongClick) { assertTrue(it()) }
        coverImage.performTouchInput { longClick() }

        val boundAction = action.copy(binding = REPLAY_CURRENT_LINE)
        compose.runOnIdle { components.value = listOf(boundAction, cover.copy(properties = mapOf("size" to "small")), duration, unavailable) }
        compose.onNodeWithTag("experience-player-layout").performScrollToIndex(0)

        val small = artwork.getUnclippedBoundsInRoot()
        assertEquals((small.right - small.left).value, (small.bottom - small.top).value, .5f)
        assertTrue(small.right - small.left < medium.right - medium.left)
        assertTrue(button.getUnclippedBoundsInRoot().bottom < small.top)
        assertTrue(small.bottom < time.getUnclippedBoundsInRoot().top)
        button.performTouchInput { longClick() }
        button.performTouchInput { click() }
        time.performSemanticsAction(SemanticsActions.OnLongClick) { assertTrue(it()) }
        compose.runOnIdle {
            assertEquals(listOf(boundAction), clicked)
            assertEquals(listOf(cover, cover, boundAction, duration), selected)
        }
    }

    @Test fun boundedLyricsFollowAndSeekAndNarrowControlsStillReachTheQueue() {
        val position = mutableLongStateOf(1_000L)
        val translations = listOf("Breeze", "Echo")
        val scrollableSong = song.copy(lyrics = song.lyrics + "\n[00:20]山路\n[00:30]灯光\n[00:40]夜色\n[00:50]余音")
        val components = defaultPlayerExperienceComponents(lyricsVisible = true).filter { it.type != "cover" }
        val selected = mutableListOf<ExperienceComponent>()
        var sought = -1L
        var queuesOpened = 0
        var toggled = 0
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density.density, 1.5f),
                LocalAssistantClearance provides AssistantClearance(end = 56.dp, topInset = 68.dp),
            ) {
                AmiTheme("dark") {
                    Box(Modifier.width(280.dp).height(360.dp)) {
                        PlayerContent(
                            scrollableSong,
                            PlaybackState(duration = scrollableSong.duration),
                            translations,
                            false,
                            PlayerActions(
                                seek = {
                                    sought = it
                                    position.longValue = it
                                },
                                queue = { queuesOpened++ },
                                toggle = { toggled++ },
                            ),
                            lyricPosition = { position.longValue },
                            customPlayer = catalog.projectCustomPlayer(ExperienceLayout(mapOf(player to components))),
                            onSelectComponent = { selected += it },
                        )
                    }
                }
            }
        }

        val layout = compose.onNodeWithTag("experience-player-layout")
        val lyrics = compose.onNodeWithTag("lyrics-stage")
        val lyricsBounds = lyrics.getUnclippedBoundsInRoot()
        val layoutBounds = layout.getUnclippedBoundsInRoot()
        assertTrue(lyricsBounds.bottom - lyricsBounds.top < layoutBounds.bottom - layoutBounds.top)
        lyrics.assert(SemanticsMatcher.keyNotDefined(SemanticsActions.OnLongClick))
        val lyricsHeading = compose.onNodeWithText("歌词")
        val headingBounds = lyricsHeading.getUnclippedBoundsInRoot()
        assertTrue(headingBounds.bottom - headingBounds.top >= 48.dp)
        lyricsHeading.performTouchInput { longClick() }
        compose.onNodeWithTag("lyric-0").assertIsSelected()
        compose.runOnIdle { position.longValue = 13_000L }
        compose.onNodeWithText("Echo").assertIsDisplayed()
        compose.onNodeWithTag("lyric-1").assertIsSelected().performTouchInput { click() }
        compose.runOnIdle { assertEquals(10_000L, sought) }

        layout.performScrollToNode(hasContentDescription("播放"))
        val play = compose.onNodeWithContentDescription("播放").assertIsDisplayed()
        play.performTouchInput { longClick() }
        play.performTouchInput { click() }
        layout.performScrollToNode(hasContentDescription("播放队列"))
        compose.onNodeWithContentDescription("播放队列").assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(1, queuesOpened) }
        layout.performScrollToNode(hasContentDescription("隐藏译文"))
        compose.onNodeWithContentDescription("隐藏译文").performClick()
        layout.performScrollToNode(hasContentDescription("查看歌词"))
        compose.onNodeWithContentDescription("查看歌词").performClick()
        compose.onNodeWithTag("lyric-1").assertIsDisplayed()
        compose.onNodeWithText("Echo").assertDoesNotExist()
        layout.performScrollToIndex(0)
        compose.onNodeWithTag("lyrics-list").performTouchInput {
            swipeUp(startY = height * .72f, endY = height * .42f)
        }
        compose.onNodeWithText("回到当前句").assertIsDisplayed()
        compose.runOnIdle {
            assertEquals(1, toggled)
            assertEquals(components, selected)
        }
    }

    @Test fun expandingFromTheNativeCoverPreservesTheLyricsJumpAndSeek() {
        val native = defaultPlayerExperienceComponents(lyricsVisible = false)
        val layout =
            (catalog.editLayout(ExperienceLayout(), player, native, JSONArray("""[{"op":"expand","id":"controls"}]""")) as ExperienceEdit.Applied).layout
        val projection = checkNotNull(catalog.projectCustomPlayer(layout))
        var sought = -1L
        compose.setContent {
            AmiTheme("dark") {
                Box(Modifier.width(320.dp).height(480.dp)) {
                    PlayerContent(
                        song,
                        PlaybackState(duration = song.duration),
                        null,
                        false,
                        PlayerActions(seek = { sought = it }),
                        customPlayer = projection,
                        layout = layout,
                    )
                }
            }
        }

        compose.onNodeWithTag("experience-player-layout").performScrollToNode(hasContentDescription("查看歌词"))
        compose.onNodeWithContentDescription("查看歌词").assertIsDisplayed().performClick()
        compose.onNodeWithTag("lyrics-stage").assertIsDisplayed()
        compose.onNodeWithTag("lyric-1").assertIsDisplayed().performTouchInput { click() }
        compose.runOnIdle { assertEquals(10_000L, sought) }
    }

    @Test fun commuteReflowPreservesBothFavoriteTargetsAndTheNativePlaybackAction() {
        val sample = (catalog.editLayout(ExperienceLayout(), player, emptyList(), JSONArray("""[{"op":"player_sample","name":"commute"}]""")) as ExperienceEdit.Applied).layout
        val operations =
            JSONArray(
                """[{"op":"move","id":"favorite","afterId":"play"},
                    {"op":"add","id":"second-favorite","type":"favorite_toggle","parentId":"transport"}]""",
            )
        val layout = (catalog.editLayout(sample, player, emptyList(), operations) as ExperienceEdit.Applied).layout
        val liked = mutableStateOf(false)
        var favoriteClicks = 0
        var playClicks = 0
        val selected = mutableListOf<String>()
        val groups = mutableMapOf<String, Pair<Int, Int>>()
        compose.setContent {
            val density = LocalDensity.current.density
            CompositionLocalProvider(
                LocalDensity provides Density(density, 2f),
                LocalExperienceGroupReport provides { id, lines, gap -> groups[id] = lines to gap },
            ) {
                AmiTheme("dark") {
                    Box(Modifier.width(320.dp).height(480.dp)) {
                        PlayerContent(
                            song.copy(favorite = liked.value),
                            PlaybackState(),
                            null,
                            false,
                            PlayerActions(
                                favorite = {
                                    favoriteClicks++
                                    liked.value = !liked.value
                                },
                                toggle = { playClicks++ },
                            ),
                            customPlayer = catalog.projectCustomPlayer(layout),
                            onSelectComponent = { selected += it.id },
                        )
                    }
                }
            }
        }

        compose.onNodeWithTag("experience-player-layout").performScrollToNode(hasTestTag("experience-player-second-favorite"))

        fun button(id: String) = compose.onNode(hasClickAction() and hasAnyAncestor(hasTestTag("experience-player-$id")))
        val play = button("play").getUnclippedBoundsInRoot()
        val favorite = button("favorite").getUnclippedBoundsInRoot()
        val repeated = button("second-favorite").getUnclippedBoundsInRoot()
        assertEquals((play.top + play.bottom).value / 2, (favorite.top + favorite.bottom).value / 2, 1f)
        assertTrue(favorite.left >= play.right)
        assertTrue(repeated.top >= favorite.bottom)
        assertTrue(repeated.right - repeated.left >= 48.dp && repeated.bottom - repeated.top >= 48.dp)
        compose.runOnIdle {
            assertEquals(2 to 8, groups["transport"])
            assertEquals(0, favoriteClicks + playClicks)
        }
        button("second-favorite").performTouchInput { longClick() }
        button("favorite").performClick()
        compose.onAllNodesWithContentDescription("取消喜欢").assertCountEquals(2)
        button("play").performClick()
        compose.runOnIdle {
            assertEquals(listOf("second-favorite"), selected)
            assertEquals(1, favoriteClicks)
            assertEquals(1, playClicks)
        }
    }

    @Test fun lyricsFirstKeepsLongHeadingsReadableAndSeekReachableInAShortViewport() {
        val layout =
            (catalog.editLayout(ExperienceLayout(), player, emptyList(), JSONArray("""[{"op":"player_sample","name":"lyrics_first"}]""")) as ExperienceEdit.Applied).layout
        val title = "晚风经过山谷和河流之后又一次吹过我家窗前"
        val groupLines = mutableMapOf<String, Int>()
        var sought = -1L
        compose.setContent {
            val density = LocalDensity.current.density
            CompositionLocalProvider(
                LocalDensity provides Density(density, 2f),
                LocalExperienceGroupReport provides { id, lines, _ -> groupLines[id] = lines },
            ) {
                AmiTheme("light") {
                    Box(Modifier.width(360.dp).height(280.dp)) {
                        PlayerContent(
                            song.copy(title = title),
                            PlaybackState(duration = song.duration),
                            null,
                            false,
                            PlayerActions(seek = { sought = it }),
                            customPlayer = catalog.projectCustomPlayer(layout),
                        )
                    }
                }
            }
        }
        val list = compose.onNodeWithTag("experience-player-layout")
        list.performScrollToNode(hasText(title))
        val heading = compose.onNodeWithText(title).getUnclippedBoundsInRoot()
        val artist = compose.onNodeWithText(song.artist).getUnclippedBoundsInRoot()
        assertTrue(artist.top >= heading.bottom)
        compose.runOnIdle { assertEquals(2, groupLines["heading"]) }
        list.performScrollToNode(hasTestTag("lyrics-stage"))
        compose.onNodeWithTag("lyrics-stage").assertIsDisplayed()
        list.performScrollToNode(hasTestTag("playback-seek"))
        compose.onNodeWithTag("playback-seek").performSemanticsAction(SemanticsActions.SetProgress) { it(40_000f) }
        compose.runOnIdle { assertEquals(40_000L, sought) }
    }

    @Test fun maximumDepthAndNodeCountMeasureAtNarrowWidths() {
        val width = mutableStateOf(260.dp)
        val measureUs = mutableListOf<Long>()
        val reportedLines = mutableSetOf<Int>()
        val groups =
            listOf(
                ExperienceComponent("outer", "column"),
                ExperienceComponent("inner", "column", parentId = "outer"),
                ExperienceComponent("row", "row", mapOf("gap" to "compact"), parentId = "inner"),
            )
        val count = ExperienceLimits.COMPONENTS_PER_PAGE - groups.size
        compose.setContent {
            CompositionLocalProvider(LocalExperienceGroupReport provides { id, lines, _ -> if (id == "row") reportedLines.add(lines) }) {
                val measure =
                    Modifier.width(width.value).layout { child, constraints ->
                        val start = SystemClock.elapsedRealtimeNanos()
                        val measured = child.measure(constraints)
                        measureUs += (SystemClock.elapsedRealtimeNanos() - start) / 1_000L
                        layout(measured.width, measured.height) { measured.placeRelative(0, 0) }
                    }
                ExperienceGroup(groups[0], measure) {
                    ExperienceGroup(groups[1]) {
                        ExperienceGroup(groups[2]) {
                            repeat(count) { PlayerFavorite(song, PlayerActions()) }
                        }
                    }
                }
            }
        }

        fun resize() {
            compose.runOnIdle { width.value = if (width.value == 260.dp) 280.dp else 260.dp }
            compose.waitForIdle()
        }
        repeat(5) { resize() }
        compose.runOnIdle { measureUs.clear() }
        repeat(30) { resize() }
        compose.runOnIdle {
            assertTrue(measureUs.size >= 30)
            assertEquals(setOf((count + 3) / 4, (count + 4) / 5), reportedLines)
            val sorted = measureUs.sorted()
            val status =
                Bundle().apply {
                    putString("stream", "groupMeasure nodes=${count + groups.size} depth=${groups.size + 1} samples=${sorted.size} medianUs=${sorted[sorted.size / 2]} p95Us=${sorted[(sorted.size * 95 + 99) / 100 - 1]}")
                }
            InstrumentationRegistry.getInstrumentation().sendStatus(2, status)
        }
    }

    @Test fun hiddenSourcesAndEmptyControlsMatchTheInspectedPage() {
        val cover = ExperienceComponent("artwork", "cover", mapOf("size" to "small"))
        val lyrics = ExperienceComponent("hidden-lyrics", "lyrics", mapOf("source" to "netease"))
        val controls = ExperienceComponent("controls", "play_controls")
        val duration = ExperienceComponent("time", "track_duration")
        val shell = listOf("player_content", "player_cover", "player_lyrics", "player_lyrics_toggle", "player_close")
        val layout =
            ExperienceLayout(
                mapOf(player to listOf(cover, controls, lyrics, duration), ExperiencePage.SHELL to shell.map { ExperienceComponent(it, it) }),
                hiddenSources = setOf("netease"),
            )
        val session = ExperiencePageSession(catalog)
        session.show(player, "player", emptyList(), stockOnly = false, revision = 0)
        val inspected = session.project(ExperienceLayoutState(ready = true, layout = layout)).describe().getJSONArray("instances")
        val inspectedIds = List(inspected.length()) { inspected.getJSONObject(it).getString("id") }
        assertEquals(listOf(cover.id, duration.id), inspectedIds)
        compose.setContent {
            AmiTheme("dark") {
                PlayerContent(song, PlaybackState(), null, false, PlayerActions(), customPlayer = catalog.projectCustomPlayer(layout), layout = layout)
            }
        }
        val first = compose.onNodeWithTag("experience-player-${inspectedIds[0]}").assertIsDisplayed()
        val second = compose.onNodeWithTag("experience-player-${inspectedIds[1]}").assertIsDisplayed()
        assertTrue(first.getUnclippedBoundsInRoot().bottom < second.getUnclippedBoundsInRoot().top)
        compose.onNodeWithTag("experience-player-${controls.id}").assertDoesNotExist()
        compose.onNodeWithTag("experience-player-${lyrics.id}").assertDoesNotExist()
        compose.onNodeWithContentDescription("查看歌词").assertDoesNotExist()
        compose.onNodeWithContentDescription("收起播放页").assertExists()
    }
}
