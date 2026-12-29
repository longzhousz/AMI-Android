package com.longzhousz.ami.data

import android.accessibilityservice.AccessibilityService
import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.exoplayer.ExoPlayer
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import coil.imageLoader
import com.longzhousz.ami.AmiApplication
import com.longzhousz.ami.AmiViewModel
import com.longzhousz.ami.core.*
import com.longzhousz.ami.core.experience.ExperienceLayout
import com.longzhousz.ami.core.experience.ExperiencePage
import com.longzhousz.ami.dragLibraryContentBy
import com.longzhousz.ami.playback.PlaybackState
import com.longzhousz.ami.playback.RadioQueue
import com.longzhousz.ami.playback.adoptOnlineQueue
import com.longzhousz.ami.playback.onlineMediaItem
import com.longzhousz.ami.playback.withQueueOrigin
import com.longzhousz.ami.ui.AmiApp
import com.longzhousz.ami.ui.AmiTheme
import com.longzhousz.ami.ui.FloatingExperienceEntry
import com.longzhousz.ami.ui.LibraryNetworkQuery
import com.longzhousz.ami.ui.LibrarySourceSwitch
import com.longzhousz.ami.ui.LocalAddSongToChat
import com.longzhousz.ami.ui.LocalAssistantClearance
import com.longzhousz.ami.ui.OnlineLibraryContent
import com.longzhousz.ami.ui.PlayerActions
import com.longzhousz.ami.ui.PlayerContent
import com.longzhousz.ami.ui.assistantClearance
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.last
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec

/** First-party HTTP fixtures only: no account, remote audio, or personal library is used. */
@RunWith(AndroidJUnit4::class)
class OnlineLibraryTest {
    @get:Rule val compose = createComposeRule()
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var cloud: CloudMusic
    private lateinit var cache: OnlineAudioCache
    private lateinit var tone: ByteArray
    private val cacheName = "qa-online-resolver"
    private val requests = CopyOnWriteArrayList<Pair<String, JSONObject>>()

    @Volatile private var fmGate: java.util.concurrent.CountDownLatch? = null
    private val fmGeneration =
        java.util.concurrent.atomic
            .AtomicInteger()

    @Volatile private var lyricStatus = 200

    @Volatile private var lyricV1Response: JSONObject? = null

    @Volatile private var clientAudioCode = 200

    @Volatile private var desktopAudioCode = 403

    @Volatile private var audioAvailable = true

    @Volatile private var albumStatus = 200

    @Volatile private var secondAlbumStatus = 200

    @Volatile private var largeSceneCatalog = false

    @Volatile private var restrictedTrackId: Int? = null

    @Volatile private var favoriteSnapshotIds: List<String>? = null

    @Volatile private var searchAlbumGate: java.util.concurrent.CountDownLatch? = null

    @Volatile private var failedPublicSearchTypes = emptySet<Int>()

    @Volatile private var preheatCookies = false
    private val homeReads =
        java.util.concurrent.atomic
            .AtomicInteger()

    @Volatile private var webAudioCode = 200

    @Volatile private var streamLifetime = 0L

    @Volatile private var streamGate: java.util.concurrent.CountDownLatch? = null

    @Volatile private var likeStatus = 200

    @Volatile private var likeGate: java.util.concurrent.CountDownLatch? = null
    private val likedIds = CopyOnWriteArrayList(listOf("201", "202"))

    @Volatile private var createdPlaylistIds = listOf("105", "101", "104")

    @Before fun prepare() {
        val web = NeteaseTransport(webForm = { it }, open = { address -> Fixture(address) })
        tone =
            InstrumentationRegistry
                .getInstrumentation()
                .context.assets
                .open("qa-96k-24bit.flac")
                .use { it.readBytes() }
        cache =
            OnlineAudioCache(context, cacheName, reserve = 0, open = { address ->
                object : HttpURLConnection(URL(address)) {
                    override fun connect() = Unit

                    override fun disconnect() = Unit

                    override fun usingProxy() = false

                    override fun getResponseCode() = 200

                    override fun getContentLengthLong() = tone.size.toLong()

                    override fun getInputStream() = ByteArrayInputStream(tone)
                }
            })
        cloud = CloudMusic(context, true, web, cache)
        runBlocking {
            cloud.disconnect()
            cloud.login("MUSIC_U=qa-only-not-a-real-session")
        }
    }

    @After fun cleanup() {
        fmGate?.countDown()
        likeGate?.countDown()
        streamGate?.countDown()
        searchAlbumGate?.countDown()
        runBlocking { cloud.disconnect() }
        cache.close()
        context.deleteDatabase(File(context.noBackupFilesDir, "$cacheName.db").path)
        File(context.cacheDir, cacheName).deleteRecursively()
        File(context.noBackupFilesDir, "netease-queue.json").delete()
    }

    private fun library() = runBlocking(Dispatchers.IO) { cloud.library() }

    private fun visible(text: String) = compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()

    private fun presentedScreenshot(name: String) {
        // A toolbar change or a wall of freshly loaded covers can still be rendering
        // when Compose goes idle. Capture the presented frame on the next display
        // tick without forcing a second redraw through PixelCopy on API 33.
        val view = (compose.onRoot().fetchSemanticsNode().root as ViewRootForTest).view
        val presented = CountDownLatch(1)
        compose.runOnIdle {
            view.viewTreeObserver.registerFrameCommitCallback {
                view.postOnAnimation { presented.countDown() }
            }
            view.invalidate()
        }
        check(presented.await(10, TimeUnit.SECONDS)) { "No frame committed for $name" }
        screenshot(name, system = true)
    }

    private fun screenshot(
        name: String,
        system: Boolean = false,
    ) {
        compose.mainClock.advanceTimeBy(500)
        compose.waitForIdle()
        val bitmap =
            if (system) {
                requireNotNull(InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot())
            } else {
                compose.onRoot().captureToImage().asAndroidBitmap()
            }
        File(context.filesDir, "qa/$name.png").apply { parentFile!!.mkdirs() }.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun onlineShelfHidesOnAQuickFlickAndRestoresItsMenusOnReversal() {
        val cards = (1..44).map { CloudPlaylist((1000 + it).toString(), "唱片 $it", null, 35, "album", "AMI QA") }
        val state = CloudLibraryState(CloudLibrary(cards), loaded = true)
        compose.setContent {
            AmiTheme("light") {
                Surface {
                    OnlineLibraryContent(
                        cloud,
                        state,
                        false,
                        null,
                        {},
                        { _, _ -> },
                        {},
                        sourceSelector = { LibrarySourceSwitch(false, {}, {}, albumOrder = OnlineAlbumOrder.Default) },
                    )
                }
            }
        }
        val shelf = compose.onNodeWithTag("online-shelf")
        val source = compose.onNodeWithTag("library-source-cloud")
        val compass = compose.onNodeWithContentDescription("发现音乐")
        val search = compose.onNodeWithContentDescription("搜索曲库")
        shelf.performTouchInput { swipeWithVelocity(center, center - Offset(0f, 38.dp.toPx()), 1400.dp.toPx(), 48) }
        source.assertDoesNotExist()
        compass.assertDoesNotExist()
        search.assertDoesNotExist()
        presentedScreenshot("immersion-online-shelf-hidden")

        shelf.dragLibraryContentBy((-30).dp)
        source.assertIsDisplayed()
        compass.assertIsDisplayed()
        search.assertIsDisplayed()
        compass.performClick()
        compose.onNodeWithText("网络搜索").assertIsDisplayed()
        screenshot("immersion-online-compass", system = true)
        assertTrue(InstrumentationRegistry.getInstrumentation().uiAutomation.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK))
        compose.waitUntil(5000) { !visible("网络搜索") }
        compose.onNodeWithText("网络搜索").assertDoesNotExist()
        compass.assertIsDisplayed()
        source.performTouchInput { longClick() }
        compose.onNodeWithText("默认").assertIsSelected()
        screenshot("immersion-online-sort", system = true)
        compose.onNodeWithText("默认").performClick()

        shelf.performTouchInput {
            down(center)
            moveBy(Offset(0f, -82.dp.toPx()), delayMillis = 100)
            moveBy(Offset(0f, 36.dp.toPx()), delayMillis = 32)
            advanceEventTime(140)
            up()
        }
        search.assertIsDisplayed()
        shelf.dragLibraryContentBy(76.dp)
        search.assertDoesNotExist()
        shelf.performScrollToIndex(0)
        search.assertIsDisplayed()
    }

    @Test fun experienceToolbarKeepsItsAssistantAndRestoresTheSameSourceSession() {
        val albums = (1..44).map { CloudPlaylist((1000 + it).toString(), "唱片 $it", null, 35, "album", "AMI QA") }
        val session = cloud.likes.value.session
        val state = CloudLibraryState(CloudLibrary(albums), loaded = true, session = session)
        val defaultLayout = ExperienceLayout()
        var layout by mutableStateOf(defaultLayout)
        var theme by mutableStateOf("light")
        var compact by mutableStateOf(false)
        val requestCount = requests.size

        fun without(control: String) = defaultLayout.copy(pages = mapOf(ExperiencePage.SHELL to defaultLayout.shell.filterNot { it.type == control }))

        compose.setContent {
            AmiTheme(theme) {
                Surface {
                    val entry = layout.shell.first { it.type == "ami_assistant" }
                    var entrySize by remember { mutableStateOf(IntSize.Zero) }
                    val frame = if (compact) Modifier.width(300.dp).fillMaxHeight() else Modifier.fillMaxSize()
                    Box(frame.testTag("experience-toolbar-host")) {
                        CompositionLocalProvider(LocalAssistantClearance provides assistantClearance(entry, entrySize)) {
                            OnlineLibraryContent(
                                cloud,
                                state,
                                false,
                                null,
                                {},
                                { _, _ -> },
                                {},
                                sourceSelector = { LibrarySourceSwitch(false, {}, {}) },
                                layout = layout,
                            )
                        }
                        FloatingExperienceEntry(entry, onOpen = {}, onSizeChanged = { entrySize = it })
                    }
                }
            }
        }
        val toolbar = compose.onNodeWithTag("collection-toolbar")
        val assistant = compose.onNodeWithTag("experience-open")
        val search = compose.onNodeWithContentDescription("搜索曲库")
        val compass = compose.onNodeWithContentDescription("发现音乐")
        val source = compose.onNodeWithTag("library-source-cloud")
        val shelf = compose.onNodeWithTag("online-shelf")
        val page = compose.onNodeWithTag("online-library")
        val width = with(compose.density) { 48.dp.toPx() }
        val gap = with(compose.density) { 8.dp.toPx() }
        val edge = with(compose.density) { 16.dp.toPx() }

        fun verifyToolbarGeometry() {
            val assistantBounds = assistant.assertIsDisplayed().fetchSemanticsNode().boundsInRoot
            val icons = listOf(search, compass, assistant).map { it.assertIsDisplayed().fetchSemanticsNode().boundsInRoot }.sortedBy { it.left }
            icons.forEach { bounds ->
                assertEquals(width, bounds.width, 1f)
                assertEquals(width, bounds.height, 1f)
                assertEquals(assistantBounds.center.y, bounds.center.y, 1f)
            }
            icons.zipWithNext { left, right -> assertEquals(gap, right.left - left.right, 1f) }
            assertEquals(edge, page.fetchSemanticsNode().boundsInRoot.right - assistantBounds.right, 1f)
        }
        verifyToolbarGeometry()
        screenshot("experience-toolbar-light")
        compose.runOnIdle { theme = "dark" }
        verifyToolbarGeometry()
        screenshot("experience-toolbar-dark")
        val defaultBounds = assistant.fetchSemanticsNode().boundsInRoot
        compose.runOnIdle { compact = true }
        val compactBounds = assistant.assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val compactFrame = compose.onNodeWithTag("experience-toolbar-host").fetchSemanticsNode().boundsInRoot
        val compactActions = listOf(search, compass).map { it.assertIsDisplayed().fetchSemanticsNode().boundsInRoot }
        assertEquals(defaultBounds.top, compactBounds.top, 1f)
        assertEquals(edge, compactFrame.right - compactBounds.right, 1f)
        assertTrue(compactActions.any { it.top >= compactBounds.bottom })
        assertTrue(compactActions.none { it.overlaps(compactBounds) })
        screenshot("experience-toolbar-compact")
        compose.runOnIdle { compact = false }

        compose.runOnIdle {
            layout =
                defaultLayout.copy(
                    pages =
                        mapOf(
                            ExperiencePage.SHELL to
                                defaultLayout.shell.map { component ->
                                    if (component.type == "ami_assistant") component.copy(properties = component.properties + ("position" to "top_start")) else component
                                },
                        ),
                )
        }
        val startBounds = assistant.fetchSemanticsNode().boundsInRoot
        assertEquals(edge, startBounds.left - page.fetchSemanticsNode().boundsInRoot.left, 1f)
        assertTrue(startBounds.right < source.fetchSemanticsNode().boundsInRoot.left)
        compose.runOnIdle { layout = defaultLayout }

        shelf.dragLibraryContentBy(90.dp)
        search.assertDoesNotExist()
        compass.assertDoesNotExist()
        assertEquals(defaultBounds, assistant.assertIsDisplayed().fetchSemanticsNode().boundsInRoot)
        compose.onAllNodesWithTag("experience-open").assertCountEquals(1)
        shelf.performScrollToIndex(0)

        fun toggleTwiceAtOriginalCoordinates() {
            val searchBounds = search.fetchSemanticsNode().boundsInRoot
            val compassBounds = compass.fetchSemanticsNode().boundsInRoot
            android.util.Log.i("AmiDiscoveryQA", "toolbar search=$searchBounds compass=$compassBounds")
            val root = compose.onRoot()
            repeat(2) {
                root.performTouchInput { click(searchBounds.center) }
                val cancel = compose.onNodeWithContentDescription("收起搜索")
                assertEquals(searchBounds, cancel.assertIsDisplayed().fetchSemanticsNode().boundsInRoot)
                assertEquals(compassBounds, compass.assertIsDisplayed().fetchSemanticsNode().boundsInRoot)
                root.performTouchInput { click(searchBounds.center) }
                assertEquals(searchBounds, search.assertIsDisplayed().fetchSemanticsNode().boundsInRoot)
            }
        }
        toggleTwiceAtOriginalCoordinates()
        compose.runOnIdle {
            val swapped = defaultLayout.shell.toMutableList()
            java.util.Collections.swap(swapped, swapped.indexOfFirst { it.type == "library_search" }, swapped.indexOfFirst { it.type == "discover" })
            layout = defaultLayout.copy(pages = mapOf(ExperiencePage.SHELL to swapped))
        }
        toggleTwiceAtOriginalCoordinates()
        compose.runOnIdle { layout = defaultLayout }
        search.performClick()
        compose.onNodeWithTag("personal-library-search").assertIsDisplayed()
        assertEquals(defaultBounds, assistant.assertIsDisplayed().fetchSemanticsNode().boundsInRoot)
        compose.onAllNodesWithTag("experience-open").assertCountEquals(1)
        compose.runOnIdle { layout = without("library_search") }
        compose.onNodeWithTag("personal-library-search").assertDoesNotExist()
        search.assertDoesNotExist()
        compass.assertIsDisplayed()

        compass.performClick()
        compose.onNodeWithText("网络搜索").performClick()
        compose.onNodeWithTag("online-search").assertIsDisplayed()
        assistant.assertIsDisplayed()
        compose.runOnIdle { layout = without("discover_search") }
        compose.onNodeWithTag("online-search").assertDoesNotExist()
        compass.performClick()
        compose.onNodeWithText("网络搜索").assertDoesNotExist()
        compose.onNodeWithText("私人 FM").assertIsDisplayed()
        compose.runOnIdle { layout = without("discover") }
        compose.onNodeWithText("私人 FM").assertDoesNotExist()
        compass.assertDoesNotExist()
        search.assertIsDisplayed()

        compose.runOnIdle { layout = defaultLayout.copy(hiddenSources = setOf("netease")) }
        source.assertDoesNotExist()
        toolbar.assertDoesNotExist()
        assertEquals(defaultBounds, assistant.assertIsDisplayed().fetchSemanticsNode().boundsInRoot)
        shelf.assertDoesNotExist()
        compose.onNodeWithText("登录网易云").assertDoesNotExist()
        compose.runOnIdle { layout = defaultLayout }
        source.assertIsSelected()
        shelf.assertIsDisplayed()
        verifyToolbarGeometry()
        compose.runOnIdle {
            assertTrue(cloud.configured.value)
            assertEquals(session, cloud.likes.value.session)
            assertEquals(requestCount, requests.size)
        }
    }

