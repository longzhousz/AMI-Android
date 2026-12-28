package com.longzhousz.ami.desktop

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Velocity
import com.longzhousz.ami.core.ListeningPeriod
import com.longzhousz.ami.core.ListeningScale
import kotlinx.coroutines.*
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.sql.DriverManager
import java.time.LocalDate
import kotlin.test.*

class DesktopNavigationTest {
    @get:Rule
    val temporary = TemporaryFolder()

    @Test
    fun toolbarCountsOnlyConsumedUserScrollAndResetsWhenReversing() =
        runBlocking {
            for (density in listOf(1f, 1.25f, 2f)) {
                val scroll = HeaderScroll(Density(density))

                fun move(
                    dp: Float,
                    source: NestedScrollSource = NestedScrollSource.UserInput,
                ) {
                    val offset = scroll.onPostScroll(Offset(0f, dp * density), Offset(0f, -200f), source)
                    assertEquals(Offset.Zero, offset)
                }
                move(-20f)
                move(3f)
                move(-39f)
                move(-12f, NestedScrollSource.SideEffect)
                move(0f)
                assertTrue(scroll.visible)
                move(-1f)
                assertFalse(scroll.visible)
                move(15f)
                assertFalse(scroll.visible)
                move(1f)
                assertTrue(scroll.visible)
                move(-7f)
                scroll.onPreFling(Velocity(0f, -1200 * density))
                assertTrue(scroll.visible)
                move(-1f)
                assertEquals(Velocity.Zero, scroll.onPreFling(Velocity(0f, -1200 * density)))
                assertFalse(scroll.visible)
                scroll.show()
                move(-32f)
                assertTrue(scroll.visible)
            }
        }

    @Test
    fun cloudStaysTheOnlySourceUntilTheFirstTrackAndReturnsAfterTheLastTrack() =
        runBlocking(Dispatchers.Main) {
            val folder = temporary.newFolder()
            var opened = 0
            val browser =
                LoginBrowser {
                    opened++
                    null
                }
            val model = DesktopModel(temporary.newFolder(), browser = browser)

            suspend fun settled() = withTimeout(6000) { while (model.busy || model.cloudBusy) delay(5) }
            try {
                settled()
                assertEquals(Page.Online, model.page)
                assertFalse(model.hasLocalMusic)
                model.switchSource(false)
                model.focusSearch()
                assertEquals(Page.Online, model.page)
                assertFalse(model.searchRequested)
                model.scan(folder.resolve("missing"))
                settled()
                assertFalse(model.hasLocalMusic)
                model.scan(folder)
                settled()
                assertEquals(1, model.data.roots.size)
                assertFalse(model.hasLocalMusic)
                assertEquals(Page.Online, model.page)
                folder.silence()
                model.refresh()
                settled()
                assertTrue(model.hasLocalMusic)
                assertEquals(Page.Albums, model.page)
                model.tab(Destination.Likes)
                assertEquals(Page.Likes, model.page)
                model.forget(folder)
                assertNotNull(model.dialog).confirm()
                settled()
                assertFalse(model.hasLocalMusic)
                assertEquals(Page.CloudLikes, model.page)
                model.switchSource(false)
                assertEquals(Page.CloudLikes, model.page)
                model.openSetting(Setting.Account)
                model.tab(Destination.Library)
                settled()
                model.tab(Destination.Likes)
                settled()
                assertEquals(Page.CloudLikes, model.page)
                assertEquals(0, opened)
            } finally {
                model.shutdown()
            }
        }

    @Test
    fun aLateFirstImportDoesNotTakeOverSettingsAndRemovingItResetsTheNextTab() =
        runBlocking(Dispatchers.Main) {
            val folder = temporary.newFolder()
            folder.silence()
            val model = DesktopModel(temporary.newFolder(), browser = LoginBrowser { null })
            try {
                withTimeout(6000) {
                    while (model.busy) delay(5)
                    model.scan(folder)
                    model.openSetting(Setting.Folders)
                    while (model.busy) delay(5)
                    assertTrue(model.hasLocalMusic)
                    assertEquals(Setting.Folders, model.setting)
                    model.navigate(Page.Library)
                    model.openSetting(Setting.Folders)
                    model.forget(folder)
                    assertNotNull(model.dialog).confirm()
                    while (model.busy) delay(5)
                    assertFalse(model.hasLocalMusic)
                    assertEquals(Setting.Folders, model.setting)
                    model.openTab(Destination.Library)
                    assertEquals(Page.Online, model.page)
                }
            } finally {
                model.shutdown()
            }
        }

