package com.longzhousz.ami.data

import android.content.ContextWrapper
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.database.DatabaseErrorHandler
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import android.provider.DocumentsContract
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.longzhousz.ami.AmiApplication
import com.longzhousz.ami.AmiViewModel
import com.longzhousz.ami.BridgeFixtureDocumentsProvider
import com.longzhousz.ami.R
import com.longzhousz.ami.core.harness.HarnessCaller
import com.longzhousz.ami.core.harness.HarnessScope
import com.longzhousz.ami.core.harness.PlaylistSession
import com.longzhousz.ami.core.harness.PlaylistSummary
import com.longzhousz.ami.ui.AmiApp
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

@RunWith(AndroidJUnit4::class)
class AgentBridgePendingConfirmationTest {
    // Queue recomposition on the Compose test clock when SAF publishes from an IO thread.
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>(effectContext = StandardTestDispatcher())

    @Test fun openAgentDialogShowsNewRequestsAndResumesForegroundDiscovery() =
        withBridge(timeoutMillis = 30_000) { fixture ->
            val owner = ViewModelStore()
            val app = fixture.repository.context.applicationContext as AmiApplication
            val model =
                withContext(Dispatchers.Main) {
                    AmiViewModel(
                        app,
                        { repo, catalog -> TranslationClient(repo, catalog) },
                        repository = fixture.repository,
                    ).also { owner.put("bridge-dialog", it) }
                }
            try {
                compose.setContent { AmiApp(model, {}, {}, {}, {}, {}, initialPage = 2) }
                compose.onNodeWithText("AMI 助手").performScrollTo().performClick()
                val agentSettings = app.getString(R.string.settings_agent)
                compose.onNodeWithText(agentSettings).performScrollTo().performClick()
                compose.onNodeWithText(app.getString(R.string.settings_agent_summary)).assertIsDisplayed()
                val pendingLabel = "待确认 · 清除聆听统计"
                val confirmations = model.bridge.pendingConfirmations
                // The foreground scan delays on the Compose clock. SAF writes still run on real IO.
                val scanWindowMillis = 3_200L

                fixture.request("foreground", action = "stats.clear")
                // Advance polling only until discovery. Let the open dialog render the published state normally.
                compose.waitUntil(7_000) {
                    if (confirmations.value.isEmpty()) compose.mainClock.advanceTimeBy(scanWindowMillis)
                    compose.onAllNodesWithText(pendingLabel).fetchSemanticsNodes().isNotEmpty()
                }
                compose
                    .onNodeWithContentDescription("拒绝清除聆听统计")
                    .performScrollTo()
                    .assertIsDisplayed()
                    .performClick()
                compose.waitUntil(5_000) { compose.onAllNodesWithText(pendingLabel).fetchSemanticsNodes().isEmpty() }
                assertEquals(AgentProtocol.STATUS_CANCELLED, fixture.status("foreground"))

                compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
                fixture.request("after-resume", action = "stats.clear")
                compose.mainClock.advanceTimeBy(scanWindowMillis)
                assertTrue(File(fixture.folder, "after-resume.request.json").isFile)
                assertFalse(File(fixture.folder, "after-resume.pending.json").exists())
                compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
                compose.waitUntil(7_000) { compose.onAllNodesWithText(pendingLabel).fetchSemanticsNodes().isNotEmpty() }
                compose
                    .onNodeWithContentDescription("确认清除聆听统计")
                    .performScrollTo()
                    .assertIsDisplayed()
                    .performClick()
                compose.waitUntil(5_000) { compose.onAllNodesWithText(pendingLabel).fetchSemanticsNodes().isEmpty() }
                assertEquals(AgentProtocol.STATUS_SUCCESS, fixture.status("after-resume"))
            } finally {
                withContext(Dispatchers.Main) { owner.clear() }
            }
        }

