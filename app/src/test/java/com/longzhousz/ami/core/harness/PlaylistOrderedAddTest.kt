package com.longzhousz.ami.core.harness

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaylistOrderedAddTest {
    @Test fun prependedTracksAreReorderedAndReadBackBeyondTheVisiblePreview() =
        runBlocking {
            val existing = (1..52).map { "existing-$it" }
            val fixture = Fixture(existing, visibleLimit = 50)
            val result = fixture.order(2, 1)

            assertEquals("playlist_order_verified", result.code)
            assertEquals(existing + listOf("two", "one"), fixture.members)
            assertEquals(listOf("read", "add-two", "add-one", "read", "reorder", "read"), fixture.events)
            assertEquals(listOf("one", "two") + existing, fixture.reorder?.expectedCurrentTrackIds)
            val rows = result.data.getJSONArray("tracks")
            assertEquals("two", rows.getJSONObject(0).getString("album"))
            assertEquals("one", rows.getJSONObject(1).getString("album"))
            assertEquals(54, result.data.getInt("count"))

            fixture.events.clear()
            assertEquals("playlist_order_verified", fixture.order(2, 1).code)
            assertEquals(listOf("read", "read"), fixture.events)
        }

    @Test fun skipsExistingMemberAndSkipsReorderWhenReadBackIsCorrect() =
        runBlocking {
            val fixture = Fixture(listOf("existing", "two"), prepend = false)

            assertEquals("playlist_order_verified", fixture.order(2, 1).code)
            assertEquals(listOf("existing", "two", "one"), fixture.members)
            assertEquals(listOf("read", "add-one", "read"), fixture.events)
        }

    @Test fun acknowledgesOnlyActualOrderEvenIfReorderReturnsSuccess() =
        runBlocking {
            val fixture = Fixture().apply { ignoreReorder = true }
            val result = fixture.order(1, 2)

            assertEquals("playlist_order_unverified", result.code)
            assertEquals("playlist_order_mismatch", result.data.getString("reason"))
            assertEquals(2, result.data.getInt("presentCount"))
            assertFalse(result.data.has("tracks"))
            assertEquals(listOf("read", "add-one", "add-two", "read", "reorder", "read"), fixture.events)
        }

    @Test fun finalReadFailureDoesNotReportSavedOrder() =
        runBlocking {
            val fixture = Fixture().apply { failedRead = 3 }
            val result = fixture.order(1, 2)

            assertEquals("playlist_order_unverified", result.code)
            assertEquals("fixture_read_failed", result.data.getString("reason"))
            assertFalse(result.data.has("tracks"))
            assertFalse(result.data.has("presentCount"))
            assertEquals(listOf("one", "two"), fixture.members)
        }

    @Test fun unrelatedOrderChangeOrNewMemberPreventsRepair() =
        runBlocking {
            for (others in listOf(listOf("existing-b", "existing-a"), listOf("existing-a", "existing-b", "new"))) {
                val fixture = Fixture(listOf("existing-a", "existing-b"))
                fixture.afterAdd = { track ->
                    if (track == "two") {
                        fixture.members.clear()
                        fixture.members.addAll(listOf("two", "one") + others)
                    }
                }
                val result = fixture.order(1, 2)

                assertEquals("playlist_order_unverified", result.code)
                assertEquals("playlist_changed", result.data.getString("reason"))
                assertEquals(listOf("two", "one") + others, fixture.members)
                assertFalse("reorder" in fixture.events)
            }
        }

    @Test fun readsBackPartialWriteAndNewRequestAddsOnlyTheMissingSong() =
        runBlocking {
            val fixture = Fixture().apply { failedAdd = "two" }
            val result = fixture.order(1, 2)

            assertEquals("playlist_order_unverified", result.code)
            assertEquals("fixture_add_failed", result.data.getString("reason"))
            assertEquals(1, result.data.getInt("presentCount"))
            assertEquals(2, result.data.getInt("requestedCount"))
            assertEquals(listOf("one"), fixture.members)

            fixture.failedAdd = null
            fixture.events.clear()
            assertEquals("playlist_order_verified", fixture.order(1, 2, request = "retry").code)
            assertEquals(listOf("read", "add-two", "read", "reorder", "read"), fixture.events)
            assertEquals(listOf("one", "two"), fixture.members)
        }

    @Test fun invalidSelectionAndBridgeCannotWrite() =
        runBlocking {
            val fixture = Fixture()
            assertEquals(HarnessFailure.INVALID_ARGUMENTS, fixture.order(1, 1).code)
            assertEquals(HarnessFailure.INVALID_ARGUMENTS, fixture.order(0, 2).code)
            assertEquals(HarnessFailure.STALE_REFERENCE, fixture.order(1, 3).code)
            assertEquals(HarnessFailure.STALE_REFERENCE, fixture.order(1, 2, batch = "expired").code)
            assertEquals(HarnessFailure.STALE_REFERENCE, fixture.order(1, 2, hiddenBatch = true).code)
            assertEquals(HarnessFailure.FORBIDDEN, fixture.order(1, 2, caller = HarnessCaller.Bridge).code)
            assertTrue(fixture.events.isEmpty())
        }

    @Test fun incompleteSnapshotIsRejectedBeforeAnyWrite() =
        runBlocking {
            val fixture = Fixture(listOf("existing")).apply { reportCount = 3 }
            val result = fixture.order(1, 2)

            assertEquals("playlist_order_unverified", result.code)
            assertEquals("playlist_order_incomplete", result.data.getString("reason"))
            assertEquals(listOf("read"), fixture.events)
        }

    @Test fun cancellationDuringAddAbortsOtherWritesAndReadback() =
        runBlocking {
            val fixture = Fixture()
            val wroteFirst = CompletableDeferred<Unit>()
            fixture.afterAdd = {
                wroteFirst.complete(Unit)
                awaitCancellation()
            }
            val operation = async { fixture.order(1, 2) }
            wroteFirst.await()
            operation.cancelAndJoin()

            assertEquals(listOf("read", "add-one"), fixture.events)
            assertEquals(listOf("one"), fixture.members)
        }

    private class Fixture(
        existing: List<String> = emptyList(),
        private val prepend: Boolean = true,
        private val visibleLimit: Int = 10,
    ) : PlaylistGateway {
        val members = existing.toMutableList()
        val events = mutableListOf<String>()
        var failedAdd: String? = null
        var failedRead: Int? = null
        var reportCount: Int? = null
        var ignoreReorder = false
        var reorder: PlaylistChange.Reorder? = null
        var afterAdd: suspend (String) -> Unit = {}

        private val candidates = listOf("one", "two", "unavailable").map(::candidate)
        private val provider =
            PlaylistOperations.register(
                HarnessProvider(SOURCE, "Fixture", listOf(HarnessOperation(MusicOperations.Search) { _, _ -> HarnessResult.Complete(MusicSearchPage(candidates)) })),
                this,
            )
        private val session = PlaylistSession(HarnessKernel(listOf(provider)))

        suspend fun order(
            vararg numbers: Int,
            request: String = "order",
            batch: String = BATCH,
            caller: HarnessCaller = HarnessCaller.Assistant,
            hiddenBatch: Boolean = false,
        ): PlaylistSession.Result {
            val context =
                HarnessContext(caller, "ordered-playlist", ACCOUNT, isCurrent = { true }, requestId = request, resolveMusic = { batchId, number ->
                    candidates.getOrNull(number - 1).takeIf { batchId == BATCH }
                })
            val listing = session.execute(context, args("list")) { it() }
            val ref =
                listing.data
                    .getJSONArray("playlists")
                    .getJSONObject(0)
                    .getString("ref")
            val batchId =
                if (hiddenBatch) session.execute(context, args("search").put("query", "fixture")) { it() }.data.getString("batchId") else batch
            val arguments = args("add_ordered").put("ref", ref).put("batchId", batchId).put("numbers", JSONArray(numbers.toList()))
            return session.execute(context, arguments) { it() }
        }

        override suspend fun list(context: HarnessContext) = HarnessResult.Complete(listOf(summary()))

        override suspend fun read(
            context: HarnessContext,
            id: String,
        ): HarnessResult<PlaylistDetails> {
            events += "read"
            if (events.count { it == "read" } == failedRead) return HarnessResult.Failed("fixture_read_failed")
            return HarnessResult.Complete(PlaylistDetails(summary(), members.take(visibleLimit).map(::candidate), members.toList()))
        }

        override suspend fun mutate(
            context: HarnessContext,
            change: PlaylistChange,
        ): HarnessResult<PlaylistSummary> {
            when (change) {
                is PlaylistChange.Add -> {
                    events += "add-${change.trackId}"
                    if (change.trackId == failedAdd) return HarnessResult.Failed("fixture_add_failed")
                    if (change.trackId !in members) members.add(if (prepend) 0 else members.size, change.trackId)
                    afterAdd(change.trackId)
                }

                is PlaylistChange.Reorder -> {
                    events += "reorder"
                    reorder = change
                    if (!ignoreReorder) {
                        members.clear()
                        members.addAll(change.trackIds)
                    }
                }

                else -> {
                    error("Unexpected mutation")
                }
            }
            return HarnessResult.Complete(summary())
        }

        override suspend fun reconcile(
            context: HarnessContext,
            change: PlaylistChange,
        ): HarnessReconciliation<PlaylistSummary> = HarnessReconciliation.Unknown

        private fun summary() = PlaylistSummary("playlist", "Test", reportCount ?: members.size)

        private fun candidate(id: String) = MusicCandidate(HarnessObject(SOURCE, MusicOperations.TRACK_TYPE, id, ACCOUNT), "Track", "Artist", id, available = id != "unavailable")

        private fun args(operation: String) = JSONObject().put("source", SOURCE).put("operation", operation)
    }

    private companion object {
        const val SOURCE = "netease"
        const val BATCH = "search"
        const val ACCOUNT = 1L
    }
}
