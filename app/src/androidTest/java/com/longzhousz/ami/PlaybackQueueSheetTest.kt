package com.longzhousz.ami

import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toAndroidRect
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.roundToIntRect
import androidx.compose.ui.window.DialogWindowProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.longzhousz.ami.core.Song
import com.longzhousz.ami.ui.*
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.CompletableFuture

@RunWith(AndroidJUnit4::class)
class PlaybackQueueSheetTest {
    @get:Rule val compose = createComposeRule()
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val songs = (0 until 1000).map { Song("queue-$it", "file:///unused-$it", folder = "qa", title = "队列歌曲 $it", artist = "AMI QA", duration = 180000) }
    private val ids = songs.map { it.id }

    private fun screenshot(
        name: String,
        bitmap: Bitmap = compose.onNodeWithTag("queue-surface").captureToImage().asAndroidBitmap(),
    ) {
        File(context.filesDir, "qa/$name.png").apply { parentFile!!.mkdirs() }.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun repeatedOpenCloseAndLongQueueSelectionStayResponsive() {
        val catalog = songs.associateBy { it.id }
        var show by mutableStateOf(false)
        var selected = -1
        compose.setContent {
            AmiTheme("light") {
                GlassBackdropHost(Modifier.fillMaxSize()) {
                    Button({ show = true }) { Text("打开队列") }
                    if (show) {
                        PlaybackQueueSheet(
                            ids,
                            ids[500],
                            null,
                            catalog::get,
                            { show = false },
                            { selected = it },
                            {},
                            timingSource = catalog::get,
                        )
                    }
                }
            }
        }
        repeat(3) {
            compose.onNodeWithText("打开队列").performClick()
            compose.onNodeWithTag("queue-track-500").assertIsDisplayed()
            compose.onNodeWithContentDescription("关闭播放队列").performClick()
            compose.onNodeWithTag("queue-surface").assertDoesNotExist()
        }
        compose.onNodeWithText("打开队列").performClick()
        compose.onNodeWithTag("queue-tracks").performScrollToIndex(700)
        compose.onNodeWithTag("queue-track-700").assertIsDisplayed()
        val total = context.getString(R.string.queue_duration, "50:00:00")
        compose.waitUntil(5_000) { compose.onAllNodesWithText(total).fetchSemanticsNodes().isNotEmpty() }
        assertLabelFits(context.getString(R.string.queue_heading, ids.size))
        assertLabelFits(total)
        compose.onNodeWithContentDescription(context.getString(R.string.queue_current)).assertIsDisplayed()
        screenshot("queue-long-list")
        compose.onNodeWithTag("queue-track-700").performClick()
        compose.onNodeWithTag("queue-surface").assertDoesNotExist()
        compose.runOnIdle { assertEquals(700, selected) }
    }

    private fun assertLabelFits(text: String) {
        val node = compose.onNodeWithText(text).assertIsDisplayed()
        val layouts = mutableListOf<TextLayoutResult>()
        node.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        val layout = layouts.single()
        val bounds = node.fetchSemanticsNode().boundsInRoot
        // A wrap-content Text can report its parent's paragraph width. Check the actual lines.
        assertFalse(text, layout.didOverflowHeight)
        assertTrue(text, layout.size.height <= bounds.height + 1f)
        for (line in 0 until layout.lineCount) {
            assertFalse(text, layout.isLineEllipsized(line))
            assertTrue(text, layout.getLineLeft(line) >= -1f && layout.getLineRight(line) <= bounds.width + 1f)
        }
    }

    @Test fun queueTimeCountsRepeatedSongsAndDisappearsForUnknownOrHiddenDurations() {
        val catalog = songs.take(2).associateBy { it.id }
        var queue by mutableStateOf(listOf(ids[0], ids[1], ids[0]))
        var showTime by mutableStateOf(true)
        compose.setContent {
            AmiTheme("dark") {
                val slots = LocalTrackSlots.current.filter { showTime || it.type != "row_duration" }
                CompositionLocalProvider(LocalTrackSlots provides slots) {
                    PlaybackQueueSheet(
                        queue,
                        ids[0],
                        null,
                        catalog::get,
                        {},
                        {},
                        {},
                        visible = { !it.startsWith("netease:") },
                        timingSource = catalog::get,
                    )
                }
            }
        }

        fun expect(label: String) {
            compose.waitUntil(5_000) { compose.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText(label).assertIsDisplayed()
        }
        expect("共 9:00")
        compose.runOnIdle { queue = listOf(ids[0], "netease:42", ids[0]) }
        expect("可见歌曲共 6:00")
        compose.runOnIdle { showTime = false }
        compose.onNodeWithText("可见歌曲共 6:00").assertDoesNotExist()
        compose.runOnIdle {
            showTime = true
            queue = listOf(ids[0], "unknown", ids[0])
        }
        compose.onNodeWithText("第 2 首暂不可用").assertIsDisplayed()
        compose.onNodeWithText("共 ", substring = true).assertDoesNotExist()
    }

    @Test fun filteredRowsDisplayContiguousNumbersAndPlayTheirOriginalQueueIndex() {
        val hidden = songs[1].copy(id = "netease:1")
        val mixed = listOf(songs[0], hidden, songs[2])
        var selected = -1
        compose.setContent {
            AmiTheme("dark") {
                PlaybackQueueSheet(
                    mixed.map { it.id },
                    songs[0].id,
                    null,
                    { id -> mixed.first { it.id == id } },
                    {},
                    { selected = it },
                    {},
                    visible = { !it.startsWith("netease:") },
                )
            }
        }
        compose.onNodeWithText(hidden.title).assertDoesNotExist()
        compose.onNode(hasText(songs[2].title) and hasText("02")).performClick()
        compose.runOnIdle { assertEquals(2, selected) }
    }

    @Test fun missingMediaRetainsItsNumberWithoutExposingAnAction() {
        var selected = -1
        compose.setContent {
            AmiTheme("dark") {
                PlaybackQueueSheet(
                    listOf(songs[0].id, "unavailable", songs[1].id),
                    songs[0].id,
                    null,
                    { id -> songs.firstOrNull { it.id == id } },
                    {},
                    { selected = it },
                    {},
                )
            }
        }
        compose.onNodeWithText("第 2 首暂不可用").assertIsDisplayed().assertHasNoClickAction()
        compose.onNode(hasText(songs[1].title) and hasText("03")).performClick()
        compose.runOnIdle { assertEquals(2, selected) }
    }

    @Test fun aHiddenQueueExplainsWhyItIsEmptyWithoutExposingTrackDetails() {
        var empty by mutableStateOf(false)
        compose.setContent {
            AmiTheme("dark") {
                PlaybackQueueSheet(
                    if (empty) emptyList() else ids,
                    ids[2],
                    null,
                    { error("The hidden catalog should not be read") },
                    {},
                    {},
                    {},
                    visible = { false },
                )
            }
        }
        compose.onNodeWithText("当前布局隐藏了队列中的所有歌曲").assertIsDisplayed()
        compose.onNodeWithContentDescription("搜索播放队列").assertDoesNotExist()
        compose.onNodeWithContentDescription("定位正在播放的歌曲").assertDoesNotExist()
        compose.onNodeWithContentDescription("关闭播放队列").assertIsDisplayed()
        compose.runOnIdle { empty = true }
        compose.onNodeWithText("播放队列是空的").assertIsDisplayed()
        compose.onNodeWithText("当前布局隐藏了队列中的所有歌曲").assertDoesNotExist()
    }

    @Test fun queueSearchPreservesOccurrencesNumbersAndBrowsingPosition() {
        val repeated = songs[1].copy(title = "天色", artist = "北岸", album = "暮光")
        val queue =
            songs.toMutableList().apply {
                this[0] = songs[0].copy(id = "netease:42", title = "隐藏曲目", artist = "北岸")
                this[1] = repeated
                this[700] = repeated
            }
        val byId = queue.associateBy(Song::id)
        var played = -1
        compose.setContent {
            AmiTheme("dark") {
                PlaybackQueueSheet(
                    queue.map(Song::id),
                    repeated.id,
                    null,
                    byId::get,
                    {},
                    { played = it },
                    {},
                    visible = { !it.startsWith("netease:") },
                    currentIndex = 700,
                )
            }
        }
        compose.onNodeWithTag("queue-track-700").assertIsDisplayed().assertIsSelected()
        compose.onNodeWithTag("queue-tracks").performScrollToIndex(51)
        compose.onNodeWithTag("queue-track-52").assertIsDisplayed()
        compose.onNodeWithContentDescription("搜索播放队列").performClick()
        val input = compose.onNodeWithTag("queue-search")
        input.performTextInput("隐藏曲目")
        compose.waitUntil(5000) { compose.onAllNodesWithText("队列里没有匹配的歌曲").fetchSemanticsNodes().isNotEmpty() }
        input.performTextReplacement("暮光 北岸")
        compose.waitUntil(5000) { compose.onAllNodesWithText("找到 2 首").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("queue-track-1").assertIsNotSelected().assert(hasText("01"))
        compose.onNodeWithTag("queue-track-700").assertIsSelected()
        compose.onNodeWithContentDescription("清空搜索").performClick()
        compose.onNodeWithTag("queue-track-52").assertIsDisplayed()
        compose.onNodeWithContentDescription("收起搜索").performClick()
        compose.onNodeWithContentDescription("定位正在播放的歌曲").performClick()
        compose.onNodeWithTag("queue-track-700").assertIsDisplayed()
        compose.runOnIdle { assertEquals(-1, played) }
        compose.onNodeWithContentDescription("搜索播放队列").performClick()
        input.performTextInput("天色")
        compose.waitUntil(5000) { compose.onAllNodesWithText("找到 2 首").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("queue-track-1").performClick()
        compose.runOnIdle { assertEquals(1, played) }
    }

    @Test fun queueMenuTargetsOneOccurrenceAndNeverOffersLibraryDeletion() {
        val repeated = listOf(songs[0], songs[1], songs[0])
        var next = -1
        var removed = -1
        compose.setContent {
            AmiTheme("dark") {
                PlaybackQueueSheet(
                    repeated.map(Song::id),
                    songs[0].id,
                    null,
                    { id -> repeated.first { it.id == id } },
                    {},
                    { fail("long press must not jump") },
                    {},
                    currentIndex = 0,
                    queueActions = { index -> QueueRowActions(4L, 0, { next = index }, { removed = index }) },
                )
            }
        }
        compose.onNodeWithTag("queue-track-2").performTouchInput { longClick() }
        compose.onNodeWithText("从曲库移除").assertDoesNotExist()
        compose.onNodeWithText("下一首播放").performClick()
        compose.runOnIdle { assertEquals(2, next) }
        compose.onNodeWithContentDescription("队列歌曲 1的更多操作").performClick()
        compose.onNodeWithText("从队列移除").performClick()
        compose.runOnIdle { assertEquals(1, removed) }
        compose.onNodeWithTag("queue-surface").assertIsDisplayed()
    }

    @Test fun queueUsesItsOwnCoverPaletteAndDarkThemeOverALightPlayerHost() {
        val cover = File(context.cacheDir, "qa-queue-green.png")
        val source = Bitmap.createBitmap(48, 48, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF071D11.toInt()) }
        cover.outputStream().use { source.compress(Bitmap.CompressFormat.PNG, 100, it) }
        source.recycle()
        var coverPath by mutableStateOf<String?>(null)
        try {
            compose.setContent {
                AmiTheme("light") {
                    GlassBackdropHost(Modifier.fillMaxSize()) {
                        PlaybackQueueSheet(ids.take(7), ids[2], coverPath, { id -> songs.firstOrNull { it.id == id } }, {}, {}, {})
                    }
                }
            }
            compose.onNodeWithText("播放队列 · 7").assertIsDisplayed()
            val baseline = compose.onNodeWithTag("queue-surface").captureToImage().asAndroidBitmap()
            val initialLight = android.graphics.Color.green(baseline.getPixel(baseline.width / 10, baseline.height / 20))
            baseline.recycle()
            assertTrue("A queue over a light page must use its own dark backdrop", initialLight in 1..125)
            compose.runOnIdle { coverPath = cover.path }
            var pending: CompletableFuture<Bitmap?>? = null
            compose.waitUntil(15000) {
                val frame = pending ?: sampleQueueSurface().also { pending = it }
                if (!frame.isDone) return@waitUntil false
                pending = null
                val bitmap = frame.join() ?: return@waitUntil false
                try {
                    val pixel = bitmap.getPixel(bitmap.width / 10, bitmap.height / 20)
                    val channels = listOf(android.graphics.Color.red(pixel), android.graphics.Color.green(pixel), android.graphics.Color.blue(pixel))
                    val matches = channels.max() - channels.min() <= 2 && channels.max() in 1..(initialLight - 4)
                    if (matches) screenshot("queue-dark-cover", bitmap)
                    matches
                } finally {
                    bitmap.recycle()
                }
            }
            val sheet = compose.onNodeWithTag("queue-surface").fetchSemanticsNode().boundsInRoot
            val close = compose.onNodeWithContentDescription("关闭播放队列").fetchSemanticsNode().boundsInRoot
            assertTrue("The native sheet must finish opening, not clip its lower half", close.top < sheet.top + sheet.height * .25f)
            compose.onNodeWithTag("queue-track-6").assertIsDisplayed()
        } finally {
            cover.delete()
        }
    }

    // Sample the dialog's own pixels without forcing a second redraw on every poll.
    // A slow API 33 buffer fence can time out before the palette deadline.
    private fun sampleQueueSurface(): CompletableFuture<Bitmap?> {
        val node = compose.onNodeWithTag("queue-surface").fetchSemanticsNode()
        val (window, area) =
            compose.runOnUiThread {
                val view = (node.root as ViewRootForTest).view
                val dialog = generateSequence(view.parent) { it.parent }.filterIsInstance<DialogWindowProvider>().first()
                // Match captureToImage's root-relative crop, including the dialog's window offset.
                val origin = IntArray(2)
                view.getLocationInWindow(origin)
                val bounds = node.boundsInRoot.roundToIntRect().toAndroidRect()
                bounds.offset(origin[0], origin[1])
                dialog.window to bounds
            }
        val bitmap = Bitmap.createBitmap(area.width(), area.height(), Bitmap.Config.ARGB_8888)
        val status = CompletableFuture<Int>()
        PixelCopy.request(window, area, bitmap, { status.complete(it) }, Handler(Looper.getMainLooper()))
        return status.thenApply { code ->
            if (code == PixelCopy.SUCCESS) {
                bitmap
            } else {
                bitmap.recycle()
                check(code == PixelCopy.ERROR_TIMEOUT) { "Queue PixelCopy failed: $code" }
                null
            }
        }
    }

    @Test fun interruptingDismissalDoesNotLeaveTheQueueLocked() {
        var show by mutableStateOf(true)
        compose.setContent {
            AmiTheme("dark") {
                if (show) PlaybackQueueSheet(ids.take(7), ids[2], null, { id -> songs.firstOrNull { it.id == id } }, { show = false }, {}, {})
            }
        }
        compose.onNodeWithContentDescription("关闭播放队列").assertIsDisplayed()
        compose.mainClock.autoAdvance = false
        compose.onNodeWithContentDescription("关闭播放队列").performClick()
        compose.mainClock.advanceTimeBy(32)
        compose.onNodeWithTag("queue-drag-handle").performTouchInput {
            down(center)
            moveBy(Offset(0f, -180f), delayMillis = 180)
            advanceEventTime(300)
            up()
        }
        compose.mainClock.advanceTimeBy(1800)
        compose.mainClock.autoAdvance = true
        // Native fling resolution may finish dismissal or restore the expanded sheet. Both
        // must release the interaction lock; a dismissed dialog must also be safe to reopen.
        compose.runOnIdle { if (!show) show = true }
        compose.onNodeWithContentDescription("关闭播放队列").assertIsDisplayed().performClick()
        compose.onNodeWithTag("queue-surface").assertDoesNotExist()
    }
}
