package com.longzhousz.ami

import com.longzhousz.ami.core.scenes.*
import com.longzhousz.ami.data.SceneCodec
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class SceneControllerTest {
    private val album = SceneSourceRef(SceneSource.LOCAL, SceneSourceKind.ALBUM, "album", "音乐会")
    private val cloud = SceneSourceRef(SceneSource.NETEASE, SceneSourceKind.FAVORITES, "favorites", "红心", "account-a")
    private val spec = SceneSpec("通勤", listOf(album, cloud), 5)

    private fun track(
        id: String,
        minutes: Int = 2,
        online: Boolean = false,
    ): SceneTrack {
        val ref = if (online) SceneTrackRef(SceneSource.NETEASE, id, cloud.owner) else SceneTrackRef(SceneSource.LOCAL, id)
        return SceneTrack(ref, id, "", "", minutes * 60_000L)
    }

    private class Store : ScenePersistence {
        var records = emptyList<SavedScene>()
        var fail = false
        var writes = 0
        var waiting: CompletableDeferred<Unit>? = null

        override suspend fun load() = records

        override suspend fun save(scenes: List<SavedScene>) {
            if (fail) throw IOException()
            waiting?.await()
            writes++
            records = SceneCodec.decode(SceneCodec.encode(scenes))
        }
    }

    private inner class Music : SceneGateway {
        var local = listOf(track("one"), track("two"), track("three"), track("unknown", 0))
        var remote = listOf(track("same title", 3, true))
        var allowCloud = true
        var played = emptyList<SceneTrackRef>()
        var starts = 0
        val reads = mutableListOf<SceneSourceRef>()
        var suspendedRead: CompletableDeferred<Unit>? = null

        override suspend fun tracks(source: SceneSourceRef): List<SceneTrack> {
            reads += source
            suspendedRead?.await()
            return if (source == album) local else remote
        }

        override suspend fun isAvailable(source: SceneSourceRef) = source == album || (source == cloud && allowCloud)

        override suspend fun sources(source: SceneSource) = listOf(album, cloud).filter { it.source == source && isAvailable(it) }

        override suspend fun play(
            tracks: List<SceneTrackRef>,
            guard: () -> Boolean,
        ): Boolean {
            if (!guard()) return false
            starts++
            played = tracks
            return true
        }
    }

    @Test fun previewIgnoresRepeatedPressesAndOnlyReadsTheLatestQueuedSelection() =
        runBlocking {
            val music = Music()
            val store = Store()
            val holder = SceneController(this, store, music)
            holder.state.first { it.ready }
            val preview = ScenePreview(holder, this)
            val release = CompletableDeferred<Unit>()
            music.suspendedRead = release
            val local = spec.copy(sources = listOf(album))
            val online = spec.copy(sources = listOf(cloud))
            val created = mutableListOf<SceneSpec>()

            fun submit(choice: SceneSpec) = preview.submit(choice, null, { true }) { created += choice }

            submit(local)
            submit(local)
            holder.state.first { it.busy }
            submit(spec)
            submit(online)
            submit(online.copy())
            release.complete(Unit)
            preview.pending.first { it == null }
            assertEquals(listOf(album, cloud), music.reads)
            assertEquals(listOf(online), created)
            assertEquals(online, checkNotNull(holder.state.value.draft).spec)
            assertEquals(0, store.writes)
            assertEquals(0, music.starts)
        }

    @Test fun editingWithoutAnotherPressDoesNotPublishOrAutomaticallyStartReadingAgain() =
        runBlocking {
            val music = Music()
            val holder = SceneController(this, Store(), music)
            holder.state.first { it.ready }
            val preview = ScenePreview(holder, this)
            val release = CompletableDeferred<Unit>()
            music.suspendedRead = release
            var unchanged = true
            preview.submit(spec, null, { unchanged }) { fail("Edited form closed") }
            holder.state.first { it.busy }
            unchanged = false
            release.complete(Unit)
            preview.pending.first { it == null }
            assertEquals(listOf(album), music.reads)
            assertNull(holder.state.value.draft)
            assertNull(holder.state.value.error)
        }

    @Test fun leavingDuringPreviewPreventsBothTheActiveAndWaitingRequestsFromPublishing() =
        runBlocking {
            val music = Music()
            val holder = SceneController(this, Store(), music)
            holder.state.first { it.ready }
            val preview = ScenePreview(holder, this)
            val release = CompletableDeferred<Unit>()
            music.suspendedRead = release
            preview.submit(spec, null, { true }) { fail("Departed form closed") }
            holder.state.first { it.busy }
            preview.submit(spec.copy(name = "新曲序"), null, { true }) { fail("Queued form closed") }
            preview.clear()
            release.complete(Unit)
            holder.state.first { !it.busy }
            assertNull(holder.state.value.draft)
            assertNull(preview.pending.value)
            assertEquals(listOf(album), music.reads)
        }

    @Test fun retryEmptyDraftOnlyRefreshesLocalMusicAndPreservesItsIdentity() =
        runBlocking {
            val music =
                Music().apply {
                    local = emptyList()
                    remote = emptyList()
                }
            val holder = SceneController(this, Store(), music)

            fun draft() = requireNotNull(holder.state.value.draft)
            assertTrue(holder.begin(spec))
            music.remote = listOf(track("new cloud", online = true))
            assertTrue(holder.reroll(draft().revision))
            assertTrue(draft().tracks.isEmpty())
            assertTrue(holder.cancel())
            assertTrue(holder.begin(spec.copy(sources = listOf(album))))
            val before = draft()
            music.local = listOf(track("new local"))
            assertTrue(holder.reroll(before.revision))
            assertEquals(before.id, draft().id)
            assertEquals(music.local, draft().tracks)
            music.local = emptyList()
            assertFalse(holder.reroll(before.revision))
            assertTrue(holder.reroll(draft().revision))
            assertEquals("new local", draft().tracks.single().title)
            assertEquals(0, music.starts)
        }

    @Test fun editsRespectRevisionAndPreviewOrderSurvivesFixedSaveAndRestart() =
        runBlocking {
            val music = Music()
            val store = Store()
            val holder = SceneController(this, store, music)

            fun draft() = holder.state.value.draft!!
            assertTrue(holder.begin(spec))
            assertEquals(5 * 60_000L, draft().totalDurationMs)
            assertTrue(draft().candidates.values.none { it.durationMs == 0L })
            val old = draft()
            val chosen = old.tracks.first { it.ref.source == SceneSource.LOCAL }
            val alternate = old.candidates.values.first { it.ref.source == SceneSource.LOCAL && it !in old.tracks }
            assertTrue(holder.replace(old.revision, chosen.ref, alternate.ref))
            assertFalse(holder.move(old.revision, 1, 0))
            assertTrue(holder.move(draft().revision, 1, 0))
            assertTrue(holder.pin(draft().revision, alternate.ref))
            assertTrue(holder.exclude(draft().revision, chosen.ref))
            val fixed = draft()
            store.fail = true
            assertFalse(holder.save(fixed.revision, SceneMode.FIXED))
            assertEquals(fixed, draft())
            store.fail = false
            assertTrue(holder.save(fixed.revision, SceneMode.FIXED))
            assertTrue(holder.save(fixed.revision, SceneMode.FIXED))
            assertFalse(holder.save(fixed.revision, SceneMode.DYNAMIC))
            assertEquals(1, store.writes)
            assertTrue(music.played.isEmpty())
            val restored = SceneController(this, store, music)
            restored.state.first { it.ready }
            assertEquals(
                fixed.copy(spec = fixed.spec.copy(mode = SceneMode.FIXED)).saved(),
                restored.state.value.saved
                    .single(),
            )
            assertTrue(restored.play(fixed.id))
            assertEquals(fixed.tracks.map { it.ref }, music.played)
            music.local = emptyList()
            assertFalse(restored.play(fixed.id))
            assertEquals(fixed.tracks.map { it.ref }, music.played)
        }

    @Test fun dynamicReplayUsesCurrentSourcesAndAccountVisibility() =
        runBlocking {
            val music = Music()
            val store = Store()
            val holder = SceneController(this, store, music)
            assertTrue(holder.begin(spec))
            val first = holder.state.value.draft!!
            val keep = music.remote.single().ref
            assertTrue(holder.pin(first.revision, keep))
            val drop = music.local.first().ref
            assertTrue(
                holder.exclude(
                    holder.state.value.draft!!
                        .revision,
                    drop,
                ),
            )
            assertTrue(
                holder.save(
                    holder.state.value.draft!!
                        .revision,
                ),
            )
            music.local = listOf(track("new"), track("one"))
            assertTrue(holder.play(first.id))
            assertEquals(listOf(keep, track("new").ref), music.played)
            music.allowCloud = false
            holder.refreshAccess()
            assertTrue(
                holder.state.value.saved
                    .isEmpty(),
            )
            holder.state.first { it.ready }
            assertFalse(holder.play(first.id))
            music.allowCloud = true
            holder.refreshAccess()
            holder.state.first { it.ready }
            assertTrue(holder.edit(first.id))
            assertTrue(
                holder.include(
                    holder.state.value.draft!!
                        .revision,
                    drop,
                ),
            )
            assertTrue(
                holder.pin(
                    holder.state.value.draft!!
                        .revision,
                    keep,
                ),
            )
            assertTrue(
                holder.state.value.draft!!
                    .pinned
                    .isEmpty(),
            )
            assertTrue(holder.delete(first.id))
            assertTrue(store.records.isEmpty())
        }

    @Test fun revokingAnAccountDuringReadCannotPublishThatAccountsDraft() =
        runBlocking {
            val music = Music()
            val holder = SceneController(this, Store(), music)
            val resume = CompletableDeferred<Unit>()
            music.suspendedRead = resume
            val pending = async { holder.begin(spec) }
            holder.state.first { it.busy }
            music.allowCloud = false
            holder.refreshAccess()
            resume.complete(Unit)
            assertFalse(pending.await())
            holder.state.first { it.ready }
            assertNull(holder.state.value.draft)
            assertTrue(music.played.isEmpty())
        }

    @Test fun budgetUsesWholeTracksAndAdmitsPinnedTracksOverTarget() =
        runBlocking {
            val music = Music().apply { local = listOf(track("long", 5), track("short", 3), track("a", 4), track("b", 4)) }
            val holder = SceneController(this, Store(), music)
            assertTrue(holder.begin(spec.copy(sources = listOf(album), targetMinutes = 8)))
            assertEquals(
                8 * 60_000L,
                holder.state.value.draft!!
                    .totalDurationMs,
            )
            val long = music.local.first().ref
            assertTrue(
                holder.pin(
                    holder.state.value.draft!!
                        .revision,
                    long,
                ),
            )
            assertTrue(
                holder.revise(
                    spec.copy(sources = listOf(album), targetMinutes = 2),
                    holder.state.value.draft!!
                        .revision,
                ),
            )
            assertEquals(
                listOf(long),
                holder.state.value.draft!!
                    .tracks
                    .map { it.ref },
            )
            assertNotNull(holder.state.value.error)
        }

    @Test fun unreadableOrNewerDocumentRejectsWritesAndPreservesTheBytes() =
        runBlocking {
            val invalidDocuments = listOf("""{"version":42,"scenes":[]}""", """{"version":1,"scenes":[]}garbage""", "{broken")
            for (bytes in invalidDocuments) {
                var writes = 0
                val store =
                    object : ScenePersistence {
                        override suspend fun load() = SceneCodec.decode(bytes)

                        override suspend fun save(scenes: List<SavedScene>) {
                            writes++
                        }
                    }
                val holder = SceneController(this, store, Music())
                val state = holder.state.first { it.ready }
                assertFalse(state.error.isNullOrBlank())
                assertFalse(holder.begin(spec))
                assertFalse(holder.save(0))
                assertEquals(0, writes)
            }
        }

    @Test fun concurrentButtonPressesShareThePendingSaveAndPlayback() =
        runBlocking {
            val store = Store()
            val music = Music()
            val controller = SceneController(this, store, music)
            controller.begin(spec)
            val draft = controller.state.value.draft!!
            val saved = CompletableDeferred<Unit>()
            store.waiting = saved
            val firstSave = async(start = CoroutineStart.UNDISPATCHED) { controller.save(draft.revision, SceneMode.FIXED) }
            val retrySave = async(start = CoroutineStart.UNDISPATCHED) { controller.save(draft.revision, SceneMode.FIXED) }
            saved.complete(Unit)
            assertTrue(firstSave.await() && retrySave.await())
            assertEquals(1, store.writes)

            val unblock = CompletableDeferred<Unit>()
            music.suspendedRead = unblock
            val firstPlay = async(start = CoroutineStart.UNDISPATCHED) { controller.play(draft.id) }
            val retryPlay = async(start = CoroutineStart.UNDISPATCHED) { controller.play(draft.id) }
            unblock.complete(Unit)
            assertTrue(firstPlay.await() && retryPlay.await())
            assertEquals(1, music.starts)
            assertTrue(controller.play(draft.id))
            assertEquals(2, music.starts)
        }

    @Test fun missingRequiredRecordingsIdentifyTheirVersionsAndExcludeIncludeAllowsRecovery() =
        runBlocking {
            val music = Music()
            val all = (1..5).map { track("song-$it").copy(title = "四季", artist = "乐手 $it", album = "现场 $it") }
            music.local = all
            val holder = SceneController(this, Store(), music)
            val start = spec.copy(sources = listOf(album), targetMinutes = 10)
            holder.begin(start)

            fun draft() = holder.state.value.draft!!
            for (track in all) holder.pin(draft().revision, track.ref)
            holder.revise(start.copy(targetMinutes = 3), draft().revision)
            val over = holder.state.value.error!!
            assertTrue(over.contains("必听曲") && over.contains("10:00") && over.contains("另有 2 首"))
            val id = draft().id
            holder.save(draft().revision)
            music.local = listOf(track("replacement", 2))
            assertFalse(holder.play(id))
            val missing = holder.state.value.error!!
            assertTrue(missing.contains("《四季》") && missing.contains("乐手") && missing.contains("现场") && missing.contains("另有 2 首"))
            assertTrue(holder.edit(id))
            for (track in all) assertTrue(holder.exclude(draft().revision, track.ref))
            assertTrue(holder.reroll(draft().revision))
            assertNull(holder.state.value.error)
            assertEquals(listOf("replacement"), draft().tracks.map { it.title })
            assertTrue(holder.include(draft().revision, all.first().ref))
            assertTrue(holder.save(draft().revision))
            assertTrue(holder.play(id))
            assertEquals(listOf(track("replacement").ref), music.played)
        }
}
