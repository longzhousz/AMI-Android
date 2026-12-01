package com.longzhousz.ami.data

import android.content.Context
import android.os.Bundle
import android.os.SystemClock
import android.system.Os
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.LargeTest
import androidx.test.platform.app.InstrumentationRegistry
import com.longzhousz.ami.core.CloudTrack
import com.longzhousz.ami.core.PlaybackSnapshot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@LargeTest
@RunWith(AndroidJUnit4::class)
class QueueRecoveryStorageProfileTest {
    @Test fun replacePositionAndColdRecoveryAtEachQueueSize() =
        runBlocking(Dispatchers.IO) {
            for (size in listOf(1, 100, 1000)) {
                profile(size) { selections ->
                    val replacements = mutableListOf<WriteSample>()
                    val positions = mutableListOf<WriteSample>()
                    val recoveries = mutableListOf<Long>()
                    repeat(WARM_UP + SAMPLES) { turn ->
                        val selection = selections[turn % 2]
                        val replaced = replace(selection)
                        val checkpoint = selection.snapshot.copy(position = 1250L)
                        val advanced = position(checkpoint)
                        val recovered = coldRead(checkpoint)
                        assertEquals("Replacement writes no metadata file", 0, replaced.fileWrites)
                        assertEquals("Position writes one checkpoint row", 1L, advanced.rows)
                        assertEquals("Position writes no metadata file", 0, advanced.fileWrites)
                        if (turn >= WARM_UP) {
                            replacements += replaced
                            positions += advanced
                            recoveries += recovered
                        }
                    }
                    report(
                        "size=$size warmup=$WARM_UP samples=$SAMPLES ${summary("replace", replacements)} " +
                            "${summary("position", positions)} ${latency("cold", recoveries)} $footprint",
                    )
                }
            }
        }

    @Test fun oneHundredBackToBackReplacementsOfTheLargestQueue() =
        runBlocking(Dispatchers.IO) {
            profile(1000) { selections ->
                repeat(WARM_UP) { turn -> replace(selections[turn % 2]) }
                val burst =
                    List(100) { turn ->
                        replace(selections[(WARM_UP + turn) % 2])
                    }
                coldRead(selections[(WARM_UP + burst.lastIndex) % 2].snapshot)
                report("size=1000 warmup=$WARM_UP burst=${burst.size} ${summary("replace", burst)} $footprint")
            }
        }

