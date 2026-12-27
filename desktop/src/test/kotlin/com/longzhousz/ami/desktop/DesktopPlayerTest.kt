package com.longzhousz.ami.desktop

import com.longzhousz.ami.core.Handoff
import com.longzhousz.ami.core.HandoffPlan
import com.longzhousz.ami.core.PlaybackSnapshot
import com.longzhousz.ami.core.Song
import com.longzhousz.ami.playback.PlayMode
import com.longzhousz.ami.playback.PlaybackState
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicLong
import kotlin.test.*

class DesktopPlayerTest {
    private val local = Song(id = "a", uri = "album.wav", folder = "", title = "A", duration = 10_000)
    private val other = local.copy(id = "b", title = "B", uri = "other.wav")
    private val cloud = local.copy(id = "netease:1", neteaseId = "1")
    private val engine = FakeAudio()
    private val elapsed = AtomicLong()
    private val saves = CopyOnWriteArrayList<PlaybackState>()

    private fun player(resolve: suspend (Song) -> String = { it.uri }) =
        DesktopPlayer(resolve, { state, delta ->
            elapsed.addAndGet(delta)
            saves.add(state)
        }, { engine })

    private suspend fun DesktopPlayer.waitFor(predicate: (PlaybackState) -> Boolean) = withTimeout(5_000) { state.first(predicate) }

    @Test
    fun aQueueChangedAfterButtonConfirmationCannotBeOverwrittenFromTheUiThread() =
        runBlocking {
            val player = player()
            try {
                player.restore(PlaybackSnapshot(listOf(local.id, other.id)), listOf(local, other))
                val initial = player.waitFor { it.queue.size == 2 }
                player.edit(1, false, initial)
                player.replaceQueue(listOf(other), 0, initial)
                val rejected = player.waitFor { it.error == desktopText("buttons.changed") }
                assertEquals(listOf(local.id), rejected.queue)
                assertFalse(rejected.playing)
                assertTrue(engine.opens.isEmpty())
                player.replaceQueue(listOf(other), 0, rejected)
                assertEquals(other.id, player.waitFor { it.playing }.id)
            } finally {
                player.shutdown()
            }
        }

    @Test
    fun handoffPreservesLocalQueueAndSeeksWithinTheReceivingCueOnlyAfterConsent() =
        runBlocking {
            val player = player()
            try {
                val cue = local.copy(start = 30_000, end = 40_000)
                val code = assertNotNull(Handoff.code(local, 4_500L))
                player.play(listOf(other))
                val first = player.waitFor { it.playing }
                val append = assertIs<HandoffPlan>(Handoff.match(code, listOf(other, cue), first))
                assertEquals(listOf(other.uri), engine.opens)
                player.acceptHandoff(append)
                val resumed = player.waitFor { it.playing && it.id == cue.id }
                assertEquals(listOf(other.id, cue.id), resumed.queue)
                assertEquals(1, resumed.currentIndex)
                assertEquals(4_500L, resumed.position)
                assertEquals(34_500L, engine.cursor)
                player.acceptHandoff(append)
                val rejected = player.waitFor { it.error == desktopText("handoff.stale") }
                assertTrue(rejected.playing)
                assertEquals(resumed.queue, rejected.queue)
                assertEquals(listOf(other.uri, cue.uri), engine.opens)
                val again = assertIs<HandoffPlan>(Handoff.match(assertNotNull(Handoff.code(local, 7_800)), listOf(cue), rejected))
                player.acceptHandoff(again)
                val jumped = player.waitFor { it.playing && it.position == 7_800L }
                assertEquals(resumed.queueRevision, jumped.queueRevision)
                assertEquals(37_800L, engine.cursor)
                assertNull(jumped.error)
            } finally {
                player.shutdown()
            }
        }

    @Test
    fun cueUsesFilePositionsButReportsRelativeTimeAndExcludesSeeksFromListening() =
        runBlocking {
            val player = player()
            try {
                val cue = local.copy(start = 20_000, end = 30_000)
                player.volume(0.4f)
                player.play(listOf(cue))
                val state = player.waitFor { it.playing }
                assertEquals(10_000, state.duration)
                assertEquals(20_000, engine.cursor)
                assertEquals(30_000, engine.end)
                assertEquals(0.4f, engine.gain)
                engine.cursor = 21_245
                player.pause()
                player.waitFor { !it.playing && it.position == 1_245L }
                player.seek(7_000)
                player.waitFor { it.position == 7_000L }
                assertEquals(27_000, engine.cursor)
                player.resume()
                player.waitFor { it.playing }
                engine.cursor = 27_750
                player.toggle()
                player.waitFor { !it.playing && it.position == 7_750L }
                player.seek(Long.MAX_VALUE)
                player.waitFor { it.position == 9_999L }
                assertEquals(29_999, engine.cursor)
                assertEquals(0L, player.currentPosition(other.id))
                assertEquals(9_999L, player.currentPosition(cue.id))
                assertEquals(listOf(cue.uri), engine.opens)
            } finally {
                player.shutdown()
            }
            assertTrue(engine.closed)
            assertEquals(1_995, elapsed.get())
            assertEquals(9_999, saves.last().position)
        }