    @Test fun onlineFavoritesOnlyCollapseTheirToolbarOutsideSearch() {
        likedIds.clear()
        likedIds.addAll((201..235).reversed().map(Int::toString))
        val loaded = CloudLibraryState(library(), loaded = true)
        var state by mutableStateOf(CloudLibraryState())
        compose.setContent {
            AmiTheme("dark") {
                Surface {
                    OnlineLibraryContent(
                        cloud,
                        state,
                        true,
                        null,
                        {},
                        { _, _ -> },
                        {},
                        sourceSelector = { LibrarySourceSwitch(false, {}, {}) },
                    )
                }
            }
        }
        val list = compose.onNodeWithTag("online-tracks")
        val search = compose.onNodeWithContentDescription("搜索我喜欢")
        val source = compose.onNodeWithTag("library-source-local")
        search.assertIsDisplayed()
        compose.runOnIdle { state = loaded }
        compose.waitUntil(10000) { visible("红心歌曲 235") }
        list.dragLibraryContentBy(88.dp)
        search.assertDoesNotExist()
        source.assertDoesNotExist()
        presentedScreenshot("immersion-favorites-hidden")
        list.dragLibraryContentBy((-32).dp)
        search.assertIsDisplayed()
        presentedScreenshot("immersion-favorites-shown")

        search.performClick()
        val field = compose.onNodeWithTag("personal-library-search")
        field.performImeAction()
        list.dragLibraryContentBy(92.dp)
        field.assertIsDisplayed()
        source.assertIsDisplayed()
    }

    @Test fun collectionsSeparateSavedAlbumsCreatedPlaylistsAndRedHearts() =
        runBlocking(Dispatchers.IO) {
            val shelf = cloud.library()
            assertEquals(listOf("album:200", "album:201", "created:200"), shelf.collections.map { it.key })
            assertEquals("100", shelf.liked?.id)
            assertFalse(shelf.collections.any { it.kind in setOf("liked", "collected") })
            val album = shelf.collections.first { it.key == "album:200" }
            assertEquals("AMI · 界面验证", album.artist)
            val first = cloud.tracks(album)
            val second = cloud.tracks(album, first.nextOffset)
            assertEquals((1..35).map(Int::toString), (first.tracks + second.tracks).map { it.id })
            assertTrue(first.more)
            assertFalse(second.more)
            assertEquals(CloudAlbumSummary(35, 6_300_000), first.albumSummary)
            assertEquals(first.albumSummary, second.albumSummary)
            val albumWithMissingDuration = shelf.collections.first { it.key == "album:201" }
            assertEquals(CloudAlbumSummary(35, null), cloud.tracks(albumWithMissingDuration).albumSummary)
            val playlist = shelf.collections.first { it.kind == "created" }
            assertEquals(listOf("105", "101", "104"), cloud.tracks(playlist).tracks.map { it.id })
            assertEquals(listOf("201", "202"), cloud.tracks(shelf.liked!!).tracks.map { it.id })
        }

    @Test fun pullRefreshReordersOnlyTheShelfAndAlbumPaginationStillPlaysInOrder() {
        var state by mutableStateOf(CloudLibraryState(library(), loaded = true))
        var refreshes = 0
        val plays = mutableListOf<Pair<List<CloudTrack>, Int>>()
        compose.setContent {
            AmiTheme("light") {
                Surface {
                    OnlineLibraryContent(cloud, state, false, null, {
                        refreshes++
                        state = state.copy(library = state.library.copy(collections = shuffledShelf(state.library.collections, state.library.collections)))
                    }, { rows, index -> plays += rows to index }, {})
                }
            }
        }
        compose.onNodeWithTag("online-shelf").assertIsDisplayed()
        compose.onNodeWithContentDescription("刷新网易云").assertDoesNotExist()
        compose.onNodeWithContentDescription("网易云账号").assertDoesNotExist()
        compose.onNodeWithText("歌曲").assertDoesNotExist()
        screenshot("online-library")
        compose.onNodeWithTag("collection-album:200").performClick()
        compose.onNodeWithTag("online-refresh-indicator").assertDoesNotExist()
        compose.waitUntil(10000) { visible("专辑曲目 01") }
        compose.onNodeWithText("35 首歌曲 · 105:00").assertIsDisplayed()
        compose.onNodeWithText("专辑曲目 01").performClick()
        compose.onNodeWithTag("online-tracks").performScrollToIndex(28)
        compose.waitUntil(10000) { requests.any { it.first == "v3/song/detail" && it.second.optString("c").contains("31") } }
        compose.onNodeWithContentDescription("返回曲库").performClick()
        val albumReads = requests.count { it.first.startsWith("v1/album/") || it.first == "v3/song/detail" }
        compose.onNodeWithTag("collection-album:201").performClick()
        compose.waitUntil(10000) { visible("专辑曲目 01") }
        compose.onNodeWithText("35 首歌曲").assertIsDisplayed()
        compose.onNodeWithContentDescription("返回曲库").performClick()
        val afterOtherAlbum = requests.count { it.first.startsWith("v1/album/") || it.first == "v3/song/detail" }
        assertTrue(afterOtherAlbum > albumReads)
        compose.onNodeWithTag("collection-album:200").performClick()
        compose.onNodeWithText("专辑曲目 01").assertIsDisplayed()
        compose.onNodeWithText("35 首歌曲 · 105:00").assertIsDisplayed()
        compose.onNodeWithTag("online-refresh-indicator").assertDoesNotExist()
        assertEquals(
            "Other albums must not evict this loaded album",
            afterOtherAlbum,
            requests.count { it.first.startsWith("v1/album/") || it.first == "v3/song/detail" },
        )
        compose.onNodeWithTag("online-tracks").performTouchInput { swipeDown() }
        compose.waitUntil(10000) {
            requests.count { it.first.startsWith("v1/album/") || it.first == "v3/song/detail" } > afterOtherAlbum
        }
        compose.onNodeWithTag("online-refresh-indicator").assertDoesNotExist()
        screenshot("online-album-details")
        compose.onNodeWithContentDescription("返回曲库").performClick()
        compose.onNodeWithTag("online-refresh-indicator").assertExists()
        val before = state.library.collections.map { it.key }
        compose.onNodeWithTag("online-shelf").performTouchInput { swipeDown() }
        compose.waitUntil(5000) { refreshes > 0 }
        compose.runOnIdle {
            assertNotEquals(before, state.library.collections.map { it.key })
            assertEquals(
                before.toSet(),
                state.library.collections
                    .map { it.key }
                    .toSet(),
            )
            assertEquals(1, plays.size)
            assertEquals((1..30).map(Int::toString), plays.single().first.map { it.id })
            assertEquals(0, plays.single().second)
        }
        runBlocking { cloud.disconnect() }
        assertNull("Album metadata must be cleared on account change", cloud.savedPage(false, "album:200"))
    }

    @Test fun favoritesUseTheRedHeartPlaylistAndSearchRemainsAvailable() {
        val state = CloudLibraryState(library(), loaded = true)
        var favorites by mutableStateOf(true)
        val played = mutableListOf<String>()
        compose.setContent {
            AmiTheme("dark") {
                Surface {
                    key(favorites) {
                        OnlineLibraryContent(cloud, state, favorites, null, {}, { rows, index -> played += rows[index].id }, {})
                    }
                }
            }
        }
        compose.waitUntil(10000) { visible("红心歌曲 201") }
        compose.onNodeWithText("红心歌曲 201").performClick()
        compose.onNodeWithText("红心歌曲 202").assertIsDisplayed()
        compose.onNodeWithText("夜里听海").assertDoesNotExist()
        screenshot("online-favorites")
        val before = requests.size
        compose.runOnIdle {
            assertEquals(listOf("201"), played)
            favorites = false
        }
        compose.onNodeWithTag("online-search").assertDoesNotExist()
        compose.runOnIdle { favorites = true }
        compose.onNodeWithText("红心歌曲 201").assertIsDisplayed()
        compose.runOnIdle {
            assertEquals("Returning to favorites must reuse its page", before, requests.size)
            favorites = false
        }
        compose.onNodeWithContentDescription("发现音乐").performClick()
        compose.onNodeWithText("网络搜索").performClick()
        compose.onNodeWithTag("online-search").performTextInput("晚风")
        compose.onNodeWithTag("online-search").performImeAction()
        compose.waitUntil(10000) { visible("搜索歌曲 301") }
        compose.onNodeWithText("搜索歌曲 301").performClick()
        compose.runOnIdle { assertEquals(listOf("201", "301"), played) }
        assertEquals("晚风", requests.last { it.first == "cloudsearch/pc" }.second.getString("s"))
    }

    @Test fun personalSearchRestoresItsDraftAndModeWithinALoginWithoutTakingFocus() {
        val state = CloudLibraryState(library(), loaded = true, session = cloud.likes.value.session)
        var mounted by mutableStateOf(true)
        var active by mutableStateOf(true)
        compose.setContent {
            val saved = rememberSaveableStateHolder()
            AmiTheme("light") {
                if (mounted) {
                    saved.SaveableStateProvider("personal-search-visit") {
                        OnlineLibraryContent(cloud, state, false, null, {}, { _, _ -> }, {}, searchActive = active)
                    }
                }
            }
        }
        compose.onNodeWithContentDescription("搜索曲库").performClick()
        val field = compose.onNodeWithTag("personal-library-search")
        field.performTextInput("曲目 35")
        field.performImeAction()
        compose.onNodeWithTag("personal-search-collections").performClick()
        compose.waitUntil(10_000) { visible("晚风与回声") }
        compose.runOnIdle { active = false }
        field.assertDoesNotExist()
        compose.runOnIdle { active = true }
        field.assertTextContains("曲目 35").assertIsNotFocused()
        compose.waitUntil(10_000) { visible("晚风与回声") }

        compose.runOnIdle { mounted = false }
        field.assertDoesNotExist()
        compose.runOnIdle { mounted = true }
        field.assertTextContains("曲目 35").assertIsNotFocused()
        compose.waitUntil(10_000) { visible("晚风与回声") }
        compose.onNodeWithContentDescription("收起搜索").performClick()
        compose.onNodeWithContentDescription("搜索曲库").performClick()
        field.assert(SemanticsMatcher.expectValue(SemanticsProperties.EditableText, AnnotatedString("")))
        field.performTextInput("旧账号的搜索")
        compose.runOnIdle { mounted = false }
        field.assertDoesNotExist()
        runBlocking(Dispatchers.IO) { cloud.login("MUSIC_U=qa-second-account") }
        compose.runOnIdle { mounted = true }
        field.assertDoesNotExist()
        compose.onNodeWithContentDescription("搜索曲库").performClick()
        field.assert(SemanticsMatcher.expectValue(SemanticsProperties.EditableText, AnnotatedString("")))
    }

    @Test fun aRestoredPersonalSearchKeepsTheSpotInItsSongMatches() {
        val state = CloudLibraryState(library(), loaded = true, session = cloud.likes.value.session)
        var onLibrary by mutableStateOf(true)
        compose.setContent {
            val saved = rememberSaveableStateHolder()
            AmiTheme("light") {
                if (onLibrary) {
                    saved.SaveableStateProvider("personal-search-songs") {
                        OnlineLibraryContent(cloud, state, false, null, {}, { _, _ -> }, {})
                    }
                }
            }
        }
        compose.onNodeWithContentDescription("搜索曲库").performClick()
        val field = compose.onNodeWithTag("personal-library-search")
        field.performTextInput("专辑曲目")
        field.performImeAction()
        compose.waitUntil(10_000) { visible("专辑曲目 01") }
        compose.onNodeWithTag("online-tracks").performScrollToNode(hasText("专辑曲目 22"))
        val match = compose.onNodeWithText("专辑曲目 22")
        val before = match.fetchSemanticsNode().boundsInRoot
        compose.runOnIdle { onLibrary = false }
        field.assertDoesNotExist()
        compose.runOnIdle { onLibrary = true }
        compose.waitUntil(10_000) { visible("专辑曲目 22") }
        field.assertTextContains("专辑曲目").assertIsNotFocused()
        assertEquals(before.top, match.fetchSemanticsNode().boundsInRoot.top, 2f)
    }

    @Test fun personalLibrarySearchFindsLaterSongsAndRestoresTheQueryAfterAlbumDetail() {
        restrictedTrackId = 34
        val state = CloudLibraryState(library(), loaded = true)
        val played = mutableListOf<String>()
        compose.setContent {
            AmiTheme("light") {
                Surface {
                    OnlineLibraryContent(
                        cloud,
                        state,
                        false,
                        null,
                        {},
                        { rows, index -> played += rows[index].id },
                        {},
                        sourceSelector = { LibrarySourceSwitch(false, {}, {}) },
                    )
                }
            }
        }
        val beforeSearch = requests.size
        compose.onNodeWithContentDescription("搜索曲库").performClick()
        val search = compose.onNodeWithTag("personal-library-search")
        search.assertIsDisplayed()
        assertEquals(beforeSearch, requests.size)
        val field = search.fetchSemanticsNode().boundsInRoot
        assertTrue(
            compose
                .onNodeWithTag("collection-toolbar")
                .fetchSemanticsNode()
                .boundsInRoot.bottom <= field.top,
        )
        assertTrue(
            compose
                .onNodeWithTag("online-shelf")
                .fetchSemanticsNode()
                .boundsInRoot.top < field.top,
        )

        search.performTextInput("曲目 35")
        search.performImeAction()
        compose.waitUntil(10000) { visible("专辑曲目 35") }
        screenshot("personal-library-search")
        compose.onNodeWithText("专辑曲目 35").performClick()
        compose.runOnIdle { assertEquals(listOf("35"), played) }
        compose.onNodeWithText("专辑与歌单").performClick()
        compose.waitUntil(10000) { visible("晚风与回声") }
        compose.onNodeWithText("晚风与回声").performClick()
        compose.onNodeWithContentDescription("返回曲库").performClick()
        search.assertTextContains("曲目 35")
        compose.onNodeWithText("晚风与回声").assertIsDisplayed()

        search.performTextReplacement("听海")
        search.performImeAction()
        compose.waitUntil(10000) { visible("夜里听海") }
        compose.onNodeWithText("夜里听海").assertIsDisplayed()
        compose.onNodeWithText("别人创建的歌单").assertDoesNotExist()

        search.performTextReplacement("曲目 34")
        search.performImeAction()
        compose.onNodeWithTag("personal-search-songs").performClick()
        compose.waitUntil(10000) { visible("专辑曲目 34") }
        compose.onNodeWithText("专辑曲目 34").performClick()
        compose.onNodeWithText("当前账号暂时无法播放这首歌").assertIsDisplayed()
        compose.runOnIdle { assertEquals(listOf("35"), played) }
        assertFalse(requests.any { it.first == "cloudsearch/pc" })
    }

