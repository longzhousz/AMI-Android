package com.longzhousz.ami

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.longzhousz.ami.core.LibrarySnapshot
import com.longzhousz.ami.core.Song
import com.longzhousz.ami.core.experience.ExperienceCatalog
import com.longzhousz.ami.core.experience.ExperienceEdit
import com.longzhousz.ami.core.experience.ExperienceLayout
import com.longzhousz.ami.core.experience.ExperiencePage
import com.longzhousz.ami.core.experience.editLayout
import com.longzhousz.ami.ui.AmiTheme
import com.longzhousz.ami.ui.FloatingExperienceEntry
import com.longzhousz.ami.ui.LocalAssistantClearance
import com.longzhousz.ami.ui.LocalLibraryScreen
import com.longzhousz.ami.ui.assistantClearance
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class NativeLibraryHeaderLayoutTest {
    @get:Rule val compose = createComposeRule()

    private val stock = ExperienceLayout()
    private val moved = edit("""[{"op":"move","id":"library_mode","beforeId":"source_switch"}]""")
    private val library =
        LibrarySnapshot(
            listOf(
                Song("header-song", "file:///header-song", folder = "fixture", title = "匹配曲目", album = "合成专辑"),
                Song("header-other", "file:///header-other", folder = "fixture", title = "另一首歌", album = "另一专辑"),
            ),
        )
    private val store by lazy {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as AmiApplication
        app.repository.localPlaylists
    }

    @Test fun exchangingSegmentsPreservesSearchFocusAndTheSelectedView() {
        var layout by mutableStateOf(stock)
        var sourceClicks = 0
        compose.setContent {
            AmiTheme("light") { Screen(layout, playlists = true, onCloud = { sourceClicks++ }) }
        }
        val source = compose.onNodeWithTag("library-source-cloud")
        val songs = compose.onNodeWithTag("library-mode-songs")
        val search = compose.onNodeWithContentDescription("搜索本地音乐")
        val playlists = compose.onNodeWithText("歌单")
        assertRows(source, search, songs, playlists)
        songs.performTouchInput { click() }
        search.performClick()
        val input = compose.onNodeWithTag("library-search")
        input.performTextInput("匹配")
        compose.waitUntil(5_000) { compose.onAllNodesWithText("另一首歌").fetchSemanticsNodes().isEmpty() }

        compose.runOnIdle { layout = moved }
        input.assertIsFocused().assertTextContains("匹配")
        songs.assertIsSelected()
        compose.onNodeWithTag("library-song-list").assertIsDisplayed()
        val close = compose.onNodeWithContentDescription("收起搜索")
        assertRows(songs, close, source, playlists)
        compose.runOnIdle { assertEquals(0, sourceClicks) }
        close.performClick()
        compose.onNodeWithText("另一首歌").assertIsDisplayed()
        source.performTouchInput { click() }
        compose.runOnIdle {
            assertEquals(1, sourceClicks)
            layout = stock
        }
        songs.assertIsSelected()
        assertRows(source, search, songs, playlists)
    }

    @Test fun absentControlsCollapseAndFavoritesKeepTheirOwnHeading() {
        var layout by mutableStateOf(moved.copy(hiddenSources = setOf("netease")))
        var favorites by mutableStateOf(false)
        compose.setContent {
            AmiTheme("light") { Screen(layout, favorites = favorites) }
        }
        val source = compose.onNodeWithTag("library-source-local")
        val albums = compose.onNodeWithTag("library-mode-albums")
        val search = compose.onNodeWithContentDescription("搜索本地音乐")
        source.assertDoesNotExist()
        albums.assertIsDisplayed()
        assertTrue(albums.bounds().top >= search.bounds().bottom)

        compose.runOnIdle { layout = edit("""[{"op":"remove","id":"library_mode"}]""") }
        albums.assertDoesNotExist()
        assertEquals(search.bounds().center.y, source.bounds().center.y, 1f)
        compose.runOnIdle {
            layout = moved
            favorites = true
        }
        albums.assertDoesNotExist()
        source.assertIsDisplayed()
        val heading = compose.onNodeWithText("本地喜欢")
        assertTrue(heading.bounds().top >= source.bounds().bottom)

        compose.runOnIdle {
            layout = edit("""[{"op":"remove","id":"source_switch"},{"op":"remove","id":"library_search"}]""")
            favorites = false
        }
        source.assertDoesNotExist()
        search.assertDoesNotExist()
        val onlyViewTop = albums.bounds().top
        compose.runOnIdle { layout = stock }
        assertEquals(source.bounds().top, onlyViewTop, 1f)
    }

    @Test fun swappedControlsFitBesideEitherAssistantEdgeAtDoubleFontScale() {
        var position by mutableStateOf("top_start")
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, 2f)) {
                AmiTheme("light") {
                    val entry = moved.shell.first { it.type == "ami_assistant" }.copy(properties = mapOf("position" to position))
                    var entrySize by remember { mutableStateOf(IntSize.Zero) }
                    Box(Modifier.width(320.dp).height(270.dp)) {
                        CompositionLocalProvider(LocalAssistantClearance provides assistantClearance(entry, entrySize)) {
                            Screen(moved, playlists = true)
                        }
                        FloatingExperienceEntry(entry, onOpen = {}, onSizeChanged = { entrySize = it })
                    }
                }
            }
        }
        for (anchor in listOf("top_start", "top_end")) {
            compose.runOnIdle { position = anchor }
            val entry = compose.onNodeWithTag("experience-open").bounds()
            val albums = compose.onNodeWithTag("library-mode-albums").bounds()
            val songs = compose.onNodeWithTag("library-mode-songs").bounds()
            val local = compose.onNodeWithTag("library-source-local").bounds()
            val cloud = compose.onNodeWithTag("library-source-cloud").bounds()
            val search = compose.onNodeWithContentDescription("搜索本地音乐").bounds()
            assertTrue(albums.right <= songs.left && local.right <= cloud.left)
            assertTrue(local.top >= songs.bottom && local.top >= search.bottom)
            val target = with(compose.density) { 48.dp.toPx() }
            for (control in listOf(albums, songs, local, cloud, search)) {
                assertTrue(control.width >= target - 1 && control.height >= target - 1)
                assertTrue(!control.overlaps(entry))
            }
            val edgeGap = with(compose.density) { 8.dp.toPx() }
            if (anchor == "top_start") {
                // There are another 4dp of inner padding before the leading tab in the segment group.
                assertEquals(edgeGap + with(compose.density) { 4.dp.toPx() }, albums.left - entry.right, 2f)
            } else {
                assertEquals(edgeGap, entry.left - search.right, 2f)
            }
        }
    }

    private fun edit(operations: String) = (ExperienceCatalog().editLayout(stock, ExperiencePage.SHELL, stock.shell, JSONArray(operations)) as ExperienceEdit.Applied).layout

    @Composable
    private fun Screen(
        layout: ExperienceLayout,
        favorites: Boolean = false,
        playlists: Boolean = false,
        onCloud: () -> Unit = {},
    ) {
        LocalLibraryScreen(
            library,
            loading = false,
            refreshing = false,
            currentId = null,
            bottomInset = 0.dp,
            selectedAlbum = null,
            onCloud = onCloud,
            onRefresh = { error("Unexpected refresh") },
            onAlbum = { error("Unexpected album change") },
            onBack = {},
            onPlay = { _, _ -> error("Unexpected playback") },
            onFavorite = { error("Unexpected favorite") },
            onRemove = {},
            onReorder = {},
            favorites = favorites,
            layout = layout,
            playlists = if (playlists) store else null,
        )
    }

    private fun SemanticsNodeInteraction.bounds() = assertIsDisplayed().fetchSemanticsNode().boundsInRoot

    private fun assertRows(
        first: SemanticsNodeInteraction,
        search: SemanticsNodeInteraction,
        second: SemanticsNodeInteraction,
        playlists: SemanticsNodeInteraction,
    ) {
        val leading = first.bounds()
        val trailing = search.bounds()
        val next = second.bounds()
        assertEquals(leading.center.y, trailing.center.y, 1f)
        assertTrue(next.top >= leading.bottom)
        assertEquals(next.center.y, playlists.bounds().center.y, 1f)
        first.assert(hasAnyAncestor(hasTestTag("local-library-toolbar")))
        second.assert(!hasAnyAncestor(hasTestTag("local-library-toolbar")))
    }
}
