package com.longzhousz.ami

import android.content.ComponentName
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.longzhousz.ami.core.CloudTrack
import com.longzhousz.ami.core.PlaybackSnapshot
import com.longzhousz.ami.core.Song
import com.longzhousz.ami.data.LibraryDatabase
import com.longzhousz.ami.data.OnlineQueue
import com.longzhousz.ami.data.SecretStore
import com.longzhousz.ami.playback.PlaybackService
import com.longzhousz.ami.playback.mediaItem
import com.longzhousz.ami.playback.onlineMediaItem
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class QueueRecoveryMediaSessionTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val repository get() = (context.applicationContext as AmiApplication).repository
    private val radioA = "12345678-1234-1234-1234-123456789abc"
    private val radioB = "22345678-1234-1234-1234-123456789abc"
    private val local = Song("qa-recovery-local", "file:///unused.wav", folder = "qa", title = "L", duration = 180_000)
    private val x = CloudTrack("101", "101", "X from A", "QA", "QA", 180_000, null, true)
    private val y = x.copy(id = "102", originalId = "102", title = "Y")
    private val z = x.copy(id = "103", originalId = "103", title = "Z")
    private val replacement = PlaybackSnapshot(listOf(z.song().id, x.song().id, local.id), 1, 2400, Player.REPEAT_MODE_OFF, false)

    @Test fun playbackServiceRestoresTheLastCommitAcrossAnAdoptedReplacement() =
        runBlocking {
            val secret = SecretStore(context, "netease-account")
            assertFalse("The fixture requires an installation without a signed-in account", secret.configured())
            stopPreviousPlaybackSession()
            secret.save(JSONObject().put("uid", "1101").put("cookie", "MUSIC_U=fixture").toString())
            val cloud = repository.cloud
            repository.db.upsert(local)
            val a = cloud.prepareQueue(listOf(x, y, x), radioA)
            val b = cloud.prepareQueue(listOf(z, x.copy(title = "X from B")), radioB)
            val snapshotA = PlaybackSnapshot(listOf(local.id) + a.songs.map(Song::id), 3, 1250, Player.REPEAT_MODE_ONE, false)
            val snapshotB = replacement
            try {
                usingController { controller ->
                    withContext(Dispatchers.Main) {
                        controller.repeatMode = Player.REPEAT_MODE_ALL
                        controller.shuffleModeEnabled = true
                    }
                    setQueue(controller, a, snapshotA, localFirst = true)
                    awaitRadio(radioA)
                    awaitCheckpoint(snapshotA.copy(repeat = Player.REPEAT_MODE_OFF, shuffle = false))
                    withContext(Dispatchers.Main) { controller.repeatMode = snapshotA.repeat }
                    val savedA = awaitCheckpoint(snapshotA)
                    assertEquals(
                        x.title,
                        cloud
                            .recoverQueue(savedA.snapshot.queue, savedA.onlinePayload)!!
                            .songs
                            .first()
                            .title,
                    )

                    // A command with a revoked binding is rejected by the real MediaSession.
                    withContext(Dispatchers.Main) {
                        val invalid = b.origin.copy(token = "stale-fixture")
                        controller.setMediaItems(b.songs.map { it.onlineMediaItem(invalid) })
                    }
                    usingController { observer -> awaitControllerQueue(observer, snapshotA) }
                    assertEquals(radioA, cloud.radio.value)
                    assertEquals(snapshotA, repository.db.playbackSnapshot())

                    setCheckpointFailure(true)
                    setQueue(controller, b, snapshotB, localFirst = false)
                    awaitRadio(radioB)
                    assertEquals("X from B", cloud.catalog.value[x.song().id]?.title)
                    LibraryDatabase(context).use { assertEquals(snapshotA, it.playbackCheckpoint()?.snapshot) }
                }
                stopPreviousPlaybackSession()

                // Recreate the service while the failed B write is still blocked.
                usingController { controller ->
                    awaitRadio(radioA)
                    awaitControllerQueue(controller, snapshotA)
                    withContext(Dispatchers.Main) {
                        assertEquals(1250L, controller.currentPosition)
                        assertEquals(Player.REPEAT_MODE_ONE, controller.repeatMode)
                        assertFalse(controller.shuffleModeEnabled)
                    }
                    assertEquals(x.title, cloud.catalog.value[x.song().id]?.title)

                    setCheckpointFailure(false)
                    setQueue(controller, b, snapshotB, localFirst = false)
                    awaitRadio(radioB)
                    awaitCheckpoint(snapshotB)
                }
                stopPreviousPlaybackSession()

                usingController { controller ->
                    awaitControllerQueue(controller, snapshotB)
                    withContext(Dispatchers.Main) {
                        assertEquals(2400L, controller.currentPosition)
                        assertEquals(Player.REPEAT_MODE_OFF, controller.repeatMode)
                        assertFalse(controller.shuffleModeEnabled)
                    }
                    assertEquals(radioB, cloud.radio.value)
                    assertEquals("X from B", cloud.catalog.value[x.song().id]?.title)
                }
                stopPreviousPlaybackSession()
                clearDuringRestore()
            } finally {
                try {
                    setCheckpointFailure(false)
                    stopPreviousPlaybackSession()
                } finally {
                    cloud.disconnect()
                    repository.db.remove(local.id)
                }
            }
        }

    internal suspend fun seedOnlineRestart() {
        val secret = SecretStore(context, "netease-account")
        check(!secret.configured())
        stopPreviousPlaybackSession()
        secret.save(JSONObject().put("uid", "1101").put("cookie", "MUSIC_U=fixture").toString())
        val cloud = repository.cloud
        repository.db.upsert(local)
        try {
            val a = cloud.prepareQueue(listOf(x, y, x), radioA)
            val b = cloud.prepareQueue(listOf(z, x.copy(title = "X from B")), radioB)
            val first = PlaybackSnapshot(listOf(local.id) + a.songs.map(Song::id), 3, 1250, Player.REPEAT_MODE_OFF, false)
            usingController { controller ->
                setQueue(controller, a, first, localFirst = true)
                awaitCheckpoint(first)
                setQueue(controller, b, replacement, localFirst = false)
                awaitCheckpoint(replacement)
            }
        } catch (failure: Exception) {
            clearProcessFixture()
            throw failure
        }
    }

    internal suspend fun verifyOnlineRestart() {
        check(repository.db.playbackSnapshot() == replacement)
        try {
            usingController { controller ->
                awaitControllerQueue(controller, replacement)
                withContext(Dispatchers.Main) {
                    assertEquals(replacement.position, controller.currentPosition)
                    assertEquals(replacement.repeat, controller.repeatMode)
                }
                awaitRadio(radioB)
                assertEquals(
                    "X from B",
                    repository.cloud.catalog.value[x.song().id]
                        ?.title,
                )
            }
        } finally {
            clearProcessFixture()
        }
    }

    private suspend fun clearProcessFixture() {
        stopPreviousPlaybackSession()
        repository.cloud.disconnect()
        repository.db.remove(local.id)
    }

    private suspend fun usingController(block: suspend (MediaController) -> Unit) {
        val future =
            withContext(Dispatchers.Main) {
                MediaController.Builder(context, SessionToken(context, ComponentName(context, PlaybackService::class.java))).buildAsync()
            }
        try {
            block(withContext(Dispatchers.IO) { future.get(40, TimeUnit.SECONDS) })
        } finally {
            withContext(Dispatchers.Main) { MediaController.releaseFuture(future) }
        }
    }

    private suspend fun setQueue(
        controller: MediaController,
        online: OnlineQueue,
        snapshot: PlaybackSnapshot,
        localFirst: Boolean,
    ) = withContext(Dispatchers.Main) {
        val items = online.songs.map { it.onlineMediaItem(online.origin) }
        val combined = if (localFirst) listOf(local.mediaItem()) + items else items + local.mediaItem()
        controller.setMediaItems(combined, snapshot.index, snapshot.position)
    }

    private suspend fun awaitRadio(token: String) {
        withTimeout(20_000) { repository.cloud.playbackQueue.first { it?.radio == token } }
    }

    private suspend fun clearDuringRestore() =
        coroutineScope {
            val locked = CompletableDeferred<Unit>()
            val resumeDisk = CountDownLatch(1)
            val lockHolder =
                launch(Dispatchers.IO) {
                    synchronized(repository.db) {
                        locked.complete(Unit)
                        check(resumeDisk.await(60, TimeUnit.SECONDS))
                    }
                }
            try {
                locked.await()
                usingController { controller ->
                    withContext(Dispatchers.Main) {
                        assertEquals(0, controller.mediaItemCount)
                        controller.clearMediaItems()
                        controller.repeatMode = Player.REPEAT_MODE_ONE
                    }
                    // Another controller observes the mode command queued behind the clear.
                    usingController { observer ->
                        withTimeout(20_000) {
                            while (withContext(Dispatchers.Main) { observer.repeatMode } != Player.REPEAT_MODE_ONE) delay(10)
                        }
                    }
                    resumeDisk.countDown()
                    val saved = awaitCheckpoint(PlaybackSnapshot(repeat = Player.REPEAT_MODE_ONE))
                    assertTrue(saved.onlinePayload!!.isEmpty())
                    assertEquals(null, repository.cloud.radio.value)
                }
            } finally {
                resumeDisk.countDown()
                lockHolder.join()
            }
        }

    private suspend fun awaitControllerQueue(
        controller: MediaController,
        snapshot: PlaybackSnapshot,
    ) = withTimeout(20_000) {
        while (true) {
            val applied =
                withContext(Dispatchers.Main) {
                    controller.currentMediaItemIndex == snapshot.index &&
                        (0 until controller.mediaItemCount).map { controller.getMediaItemAt(it).mediaId } == snapshot.queue
                }
            if (applied) return@withTimeout
            delay(10)
        }
    }

    private suspend fun awaitCheckpoint(snapshot: PlaybackSnapshot) =
        withTimeout(20_000) {
            var row = repository.db.playbackCheckpoint()
            while (row?.snapshot != snapshot || row.onlinePayload == null) {
                delay(10)
                row = repository.db.playbackCheckpoint()
            }
            row
        }

    private fun setCheckpointFailure(enabled: Boolean) {
        val sql =
            if (enabled) {
                "CREATE TRIGGER qa_service_checkpoint_failure BEFORE INSERT ON playback_checkpoint BEGIN SELECT RAISE(ABORT, 'fixture'); END"
            } else {
                "DROP TRIGGER IF EXISTS qa_service_checkpoint_failure"
            }
        repository.db.transaction { repository.db.writableDatabase.execSQL(sql) }
    }
}