    @Test fun personalFavoritesSearchMatchesArtistAndFindsRedHeartsPastTheFirstPage() {
        likedIds.clear()
        likedIds.addAll((201..235).reversed().map(Int::toString))
        val state = CloudLibraryState(library(), loaded = true)
        val played = mutableListOf<String>()
        compose.setContent {
            AmiTheme("dark") {
                Surface {
                    OnlineLibraryContent(cloud, state, true, null, {}, { rows, index -> played += rows[index].id }, {})
                }
            }
        }
        compose.waitUntil(10000) { visible("红心歌曲 235") }
        val beforeSearch = requests.size
        compose.onNodeWithText("红心歌曲 201").assertDoesNotExist()
        compose.onNodeWithContentDescription("搜索我喜欢").performClick()
        val search = compose.onNodeWithTag("personal-library-search")
        search.performTextInput("  ami · 界面验证  ")
        search.performImeAction()
        compose.waitUntil(10000) { visible("红心歌曲 235") }
        compose.onNodeWithContentDescription("最近喜欢的 30 首歌曲封面").assertDoesNotExist()
        val list = compose.onNodeWithTag("online-tracks")
        val fieldBounds = search.fetchSemanticsNode().boundsInRoot
        assertTrue(list.fetchSemanticsNode().boundsInRoot.top < fieldBounds.top)
        assertTrue(
            compose
                .onNodeWithText("红心歌曲 235")
                .fetchSemanticsNode()
                .boundsInRoot.top >= fieldBounds.bottom,
        )
        list.dragLibraryContentBy(240.dp)
        assertEquals(fieldBounds, search.fetchSemanticsNode().boundsInRoot)

        search.performTextReplacement("歌曲 201")
        search.performImeAction()
        compose.waitUntil(10000) { visible("红心歌曲 201") }
        compose.onNodeWithText("红心歌曲 235").assertDoesNotExist()
        screenshot("personal-favorites-search")
        compose.onNodeWithText("红心歌曲 201").performClick()
        compose.runOnIdle { assertEquals(listOf("201"), played) }

        favoriteSnapshotIds = likedIds.filterNot { it == "201" }
        runBlocking(Dispatchers.IO) { cloud.refreshLikes() }
        compose.waitUntil(10000) { visible("没有找到匹配的音乐") }
        compose.onNodeWithText("红心歌曲 201").assertDoesNotExist()
        assertFalse(requests.drop(beforeSearch).any { it.first in setOf("cloudsearch/pc", "album/sublist") || it.first.startsWith("v1/album/") })
        compose.onNodeWithContentDescription("收起搜索").performClick()
        compose.onNodeWithContentDescription("最近喜欢的 30 首歌曲封面").assertIsDisplayed()
        compose.onNodeWithText("红心歌曲 235").assertIsDisplayed()
    }

    @Test fun personalSearchBatchesLargePlaylistsAndReusesReadPagesForNewTerms() =
        runBlocking(Dispatchers.IO) {
            createdPlaylistIds = (105..304).map(Int::toString)
            val sources = cloud.library().collections.filter { it.kind == "created" }
            val session = cloud.likes.value.session
            requests.clear()

            val cold = cloud.searchPersonalLibrary(sources, "歌曲 304", session, false).last()
            assertEquals(listOf("304"), cold.tracks.map { it.id })
            assertEquals(
                listOf(90, 90, 20),
                requests.filter { it.first == "v3/song/detail" }.map { JSONArray(it.second.getString("c")).length() },
            )
            assertEquals(1, requests.count { it.first == "v6/playlist/detail" })
            requests.clear()

            val refined = cloud.searchPersonalLibrary(sources, "歌曲 197", session, false).last()
            assertEquals(listOf("197"), refined.tracks.map { it.id })
            assertTrue(requests.isEmpty())

            cloud.refreshCatalog()
            assertEquals(
                listOf("197"),
                cloud
                    .searchPersonalLibrary(sources, "歌曲 197", session, false)
                    .last()
                    .tracks
                    .map { it.id },
            )
            assertEquals(1, requests.count { it.first == "v6/playlist/detail" })
        }

    @Test fun personalSearchShowsOtherSourcesWhileAnAlbumRequestIsWaiting() =
        runBlocking(Dispatchers.IO) {
            val sources = cloud.library().collections.filter { it.id == "200" || it.kind == "created" }
            val gate = java.util.concurrent.CountDownLatch(1)
            searchAlbumGate = gate
            val found = CompletableDeferred<Unit>()
            val search =
                async {
                    cloud.searchPersonalLibrary(sources, "歌曲 105", cloud.likes.value.session, false).collect {
                        if (it.tracks.any { track -> track.id == "105" }) found.complete(Unit)
                    }
                }
            try {
                withTimeout(5000) { found.await() }
                assertEquals(1L, gate.count)
            } finally {
                gate.countDown()
            }
            search.await()
        }

