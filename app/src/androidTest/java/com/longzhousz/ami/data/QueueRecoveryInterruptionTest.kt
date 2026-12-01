package com.longzhousz.ami.data

import android.content.Context
import android.database.sqlite.SQLiteException
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.longzhousz.ami.core.CloudTrack
import com.longzhousz.ami.core.PlaybackSnapshot
import com.longzhousz.ami.core.Song
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class QueueRecoveryInterruptionTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val local = Song("qa-local", "file:///unused", folder = "qa", title = "L", duration = 180_000)
    private val xA = track("101", "X from A")
    private val xB = track("101", "X from B")
    private val y = track("102", "Y")
    private val z = track("103", "Z")
    private val a =
        Selection(
            listOf(xA, y, xA),
            PlaybackSnapshot(listOf(local.id, xA.song().id, y.song().id, xA.song().id), 3, 1250, 2, true),
            "12345678-1234-1234-1234-123456789abc",
        )
    private val b =
        Selection(
            listOf(z, xB),
            PlaybackSnapshot(listOf(z.song().id, xB.song().id, local.id), 1, 2400, 1, false),
            "22345678-1234-1234-1234-123456789abc",
        )
    private val fullA = Recovery(a.snapshot, a.snapshot.queue, listOf(local.title, xA.title, y.title, xA.title), 3 to 1250L, a.radio)
    private val fullB = Recovery(b.snapshot, b.snapshot.queue, listOf(z.title, xB.title, local.title), 1 to 2400L, b.radio)

    @Test fun cancellationBeforePreparationPreservesA() =
        scenario {
            cancelRequest(afterPreparing = false)
            assertEquals(a.snapshot, adopted)
            assertEquals(fullA, coldRead())
        }

    @Test fun preparationRejectsMetadataAboveTheEntryOrByteLimit() =
        scenario {
            val tooMany = b.copy(tracks = List(1001) { track((10_000 + it).toString(), "Excess track") })
            val longTitle = "长".repeat(800)
            val tooLarge = b.copy(tracks = List(1000) { track((10_000 + it).toString(), longTitle) })
            assertTrue(runCatching { prepare(tooMany) }.exceptionOrNull() is IllegalArgumentException)
            assertTrue(runCatching { prepare(tooLarge) }.exceptionOrNull() is IllegalArgumentException)
            assertEquals(a.snapshot, adopted)
            assertEquals(fullA, coldRead())
        }

    @Test fun cancellationAfterPreparationPreservesTheEntireOldCheckpoint() =
        scenario {
            cancelRequest(afterPreparing = true)
            assertEquals(a.snapshot, adopted)
            assertEquals(fullA, coldRead())
        }

    @Test fun rejectionAfterPreparationPreservesTheEntireOldCheckpoint() =
        scenario {
            val prepared = prepare(b)
            assertFalse(deliver(b, prepared, accepted = false))
            assertEquals(a.snapshot, adopted)
            assertEquals(fullA, coldRead())
        }

    @Test fun adoptionBeforeCommitPreservesTheEntireOldCheckpoint() =
        scenario {
            assertTrue(deliver(b, prepare(b)))
            assertEquals(b.snapshot, adopted)
            assertEquals(fullA, coldRead())
        }

    @Test fun sqliteRollsBackQueueRowsAndRetriesTheWholeCheckpoint() =
        scenario {
            assertTrue(deliver(b, prepare(b)))
            setCheckpointFailure(true)
            assertTrue(runCatching { commit() }.exceptionOrNull() is SQLiteException)
            assertEquals(b.snapshot, adopted)
            assertEquals(fullA, coldRead())
            setCheckpointFailure(false)
            commit()
            assertEquals(fullB, coldRead())
        }

    @Test fun adoptionAndCommitRestoreBOnEveryColdRead() =
        scenario {
            assertTrue(deliver(b, prepare(b)))
            commit()
            assertEquals(b.snapshot, adopted)
            repeat(2) { assertEquals(fullB, coldRead()) }
        }

    @Test fun identicalOrderCommitsOnlyTheAdoptedFmIdentity() =
        scenario {
            val sameOrder = a.copy(radio = b.radio)
            val prepared = prepare(sameOrder)
            assertFalse(deliver(sameOrder, prepared, accepted = false))
            assertEquals(a.snapshot, adopted)
            assertEquals(fullA, coldRead())
            assertTrue(deliver(sameOrder, prepared))
            assertEquals(fullA, coldRead())
            commit()
            assertEquals(fullA.copy(radio = b.radio), coldRead())
        }

    @Test fun latePreparationAndFmResponseCannotOverwriteTheAdoptedQueue() =
        scenario {
            val oldFm = checkNotNull(activeOnline)
            assertNotNull(prepareLateRadioAddition(oldFm))
            val c =
                b.copy(
                    tracks = listOf(z, xA),
                    snapshot = b.snapshot.copy(index = 0, position = 420L),
                    radio = "32345678-1234-1234-1234-123456789abc",
                )
            assertTrue(deliver(c, prepare(c)))
            val lateB = prepare(b)
            assertFalse(deliver(b, lateB, accepted = false))
            assertNull(prepareLateRadioAddition(oldFm))
            assertEquals(c.radio, activeOnline?.radio)
            assertEquals(fullA, coldRead())
            commit()
            val fullC = Recovery(c.snapshot, c.snapshot.queue, listOf(z.title, xA.title, local.title), 0 to 420L, c.radio)
            assertEquals(fullC, coldRead())
        }

    @Test fun accountChangeRejectsAnOldPreparationAndKeepsTheLocalItem() =
        scenario {
            val pendingB = prepare(b)
            switchAccounts()
            assertFalse(pendingB.owner.active)
            assertFalse(deliver(b, pendingB))
            assertNull(activeOnline)
            val localOnly = Recovery(a.snapshot, listOf(local.id), listOf(local.title), 0 to 0L, null)
            assertEquals(localOnly, coldRead())
        }

    @Test fun legacyQueueIsReadUntilTheNewCheckpointCanBeReopened() =
        scenario {
            useLegacyMetadata(prepare(a))
            assertEquals(fullA, coldRead())
            assertTrue(hasLegacyMetadata())
            assertTrue(deliver(b, prepare(b)))
            assertEquals(fullA, coldRead())
            commit()
            assertTrue(hasLegacyMetadata())
            assertEquals(fullB, coldRead())
            assertFalse(hasLegacyMetadata())
            assertEquals(fullB, coldRead())
        }

    private fun scenario(test: suspend Fixture.() -> Unit) =
        runBlocking(Dispatchers.IO) {
            val name = "qa-queue-recovery-${System.nanoTime()}"
            val directory = File(context.cacheDir, name)
            check(directory.mkdir())
            val fixture = Fixture(name, File(directory, "netease-queue.json"))
            try {
                fixture.seed()
                assertEquals(fullA, fixture.coldRead())
                fixture.test()
            } finally {
                directory.deleteRecursively()
                context.deleteDatabase(name)
                context.deleteSharedPreferences(name)
            }
        }

    private inner class Fixture(
        private val name: String,
        private val queueFile: File,
    ) {
        private val prefs = context.getSharedPreferences(name, Context.MODE_PRIVATE)
        private var account = "fixture-account"
        private val writer = cloud()
        private var adoptedOnline: OnlineQueue? = null
        val activeOnline get() = writer.activeQueue
        var adopted: PlaybackSnapshot? = null
            private set

        private fun cloud() = CloudMusic(context, true, NeteaseTransport(), queuePath = queueFile, accountKeyOverride = { account })

        suspend fun seed() {
            LibraryDatabase(context, name).use { it.upsert(local) }
            check(deliver(a, prepare(a)))
            commit()
        }

        suspend fun prepare(selection: Selection) = writer.prepareQueue(selection.tracks, selection.radio)

        suspend fun prepareLateRadioAddition(previous: OnlineQueue) = writer.prepareRadioAddition(previous, previous.songs.map(Song::id), listOf(z))

        suspend fun switchAccounts() {
            account = "different-fixture-account"
            prepare(b)
        }

        // The controller acceptance boundary is injected. Storage and restoration below are real.
        fun deliver(
            selection: Selection,
            online: OnlineQueue,
            accepted: Boolean = true,
        ): Boolean {
            if (!accepted) return false
            adoptedOnline = writer.adoptQueue(online.origin, online.tracks) ?: return false
            adopted = selection.snapshot
            return true
        }

        fun commit() {
            val snapshot = checkNotNull(adopted)
            val metadata = checkNotNull(adoptedOnline).encode()
            LibraryDatabase(context, name).use { db ->
                db.savePlayback(snapshot, queueChanged = db.playbackSnapshot()?.queue != snapshot.queue, onlinePayload = metadata)
            }
        }

        fun useLegacyMetadata(online: OnlineQueue) {
            queueFile.writeBytes(online.encode())
            LibraryDatabase(context, name).use { db -> db.writableDatabase.delete("playback_online_queue", null, null) }
        }

        fun hasLegacyMetadata() = queueFile.isFile

        suspend fun cancelRequest(afterPreparing: Boolean) =
            coroutineScope {
                val request =
                    launch {
                        val preparedBeforeCancellation = if (afterPreparing) prepare(b) else null
                        currentCoroutineContext().cancel()
                        val prepared = preparedBeforeCancellation ?: prepare(b)
                        currentCoroutineContext().ensureActive()
                        deliver(b, prepared)
                    }
                request.join()
                assertTrue(request.isCancelled)
            }

        fun setCheckpointFailure(enabled: Boolean) {
            LibraryDatabase(context, name).use { db ->
                val sql =
                    if (enabled) {
                        "CREATE TRIGGER qa_checkpoint_failure BEFORE INSERT ON playback_checkpoint BEGIN SELECT RAISE(ABORT, 'fixture'); END"
                    } else {
                        "DROP TRIGGER qa_checkpoint_failure"
                    }
                db.writableDatabase.execSQL(sql)
            }
        }

        suspend fun coldRead(): Recovery =
            LibraryDatabase(context, name).use { db ->
                val job = SupervisorJob()
                try {
                    val reopenedCloud = cloud()
                    val (checkpoint, payload) = PlaybackStore(db, prefs, CoroutineScope(job + Dispatchers.IO)).loadCheckpoint()
                    val online = reopenedCloud.recoverQueue(checkpoint.queue, payload)
                    val songs = db.playbackSongs(checkpoint.queue) + online?.songs.orEmpty()
                    val (restored, location) = checkpoint.restore(songs)
                    Recovery(checkpoint, restored.map(Song::id), restored.map(Song::title), location, online?.radio)
                } finally {
                    job.cancelAndJoin()
                }
            }
    }

    private data class Selection(
        val tracks: List<CloudTrack>,
        val snapshot: PlaybackSnapshot,
        val radio: String,
    )

    private data class Recovery(
        val checkpoint: PlaybackSnapshot,
        val ids: List<String>,
        val titles: List<String>,
        val location: Pair<Int, Long>,
        val radio: String?,
    )

    private fun track(
        id: String,
        title: String,
    ) = CloudTrack(id, id, title, "Artist", "Album", 180_000, null, true)
}
