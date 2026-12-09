package com.longzhousz.ami.data

import android.graphics.Bitmap
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.longzhousz.ami.MaterialEvidence
import com.longzhousz.ami.R
import com.longzhousz.ami.core.*
import com.longzhousz.ami.core.experience.ExperienceComponent
import com.longzhousz.ami.core.experience.ExperienceLayout
import com.longzhousz.ami.core.experience.ExperiencePage
import com.longzhousz.ami.ui.AmiTheme
import com.longzhousz.ami.ui.ListeningStatsScreen
import kotlinx.coroutines.*
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import java.io.File
import java.time.LocalDate

/** Synthetic listening only; these fixtures are never included in the distribution APK. */
@RunWith(AndroidJUnit4::class)
class ListeningStatsScreenTest {
    @get:Rule val compose = createComposeRule()
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val name = "qa-listening-ui-${System.nanoTime()}.db"
    private lateinit var db: LibraryDatabase
    private lateinit var store: ListeningStatsStore
    private lateinit var job: Job
    private val today get() = LocalDate.now()
    private lateinit var tracks: List<ListeningTrack>

    @Before fun prepare() {
        db = LibraryDatabase(context, name)
        job = SupervisorJob()
        store = ListeningStatsStore(db, CoroutineScope(job + Dispatchers.IO))
        val titles = listOf("晚风", "河岸的灯", "晨间列车", "无声的夏天", "回声", "星夜", "远山", "留白", "旧时光", "海的另一边", "日落之后", "慢慢", "不眠之城", "风经过")
        val artists = listOf("林间回声", "北岸", "The Morning Lines", "Blue Hours", "纸飞机", "云的轨迹", "南方旅人")
        val albums = listOf("晚风与回声", "海边来信", "Morning Light", "Blue Hours", "纸上的远方", "云的形状", "漫长的夏天")
        tracks =
            titles.mapIndexed { index, title ->
                Song(
                    "netease:${9000000 + index}",
                    "ami-cloud://song/${9000000 + index}",
                    folder = "qa",
                    title = title,
                    artist = artists[index / 2],
                    album = albums[index / 2],
                    neteaseId = "${9000000 + index}",
                    primaryArtistId = "${8000000 + index / 2}",
                    primaryArtistName = artists[index / 2],
                    albumId = "${7000000 + index / 2}",
                ).listeningTrack()
            }
        val rows =
            buildList {
                var date = today.withDayOfMonth(1).minusMonths(14)
                var index = 0
                while (date <= today) {
                    if (index % 11 !=
                        0
                    ) {
                        repeat(7) { n ->
                            add(ListeningSlice(tracks[(index + n) % tracks.size], date, (18 + n + index % 3) % 24, (2 + (index + n) % 9) * 60_000L))
                        }
                    }
                    date = date.plusDays(1)
                    index++
                }
            }
        store.write(rows)
    }

    @After fun cleanup() {
        runBlocking { job.cancelAndJoin() }
        db.close()
        context.deleteDatabase(name)
    }

