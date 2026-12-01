package com.longzhousz.ami.data

import android.content.Context
import android.database.sqlite.SQLiteException
import android.util.AtomicFile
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
    private val mixed = Recovery(a.snapshot, listOf(local.id, xB.song().id, xB.song().id), listOf(local.title, xB.title, xB.title), 2 to 1250L, b.radio)

    @Test fun cancellationBeforePreparationPreservesA() =
        scenario {
            cancelRequest(afterPreparing = false)
            assertEquals(a.snapshot, adopted)
            assertEquals(fullA, coldRead())
        }

    @Test fun partialMetadataWriteFailurePreservesA() =
        scenario {
            failPartialMetadataWrite()
            assertEquals(a.snapshot, adopted)
            assertEquals(fullA, coldRead())
        }

    @Test fun cancellationAfterPreparationLeavesTheOldCheckpointWithNewMetadata() =
        scenario {
            cancelRequest(afterPreparing = true)
            assertEquals(a.snapshot, adopted)
            assertEquals(mixed, coldRead())
        }

    @Test fun rejectionAfterPreparationLeavesTheOldCheckpointWithNewMetadata() =
        scenario {
            prepare(b)
            assertFalse(deliver(b, accepted = false))
            assertEquals(a.snapshot, adopted)
            assertEquals(mixed, coldRead())
        }

    @Test fun adoptionBeforeCommitLeavesTheOldCheckpointWithNewMetadata() =
        scenario {
            prepare(b)
            assertTrue(deliver(b))
            assertEquals(b.snapshot, adopted)
            assertEquals(mixed, coldRead())
        }

    @Test fun sqliteRollsBackQueueRowsAndRetriesTheWholeCheckpoint() =
        scenario {
            prepare(b)
            assertTrue(deliver(b))
            setCheckpointFailure(true)
            assertTrue(runCatching { commit() }.exceptionOrNull() is SQLiteException)
            assertEquals(b.snapshot, adopted)
            assertEquals(mixed, coldRead())
            setCheckpointFailure(false)
            commit()
            assertEquals(fullB, coldRead())
        }

    @Test fun adoptionAndCommitRestoreBOnEveryColdRead() =
        scenario {
            prepare(b)
            assertTrue(deliver(b))
            commit()
            assertEquals(b.snapshot, adopted)
            repeat(2) { assertEquals(fullB, coldRead()) }
        }

    @Test fun identicalOrderDoesNotPreventPrematureFmReplacement() =
        scenario {
            val sameOrder = a.copy(radio = b.radio)
            prepare(sameOrder)
            assertFalse(deliver(sameOrder, accepted = false))
            assertEquals(a.snapshot, adopted)
            assertEquals(fullA.copy(radio = b.radio), coldRead())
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
        private val writer = cloud()
        var adopted: PlaybackSnapshot? = null
            private set

        private fun cloud() = CloudMusic(context, true, NeteaseTransport(), queuePath = queueFile, accountKeyOverride = { "fixture-account" })

        suspend fun seed() {
            LibraryDatabase(context, name).use { it.upsert(local) }
            prepare(a)
            deliver(a)
            commit()
        }

        suspend fun prepare(selection: Selection) = writer.rememberQueue(selection.tracks, selection.radio)

        // The controller acceptance boundary is injected. Storage and restoration below are real.
        fun deliver(
            selection: Selection,
            accepted: Boolean = true,
        ): Boolean {
            if (accepted) adopted = selection.snapshot
            return accepted
        }

        fun commit() {
            val snapshot = checkNotNull(adopted)
            LibraryDatabase(context, name).use { db -> db.savePlayback(snapshot, queueChanged = db.playbackSnapshot()?.queue != snapshot.queue) }
        }

        suspend fun cancelRequest(afterPreparing: Boolean) =
            coroutineScope {
                val request =
                    launch {
                        if (afterPreparing) prepare(b)
                        currentCoroutineContext().cancel()
                        if (!afterPreparing) prepare(b)
                        currentCoroutineContext().ensureActive()
                        deliver(b)
                    }
                request.join()
                assertTrue(request.isCancelled)
            }

        fun failPartialMetadataWrite() {
            val file = AtomicFile(queueFile)
            val output = file.startWrite()
            try {
                output.write('{'.code)
            } finally {
                file.failWrite(output)
            }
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
                    val checkpoint = PlaybackStore(db, prefs, CoroutineScope(job + Dispatchers.IO)).load()
                    val songs = db.playbackSongs(checkpoint.queue) + reopenedCloud.restore(checkpoint.queue)
                    val (restored, location) = checkpoint.restore(songs)
                    Recovery(checkpoint, restored.map(Song::id), restored.map(Song::title), location, reopenedCloud.radio.value)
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