    @Test
    fun restorePreservesOccurrenceAndRepeatOneOnlyAppliesToAutomaticAdvance() =
        runBlocking {
            val player = player()
            try {
                player.restore(PlaybackSnapshot(listOf("missing", "a", "b", "a"), 3, 15_000, repeat = 1), listOf(local, other))
                val restored = player.waitFor { it.currentIndex != null }
                assertFalse(restored.playing)
                assertTrue(engine.opens.isEmpty())
                assertEquals(2, restored.currentIndex)
                assertEquals(9_999, restored.position)
                assertEquals(PlayMode.One.repeat, restored.repeat)
                player.resume()
                player.waitFor { it.playing }
                assertEquals(9_999, engine.cursor)
                engine.finished = true
                player.waitFor { it.playing && it.position == 0L && it.currentIndex == 2 }
                assertEquals(2, engine.opens.size)
                player.next()
                player.waitFor { it.playing && it.currentIndex == 0 }
                assertEquals(3, engine.opens.size)
            } finally {
                player.shutdown()
            }
        }

    @Test
    fun queueEditsKeepActiveDuplicateAndRejectStaleJumpEditAndUndo() =
        runBlocking {
            val player = player()
            try {
                player.play(listOf(local, other, local, other), 2)
                val before = player.waitFor { it.playing }
                player.edit(1, true, before)
                val after = player.waitFor { it.queueRevision != before.queueRevision }
                assertEquals(listOf("a", "a", "b", "b"), after.queue)
                assertEquals(1, after.currentIndex)
                assertTrue(player.canUndo)
                player.jumpAt(3, before.queueRevision)
                player.edit(0, false, before)
                player.undoEdit(before.queueRevision)
                player.mode(PlayMode.One)
                val stable = player.waitFor { it.repeat == PlayMode.One.repeat }
                assertEquals(after.queueRevision, stable.queueRevision)
                assertEquals(1, stable.currentIndex)
                player.undoEdit(stable.queueRevision)
                val restored = player.waitFor { it.queueRevision != stable.queueRevision }
                assertEquals(before.queue, restored.queue)
                assertEquals(2, restored.currentIndex)
                assertFalse(player.canUndo)
                assertEquals(1, engine.opens.size)
            } finally {
                player.shutdown()
            }
        }

    @Test
    fun moveInsertAndUndoDoNotRestartPlaybackOrRewindTheSelectedDuplicate() =
        runBlocking {
            val player = player()
            try {
                player.play(listOf(local, other, local, other), 2)
                player.waitFor { it.playing }
                player.seek(1_234)
                val before = player.waitFor { it.position == 1_234L }
                player.move(0, 3, before)
                val moved = player.waitFor { it.queueRevision != before.queueRevision }
                assertEquals(listOf("b", "a", "b", "a"), moved.queue)
                assertEquals(1, moved.currentIndex)
                assertEquals(desktopText("queue.changed"), player.enqueue(local, true, before))
                player.undoEdit()
                val restored = player.waitFor { it.queueRevision != moved.queueRevision }
                assertEquals(2, restored.currentIndex)
                assertEquals(before.queue, restored.queue)
                assertEquals(desktopText("queue.alreadyNext"), player.enqueue(other, true, restored))
                assertNull(player.enqueue(local, true, restored))
                val inserted = player.state.value
                assertEquals(listOf("a", "b", "a", "a", "b"), inserted.queue)
                player.undoEdit()
                val final = player.waitFor { it.queueRevision != inserted.queueRevision }
                assertTrue(final.playing)
                assertEquals(1_234, final.position)
                assertEquals(2, final.currentIndex)
                assertEquals(before.queue, final.queue)
                assertEquals(1, engine.opens.size)
                assertFalse(player.canUndo)
            } finally {
                player.shutdown()
            }
        }

    @Test
    fun firstEnqueueIsPausedReversibleAndPersistsBothChanges() =
        runBlocking {
            val player = player()
            try {
                val empty = player.state.value
                assertNull(player.enqueue(local, true, empty))
                val first = player.state.value
                assertEquals(0, first.currentIndex)
                assertEquals(listOf("a"), first.queue)
                assertFalse(first.playing || first.buffering)
                assertEquals(first, saves.last())
                player.undoEdit(first.queueRevision)
                player.waitFor { it.queue.isEmpty() }
                assertFalse(player.canUndo)
                assertTrue(engine.opens.isEmpty())
            } finally {
                player.shutdown()
            }
            assertTrue(saves.last().queue.isEmpty())
        }