    @Test
    fun selectingViewsRetainsTheQueryButLocatingThePlayerAndEnteringSettingsDoNot() {
        val home = temporary.newFolder()
        val music = temporary.newFolder()
        music.silence("Journey")
        val id =
            Library(home).use {
                it.scan(music)
                val song =
                    it
                        .snapshot()
                        .songs
                        .single()
                        .id
                it.checkpoint(listOf(song), song, 63, 0)
                song
            }
        runBlocking(Dispatchers.Main) {
            val model = DesktopModel(home, DesktopOptions(appearance = Appearance.Light))
            try {
                withTimeout(6000) { while (model.busy || model.active == null) delay(10) }
                with(model) {
                    assertEquals(Page.Albums, page)
                    focusSearch()
                    filter("no matches")
                    selectView(Page.Artists)
                    assertEquals("no matches", query)
                    assertTrue(searching)
                    locateSong()
                    assertEquals(Page.Library, page)
                    assertFalse(searching)
                    assertEquals("", query)
                    assertEquals(id, locateId)
                    tab(Destination.Likes)
                    assertEquals(Appearance.Dark, pageAppearance)
                    tab(Destination.Library)
                    assertEquals(Appearance.Light, pageAppearance)
                    assertEquals(Page.Library, page)
                    selectView(Page.Albums)
                    openGroup("detail")
                    assertTrue(back())
                    assertNull(selection)
                    openSetting(Setting.Audio)
                    showPlayer(true)
                    assertTrue(immersive)
                    openSetting(Setting.Assistant)
                    assertFalse(immersive)
                    assertEquals(Setting.Assistant, setting)
                    assertTrue(back())
                    assertNull(setting)
                    navigate(Page.Stats)
                    assertTrue(back())
                    assertEquals(Page.Settings, page)
                    assertFalse(back())
                    assertEquals(id, player.state.value.id)
                    assertFalse(player.state.value.playing)
                }
            } finally {
                model.shutdown()
            }
        }
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun shortSearchResultsNeverResetTheUnfilteredScrollPosition() {
        val home = temporary.newFolder()
        val music = temporary.newFolder()
        repeat(32) { music.silence("Track" + it.toString().padStart(2, '0')) }
        Library(home).use { it.scan(music) }
        runBlocking(Dispatchers.Main) {
            val model = DesktopModel(home)
            try {
                withTimeout(12000) {
                    while (model.busy) delay(10)
                    model.navigate(Page.Library)
                    val scene = ImageComposeScene(835, 470) { DesktopTheme { Collection(model, Page.Library) } }
                    try {
                        suspend fun listAt(title: String): SemanticsNode {
                            while (true) {
                                delay(12)
                                scene.render(System.nanoTime()).close()
                                val list =
                                    scene.semanticsOwners
                                        .first()
                                        .rootSemanticsNode
                                        .findList() ?: continue
                                if (list.displays(title)) return list
                            }
                        }
                        val first =
                            model.data.songs
                                .first()
                                .title
                        val anchor = model.data.songs[18].title
                        val list = listAt(first)
                        assertTrue(list.config[SemanticsActions.ScrollToIndex].action!!.invoke(19))
                        val position = listAt(anchor).config[SemanticsProperties.VerticalScrollAxisRange].value()
                        assertTrue(position > 10f)
                        model.focusSearch()
                        model.filter(first)
                        assertEquals(0f, listAt(first).config[SemanticsProperties.VerticalScrollAxisRange].value())
                        model.closeSearch()
                        assertEquals(position, listAt(anchor).config[SemanticsProperties.VerticalScrollAxisRange].value())
                    } finally {
                        scene.close()
                    }
                }
            } finally {
                model.shutdown()
            }
        }
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun headerOmitsBothSourceButtonsOnCloudOnlyLibraryAndLikes() =
        runBlocking(Dispatchers.Main) {
            val model = DesktopModel(temporary.newFolder())
            val folder = temporary.newFolder()
            val scene = ImageComposeScene(820, 165) { DesktopTheme { LibraryHeader(model) } }
            try {
                suspend fun expectSources(visible: Boolean) {
                    withTimeout(6000) { while (model.busy || model.cloudBusy) delay(5) }
                    repeat(3) { scene.render(System.nanoTime()).close() }
                    val header = scene.semanticsOwners.first().rootSemanticsNode
                    for (label in listOf("nav.local", "nav.cloud")) {
                        assertEquals(visible, header.displays(desktopText(label)), label)
                    }
                }

                expectSources(false)
                model.tab(Destination.Likes)
                expectSources(false)
                model.tab(Destination.Library)
                folder.silence()
                model.scan(folder)
                expectSources(true)
                model.tab(Destination.Likes)
                expectSources(true)
                model.forget(folder)
                assertNotNull(model.dialog).confirm()
                expectSources(false)
            } finally {
                scene.close()
                model.shutdown()
            }
        }

    private fun SemanticsNode.findList(): SemanticsNode? = if (config.contains(SemanticsActions.ScrollToIndex)) this else children.firstNotNullOfOrNull { it.findList() }

    private fun SemanticsNode.displays(value: String): Boolean = config.getOrNull(SemanticsProperties.Text)?.any { it.text == value } == true || children.any { it.displays(value) }

    @Test
    fun settingsPersistThemesAndAssistantOptInWithoutChangingOldPlaybackPreferences() {
        val home = temporary.newFolder()
        val prefs = home.resolve("desktop.json")
        prefs.writeText("""{"gain":0.32,"muted":true,"appearance":"Unknown"}""")
        val before = DesktopOptions.read(home)
        assertEquals(.32f, before.gain)
        assertTrue(before.muted)
        assertEquals(Appearance.System, before.appearance)
        assertFalse(before.assistantShortcut)
        for (appearance in Appearance.entries) {
            val updated = before.copy(appearance = appearance, assistantShortcut = true)
            updated.write(home)
            assertEquals(updated, DesktopOptions.read(home))
        }
    }

    @OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
    @Test
    fun hourlyValuesCanBeReadByMouseKeyboardAndAccessibilityWithoutChangingTheReport() =
        runBlocking(Dispatchers.Main) {
            val hours =
                List(24) {
                    if (it == 8) {
                        900000L
                    } else if (it == 23) {
                        60000L
                    } else {
                        0L
                    }
                }
            val scene = ImageComposeScene(720, 216) { DesktopTheme { Hours(hours) } }
            try {
                fun chart(): SemanticsNode {
                    scene.render(System.nanoTime()).close()

                    fun find(node: SemanticsNode): SemanticsNode? = if (node.config.contains(SemanticsActions.SetProgress)) node else node.children.firstNotNullOfOrNull(::find)
                    return checkNotNull(find(scene.semanticsOwners.first().rootSemanticsNode))
                }

                fun caption() = chart().config[SemanticsProperties.StateDescription]
                val node = chart()
                val peak = desktopText("report.peak").format(8, "15 分钟")
                assertEquals(peak, caption())
                val area = node.boundsInRoot
                scene.sendPointerEvent(PointerEventType.Move, Offset(area.right - 2f, area.center.y), type = PointerType.Mouse)
                assertEquals(desktopText("report.hour").format(23, 24, "1 分钟"), caption())
                scene.sendPointerEvent(PointerEventType.Move, Offset(1f, 1f), type = PointerType.Mouse)
                assertEquals(peak, caption())
                assertTrue(chart().config[SemanticsActions.RequestFocus].action!!.invoke())
                scene.sendKeyEvent(KeyEvent(Key.DirectionLeft, KeyEventType.KeyDown))
                assertEquals(desktopText("report.hour").format(7, 8, "0 分钟"), caption())
                val seek = chart().config[SemanticsActions.SetProgress].action!!
                assertFalse(seek(Float.NaN))
                assertTrue(seek(8f))
                assertEquals(desktopText("report.hour").format(8, 9, "15 分钟"), caption())
            } finally {
                scene.close()
            }
        }

    @Test
    fun listeningWindowsShareTheAndroidCalendarAndNeverChangeLifetimeTotals() {
        val home = temporary.newFolder()
        val music = temporary.newFolder()
        music.silence()
        val month = ListeningPeriod(ListeningScale.MONTH, LocalDate.of(2024, 2, 16))
        Library(home).use { library ->
            library.scan(music)
            val song = library.snapshot().songs.single()
            library.recordListening(song.id, 1000)
            DriverManager.getConnection("jdbc:sqlite:" + home.resolve("library.sqlite3")).use { db ->
                db.update("DELETE FROM listening_hour")
                db.update("DELETE FROM listening_song_day")
                val track = db.rows("SELECT id FROM listening_tracks") { it.getLong(1) }.single()
                val dates = listOf(month.start.minusDays(1), month.start, month.end.minusDays(1), month.end)
                dates.forEachIndexed { index, day ->
                    val elapsed = (index + 1) * 1000
                    db.update("INSERT INTO listening_song_day VALUES(?,?,1,?)", day.toEpochDay(), track, elapsed)
                    db.update("INSERT INTO listening_hour VALUES(?,?,1,?)", day.toEpochDay(), 7 + index, elapsed)
                }
            }
            val original = library.snapshot()
            val result = library.listening(original, month)
            assertEquals(month.start.minusDays(1), result.firstDay)
            assertEquals(5000L, result.total)
            assertEquals(result.total, result.local)
            assertEquals(3000L, result.hours[9])
            assertEquals(result.total, result.hours.sum())
            assertEquals(listOf(song), result.tracks)
            assertEquals(5000L, result.artists.single().second)
            assertEquals(0L, library.listening(original, month.copy(scale = ListeningScale.WEEK)).total)
            assertEquals(10000L, library.listening(original, month.copy(scale = ListeningScale.YEAR)).total)
            assertEquals(original.stats, library.listening(original, null).totals)
            assertEquals(10000L, library.snapshot().stats.getValue(song.id))
        }
    }
}
