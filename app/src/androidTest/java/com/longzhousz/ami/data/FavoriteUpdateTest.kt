package com.longzhousz.ami.data

import android.content.ComponentCallbacks2
import android.database.sqlite.SQLiteConstraintException
import android.database.sqlite.SQLiteCursor
import android.database.sqlite.SQLiteDatabase
import android.graphics.Bitmap
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import coil.Coil
import coil.memory.MemoryCache
import com.longzhousz.ami.AmiApplication
import com.longzhousz.ami.core.LibrarySnapshot
import com.longzhousz.ami.core.Song
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

@RunWith(AndroidJUnit4::class)
class FavoriteUpdateTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val app get() = instrumentation.targetContext.applicationContext as AmiApplication

    @Test fun explicitSetAndAnotherTogglePublishInWriteOrder() =
        verifyInterleaving(expectedFavorites = listOf(true, true)) { repository, tracks ->
            repository.favorite(tracks.last())
        }

    @Test fun explicitSetAndSameSongTogglePublishInWriteOrder() =
        verifyInterleaving(expectedFavorites = listOf(false, false)) { repository, tracks ->
            repository.favorite(tracks.first())
        }

    @Test fun reloadPublishesNewMetadataAlongsideAnExplicitFavorite() =
        verifyInterleaving(expectedFavorites = listOf(true, false), secondTitle = "Reimported") { repository, tracks ->
            repository.db.upsert(tracks.last().copy(title = "Reimported"))
            repository.reload()
        }

    @Test fun coldAndLoadedFavoriteWritesAvoidSummariesAndExplicitRetriesReuseSnapshot() =
        runBlocking(Dispatchers.IO) {
            LocalLibraryFixture(app).use { fixture ->
                val repository = fixture.repository
                val summaries = countSummaryQueries(repository.db)
                val (first, second) = seedTracks(repository)
                val empty = repository.library.value
                repository.setFavorite(first.id, true)
                repository.favorite(second)
                assertSame(empty, repository.library.value)
                assertTrue(repository.songs.value.isEmpty())
                assertEquals(listOf(true, true), readFavorites(repository.db))
                assertEquals(0, summaries.get())

                fixture.load()
                assertEquals(1, summaries.get())
                assertEquals(
                    listOf(true, true),
                    repository.library.value.songs
                        .map(Song::favorite),
                )
                val loaded = repository.library.value
                repository.setFavorite(first.id, true)
                assertSame(loaded, repository.library.value)
                repository.favorite(second)
                repository.setFavorite(first.id, false)
                assertEquals(1, summaries.get())
                assertViews(repository, listOf(false, false), second.title)
            }
        }

    @Test fun rejectedAndMissingRowsDoNotPublishFavoriteChanges() =
        runBlocking(Dispatchers.IO) {
            LocalLibraryFixture(app).use { fixture ->
                val repository = fixture.repository
                val (first, second) = seedTracks(repository)
                fixture.load()
                val before = repository.library.value
                repository.db.writableDatabase.execSQL(
                    "CREATE TRIGGER reject_favorite BEFORE UPDATE OF favorite ON songs BEGIN SELECT RAISE(ABORT, 'fixture'); END",
                )
                expectFailure<SQLiteConstraintException> { repository.setFavorite(first.id, true) }
                expectFailure<SQLiteConstraintException> { repository.favorite(first) }
                assertSame(before, repository.library.value)
                assertEquals(listOf(false, false), readFavorites(repository.db))
                repository.db.writableDatabase.execSQL("DROP TRIGGER reject_favorite")

                repository.db.remove(first.id)
                repository.setFavorite(first.id, true)
                repository.favorite(first)
                assertSame(before, repository.library.value)
                assertSame(before.songs, repository.songs.value)
                repository.reload()
                assertEquals(
                    listOf(second.id),
                    repository.library.value.songs
                        .map(Song::id),
                )
            }
        }

    @Test fun cancellationAfterWriteStillPublishesAndCancelledWaiterDoesNotWrite() =
        runBlocking {
            val gate = PublicationGate()
            publicationFixture(gate).use { fixture ->
                val repository = fixture.repository
                val (first, second) = seedTracks(repository)
                fixture.load()
                val setter = async { repository.setFavorite(first.id, true) }
                try {
                    gate.await()
                    val thread = CompletableDeferred<Thread>()
                    val toggle =
                        async(Dispatchers.IO) {
                            thread.complete(Thread.currentThread())
                            repository.favorite(second)
                        }
                    try {
                        assertEquals(Thread.State.BLOCKED, awaitBlockedOrCompleted(thread, toggle))
                    } finally {
                        toggle.cancel()
                        setter.cancel()
                    }
                    gate.release()
                    expectFailure<CancellationException> { setter.await() }
                    expectFailure<CancellationException> { toggle.await() }
                    assertViews(repository, listOf(true, false), second.title)
                } finally {
                    gate.release()
                }
            }
        }

    private fun verifyInterleaving(
        expectedFavorites: List<Boolean>,
        secondTitle: String = SECOND_TITLE,
        compete: suspend (LibraryRepository, List<Song>) -> Unit,
    ) = runBlocking {
        val gate = PublicationGate()
        publicationFixture(gate).use { fixture ->
            val repository = fixture.repository
            val summaries = countSummaryQueries(repository.db)
            val tracks = seedTracks(repository)
            fixture.load()
            coroutineScope {
                val setter = async { repository.setFavorite(tracks.first().id, true) }
                try {
                    gate.await()
                    val thread = CompletableDeferred<Thread>()
                    val competing =
                        async(Dispatchers.IO) {
                            thread.complete(Thread.currentThread())
                            compete(repository, tracks)
                        }
                    // In the baseline this completes before the parked setter. The fixed writer owns the monitor.
                    awaitBlockedOrCompleted(thread, competing)
                } finally {
                    gate.release()
                }
                setter.await()
            }
            assertEquals(if (secondTitle == SECOND_TITLE) 1 else 2, summaries.get())
            assertViews(repository, expectedFavorites, secondTitle)
            repository.db.close()
            LibraryDatabase(fixture.context).use { reopened -> assertEquals(expectedFavorites, readFavorites(reopened)) }
        }
    }

    private fun publicationFixture(gate: PublicationGate) = LocalLibraryFixture(app) { context -> LibraryRepository(context, beforeSnapshotPublish = gate::pause) { CloudMusic(it) } }

    private suspend fun awaitBlockedOrCompleted(
        started: CompletableDeferred<Thread>,
        action: Deferred<Unit>,
    ): Thread.State? =
        withTimeout(5_000) {
            val thread = started.await()
            while (!action.isCompleted &&
                (thread.state != Thread.State.BLOCKED || thread.stackTrace.none { it.className.startsWith(LibraryRepository::class.java.name) })
            ) {
                yield()
            }
            Thread.State.BLOCKED.takeUnless { action.isCompleted }
        }

    private fun seedTracks(repository: LibraryRepository): List<Song> =
        listOf(
            Song("first", "file:///unused", folder = "qa", title = "First", album = "Record", track = 1, importedAt = 1),
            Song("second", "file:///unused", folder = "qa", title = SECOND_TITLE, album = "Record", track = 2, importedAt = 2),
        ).also { tracks -> repository.db.transaction { tracks.forEach(repository.db::upsert) } }

    private fun assertViews(
        repository: LibraryRepository,
        expectedFavorites: List<Boolean>,
        secondTitle: String,
    ) {
        assertEquals("SQLite favorites", expectedFavorites, readFavorites(repository.db))
        val persisted = repository.db.songSummaries()
        assertEquals(secondTitle, persisted.last().title)
        val snapshot = repository.library.value
        assertEquals("Snapshot songsById", persisted, persisted.map { snapshot.songsById.getValue(it.id) })
        assertEquals("Snapshot songs", persisted, snapshot.songs)
        assertEquals("Compatibility songs", persisted, repository.songs.value)
        val album = snapshot.albums.single()
        assertEquals("Album tracks", persisted, album.songs)
        assertSame(album, snapshot.albumsByKey.getValue(album.key))
        assertEquals("Favorite search", persisted.filter(Song::favorite), snapshot.search("", onlyFavorites = true, recent = false).songs)
    }

    private fun readFavorites(db: LibraryDatabase): List<Boolean> =
        db.readableDatabase.rawQuery("SELECT favorite FROM songs ORDER BY imported_at", null).use { cursor ->
            buildList { while (cursor.moveToNext()) add(cursor.getInt(0) == 1) }
        }

    private fun countSummaryQueries(db: LibraryDatabase): AtomicInteger {
        val count = AtomicInteger()
        val params =
            SQLiteDatabase.OpenParams
                .Builder()
                .addOpenFlags(SQLiteDatabase.ENABLE_WRITE_AHEAD_LOGGING)
                .setCursorFactory { _, driver, table, query ->
                    if ("INDEXED BY lyric_overrides_summary" in query.toString()) count.incrementAndGet()
                    SQLiteCursor(driver, table, query)
                }.build()
        db.setOpenParams(params)
        return count
    }

    private inline fun <reified E : Exception> expectFailure(action: () -> Unit) {
        val failure = runCatching(action).exceptionOrNull()
        assertTrue("Expected ${E::class.simpleName}, got ${failure?.javaClass?.simpleName}", failure is E)
    }

    private class PublicationGate {
        private val used = AtomicBoolean()
        private val entered = CompletableDeferred<Unit>()
        private val finish = CountDownLatch(1)

        fun pause(snapshot: LibrarySnapshot) {
            if (snapshot.songsById["first"]?.favorite == true && used.compareAndSet(false, true)) {
                entered.complete(Unit)
                check(finish.await(8, TimeUnit.SECONDS))
            }
        }

        suspend fun await() = withTimeout(5_000) { entered.await() }

        fun release() = finish.countDown()
    }

    private companion object {
        const val SECOND_TITLE = "Second"
    }

    @Test fun repeatedTapsFromAnOldSongToggleTheCurrentRecordAndUpdateAlbumViews() =
        runBlocking(Dispatchers.IO) {
            val repo = app.repository
            val prefix = "qa-favorite-${System.nanoTime()}"
            val songs =
                (0 until 1000).map {
                    Song("$prefix-$it", "file:///unused", folder = prefix, title = "Track $it", album = "Album ${it / 100}", importedAt = it.toLong())
                }
            try {
                repo.load()
                repo.db.transaction { songs.forEach(repo.db::upsert) }
                repo.reload()
                val before = repo.library.value
                val unchanged = before.albums.first { it.title == "Album 0" }
                val started = System.nanoTime()
                repo.favorite(songs[812])
                val firstToggleMs = (System.nanoTime() - started) / 1e6
                val after = repo.library.value
                assertTrue(after.songsById.getValue(songs[812].id).favorite)
                assertFalse(before.songsById.getValue(songs[812].id).favorite)
                assertSame(unchanged, after.albumsByKey[unchanged.key])
                assertTrue(
                    after.albums
                        .single { it.title == "Album 8" }
                        .songs
                        .single { it.id == songs[812].id }
                        .favorite,
                )
                val secondStarted = System.nanoTime()
                repo.favorite(songs[812]) // The original false-valued object is deliberately stale.
                val secondToggleMs = (System.nanoTime() - secondStarted) / 1e6
                assertFalse(
                    repo.library.value.songsById
                        .getValue(songs[812].id)
                        .favorite,
                )
                assertFalse(
                    repo.db
                        .songSummaries()
                        .single { it.id == songs[812].id }
                        .favorite,
                )
                val out = File(app.filesDir, "qa/performance/favorite-local-update.json").apply { parentFile!!.mkdirs() }
                out.writeText(
                    JSONObject()
                        .put(
                            "tracks",
                            1000,
                        ).put("twoToggleMs", firstToggleMs + secondToggleMs)
                        .put("staleTapCorrect", true)
                        .put("unaffectedAlbumReused", true)
                        .toString(2),
                )
            } finally {
                repo.db.transaction { songs.forEach { repo.db.remove(it.id) } }
                repo.reload()
            }
        }

    @Test fun memoryPressureClearsOptionalCachesAndLyricsRemainReadable() =
        runBlocking(Dispatchers.IO) {
            val repo = app.repository
            val song = Song("qa-pressure-${System.nanoTime()}", "file:///unused", folder = "qa", title = "Pressure", lyrics = "[00:00]Keep the original lyrics")
            val key = MemoryCache.Key(song.id)
            val bitmap = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888)
            try {
                repo.db.upsert(song)
                val summary = repo.db.songSummaries().single { it.id == song.id }
                assertEquals(song.lyrics, repo.lyrics.load(summary).original)
                val images = Coil.imageLoader(app).memoryCache!!
                images[key] = MemoryCache.Value(bitmap)
                assertTrue(repo.lyrics.cachedBytes > 0)
                assertNotNull(images[key])
                instrumentation.runOnMainSync { app.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL) }
                assertEquals(0, repo.lyrics.cachedBytes)
                assertNull(images[key])
                assertEquals(song.lyrics, repo.lyrics.load(summary).original)
            } finally {
                repo.db.remove(song.id)
                repo.lyrics.trim()
                repo.reload()
                bitmap.recycle()
            }
        }
}