    @Test
    fun queueInsertionKeepsLocalAndOnlineQueuesSeparateAndRespectsModes() =
        runBlocking {
            val player = player()
            try {
                player.play(listOf(local, other), 0)
                val state = player.waitFor { it.playing }
                player.mode(PlayMode.Shuffle)
                player.waitFor { it.shuffle }
                assertEquals(desktopText("queue.loop"), player.enqueue(local, true, state))
                assertEquals(desktopText("queue.local"), player.enqueue(cloud, false, state))
                assertNull(player.enqueue(local, false, state))
                assertEquals(listOf("a", "b", "a"), player.state.value.queue)
                player.play(listOf(cloud), 0)
                val online = player.waitFor { it.id == cloud.id && it.playing }
                assertFalse(player.canUndo)
                assertEquals(desktopText("queue.local"), player.enqueue(local, false, online))
                assertEquals(online.queue, player.state.value.queue)
            } finally {
                player.shutdown()
            }
        }

    @Test
    fun removedSongCannotReturnAfterARescanWithoutAChangeToTheRemainingQueue() =
        runBlocking {
            val player = player()
            try {
                player.play(listOf(local, other), 0)
                val before = player.waitFor { it.playing }
                player.edit(1, false, before)
                val after = player.waitFor { it.queue.size == 1 }
                player.reconcile { local.takeIf { _ -> it == local.id } }
                player.undoEdit(after.queueRevision)
                player.pause()
                assertEquals(listOf("a"), player.waitFor { !it.playing }.queue)
                assertFalse(player.canUndo)
            } finally {
                player.shutdown()
            }
        }

    @Test
    fun rescansKeepTheActiveOccurrenceButCannotRestoreRemovedFilesOrOldCueBounds() =
        runBlocking {
            val player = player()
            try {
                player.play(listOf(other, local, other, local), 3)
                val state = player.waitFor { it.playing }
                engine.cursor = 512
                player.edit(2, false, state)
                player.waitFor { it.currentIndex == 2 }
                val renamed = local.copy(title = "新标题", lyricsVersion = "v2")
                player.reconcile { renamed.takeIf { _ -> it == local.id } }
                val cleaned = player.waitFor { it.queue == listOf("a", "a") }
                assertTrue(cleaned.playing)
                assertEquals(1, cleaned.currentIndex)
                assertEquals(renamed, player.snapshot.tracks[1])
                assertFalse(player.canUndo)
                assertEquals(1, engine.opens.size)
                player.reconcile { renamed.copy(start = 2_000, end = 4_000, duration = 2_000) }
                val moved = player.waitFor { !it.playing && it.duration == 2_000L }
                assertFalse(moved.buffering)
                assertEquals(0L, moved.position)
                assertEquals(512, elapsed.get())
                player.resume()
                player.waitFor { it.playing }
                assertEquals(2_000, engine.cursor)
                player.reconcile { null }
                player.waitFor { it.id == null }
                assertTrue(player.snapshot.tracks.isEmpty())
                assertFalse(engine.isPlaying())
            } finally {
                player.shutdown()
            }
            assertTrue(saves.last().queue.isEmpty())
        }

    @Test
    fun systemTransportRequestsUseTheSameAudioThreadAndRejectStaleTargets() =
        runBlocking {
            val player = player()
            try {
                player.play(listOf(local, other))
                val now = player.waitFor { it.playing }
                val target = assertNotNull(mediaFrame(now, player.snapshot.tracks)).track
                player.systemCommand(MediaRequest(MediaCommand.Seek, 1510, target))
                player.waitFor { it.position == 1510L }
                player.systemCommand(MediaRequest(MediaCommand.Pause, 0, target))
                player.waitFor { !it.playing }
                player.systemCommand(MediaRequest(MediaCommand.Play, 0, target))
                player.waitFor { it.playing }
                player.systemCommand(MediaRequest(MediaCommand.Next, 0, target))
                player.waitFor { it.id == "b" && it.playing }
                player.systemCommand(MediaRequest(MediaCommand.Seek, 3450, target))
                player.mode(PlayMode.One)
                val after = player.waitFor { it.repeat == 1 }
                assertEquals(0L, after.position)
                val next = assertNotNull(mediaFrame(after, player.snapshot.tracks)).track
                player.systemCommand(MediaRequest(MediaCommand.Previous, 0, next))
                player.waitFor { it.playing && it.id == "a" }
                Unit
            } finally {
                player.shutdown()
            }
        }

