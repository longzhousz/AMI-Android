package com.longzhousz.ami.core.scenes

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SceneSearchTest {
    private val album = SceneSourceRef(SceneSource.LOCAL, SceneSourceKind.ALBUM, "a", "Evening")

    private fun song(id: String) = SceneTrack(SceneTrackRef(SceneSource.LOCAL, id), "晚风", "Nova", "现场 $id", 180_000)

    @Test fun overlappingSourcesKeepTheFirstPlayableVersionAndIndependentOwners() =
        runTest {
            val local = song("1")
            val remote = local.copy(ref = SceneTrackRef(SceneSource.NETEASE, "1", "account"))
            val alternate = remote.copy(ref = remote.ref.copy(owner = "another"))
            val sources =
                listOf(
                    listOf(local.copy(durationMs = 0), local, remote),
                    listOf(alternate, song("2").copy(durationMs = -1), local.copy(title = "duplicate")),
                )
            val candidates = sceneCandidates(sources)
            assertEquals(listOf(local, remote, alternate), candidates.values.toList())
            assertEquals(listOf(alternate, local), sceneSequence(candidates, 6, linkedSetOf(alternate.ref, local.ref), emptySet()))
        }

    @Test fun bothPickersApplyTheSameRulesBeforePagingAndKeepUnavailableExclusionsRemovable() =
        runTest {
            val songs = (1..14).map { song(it.toString()) }
            val refs = songs.map { it.ref }
            val missing = song("missing").ref
            val draft = SceneDraft("draft", 1, SceneSpec("晚餐", listOf(album), 6), songs.take(2), setOf(refs[0]), linkedSetOf(refs[2], missing), sceneCandidates(listOf(songs)))
            assertEquals(refs, draft.findTracks(" nOvA   晚风 现场 "))
            assertEquals(listOf(refs[0]), draft.findTracks("", ScenePick.Unpin))
            assertEquals(refs.drop(1), draft.findTracks("", ScenePick.Pin))
            assertEquals(refs - refs[2], draft.findTracks("", ScenePick.Exclude))
            assertEquals(listOf(refs[2], missing), draft.findTracks("", ScenePick.Include))
            assertEquals(listOf(refs[2]), draft.findTracks("晚风 3", ScenePick.Include))
            assertEquals(refs.slice(5..7), draft.findTracks("现场", ScenePick.Replace, offset = 2, limit = 3))
            assertEquals(emptyList<SceneTrackRef>(), draft.findTracks("晚风 不存在"))
            assertTrue(draft.findTracks("Nova", offset = Int.MAX_VALUE).isEmpty())
        }

    @Test fun sourcePagesCountMatchesAndClampVeryLargeOffsets() =
        runTest {
            val sources = List(100) { album.copy(id = it.toString(), title = if (it % 2 == 0) "Noon" else album.title) }
            assertEquals(sources.takeLast(3), sources.findSources("", 97))
            assertEquals(listOf(sources[5], sources[7]), sources.findSources(" evening ", 2, 2))
            assertTrue(sources.findSources("", Int.MAX_VALUE, 21).isEmpty())
        }

    @Test fun mixedCaseAndLiteralTermsKeepTheirUnicodeMatchesAcrossPages() =
        runTest {
            val first = song("11").copy(title = "STRAẞE")
            val second = song("12").copy(title = "Straße")
            val tracks = listOf(first, song("13"), second)
            val draft = SceneDraft("draft", 1, SceneSpec("晚餐", listOf(album), 6), tracks, emptySet(), emptySet(), sceneCandidates(listOf(tracks)))
            assertEquals(listOf(first.ref, second.ref), draft.findTracks("ß 现场 1"))
            assertEquals(listOf(second.ref), draft.findTracks("1 ẞ", offset = 1, limit = 1))
            assertEquals(listOf(first.ref), draft.findTracks("11 nOvA ß", ScenePick.Pin))
        }
}
