package com.longzhousz.ami

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.longzhousz.ami.core.Song
import com.longzhousz.ami.core.experience.ExperienceCatalog
import com.longzhousz.ami.core.experience.ExperienceComponent
import com.longzhousz.ami.core.experience.ExperienceLayout
import com.longzhousz.ami.core.experience.ExperienceLayoutState
import com.longzhousz.ami.core.experience.ExperiencePage
import com.longzhousz.ami.core.experience.projectCustomPlayer
import com.longzhousz.ami.playback.PlaybackState
import com.longzhousz.ami.ui.AmiTheme
import com.longzhousz.ami.ui.AssistantClearance
import com.longzhousz.ami.ui.LocalAssistantClearance
import com.longzhousz.ami.ui.PlayerActions
import com.longzhousz.ami.ui.PlayerContent
import com.longzhousz.ami.ui.defaultPlayerExperienceComponents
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
