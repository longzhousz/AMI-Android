package com.longzhousz.ami

import android.os.Bundle
import android.os.SystemClock
import android.util.AtomicFile
import androidx.lifecycle.ViewModelStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.longzhousz.ami.core.experience.ExperiencePage
import com.longzhousz.ami.core.harness.HarnessEffect
import com.longzhousz.ami.core.harness.HarnessKey
import com.longzhousz.ami.core.harness.HarnessModelBinding
import com.longzhousz.ami.core.harness.HarnessModelTool
import com.longzhousz.ami.core.harness.HarnessOperation
import com.longzhousz.ami.core.harness.HarnessProvider
import com.longzhousz.ami.core.harness.HarnessResult
import com.longzhousz.ami.data.ExperienceChatCall
import com.longzhousz.ami.data.ExperienceChatClient
import com.longzhousz.ami.data.ExperienceChatReply
import com.longzhousz.ami.data.ExperienceStore
import com.longzhousz.ami.data.NeteaseCreateTicket
import com.longzhousz.ami.data.NeteasePlaylistCreateJournal
import com.longzhousz.ami.data.TranslationClient
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileOutputStream

@RunWith(AndroidJUnit4::class)
class OperationRoutingBenchmarkTest {
    @Test
    fun oneSendReportsTwoNativeReceipts() =
        withModel { model, operations, client ->
            val cold = measureTurn(model.experienceChat, operations, client)
            repeat(WARM_UP) { measureTurn(model.experienceChat, operations, client) }
            val warm = List(WARM_SAMPLES) { measureTurn(model.experienceChat, operations, client) }

            report(
                JSONObject()
                    .put("case", "assistant_send")
                    .put("send", timing(cold.send, warm.map(TurnSample::send)))
                    .put("first_receipt", timing(cold.firstReceipt, warm.map(TurnSample::firstReceipt)))
                    .put("send_catalogs", cold.sendCatalogs)
                    .put("first_route_catalogs", cold.first.catalogs)
                    .put("second_route_catalogs", cold.second.catalogs)
                    .put("first_route_access_checks", cold.first.checks)
                    .put("second_route_access_checks", cold.second.checks)
                    .put("handler_calls_per_turn", cold.first.calls + cold.second.calls),
            )
        }

    @Test
    fun nativeRouteTimingWithAnAlreadyCapturedContext() =
        withModel { model, operations, _ ->
            val runtime = model.experienceRuntime
            val origin = runtime.context()
            val arguments = JSONObject()
            val command = operations.first

            suspend fun route(): Long {
                val before = operations.counts(command)
                val start = SystemClock.elapsedRealtimeNanos()
                val receipt = runtime.execute(command.exportedName, arguments, origin)
                val elapsed = SystemClock.elapsedRealtimeNanos() - start
                assertEquals("native_submitted", receipt.code)
                assertEquals(command.providerId, receipt.body.getString("provider"))
                assertRoute(operations.counts(command) - before)
                return elapsed
            }

            val cold = route()
            repeat(WARM_UP) { route() }
            val warm = List(WARM_SAMPLES) { route() }
            report(JSONObject().put("case", "native_route").put("route", timing(cold, warm)))
        }

    @Test
    fun nearCapacityJournalIo() {
        val directory = InstrumentationRegistry.getInstrumentation().targetContext.cacheDir
        val file = JournalFile(File.createTempFile("operation-routing-journal-", ".json", directory))
        try {
            val ticket = NeteaseCreateTicket("f".repeat(64), "a".repeat(64), "AMI-00000000-0000-0000-0000-000000000000", "42", true)
            val row =
                JSONObject()
                    .put("account", ticket.accountKey)
                    .put("name", ticket.nameDigest)
                    .put("marker", ticket.marker)
                    .put("id", ticket.id)
                    .put("finalized", ticket.finalized)
            val existing = JSONObject().apply { repeat(JOURNAL_RECEIPTS) { put(it.toString(16).padStart(64, '0'), row) } }
            file.baseFile.writeText(existing.toString())
            val bytes = file.baseFile.length()
            val journal = NeteasePlaylistCreateJournal(file)
            val key = "0".repeat(64)

            fun update(): JournalSample {
                file.reads.clear()
                file.writeNanos = 0L
                val start = SystemClock.elapsedRealtimeNanos()
                val stored = journal.record(key, ticket)
                val elapsed = SystemClock.elapsedRealtimeNanos() - start
                assertTrue(stored)
                assertEquals(2, file.reads.size)
                assertTrue(file.writeNanos > 0L)
                return JournalSample(elapsed, file.reads[0], file.writeNanos, file.reads[1])
            }

            val cold = update()
            repeat(WARM_UP) { update() }
            val warm = List(WARM_SAMPLES) { update() }
            assertEquals(ticket, journal.find(key))
            report(
                JSONObject()
                    .put("case", "journal_update")
                    .put("receipts", JOURNAL_RECEIPTS)
                    .put("seed_bytes", bytes)
                    .put("record", timing(cold.record, warm.map(JournalSample::record)))
                    .put("read_fully", timing(cold.read, warm.map(JournalSample::read)))
                    .put("write_and_sync", timing(cold.write, warm.map(JournalSample::write)))
                    .put("read_back", timing(cold.readBack, warm.map(JournalSample::readBack))),
            )
        } finally {
            file.delete()
        }
    }

