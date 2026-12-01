package com.longzhousz.ami.data

import android.content.Context
import android.content.ContextWrapper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.longzhousz.ami.core.CloudTrack
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URI
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.io.path.createTempDirectory

@RunWith(AndroidJUnit4::class)
class QueueRecoveryAccountTransitionTest {
    private val track = CloudTrack("101", "101", "Fixture", "Artist", "Album", 180_000, null, true)

    @Test fun failedLoginLeavesThePreviouslyAuthorizedQueueRecoverable() =
        runBlocking(Dispatchers.IO) {
            val entered = CompletableDeferred<Unit>()
            val release = CountDownLatch(1)
            val web =
                NeteaseTransport(webForm = { it }, open = { address ->
                    LoginConnection(address, response = {
                        entered.complete(Unit)
                        check(release.await(20, TimeUnit.SECONDS))
                        503
                    })
                })

            withFixture(web) { cloud ->
                val prepared = cloud.prepareQueue(listOf(track))
                val adopted = cloud.adoptQueue(prepared.origin, prepared.tracks)
                val login = async { runCatching { cloud.login("MUSIC_U=fixture") }.exceptionOrNull() }
                try {
                    withTimeout(20_000) { entered.await() }
                    assertFalse(cloud.canSubmitQueue(prepared.origin))
                    assertTrue(cloud.isQueueOriginCurrent(prepared.origin))
                    assertSame(adopted, cloud.adoptQueue(prepared.origin, prepared.tracks))

                    val recovery =
                        async(start = CoroutineStart.UNDISPATCHED) {
                            cloud.recoverQueue(prepared.songs.map { it.id }, prepared.encode())
                        }
                    assertFalse(recovery.isCompleted)
                    release.countDown()

                    assertEquals(503, (login.await() as? NeteaseRequestRejected)?.code)
                    assertEquals(listOf(track), recovery.await()?.tracks)
                    assertTrue(cloud.canSubmitQueue(prepared.origin))
                } finally {
                    release.countDown()
                }
            }
        }

    @Test fun cancellationAfterLoginCommitStillClearsThePreviousQueue() =
        runBlocking(Dispatchers.IO) {
            val cleanupEntered = CompletableDeferred<Unit>()
            val releaseCleanup = CompletableDeferred<Unit>()
            val cleanupFinished = CompletableDeferred<Unit>()
            val web =
                NeteaseTransport(webForm = { it }, open = { address ->
                    LoginConnection(address, response = { 200 }, body = """{"code":200,"profile":{"userId":1102,"nickname":"Fixture"}}""")
                })

            withFixture(web) { cloud ->
                val prepared = cloud.prepareQueue(listOf(track))
                cloud.adoptQueue(prepared.origin, prepared.tracks)
                cloud.clearPlaybackOnlineQueue = {
                    cleanupEntered.complete(Unit)
                    releaseCleanup.await()
                    cleanupFinished.complete(Unit)
                }
                val login = launch { cloud.login("MUSIC_U=fixture") }
                try {
                    withTimeout(20_000) { cleanupEntered.await() }
                    login.cancel()
                    assertFalse(prepared.owner.active)
                    assertFalse(cloud.isQueueOriginCurrent(prepared.origin))
                    assertNull(cloud.activeQueue)
                    releaseCleanup.complete(Unit)
                    withTimeout(20_000) { login.join() }
                    assertTrue(login.isCancelled)
                    assertTrue(cleanupFinished.isCompleted)
                    assertTrue(cloud.configured.value)
                } finally {
                    releaseCleanup.complete(Unit)
                }
            }
        }

    @Test fun successfulReloginRejectsACheckpointAlreadyReadForTheSameAccount() =
        runBlocking {
            val web =
                NeteaseTransport(webForm = { it }, open = { address ->
                    LoginConnection(address, response = { 200 }, body = """{"code":200,"profile":{"userId":1101,"nickname":"Fixture"}}""")
                })

            withFixture(web) { cloud ->
                val queue = cloud.prepareQueue(listOf(track))
                val revision = cloud.queueRecoveryRevision()
                val ids = queue.songs.map { it.id }
                val payload = queue.encode()
                assertEquals(listOf(track), cloud.recoverQueue(ids, payload, revision)?.tracks)

                cloud.login("MUSIC_U=fixture")
                assertNull(cloud.recoverQueue(ids, payload, revision))
                assertFalse(cloud.isQueueOriginCurrent(queue.origin))
            }
        }

    private suspend fun withFixture(
        web: NeteaseTransport,
        run: suspend (CloudMusic) -> Unit,
    ) {
        val root = createTempDirectory("ami-queue-account-").toFile()
        val context =
            object : ContextWrapper(InstrumentationRegistry.getInstrumentation().targetContext) {
                override fun getNoBackupFilesDir(): File = root
            }
        try {
            run(CloudMusic(context, direct = true, web, accountKeyOverride = { "fixture-account" }))
        } finally {
            root.deleteRecursively()
        }
    }

    private class LoginConnection(
        address: String,
        private val response: () -> Int,
        private val body: String = "",
    ) : HttpURLConnection(URI(address).toURL()) {
        override fun connect() = Unit

        override fun disconnect() = Unit

        override fun usingProxy() = false

        override fun getOutputStream() = ByteArrayOutputStream()

        override fun getResponseCode() = response()

        override fun getInputStream() = body.byteInputStream()
    }
}
