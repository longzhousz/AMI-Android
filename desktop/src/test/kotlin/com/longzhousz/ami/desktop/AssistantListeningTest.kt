package com.longzhousz.ami.desktop

import com.longzhousz.ami.ListeningQuestion
import com.longzhousz.ami.ListeningSpan
import com.longzhousz.ami.ListeningTopic
import com.longzhousz.ami.core.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.io.File
import java.sql.DriverManager
import java.time.LocalDate
import kotlin.test.*

class AssistantListeningTest {
    @get:Rule val temporary = TemporaryFolder()

    private val today = LocalDate.of(2026, 10, 7)

    private fun seed(folder: File) {
        val d = today.toEpochDay()
        DriverManager.getConnection("jdbc:sqlite:" + File(folder, "library.sqlite3").absolutePath).use { db ->
            db.transaction {
                db.update("INSERT INTO listening_origins VALUES(2,'other')")
                val tracks =
                    listOf(
                        ListeningTrack("a", "最早", "artist-a", "南岸", "album-a", "晴天"),
                        ListeningTrack("b", "等候", "artist-b", "北岸", "album-a", "晴天"),
                        ListeningTrack("c", "昨日", "artist-b", "北岸", "album-b", "早晨"),
                        ListeningTrack("d", "无名", unknownListeningArtistKey, "未知艺人", UNKNOWN_LISTENING_ALBUM_KEY, "未知专辑"),
                    )
                tracks.forEachIndexed { index, track ->
                    val first = listOf(d - 42, d - 1, d - 10, d)[index]
                    db.update(
                        "INSERT INTO listening_tracks(id,music_key,title,artist_key,artist,album_key,album,first_day) VALUES(?,?,?,?,?,?,?,?)",
                        index + 1,
                        track.key,
                        track.title,
                        track.artistKey,
                        track.artist,
                        track.albumKey,
                        track.album,
                        first,
                    )
                }

                fun listen(
                    day: Long,
                    hour: Int,
                    track: Int,
                    time: Long,
                    origin: Int = 1,
                ) {
                    db.update("INSERT INTO listening_song_day VALUES(?,?,?,?)", day, track, origin, time)
                    db.update("INSERT INTO listening_hour VALUES(?,?,?,?) ON CONFLICT DO UPDATE SET millis=millis+excluded.millis", day, hour, origin, time)
                }
                listen(d - 42, 13, 1, 120_000)
                listen(d - 10, 21, 3, 90_000)
                listen(d - 8, 8, 1, 30_000)
                listen(d - 2, 21, 1, 60_000)
                listen(d - 1, 10, 2, 45_000)
                listen(d - 1, 10, 2, 15_000, 2)
                listen(d, 15, 3, 25_000)
                listen(d, 16, 4, 5_000)
                listen(d + 1, 20, 3, 900_000)
            }
        }
    }

    @Test
    fun ranksIncludeUnavailableHistoryAndUseTheSameTotalsAcrossSourcesWithoutDuplicatingDays() {
        val home = temporary.newFolder()
        Library(home).use { library ->
            fun ask(
                topic: ListeningTopic,
                limit: Int = 3,
            ) = library.listeningBrief(ListeningQuestion(ListeningSpan.WEEK, topic, limit), today)
            val empty = ask(ListeningTopic.SUMMARY)
            assertEquals(0L, empty.figures.totalMillis)
            assertNull(empty.figures.previousMillis)
            assertTrue(empty.ranking.isEmpty())
            seed(home)
            val summary = ask(ListeningTopic.SUMMARY)
            assertEquals(ListeningFigures(150_000, 4, 2, 2, 3, 2, 65_000, 30_000), summary.figures)
            assertEquals(listOf("最早"), summary.ranking.map { it.title })
            assertEquals(listOf("最早", "等候", "昨日"), ask(ListeningTopic.SONGS).ranking.map { it.title })
            assertEquals(listOf("等候", "无名"), ask(ListeningTopic.DISCOVERIES).ranking.map { it.title })
            assertEquals(listOf(ListeningEntry("北岸", "", 85_000)), ask(ListeningTopic.ARTISTS, 1).ranking)
            val byAlbum = ask(ListeningTopic.ALBUMS)
            assertEquals(listOf("晴天", "早晨"), byAlbum.ranking.map { it.title })
            assertEquals(ListeningEntry("晴天", "多位艺人", 120_000), byAlbum.ranking.first())
            val habits = ask(ListeningTopic.HABITS)
            assertTrue(habits.ranking.isEmpty())
            assertEquals(ListeningPeaks(today.minusDays(2), 60_000, 10, 60_000, 3), habits.peaks)
            assertEquals(summary.figures, habits.figures)
            assertEquals(0.8f, byAlbum.ranking.first().shareOf(150_000))
            DriverManager.getConnection("jdbc:sqlite:" + File(home, "library.sqlite3").absolutePath).use { db ->
                db.update("UPDATE listening_status SET incomplete=1")
            }
            assertNull(ask(ListeningTopic.COMPARISON).figures.previousMillis)
            assertNotNull(ask(ListeningTopic.COMPARISON).caution)
        }
    }

    @Test
    fun localQuestionsAndFollowUpsNeverChangeTheOpenPageQueueOrDraft() =
        runBlocking {
            val home = temporary.newFolder()
            Library(home).use { library ->
                library.recordListening(Song("fixture", "file:///private", folder = "", title = "落日", artist = "北岸", album = "冬"), 90_000)
            }
            withContext(Dispatchers.Main) {
                val model = DesktopModel(home)
                try {
                    withTimeout(20_000) {
                        while (model.busy) delay(10)
                        model.show(Panel.Assistant)
                        val chat = model.assistant
                        val before = model.player.state.value
                        val page = model.page

                        suspend fun idle() {
                            while (chat.busy) delay(5)
                        }
                        chat.send("最近七天听了多久")
                        idle()
                        val summary = assertNotNull(chat.listening)
                        assertEquals(90_000L, summary.figures.totalMillis)
                        assertEquals("落日", summary.ranking.single().title)
                        chat.followListening(summary, "清空播放队列")
                        assertSame(summary, chat.listening)
                        chat.suggest("草稿")
                        chat.followListening(summary, "按艺人看")
                        assertEquals("草稿", chat.draft.text.toString())
                        assertSame(summary, chat.listening)
                        chat.suggest("")
                        chat.followListening(summary, "按艺人看")
                        idle()
                        val artists = assertNotNull(chat.listening)
                        assertEquals("北岸", artists.ranking.single().title)
                        chat.followListening(summary, "按歌曲看")
                        assertSame(artists, chat.listening)
                        chat.send("上周呢")
                        idle()
                        assertEquals(ListeningQuestion(ListeningSpan.LAST_WEEK, ListeningTopic.ARTISTS), chat.listening?.question)
                        assertEquals(before, model.player.state.value)
                        assertEquals(page, model.page)
                        assertNull(chat.confirmation)
                        chat.send("本月听了多久")
                        chat.cancel()
                        idle()
                        assertNull(chat.listening)
                        chat.send("按艺人看")
                        idle()
                        assertNull(chat.listening)
                        chat.send("本月听了多久")
                        model.show(null)
                        idle()
                        assertNull(chat.listening)
                    }
                } finally {
                    model.shutdown()
                }
            }
        }
}
