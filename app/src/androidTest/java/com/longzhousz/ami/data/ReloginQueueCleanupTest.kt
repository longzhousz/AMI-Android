package com.longzhousz.ami.data

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.longzhousz.ami.core.CloudTrack
import com.longzhousz.ami.core.PlaybackSnapshot
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class ReloginQueueCleanupTest {
    @Test fun signingIntoAnotherAccountDropsThePreviousQueueMetadata() =
        runBlocking(Dispatchers.IO) {
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            val fixture = "qa-relogin-queue-${System.nanoTime()}"
            val queueFile = File(context.cacheDir, "$fixture.json")
            val database = LibraryDatabase(context, "$fixture.db")
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            val playback = PlaybackStore(database, context.getSharedPreferences(fixture, Context.MODE_PRIVATE), scope)
            var account = "account-a"
            val cloud =
                CloudMusic(
                    context,
                    true,
                    NeteaseTransport(),
                    queuePath = queueFile,
                    accountKeyOverride = { account },
                ).apply { clearPlaybackOnlineQueue = playback::clearOnlineQueue }
            try {
                val track = CloudTrack("101", "101", "A song", "Artist", "Album", 180_000, null, true)
                val token = "12345678-1234-1234-1234-123456789abc"
                val adopted = cloud.adoptFixtureQueue(listOf(track), token)
                val checkpoint = PlaybackSnapshot(listOf("fixture-local", "netease:101"))
                val payload = adopted.encode()
                queueFile.writeBytes(payload)
                database.savePlayback(checkpoint, queueChanged = true, onlinePayload = payload)
                assertTrue(queueFile.isFile)
                assertTrue(cloud.catalog.value.isNotEmpty())
                assertEquals(token, cloud.radio.value)

                account = "account-b"
                cloud.clearQueueForRelogin()

                assertFalse("The previous account's queue file must not survive relogin", queueFile.exists())
                assertFalse(adopted.owner.active)
                assertTrue(cloud.catalog.value.isEmpty())
                assertNull(cloud.radio.value)
                val stored = checkNotNull(database.playbackCheckpoint())
                assertEquals(checkpoint, stored.snapshot)
                assertArrayEquals(byteArrayOf(), stored.onlinePayload)
                assertNull(cloud.recoverQueue(stored.snapshot.queue, stored.onlinePayload))
            } finally {
                scope.cancel()
                database.close()
                context.deleteDatabase("$fixture.db")
                context.deleteSharedPreferences(fixture)
                queueFile.delete()
            }
        }
}
