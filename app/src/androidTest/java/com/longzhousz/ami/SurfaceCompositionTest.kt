package com.longzhousz.ami

import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.longzhousz.ami.core.Album
import com.longzhousz.ami.core.CloudLibraryState
import com.longzhousz.ami.core.LibrarySnapshot
import com.longzhousz.ami.core.Song
import com.longzhousz.ami.core.experience.ExperienceComponent
import com.longzhousz.ami.core.experience.ExperienceLayout
import com.longzhousz.ami.core.experience.ExperiencePage
import com.longzhousz.ami.core.experience.surfaceSlots
import com.longzhousz.ami.ui.AmiTheme
import com.longzhousz.ami.ui.ExperienceLibraryContent
import com.longzhousz.ami.ui.LocalAlbumDetail
import com.longzhousz.ami.ui.LocalLibraryScreen
import com.longzhousz.ami.ui.LocalTrackSlots
import com.longzhousz.ami.ui.LocalVisualsActive
import com.longzhousz.ami.ui.PlaybackQueueSheet
import com.longzhousz.ami.ui.SettingsHome
import com.longzhousz.ami.ui.SongRow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SurfaceCompositionTest {
    @get:Rule val compose = createComposeRule()

    @Test fun actionOnlyAlbumLayoutNamesItsLongPressTargetAndEmptyLayoutHidesIt() {
        val song = Song("version", "file:///fixture/track", folder = "fixture", title = "选中的版本", artist = "演出者")
        val slots = mutableStateOf(listOf(slot("row_actions")))
        var liked = false
        compose.setContent {
            AmiTheme("light") {
                CompositionLocalProvider(LocalTrackSlots provides slots.value) {
                    SongRow(song, false, {}, { liked = true }, albumTrack = true)
                }
            }
        }
        compose.onNodeWithText(song.artist).assertDoesNotExist()
        compose.onNodeWithText(song.title).assertIsDisplayed().performTouchInput { longClick() }
        compose.onNodeWithText("加入喜欢").performClick()
        compose.runOnIdle {
            assertTrue(liked)
            slots.value = emptyList()
        }
        compose.onNodeWithText(song.title).assertDoesNotExist()
        compose.onNodeWithContentDescription(song.title).assertDoesNotExist()
    }

    @Test fun reorderedTemplateOnLastOfThousandTracksPlaysAndFavoritesTheSelectedSong() {
        val songs = (1..1000).map { Song("track-$it", "file:///fixture/$it", folder = "fixture", title = "曲目 $it", artist = "艺人 $it") }
        val album = Album("fixture", "详情标题", "集锦", songs)
        val row = listOf(slot("row_actions"), ExperienceComponent("caption", "row_heading", mapOf("artist" to "hidden")))
        val layout = ExperienceLayout(mapOf(ExperiencePage.ALBUM to listOf(slot("collection_songs"), slot("collection_heading")), ExperiencePage.TRACK_ROW to row))
        var played: String? = null
        var liked: String? = null
        compose.setContent {
            AmiTheme("light") {
                Surface {
                    CompositionLocalProvider(LocalTrackSlots provides layout.surfaceSlots(ExperiencePage.TRACK_ROW)) {
                        LocalAlbumDetail(
                            album,
                            null,
                            {},
                            { list, index -> played = list[index].id },
                            { liked = it.id },
                            {},
                            {},
                            0.dp,
                            layout = layout,
                        )
                    }
                }
            }
        }
        val viewport = compose.onNodeWithTag("local-album-tracks")
        viewport.performScrollToKey("track-1000")
        val title = compose.onNodeWithText("曲目 1000")
        title.assertIsDisplayed()
        compose.onNodeWithText("艺人 1000").assertDoesNotExist()
        compose.onNodeWithContentDescription("曲目 1000的更多操作").assertDoesNotExist()
        title.performClick()
        title.performTouchInput { longClick() }
        compose.onNodeWithText("添加到对话").assertDoesNotExist()
        compose.onNodeWithText("加入喜欢").performClick()
        compose.runOnIdle {
            assertEquals("track-1000", played)
            assertEquals("track-1000", liked)
        }
        viewport.performScrollToIndex(1000)
        compose.onNodeWithTag("collection-title", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test fun removingLocalAlbumArtworkSlotAlsoRemovesItsBackdrop() {
        val song = Song("track", "file:///fixtures/track", folder = "fixture", title = "曲目", album = "专辑")
        val library = LibrarySnapshot(listOf(song))
        val page = ExperiencePage.ALBUM
        val withoutSlot = ExperienceLayout(mapOf(page to listOf(slot("collection_heading"))))
        val shellOff = withoutSlot.copy(pages = withoutSlot.pages + (ExperiencePage.SHELL to withoutSlot.shell.filterNot { it.type == "album_cover" }))
        val layout = mutableStateOf(shellOff)
        compose.setContent {
            AmiTheme("dark") {
                CompositionLocalProvider(LocalVisualsActive provides false) {
                    LocalLibraryScreen(
                        library,
                        false,
                        false,
                        null,
                        0.dp,
                        library.albums.single(),
                        {},
                        {},
                        onAlbum = {},
                        onBack = {},
                        onPlay = { _, _ -> },
                        onFavorite = {},
                        onRemove = {},
                        onReorder = {},
                        layout = layout.value,
                    )
                }
            }
        }

        fun gutterPixel(): Int {
            val pixels = compose.onNodeWithTag("local-album-tracks").captureToImage().asAndroidBitmap()
            return pixels.getPixel(1, pixels.height / 2)
        }
        val plain = gutterPixel()
        compose.runOnIdle { layout.value = withoutSlot }
        compose.onNodeWithTag("collection-cover").assertDoesNotExist()
        assertEquals(plain, gutterPixel())

        compose.runOnIdle { layout.value = ExperienceLayout(mapOf(page to listOf(slot("collection_artwork")))) }
        compose.onNodeWithTag("collection-cover").assertIsDisplayed()
        assertTrue("Expected artwork behind the list gutter", plain != gutterPixel())
    }

    @Test fun movedQueueTitleKeepsFilteredQueueIndicesAndCloseAction() {
        val songs = (1..4).map { Song("track-$it", "file:///fixture/$it", folder = "fixture", title = "曲目 $it") }
        val layout = ExperienceLayout(mapOf(ExperiencePage.QUEUE to listOf(slot("queue_songs"), slot("queue_heading"))))
        var played = -1
        compose.setContent {
            AmiTheme("dark") {
                PlaybackQueueSheet(
                    songs.map { it.id },
                    "track-2",
                    null,
                    { id -> songs.first { it.id == id } },
                    {},
                    { played = it },
                    {},
                    visible = { it != "track-1" },
                    layout = layout,
                )
            }
        }
        compose.onNodeWithContentDescription("关闭播放队列").assertIsDisplayed()
        compose.onNodeWithText("播放队列 · 3").assertIsDisplayed()
        compose.onNodeWithText("曲目 1").assertDoesNotExist()
        compose.onNodeWithText("曲目 4").performClick()
        compose.runOnIdle { assertEquals(3, played) }
    }

    @Test fun groupedFilterSearchesOnlyVisibleShelfAndOpensMatchingAlbum() {
        val first = Album("morning", "晨光", "春", emptyList())
        val second = Album("evening", "暮色", "秋", emptyList())
        val components =
            listOf(
                slot("column"),
                ExperienceComponent("find", "shelf_filter", parentId = "column"),
                slot("row"),
                ExperienceComponent("left", "column", parentId = "row"),
                ExperienceComponent("a", "action_button", mapOf("label" to "甲"), parentId = "left"),
                ExperienceComponent("right", "column", parentId = "row"),
                ExperienceComponent("b", "action_button", mapOf("label" to "乙"), parentId = "right"),
                ExperienceComponent("records", "album_shelf", mapOf("source" to "local")),
            )
        var opened: String? = null
        val selections = mutableListOf<String>()
        val actions = mutableListOf<String>()
        compose.setContent {
            AmiTheme("light") {
                Surface {
                    ExperienceLibraryContent(
                        components,
                        listOf(first, second),
                        false,
                        CloudLibraryState(),
                        false,
                        false,
                        null,
                        0.dp,
                        active = true,
                        refreshRequest = 0,
                        onLocalAlbum = { opened = it.key },
                        onNeteaseAlbum = {},
                        onAction = { actions += it.id },
                        onDefaultLibrary = {},
                        onImport = {},
                        onLogin = {},
                        onRetryAlbums = {},
                        onRefresh = {},
                        onSelectComponent = { selections += it.id },
                    )
                }
            }
        }
        val left = compose.onNodeWithTag("experience-component:a").fetchSemanticsNode().boundsInRoot
        val right = compose.onNodeWithTag("experience-component:b")
        val rightBounds = right.fetchSemanticsNode().boundsInRoot
        assertTrue(left.right <= rightBounds.left && left.center.y == rightBounds.center.y)
        right.performTouchInput { longClick() }
        compose.runOnIdle {
            assertEquals(listOf("b"), selections)
            assertTrue(actions.isEmpty())
        }
        right.performClick()
        compose.runOnIdle { assertEquals(listOf("b"), actions) }
        val firstTag = "experience-component:records:album:morning"
        val secondTag = "experience-component:records:album:evening"
        compose.onNodeWithTag(firstTag).assertIsDisplayed()
        val filter = compose.onNodeWithTag("experience-component:find")
        filter.performTextInput("秋")
        filter.performImeAction()
        compose.waitUntil(5_000) {
            compose.onAllNodesWithTag(firstTag).fetchSemanticsNodes().isEmpty() && compose.onAllNodesWithTag(secondTag).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag(secondTag).performClick()
        compose.runOnIdle { assertEquals("evening", opened) }
    }

    @Test fun settingsPlacesThemeBeforeListeningAndDispatchesChosenDestination() {
        val layout = ExperienceLayout(mapOf(ExperiencePage.SETTINGS to listOf(slot("section_appearance"), slot("section_listening"))))
        var opened = 0
        compose.setContent {
            AmiTheme("light") {
                Surface { SettingsHome(false, { opened++ }, {}, false, {}, {}, layout) }
            }
        }
        val appearance = compose.onNodeWithText("外观").fetchSemanticsNode().boundsInRoot
        val listening = compose.onNodeWithText("我的聆听")
        assertTrue(appearance.bottom <= listening.fetchSemanticsNode().boundsInRoot.top)
        compose.onNodeWithText("本地音乐").assertDoesNotExist()
        listening.performClick()
        compose.runOnIdle { assertEquals(1, opened) }
    }

    @Test fun nativeSearchRendersCountAfterMatchesAndKeepsAlbumEntry() {
        val songs =
            listOf(
                Song("a", "file:///fixtures/a", folder = "fixture", title = "一", album = "晨风"),
                Song("b", "file:///fixtures/b", folder = "fixture", title = "二", album = "暮雨"),
            )
        val library = LibrarySnapshot(songs)
        val slots = listOf(slot("search_matches"), slot("search_count"))
        val layout = ExperienceLayout(mapOf(ExperiencePage.SEARCH to slots))
        var opened: Album? = null
        compose.setContent {
            AmiTheme("light") {
                Surface {
                    LocalLibraryScreen(
                        library,
                        false,
                        false,
                        null,
                        0.dp,
                        null,
                        {},
                        {},
                        onAlbum = { opened = it },
                        onBack = {},
                        onPlay = { _, _ -> },
                        onFavorite = {},
                        onRemove = {},
                        onReorder = {},
                        layout = layout,
                    )
                }
            }
        }
        compose.onNodeWithContentDescription("搜索本地音乐").performClick()
        val input = compose.onNodeWithTag("library-search")
        input.performTextInput("暮雨")
        input.performImeAction()
        val expected = library.albums.single { it.title == "暮雨" }
        val card = compose.onNodeWithTag("local-album:${expected.key}")
        val count = compose.onNodeWithText("当前结果 · 1")
        count.assertIsDisplayed()
        assertTrue(card.fetchSemanticsNode().boundsInRoot.bottom <= count.fetchSemanticsNode().boundsInRoot.top)
        card.performClick()
        compose.runOnIdle { assertEquals(expected.key, opened?.key) }
    }

    private fun slot(type: String) = ExperienceComponent(type, type)
}
