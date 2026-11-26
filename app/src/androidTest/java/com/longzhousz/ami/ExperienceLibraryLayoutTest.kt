package com.longzhousz.ami

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.longzhousz.ami.core.Album
import com.longzhousz.ami.core.CloudLibrary
import com.longzhousz.ami.core.CloudLibraryState
import com.longzhousz.ami.core.CloudPlaylist
import com.longzhousz.ami.core.experience.ExperienceComponent
import com.longzhousz.ami.ui.AmiTheme
import com.longzhousz.ami.ui.ExperienceLibraryContent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ExperienceLibraryLayoutTest {
    @get:Rule val compose = createComposeRule()

    @Test fun changingTheShelfSourceKeepsTheLocalActionAndSeparatesAccountAlbums() {
        val local = (1..2).map { Album("local-$it", "本地唱片 $it", "艺人", emptyList()) }
        val firstAccountAlbum = CloudPlaylist("1", "第一个账号的唱片", null, 2, "album")
        val ownPlaylist = CloudPlaylist("2", "自建歌单", null, 3, "created")
        val nextAccountAlbum = firstAccountAlbum.copy(title = "第二个账号的唱片")
        val action = ExperienceComponent("shuffle", "action_button", mapOf("label" to "随机播放本地收藏"), "shuffle_local_favorites")
        val localShelf = ExperienceComponent("records", "album_shelf", mapOf("source" to "local", "cover" to "compact"))
        val onlineShelf = localShelf.copy(properties = mapOf("source" to "netease", "cover" to "large"))
        val unavailable = ExperienceComponent("optional", "unavailable")
        var shelf by mutableStateOf(localShelf)
        var session by mutableLongStateOf(1L)
        var configured by mutableStateOf(true)
        var online by mutableStateOf(CloudLibraryState(CloudLibrary(listOf(firstAccountAlbum, ownPlaylist)), albumsLoaded = true, session = 1L))
        val actions = mutableListOf<ExperienceComponent>()
        val selections = mutableListOf<ExperienceComponent>()
        val openedLocal = mutableListOf<Album>()
        val opened = mutableListOf<CloudPlaylist>()
        var logins = 0
        var ordinaryLibrary = 0
        compose.setContent {
            AmiTheme("light") {
                Surface {
                    Box(Modifier.width(320.dp).fillMaxHeight()) {
                        ExperienceLibraryContent(
                            components = listOf(shelf, action, unavailable),
                            localAlbums = local,
                            localLoading = false,
                            onlineState = online,
                            neteaseSupported = true,
                            configured = configured,
                            session = session,
                            bottomInset = 24.dp,
                            active = true,
                            refreshRequest = 0,
                            onLocalAlbum = { openedLocal += it },
                            onNeteaseAlbum = { opened += it },
                            onAction = { actions += it },
                            onDefaultLibrary = { ordinaryLibrary++ },
                            onImport = {},
                            onLogin = { logins++ },
                            onRetryAlbums = {},
                            onRefresh = {},
                            onSelectComponent = { selections += it },
                        )
                    }
                }
            }
        }

        val shortcut = compose.onNodeWithTag("experience-component:shuffle")
        val heading = compose.onNodeWithTag("experience-component:records")
        val localCard = compose.onNodeWithTag("experience-component:records:album:local-1")
        val compact = localCard.fetchSemanticsNode().boundsInRoot
        val second = compose.onNodeWithTag("experience-component:records:album:local-2").fetchSemanticsNode().boundsInRoot
        assertEquals(compact.top, second.top, 2f)
        assertTrue(compact.left < second.left)
        val headingBounds = heading.getUnclippedBoundsInRoot()
        assertTrue(headingBounds.bottom - headingBounds.top >= 48.dp)
        compose.onNodeWithTag("experience-component:optional").assertIsDisplayed().assert(SemanticsMatcher.keyNotDefined(SemanticsActions.OnLongClick))
        heading.performTouchInput { longClick() }
        shortcut.performTouchInput { longClick() }
        shortcut.performTouchInput { click() }
        localCard.assert(SemanticsMatcher.keyNotDefined(SemanticsActions.OnLongClick)).performTouchInput { click() }

        compose.runOnIdle { shelf = onlineShelf }
        val onlineCard = compose.onNodeWithTag("experience-component:records:album:album:1")
        val large = onlineCard.fetchSemanticsNode().boundsInRoot
        assertTrue(large.width > compact.width)
        assertTrue(shortcut.fetchSemanticsNode().boundsInRoot.top > large.top)
        compose.onNodeWithText("自建歌单").assertDoesNotExist()
        assertEquals("选中并打开 AMI 助手", heading.fetchSemanticsNode().config[SemanticsActions.OnLongClick].label)
        heading.performSemanticsAction(SemanticsActions.OnLongClick) { assertTrue(it()) }
        shortcut.performClick()
        onlineCard.assert(SemanticsMatcher.keyNotDefined(SemanticsActions.OnLongClick)).performClick()
        compose.runOnIdle {
            assertEquals(listOf(action, action), actions)
            assertSame(localShelf, selections[0])
            assertSame(action, selections[1])
            assertSame(onlineShelf, selections[2])
            assertEquals(3, selections.size)
            assertEquals(listOf(local[0]), openedLocal)
            assertEquals(listOf(firstAccountAlbum), opened)
            session = 2L
        }
        onlineCard.assertDoesNotExist()
        compose.runOnIdle {
            online = CloudLibraryState(CloudLibrary(listOf(nextAccountAlbum)), albumsLoaded = true, session = 2L)
        }
        compose.onNodeWithText(firstAccountAlbum.title).assertDoesNotExist()
        compose.onNodeWithText(nextAccountAlbum.title).assertIsDisplayed()
        onlineCard.performClick()

        compose.runOnIdle { configured = false }
        onlineCard.assertDoesNotExist()
        compose.onNodeWithText("登录网易云").assertIsDisplayed().performClick()
        compose.onNodeWithText("打开普通曲库").performClick()
        compose.runOnIdle {
            assertEquals(listOf(firstAccountAlbum, nextAccountAlbum), opened)
            assertEquals(1, logins)
            assertEquals(1, ordinaryLibrary)
        }
    }

    @Test fun returningFromAnOnlineAlbumRestoresTheCustomShelfPosition() {
        val albums = (1..60).map { CloudPlaylist("$it", "唱片 $it", null, 2, "album") }
        val online = CloudLibraryState(CloudLibrary(albums), albumsLoaded = true, session = 1L)
        val components = listOf(ExperienceComponent("records", "album_shelf", mapOf("source" to "netease")))
        var opened by mutableStateOf<CloudPlaylist?>(null)
        var refreshes = 0
        compose.setContent {
            AmiTheme("light") {
                Surface {
                    val pages = rememberSaveableStateHolder()
                    if (opened != null) {
                        TextButton({ opened = null }) { Text("返回自定义唱片架") }
                    } else {
                        pages.SaveableStateProvider("experience-library") {
                            ExperienceLibraryContent(
                                components = components,
                                localAlbums = emptyList(),
                                localLoading = false,
                                onlineState = online,
                                neteaseSupported = true,
                                configured = true,
                                session = 1L,
                                bottomInset = 24.dp,
                                active = true,
                                refreshRequest = 4,
                                onLocalAlbum = {},
                                onNeteaseAlbum = { opened = it },
                                onAction = {},
                                onDefaultLibrary = {},
                                onImport = {},
                                onLogin = {},
                                onRetryAlbums = {},
                                onRefresh = { refreshes++ },
                            )
                        }
                    }
                }
            }
        }

        val grid = compose.onNodeWithTag("experience-library-grid")
        grid.performScrollToIndex(22)
        val album = compose.onNodeWithTag("experience-component:records:album:album:21")
        val before = album.fetchSemanticsNode().boundsInRoot.top
        album.performClick()
        compose.onNodeWithText("返回自定义唱片架").assertIsDisplayed().performClick()
        album.assertIsDisplayed()
        assertEquals(before, album.fetchSemanticsNode().boundsInRoot.top, 2f)
        compose.runOnIdle { assertEquals(1, refreshes) }
    }
}