    @Test fun subscribersSeeDiscoveryAndClaimAndASecondRequestCanStillBeDiscovered() =
        withBridge { fixture ->
            val bridge = fixture.bridge
            val entered = CompletableDeferred<Unit>()
            val finish = CompletableDeferred<Unit>()
            val executed = AtomicInteger()
            val execute: suspend (String, JSONObject) -> AgentBridge.ActionResult = { _, _ ->
                executed.incrementAndGet()
                entered.complete(Unit)
                finish.await()
                AgentBridge.ActionResult()
            }
            val snapshots = Channel<List<AgentBridge.PendingConfirmation>>(Channel.UNLIMITED)
            val observer = launch(start = CoroutineStart.UNDISPATCHED) { bridge.pendingConfirmations.collect { snapshots.send(it) } }
            try {
                assertTrue(snapshots.receive().isEmpty())
                fixture.request("first", action = "stats.clear")
                bridge.process(execute)
                assertEquals(listOf(AgentBridge.PendingConfirmation("first", "stats.clear", null)), snapshots.receive())

                val approval = async { bridge.confirm("first", true, execute) }
                try {
                    entered.await()
                    assertTrue(snapshots.receive().isEmpty())
                    bridge.confirm("first", true, execute)
                    assertEquals(1, executed.get())
                } finally {
                    finish.complete(Unit)
                    approval.await()
                }
                assertEquals(AgentProtocol.STATUS_SUCCESS, fixture.status("first"))
                assertTrue(snapshots.tryReceive().isFailure)

                fixture.request("second")
                bridge.process(execute)
                assertEquals(listOf(AgentBridge.PendingConfirmation("second", "playlist.delete", fixtureTarget.label)), snapshots.receive())
                assertEquals(AgentProtocol.STATUS_SUCCESS, bridge.cancelRequest("second").status)
                bridge.confirm("second", true, execute)
                assertTrue(snapshots.receive().isEmpty())
                assertEquals(AgentProtocol.STATUS_CANCELLED, fixture.status("second"))
                assertEquals(AgentProtocol.STATUS_CONFLICT, bridge.cancelRequest("second").status)
                assertEquals(1, executed.get())
            } finally {
                observer.cancel()
            }
        }

    @Test fun expirationRejectionAndLostAuthorizationDoNotExecuteAndLeaveAnEmptySnapshot() =
        withBridge { fixture ->
            val bridge = fixture.bridge
            val execute: suspend (String, JSONObject) -> AgentBridge.ActionResult = { _, _ ->
                throw AssertionError("A settled or unauthorized request reached execution")
            }
            fixture.request("expire-on-scan")
            fixture.request("expire-on-confirm")
            bridge.process(execute)
            assertEquals(2, bridge.pendingConfirmations.value.size)
            fixture.clock.addAndGet(15 * 60_000L + 1)

            bridge.confirm("expire-on-confirm", true, execute)
            assertEquals(AgentProtocol.STATUS_TIMEOUT, fixture.status("expire-on-confirm"))
            assertEquals(listOf("expire-on-scan"), bridge.pendingConfirmations.value.map { it.requestId })
            bridge.process(execute)
            assertEquals(AgentProtocol.STATUS_TIMEOUT, fixture.status("expire-on-scan"))
            assertTrue(bridge.pendingConfirmations.value.isEmpty())

            fixture.request("reject")
            fixture.request("authorization", action = "stats.clear")
            bridge.process(execute)
            bridge.confirm("reject", false, execute)
            assertEquals(AgentProtocol.STATUS_CANCELLED, fixture.status("reject"))
            bridge.newToken()
            bridge.confirm("authorization", true, execute)
            assertEquals(AgentProtocol.STATUS_BLOCKED, fixture.status("authorization"))
            assertTrue(bridge.pendingConfirmations.value.isEmpty())
        }

    @Test fun changedDeletionIdentityCannotReuseAnIdenticalConfirmationLabel() =
        withBridge { fixture ->
            val bridge = fixture.bridge
            val neverExecute: suspend (String, JSONObject) -> AgentBridge.ActionResult = { _, _ -> error("Changed target") }
            fixture.request("changed-target")
            bridge.process(neverExecute)
            val replacement = fixtureTarget.copy(summary = fixtureTarget.summary.copy(id = "replacement"))
            assertEquals(
                replacement.label,
                bridge.pendingConfirmations.value
                    .single()
                    .label,
            )
            bridge.playlistDeletionTarget = { replacement }
            bridge.confirm("changed-target", true, neverExecute)
            assertEquals(AgentProtocol.STATUS_BLOCKED, fixture.status("changed-target"))
        }

    @Test fun cancelRequiresExplicitPermissionAtTheFileBoundary() =
        withBridge { fixture ->
            val bridge = fixture.bridge
            val neverExecute: suspend (String, JSONObject) -> AgentBridge.ActionResult = { _, _ -> error("Unexpected execution") }
            fixture.request("waiting")
            bridge.process(neverExecute)
            val target = JSONObject().put("target_request_id", "waiting")
            fixture.request("denied", "agent.cancel", target)
            bridge.process(neverExecute)
            assertEquals(AgentProtocol.STATUS_BLOCKED, fixture.status("denied"))
            assertEquals(
                "waiting",
                bridge.pendingConfirmations.value
                    .single()
                    .requestId,
            )

            fixture.repository.prefs
                .edit()
                .putBoolean("agentCancel", true)
                .apply()
            fixture.grant.set(false)
            fixture.request("revoked-grant", "agent.cancel", target)
            bridge.process(neverExecute)
            assertEquals(AgentProtocol.STATUS_BLOCKED, fixture.status("revoked-grant"))
            assertEquals(
                "waiting",
                bridge.pendingConfirmations.value
                    .single()
                    .requestId,
            )

            fixture.grant.set(true)
            fixture.request("granted", "agent.cancel", target)
            bridge.process(neverExecute)
            assertEquals(AgentProtocol.STATUS_SUCCESS, fixture.status("granted"))
            assertEquals(AgentProtocol.STATUS_CANCELLED, fixture.status("waiting"))
        }