    @Test
    fun finalDeviceSampleIsCountedOnSkipAndShutdownAndStaleSeeksAreIgnored() =
        runBlocking {
            val player = player()
            try {
                player.play(listOf(local, other))
                val before = player.waitFor { it.playing }
                engine.cursor = 129
                player.next()
                player.waitFor { it.playing && it.id == other.id }
                player.seekAt(9_000, before)
                player.mode(PlayMode.One)
                player.waitFor { it.repeat == 1 }
                assertEquals(0L, engine.cursor)
                engine.cursor = 71
            } finally {
                player.shutdown()
            }
            assertEquals(200, elapsed.get())
            assertEquals(71, saves.last().position)
        }

    @Test
    fun logoutWaitsForReplacedDownloadsAndIgnoresStaleIoFailures() =
        runBlocking {
            val request = SlowDownload()
            val player = player { if (it == cloud) request.load() else it.uri }
            try {
                player.play(listOf(cloud))
                request.awaitStart()
                player.play(listOf(local))
                player.waitFor { it.playing && it.id == local.id }
                request.awaitCancellation()
                val logout = async { player.clearCloud() }
                assertNull(withTimeoutOrNull(150) { logout.await() })
                request.release.complete(Unit)
                withTimeout(5_000) { logout.await() }
                assertTrue(player.state.value.playing)
                assertNull(player.state.value.error)
                assertEquals(listOf(local.uri), engine.opens)
            } finally {
                request.release.complete(Unit)
                player.shutdown()
            }
        }

    @Test
    fun clearJoinsDownloadCleanup() = checkCleanup(shutdown = false)

    @Test
    fun shutdownJoinsDownloadCleanup() = checkCleanup(shutdown = true)

    private fun checkCleanup(shutdown: Boolean) =
        runBlocking {
            val request = SlowDownload()
            val player = player { if (it == cloud) request.load() else it.uri }
            try {
                player.play(listOf(local, cloud))
                player.waitFor { it.playing }
                player.next()
                request.awaitStart()
                val stopping = async { if (shutdown) player.shutdown() else player.clear() }
                request.awaitCancellation()
                assertFalse(stopping.isCompleted)
                request.release.complete(Unit)
                withTimeout(5_000) { stopping.await() }
                if (!shutdown) {
                    assertTrue(
                        player.state.value.queue
                            .isEmpty(),
                    )
                }
                assertEquals(listOf(local.uri), engine.opens)
            } finally {
                request.release.complete(Unit)
                player.shutdown()
            }
            assertTrue(engine.closed)
        }

    @Test
    fun missingComponentOrBrokenFileReportsSafeFailureAndAllowsRetry() =
        runBlocking {
            val player =
                player {
                    when (it) {
                        other -> throw UnsatisfiedLinkError("private path")
                        cloud -> error("secret token")
                        else -> it.uri
                    }
                }
            try {
                player.play(listOf(other))
                val missing = player.waitFor { it.error != null }
                assertTrue(missing.error!!.contains("媒体功能包"))
                player.play(listOf(cloud))
                val broken = player.waitFor { it.id == cloud.id && it.error != null }
                assertFalse(broken.error!!.contains("token"))
                assertFalse(broken.buffering)
                player.play(listOf(local))
                assertNull(player.waitFor { it.playing }.error)
            } finally {
                player.shutdown()
            }
        }

    private class SlowDownload {
        private val started = CompletableDeferred<Unit>()
        private val cancelled = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()

        suspend fun awaitStart() = withTimeout(5_000) { started.await() }

        suspend fun awaitCancellation() = withTimeout(5_000) { cancelled.await() }

        suspend fun load(): Nothing {
            started.complete(Unit)
            try {
                kotlinx.coroutines.awaitCancellation()
            } finally {
                cancelled.complete(Unit)
                withContext(NonCancellable) { release.await() }
                error("late network failure")
            }
        }
    }

    private class FakeAudio : AudioEngine {
        val opens = CopyOnWriteArrayList<String>()
        var end: Long? = null
        var gain = 1f
        var closed = false
        private var playing = false

        @Volatile
        var cursor = 0L

        @Volatile
        var finished = false

        override fun open(
            path: String,
            endMs: Long?,
        ) {
            opens.add(path)
            cursor = 0L
            end = endMs
            finished = false
        }

        override fun play() {
            playing = true
        }

        override fun pause() {
            playing = false
        }

        override fun seek(positionMs: Long) {
            cursor = positionMs
        }

        override fun positionMs() = cursor

        override fun durationMs() = 10_000L

        override fun isPlaying() = playing && !finished

        override fun ended() = finished

        override fun output(device: OutputDevice?) = Unit

        override fun setVolume(volume: Float) {
            gain = volume
        }

        override fun unload() = pause()

        override fun close() {
            closed = true
        }
    }
}
