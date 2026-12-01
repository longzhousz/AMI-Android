package com.longzhousz.ami.data

import android.content.ContextWrapper
import android.content.SharedPreferences
import android.os.Looper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

@RunWith(AndroidJUnit4::class)
class AgentBridgeCancellationTest {
    @Test fun cancelInterruptsTheExecutionBodyAndReportsCancelled() =
        withBridge { _, bridge ->
            val entered = CompletableDeferred<Unit>()
            val finished = CompletableDeferred<Unit>()
            val execution =
                async {
                    bridge.executeSafely("stats.report", JSONObject(), "req-1") { _, _ ->
                        entered.complete(Unit)
                        delay(60_000)
                        finished.complete(Unit)
                        AgentBridge.ActionResult()
                    }
                }
            entered.await()
            assertEquals(AgentProtocol.STATUS_SUCCESS, bridge.cancelRequest("req-1").status)
            assertEquals(AgentProtocol.STATUS_CANCELLED, execution.await().status)
            assertTrue("The cancelled execution must stop", !finished.isCompleted)
        }

    @Test fun revokingEitherPermissionDuringPreflightBlocksOnlinePlay() =
        withBridge { prefs, bridge ->
            val payload = JSONObject()
            for (permission in listOf("agentOnline", "agentPlayback")) {
                prefs
                    .edit()
                    .putBoolean("agentOnline", true)
                    .putBoolean("agentPlayback", true)
                    .apply()
                assertTrue(bridge.hasPermissions("online.play", payload))
                val entered = CompletableDeferred<Unit>()
                val prepared = CompletableDeferred<Unit>()
                val execution =
                    async {
                        bridge.executeSafely("online.play", payload, "play-$permission") { _, request ->
                            entered.complete(Unit)
                            prepared.await()
                            bridge.commitPlayback("online.play", request) { error("Revoked permission reached native playback") }
                        }
                    }
                entered.await()
                withContext(Dispatchers.Main.immediate) { prefs.edit().putBoolean(permission, false).apply() }
                prepared.complete(Unit)
                assertEquals(AgentProtocol.STATUS_BLOCKED, execution.await().status)
            }
        }

    @Test fun onlinePlayCanBeCancelledDuringPreflight() =
        withBridge { prefs, bridge ->
            prefs.edit().putBoolean("agentOnline", true).apply()
            val entered = CompletableDeferred<Unit>()
            val prepared = CompletableDeferred<Unit>()
            val execution =
                async {
                    bridge.executeSafely("online.play", JSONObject(), "play-preflight") { _, payload ->
                        entered.complete(Unit)
                        prepared.await()
                        bridge.commitPlayback("online.play", payload) { error("Cancelled preflight reached native playback") }
                    }
                }
            entered.await()
            assertEquals(AgentProtocol.STATUS_SUCCESS, bridge.cancelRequest("play-preflight").status)
            prepared.complete(Unit)
            assertEquals(AgentProtocol.STATUS_CANCELLED, execution.await().status)
        }

    @Test fun onlinePlayPreservesAcceptanceBeforeExecutionReturns() =
        withBridge { prefs, bridge ->
            prefs.edit().putBoolean("agentOnline", true).apply()
            val submitted = CompletableDeferred<Unit>()
            val finish = CompletableDeferred<Unit>()
            val execution =
                async {
                    bridge.executeSafely("online.play", JSONObject(), "play-submitted") { _, payload ->
                        val receipt =
                            bridge.commitPlayback("online.play", payload) {
                                assertEquals(Looper.getMainLooper(), Looper.myLooper())
                                AgentBridge.ActionResult()
                            }
                        submitted.complete(Unit)
                        finish.await()
                        receipt
                    }
                }
            submitted.await()
            assertEquals(AgentProtocol.STATUS_CONFLICT, bridge.cancelRequest("play-submitted").status)
            finish.complete(Unit)
            assertEquals(AgentProtocol.STATUS_SUCCESS, execution.await().status)
        }

    @Test fun immediatePlaybackRechecksPermissionAndIncomingGrantAtMainThreadCommit() =
        withBridge { prefs, bridge ->
            val submissions = AtomicInteger()
            for (action in AgentProtocol.immediatePlaybackActions) {
                for (revokedPermission in listOf(true, false)) {
                    prefs.edit().putBoolean("agentPlayback", true).apply()
                    val authorized = AtomicBoolean(true)
                    val entered = CompletableDeferred<Unit>()
                    val release = CompletableDeferred<Unit>()
                    val execution =
                        async {
                            bridge.executeSafely(action, JSONObject(), "fixture-${action.substringAfter('.')}", authorized::get) { name, payload ->
                                entered.complete(Unit)
                                release.await()
                                bridge.commitPlayback(name, payload) {
                                    submissions.incrementAndGet()
                                    AgentBridge.ActionResult()
                                }
                            }
                        }
                    entered.await()
                    withContext(Dispatchers.Main.immediate) {
                        if (revokedPermission) prefs.edit().putBoolean("agentPlayback", false).apply() else authorized.set(false)
                    }
                    release.complete(Unit)
                    assertEquals(AgentProtocol.STATUS_BLOCKED, execution.await().status)
                }
            }
            assertEquals(0, submissions.get())
        }

    private fun withBridge(block: suspend CoroutineScope.(SharedPreferences, AgentBridge) -> Unit) {
        runBlocking(Dispatchers.IO) {
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            val fixtureName = "qa-agent-cancel-${System.nanoTime()}"
            val isolated =
                object : ContextWrapper(context) {
                    override fun getDatabasePath(name: String) = File(super.getDatabasePath(name).parentFile, "$fixtureName.sqlite3")

                    override fun getSharedPreferences(
                        name: String,
                        mode: Int,
                    ): SharedPreferences = super.getSharedPreferences(fixtureName, mode)
                }
            val repository = LibraryRepository(isolated)
            try {
                withTimeout(5_000) { block(repository.prefs, AgentBridge(repository)) }
            } finally {
                repository.scope.cancel()
                repository.db.close()
                isolated.deleteDatabase("$fixtureName.sqlite3")
                isolated.deleteSharedPreferences(fixtureName)
            }
        }
    }
}
