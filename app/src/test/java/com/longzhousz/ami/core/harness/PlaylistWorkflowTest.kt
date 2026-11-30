package com.longzhousz.ami.core.harness

import com.longzhousz.ami.core.ListeningRank
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaylistWorkflowTest {
    @Test fun previewRequiresSelectingTheExactVersionAndRetryOnlyAttemptsUnsettledItems() =
        runBlocking {
            val gateway = Fixture()
            val kernel = HarnessKernel(listOf(gateway.provider))
            val history = listOf(rank("netease:one", "Same"), rank("local:second", "Same"), rank("local:missing", "Missing"), rank("netease:one", "Same"))
            val workflow = WeeklyPlaylistWorkflow(kernel, { history })
            val context = caller()
            val preview = workflow.execute(context, args("preview").put("source", SOURCE).put("name", "Week"))
            val id = preview.data.getString("draft")
            assertEquals(3, preview.data.getJSONArray("items").length())
            assertEquals(
                2,
                preview.data
                    .getJSONArray("items")
                    .getJSONObject(1)
                    .getJSONArray("options")
                    .length(),
            )
            assertEquals("playlist_choices_required", workflow.execute(context, args("apply").put("draft", id)).code)
            assertTrue(gateway.writes.isEmpty())

            val choose = args("choose").put("draft", id).put("number", 2).put("choice", 2)
            assertEquals("playlist_workflow_preview", workflow.execute(context, choose).code)
            val approval = checkNotNull(workflow.execute(context, args("apply").put("draft", id)).approval)
            assertTrue(approval.label.contains("2. Same"))
            assertEquals("cancelled", approval.finish(false).code)
            assertTrue(gateway.writes.isEmpty())

            gateway.failFirst = true

            suspend fun apply() = checkNotNull(workflow.execute(context, args("apply").put("draft", id)).approval).finish(true)
            val partial = apply()
            assertEquals("playlist_workflow_partial", partial.code)
            val rows = partial.data.getJSONArray("items")
            assertEquals(listOf("retry_later", "added", "skipped_unavailable"), (0..2).map { rows.getJSONObject(it).getString("result") })
            assertEquals(listOf("two"), gateway.members)
            assertEquals("playlist_workflow_complete", apply().code)
            assertEquals(listOf("one", "two"), gateway.members)
            assertEquals(listOf("create", "add-one", "add-two", "add-one", "reorder"), gateway.writes)
            assertEquals("stale_reference", workflow.execute(caller(2), args("apply").put("draft", id)).code)
        }

    @Test fun cancellationStopsRemainingItemsAndReconcilesTheInterruptedWrite() =
        runBlocking {
            val gateway = Fixture()
            val history = listOf(rank("netease:one", "Same"), rank("netease:two", "Same"), rank("netease:three", "Third"))
            val workflow = WeeklyPlaylistWorkflow(HarnessKernel(listOf(gateway.provider)), { history })
            val context = caller()
            val draft = workflow.execute(context, args("preview").put("source", SOURCE).put("name", "Stop")).data.getString("draft")
            val request = args("apply").put("draft", draft)
            gateway.pauseAfterFirst = true
            val approval = checkNotNull(workflow.execute(context, request).approval)
            val job = async { approval.finish(true) }
            gateway.committedFirst.await()
            job.cancelAndJoin()
            assertEquals(listOf("one"), gateway.members)
            assertEquals(listOf("create", "add-one"), gateway.writes)

            val receipt = checkNotNull(workflow.execute(context, request).approval).finish(true)
            assertEquals("playlist_workflow_complete", receipt.code)
            assertEquals(listOf("one", "two", "three"), gateway.members)
            assertEquals(listOf("create", "add-one", "add-two", "add-three"), gateway.writes)
        }

    @Test fun sameNameReferencesPickTheExactPlaylistAndRevocationPreventsDeletion() =
        runBlocking {
            val gateway = Fixture()
            var current = true
            val context = caller().copy(isCurrent = { current }, requestId = "delete")
            val session = PlaylistSession(HarnessKernel(listOf(gateway.provider)))

            suspend fun run(
                operation: String,
                ref: String? = null,
            ) = session.execute(context, args(operation).put("source", SOURCE).apply { ref?.let { put("ref", it) } }) { it() }

            val results = run("list").data.getJSONArray("playlists")
            val first = results.getJSONObject(0).getString("ref")
            val second = results.getJSONObject(1).getString("ref")
            assertTrue(first != second)
            assertEquals(
                "First",
                run("read", first)
                    .data
                    .getJSONArray("tracks")
                    .getJSONObject(0)
                    .getString("title"),
            )
            assertEquals(
                "Second",
                run("read", second)
                    .data
                    .getJSONArray("tracks")
                    .getJSONObject(0)
                    .getString("title"),
            )
            val pending = run("delete", second).approval
            assertNotNull(pending)
            current = false
            assertEquals("stale_reference", checkNotNull(pending).finish(true).code)
            assertTrue(gateway.writes.isEmpty())
        }

    private fun args(operation: String) = JSONObject().put("operation", operation)

    private fun rank(
        key: String,
        title: String,
    ) = ListeningRank(key, title, 300L, "Artist")

    private fun caller(account: Long = 1) = HarnessContext(HarnessCaller.Assistant, "weekly", account, isCurrent = { true })

    private class Fixture : PlaylistGateway {
        val lists = listOf(PlaylistSummary("a", "Same Name", 1), PlaylistSummary("b", "Same Name", 1))
        val members = mutableListOf<String>()
        val writes = mutableListOf<String>()
        var failFirst = false
        var pauseAfterFirst = false
        val committedFirst = CompletableDeferred<Unit>()
        val provider =
            PlaylistOperations.register(
                HarnessProvider(
                    SOURCE,
                    "Fixture",
                    listOf(
                        HarnessOperation(MusicOperations.Search) { context, query ->
                            val tracks =
                                when (query.query) {
                                    "Same" -> listOf(candidate(context, "one", "Same"), candidate(context, "two", "Same"), candidate(context, "locked", "Same", false))
                                    "Third" -> listOf(candidate(context, "three", "Third"))
                                    else -> emptyList()
                                }
                            HarnessResult.Complete(MusicSearchPage(tracks))
                        },
                    ),
                ),
                this,
            )

        override suspend fun list(context: HarnessContext) = HarnessResult.Complete(lists)

        override suspend fun read(
            context: HarnessContext,
            id: String,
        ): HarnessResult<PlaylistDetails> {
            if (id == "new") {
                return HarnessResult.Complete(PlaylistDetails(PlaylistSummary(id, "Week", members.size), members.map { candidate(context, it, it) }))
            }
            val summary = lists.first { it.id == id }
            val track = if (id == "a") candidate(context, "one", "First") else candidate(context, "two", "Second")
            return HarnessResult.Complete(PlaylistDetails(summary, listOf(track)))
        }

        override suspend fun mutate(
            context: HarnessContext,
            change: PlaylistChange,
        ): HarnessResult<PlaylistSummary> {
            return when (change) {
                is PlaylistChange.Create -> {
                    writes += "create"
                    HarnessResult.Complete(PlaylistSummary("new", change.name, 0))
                }

                is PlaylistChange.Add -> {
                    writes += "add-${change.trackId}"
                    if (change.trackId == "one" && failFirst) {
                        failFirst = false
                        return HarnessResult.Failed("retry_later")
                    }
                    members += change.trackId
                    if (pauseAfterFirst && change.trackId == "one") {
                        committedFirst.complete(Unit)
                        awaitCancellation()
                    }
                    HarnessResult.Complete(PlaylistSummary("new", "Week", members.size))
                }

                is PlaylistChange.Reorder -> {
                    writes += "reorder"
                    members.clear()
                    members.addAll(change.trackIds)
                    HarnessResult.Complete(PlaylistSummary("new", "Week", members.size))
                }

                else -> {
                    error("Unexpected mutation")
                }
            }
        }

        override suspend fun reconcile(
            context: HarnessContext,
            change: PlaylistChange,
        ): HarnessReconciliation<PlaylistSummary> =
            if (change is PlaylistChange.Add && change.trackId in members) {
                HarnessReconciliation.Settled(HarnessResult.Complete(PlaylistSummary("new", "Week", members.size)))
            } else {
                HarnessReconciliation.NotApplied
            }

        private fun candidate(
            context: HarnessContext,
            id: String,
            title: String,
            available: Boolean = true,
        ) = MusicCandidate(HarnessObject(SOURCE, MusicOperations.TRACK_TYPE, id, context.account), title, "Artist", id, available)
    }

    private companion object {
        const val SOURCE = "netease"
    }
}
