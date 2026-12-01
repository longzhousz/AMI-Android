package com.longzhousz.ami

import com.longzhousz.ami.core.harness.HarnessFailure
import com.longzhousz.ami.core.harness.HarnessKernel
import com.longzhousz.ami.core.harness.HarnessObject
import com.longzhousz.ami.core.harness.HarnessOperation
import com.longzhousz.ami.core.harness.HarnessProvider
import com.longzhousz.ami.core.harness.HarnessResult
import com.longzhousz.ami.core.harness.MusicCandidate
import com.longzhousz.ami.core.harness.MusicOperations
import com.longzhousz.ami.core.harness.MusicSearchPage
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExperienceMusicSourceContractTest {
    @Test fun aSearchOnlySourceRegistersOrderedReferencesAndCannotBecomeAWeeklyWriteTarget() =
        runBlocking {
            var activeAccount = 7L
            var authorized = true
            var historyReads = 0
            val searches = mutableListOf<Pair<Long, String>>()
            val source = "third-fixture"
            val provider =
                HarnessProvider(
                    source,
                    "Third source",
                    listOf(
                        HarnessOperation(MusicOperations.Search) { context, query ->
                            searches += context.account to query.query
                            val tracks =
                                listOf("Studio", "Live").map { version ->
                                    MusicCandidate(HarnessObject(source, MusicOperations.TRACK_TYPE, version, context.account), "Same", "Artist", version, available = true)
                                }
                            HarnessResult.Complete(MusicSearchPage(tracks))
                        },
                    ),
                    canReference = { _, _ -> authorized },
                )
            val catalog = HarnessKernel(listOf(searchProvider("local"), searchProvider("netease"), provider))
            val harness =
                ExperienceMusicHarness(catalog, weeklyTracks = {
                    historyReads++
                    emptyList()
                }) { it == activeAccount }
            assertEquals(
                listOf("local", "netease", source).map { it to MusicOperations.Search },
                harness.catalog(activeAccount).map { it.providerId to it.key },
            )

            val query = JSONObject().put("query", "Same").put("source", source)
            val search = harness.search(query, activeAccount)
            val batch = checkNotNull(search.searchResults)
            val selection = JSONObject().put("batchId", batch.id).put("number", 2)
            val origin = ExperienceChatContext(1, activeAccount, JSONObject(), searchBatchId = batch.id)
            assertEquals("online_search_results", search.code)
            assertEquals("Third source", batch.sourceLabel)
            assertEquals(listOf("Studio", "Live"), batch.tracks.map(ExperienceTrackRow::album))
            assertTrue(batch.tracks.none { it.available || it.canOpenInProvider })
            assertEquals(batch, harness.currentBatch(activeAccount))
            assertNull(harness.resultPage(activeAccount, batch.id, 2))

            val chosen = harness.preparePlay(selection, activeAccount, batch.id).invoke()
            assertEquals(MUSIC_SOURCE_CANNOT_PLAY, chosen.code)
            assertEquals(2, chosen.body.getInt("number"))
            assertEquals("Live", chosen.body.getString("album"))
            val preview = JSONObject().put("operation", "preview").put("source", source).put("name", "This week")
            assertEquals(HarnessFailure.UNAVAILABLE, harness.executeWeeklyPlaylist(preview, origin).code)
            val create = JSONObject().put("operation", "create").put("source", source).put("name", "This week")
            assertEquals(HarnessFailure.UNKNOWN_CAPABILITY, harness.executePlaylist(create, origin).code)
            assertEquals(0, historyReads)
            assertEquals(listOf(7L to "Same"), searches)

            val beforeAccountChange = harness.preparePlay(selection, activeAccount, batch.id)
            activeAccount = 8L
            assertEquals(ONLINE_STALE_ACCOUNT, beforeAccountChange().code)
            assertNull(harness.currentBatch(activeAccount))
            assertEquals(ONLINE_STALE_RESULTS, harness.preparePlay(selection, activeAccount, batch.id).invoke().code)

            val refreshed = checkNotNull(harness.search(query, activeAccount).searchResults)
            val freshSelection = JSONObject().put("batchId", refreshed.id).put("number", 2)
            val beforeRevocation = harness.preparePlay(freshSelection, activeAccount, refreshed.id)
            authorized = false
            assertNull(harness.currentBatch(activeAccount))
            assertEquals(ONLINE_STALE_RESULTS, beforeRevocation().code)
            assertEquals(listOf(7L to "Same", 8L to "Same"), searches)
        }

    @Test fun registeredSearchRejectsCandidatesWithMismatchedIdentity() =
        runBlocking {
            val source = "identity-fixture"
            val account = 7L
            val identity = HarnessObject(source, MusicOperations.TRACK_TYPE, "same-id", account)
            var returned = identity
            val provider =
                HarnessProvider(
                    source,
                    source,
                    listOf(
                        HarnessOperation(MusicOperations.Search) { _, _ ->
                            HarnessResult.Complete(MusicSearchPage(listOf(MusicCandidate(returned, "Same", "Artist", "Album", available = true))))
                        },
                    ),
                )
            val harness = ExperienceMusicHarness(HarnessKernel(listOf(searchProvider("other-fixture"), provider))) { it == account }
            val query = JSONObject().put("query", "Same").put("source", source)
            for (target in listOf(identity.copy(providerId = "other-fixture"), identity.copy(type = "playlist"), identity.copy(account = 8L))) {
                returned = target
                val result = harness.search(query, account)
                assertEquals(HarnessFailure.INVALID_ARGUMENTS, result.code)
                assertNull(result.searchResults)
                assertNull(harness.currentBatch(account))
            }
        }

    private fun searchProvider(id: String) = HarnessProvider(id, id, listOf(HarnessOperation(MusicOperations.Search) { _, _ -> HarnessResult.Complete(MusicSearchPage(emptyList())) }))
}