    private fun screenshot(name: String) {
        compose.mainClock.advanceTimeBy(600)
        compose.waitForIdle()
        val image = compose.onRoot().captureToImage().asAndroidBitmap()
        File(context.filesDir, "qa/$name.png").apply { parentFile!!.mkdirs() }.outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun ready() {
        compose.waitUntil(15000) { compose.onAllNodesWithTag("listening-duration").fetchSemanticsNodes().isNotEmpty() }
    }

    @Test fun weekMonthYearChartsRemainInteractiveAndSupportBothThemes() {
        var dark by mutableStateOf(false)
        compose.setContent { AmiTheme(if (dark) "dark" else "light") { Surface { ListeningStatsScreen(store, {}) } } }
        ready()
        screenshot("listening-month")
        compose.onNodeWithTag("listening-WEEK").performClick()
        compose.onNodeWithTag("listening-WEEK").assertIsSelected()
        ready()
        val report = compose.onNodeWithTag("listening-report")
        report.performScrollToKey("report-slot:report_calendar")
        compose.onNodeWithTag("listening-calendar").assertIsDisplayed()
        report.performScrollToKey("report-header")
        compose.onNodeWithTag("listening-YEAR").performClick()
        compose.onNodeWithTag("listening-YEAR").assertIsSelected()
        ready()
        screenshot("listening-year")
        report.performScrollToKey("report-slot:report_calendar")
        screenshot("listening-calendar")
        report.performScrollToKey("report-slot:report_songs")
        compose.onNodeWithText("反复相伴的歌").assertIsDisplayed()
        report.performScrollToKey("report-slot:report_artists")
        screenshot("listening-artists")
        report.performScrollToKey("report-slot:report_albums")
        compose.onNodeWithText("常驻的唱片").assertIsDisplayed()
        report.performScrollToKey("report-slot:report_hours")
        screenshot("listening-hours")
        report.performScrollToKey("report-slot:report_discovery")
        compose.onNodeWithText("初遇，也重逢").assertIsDisplayed()
        compose.runOnIdle { dark = true }
        report.performScrollToKey("report-header")
        compose.onNodeWithTag("listening-MONTH").performClick()
        ready()
        screenshot("listening-dark")
    }

    @Test fun allThreeHeaderRowsScrollAwayAndRestoreWithTheReport() {
        val restoration = StateRestorationTester(compose)
        restoration.setContent { AmiTheme("light") { Surface { ListeningStatsScreen(store, {}) } } }
        ready()

        val list = compose.onNodeWithTag("listening-report")
        val title = compose.onNodeWithText("我的聆听")
        val period = compose.onNodeWithTag("listening-MONTH")
        val date = compose.onNodeWithContentDescription("上一月")
        title.assert(hasAnyAncestor(hasTestTag("listening-report"))).assertIsDisplayed()
        list.performTouchInput { swipeUp() }
        title.assertIsNotDisplayed()
        period.assertIsNotDisplayed()
        date.assertIsNotDisplayed()

        val songs = compose.onNodeWithTag("listening-songs")
        list.performScrollToKey("report-slot:report_songs")
        val initialY = songs.getUnclippedBoundsInRoot().top
        val topSong =
            runBlocking {
                store
                    .report(ListeningPeriod(ListeningScale.MONTH, today))
                    .topSongs
                    .first()
                    .title
            }
        compose.onNode(hasText(topSong) and hasClickAction() and hasAnyAncestor(hasTestTag("listening-songs"))).performClick()
        compose.onNodeWithText("关闭").performClick()
        assertEquals(initialY.value, songs.getUnclippedBoundsInRoot().top.value, 1f)
        restoration.emulateSavedInstanceStateRestore()
        compose.waitUntil(15_000) { compose.onAllNodesWithTag("listening-songs").fetchSemanticsNodes().isNotEmpty() }
        assertEquals(initialY.value, songs.getUnclippedBoundsInRoot().top.value, 1f)
        title.assertIsNotDisplayed()

        list.performScrollToKey("report-header")
        title.assertIsDisplayed()
        period.assertIsSelected()
        date.assertIsEnabled().performClick()
        ready()
        val previous = ListeningPeriod(ListeningScale.MONTH, today).move(-1)
        compose.onNodeWithText(previous.label).assertIsDisplayed()
    }

    @Test fun yearCalendarLetsUsersChooseAnExactDayFromAFullSizeRow() {
        compose.setContent { AmiTheme("light") { Surface { ListeningStatsScreen(store, {}) } } }
        ready()
        compose.onNodeWithTag("listening-YEAR").performClick()
        ready()
        compose.onNodeWithTag("listening-report").performScrollToKey("report-slot:report_calendar")
        compose.onNodeWithText("12 月").performScrollTo().performClick()
        val days = compose.onNodeWithTag("listening-month-days")
        days.performScrollToIndex(30)
        val last = compose.onNodeWithText("31 日")
        val bounds = last.getUnclippedBoundsInRoot()
        assertTrue((bounds.bottom - bounds.top).value >= 48)
        MaterialEvidence.open("year-calendar", "image")?.let {
            InstrumentationRegistry.getInstrumentation().uiAutomation.waitForIdle(500, 5_000)
            it.screen("december-days")
        }
        last.performTouchInput { click() }
        days.assertDoesNotExist()
        compose.onNodeWithText("12 月 31 日 · ", substring = true).performScrollTo().assertIsDisplayed()
    }

    @Test fun customizedReportKeepsSelectedCardOrderAndPeriodControls() {
        val slots = listOf(ExperienceComponent("favorites", "report_songs"), ExperienceComponent("summary", "report_overview"))
        val layout = ExperienceLayout(mapOf(ExperiencePage.LISTENING to slots))
        compose.setContent { AmiTheme("light") { Surface { ListeningStatsScreen(store, {}, layout = layout) } } }
        compose.waitUntil(10_000) { compose.onAllNodesWithTag("listening-songs").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("listening-songs").assertIsDisplayed()
        val report = compose.onNodeWithTag("listening-report")
        report.performScrollToKey("report-slot:summary")
        compose.onNodeWithTag("listening-overview").assertIsDisplayed()
        compose.onNodeWithTag("listening-trend").assertDoesNotExist()
        report.performScrollToKey("report-header")
        compose.onNodeWithTag("listening-WEEK").performClick()
        compose.waitUntil(10_000) { compose.onAllNodesWithTag("listening-songs").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("listening-songs").assertIsDisplayed()
    }

    @Test fun dataIsASnapshotUntilManualRefresh() {
        compose.setContent { AmiTheme("light") { Surface { ListeningStatsScreen(store, {}) } } }
        ready()

        fun number() =
            compose
                .onNodeWithTag("listening-duration")
                .fetchSemanticsNode()
                .config[SemanticsProperties.Text]
                .single()
                .text
        val before = number()
        store.write(listOf(ListeningSlice(tracks.first(), today, 12, 3_600_000)))
        compose.mainClock.advanceTimeBy(20_000)
        assertEquals(before, number())
        val list = compose.onNodeWithTag("listening-report")
        list.performScrollToKey("report-slot:report_albums")
        list.performTouchInput { swipe(center, center + Offset(0f, height * .15f), durationMillis = 400) }
        list.performScrollToKey("report-header")
        assertEquals(before, number())
        list.performTouchInput { swipeDown() }
        compose.waitUntil(10000) { number() != before }
    }

    @Test fun periodSelectorCanRecoverFromAReportReadError() {
        val sql = db.writableDatabase
        sql.execSQL("ALTER TABLE listening_hour RENAME TO unavailable_hours")
        compose.setContent { AmiTheme("light") { Surface { ListeningStatsScreen(store, {}) } } }
        compose.waitUntil(15_000) { compose.onAllNodesWithText("重试").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("聆听记录暂时无法读取").assertIsDisplayed()
        sql.execSQL("ALTER TABLE unavailable_hours RENAME TO listening_hour")
        compose.onNodeWithTag("listening-YEAR").performClick()
        ready()
        compose.onNodeWithTag("listening-YEAR").assertIsSelected()
        compose.onNodeWithText("聆听记录暂时无法读取").assertDoesNotExist()
    }

    @Test fun chartsShowDailyAndHourlyPeaksAlongsideDistinctSongCountsAndTimeShares() {
        runBlocking { store.clear() }
        val day = today.withDayOfMonth(1)
        store.write(
            listOf(
                ListeningSlice(tracks[0], day.minusDays(1), 23, 60_000),
                ListeningSlice(tracks[0], day, 23, 3_600_000),
                ListeningSlice(tracks[1], day, 23, 900_000),
                ListeningSlice(tracks[1], day, 16, 900_000),
            ),
        )
        compose.setContent { AmiTheme("light") { Surface { ListeningStatsScreen(store, {}) } } }
        ready()
        val list = compose.onNodeWithTag("listening-report")
        list.performScrollToKey("report-slot:report_trend")
        compose.onNodeWithText(context.getString(R.string.listening_peak_day, day.monthValue, 1, "1 小时 30 分")).assertIsDisplayed()
        list.performScrollToKey("report-slot:report_hours")
        compose.onNodeWithText(context.getString(R.string.listening_peak_hour, 23, 24, "1 小时 15 分")).assertIsDisplayed()
        list.performScrollToKey("report-slot:report_discovery")
        for ((resource, share) in listOf(R.string.listening_first_heard_count to "33.3%", R.string.listening_returning_count to "66.7%")) {
            val label = hasText(context.getString(resource, 1))
            val time = hasText(context.getString(R.string.listening_time_share, share))
            compose.onNode(label and time).assertIsDisplayed()
        }
    }

    @Test fun clearingNeedsConfirmationAndLeavesSourceMusicUntouched() {
        db.upsert(Song("protected", "file:///protected", folder = "qa", title = "保留的本地歌曲", favorite = true))
        db.toggleFavorite("protected")
        assertTrue(db.songs().single().favorite)
        compose.setContent { AmiTheme("dark") { Surface { ListeningStatsScreen(store, {}) } } }
        ready()
        compose.onNodeWithContentDescription("聆听选项").performClick()
        compose.onNodeWithText("清除聆听记录").performClick()
        compose.onNodeWithText("取消").performClick()
        assertTrue(runBlocking { store.report(ListeningPeriod(ListeningScale.MONTH, today)) }.totalMillis > 0)
        compose.onNodeWithContentDescription("聆听选项").performClick()
        compose.onNodeWithText("清除聆听记录").performClick()
        val confirmation = compose.onNodeWithTag("clear-listening-records")
        confirmation.performTouchInput {
            click(centerRight)
            swipe(start = center, end = centerRight)
            swipe(start = Offset(8f, centerY), end = center)
            down(Offset(8f, centerY))
            moveTo(centerRight)
            cancel()
        }
        confirmation.assertIsDisplayed()
        assertTrue(runBlocking { store.report(ListeningPeriod(ListeningScale.MONTH, today)) }.totalMillis > 0)
        confirmation.performTouchInput { swipe(start = Offset(8f, centerY), end = centerRight) }
        compose.waitUntil(10000) { compose.onAllNodesWithText("从下一首歌，开始积累").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("我的聆听").assertIsDisplayed()
        compose.onNodeWithTag("listening-WEEK").performClick()
        compose.waitUntil(10_000) { compose.onAllNodesWithText("从下一首歌，开始积累").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("listening-WEEK").assertIsSelected()
        assertTrue(db.songs().single().favorite)
        screenshot("listening-empty")
    }
}
