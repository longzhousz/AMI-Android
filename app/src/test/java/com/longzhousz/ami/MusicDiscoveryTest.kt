package com.longzhousz.ami

import com.longzhousz.ami.core.MusicQuery
import com.longzhousz.ami.core.harness.*
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class MusicDiscoveryTest {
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
