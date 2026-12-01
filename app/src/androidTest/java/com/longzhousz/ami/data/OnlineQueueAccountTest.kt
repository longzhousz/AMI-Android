package com.longzhousz.ami.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.longzhousz.ami.core.CloudTrack
import com.longzhousz.ami.core.PlaybackSnapshot
import com.longzhousz.ami.core.Song
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Saves a mixed queue under one account key and restores it as another account. */
@RunWith(AndroidJUnit4::class)
class OnlineQueueAccountTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    private fun track(
        id: String,
        title: String,
    ) = CloudTrack(id, id, title, "Artist", "Album", 180_000, null, true)

    @Test fun anotherAccountsQueueKeepsLocalTracksAndDropsItsOnlineTracks() =
        runBlocking(Dispatchers.IO) {
            val queueFile = File(context.cacheDir, "qa-online-queue-${System.nanoTime()}.json")
            try {
                val accountA =
                    CloudMusic(
                        context,
                        true,
                        NeteaseTransport(),
                        queuePath = queueFile,
                        accountKeyOverride = { "account-a" },
                    )
                queueFile.writeBytes(accountA.prepareQueue(listOf(track("101", "A one"), track("102", "A two"))).encode())
                assertTrue(queueFile.isFile)

                val localOne = Song("qa-local-one", "file:///unused-1", folder = "qa", title = "Local one")
                val localTwo = Song("qa-local-two", "file:///unused-2", folder = "qa", title = "Local two")
                val snapshot =
                    PlaybackSnapshot(
                        listOf(localOne.id, "netease:101", localTwo.id, "netease:102"),
                        index = 2,
                        position = 1500,
                    )

                val accountB =
                    CloudMusic(
                        context,
                        true,
                        NeteaseTransport(),
                        queuePath = queueFile,
                        accountKeyOverride = { "account-b" },
                    )
                assertNull("Account A's online tracks must be rejected", accountB.recoverQueue(snapshot.queue, null))
                assertFalse("Account A's queue metadata must be discarded", queueFile.exists())

                val (songs, location) = snapshot.restore(listOf(localOne, localTwo))
                assertEquals(listOf(localOne.id, localTwo.id), songs.map { it.id })
                assertEquals("The selected local track keeps its saved position", 1 to 1500L, location)

                val selectedOnline = snapshot.copy(index = 1, position = 2000)
                assertEquals("A local track after the missing online item continues from its start", 1 to 0L, selectedOnline.restore(listOf(localOne, localTwo)).second)
            } finally {
                queueFile.delete()
            }
        }

    @Test fun aCachedQueueIsDroppedWhenTheAccountChangesInProcess() =
        runBlocking(Dispatchers.IO) {
            val queueFile = File(context.cacheDir, "qa-online-queue-${System.nanoTime()}.json")
            var account = "account-a"
            try {
                val cloud =
                    CloudMusic(
                        context,
                        true,
                        NeteaseTransport(),
                        queuePath = queueFile,
                        accountKeyOverride = { account },
                    )
                val adopted = cloud.adoptFixtureQueue(listOf(track("101", "A one")))
                val ids = listOf("netease:101")
                val payload = adopted.encode()
                assertEquals(ids.toSet(), cloud.catalog.value.keys)
                account = "account-b"
                assertNull(cloud.recoverQueue(ids, payload))
                assertFalse(adopted.owner.active)
                assertNull(cloud.adoptQueue(adopted.origin, adopted.tracks))
                assertTrue(cloud.catalog.value.isEmpty())
            } finally {
                queueFile.delete()
            }
        }

    @Test fun aLegacyFmQueueForTheSameAccountStillRestores() =
        runBlocking(Dispatchers.IO) {
            val queueFile = File(context.cacheDir, "qa-online-queue-${System.nanoTime()}.json")
            val token = "12345678-1234-1234-1234-123456789abc"
            try {
                val writer =
                    CloudMusic(
                        context,
                        true,
                        NeteaseTransport(),
                        queuePath = queueFile,
                        accountKeyOverride = { "account-a" },
                    )
                val prepared = writer.prepareQueue(listOf(track("101", "A one")), token)
                val legacy = JSONObject(prepared.encode().decodeToString()).apply { remove("account") }
                queueFile.writeText(legacy.toString())

                val restarted =
                    CloudMusic(
                        context,
                        true,
                        NeteaseTransport(),
                        queuePath = queueFile,
                        accountKeyOverride = { "account-a" },
                    )
                val recovered = checkNotNull(restarted.recoverQueue(listOf("netease:101"), null))
                assertEquals(listOf("netease:101"), recovered.songs.map { it.id })
                assertEquals("A legacy FM queue proves its owner through radioAccount", token, recovered.radio)
                assertTrue(queueFile.exists())
            } finally {
                queueFile.delete()
            }
        }

    @Test fun signingOutClearsTheQueueFileCatalogAndRadio() =
        runBlocking(Dispatchers.IO) {
            val queueFile = File(context.cacheDir, "qa-online-queue-${System.nanoTime()}.json")
            val token = "12345678-1234-1234-1234-123456789abc"
            val cloud =
                CloudMusic(
                    context,
                    false,
                    NeteaseTransport(),
                    queuePath = queueFile,
                    accountKeyOverride = { "account-a" },
                )
            try {
                val adopted = cloud.adoptFixtureQueue(listOf(track("101", "A one")), token)
                queueFile.writeBytes(adopted.encode())
                assertTrue(queueFile.isFile)
                assertTrue(cloud.catalog.value.isNotEmpty())
                assertEquals(token, cloud.radio.value)

                cloud.disconnect()

                assertFalse("Signing out must delete the queue metadata", queueFile.exists())
                assertFalse(adopted.owner.active)
                assertTrue(cloud.catalog.value.isEmpty())
                assertNull(cloud.radio.value)
            } finally {
                queueFile.delete()
            }
        }

    @Test fun theSameAccountRestoresTheCommittedQueueAndRetiresLegacyMetadata() =
        runBlocking(Dispatchers.IO) {
            val queueFile = File(context.cacheDir, "qa-online-queue-${System.nanoTime()}.json")
            try {
                val writer =
                    CloudMusic(
                        context,
                        true,
                        NeteaseTransport(),
                        queuePath = queueFile,
                        accountKeyOverride = { "account-a" },
                    )
                val ids = listOf("netease:101", "netease:102")
                val committed = writer.prepareQueue(listOf(track("101", "Committed one"), track("102", "Committed two"))).encode()
                queueFile.writeBytes(writer.prepareQueue(listOf(track("101", "Legacy one"), track("102", "Legacy two"))).encode())

                val restarted =
                    CloudMusic(
                        context,
                        true,
                        NeteaseTransport(),
                        queuePath = queueFile,
                        accountKeyOverride = { "account-a" },
                    )
                val legacy = checkNotNull(restarted.recoverQueue(ids, null))
                assertEquals(listOf("Legacy one", "Legacy two"), legacy.songs.map { it.title })
                assertTrue("A legacy read may be retried before the new checkpoint commits", queueFile.exists())
                val recovered = checkNotNull(restarted.recoverQueue(ids, committed))
                assertEquals(ids, recovered.songs.map { it.id })
                assertEquals(listOf("Committed one", "Committed two"), recovered.songs.map { it.title })
                assertFalse("A readable committed payload retires the legacy file", queueFile.exists())
            } finally {
                queueFile.delete()
            }
        }
}