    private suspend fun measureTurn(
        holder: ExperienceChatHolder,
        operations: FixtureOperations,
        client: FixtureClient,
    ): TurnSample {
        client.begin()
        val beforeSend = operations.catalogChecks
        val start = SystemClock.elapsedRealtimeNanos()
        holder.send("执行两条合成操作")
        val sent = SystemClock.elapsedRealtimeNanos()
        val sendCatalogs = operations.catalogChecks - beforeSend
        val beforeFirst = operations.counts(operations.first)
        client.firstReply.complete(Unit)
        holder.state.first { it.messages.lastOrNull()?.code == "native_submitted" }
        val firstReceipt = SystemClock.elapsedRealtimeNanos()
        val first = operations.counts(operations.first) - beforeFirst
        val beforeSecond = operations.counts(operations.second)
        client.secondReply.complete(Unit)
        val settled = holder.state.first { !it.running }
        val second = operations.counts(operations.second) - beforeSecond

        assertEquals(if (baseline) 2 else 1, sendCatalogs)
        assertRoute(first)
        assertRoute(second)
        val newest = settled.messages.drop(settled.messages.indexOfLast { it.kind == ExperienceChatMessageKind.USER } + 1)
        assertEquals(listOf("native_submitted", "native_submitted"), newest.filter { it.kind == ExperienceChatMessageKind.RECEIPT }.map { it.code })
        assertEquals(3, client.replies)
        return TurnSample(sent - start, firstReceipt - start, sendCatalogs, first, second)
    }

    private fun assertRoute(counts: RouteCounts) {
        assertEquals(if (baseline) 1 else 0, counts.catalogs)
        assertTrue("The selected operation must be checked again at dispatch", counts.checks > 0)
        assertEquals(1, counts.calls)
    }

    private val baseline
        get() = InstrumentationRegistry.getArguments().getString("amiRoutingBaseline") == "true"

    private fun withModel(block: suspend (AmiViewModel, FixtureOperations, FixtureClient) -> Unit) {
        runBlocking {
            withContext(Dispatchers.Main) {
                val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as AmiApplication
                val owner = ViewModelStore()
                val operations = FixtureOperations()
                val client = FixtureClient(operations.first, operations.second)
                val model =
                    AmiViewModel(
                        app,
                        { repository, models -> TranslationClient(repository, models) },
                        experienceChatClient = client,
                        readExperienceKey = { "routing-fixture" },
                        experienceStore = ExperienceStore({ null }, { error("Fixture must not save layouts") }),
                        harnessProviders = operations.providers,
                    )
                owner.put("operation-routing", model)
                try {
                    withTimeout(45_000) {
                        model.experiences.state.first { it.ready }
                        model.player.state.first { it.connected }
                        model.experienceRuntime.show(ExperiencePage.LIBRARY, "routing-fixture", emptyList())
                        model.experienceRuntime.setAssistantVisible(true)
                        block(model, operations, client)
                    }
                } finally {
                    owner.clear()
                }
            }
        }
    }

    private data class RouteCounts(
        val catalogs: Int,
        val checks: Int,
        val calls: Int,
    ) {
        operator fun minus(before: RouteCounts) = RouteCounts(catalogs - before.catalogs, checks - before.checks, calls - before.calls)
    }

    private data class TurnSample(
        val send: Long,
        val firstReceipt: Long,
        val sendCatalogs: Int,
        val first: RouteCounts,
        val second: RouteCounts,
    )

    private data class JournalSample(
        val record: Long,
        val read: Long,
        val write: Long,
        val readBack: Long,
    )

