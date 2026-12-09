package com.longzhousz.ami.data

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.longzhousz.ami.core.CloudTrack
import com.longzhousz.ami.core.PlaybackSnapshot
import com.longzhousz.ami.core.Song
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PlaybackStoreTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    private fun scenario(test: suspend (LibraryDatabase, android.content.SharedPreferences, PlaybackStore) -> Unit) =
        runBlocking {
            val name = "qa-playback-store-${System.nanoTime()}"
            val db = LibraryDatabase(context, name)
            val prefs = context.getSharedPreferences(name, Context.MODE_PRIVATE)
            val job = SupervisorJob()
            val store = PlaybackStore(db, prefs, CoroutineScope(job + Dispatchers.IO))
            try {
                test(db, prefs, store)
            } finally {
                job.cancelAndJoin()
                db.close()
                context.deleteDatabase(name)
                context.deleteSharedPreferences(name)
            }
        }

    private suspend fun saved(
        db: LibraryDatabase,
        value: PlaybackSnapshot,
    ) = withTimeout(20000) {
        while (db.playbackSnapshot() != value) delay(10)
    }

    private fun changes(db: LibraryDatabase): Long =
        db.transaction {
            db.writableDatabase.rawQuery("SELECT total_changes()", null).use { c ->
                c.moveToFirst()
                c.getLong(0)
            }
        }

    @Test fun positionCheckpointDoesNotRewriteA2000SongQueue() =
        scenario { db, _, store ->
            val snapshot = PlaybackSnapshot((0 until 2000).map { "song-$it" }, 1500, 0)
            store.publish(snapshot)
            saved(db, snapshot)
            val before = changes(db)
            val next = snapshot.copy(position = 1250)
            store.publish(next)
            saved(db, next)
            assertEquals("Only the checkpoint row should change", 1L, changes(db) - before)
            assertArrayEquals(byteArrayOf(), db.playbackCheckpoint()!!.onlinePayload)
            val after = changes(db)
            repeat(8) { store.publish(next) }
            delay(100)
            assertEquals(after, changes(db))
        }

    @Test fun legacyQueueMigratesWithoutLosingPositionOrModes() =
        scenario { db, prefs, store ->
            prefs
                .edit()
                .putString(
                    "queue",
                    "[\"a\",\"b\"]",
                ).putInt("queueIndex", 1)
                .putLong("position", 1200)
                .putInt("repeat", 1)
                .putBoolean("shuffle", true)
                .commit()
            val expected = PlaybackSnapshot(listOf("a", "b"), 1, 1200, 1, true)
            val legacy = store.loadCheckpoint()
            assertEquals(expected, legacy.snapshot)
            assertNull(legacy.onlinePayload)
            assertNull(db.playbackSnapshot())
            store.publish(legacy.snapshot)
            saved(db, expected)
            val changed = expected.copy(repeat = 0, shuffle = false)
            store.publish(changed)
            saved(db, changed)
            withTimeout(20000) { while (prefs.getInt("repeat", -1) != 0 || prefs.getBoolean("shuffle", true)) delay(10) }
            assertTrue(prefs.contains("queue"))
            val restart = SupervisorJob()
            try {
                val name = java.io.File(db.readableDatabase.path).name
                LibraryDatabase(context, name).use { reopened ->
                    val loaded = PlaybackStore(reopened, prefs, CoroutineScope(restart + Dispatchers.IO)).loadCheckpoint()
                    assertEquals(changed, loaded.snapshot)
                    assertArrayEquals(byteArrayOf(), loaded.onlinePayload)
                    assertFalse(prefs.contains("queue"))
                }
            } finally {
                restart.cancelAndJoin()
            }
        }

    @Test fun clearingQueueCannotResurrectLegacyDataOnRestart() =
        scenario { db, prefs, store ->
            val first = PlaybackSnapshot(listOf("a"), 0, 10)
            store.publish(first)
            saved(db, first)
            val empty = PlaybackSnapshot(repeat = 1, shuffle = true)
            store.publish(empty)
            saved(db, empty)
            prefs.edit().putString("queue", "[\"old\"]").apply()
            assertEquals(empty, db.playbackSnapshot())
            val restart = SupervisorJob()
            try {
                val reopened = PlaybackStore(db, prefs, CoroutineScope(restart + Dispatchers.IO))
                val loaded = reopened.loadCheckpoint()
                assertEquals(empty, loaded.snapshot)
                assertArrayEquals(byteArrayOf(), loaded.onlinePayload)
            } finally {
                restart.cancelAndJoin()
            }
        }

    @Test fun accountClearWithOnlyLegacyPreferencesDisablesOnlineFallback() =
        scenario { db, prefs, store ->
            prefs.edit().putString("queue", "[\"a\",\"netease:1\"]").commit()

            store.clearOnlineQueue()
            val loaded = store.loadCheckpoint()

            assertEquals(listOf("a", "netease:1"), loaded.snapshot.queue)
            assertArrayEquals(byteArrayOf(), loaded.onlinePayload)
            assertNull(db.playbackSnapshot())
            assertTrue(prefs.contains("queue"))
        }

    @Test fun failedOnlineTransactionRetriesAnIdenticalNextEvent() =
        scenario { db, _, store ->
            val owner = OnlineQueueOwner("test-account")
            val track = CloudTrack("1", "1", "A", "", "", 10_000, null, true)
            val first = PlaybackSnapshot(listOf(track.song().id), 0, 1200)
            val metadataA = OnlineQueue(owner, null, listOf(track))
            val next = first.copy(position = 2400)
            val metadataB = OnlineQueue(owner, null, listOf(track.copy(title = "B")))

            store.publish(first, metadataA)
            saved(db, first)
            val before = changes(db)
            db.writableDatabase.execSQL(
                "CREATE TRIGGER qa_fail_checkpoint BEFORE INSERT ON playback_checkpoint BEGIN SELECT RAISE(ABORT,'fixture'); END",
            )

            store.publish(next, metadataB)
            // SQLite reports the attempted BLOB change in total_changes even when the checkpoint rolls back.
            withTimeout(20000) { while (changes(db) == before) delay(10) }
            assertEquals(first, db.playbackSnapshot())
            assertArrayEquals(metadataA.encode(), db.playbackCheckpoint()!!.onlinePayload)
            db.writableDatabase.execSQL("DROP TRIGGER qa_fail_checkpoint")

            store.publish(next, metadataB)
            saved(db, next)
            assertArrayEquals(metadataB.encode(), db.playbackCheckpoint()!!.onlinePayload)

            val after = changes(db)
            val advanced = next.copy(position = 5000)
            store.publish(advanced, metadataB)
            saved(db, advanced)
            assertEquals(1L, changes(db) - after)
            assertArrayEquals(metadataB.encode(), db.playbackCheckpoint()!!.onlinePayload)
        }

    @Test fun versionSevenReadPreservesTheCheckpointAndLeavesTheOldMetadataEligible() =
        scenario { db, prefs, store ->
            val name = java.io.File(db.readableDatabase.path).name
            db.close()
            val expected = PlaybackSnapshot(listOf("a", "netease:1", "a"), 2, 1200, 1, true)
            legacyLibrary(context, name, 7) { old ->
                createListeningTables(old)
                createBackupLinks(old)
                createLocalPlaylistTables(old)
                expected.queue.forEachIndexed { index, id ->
                    old.execSQL("INSERT INTO playback_queue VALUES (?,?)", arrayOf<Any>(index, id))
                }
                old.execSQL("INSERT INTO playback_checkpoint VALUES (1,2,1200,1,1)")
            }
            prefs.edit().putString("queue", "[\"old-preference\"]").commit()

            val loaded = store.loadCheckpoint()
            assertEquals(expected, loaded.snapshot)
            assertNull(loaded.onlinePayload)
            assertTrue(prefs.contains("queue"))
            assertEquals(9, db.readableDatabase.version)
        }

    @Test fun coldReadAcceptsPayloadAtTheByteLimitAndBoundsMalformedStorage() =
        scenario { db, _, _ ->
            val checkpoint = PlaybackSnapshot(listOf("netease:1"), 0, 1200, 1, true)
            db.savePlayback(checkpoint, queueChanged = true)
            val payload = ByteArray(ONLINE_QUEUE_BYTE_LIMIT) { (it % 173).toByte() }
            db.writableDatabase.execSQL("INSERT INTO playback_online_queue VALUES (1,?)", arrayOf(payload))

            assertArrayEquals(payload, db.playbackCheckpoint()!!.onlinePayload)

            // Simulate an invalid stored row that bypassed the table check.
            db.transaction {
                db.writableDatabase.execSQL("PRAGMA ignore_check_constraints=ON")
                try {
                    db.writableDatabase.execSQL(
                        "UPDATE playback_online_queue SET payload=zeroblob(?) WHERE singleton=1",
                        arrayOf(ONLINE_QUEUE_BYTE_LIMIT + 1),
                    )
                } finally {
                    db.writableDatabase.execSQL("PRAGMA ignore_check_constraints=OFF")
                }
            }
            val loaded = db.playbackCheckpoint()!!
            assertEquals(checkpoint, loaded.snapshot)
            assertArrayEquals(byteArrayOf(), loaded.onlinePayload)
        }

    @Test fun versionTwoUpgradePreservesSongsFavoritesAndTranslations() =
        scenario { db, _, _ ->
            val path = db.readableDatabase.path
            val name = java.io.File(path).name
            db.close()
            legacyLibrary(context, name, 2) { old ->
                old.execSQL(
                    "INSERT INTO songs VALUES ('upgrade','file:///unused','file:///unused','test','Preserved','Artist','Album','',0,1,1000,'WAV',NULL,'',0,NULL,NULL,1,1,NULL,'')",
                )
                old.execSQL("INSERT INTO translations VALUES (?,?)", arrayOf("translation", "[\"保留译文\"]"))
            }
            val song = Song("upgrade", "file:///unused", folder = "test", title = "Preserved")
            assertTrue(db.songs().single { it.id == song.id }.favorite)
            assertEquals("[\"保留译文\"]", db.translation("translation"))
            assertTrue(db.scanRecords().isEmpty())
            assertNull(db.playbackSnapshot())
            assertEquals(9, db.readableDatabase.version)
            assertEquals(path, db.readableDatabase.path)
        }
}