    @Test fun personalSearchKeepsHitsWhenACollectionFailsAndCanRetry() {
        secondAlbumStatus = 500
        val state = CloudLibraryState(library(), loaded = true)
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, 1.5f)) {
                AmiTheme("dark") {
                    Surface {
                        Box(Modifier.width(320.dp).height(700.dp)) {
                            OnlineLibraryContent(
                                cloud,
                                state,
                                false,
                                null,
                                {},
                                { _, _ -> },
                                {},
                                sourceSelector = { LibrarySourceSwitch(false, {}, {}) },
                            )
                        }
                    }
                }
            }
        }
        compose.onNodeWithContentDescription("搜索曲库").performClick()
        val search = compose.onNodeWithTag("personal-library-search")
        search.performTextInput("歌曲 105")
        search.performImeAction()
        compose.waitUntil(10000) {
            visible("歌单歌曲 105") && compose.onAllNodes(hasText("重试") and isEnabled()).fetchSemanticsNodes().isNotEmpty()
        }
        screenshot("personal-search-large-text")
        val beforeRetry = requests.size
        secondAlbumStatus = 200
        compose.onNodeWithText("重试").performClick()
        compose.waitUntil(10000) {
            requests.drop(beforeRetry).any { it.first == "v1/album/201" } &&
                compose.onAllNodesWithTag("personal-library-search-loading").fetchSemanticsNodes().isEmpty() && !visible("重试")
        }
        compose.onNodeWithText("歌单歌曲 105").assertIsDisplayed()
        assertFalse(requests.drop(beforeRetry).any { it.first in setOf("v1/album/200", "v6/playlist/detail") })
    }

    @Test fun personalSearchDiscardsAnAlbumResponseAfterLogoutAndRelogin() {
        val state = CloudLibraryState(library(), loaded = true)
        val gate = java.util.concurrent.CountDownLatch(1)
        searchAlbumGate = gate
        compose.setContent {
            AmiTheme("light") {
                Surface { OnlineLibraryContent(cloud, state, false, null, {}, { _, _ -> }, {}) }
            }
        }
        compose.onNodeWithContentDescription("搜索曲库").performClick()
        val search = compose.onNodeWithTag("personal-library-search")
        search.performTextInput("曲目 35")
        search.performImeAction()
        compose.waitUntil(10000) { requests.any { it.first == "v1/album/200" } }
        runBlocking(Dispatchers.IO) {
            cloud.disconnect()
            cloud.login("MUSIC_U=qa-only-not-a-real-session")
        }
        searchAlbumGate = null
        gate.countDown()
        compose.onNodeWithContentDescription("搜索曲库").assertIsDisplayed()
        search.assertDoesNotExist()
        compose.onNodeWithText("专辑曲目 35").assertDoesNotExist()
    }

    @Test fun emptyPersonalAlbumContinuesWithItsQueryAndReturnsAfterReadingThePublicAlbum() {
        val state = CloudLibraryState(library(), loaded = true, session = cloud.likes.value.session)
        compose.setContent { AmiTheme("light") { OnlineLibraryContent(cloud, state, false, null, {}, { _, _ -> error("Read started playback") }, {}) } }
        val search = compose.onNodeWithContentDescription("搜索曲库")
        val initialBounds = search.fetchSemanticsNode().boundsInRoot
        search.performClick()
        val field = compose.onNodeWithTag("personal-library-search")
        field.performTextInput("遥远唱片")
        field.performImeAction()
        compose.onNodeWithTag("personal-search-collections").performClick()
        compose.waitUntil(10_000) { compose.onAllNodesWithTag("personal-search-online").fetchSemanticsNodes().size == 1 }
        assertFalse(requests.any { it.first == "cloudsearch/pc" })
        compose.onNodeWithTag("personal-search-online").performClick()
        val album = compose.onNodeWithTag("collection-album:1021")
        compose.waitUntil(10_000) { visible("遥远唱片") && compose.onAllNodesWithTag("collection-album:1021").fetchSemanticsNodes().isNotEmpty() }
        val network = requests.filter { it.first == "cloudsearch/pc" }
        assertEquals(listOf(10), network.map { it.second.getInt("type") })
        assertEquals("遥远唱片", network.single().second.getString("s"))
        album.performClick()
        compose.waitUntil(10_000) { visible("专辑曲目 01") }
        compose.onNodeWithContentDescription("返回曲库").performClick()
        album.assertIsDisplayed()
        compose.onNodeWithContentDescription("返回曲库").performClick()
        field.assertTextContains("遥远唱片")
        assertEquals(initialBounds, compose.onNodeWithContentDescription("收起搜索").fetchSemanticsNode().boundsInRoot)
    }

    @Test fun appRestoresAPublicAlbumOpenedFromLocalSearchAndReturnsToItsOriginalShelfPosition() {
        val previousQueueCleanup = cloud.clearPlaybackOnlineQueue
        LocalLibraryFixture(context, { isolated -> LibraryRepository(isolated) { cloud } }).use { fixture ->
            val repo = fixture.repository
            repo.db.transaction {
                repeat(40) { i ->
                    val label = "本地唱片 ${i.toString().padStart(2, '0')}"
                    repo.db.upsert(Song("local-$i", "file:///fixture/$i", folder = "fixture", album = label, title = label))
                }
            }
            runBlocking { fixture.load() }
            val owner = ViewModelStore()
            val mounted = mutableStateOf(true)
            val model =
                compose.runOnIdle {
                    AmiViewModel(
                        context.applicationContext as AmiApplication,
                        { library, models -> TranslationClient(library, models) },
                        experienceStore = ExperienceStore({ null }, { error("Search must not modify the layout") }),
                        repository = repo,
                    ).also { owner.put("local-to-public-search", it) }
                }
            try {
                val restoration = StateRestorationTester(compose)
                restoration.setContent { if (mounted.value) AmiApp(model, {}, {}, {}, {}, {}) }
                val grid = compose.onNodeWithTag("local-album-grid")
                compose.waitUntil(10_000) { compose.onAllNodesWithTag("local-album-grid").fetchSemanticsNodes().isNotEmpty() }
                grid.performScrollToIndex(24)
                val anchor = compose.onNodeWithTag("local-album:${repo.library.value.albums[24].key}")

                fun anchorTop() =
                    anchor
                        .assertIsDisplayed()
                        .fetchSemanticsNode()
                        .boundsInRoot.top
                val before = anchorTop()
                compose.onNodeWithContentDescription("搜索本地音乐").performClick()
                val local = compose.onNodeWithTag("library-search")
                val beforeCatalog = requests.count { it.first == "cloudsearch/pc" }
                local.performTextInput("专辑曲目 01")
                compose.waitUntil(10_000) { visible("专辑曲目 01") }
                compose.onNodeWithText("网易云收藏").assertExists()
                compose.onNodeWithText("本地曲库").assertExists()
                assertEquals(beforeCatalog, requests.count { it.first == "cloudsearch/pc" })
                local.performTextReplacement("独立发行")
                local.performImeAction()
                val network = compose.onNodeWithTag("local-search-online")
                compose.waitUntil(10_000) { compose.onAllNodesWithTag("local-search-online").fetchSemanticsNodes().isNotEmpty() }
                network.performClick()
                val publicCard = compose.onNodeWithTag("collection-album:1021")
                val online = compose.onNodeWithTag("online-search")
                compose.waitUntil(10_000) { compose.onAllNodesWithTag("collection-album:1021").fetchSemanticsNodes().isNotEmpty() }
                online.assertTextContains("独立发行").assertIsNotFocused()
                publicCard.performClick()
                compose.waitUntil(10_000) { visible("专辑曲目 01") }
                restoration.emulateSavedInstanceStateRestore()
                compose.waitUntil(10_000) { visible("专辑曲目 01") }
                local.assertDoesNotExist()
                val back = compose.onNodeWithContentDescription("返回曲库")
                back.performClick()
                online.assertTextContains("独立发行").assertIsNotFocused()
                compose.waitUntil(10_000) { compose.onAllNodesWithTag("collection-album:1021").fetchSemanticsNodes().isNotEmpty() }
                publicCard.assertIsDisplayed()
                back.performClick()
                local.assertTextContains("独立发行")
                network.assertIsDisplayed()
                compose.onNodeWithContentDescription("收起搜索").performClick()
                assertEquals(before, anchorTop(), 1f)

                compose.onNodeWithContentDescription("搜索本地音乐").performClick()
                local.performTextReplacement("厂牌新作")
                local.performImeAction()
                val restrictions =
                    listOf(
                        """[{"op":"hide_source","id":"netease"}]""",
                        """[{"op":"remove","id":"discover_search"}]""",
                    )
                for (restriction in restrictions) {
                    compose.waitUntil(10_000) { compose.onAllNodesWithTag("local-search-online").fetchSemanticsNodes().isNotEmpty() }
                    network.performClick()
                    compose.waitUntil(10_000) { compose.onAllNodesWithTag("collection-album:1021").fetchSemanticsNodes().isNotEmpty() }
                    online.assertTextContains("厂牌新作")
                    val shell = model.experiences.state.value
                    assertTrue(runBlocking { model.experiences.edit(ExperiencePage.SHELL, shell.layout.shell, shell.revision, JSONArray(restriction), preview = true).ok })
                    compose.waitUntil(10_000) { compose.onAllNodesWithTag("library-search").fetchSemanticsNodes().isNotEmpty() }
                    local.assertTextContains("厂牌新作")
                    network.assertDoesNotExist()
                    online.assertDoesNotExist()

                    restoration.emulateSavedInstanceStateRestore()
                    local.assertTextContains("厂牌新作")
                    network.assertDoesNotExist()
                    assertTrue(runBlocking { model.experiences.cancelPreview(model.experiences.state.value.revision).ok })
                    compose.waitUntil(10_000) { compose.onAllNodesWithTag("local-search-online").fetchSemanticsNodes().isNotEmpty() }
                    network.assertIsDisplayed()
                    local.assertTextContains("厂牌新作")
                    online.assertDoesNotExist()
                }
            } finally {
                compose.runOnIdle { mounted.value = false }
                compose.runOnIdle { owner.clear() }
                cloud.clearPlaybackOnlineQueue = previousQueueCleanup
            }
        }
    }

    @Test fun restoredPublicAlbumKeepsItsEditedQueryAndCannotReopenAfterAnAccountSwitch() {
        val session = cloud.likes.value.session
        val state = CloudLibraryState(loaded = true, session = session)
        val restore = StateRestorationTester(compose)
        restore.setContent {
            val likes by cloud.likes.collectAsStateWithLifecycle()
            AmiTheme("light") {
                OnlineLibraryContent(
                    cloud,
                    state,
                    false,
                    null,
                    {},
                    { _, _ -> error("Reading an album must not start playback") },
                    {},
                    fromLocal = LibraryNetworkQuery("本地原词", true).takeIf { likes.session == session },
                )
            }
        }
        val field = compose.onNodeWithTag("online-search")
        val card = compose.onNodeWithTag("collection-album:1021")
        compose.waitUntil(10_000) { requests.any { it.first == "cloudsearch/pc" && it.second.getString("s") == "本地原词" } }
        field.performTextReplacement("遥远唱片修订")
        field.performImeAction()
        compose.waitUntil(10_000) { requests.any { it.first == "cloudsearch/pc" && it.second.getString("s") == "遥远唱片修订" } }
        compose.waitUntil(10_000) { compose.onAllNodesWithTag("collection-album:1021").fetchSemanticsNodes().isNotEmpty() }
        card.performClick()
        compose.waitUntil(10_000) { visible("专辑曲目 01") }
        val beforeRestore = requests.count { it.first == "cloudsearch/pc" }
        restore.emulateSavedInstanceStateRestore()
        compose.waitUntil(10_000) { visible("专辑曲目 01") }
        compose.onNodeWithText("专辑曲目 01").assertIsDisplayed()
        assertEquals(beforeRestore, requests.count { it.first == "cloudsearch/pc" })
        compose.onNodeWithContentDescription("返回曲库").performClick()
        field.assertTextContains("遥远唱片修订").assertIsNotFocused()
        compose.waitUntil(10_000) { compose.onAllNodesWithTag("collection-album:1021").fetchSemanticsNodes().isNotEmpty() }
        card.performClick()
        compose.waitUntil(10_000) { visible("专辑曲目 01") }
        runBlocking(Dispatchers.IO) { cloud.login("MUSIC_U=qa-second-account") }
        compose.waitUntil(10_000) { !visible("专辑曲目 01") }
        field.assertDoesNotExist()
        card.assertDoesNotExist()
    }

    @Test fun publicSearchRetriesOnlyTheVisibleSongsOrAlbums() {
        val state = CloudLibraryState(loaded = true, session = cloud.likes.value.session)
        failedPublicSearchTypes = setOf(1, 10)
        compose.setContent { AmiTheme("light") { OnlineLibraryContent(cloud, state, false, null, {}, { _, _ -> }, {}) } }
        compose.onNodeWithContentDescription("发现音乐").performClick()
        compose.onNodeWithText("网络搜索").performClick()
        val field = compose.onNodeWithTag("online-search")
        field.performTextInput("晚风")
        field.performImeAction()
        compose.waitUntil(10_000) { visible("重试") }
        compose.onNodeWithTag("global-search-albums").performClick()
        compose.waitUntil(10_000) { visible("重新查找专辑") }
        compose.onNodeWithText("重试").assertDoesNotExist()
        failedPublicSearchTypes = setOf(1)
        compose.onNodeWithText("重新查找专辑").performClick()
        compose.waitUntil(10_000) { visible("遥远唱片") }
        compose.onNodeWithTag("global-search-songs").performClick()
        compose.waitUntil(10_000) { visible("重试") }
        compose.onNodeWithText("重新查找专辑").assertDoesNotExist()
        failedPublicSearchTypes = emptySet()
        compose.onNodeWithText("重试").performClick()
        compose.waitUntil(10_000) { visible("搜索歌曲 301") }
        assertEquals(listOf(1, 10, 10, 1, 1), requests.filter { it.first == "cloudsearch/pc" }.map { it.second.getInt("type") })
    }

    @Test fun globalSearchRestoresWithinTheSameLoginButClearsAtAnAccountSwitch() {
        val state = CloudLibraryState(library(), loaded = true, session = cloud.likes.value.session)
        var onLibrary by mutableStateOf(true)
        compose.setContent {
            val saved = rememberSaveableStateHolder()
            AmiTheme("light") {
                if (onLibrary) {
                    saved.SaveableStateProvider("online-library") {
                        OnlineLibraryContent(cloud, state, false, null, {}, { _, _ -> }, {})
                    }
                }
            }
        }
        compose.onNodeWithContentDescription("发现音乐").performClick()
        compose.onNodeWithText("网络搜索").performClick()
        val search = compose.onNodeWithTag("online-search")
        search.performTextInput("晚风")
        search.performImeAction()
        compose.waitUntil(10000) { visible("搜索歌曲 301") }

        compose.runOnIdle { onLibrary = false }
        search.assertDoesNotExist()
        compose.runOnIdle { onLibrary = true }
        search.assertTextContains("晚风").assertIsNotFocused()
        compose.runOnIdle { onLibrary = false }
        search.assertDoesNotExist()

        val before = requests.count { it.first == "cloudsearch/pc" }
        runBlocking(Dispatchers.IO) { cloud.login("MUSIC_U=qa-second-account") }
        compose.runOnIdle { onLibrary = true }
        compose.onNodeWithContentDescription("搜索曲库").assertIsDisplayed()
        search.assertDoesNotExist()
        assertEquals(before, requests.count { it.first == "cloudsearch/pc" })
    }

    @Test fun immersiveCoverWallUsesThirtyCachedTracksAndDoesNotBreakPaginationOrLikeUpdates() {
        likedIds.clear()
        likedIds.addAll((201..235).reversed().map(Int::toString))
        val state = CloudLibraryState(library(), loaded = true)
        val liked = state.library.liked!!
        val folder = File(context.cacheDir, "qa-wall").apply { mkdirs() }
        try {
            val prefix = runBlocking(Dispatchers.IO) { cloud.tracks(liked) }
            val cached =
                prefix.copy(
                    tracks =
                        prefix.tracks.mapIndexed { index, track ->
                            val cover = File(folder, "${track.id}.png")
                            val bitmap = Bitmap.createBitmap(128, 128, Bitmap.Config.ARGB_8888)
                            val canvas = android.graphics.Canvas(bitmap)
                            val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
                            paint.color = android.graphics.Color.HSVToColor(floatArrayOf(index * 29f % 360, .6f, .7f))
                            canvas.drawColor(paint.color)
                            paint.color = android.graphics.Color.HSVToColor(floatArrayOf((index * 29f + 60) % 360, .45f, .95f))
                            canvas.drawCircle(90f, 38f, 65f, paint)
                            paint.color = android.graphics.Color.WHITE
                            paint.alpha = 150
                            paint.textSize = 50f
                            canvas.drawText("${index + 1}", 12f, 112f, paint)
                            cover.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
                            bitmap.recycle()
                            track.copy(cover = cover.path)
                        },
                )
            cloud.savePage(true, liked.key, cached)
            runBlocking(Dispatchers.IO) { cloud.refreshLikes() }
            val metadataReads = requests.count { it.first == "v3/song/detail" }
            compose.setContent {
                AmiTheme("light") {
                    OnlineLibraryContent(
                        cloud,
                        state,
                        true,
                        null,
                        {},
                        { _, _ -> },
                        {},
                        onFavorite = { runBlocking(Dispatchers.IO) { cloud.toggleLike(it) } },
                    )
                }
            }
            compose.onNodeWithContentDescription("最近喜欢的 30 首歌曲封面").assertIsDisplayed()
            compose.onNodeWithTag("favorite-wall-235", useUnmergedTree = true).assertExists()
            compose.onNodeWithTag("favorite-wall-206", useUnmergedTree = true).assertExists()
            compose.onNodeWithTag("favorite-wall-205", useUnmergedTree = true).assertDoesNotExist()
            compose.waitUntil(15000) {
                val keys =
                    context.imageLoader.memoryCache
                        ?.keys
                        .orEmpty()
                cached.tracks.take(30).all { track -> keys.any { it.key.contains(track.cover!!) } }
            }
            presentedScreenshot("glass-favorites-wall")
            assertEquals("The wall reuses the loaded prefix", metadataReads, requests.count { it.first == "v3/song/detail" })
            compose.onNodeWithContentDescription("红心歌曲 235：取消喜欢").assertDoesNotExist()
            runBlocking(Dispatchers.IO) { cloud.toggleLike(cached.tracks.first()) }
            compose.waitUntil(5000) { "235" !in cloud.likes.value.ids }
            compose.onNodeWithTag("favorite-wall-235", useUnmergedTree = true).assertDoesNotExist()
            compose.onNodeWithTag("favorite-wall-206", useUnmergedTree = true).assertExists()
            compose.onNodeWithTag("online-tracks").performScrollToIndex(28)
            compose.waitUntil(10000) { cloud.savedPage(true, liked.key)?.tracks?.size == 34 }
            compose.onNodeWithTag("online-tracks").performScrollToIndex(34)
            compose.onNodeWithText("红心歌曲 201").assertIsDisplayed()
        } finally {
            folder.deleteRecursively()
        }
    }

    @Test fun navigationRefreshKeepsTheOnlineShelfAtTheTopAcrossBothResponses() {
        val cards = (1..40).map { CloudPlaylist(it.toString(), "专辑 $it", null, 1, "album") }
        var state by mutableStateOf(CloudLibraryState(CloudLibrary(cards), loaded = true))
        var request by mutableIntStateOf(0)
        var refreshes = 0
        compose.setContent {
            AmiTheme("light") {
                Surface {
                    OnlineLibraryContent(cloud, state, false, null, { refreshes++ }, { _, _ -> }, {}, refreshRequest = request)
                }
            }
        }
        val first = compose.onNodeWithTag("collection-${cards.first().key}")
        val top = first.fetchSemanticsNode().boundsInRoot.top
        val shelf = compose.onNodeWithTag("online-shelf")
        shelf.performScrollToIndex(24)
        first.assertDoesNotExist()

        compose.runOnIdle { request++ }
        compose.waitUntil(5000) { refreshes == 1 }
        assertEquals(
            top,
            first
                .assertIsDisplayed()
                .fetchSemanticsNode()
                .boundsInRoot.top,
            1f,
        )

        for (shift in listOf(12, 24)) {
            val reordered = cards.drop(shift) + cards.take(shift)
            compose.runOnIdle { state = state.copy(library = CloudLibrary(reordered)) }
            val newFirst = compose.onNodeWithTag("collection-${reordered.first().key}")
            assertEquals(
                top,
                newFirst
                    .assertIsDisplayed()
                    .fetchSemanticsNode()
                    .boundsInRoot.top,
                1f,
            )
        }
        compose.runOnIdle { assertEquals(1, refreshes) }
    }

    @Test fun explicitFavoritesRefreshFetchesAgainAndShelfRefreshMovesTheFirstCard() {
        var state by mutableStateOf(CloudLibraryState(library(), loaded = true))
        var request by mutableIntStateOf(0)
        var favorites by mutableStateOf(true)
        compose.setContent {
            AmiTheme("light") {
                Surface {
                    key(favorites) {
                        OnlineLibraryContent(cloud, state, favorites, null, {
                            state = state.copy(library = state.library.copy(collections = shuffledShelf(state.library.collections, state.library.collections)))
                        }, { _, _ -> }, {}, refreshRequest = request)
                    }
                }
            }
        }
        try {
            compose.waitUntil(10000) { visible("红心歌曲 201") }
        } catch (failure: Throwable) {
            android.util.Log.e("AmiCloudQA", "Favorites initial load: configured=${cloud.configured.value}, requests=${requests.map { it.first }}")
            compose.onRoot(useUnmergedTree = true).printToLog("AmiCloudQA")
            throw failure
        }
        val count = requests.count { it.first == "v6/playlist/detail" }
        compose.runOnIdle { request++ }
        compose.waitUntil(10000) { requests.count { it.first == "v6/playlist/detail" } > count }
        compose.runOnIdle {
            request = 0
            favorites = false
        }

        fun visibleBounds(tag: String): Rect {
            // The shelf can remeasure as covers load. Read the live node on the layout thread.
            val node = compose.onAllNodesWithTag(tag).fetchSemanticsNodes().single()
            return compose.runOnUiThread {
                node.boundsInRoot.also { assertFalse("$tag must have visible bounds", it.isEmpty) }
            }
        }

        val first =
            compose.runOnIdle {
                state.library.collections
                    .first()
                    .key
            }
        val originalTop = visibleBounds("collection-$first").top
        compose.runOnIdle { request++ }
        compose.waitUntil(5000) {
            compose.runOnUiThread {
                state.library.collections
                    .first()
                    .key != first
            }
        }
        val refreshed =
            compose.runOnIdle {
                state.library.collections
                    .first()
                    .key
            }
        assertNotEquals(first, refreshed)
        val firstBounds = visibleBounds("collection-$refreshed")
        val toolbarBounds = visibleBounds("collection-toolbar")
        assertEquals("Refresh must return the first row to its initial position", originalTop, firstBounds.top, 1f)
        assertTrue("The first row must be below the floating controls", firstBounds.top >= toolbarBounds.bottom - 1f)
    }

    @Test fun streamRequestsHighQualityWithoutWritingUrlsOrCredentialsToTheQueue() =
        runBlocking(Dispatchers.IO) {
            val song = cloud.tracks(cloud.library().liked!!).tracks.first()
            val queue = cloud.adoptFixtureQueue(listOf(song))
            assertEquals("https://m7.music.126.net/qa-audio.flac", cloud.resolve(song.song().uri))
            val body = requests.single { it.first == "client-audio" }.second
            assertEquals("jyeffect", body.getString("level"))
            assertEquals("flac", body.getString("encodeType"))
            val persisted = queue.encode().decodeToString()
            assertFalse(persisted.contains("qa-audio"))
            assertFalse(persisted.contains("qa-only-not-a-real-session"))
            assertFalse(File(context.noBackupFilesDir, "netease-account.enc").readBytes().toString(Charsets.ISO_8859_1).contains("qa-only-not-a-real-session"))
        }

    @Test fun playlistsLoadIndependentlyWhenTheAlbumRequestFails() =
        runBlocking(Dispatchers.IO) {
            albumStatus = 500
            try {
                val playlists = cloud.playlists()
                assertTrue(playlists.any { it.kind == "liked" })
                assertTrue(playlists.any { it.kind == "created" })
                assertTrue(runCatching { cloud.albums() }.isFailure)
            } finally {
                albumStatus = 200
            }
        }

    @Test fun failedAlbumsStillShowPlaylistsAndRetryOnlyTheAlbumRequest() {
        val created = CloudPlaylist("created-1", "我的歌单", null, 3, "created")
        var playlistsRetried = 0
        var albumsRetried = 0
        compose.setContent {
            AmiTheme("dark") {
                Surface {
                    OnlineLibraryContent(
                        cloud,
                        CloudLibraryState(
                            CloudLibrary(listOf(created)),
                            loaded = true,
                            error = "曲库暂时无法刷新",
                            albumsError = "专辑暂时无法刷新",
                        ),
                        false,
                        null,
                        {},
                        { _, _ -> },
                        {},
                        onRetryPlaylists = { playlistsRetried++ },
                        onRetryAlbums = { albumsRetried++ },
                    )
                }
            }
        }
        compose.onNodeWithTag("collection-created:created-1").assertIsDisplayed()
        compose.onNodeWithText("重试专辑").assertIsDisplayed().performClick()
        compose.runOnIdle {
            assertEquals(1, albumsRetried)
            assertEquals(0, playlistsRetried)
        }
        compose.onAllNodesWithText("重试歌单").assertCountEquals(0)
    }

    @Test fun externallyOpenedAlbumReturnsToItsCallerAndExpiresWithItsAccount() {
        val shelf = library()
        val album = shelf.collections.first { it.key == "album:201" }
        val albumSession = cloud.likes.value.session
        var state by mutableStateOf(CloudLibraryState(shelf, albumsLoaded = true, session = albumSession))
        var opened by mutableStateOf<CloudPlaylist?>(album)
        var visibleDetail: String? = null
        var closeCount = 0
        var refreshes = 0
        compose.setContent {
            AmiTheme("light") {
                Surface {
                    val request = opened
                    if (request == null) {
                        Text("自定义唱片架")
                    } else {
                        OnlineLibraryContent(
                            cloud,
                            state,
                            false,
                            null,
                            onRefresh = { refreshes++ },
                            onPlay = { _, _ -> },
                            onLogin = {},
                            refreshRequest = 7,
                            openedAlbum = request,
                            openedAlbumSession = albumSession,
                            onDetailChanged = { visibleDetail = it },
                            onCloseOpenedAlbum = {
                                closeCount++
                                opened = null
                            },
                        )
                    }
                }
            }
        }

        compose.waitUntil(10000) { visible("专辑曲目 01") }
        compose.runOnIdle {
            assertEquals(album.key, visibleDetail)
            assertEquals(0, refreshes)
        }
        compose.onNodeWithContentDescription("返回曲库").performClick()
        compose.onNodeWithText("自定义唱片架").assertIsDisplayed()
        compose.runOnIdle {
            assertNull(visibleDetail)
            assertEquals(1, closeCount)
        }

        runBlocking { cloud.login("MUSIC_U=qa-only-second-session") }
        val newAccountAlbum = album.copy(title = "另一个账号收藏的唱片")
        compose.runOnIdle {
            state = CloudLibraryState(CloudLibrary(listOf(newAccountAlbum)), albumsLoaded = true, session = cloud.likes.value.session)
            opened = album
        }
        compose.onNodeWithText("自定义唱片架").assertIsDisplayed()
        compose.onNodeWithTag("online-tracks").assertDoesNotExist()
        compose.runOnIdle { assertEquals(2, closeCount) }
    }

    @Test fun heartsWriteTheFirstPartyAccountAndAnotherClientReadsTheSameResult() =
        runBlocking(Dispatchers.IO) {
            val shelf = cloud.library()
            cloud.refreshLikes()
            val before = cloud.tracks(shelf.liked!!)
            cloud.savePage(true, shelf.liked!!.key, before)
            val track = cloud.search("晚风").tracks.single()
            cloud.adoptFixtureQueue(listOf(track))
            val queue = cloud.catalog.value
            cloud.toggleLike(track.song())
            assertEquals(setOf("201", "202", "301"), cloud.likes.value.ids)
            val write = requests.single { it.first == "client-like" }.second
            assertEquals("301", write.getString("trackId"))
            assertTrue(write.getBoolean("like"))
            assertEquals(listOf("301", "201", "202"), cloud.savedPage(true, shelf.liked!!.key)!!.tracks.map { it.id })
            assertEquals(3, cloud.savedPage(true, shelf.liked!!.key)!!.nextOffset)
            assertSame("Heart changes must not rebuild the playing catalog", queue, cloud.catalog.value)
            val second = CloudMusic(context, true, NeteaseTransport(webForm = { it }, open = { Fixture(it) }), cache)
            second.refreshLikes()
            assertTrue("A fresh client must read the server value", "301" in second.likes.value.ids)
            second.toggleLike(track)
            assertFalse("301" in likedIds)
            cloud.refreshLikes(force = true)
            assertFalse("301" in cloud.likes.value.ids)
            assertEquals(listOf(true, false), requests.filter { it.first == "client-like" }.map { it.second.getBoolean("like") })
            val revision = cloud.likesRevision.value
            val saved = cloud.savedPage(true, shelf.liked!!.key)
            for (status in listOf(403, 401)) {
                likeStatus = status
                val failure = runCatching { cloud.toggleLike(track) }.exceptionOrNull()
                assertTrue(if (status == 401) failure is NeteaseLoginExpired else failure is NeteaseRequestRejected)
                assertFalse("301" in cloud.likes.value.ids)
                assertTrue(
                    cloud.likes.value.pending
                        .isEmpty(),
                )
                assertSame(saved, cloud.savedPage(true, shelf.liked!!.key))
                assertEquals(revision, cloud.likesRevision.value)
            }
        }

    @Test fun searchHeartsUpdateTheCleanFavoritesListWithoutRefetchingOrStartingPlayback() {
        val shelf = library()
        runBlocking {
            cloud.refreshLikes()
            cloud.adoptFixtureQueue(cloud.tracks(shelf.liked!!).tracks)
        }
        val queue = cloud.catalog.value
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        var favorites by mutableStateOf(false)
        val played = mutableListOf<String>()
        compose.setContent {
            AmiTheme("light") {
                Surface {
                    key(favorites) {
                        OnlineLibraryContent(
                            cloud,
                            CloudLibraryState(shelf, loaded = true),
                            favorites,
                            null,
                            {},
                            { _, _ -> played += "play" },
                            {},
                            onFavorite = { track -> scope.launch { cloud.toggleLike(track) } },
                        )
                    }
                }
            }
        }
        try {
            compose.onNodeWithContentDescription("发现音乐").performClick()
            compose.onNodeWithText("网络搜索").performClick()
            compose.onNodeWithTag("online-search").performTextInput("晚风")
            compose.onNodeWithTag("online-search").performImeAction()
            compose.waitUntil(10000) { visible("搜索歌曲 301") }
            likeGate = java.util.concurrent.CountDownLatch(1)
            compose.onNodeWithContentDescription("搜索歌曲 301：加入喜欢").performClick()
            compose.waitUntil(10000) { "301" in cloud.likes.value.pending }
            compose.onNodeWithContentDescription("搜索歌曲 301：取消喜欢").assertIsNotEnabled()
            likeGate!!.countDown()
            likeGate = null
            compose.waitUntil(10000) {
                cloud.likes.value.pending
                    .isEmpty()
            }
            screenshot("online-heart-search")
            compose.runOnIdle { favorites = true }
            compose.waitUntil(10000) { visible("搜索歌曲 301") }
            val reads = requests.count { it.first in setOf("v6/playlist/detail", "v3/song/detail") }
            compose.onNodeWithContentDescription("搜索歌曲 301：取消喜欢").assertDoesNotExist()
            runBlocking(Dispatchers.IO) { cloud.toggleLike(cloud.savedPage(true, shelf.liked!!.key)!!.tracks.first { it.id == "301" }) }
            compose.waitUntil(10000) {
                !visible("搜索歌曲 301") &&
                    cloud.likes.value.pending
                        .isEmpty()
            }
            compose.runOnIdle {
                assertTrue(played.isEmpty())
                assertSame(queue, cloud.catalog.value)
                assertEquals(reads, requests.count { it.first in setOf("v6/playlist/detail", "v3/song/detail") })
            }
            screenshot("online-heart-favorites")
        } finally {
            likeGate?.countDown()
            scope.cancel()
        }
    }

    @Test fun theOnlinePlayerHasTheSameHeartOnBothCoverAndLyricsPages() {
        val track =
            runBlocking {
                cloud.refreshLikes()
                cloud
                    .tracks(library().liked!!)
                    .tracks
                    .first()
                    .also { cloud.adoptFixtureQueue(listOf(it)) }
            }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        compose.setContent {
            val likes by cloud.likes.collectAsStateWithLifecycle()
            AmiTheme("dark") {
                PlayerContent(
                    track.song().copy(favorite = track.originalId in likes.ids),
                    PlaybackState(),
                    null,
                    false,
                    PlayerActions(favorite = { scope.launch { cloud.toggleLike(track.song()) } }, canFavorite = track.originalId !in likes.pending),
                )
            }
        }
        try {
            compose.onNodeWithContentDescription("取消喜欢").performClick()
            compose.waitUntil(10000) {
                track.originalId !in cloud.likes.value.ids &&
                    cloud.likes.value.pending
                        .isEmpty()
            }
            compose.onNodeWithContentDescription("加入喜欢").performClick()
            compose.waitUntil(10000) {
                track.originalId in cloud.likes.value.ids &&
                    cloud.likes.value.pending
                        .isEmpty()
            }
            screenshot("online-heart-player")
            compose.onNodeWithContentDescription("切换到歌词").performClick()
            compose.onNodeWithContentDescription("取消喜欢").assertIsDisplayed()
            screenshot("online-heart-lyrics")
        } finally {
            scope.cancel()
        }
    }

    @Test fun clientSessionRefusalUsesTheSameSignedInWebSessionAndReportsRealExpiry() =
        runBlocking(Dispatchers.IO) {
            val track = cloud.tracks(cloud.library().liked!!).tracks.first()
            cloud.adoptFixtureQueue(listOf(track))
            for (code in listOf(301, 403)) {
                clientAudioCode = code
                requests.clear()
                assertEquals("https://m7.music.126.net/qa-audio.flac", cloud.resolve(track.song().uri))
                assertEquals("Hi-Res · FLAC · 1800 kbps", cloud.audioQuality.value[track.song().id]?.label)
                assertEquals(listOf("client-audio", "desktop-audio", "song/enhance/player/url/v1"), requests.map { it.first })
                assertEquals("jyeffect", requests.last().second.getString("level"))
            }
            requests.clear()
            webAudioCode = 301
            assertTrue(runCatching { cloud.resolve(track.song().uri) }.exceptionOrNull() is NeteaseLoginExpired)
            assertEquals(listOf("client-audio", "desktop-audio", "song/enhance/player/url/v1"), requests.map { it.first })
        }

    @Test fun cachedAudioUsesNoStreamApiAndMissingAudioFallsBackWithTheSameLogicalSong() =
        runBlocking(Dispatchers.IO) {
            val track =
                cloud
                    .tracks(cloud.library().liked!!)
                    .tracks
                    .first()
                    .copy(duration = 6000)
            cloud.adoptFixtureQueue(listOf(track))
            val logical = cloud.catalog.value["netease:${track.id}"]!!
            val account = cache.scope()!!
            val now = System.currentTimeMillis()
            repeat(3) { cache.record(account, track.id, 6000, now + it) }
            cache.download(
                account,
                OnlineAudioCache.Candidate(track.id, 6000),
                NeteaseAudio("https://m7.music.126.net/qa.flac", "hires", "flac", 2400000, tone.size.toLong()),
                now,
            ) { true }
            requests.clear()
            val local = cloud.resolve(logical.uri)
            assertTrue(local.startsWith("file:"))
            assertTrue(requests.isEmpty())
            assertEquals("Hi-Res · FLAC · 2400 kbps", cloud.audioQuality.value[logical.id]?.label)
            assertEquals(logical, cloud.catalog.value[logical.id])
            // An already-open online source must stay online when this cache appears during playback.
            assertEquals("https://m7.music.126.net/qa-audio.flac", cloud.resolve(logical.uri, allowCache = false))
            assertEquals(local, cloud.resolve(logical.uri))
            File(
                android.net.Uri
                    .parse(local)
                    .path!!,
            ).delete()
            assertEquals("https://m7.music.126.net/qa-audio.flac", cloud.resolve(logical.uri))
            assertEquals(2, requests.count { it.first == "client-audio" })
            assertFalse(cloud.audioQuality.value[logical.id]!!.cached)
            assertEquals("ami-cloud://song/${track.id}", cloud.catalog.value[logical.id]!!.uri)
        }

    @Test fun sceneCatalogContinuesPastTheShelfLimitForBothPlaylistsAndAlbums() =
        runBlocking(Dispatchers.IO) {
            largeSceneCatalog = true
            val session = cloud.likes.value.session
            val playlists = cloud.playlists(session, fullCatalog = true)
            val albums = cloud.albums(session, fullCatalog = true)
            assertEquals(1004, playlists.size)
            assertEquals(1003, albums.size)
            assertEquals("1003", playlists.last().id)
            assertEquals("1003", albums.last().id)
            assertEquals(1, playlists.count { it.kind == "liked" })
        }

    @Test fun failedCacheCandidatesDoNotBlockAnOlderPlayableTrack() =
        runBlocking(Dispatchers.IO) {
            val account = cache.scope()!!
            val now = System.currentTimeMillis()
            // This fixture returns full audio only for 201. Both newer candidates fail identity validation.
            for (id in 201..203) {
                repeat(3) { cache.record(account, id.toString(), 6000, now + (id - 201) * 10 + it) }
            }
            cloud.fillAudioCache(account)
            assertNotNull(cache.get(account, "201", now))
            assertTrue(cache.candidates(account, now).isEmpty())
            assertEquals(listOf("203", "202"), cache.candidates(account, now + 2 * OnlineAudioCache.DAY).map { it.id })
        }

    @Test fun yieldingCacheWorkKeepsCandidatesReadyForTheNextIdleWindow() =
        runBlocking(Dispatchers.IO) {
            val account = cache.scope()!!
            val now = System.currentTimeMillis()
            repeat(3) { cache.record(account, "201", 6000, now + it) }
            requests.clear()
            cloud.fillAudioCache(account) { false }
            assertTrue("Busy UI/playback must not request background audio", requests.isEmpty())
            assertEquals(listOf("201"), cache.candidates(account, now + 10).map { it.id })
            var idle = true
            cloud.fillAudioCache(account) { idle.also { idle = false } }
            assertTrue(requests.isEmpty())
            assertEquals("Deferral must not cause a one-day failure backoff", "201", cache.candidates(account, now + 10).single().id)
            cloud.fillAudioCache(account)
            assertNotNull(cache.get(account, "201", System.currentTimeMillis()))
            assertEquals(1, requests.count { it.first == "client-audio" })
        }

    @Test fun onlineNeighborLyricsAreReusedWithoutFetchingArtworkOrGeneratingTranslation() =
        runBlocking(Dispatchers.IO) {
            val tracks = cloud.tracks(cloud.library().liked!!).tracks
            requests.clear()
            val neighbor = tracks[1].song()
            assertTrue(cloud.lyrics(neighbor).original.contains("202"))
            assertEquals(cloud.lyrics(neighbor), cloud.lyrics(neighbor))
            assertEquals(listOf("song/lyric/v1"), requests.map { it.first })
            cloud.trim()
            cloud.lyrics(neighbor)
            assertEquals(2, requests.size)
        }

    @Test fun normalBufferRefillsDelayNewWorkWithoutDiscardingAnActiveCopy() {
        val repository = (context.applicationContext as com.longzhousz.ami.AmiApplication).repository
        repository.setUiActive(true)
        try {
            repository.setPlaybackBusy(false, loading = true)
            repository.setUiActive(false)
            assertFalse(repository.canMaintainCaches)
            assertTrue("A normal top-up must not restart a large cached download", repository.canDownloadCache)
            repository.setPlaybackBusy(true, loading = true)
            assertFalse("An actual playback stall must take priority", repository.canDownloadCache)
            repository.setUiActive(true)
            repository.setPlaybackBusy(false)
            assertFalse("Opening the UI must stop optional copies", repository.canDownloadCache)
        } finally {
            repository.setPlaybackBusy(false)
            repository.setUiActive(false)
        }
    }

    @Test fun discoveryIsExplicitAndRadioRejectsLateResultsAfterAnotherQueueIsChosen() =
        runBlocking(Dispatchers.IO) {
            assertFalse(requests.any { it.first in setOf("v1/radio/get", "v3/discovery/recommend/songs") })
            val fm = cloud.discovery("fm")
            assertEquals(listOf("401", "402"), fm.map { it.id })
            assertEquals(listOf("501", "502"), cloud.discovery("daily").map { it.id })
            val token = "12345678-1234-1234-1234-123456789abc"
            val current = cloud.adoptFixtureQueue(fm, token)
            val extra = fm.first().copy(id = "403", originalId = "403")
            val ids = fm.map { it.song().id }
            val added = checkNotNull(cloud.prepareRadioAddition(current, ids, fm + extra + extra))
            assertEquals(listOf("netease:403"), added.songs.map { it.id })
            assertEquals(ids.toSet(), cloud.catalog.value.keys)
            val adopted = checkNotNull(cloud.adoptQueue(added.origin, current.tracks + added.tracks))
            val updatedIds = ids + "netease:403"
            assertEquals(updatedIds.toSet(), cloud.catalog.value.keys)
            val restarted = CloudMusic(context, true, NeteaseTransport(webForm = { it }, open = { Fixture(it) }), cache)
            val restored = checkNotNull(restarted.recoverQueue(updatedIds, adopted.encode()))
            assertEquals(updatedIds, restored.songs.map { it.id })
            assertEquals(token, restored.radio)
            cloud.adoptFixtureQueue(cloud.discovery("daily"))
            assertNull(cloud.radio.value)
            assertNull(cloud.prepareRadioAddition(adopted, updatedIds, listOf(extra)))
            assertEquals(setOf("netease:501", "netease:502"), cloud.catalog.value.keys)
            val oversized =
                List(1000) { dailyIndex ->
                    extra.copy(
                        id = (10000 + dailyIndex).toString(),
                        originalId = (10000 + dailyIndex).toString(),
                        cover = "https://p1.music.126.net/" + "x".repeat(7900),
                    )
                }
            assertTrue(runCatching { cloud.prepareQueue(oversized) }.exceptionOrNull() is IllegalArgumentException)
            assertEquals(setOf("netease:501", "netease:502"), cloud.catalog.value.keys)
        }

    @Test fun onlineWordTimingPreservesTheOriginalLineAndOrdinaryLyricsCache() =
        runBlocking(Dispatchers.IO) {
            val song = cloud.discovery("daily").first().song()
            val document = cloud.lyrics(song)
            assertEquals("歌词 501", document.lines.single().text)
            assertEquals(
                2,
                document.lines
                    .single()
                    .words.size,
            )
            assertEquals(
                1000,
                document.lines
                    .single()
                    .words
                    .last()
                    .start,
            )
            assertSame(document, cloud.lyrics(song))
            assertEquals(1, requests.count { it.first == "song/lyric/v1" })
            assertFalse(requests.any { it.first == "client-audio" })
        }

    @Test fun nativeFmRefillsOnlyNearTheEndAndCancelledResultsCannotChangeANewQueue() =
        runBlocking {
            val daily = cloud.discovery("daily")
            val seed = daily + daily.last().copy(id = "503", originalId = "503")
            val token = "12345678-1234-1234-1234-123456789abc"
            val initial = cloud.prepareQueue(seed, token)
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
            val player = withContext(Dispatchers.Main) { ExoPlayer.Builder(context).build() }
            val radio = RadioQueue(cloud, player, scope)
            val adoptTimeline =
                object : Player.Listener {
                    override fun onTimelineChanged(
                        timeline: Timeline,
                        reason: Int,
                    ) {
                        if (reason == Player.TIMELINE_CHANGE_REASON_PLAYLIST_CHANGED) {
                            (0 until player.mediaItemCount).map(player::getMediaItemAt).adoptOnlineQueue(cloud)
                        }
                    }
                }
            try {
                withContext(Dispatchers.Main) {
                    player.addListener(adoptTimeline)
                    player.setMediaItems(initial.fixtureMediaItems(), 0, 0)
                    player.playWhenReady = true
                    radio.update()
                }
                assertFalse(requests.any { it.first == "v1/radio/get" })
                withContext(Dispatchers.Main) {
                    player.seekTo(1, 0)
                    radio.update()
                }
                withTimeout(10000) { while (withContext(Dispatchers.Main) { player.mediaItemCount } < 5) delay(20) }
                withContext(Dispatchers.Main) {
                    assertEquals("netease:502", player.currentMediaItem!!.mediaId)
                    assertEquals(1, player.currentMediaItemIndex)
                    radio.update()
                }
                assertEquals(1, requests.count { it.first == "v1/radio/get" })
                withContext(Dispatchers.Main) {
                    player.seekTo(3, 0)
                    radio.update()
                }
                withTimeout(10000) { while (withContext(Dispatchers.Main) { player.mediaItemCount } < 7) delay(20) }
                withContext(Dispatchers.Main) { assertEquals("netease:401", player.currentMediaItem!!.mediaId) }
                assertEquals(2, requests.count { it.first == "v1/radio/get" })
                val gate =
                    java.util.concurrent
                        .CountDownLatch(1)
                        .also { fmGate = it }
                val second = cloud.prepareQueue(seed, "22345678-1234-1234-1234-123456789abc")
                withContext(Dispatchers.Main) {
                    player.setMediaItems(second.fixtureMediaItems(), 1, 0)
                    radio.update()
                }
                withTimeout(10000) { while (requests.count { it.first == "v1/radio/get" } < 3) delay(20) }
                val normal = cloud.prepareQueue(daily)
                withContext(Dispatchers.Main) {
                    player.setMediaItems(normal.fixtureMediaItems())
                    radio.update()
                }
                gate.countDown()
                fmGate = null
                withTimeout(5000) {
                    scope.coroutineContext[Job]!!
                        .children
                        .toList()
                        .forEach { it.join() }
                }
                withContext(Dispatchers.Main) {
                    assertEquals(2, player.mediaItemCount)
                    assertEquals("netease:501", player.getMediaItemAt(0).mediaId)
                }
            } finally {
                fmGate?.countDown()
                fmGate = null
                scope.cancel()
                withContext(Dispatchers.Main) {
                    player.removeListener(adoptTimeline)
                    player.release()
                }
            }
        }

    @Test fun searchReleaseYearSurvivesMedia3AdoptionAndColdQueueRestore() =
        runBlocking {
            val dated = CloudTrack("401", "401", "同名录音", "艺人", "现场版", 60_000, null, true, releaseYear = 2009)
            val undated = dated.copy(id = "402", originalId = "402", releaseYear = null)
            val prepared = cloud.prepareQueue(listOf(dated, undated))
            val adopted = checkNotNull(prepared.fixtureMediaItems().adoptOnlineQueue(cloud))
            assertEquals(listOf(dated, undated), adopted.tracks)
            val recovered = checkNotNull(cloud.recoverQueue(adopted.songs.map { it.id }, adopted.encode()))
            assertEquals(adopted.tracks, recovered.tracks)
        }

    private fun OnlineQueue.fixtureMediaItems() = songs.map { it.onlineMediaItem(origin).withQueueOrigin(origin) }

    @Test fun creditOnlyOrdinaryLyricsFallBackToTheActualWordTimedLyrics() =
        runBlocking(Dispatchers.IO) {
            val song = cloud.discovery("daily").first().song()
            lyricV1Response =
                JSONObject()
                    .put("lrc", JSONObject().put("lyric", """{"t":-1,"c":[{"tx":"作词: 词作者"}]}"""))
                    .put("yrc", JSONObject().put("lyric", "[1200,2000](1200,1000,0)风 (2200,1000,0)来了"))
                    .put("tlyric", JSONObject().put("lyric", "[00:01.200]The wind arrived"))
            val document = cloud.lyrics(song)
            val line = document.lines.single()
            assertEquals("风 来了", line.text)
            assertEquals(1200L, line.time)
            assertEquals(listOf(1200L, 2200L), line.words.map { it.start })
            assertEquals(listOf("The wind arrived"), document.embeddedTranslation)
        }

    @Test fun wordEndpointFailureKeepsOrdinaryLyricsButDoesNotHideExpiredLogin() =
        runBlocking(Dispatchers.IO) {
            val songs = cloud.discovery("daily")
            lyricStatus = 401
            assertTrue(runCatching { cloud.lyrics(songs.first().song()) }.exceptionOrNull() is NeteaseLoginExpired)
            assertFalse(requests.any { it.first == "song/lyric" })
            lyricStatus = 404
            val document = cloud.lyrics(songs.last().song())
            assertEquals("歌词 502", document.lines.single().text)
            assertTrue(
                document.lines
                    .single()
                    .words
                    .isEmpty(),
            )
            assertEquals(1, requests.count { it.first == "song/lyric" })
        }

    @Test fun discoveryMenuOffersGlobalSearchAndRecommendationsBeforeFetching() {
        var chosen = ""
        val state = CloudLibraryState(library(), loaded = true)
        compose.setContent {
            AmiTheme("light") {
                Surface {
                    OnlineLibraryContent(cloud, state, false, null, {}, { _, _ -> }, {}, onDiscover = { chosen = it })
                }
            }
        }
        compose.onNodeWithContentDescription("发现音乐").performClick()
        compose.onNodeWithText("网络搜索").assertIsDisplayed()
        compose.onNodeWithText("私人 FM").assertIsDisplayed()
        screenshot("online-discovery", system = true)
        compose.onNodeWithText("每日推荐").performClick()
        compose.runOnIdle { assertEquals("daily", chosen) }
        assertFalse(requests.any { it.first in setOf("v1/radio/get", "v3/discovery/recommend/songs") })
    }

    @Test fun signedOutHomeOffersLoginAndLocalImportSideBySide() {
        runBlocking { cloud.disconnect() }
        var imported = false
        var loggedIn = false
        compose.setContent {
            AmiTheme("light") {
                Surface {
                    OnlineLibraryContent(cloud, CloudLibraryState(), false, null, {}, { _, _ -> }, { loggedIn = true }, onImport = { imported = true })
                }
            }
        }
        val login = compose.onNodeWithText("登录网易云")
        val local = compose.onNodeWithText("导入本地音乐")
        assertEquals(
            login
                .fetchSemanticsNode()
                .boundsInRoot.center.y,
            local
                .fetchSemanticsNode()
                .boundsInRoot.center.y,
            2f,
        )
        local.performClick()
        login.performClick()
        compose.runOnIdle {
            assertTrue(imported)
            assertTrue(loggedIn)
        }
    }

    @Test fun signedOutActionsRemainReadableOnNarrowScreensWithLargeText() {
        runBlocking { cloud.disconnect() }
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, 1.5f)) {
                AmiTheme("light") {
                    Surface {
                        Box(Modifier.width(320.dp).height(700.dp).testTag("narrow-library")) {
                            OnlineLibraryContent(cloud, CloudLibraryState(), false, null, {}, { _, _ -> }, {}, onImport = {})
                        }
                    }
                }
            }
        }
        val bounds = compose.onNodeWithTag("narrow-library").fetchSemanticsNode().boundsInRoot
        val login = compose.onNodeWithText("登录网易云", useUnmergedTree = true).assertIsDisplayed()
        val local = compose.onNodeWithText("导入本地音乐", useUnmergedTree = true).assertIsDisplayed()
        assertTrue("Both actions must fit on screen", login.fetchSemanticsNode().boundsInRoot.left >= bounds.left && local.fetchSemanticsNode().boundsInRoot.right <= bounds.right)
        for (button in listOf(login, local)) {
            button.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { action ->
                val layouts = mutableListOf<TextLayoutResult>()
                assertTrue(action(layouts))
                assertTrue("Action text must not be clipped", layouts.isNotEmpty() && !layouts.first().hasVisualOverflow)
            }
        }
    }

    @Test fun cloudOnlyLibraryCanReshuffleAlbumsFromTheSourceMenu() {
        val shelf = library()
        val albums = shelf.collections.filter { it.kind == "album" }
        var theme by mutableStateOf("light")
        var order by mutableStateOf(OnlineAlbumOrder.Default)
        var state by mutableStateOf(CloudLibraryState().withAlbums(albums))
        compose.setContent {
            AmiTheme(theme) {
                Surface {
                    OnlineLibraryContent(
                        cloud,
                        state,
                        false,
                        null,
                        {},
                        { _, _ -> },
                        {},
                        sourceSelector = {
                            LibrarySourceSwitch(
                                false,
                                {},
                                {},
                                showLocal = false,
                                albumOrder = order,
                                onAlbumOrder = {
                                    order = it
                                    state = state.withAlbumOrder(it)
                                },
                            )
                        },
                    )
                }
            }
        }
        val source = compose.onNodeWithTag("library-source-cloud").assertIsSelected()
        compose.onNodeWithTag("library-source-local").assertDoesNotExist()
        val first = compose.onNodeWithTag("collection-album:200")
        val second = compose.onNodeWithTag("collection-album:201")
        val firstSlot = first.fetchSemanticsNode().boundsInRoot.left
        source.performTouchInput { longClick() }
        compose.onNodeWithText("默认").assertIsSelected()
        screenshot("album-order-glass-light", system = true)
        compose.onNodeWithText("随机").performClick()
        assertEquals(firstSlot, second.fetchSemanticsNode().boundsInRoot.left, 1f)
        compose.runOnIdle { theme = "dark" }
        source.performTouchInput { longClick() }
        compose.onNodeWithText("随机").assertIsSelected()
        screenshot("album-order-glass-dark", system = true)
        compose.onNodeWithText("随机").performClick()
        assertEquals(firstSlot, first.fetchSemanticsNode().boundsInRoot.left, 1f)
    }

    @Test fun sourceSwitchPreservesTheOnlineShelfAndAlbumNavigation() {
        val state = CloudLibraryState(library(), loaded = true)
        var choseLocal = false
        compose.setContent {
            AmiTheme("light") {
                Surface {
                    OnlineLibraryContent(
                        cloud,
                        state,
                        false,
                        null,
                        {},
                        { _, _ -> },
                        {},
                        sourceSelector = { LibrarySourceSwitch(false, { choseLocal = true }, {}) },
                    )
                }
            }
        }
        val toolbar = compose.onNodeWithTag("collection-toolbar").fetchSemanticsNode().boundsInRoot
        val album = compose.onNodeWithTag("collection-album:201")
        assertTrue("The first cover must start below the source switch", album.fetchSemanticsNode().boundsInRoot.top >= toolbar.bottom - 2f)
        album.performClick()
        compose.onNodeWithTag("collection-cover").assertIsDisplayed()
        compose.onNodeWithContentDescription("返回曲库").performClick()
        album.assertIsDisplayed()
        compose.onNodeWithTag("library-source-local").performClick()
        compose.runOnIdle { assertTrue(choseLocal) }
    }

    @Test fun albumSharedCoverHasIntermediateFramesOnEveryVisit() {
        val image = File(context.cacheDir, "qa-album-motion.png")
        Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFFE91E63.toInt()) }.let { bitmap ->
            image.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            bitmap.recycle()
        }
        val output = File(context.filesDir, "qa/performance").apply { mkdirs() }
        val frames = JSONArray()

        fun shell(command: String) =
            android.os.ParcelFileDescriptor.AutoCloseInputStream(InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(command)).use {
                it.readBytes()
            }

        fun frame(label: String): android.graphics.Rect {
            compose.waitForIdle()
            val bitmap = compose.onRoot().captureToImage().asAndroidBitmap()

            fun isCoverPixel(
                x: Int,
                y: Int,
            ): Boolean {
                val pixel = bitmap.getPixel(x, y)
                return android.graphics.Color.red(pixel) > 220 && android.graphics.Color.green(pixel) < 50 && android.graphics.Color.blue(pixel) in 75..120
            }
            var left = 0
            var right = -1
            var centerY = 0
            for (y in 0 until bitmap.height step 2) {
                var runStart = -1
                for (x in 0..bitmap.width + 1 step 2) {
                    if (x < bitmap.width && isCoverPixel(x, y)) {
                        if (runStart < 0) runStart = x
                    } else if (runStart >= 0) {
                        if (x - runStart > right - left) {
                            left = runStart
                            right = x
                            centerY = y
                        }
                        runStart = -1
                    }
                }
            }
            File(output, "album-$label.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            check(right > left) { "The shared cover disappeared at $label" }
            val centerX = ((left + right) / 4) * 2
            var top = centerY
            var bottom = centerY + 2
            while (top >= 2 && isCoverPixel(centerX, top - 2)) top -= 2
            while (bottom < bitmap.height && isCoverPixel(centerX, bottom)) bottom += 2
            return android.graphics.Rect(left, top, right, bottom)
        }
        try {
            val cards = (1..60).map { CloudPlaylist((1000 + it).toString(), "唱片 $it", if (it == 21) image.path else null, 35, "album", "AMI QA") }
            compose.setContent {
                AmiTheme("light") {
                    Surface {
                        OnlineLibraryContent(cloud, CloudLibraryState(CloudLibrary(cards), loaded = true), false, null, {}, { _, _ -> }, {})
                    }
                }
            }
            compose.onNodeWithTag("online-shelf").performScrollToIndex(20)
            compose.waitUntil(10000) {
                context.imageLoader.memoryCache
                    ?.keys
                    ?.any { it.key.contains(image.path) } == true
            }
            shell("dumpsys gfxinfo ${context.packageName} reset")
            repeat(2) { visit ->
                val start = frame("$visit-start")
                compose.mainClock.autoAdvance = false
                compose.onNodeWithTag("collection-album:1021").performClick()
                compose.mainClock.advanceTimeBy(80)
                val first = frame("$visit-80ms")
                compose.mainClock.advanceTimeBy(80)
                val second = frame("$visit-160ms")
                compose.mainClock.advanceTimeBy(1500)
                val end = frame("$visit-end")
                frames.put(
                    JSONObject()
                        .put("visit", visit)
                        .put("start", start.toShortString())
                        .put("80ms", first.toShortString())
                        .put("160ms", second.toShortString())
                        .put("end", end.toShortString())
                        .put("phoneFrameBenchmark", false),
                )
                File(output, "album-transition.json").writeText(frames.toString(2))
                assertTrue(
                    "Cover must grow through intermediate widths: $start -> $first -> $end",
                    first.width() > start.width() + 4 && first.width() < end.width() - 4,
                )
                assertTrue(
                    "Cover must continue growing smoothly: $first -> $second -> $end",
                    second.width() > first.width() && second.width() <= end.width() + 2,
                )
                compose.onNodeWithContentDescription("返回曲库").performClick()
                compose.mainClock.advanceTimeBy(16)
                val returnStart = frame("$visit-return-16ms")
                compose.mainClock.advanceTimeBy(80)
                val returnMid = frame("$visit-return-96ms")
                assertTrue("Cover must not jump at the start of the return: $end -> $returnStart", returnStart.width() >= end.width() - 24)
                assertTrue(
                    "Cover must keep its position at the start of the return: $end -> $returnStart",
                    kotlin.math.abs(returnStart.left - end.left) <= 24 && kotlin.math.abs(returnStart.top - end.top) <= 24,
                )
                assertTrue(
                    "Cover must shrink continuously while returning: $returnStart -> $returnMid -> $start",
                    returnMid.width() < returnStart.width() - 4 && returnMid.width() > start.width() + 4,
                )
                compose.mainClock.advanceTimeBy(1500)
                compose.mainClock.autoAdvance = true
                compose.onNodeWithTag("collection-album:1021").assertIsDisplayed()
            }
        } finally {
            compose.mainClock.autoAdvance = true
            image.delete()
            File(output, "album-gfxinfo.txt").writeBytes(shell("dumpsys gfxinfo ${context.packageName} framestats"))
        }
    }

    @Test fun shelfStartsBelowStatusBarAndScrollsBehindIt() {
        val image = File(context.cacheDir, "qa-shelf-status.png")
        Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFFE91E63.toInt()) }.let { bitmap ->
            image.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            bitmap.recycle()
        }
        val cards = (1..30).map { CloudPlaylist((1000 + it).toString(), "唱片 $it", image.path, 35, "album", "AMI QA") }
        var statusHeight = 0
        var theme by mutableStateOf("light")
        var showSource by mutableStateOf(false)
        try {
            compose.setContent {
                val view = LocalView.current
                val topInset = WindowInsets.statusBars.getTop(LocalDensity.current)
                LaunchedEffect(view) { (view.context as ComponentActivity).enableEdgeToEdge() }
                SideEffect { statusHeight = topInset }
                AmiTheme(theme) {
                    Surface {
                        OnlineLibraryContent(
                            cloud,
                            CloudLibraryState(CloudLibrary(cards), loaded = true),
                            false,
                            null,
                            {},
                            { _, _ -> },
                            {},
                            sourceSelector = if (showSource) ({ LibrarySourceSwitch(false, {}, {}) }) else null,
                        )
                    }
                }
            }
            compose.waitUntil(10000) {
                statusHeight > 0 && context.imageLoader.memoryCache
                    ?.keys
                    ?.any { it.key.contains(image.path) } == true
            }
            for ((mode, source) in listOf("light" to false, "dark" to false, "light" to true, "dark" to true)) {
                compose.runOnIdle {
                    theme = mode
                    showSource = source
                }
                compose.onNodeWithTag("online-shelf").performScrollToIndex(0)
                val root = compose.onRoot().fetchSemanticsNode()
                val grid = compose.onNodeWithTag("online-shelf").fetchSemanticsNode()
                val first = compose.onNodeWithTag("collection-album:1001")
                val initial = first.fetchSemanticsNode().boundsInRoot
                assertEquals("The grid must extend behind the status bar", root.boundsInRoot.top, grid.boundsInRoot.top, 1f)
                assertTrue("The first cover must start below the status bar", initial.top >= statusHeight)
                screenshot("shelf-status-$mode-$source-initial", system = true)

                val distance = initial.top - statusHeight / 2f + 24f
                compose.onNodeWithTag("online-shelf").performTouchInput {
                    swipe(Offset(width * .5f, height * .5f), Offset(width * .5f, height * .5f - distance), 3000)
                }
                val scrolled = first.fetchSemanticsNode().boundsInRoot
                assertTrue("The cover must scroll into the status-bar area: $scrolled, status=$statusHeight", scrolled.top < statusHeight)
                assertTrue("The cover must remain visible while crossing the status bar", scrolled.bottom > statusHeight)
                screenshot("shelf-status-$mode-$source-scrolled", system = true)
                val bitmap = requireNotNull(InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot())
                val redUnderStatus =
                    (0 until statusHeight step 2).any { y ->
                        (initial.left.toInt() until initial.right.toInt() step 2).any { x ->
                            val pixel = bitmap.getPixel(x, y)
                            android.graphics.Color.red(pixel) > 220 && android.graphics.Color.green(pixel) < 50 && android.graphics.Color.blue(pixel) in 75..120
                        }
                    }
                assertTrue("The transparent status bar must show the scrolling cover", redUnderStatus)
                first.performClick()
                compose.onNodeWithTag("collection-cover").assertIsDisplayed()
                compose.onNodeWithContentDescription("返回曲库").performClick()
                assertEquals("Returning must preserve the scrolled position", scrolled.top, first.fetchSemanticsNode().boundsInRoot.top, 2f)
                compose.onNodeWithTag("online-shelf").performScrollToIndex(0)
                assertTrue("Returning to the top must restore the initial gap", first.fetchSemanticsNode().boundsInRoot.top >= statusHeight)
            }
        } finally {
            image.delete()
        }
    }

    @Test fun albumCoverExpandsAndReturnsToTheSameShelfPositionDuringReversal() {
        val cards = (1..60).map { CloudPlaylist((1000 + it).toString(), "唱片 $it", null, 35, "album", "AMI QA") }
        compose.setContent {
            AmiTheme("light") {
                Surface {
                    OnlineLibraryContent(cloud, CloudLibraryState(CloudLibrary(cards), loaded = true), false, null, {}, { _, _ -> }, {})
                }
            }
        }
        compose.onNodeWithTag("online-shelf").performScrollToIndex(20)
        val card = compose.onNodeWithTag("collection-album:1021")
        val before = card.fetchSemanticsNode().boundsInRoot
        card.performClick()
        compose.onNodeWithTag("collection-cover").assertIsDisplayed()
        val enlarged = compose.onNodeWithTag("collection-cover").fetchSemanticsNode().boundsInRoot
        assertTrue(enlarged.width > before.width + 10)
        screenshot("shelf-album-expanded")
        compose.onNodeWithTag("online-tracks").performScrollToIndex(20)
        compose.onNodeWithTag("collection-cover").assertIsNotDisplayed()
        compose.onNodeWithContentDescription("返回曲库").performClick()
        val returned = compose.onNodeWithTag("collection-album:1021").fetchSemanticsNode().boundsInRoot
        assertEquals(before.top, returned.top, 2f)
        card.performClick()
        compose.onNodeWithTag("collection-cover").assertIsDisplayed()
        val reopened = compose.onNodeWithTag("collection-cover").fetchSemanticsNode().boundsInRoot
        assertEquals("Reopening must start from the hero, not the old scroll position", enlarged.top, reopened.top, 2f)
        assertEquals(enlarged.height, reopened.height, 2f)
        screenshot("album-reopened-top")
        compose.onNodeWithContentDescription("返回曲库").performClick()
        compose.onNodeWithTag("collection-album:1021").assertIsDisplayed()
        compose.mainClock.autoAdvance = false
        compose.onNodeWithTag("collection-album:1021").performClick()
        compose.mainClock.advanceTimeBy(96)
        compose.onNodeWithContentDescription("返回曲库").performClick()
        compose.mainClock.advanceTimeBy(1500)
        compose.mainClock.autoAdvance = true
        compose.onNodeWithTag("collection-album:1021").assertIsDisplayed()
        compose.onAllNodesWithTag("online-shelf").assertCountEquals(1)
    }

    @Test fun albumLongPressKeepsTheExactTrackAndFavoriteInsideItsMenu() {
        val shelf = library()
        val album = shelf.collections.first { it.key == "album:201" }
        runBlocking {
            cloud.refreshLikes()
            cloud.savePage(false, album.key, cloud.tracks(album))
        }
        val added = mutableListOf<String>()
        val liked = mutableListOf<String>()
        val played = mutableListOf<String>()
        compose.setContent {
            AmiTheme("light") {
                CompositionLocalProvider(LocalAddSongToChat provides { song -> added += song.id }) {
                    OnlineLibraryContent(
                        cloud,
                        CloudLibraryState(shelf, loaded = true),
                        false,
                        null,
                        {},
                        { tracks, index -> played += tracks[index].id },
                        {},
                        onFavorite = { liked += it.id },
                    )
                }
            }
        }
        compose.onNodeWithTag("collection-album:201").performClick()
        compose.onNodeWithTag("online-tracks").performScrollToIndex(20)
        val track = compose.onNodeWithText("专辑曲目 20")
        compose.onNodeWithContentDescription("专辑曲目 20：加入喜欢").assertDoesNotExist()
        track.performSemanticsAction(SemanticsActions.OnLongClick)
        compose.onNodeWithText("添加到对话").performClick()
        track.performTouchInput { longClick() }
        compose.onNodeWithText("加入喜欢").performClick()
        compose.runOnIdle {
            assertEquals(listOf("netease:20"), added)
            assertEquals(listOf("20"), liked)
            assertTrue(played.isEmpty())
        }
        track.performClick()
        compose.runOnIdle { assertEquals(listOf("20"), played) }
    }

    @Test fun returningShelfOwnsRapidCoverTapsInsteadOfOutgoingSongs() {
        val shelf = library()
        val album = shelf.collections.first { it.key == "album:201" }
        runBlocking {
            cloud.refreshLikes()
            cloud.savePage(false, album.key, cloud.tracks(album))
        }
        var plays = 0
        var hearts = 0
        compose.setContent {
            AmiTheme("light") {
                Surface {
                    OnlineLibraryContent(
                        cloud,
                        CloudLibraryState(shelf, loaded = true),
                        false,
                        null,
                        {},
                        { _, _ -> plays++ },
                        {},
                        onFavorite = { hearts++ },
                    )
                }
            }
        }
        val card = compose.onNodeWithTag("collection-album:201")
        val bounds = card.fetchSemanticsNode().boundsInRoot
        try {
            for (elapsed in listOf(16L, 48L, 96L, 240L)) {
                for (tapRowEnd in listOf(false, true)) {
                    compose.mainClock.autoAdvance = false
                    card.performClick()
                    compose.mainClock.advanceTimeBy(96)
                    compose.onNodeWithTag("online-tracks").performScrollToIndex(20)
                    compose.mainClock.advanceTimeByFrame()
                    val row =
                        compose
                            .onNodeWithText("专辑曲目 20")
                            .assertIsEnabled()
                            .fetchSemanticsNode()
                            .boundsInRoot
                    val rowEnd = Offset(row.right - with(compose.density) { 24.dp.toPx() }, row.center.y)
                    assertTrue("The outgoing row must overlap the resting album card", bounds.contains(rowEnd))
                    compose.onNodeWithContentDescription("返回曲库").performClick()
                    compose.mainClock.advanceTimeBy(elapsed)
                    val point = if (tapRowEnd) rowEnd else card.fetchSemanticsNode().boundsInRoot.center
                    val root = compose.onRoot().fetchSemanticsNode().boundsInRoot
                    // Real pointer hit testing: semantic performClick would bypass the overlapping page.
                    compose.onRoot().performTouchInput { click(point - root.topLeft) }
                    compose.mainClock.advanceTimeBy(1500)
                    compose.mainClock.autoAdvance = true
                    compose.runOnIdle {
                        assertEquals("A returned cover tap must not play an outgoing song ($elapsed ms, rowEnd=$tapRowEnd)", 0, plays)
                        assertEquals("A returned cover tap must not favorite an outgoing song ($elapsed ms, rowEnd=$tapRowEnd)", 0, hearts)
                        assertEquals(
                            "A late tail page must not replace the cached album prefix",
                            (1..30).map(Int::toString),
                            cloud
                                .savedPage(false, album.key)
                                ?.tracks
                                ?.take(30)
                                ?.map { it.id },
                        )
                    }
                    if (!tapRowEnd) {
                        try {
                            compose.onNodeWithTag("collection-cover").assertIsDisplayed()
                        } catch (failure: AssertionError) {
                            screenshot("shelf-hit-failure")
                            val shelves = compose.onAllNodesWithTag("online-shelf").fetchSemanticsNodes().map { it.boundsInRoot }
                            throw AssertionError("Cover tap failed at ${elapsed}ms, point=$point, shelves=$shelves", failure)
                        }
                        compose.onNodeWithText(album.title).assertIsDisplayed()
                    }
                    // The row end can fall in an empty gap while bounds are animating.
                    // It must never act on the outgoing list, whether or not it hits a card.
                    if (compose.onAllNodesWithTag("collection-cover").fetchSemanticsNodes().isNotEmpty()) {
                        compose.onNodeWithContentDescription("返回曲库").performClick()
                    }
                    card.assertIsDisplayed()
                }
            }
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }

    @Test fun validStreamUrlsAreReusedUntilInvalidatedAndUnspecifiedExpiryIsNeverCached() =
        runBlocking(Dispatchers.IO) {
            val song = cloud.tracks("100").tracks.first()
            cloud.adoptFixtureQueue(listOf(song))
            streamLifetime = 1200
            repeat(4) { cloud.resolve(song.song().uri, allowCache = false) }
            assertEquals(1, requests.count { it.first == "client-audio" })
            cloud.forgetStream(song.song().id)
            cloud.resolve(song.song().uri, allowCache = false)
            assertEquals(2, requests.count { it.first == "client-audio" })
            cloud.login("MUSIC_U=qa-only-not-a-real-session")
            cloud.resolve(song.song().uri, allowCache = false)
            assertEquals(3, requests.count { it.first == "client-audio" })
            cloud.forgetStream(song.song().id)
            streamLifetime = 0
            repeat(2) { cloud.resolve(song.song().uri, allowCache = false) }
            assertEquals(5, requests.count { it.first == "client-audio" })
            cloud.forgetStream(song.song().id)
            streamLifetime = 31
            cloud.resolve(song.song().uri, allowCache = false)
            delay(1100)
            cloud.resolve(song.song().uri, allowCache = false)
            assertEquals(7, requests.count { it.first == "client-audio" })
        }

    @Test fun audioResolutionFromAnOldLoginCannotBePlayedOrCachedAfterRelogin() =
        runBlocking(Dispatchers.IO) {
            val song = cloud.tracks("100").tracks.first()
            cloud.adoptFixtureQueue(listOf(song))
            streamLifetime = 1200
            val gate =
                java.util.concurrent
                    .CountDownLatch(1)
                    .also { streamGate = it }
            val pending =
                async {
                    runCatching { cloud.resolve(song.song().uri, allowCache = false) }
                }
            try {
                withTimeout(10000) { while (requests.none { it.first == "client-audio" }) delay(10) }
                cloud.login("MUSIC_U=qa-only-not-a-real-session")
                gate.countDown()
                streamGate = null
                assertTrue(pending.await().exceptionOrNull() is kotlinx.coroutines.CancellationException)
                assertTrue(cloud.audioQuality.value.isEmpty())
                cloud.resolve(song.song().uri, allowCache = false)
                assertEquals(2, requests.count { it.first == "client-audio" })
                assertNotNull(cloud.audioQuality.value[song.song().id])
                cloud.login("MUSIC_U=qa-only-not-a-real-session")
                assertTrue(cloud.audioQuality.value.isEmpty())
            } finally {
                gate.countDown()
                streamGate = null
            }
        }

    @Test fun desktopPlaybackAndOneSessionPreheatKeepTheSameAccountAndHighestReturnedQuality() =
        runBlocking(Dispatchers.IO) {
            val song = cloud.tracks("100").tracks.first()
            cloud.adoptFixtureQueue(listOf(song))
            clientAudioCode = 403
            desktopAudioCode = 200
            webAudioCode = 403
            preheatCookies = true
            repeat(2) { assertEquals("https://m7.music.126.net/qa-audio.flac", cloud.resolve(song.song().uri, allowCache = false)) }
            assertEquals(1, homeReads.get())
            assertEquals(listOf("client-audio", "desktop-audio", "client-audio", "desktop-audio"), requests.map { it.first }.filter { it.contains("audio") })
            assertEquals("高清臻音 · FLAC · 1800 kbps", cloud.audioQuality.value[song.song().id]?.label)
            requests.filter { it.first.endsWith("audio") }.forEach { (_, body) ->
                assertEquals("MUSIC_U=qa-only-not-a-real-session".substringAfter('='), body.getJSONObject("header").getString("MUSIC_U"))
                assertEquals("qa-csrf", body.getJSONObject("header").getString("__csrf"))
            }
            assertNull(cloud.playbackDiagnostics(song.song().id))
        }

    @Test fun failedPlaybackProducesOnlyBoundedRedactedDiagnosticsAndSuccessOrNewLoginClearsThem() =
        runBlocking(Dispatchers.IO) {
            val song = cloud.tracks("100").tracks.first()
            cloud.adoptFixtureQueue(listOf(song))
            desktopAudioCode = 200
            audioAvailable = false
            assertTrue(runCatching { cloud.resolve(song.song().uri, allowCache = false) }.exceptionOrNull() is NeteaseAudioUnavailable)
            val report = requireNotNull(cloud.playbackDiagnostics(song.song().id))
            assertTrue(report.contains("android/jyeffect: api=200 source=404 url=none"))
            assertTrue(report.contains("desktop/jyeffect: api=200 source=404 url=none"))
            assertTrue(report.contains("web-legacy/exhigh"))
            assertTrue(report.lines().size <= 9)
            for (private in listOf("https://", "MUSIC_U", "qa-only", "__csrf", "nickname", "uid=")) assertFalse(private, report.contains(private))
            audioAvailable = true
            cloud.resolve(song.song().uri, allowCache = false)
            assertNull(cloud.playbackDiagnostics(song.song().id))
            audioAvailable = false
            runCatching { cloud.resolve(song.song().uri, allowCache = false) }
            assertNotNull(cloud.playbackDiagnostics(song.song().id))
            cloud.login("MUSIC_U=qa-only-not-a-real-session")
            assertNull(cloud.playbackDiagnostics(song.song().id))
        }

    private inner class Fixture(
        address: String,
    ) : HttpURLConnection(URL(address)) {
        private val output = ByteArrayOutputStream()
        private val response by lazy {
            if (url.path == "/") {
                homeReads.incrementAndGet()
                return@lazy "<html></html>".toByteArray()
            }
            val client = url.path.startsWith("/eapi/")
            val path =
                if (client) {
                    if (url.path == "/eapi/song/like") {
                        "client-like"
                    } else if (url.host == "interfacepc.music.163.com") {
                        "desktop-audio"
                    } else {
                        "client-audio"
                    }
                } else {
                    url.path.removePrefix("/weapi/")
                }
            val text = output.toString("UTF-8")
            val body =
                if (client) {
                    val hex = text.substringAfter("params=")
                    val bytes = hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
                    val decoded =
                        Cipher.getInstance("AES/ECB/PKCS5Padding").run {
                            init(Cipher.DECRYPT_MODE, SecretKeySpec("e82ckenh8dichen8".toByteArray(), "AES"))
                            doFinal(bytes).toString(Charsets.UTF_8)
                        }
                    JSONObject(decoded.split("-36cd479b6b5-")[1])
                } else {
                    JSONObject(text)
                }
            requests += path to body
            if (largeSceneCatalog && path in setOf("user/playlist", "album/sublist")) {
                val offset = body.getInt("offset")
                val end = minOf(offset + body.getInt("limit"), 1003)
                val playlists = path == "user/playlist"
                val rows = JSONArray()
                if (playlists && offset == 0) rows.put(playlist(5000, "红心", 5, 42))
                for (id in offset + 1..end) {
                    rows.put(if (playlists) playlist(id, "歌单 $id", 0, 42) else album(id, "专辑 $id"))
                }
                return@lazy JSONObject()
                    .put("code", 200)
                    .put(if (playlists) "playlist" else "data", rows)
                    .put(if (playlists) "more" else "hasMore", end < 1003)
                    .toString()
                    .toByteArray()
            }
            val result =
                when (path) {
                    "w/nuser/account/get" -> {
                        val uid = if (getRequestProperty("Cookie") == "MUSIC_U=qa-second-account") 84 else 42
                        JSONObject().put("profile", JSONObject().put("userId", uid).put("nickname", "AMI QA"))
                    }

                    "user/playlist" -> {
                        JSONObject().put(
                            "playlist",
                            JSONArray()
                                .put(playlist(100, "我喜欢的音乐", 5, 42))
                                .put(playlist(200, "夜里听海", 0, 42))
                                .put(playlist(300, "别人创建的歌单", 0, 99)),
                        )
                    }

                    "song/like/get" -> {
                        assertEquals("music.163.com", url.host)
                        assertEquals("MUSIC_U=qa-only-not-a-real-session", getRequestProperty("Cookie"))
                        assertEquals("42", body.getString("uid"))
                        JSONObject().put("ids", JSONArray((favoriteSnapshotIds ?: likedIds).map(String::toLong)))
                    }

                    "client-like" -> {
                        assertEquals("interface.music.163.com", url.host)
                        assertTrue(getRequestProperty("Cookie").split("; ").contains("MUSIC_U=qa-only-not-a-real-session"))
                        likeGate?.await()
                        if (likeStatus == 200) {
                            val id = body.getString("trackId")
                            likedIds.remove(id)
                            if (body.getBoolean("like")) likedIds.add(0, id)
                        }
                        JSONObject().put("playlistId", 100)
                    }

                    "album/sublist" -> {
                        JSONObject().put("data", JSONArray().put(album(200, "晚风与回声")).put(album(201, "海边来信")))
                    }

                    "v1/album/200", "v1/album/1021" -> {
                        searchAlbumGate?.await(15, java.util.concurrent.TimeUnit.SECONDS)
                        JSONObject().put("songs", JSONArray((1..35).map(::song)))
                    }

                    "v1/album/201" -> {
                        val rows = (1..35).map(::song)
                        rows.last().remove("dt")
                        JSONObject().put("songs", JSONArray(rows))
                    }

                    "v6/playlist/detail" -> {
                        JSONObject().put(
                            "playlist",
                            JSONObject().put(
                                "trackIds",
                                JSONArray(
                                    (if (body.getString("id") == "100") likedIds else createdPlaylistIds).map {
                                        JSONObject().put("id", it)
                                    },
                                ),
                            ),
                        )
                    }

                    "v3/song/detail" -> {
                        val ids = JSONArray(body.getString("c"))
                        val songIds = (0 until ids.length()).map { ids.getJSONObject(it).getInt("id") }
                        JSONObject().put("songs", JSONArray(songIds.reversed().map(::song))).apply {
                            restrictedTrackId?.takeIf { it in songIds }?.let { id ->
                                put("privileges", JSONArray().put(JSONObject().put("id", id).put("st", -1)))
                            }
                        }
                    }

                    "cloudsearch/pc" -> {
                        val result =
                            if (body.getInt("type") == 10) {
                                JSONObject().put("albums", JSONArray().put(album(1021, "遥远唱片"))).put("albumCount", 1)
                            } else {
                                JSONObject().put("songs", JSONArray().put(song(301))).put("songCount", 1)
                            }
                        JSONObject().put("result", result)
                    }

                    "client-audio", "desktop-audio", "song/enhance/player/url/v1", "song/enhance/player/url" -> {
                        assertTrue(getRequestProperty("Cookie").split("; ").contains("MUSIC_U=qa-only-not-a-real-session"))
                        streamGate?.await()
                        JSONObject().put(
                            "data",
                            JSONArray().put(
                                JSONObject()
                                    .put("id", 201)
                                    .put("code", if (audioAvailable) 200 else 404)
                                    .put("time", 180000)
                                    .put(
                                        "url",
                                        if (audioAvailable) "https://m7.music.126.net/qa-audio.flac" else JSONObject.NULL,
                                    ).put("level", if (client) "jyeffect" else "hires")
                                    .put("type", "flac")
                                    .put("br", 1800000)
                                    .put("size", tone.size)
                                    .put("expi", streamLifetime),
                            ),
                        )
                    }

                    "song/lyric" -> {
                        JSONObject().put("lrc", JSONObject().put("lyric", "[00:00]歌词 ${body.getString("id")}"))
                    }

                    "song/lyric/v1" -> {
                        lyricV1Response ?: JSONObject()
                            .put("lrc", JSONObject().put("lyric", "[00:00]歌词 ${body.getString("id")}"))
                            .put("yrc", JSONObject().put("lyric", "[0,2000](0,1000,0)歌词 (1000,1000,0)${body.getString("id")}"))
                    }

                    "v1/radio/get" -> {
                        fmGate?.await()
                        val first = 401 + (fmGeneration.getAndIncrement() * 2)
                        JSONObject().put("data", JSONArray().put(song(first)).put(song(first + 1)).put(song(first + 1)))
                    }

                    "v3/discovery/recommend/songs" -> {
                        JSONObject().put("data", JSONObject().put("dailySongs", JSONArray().put(song(501)).put(song(502))))
                    }

                    else -> {
                        error("Unexpected fixture endpoint: $path")
                    }
                }
            result
                .put(
                    "code",
                    when (path) {
                        "cloudsearch/pc" -> if (body.getInt("type") in failedPublicSearchTypes) 503 else 200
                        "client-audio" -> clientAudioCode
                        "desktop-audio" -> desktopAudioCode
                        "song/enhance/player/url/v1", "song/enhance/player/url" -> webAudioCode
                        else -> 200
                    },
                ).toString()
                .toByteArray()
        }

        override fun connect() = Unit

        override fun disconnect() = Unit

        override fun usingProxy() = false

        override fun getOutputStream() = output

        override fun getResponseCode(): Int {
            response
            return when {
                url.path.endsWith("song/lyric/v1") -> lyricStatus
                url.path == "/eapi/song/like" -> likeStatus
                url.path.endsWith("album/sublist") -> albumStatus
                url.path.endsWith("v1/album/201") -> secondAlbumStatus
                else -> 200
            }
        }

        override fun getInputStream() = ByteArrayInputStream(response)

        override fun getHeaderFields(): Map<String, List<String>> =
            if (url.path == "/" && preheatCookies) {
                mapOf("Set-Cookie" to listOf("__csrf=qa-csrf; Path=/; Secure", "MUSIC_U=must-not-replace-account; Path=/"))
            } else {
                emptyMap()
            }
    }

    private fun playlist(
        id: Int,
        title: String,
        special: Int,
        owner: Int,
    ) = JSONObject()
        .put("id", id)
        .put("name", title)
        .put("trackCount", 3)
        .put("specialType", special)
        .put("creator", JSONObject().put("userId", owner))

    private fun album(
        id: Int,
        title: String,
    ) = JSONObject()
        .put("id", id)
        .put("name", title)
        .put("size", 35)
        .put("artists", JSONArray().put(JSONObject().put("name", "AMI · 界面验证")))

    private fun song(id: Int) =
        JSONObject()
            .put("id", id)
            .put(
                "name",
                when {
                    id >= 300 -> "搜索歌曲 $id"
                    id >= 200 -> "红心歌曲 $id"
                    id >= 100 -> "歌单歌曲 $id"
                    else -> "专辑曲目 ${id.toString().padStart(2, '0')}"
                },
            ).put("dt", 180000)
            .put("ar", JSONArray().put(JSONObject().put("name", "AMI · 界面验证")))
            .put("al", JSONObject().put("name", "晚风与回声"))
}