    private class JournalFile(
        file: File,
    ) : AtomicFile(file) {
        val reads = mutableListOf<Long>()
        private var writeStarted = 0L
        var writeNanos = 0L

        override fun readFully(): ByteArray {
            val start = SystemClock.elapsedRealtimeNanos()
            return super.readFully().also { reads.add(SystemClock.elapsedRealtimeNanos() - start) }
        }

        override fun startWrite(): FileOutputStream {
            writeStarted = SystemClock.elapsedRealtimeNanos()
            return super.startWrite()
        }

        override fun finishWrite(stream: FileOutputStream) {
            super.finishWrite(stream)
            writeNanos = SystemClock.elapsedRealtimeNanos() - writeStarted
        }
    }

    private class FixtureOperations {
        val first = FixtureOperation("alpha")
        val second = FixtureOperation("beta")
        var catalogChecks = 0
            private set

        // This unexported, uncalled operation is probed only when the whole catalog is built.
        private val sentinel =
            HarnessOperation(HarnessKey<Unit, Unit>("catalog_sentinel", HarnessEffect.Read), available = {
                catalogChecks++
                true
            }) { _, _ -> error("Catalog sentinel is not a model tool") }

        val providers =
            listOf(
                HarnessProvider(first.providerId, "Fixture Alpha", listOf(first.operation)),
                HarnessProvider(second.providerId, "Fixture Beta", listOf(second.operation, sentinel)),
            )

        fun counts(command: FixtureOperation) = RouteCounts(catalogChecks, command.accessChecks, command.calls)
    }

    private class FixtureOperation(
        val providerId: String,
    ) {
        val exportedName = "native_${providerId.length}_${providerId}_probe"
        var accessChecks = 0
            private set
        var calls = 0
            private set

        private val key =
            HarnessKey<Unit, Unit>(
                "probe",
                HarnessEffect.Playback,
                HarnessModelTool("probe", "Run a synthetic operation", JSONObject().put("type", "object")),
                HarnessModelBinding(
                    decode = { arguments -> Unit.takeIf { arguments.length() == 0 } },
                    encode = { JSONObject().put("provider", providerId) },
                ),
            )
        val operation =
            HarnessOperation(key, available = {
                accessChecks++
                true
            }) { _, _ ->
                calls++
                HarnessResult.Submitted(Unit)
            }
    }

    private class FixtureClient(
        private val first: FixtureOperation,
        private val second: FixtureOperation,
    ) : ExperienceChatClient {
        lateinit var firstReply: CompletableDeferred<Unit>
            private set
        lateinit var secondReply: CompletableDeferred<Unit>
            private set
        var replies = 0
            private set

        fun begin() {
            replies = 0
            firstReply = CompletableDeferred()
            secondReply = CompletableDeferred()
        }

        override suspend fun complete(
            apiKey: String,
            messages: List<JSONObject>,
            tools: List<JSONObject>,
        ): ExperienceChatReply {
            val names = tools.map { it.getJSONObject("function").getString("name") }
            val expected = listOf(first.exportedName, second.exportedName)
            assertEquals(expected, names.filter { it in expected })
            return when (replies++) {
                0 -> {
                    firstReply.await()
                    ExperienceChatReply(toolCalls = listOf(ExperienceChatCall("first", first.exportedName, "{}")))
                }

                1 -> {
                    assertToolReceipt(messages.last(), first.providerId)
                    secondReply.await()
                    ExperienceChatReply(toolCalls = listOf(ExperienceChatCall("second", second.exportedName, "{}")))
                }

                2 -> {
                    assertToolReceipt(messages.last(), second.providerId)
                    ExperienceChatReply(content = "已完成夹具操作。")
                }

                else -> {
                    error("Unexpected model request")
                }
            }
        }

        private fun assertToolReceipt(
            message: JSONObject,
            providerId: String,
        ) {
            assertEquals("tool", message.getString("role"))
            val receipt = JSONObject(message.getString("content"))
            assertEquals("native_submitted", receipt.getString("code"))
            assertEquals(providerId, receipt.getJSONObject("body").getString("provider"))
        }
    }

    private companion object {
        const val WARM_UP = 16
        const val WARM_SAMPLES = 64
        const val JOURNAL_RECEIPTS = 1024

        fun timing(
            cold: Long,
            warm: List<Long>,
        ): JSONObject {
            val sorted = warm.sorted()
            return JSONObject()
                .put("cold_first_ns", cold)
                .put("warm_up_n", WARM_UP)
                .put("warm_n", sorted.size)
                .put("p50_ns", sorted[(sorted.size * 50 + 99) / 100 - 1])
                .put("p95_ns", sorted[(sorted.size * 95 + 99) / 100 - 1])
        }

        fun report(data: JSONObject) {
            val bundle = Bundle().apply { putString("ami_operation_routing", data.toString()) }
            InstrumentationRegistry.getInstrumentation().sendStatus(2, bundle)
        }
    }
}