    private suspend fun profile(
        size: Int,
        test: suspend Fixture.(List<Selection>) -> Unit,
    ) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "qa-queue-profile-${System.nanoTime()}"
        val directory = File(context.cacheDir, name)
        check(directory.mkdir())
        try {
            Fixture(context, name, File(directory, "netease-queue.json")).use { fixture ->
                val selections = listOf(selection(size, 10_000), selection(size, 20_000))
                fixture.replace(selections.last())
                fixture.test(selections)
            }
        } finally {
            context.deleteDatabase(name)
            directory.deleteRecursively()
        }
    }

    private class Fixture(
        private val context: Context,
        private val name: String,
        private val queueFile: File,
    ) : AutoCloseable {
        private var db = LibraryDatabase(context, name)
        private val writer = cloud()
        val footprint = Footprint(context.getDatabasePath(name), queueFile)

        private fun cloud() = CloudMusic(context, true, NeteaseTransport(), queuePath = queueFile, accountKeyOverride = { "queue-profile-account" })

        suspend fun replace(selection: Selection) =
            measureWrite {
                val prepared = writer.prepareQueue(selection.tracks)
                val adopted = checkNotNull(writer.adoptQueue(prepared.origin, prepared.tracks))
                val payload = adopted.encode()
                db.savePlayback(selection.snapshot, queueChanged = true, onlinePayload = payload)
                payload.size.toLong()
            }

        suspend fun position(checkpoint: PlaybackSnapshot) =
            measureWrite {
                db.savePlayback(checkpoint, queueChanged = false)
                0L
            }

        suspend fun coldRead(expected: PlaybackSnapshot): Long {
            val start = SystemClock.elapsedRealtimeNanos()
            db.close()
            db = LibraryDatabase(context, name)
            val reader = cloud()
            val (checkpoint, payload) = checkNotNull(db.playbackCheckpoint())
            val online = checkNotNull(reader.recoverQueue(checkpoint.queue, payload))
            val (songs, selected) = checkpoint.restore(db.playbackSongs(checkpoint.queue) + online.songs)
            val micros = (SystemClock.elapsedRealtimeNanos() - start) / 1000
            assertEquals(expected, checkpoint)
            assertEquals(expected.queue, songs.map { it.id })
            assertEquals(expected.index to expected.position, selected)
            footprint.sample()
            return micros
        }

        private suspend fun measureWrite(write: suspend () -> Long): WriteSample {
            val beforeRows = changes()
            val beforeFile = fileVersion()
            val start = SystemClock.elapsedRealtimeNanos()
            val sqlitePayloadBytes = write()
            val micros = (SystemClock.elapsedRealtimeNanos() - start) / 1000
            val newFile = fileVersion()?.takeUnless { it == beforeFile }
            val fileWrites = if (newFile == null) 0 else 1
            val fileBytes = newFile?.bytes ?: 0L
            if (newFile != null) footprint.atomicWrite((beforeFile?.bytes ?: 0L) + fileBytes)
            footprint.sample()
            return WriteSample(micros, changes() - beforeRows, fileWrites, fileBytes, sqlitePayloadBytes)
        }

        private fun changes(): Long =
            db.transaction {
                db.writableDatabase.rawQuery("SELECT total_changes()", null).use { cursor ->
                    check(cursor.moveToFirst())
                    cursor.getLong(0)
                }
            }

        private fun fileVersion(): FileVersion? =
            if (queueFile.isFile) {
                val stat = Os.stat(queueFile.path)
                FileVersion(stat.st_ino, queueFile.lastModified(), stat.st_size)
            } else {
                null
            }

        override fun close() = db.close()
    }

    private class Footprint(
        dbFile: File,
        private val queueFile: File,
    ) {
        private val databaseFiles = listOf(dbFile, File("${dbFile.path}-wal"), File("${dbFile.path}-shm"), File("${dbFile.path}-journal"))
        private val temporaryFile = File("${queueFile.path}.new")
        private var databasePeak = 0L
        private var totalPeak = 0L
        private var cloudWithTemporaryPeak = 0L

        fun sample() {
            val databaseBytes = databaseFiles.sumOf { it.length() }
            databasePeak = maxOf(databasePeak, databaseBytes)
            totalPeak = maxOf(totalPeak, databaseBytes + queueFile.length() + temporaryFile.length())
        }

        fun atomicWrite(bytes: Long) {
            // AtomicFile keeps the old base alongside a complete .new just before renaming.
            cloudWithTemporaryPeak = maxOf(cloudWithTemporaryPeak, bytes)
        }

        override fun toString() = "sampled_db_and_sidecars_peak_b=$databasePeak sampled_total_peak_b=$totalPeak estimated_file_and_tmp_peak_b=$cloudWithTemporaryPeak"
    }

    private data class Selection(
        val tracks: List<CloudTrack>,
        val snapshot: PlaybackSnapshot,
    )

    private data class FileVersion(
        val inode: Long,
        val modified: Long,
        val bytes: Long,
    )

    private data class WriteSample(
        val micros: Long,
        val rows: Long,
        val fileWrites: Int,
        val fileBytes: Long,
        val sqlitePayloadBytes: Long,
    )

    private fun selection(
        size: Int,
        firstId: Int,
    ): Selection {
        val tracks =
            List(size) { index ->
                val id = (firstId + index).toString()
                CloudTrack(id, id, "Track $id", "Artist", "Album", 180_000L, null, true, "501", "Artist", "601")
            }
        return Selection(tracks, PlaybackSnapshot(tracks.map { "netease:${it.id}" }, index = size / 2))
    }

    private fun summary(
        prefix: String,
        samples: List<WriteSample>,
    ): String =
        listOf(
            latency(prefix, samples.map { it.micros }),
            "${prefix}_sqlite_rows=${samples.sumOf { it.rows }}",
            "${prefix}_file_writes=${samples.sumOf { it.fileWrites }}",
            "${prefix}_file_bytes=${samples.sumOf { it.fileBytes }}",
            "${prefix}_sqlite_payload_bytes=${samples.sumOf { it.sqlitePayloadBytes }}",
        ).joinToString(" ")

    private fun latency(
        prefix: String,
        samples: List<Long>,
    ): String {
        val sorted = samples.sorted()
        val middle = sorted.size / 2
        val median = (sorted[middle] + sorted[(sorted.size - 1) / 2]) / 2
        val p95 = sorted[(95 * sorted.size + 99) / 100 - 1]
        return "${prefix}_median_us=$median ${prefix}_p95_us=$p95"
    }

    private fun report(line: String) {
        val results = Bundle().apply { putString("stream", "\nQUEUE_RECOVERY_PROFILE $line\n") }
        InstrumentationRegistry.getInstrumentation().sendStatus(2, results)
    }

    private companion object {
        const val WARM_UP = 3
        const val SAMPLES = 30
    }
}
