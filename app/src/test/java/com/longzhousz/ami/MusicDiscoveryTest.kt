package com.longzhousz.ami

import com.longzhousz.ami.core.CloudTrack
import com.longzhousz.ami.core.MusicQuery
import com.longzhousz.ami.core.harness.*
import com.longzhousz.ami.data.CloudLibrarySearchResult
import com.longzhousz.ami.data.directoryTracks
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.persistentMapOf
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class MusicDiscoveryTest {
    @Test fun rankedResultsKeepTheOriginalOrderAndDuplicatesWithinEachRank() {
        val query = MusicQuery("北岸")
        val tracks = listOf("a", "b", "b", "c", "d")
        for (rank in 1..3) {
            for (limit in listOf(0, 1, 3, 8)) {
                assertEquals(tracks.take(limit), query.ranked(tracks.asSequence(), limit) { rank })
            }
        }
        assertEquals(emptyList<String>(), query.ranked(emptySequence<String>(), 2) { 2 })
        assertEquals(
            listOf("c", "b", "b", "a"),
            query.ranked(tracks.asSequence(), 4) {
                if (it == "c") {
                    3
                } else if (it == "b") {
                    2
                } else {
                    1
                }
            },
        )
    }

    @Test fun fuzzyQueriesNormalizeAndRankWithoutGuessingShortWordsOrNumbers() {
        val document = MusicQuery.normalize("Ｎｏｒｔｈ岸 Midnight Train")
        for (q in listOf("north night", "Ｍｉｄｎｉｇｈｔ  岸", "midnihgt", "midnigt", "midnighht", "midnigth", "midnighx")) {
            assertTrue(q, MusicQuery(q).matches(document))
        }
        assertFalse(MusicQuery("Tron").matches(document))
        assertFalse(MusicQuery("9998").matches("9999"))
        val query = MusicQuery("北岸 晴夜列车")
        assertEquals(3, query.rank("晴夜列车", "北岸"))
        assertTrue(query.matches(MusicQuery.normalize("晴夜列车 石桥 北岸")))
        assertEquals(listOf(3, 3, 2), query.ranked(sequenceOf(1, 2, 3, 2, 3, 1), 3) { it })
    }

    @Test fun fuzzyWordsStayInsideTheirOwnMetadataFieldAndPreserveTitlePriority() {
        val query = MusicQuery("starlight")
        for (word in listOf("tarlight", "starligh", "starllight", "startlight", "starlgiht", "starlighx")) {
            assertTrue(word, query.matches("north $word night"))
        }
        assertFalse(query.matches("star light"))
        assertFalse(query.matches("sky startlights night"))
        assertFalse(MusicQuery("star 1234").matches("sky star 1235"))
        assertEquals("étoile 现场 2026", MusicQuery.normalize("  E\u0301TOILE・现场 （２０２６） "))
        assertEquals(3, MusicQuery("Starlight North").rank("Starlight", "North"))
        assertEquals(2, query.rank("Starlight (Live)", "North"))
    }

    @Test fun directoryLayersUseRealKindsAndMixedSelectionsCommitOneProviderQueue() =
        runBlocking {
            val reads = mutableListOf<String>()
            var committed = emptyList<String>()

            fun provider(source: String) =
                HarnessProvider(
                    source,
                    source,
                    listOf(
                        HarnessOperation(MusicOperations.LibrarySearch) { ctx, req ->
                            reads += "$source/${req.tier}"
                            val matches =
                                when (req.query) {
                                    "个人" -> req.tier == MusicTier.Personal
                                    "红心" -> source == "netease" && req.tier == MusicTier.Favorites
                                    "故障" -> return@HarnessOperation HarnessResult.Failed("music_library_incomplete")
                                    else -> false
                                }
                            val row = MusicCandidate(HarnessObject(source, req.kind, "1", ctx.account), req.query, source, "", true)
                            HarnessResult.Complete(MusicSearchPage(if (matches) listOf(row, row) else emptyList()))
                        },
                        HarnessOperation(MusicOperations.Search) { ctx, req ->
                            reads += "$source/public"
                            HarnessResult.Complete(MusicSearchPage(listOf(MusicCandidate(HarnessObject(source, "track", "2", ctx.account), req.query, source, "", true))))
                        },
                        HarnessOperation(MusicOperations.AlbumSearch) { ctx, req ->
                            reads += "$source/public-album"
                            HarnessResult.Complete(MusicSearchPage(listOf(MusicCandidate(HarnessObject(source, "album", "2", ctx.account), req.query, source, "", false))))
                        },
                        HarnessOperation(MusicOperations.PreparePlay) { _, choice ->
                            HarnessResult.Complete(
                                MusicCommit {
                                    committed = choice.tracks.map { it.target.providerId }
                                    HarnessResult.Submitted(Unit)
                                },
                            )
                        },
                    ),
                )
            val harness = ExperienceMusicHarness(HarnessKernel(listOf(provider("local"), provider("netease")))) { true }

            suspend fun find(
                q: String,
                kind: String = "track",
                source: String? = null,
            ): ExperienceChatReceipt {
                reads.clear()
                return harness.search(JSONObject().put("query", q).put("kind", kind).put("source", source), 1)
            }
            for (privateQuery in listOf("file:///tmp/demo", "D:\\secret\\track", "https://example.invalid", "Cookie: fixture", "AMI1-0000-0000-0000-0000-0000-0000")) {
                assertEquals("invalid_arguments", find(privateQuery).code)
                assertTrue(reads.isEmpty())
            }
            val mixed = requireNotNull(find("个人").searchResults)
            assertEquals(listOf("local", "netease"), mixed.tracks.map { it.source })
            assertEquals(listOf("local/Personal", "netease/Personal"), reads)
            val play = harness.preparePlay(JSONObject().put("batchId", mixed.id).put("number", 2), 1, mixed.id)
            assertEquals("online_play_submitted", play().code)
            assertEquals(listOf("netease"), committed)
            assertEquals(
                "netease",
                find("红心")
                    .searchResults!!
                    .tracks
                    .single()
                    .source,
            )
            assertTrue(reads.none { "public" in it })
            assertEquals(
                "album",
                find("远方", "album")
                    .searchResults!!
                    .tracks
                    .single()
                    .kind,
            )
            assertEquals(1, reads.count { "public" in it })
            assertEquals("online_search_empty", find("远方", source = "local").code)
            assertTrue(reads.all { it.startsWith("local/") })
            assertEquals("music_library_incomplete", find("故障").code)
            assertTrue(reads.none { "public" in it })
        }

    @Test fun partialPersonalResultsRemainVisibleWithoutAuthorizingFallbackOrUniqueSelection() =
        runBlocking {
            val hit = CloudTrack("21", "21", "第一天", "北岸", "清晨", 1000, null, true)
            val known = CloudLibrarySearchResult(tracks = persistentListOf(hit), loading = false)
            val interrupted = CloudLibrarySearchResult(failedOffsets = persistentMapOf("created:42" to 90), loading = false)
            var pages = listOf(known, interrupted)
            val reads = mutableListOf<MusicTier>()
            var publicReads = 0
            val library =
                HarnessOperation(MusicOperations.LibrarySearch) { context, request ->
                    reads += request.tier
                    request.directoryTracks(pages, context.account)
                }
            val public =
                HarnessOperation(MusicOperations.Search) { _, _ ->
                    publicReads++
                    HarnessResult.Complete(MusicSearchPage(emptyList()))
                }
            val play = HarnessOperation(MusicOperations.PreparePlay) { _, _ -> HarnessResult.Complete(MusicCommit { HarnessResult.Submitted(Unit) }) }
            val harness = ExperienceMusicHarness(HarnessKernel(listOf(HarnessProvider("netease", "网易云", listOf(library, public, play))))) { true }
            val named = requireNotNull(explicitNamedTrackRequest("播放第一天"))

            suspend fun search() = harness.search(named.arguments(), 7, named = named.target)
            val partial = search()
            val rows = requireNotNull(partial.searchResults)
            assertEquals(hit.title, rows.tracks.single().title)
            assertTrue(partial.body.getBoolean("incomplete"))
            assertEquals(rows, harness.currentBatch(7))
            assertNull(named.reliableNumber(rows))
            assertTrue(partial.body.getBoolean("more"))
            val explicit = harness.preparePlay(JSONObject().put("batchId", rows.id).put("number", 1), 7, rows.id)
            assertEquals("online_play_submitted", explicit().code)
            pages = listOf(interrupted)
            assertEquals("music_library_incomplete", search().code)
            pages = listOf(known)
            val complete = requireNotNull(search().searchResults)
            assertFalse(complete.incomplete)
            assertEquals(1, named.reliableNumber(complete))
            assertEquals(List(3) { MusicTier.Personal }, reads)
            assertEquals(0, publicReads)
        }

    @Test fun spokenOrdinalsNeverStealLiteralTrackNames() {
        assertEquals(106, explicitOnlineTrackNumber("播放第一百零六首"))
        assertEquals(12, explicitOnlineTrackNumber("第１２首"))
        assertEquals(12000, explicitOnlineTrackNumber("播放第一万二千首"))
        assertEquals("第一百零六首", explicitNamedTrackRequest("播放《第一百零六首》")?.title)
        for (input in listOf("播放第一百二首", "播放第１万首", "先不要播放第一百首")) {
            assertNull(input, explicitOnlineTrackNumber(input))
            assertNull(input, explicitNamedTrackRequest(input))
        }
    }

    @Test fun bareTitlesCanStartLikeNavigationOrOrdinalRequests() {
        for ((command, title) in listOf("播放第一天" to "第一天", "播放下一站天后" to "下一站天后", "play The Scientist" to "The Scientist", "play The Next Episode" to "The Next Episode")) {
            val request = requireNotNull(explicitNamedTrackRequest(command)) { command }
            assertEquals(title, request.title)
            val row = ExperienceTrackRow(title, "测试艺人", "", true)
            assertEquals(1, request.reliableNumber(ExperienceTrackResults("batch", listOf(row))))
        }
        for (command in listOf("播放下一首", "播放上一首歌吧", "播放刚才那首", "播放第2首", "用网易云播放第二首", "play the previous track?", "play the first", "play the second song", "play this one", "只看看第一天", "不要播放第一天", "播放第一天，先别放")) {
            assertNull(command, explicitNamedTrackRequest(command))
        }
        assertEquals(2, explicitOnlineTrackNumber("播放第2首"))
        assertEquals(2, explicitOnlineTrackNumber("play the second song"))
    }

    @Test fun queueRequestsAreDistinctFromPlayingAQuotedSongTitle() {
        for (command in listOf("播放队列里的《晴夜列车》", "播放当前队列中第十首", "播放队列第二首", "play the second song from my queue")) {
            assertNull(command, explicitNamedTrackRequest(command))
            assertNull(command, explicitOnlineTrackNumber(command))
        }
        assertEquals("队列里的风", explicitNamedTrackRequest("播放《队列里的风》")?.title)
        assertTrue(requestsReadOnlyPreview("帮我在播放队列里找一下晚风"))
        assertTrue(requestsReadOnlyPreview("当前队列有哪些歌"))
        assertFalse(requestsReadOnlyPreview("把队列里的晚风安排到下一首"))
    }

    @Test fun onlyExplicitNamedPlayCanChooseAUniqueRecording() {
        val requested = requireNotNull(explicitNamedTrackRequest("播放北岸的《晴夜列车》"))
        val north = ExperienceTrackRow("晴夜列车", "北岸", "回程", true)
        val south = north.copy(artist = "南岸")
        val batch = ExperienceTrackResults("batch", listOf(south, north))
        assertEquals(2, requested.reliableNumber(batch))
        assertNull(requireNotNull(explicitNamedTrackRequest("播放《晴夜列车》")).reliableNumber(batch))
        assertNull(requested.reliableNumber(batch.copy(tracks = listOf(north, north.copy(title = "晴夜列车 (Live)")))))
        val literal = requireNotNull(explicitNamedTrackRequest("播放夜的第七章"))
        val chapter = ExperienceTrackRow("夜的第七章", "晴川", "夜曲", true)
        assertEquals(1, literal.reliableNumber(ExperienceTrackResults("b", listOf(chapter))))
        val other = chapter.copy(title = "第七章", artist = "夜")
        assertNull(literal.reliableNumber(ExperienceTrackResults("b", listOf(chapter, other))))
        assertEquals(2, requireNotNull(explicitNamedTrackRequest("播放北岸的晴夜列车")).reliableNumber(batch))
        assertNull(explicitNamedTrackRequest("搜索北岸的《晴夜列车》"))
        assertNull(explicitNamedTrackRequest("播放第二首"))
        assertNull(explicitNamedTrackRequest("播放《晴夜列车》，先别放"))
        assertEquals("local", explicitNamedTrackRequest("用本地曲库播放《晴夜列车》")?.source)
        assertEquals(NamedTrackRequest("Midnight Train", "North", null), explicitNamedTrackRequest("play Midnight Train by North"))
    }
}
