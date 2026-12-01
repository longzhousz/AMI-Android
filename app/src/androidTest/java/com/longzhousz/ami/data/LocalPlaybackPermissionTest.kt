package com.longzhousz.ami.data

import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.os.Looper
import android.os.SystemClock
import android.provider.DocumentsContract
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.LargeTest
import androidx.test.platform.app.InstrumentationRegistry
import com.longzhousz.ami.core.Song
import com.longzhousz.ami.core.harness.HarnessCaller
import com.longzhousz.ami.core.harness.HarnessContext
import com.longzhousz.ami.core.harness.HarnessFailure
import com.longzhousz.ami.core.harness.HarnessKernel
import com.longzhousz.ami.core.harness.HarnessObject
import com.longzhousz.ami.core.harness.HarnessResult
import com.longzhousz.ami.core.harness.MusicCandidate
import com.longzhousz.ami.core.harness.MusicOperations
import com.longzhousz.ami.core.harness.MusicSelection
import com.longzhousz.ami.core.harness.PlaylistChange
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.Locale

@RunWith(AndroidJUnit4::class)
class LocalPlaybackPermissionTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val baseline get() = InstrumentationRegistry.getArguments().getString("permissionBaseline") == "true"

    @Test fun mainThreadQueriesMatchEffectiveTargetsForBothEntrypoints() =
        runBlocking {
            val rows = mutableListOf("layout\tsongs\tplaylistQueries\tagentQueries")
            for (count in listOf(1, 100, 1000)) {
                for (layout in Layout.entries) {
                    val tracks = tracks(layout, count)
                    val selected = tracks.last()
                    val targets = tracks.flatMap { listOf(it.sourceUri, it.uri).distinct().map(::effectiveUri) }
                    val distinct = targets.toSet().associateWith { 1 }
                    val playlistExpected = if (baseline) targets.groupingBy { it }.eachCount() else distinct
                    // The old kernel checked availability at commit, before the per-song check.
                    val agentExpected = if (baseline) playlistExpected + (targets.first() to playlistExpected.getValue(targets.first()) + 1) else distinct
                    PlaybackFixture(context, simulateGrants = true).use { fixture ->
                        val openUri = Uri.parse(selected.uri)
                        grant(openUri)
                        try {
                            fixture.seed(tracks)
                            val prepared = fixture.prepareAgent(tracks, tracks.lastIndex)
                            val playlist = LocalPlaylistPlayback(tracks, selected.id)
                            val ui = fixture.probe.measure(captureTargets = true) { fixture.playlist(playlist) }
                            assertTrue(ui.result)
                            assertEquals(playlistExpected, ui.targets)
                            fixture.assertSubmitted(tracks, tracks.lastIndex)
                            val agent = fixture.probe.measure(captureTargets = true) { fixture.agent(prepared) }
                            assertEquals(HarnessResult.Submitted(Unit), agent.result)
                            assertEquals(agentExpected, agent.targets)
                            fixture.assertSubmitted(tracks, tracks.lastIndex)
                            rows.add("${layout.name}\t$count\t${ui.calls}\t${agent.calls}")
                        } finally {
                            revoke(openUri)
                        }
                    }
                }
            }
            writeReport("permission-counts.tsv", rows)
        }

    @Test fun platformRevocationRejectsSelectedAndFiltersOtherTracksUntilNextGrant() =
        runBlocking {
            val cues = tree("cues")
            val audio = tree("audio")
            val other = tree("other")
            val first = track(0, document(other, "other-1"))
            val second = track(1, document(other, "other-2"))
            val separate = track(2, document(null, "single-1"))
            val selected = track(3, document(audio, "disc.flac"), document(cues, "disc.cue")).copy(start = 45_000, end = 90_000)
            val retained = track(4, document(null, "single-2"))
            val ordered = listOf(first, second, separate, selected, retained)
            val trees = listOf(cues, audio, other)
            val docs = listOf(Uri.parse(separate.uri), Uri.parse(retained.uri))
            trees.forEach { grant(it, tree = true) }
            docs.forEach { grant(it) }
            try {
                PlaybackFixture(context).use { fixture ->
                    fixture.seed(ordered)
                    val id = fixture.createPlaylist(ordered)
                    val beforeRevocation = fixture.preparePlaylist(id, selected)
                    val agentBeforeRevocation = fixture.prepareAgent(ordered, 3)
                    revoke(cues)
                    assertTrue(LocalMediaAccess(context).canOpen(selected.uri))
                    assertFalse(LocalMediaAccess(context).hasCurrentGrant(selected.sourceUri))
                    assertFalse(fixture.playlist(beforeRevocation))
                    assertTrue(fixture.agent(agentBeforeRevocation) is HarnessResult.Failed)
                    assertNull(fixture.submission)

                    grant(cues, tree = true)
                    val beforeOtherRevocation = fixture.preparePlaylist(id, selected)
                    val agentBeforeOtherRevocation = fixture.prepareAgent(ordered, 3)
                    revoke(other)
                    revoke(docs.first())
                    assertTrue(LocalMediaAccess(context).hasCurrentGrant(retained.uri))
                    assertFalse(LocalMediaAccess(context).canOpen(separate.uri))
                    val ui = fixture.probe.measure(captureTargets = true) { fixture.playlist(beforeOtherRevocation) }
                    assertTrue(ui.result)
                    assertEquals(if (baseline) 2 else 1, ui.targets[other])
                    fixture.assertSubmitted(listOf(selected, retained), 0)
                    val agent = fixture.probe.measure(captureTargets = true) { fixture.agent(agentBeforeOtherRevocation) }
                    assertEquals(HarnessResult.Submitted(Unit), agent.result)
                    assertEquals(if (baseline) 3 else 1, agent.targets[other])
                    fixture.assertSubmitted(listOf(selected, retained), 0)

                    grant(other, tree = true)
                    grant(docs.first())
                    assertTrue(fixture.playlist(fixture.preparePlaylist(id, selected)))
                    fixture.assertSubmitted(ordered, 3)
                    assertEquals(HarnessResult.Submitted(Unit), fixture.agent(fixture.prepareAgent(ordered, 3)))
                    fixture.assertSubmitted(ordered, 3)
                }
            } finally {
                (trees + docs).forEach(::revoke)
            }
        }

    @Test fun agentRechecksIdentityAndBothEntrypointsRejectUnknownSources() =
        runBlocking {
            PlaybackFixture(context).use { fixture ->
                fun fileTrack(index: Int): Song {
                    val file =
                        fixture.library.directory
                            .resolve("audio-$index")
                            .apply { writeText("fixture") }
                    return track(index, Uri.fromFile(file))
                }
                val repeated = fileTrack(0)
                val changedPlayback = fileTrack(1)
                val changedSource = fileTrack(2)
                val removed = fileTrack(3)
                val selected = fileTrack(4)
                val cloud = track(5, Uri.parse("ami-cloud://song/5")).copy(id = "netease:5")
                val unknown = track(6, Uri.parse("unknown://fixture/audio"))
                val case = listOf(changedPlayback, repeated, changedSource, removed, cloud, unknown, repeated, selected)
                fixture.seed(case.distinctBy(Song::id))
                val prepared = fixture.prepareAgent(case, case.lastIndex)
                val removedSelection = fixture.prepareAgent(case, 3)
                val denied = fixture.prepareAgent(case, 1)
                fixture.repository.db.upsert(changedPlayback.copy(uri = selected.uri))
                fixture.repository.db.upsert(changedSource.copy(sourceUri = selected.uri))
                fixture.repository.db.remove(removed.id)
                withContext(Dispatchers.IO) { fixture.repository.reload() }
                assertEquals(HarnessResult.Submitted(Unit), fixture.agent(prepared))
                fixture.assertSubmitted(listOf(repeated, repeated, selected), 2)
                assertEquals(HarnessResult.Failed("local_access_unavailable"), fixture.agent(removedSelection))
                assertNull(fixture.submission)
                fixture.allowed = false
                assertEquals(HarnessResult.Failed(HarnessFailure.FORBIDDEN), fixture.agent(denied))
                assertNull(fixture.submission)

                assertTrue(fixture.playlist(LocalPlaylistPlayback(listOf(unknown, repeated, cloud, selected), selected.id)))
                fixture.assertSubmitted(listOf(repeated, selected), 1)
                assertFalse(fixture.playlist(LocalPlaylistPlayback(listOf(unknown, selected), unknown.id)))
                assertNull(fixture.submission)
            }
        }

    @Test
    @LargeTest
    fun recordsWarmedMainThreadAndEndToEndDistributionsWithPlatformGrants() =
        runBlocking {
            val rows = mutableListOf("layout\tsongs\tentry\twarmups\tsamples\tqueries\tmainP50Ms\tmainP95Ms\ttotalP50Ms\ttotalP95Ms")
            for ((layout, count) in listOf(Layout.OneTree to 1, Layout.SplitCue to 1000)) {
                val tracks = tracks(layout, count)
                val selected = tracks.last()
                val grants = tracks.flatMap { listOf(effectiveUri(it.sourceUri), effectiveUri(it.uri)) }.toSet()
                grants.forEach { grant(it, tree = true) }
                try {
                    PlaybackFixture(context).use { fixture ->
                        fixture.seed(tracks)
                        val id = fixture.createPlaylist(tracks)
                        rows.add(
                            timingRow(layout, count, "playlist", if (baseline) count * grants.size else grants.size) {
                                val prepared = fixture.preparePlaylist(id, selected)
                                fixture.probe.measure { fixture.playlist(prepared) }.also { assertTrue(it.result) }
                            },
                        )
                        fixture.assertSubmitted(tracks, tracks.lastIndex)
                        rows.add(
                            timingRow(layout, count, "agent", if (baseline) count * grants.size + 1 else grants.size) {
                                val prepared = fixture.prepareAgent(tracks, tracks.lastIndex)
                                fixture.probe.measure { fixture.agent(prepared) }.also { assertEquals(HarnessResult.Submitted(Unit), it.result) }
                            },
                        )
                        fixture.assertSubmitted(tracks, tracks.lastIndex)
                    }
                } finally {
                    grants.forEach(::revoke)
                }
            }
            writeReport("permission-timing.tsv", rows)
        }

    private suspend fun timingRow(
        layout: Layout,
        count: Int,
        entry: String,
        expectedCalls: Int,
        run: suspend () -> Measurement<*>,
    ): String {
        val main = mutableListOf<Long>()
        val total = mutableListOf<Long>()
        val warmups = 5
        val samples = 30
        repeat(warmups + samples) { index ->
            val start = SystemClock.elapsedRealtimeNanos()
            val sample = run()
            val elapsed = SystemClock.elapsedRealtimeNanos() - start
            assertEquals(expectedCalls, sample.calls)
            if (index >= warmups) {
                main.add(sample.nanos)
                total.add(elapsed)
            }
        }
        return (listOf(layout.name, count, entry, warmups, main.size, expectedCalls) + latencyMs(main) + latencyMs(total)).joinToString("\t")
    }

    private fun latencyMs(samples: List<Long>): List<String> {
        val sorted = samples.sorted()
        val median = (sorted[(sorted.size - 1) / 2] + sorted[sorted.size / 2]) / 2.0
        val p95 = sorted[kotlin.math.ceil(sorted.size * .95).toInt() - 1]
        return listOf(median, p95.toDouble()).map { String.format(Locale.ROOT, "%.3f", it / 1_000_000.0) }
    }

    private fun writeReport(
        name: String,
        lines: List<String>,
    ) {
        val directory = context.filesDir.resolve("qa/library-consistency").apply { mkdirs() }
        directory.resolve(name).writeText(lines.joinToString("\n", postfix = "\n"))
    }

    private fun grant(
        uri: Uri,
        tree: Boolean = false,
    ) {
        context.contentResolver.call(uri, "grant", uri.toString(), Bundle().apply { putBoolean("tree", tree) })
    }

    private fun revoke(uri: Uri) {
        context.contentResolver.call(uri, "revoke", uri.toString(), null)
    }

    private fun tracks(
        layout: Layout,
        count: Int,
    ): List<Song> =
        (0 until count).map { index ->
            val root = tree("root-a")
            val second = tree("root-b")
            when (layout) {
                Layout.OneTree -> {
                    track(index, document(root, "song-$index"))
                }

                Layout.TwoTrees -> {
                    track(index, document(if (index % 2 == 0) root else second, "song-$index"))
                }

                Layout.Documents -> {
                    track(index, document(null, "song-$index"))
                }

                Layout.SplitCue -> {
                    track(index, document(second, "song-$index.flac"), document(root, "song-$index.cue"))
                        .copy(start = 15_000, end = 30_000)
                }
            }
        }

    private fun effectiveUri(raw: String): Uri {
        val uri = Uri.parse(raw)
        return if (DocumentsContract.isTreeUri(uri)) tree(DocumentsContract.getTreeDocumentId(uri)) else uri
    }

    private fun tree(id: String) = DocumentsContract.buildTreeDocumentUri(LocalPlaybackFixtureProvider.AUTHORITY, id)

    private fun document(
        tree: Uri?,
        id: String,
    ) = if (tree == null) {
        DocumentsContract.buildDocumentUri(LocalPlaybackFixtureProvider.AUTHORITY, id)
    } else {
        DocumentsContract.buildDocumentUriUsingTree(tree, id)
    }

    private fun track(
        index: Int,
        uri: Uri,
        source: Uri = uri,
    ) = Song("local-fixture-$index", uri.toString(), source.toString(), folder = "Fixture", title = "Track $index", importedAt = index.toLong())

    private enum class Layout { OneTree, TwoTrees, Documents, SplitCue }

    private data class Measurement<T>(
        val result: T,
        val calls: Int,
        val nanos: Long,
        val targets: Map<Uri, Int>,
    )

    private class GrantProbe(
        context: Context,
        private val simulateGrants: Boolean,
    ) : ContextWrapper(context) {
        private var counting = false
        private var calls = 0
        private var targets: MutableMap<Uri, Int>? = null

        override fun checkUriPermission(
            uri: Uri,
            pid: Int,
            uid: Int,
            modeFlags: Int,
        ): Int {
            if (Looper.myLooper() == Looper.getMainLooper() && counting) {
                calls++
                targets?.merge(uri, 1, Int::plus)
            }
            return if (simulateGrants) PackageManager.PERMISSION_GRANTED else super.checkUriPermission(uri, pid, uid, modeFlags)
        }

        suspend fun <T> measure(
            captureTargets: Boolean = false,
            action: suspend () -> T,
        ): Measurement<T> =
            withContext(Dispatchers.Main.immediate) {
                calls = 0
                targets = if (captureTargets) mutableMapOf() else null
                counting = true
                try {
                    val start = SystemClock.elapsedRealtimeNanos()
                    val result = action()
                    Measurement(result, calls, SystemClock.elapsedRealtimeNanos() - start, targets.orEmpty())
                } finally {
                    counting = false
                }
            }
    }

    private class PlaybackFixture(
        context: Context,
        simulateGrants: Boolean = false,
    ) : AutoCloseable {
        val probe = GrantProbe(context, simulateGrants)
        val library = LocalLibraryFixture(probe)
        val repository = library.repository
        var allowed = true
        var submission: Pair<List<Song>, Int>? = null
            private set
        private val harness =
            HarnessKernel(
                listOf(
                    localHarnessProvider(repository) { tracks, index ->
                        capture(tracks, index)
                        true
                    },
                ),
            )
        private val caller = HarnessContext(HarnessCaller.Assistant, "local-fixture", 0, isCurrent = { true }, allows = { _, _ -> allowed })
        private val playlists = repository.localPlaylists

        suspend fun seed(tracks: List<Song>) {
            withContext(Dispatchers.IO) { repository.db.transaction { tracks.forEach(repository.db::upsert) } }
            library.load()
        }

        suspend fun prepareAgent(
            tracks: List<Song>,
            index: Int,
        ): HarnessKernel.PreparedMusic {
            val selection =
                MusicSelection(
                    tracks.map { MusicCandidate(HarnessObject(LOCAL_HARNESS_SOURCE, MusicOperations.TRACK_TYPE, it.id, 0), it.title, it.artist, it.album, true) },
                    index,
                )
            val result = harness.prepareMusic(LOCAL_HARNESS_SOURCE, caller, selection)
            assertTrue(result.toString(), result is HarnessResult.Complete)
            return (result as HarnessResult.Complete).value
        }

        suspend fun agent(prepared: HarnessKernel.PreparedMusic): HarnessResult<Unit> =
            withContext(Dispatchers.Main.immediate) {
                submission = null
                harness.commitMusic(LOCAL_HARNESS_SOURCE, caller, prepared)
            }

        suspend fun createPlaylist(tracks: List<Song>): String {
            check(playlists.edit(PlaylistChange.Create("Fixture")))
            val id =
                playlists
                    .load()
                    .playlists
                    .single()
                    .id
            for (track in tracks) check(playlists.edit(PlaylistChange.Add(id, track.id)))
            return id
        }

        suspend fun preparePlaylist(
            id: String,
            selected: Song,
        ) = checkNotNull(playlists.preparePlayback(id, selected.id))

        suspend fun playlist(prepared: LocalPlaylistPlayback): Boolean {
            submission = null
            return playlists.submitPlayback(prepared, ::capture)
        }

        private fun capture(
            tracks: List<Song>,
            index: Int,
        ) {
            assertNull("Each operation submits at most once", submission)
            submission = tracks to index
        }

        fun assertSubmitted(
            tracks: List<Song>,
            index: Int,
        ) {
            val (actual, selected) = checkNotNull(submission)
            assertEquals(tracks.map(Song::id), actual.map(Song::id))
            assertTrue(
                "Submitted source, playback URI and CUE bounds match the prepared tracks",
                tracks.zip(actual).all { (expected, song) ->
                    expected.sourceUri == song.sourceUri && expected.uri == song.uri && expected.start == song.start && expected.end == song.end
                },
            )
            assertEquals(index, selected)
        }

        override fun close() = library.close()
    }
}