    private val fixtureTarget =
        PlaylistSession.DeletionTarget(HarnessScope(HarnessCaller.Bridge, "session", 0), "local", "fixture", PlaylistSummary("playlist", "合成歌单", 0))

    private fun withBridge(
        timeoutMillis: Long = 10_000,
        block: suspend CoroutineScope.(Fixture) -> Unit,
    ) = runBlocking(Dispatchers.IO) {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "fixture-pending-${System.nanoTime()}"
        val folder = File(BridgeFixtureDocumentsProvider.directory(app), name).apply { check(mkdirs()) }
        val privateDir = File(app.cacheDir, "$name-private").apply { check(mkdirs()) }
        val grant = AtomicBoolean(true)
        val context =
            object : ContextWrapper(app) {
                override fun getNoBackupFilesDir() = privateDir

                override fun getCacheDir() = privateDir

                override fun getFilesDir() = privateDir

                override fun getDatabasePath(name: String) = File(privateDir, name)

                override fun openOrCreateDatabase(
                    name: String,
                    mode: Int,
                    factory: SQLiteDatabase.CursorFactory?,
                    errorHandler: DatabaseErrorHandler?,
                ) = app.openOrCreateDatabase(getDatabasePath(name).path, mode, factory, errorHandler)

                override fun getSharedPreferences(
                    name: String,
                    mode: Int,
                ): SharedPreferences = app.getSharedPreferences(folder.name, mode)

                override fun checkUriPermission(
                    uri: Uri,
                    pid: Int,
                    uid: Int,
                    modeFlags: Int,
                ): Int =
                    when {
                        uri.authority != BridgeFixtureDocumentsProvider.AUTHORITY -> super.checkUriPermission(uri, pid, uid, modeFlags)
                        grant.get() -> PackageManager.PERMISSION_GRANTED
                        else -> PackageManager.PERMISSION_DENIED
                    }
            }
        val repository = LibraryRepository(context)
        try {
            val tree = DocumentsContract.buildTreeDocumentUri(BridgeFixtureDocumentsProvider.AUTHORITY, name)
            repository.prefs
                .edit()
                .putString("bridgeFolder", tree.toString())
                .putBoolean("bridgeEnabled", true)
                .putBoolean("agentLibrary", true)
                .putBoolean("agentPlaylists", true)
                .putBoolean("agentStats", true)
                .apply()
            val clock = AtomicLong(System.currentTimeMillis())
            val bridge = AgentBridge(repository, clock::get)
            bridge.playlistDeletionTarget = { fixtureTarget }
            withTimeout(timeoutMillis) { block(Fixture(folder, repository, bridge, clock, grant, bridge.newToken())) }
        } finally {
            repository.scope.cancel()
            repository.db.close()
            app.deleteSharedPreferences(folder.name)
            privateDir.deleteRecursively()
            folder.deleteRecursively()
        }
    }

    private class Fixture(
        val folder: File,
        val repository: LibraryRepository,
        val bridge: AgentBridge,
        val clock: AtomicLong,
        val grant: AtomicBoolean,
        private val token: String,
    ) {
        fun request(
            id: String,
            action: String = "playlist.delete",
            payload: JSONObject = if (action == "playlist.delete") JSONObject().put("source", "local").put("ref", "fixture") else JSONObject(),
        ) {
            File(folder, "$id.request.json").writeText(
                JSONObject()
                    .put("request_id", id)
                    .put("token", token)
                    .put("action", action)
                    .put("payload", payload)
                    .toString(),
            )
        }

        suspend fun status(id: String): String {
            val request = File(folder, "$id.request.json")
            val pending = File(folder, "$id.pending.json")
            val result = File(folder, "$id.result.json")
            while (request.exists() || pending.exists() || result.length() == 0L) delay(20)
            assertFalse(request.exists())
            return JSONObject(result.readText()).getString("status")
        }
    }
}
