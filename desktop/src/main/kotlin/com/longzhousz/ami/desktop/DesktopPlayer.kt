package com.longzhousz.ami.desktop

import com.longzhousz.ami.core.HandoffAction
import com.longzhousz.ami.core.HandoffPlan
import com.longzhousz.ami.core.PlaybackSnapshot
import com.longzhousz.ami.core.ShuffleTrack
import com.longzhousz.ami.core.Song
import com.longzhousz.ami.core.balancedShuffle
import com.longzhousz.ami.playback.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

internal fun PlaybackState.sameSelection(other: PlaybackState) = queueRevision == other.queueRevision && currentIndex == other.currentIndex && id == other.id

/** Playback and its rows are published together, even when only the selected index moved. */
internal data class DesktopPlayback(
    val state: PlaybackState,
    val tracks: List<Song>,
) {
    val song get() = state.currentIndex?.let(tracks::getOrNull)?.takeIf { it.id == state.id }
}

/** All transport state and native calls have a single owner. Downloads never occupy the audio thread. */
internal class DesktopPlayer(
    private val resolve: suspend (Song) -> String,
    private val save: (PlaybackState, Long) -> Unit,
    private val createEngine: () -> AudioEngine = { WindowsAudio() },
) : PlaybackPort {
    private val thread = Executors.newSingleThreadExecutor { Thread(it, "AMI transport").apply { isDaemon = true } }.asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + thread)
    private val mutable = MutableStateFlow(PlaybackState(connected = true))
    override val state = mutable.asStateFlow()
    private val selectedDevice = MutableStateFlow<OutputDevice?>(null)
    val device = selectedDevice.asStateFlow()
    private val frames = MutableStateFlow(DesktopPlayback(mutable.value, emptyList()))
    val playback = frames.asStateFlow()
    val snapshot get() = frames.value
    private val tracks get() = snapshot.tracks
    private val current get() = snapshot.state
    private val index get() = current.currentIndex ?: -1
    private var engine: AudioEngine? = null

    // A cancelled resolver may still hold a file while its finally block runs. Keep all
    // generations as children until they actually finish, including fast track switches.
    private val loads = SupervisorJob(scope.coroutineContext.job)
    private val closing = AtomicBoolean()
    private var clearing = false
    private var loaded = false
    private var load: Job? = null
    private var clock: Job? = null
    private var order = intArrayOf()

    private val inverse = MutableStateFlow<QueueChange?>(null)
    val undoable = inverse.asStateFlow()
    val canUndo: Boolean get() = inverse.value != null
    private var gain = 1f
    private var elapsed = 0L
    private var generation = 0L

    // Only the transport thread publishes. Desktop consumers needing metadata must use
    // playback, not join separate flows that could deliver the new list with an old cursor.
    private fun publish(
        status: PlaybackState,
        songs: List<Song> = tracks,
    ) {
        frames.value = DesktopPlayback(status, songs)
        mutable.value = status
    }

    // Playback errors are reported through state. Never display a private path, audio URL or provider response.
    @Suppress("TooGenericExceptionCaught")
    private suspend fun safely(block: suspend () -> Unit) {
        try {
            block()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: OutputUnavailable) {
            currentCoroutineContext().ensureActive()
            fail(desktopText("audio.unavailable"))
        } catch (_: LinkageError) {
            currentCoroutineContext().ensureActive()
            fail("请安装 Windows 媒体功能包后重试")
        } catch (_: Exception) {
            currentCoroutineContext().ensureActive()
            fail("播放失败，请检查音乐文件、播放权限和音频输出设备")
        }
    }

    private fun command(block: () -> Unit) {
        if (closing.get()) return
        scope.launch {
            if (!clearing && !closing.get()) safely { block() }
        }
    }

    private fun fail(reason: String) {
        stopEngine()
        publish(current.copy(playing = false, buffering = false, advancing = false, error = reason))
    }

    private fun stopEngine() {
        generation++
        clock?.cancel()
        load?.cancel()
        load = null
        loaded = false
        val active = engine ?: return
        try {
            active.unload()
        } catch (_: IllegalStateException) {
            engine = null
            active.close()
        }
    }

    // Save the final hardware position between regular samples, even on a rapid skip or exit.
    // A disconnected output must not prevent moving to the next track or closing the app.
    private fun finishTrack() {
        if (loaded && current.playing) {
            try {
                engine?.let { sample(it) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: IllegalStateException) {
                // Keep the last confirmed frame.
            }
        }
        checkpoint()
    }

    private fun checkpoint() {
        if (index >= 0) save(current, elapsed)
        elapsed = 0L
    }

    private fun assign(
        songs: List<Song>,
        at: Int,
        position: Long,
        replacing: Boolean = false,
    ) {
        val song = songs[at]
        publish(
            current.copy(
                id = song.id,
                queue = songs.map { it.id },
                currentIndex = at,
                position = position,
                duration = if (loaded && !replacing) current.duration else song.duration,
                playing = !replacing && current.playing,
                buffering = replacing || current.buffering,
                advancing = !replacing && current.advancing,
                queueRevision = current.queueRevision + 1,
                error = if (replacing) null else current.error,
            ),
            songs,
        )
        reorder()
    }

    private fun reorder() {
        order =
            if (current.shuffle) {
                balancedShuffle(tracks.map { ShuffleTrack(it.id, it.artist, it.album) }, index, emptyList())
            } else {
                IntArray(tracks.size) { it }
            }
    }

    fun restore(
        saved: PlaybackSnapshot,
        songs: List<Song>,
    ) = command {
        if (tracks.isNotEmpty()) return@command
        val (available, cursor) = saved.restore(songs)
        if (available.isEmpty()) return@command
        val mode = PlayMode.from(saved.shuffle, saved.repeat)
        publish(current.copy(repeat = mode.repeat, shuffle = mode.shuffle))
        assign(available, cursor.first, cursor.second)
    }

    override fun play(
        songs: List<Song>,
        index: Int,
    ) = replaceQueue(songs, index, null)

    fun replaceQueue(
        songs: List<Song>,
        index: Int,
        expected: PlaybackState?,
    ) = command {
        if (index !in songs.indices) return@command
        if (expected != null && !expected.sameSelection(current)) {
            publish(current.copy(error = desktopText("buttons.changed")))
            return@command
        }
        finishTrack()
        assign(songs.toList(), index, 0, replacing = true)
        select(index, 0L)
    }

    fun acceptHandoff(plan: HandoffPlan) =
        command {
            val songs = tracks
            val target = if (plan.action == HandoffAction.Select) songs.getOrNull(plan.index) else plan.song
            // The queue may have changed since the confirmation on the UI thread.
            if (!plan.current(current, target)) {
                publish(current.copy(error = desktopText("handoff.stale")))
                return@command
            }
            finishTrack()
            when (plan.action) {
                HandoffAction.Start, HandoffAction.Replace -> assign(listOf(plan.song), 0, plan.positionMs, replacing = true)
                HandoffAction.Append -> assign(songs + plan.song, plan.index, plan.positionMs, replacing = true)
                HandoffAction.Select -> Unit
            }
            select(plan.index, plan.positionMs)
        }

    private fun select(
        at: Int,
        position: Long,
    ) {
        val song = tracks.getOrNull(at) ?: return
        stopEngine()
        inverse.value = null
        val ticket = generation
        publish(
            current.copy(
                id = song.id,
                currentIndex = at,
                position = position,
                playing = false,
                buffering = true,
                advancing = false,
                duration = song.duration,
                error = null,
            ),
        )
        load =
            scope.launch(loads) {
                safely {
                    val path = withContext(Dispatchers.IO) { resolve(song) }
                    ensureActive()
                    if (ticket != generation) return@safely
                    val audio =
                        engine ?: createEngine().also {
                            engine = it
                            it.output(selectedDevice.value)
                        }
                    audio.open(path, song.end)
                    audio.setVolume(gain)
                    val duration = song.end?.minus(song.start) ?: (audio.durationMs() - song.start).takeIf { it > 0 } ?: song.duration
                    val target = clamp(position, duration)
                    if (target + song.start > 0) audio.seek(target + song.start)
                    loaded = true
                    publish(current.copy(duration = duration, position = target, buffering = false))
                    start(audio)
                    checkpoint()
                }
            }
    }

    private fun start(audio: AudioEngine) {
        audio.play()
        publish(current.copy(playing = true, error = null))
        clock?.cancel()
        clock =
            scope.launch {
                while (isActive && current.playing) {
                    delay(200)
                    safely {
                        sample(audio)
                        if (audio.ended()) advance(1, automatic = true)
                    }
                }
            }
    }

    private fun sample(audio: AudioEngine) {
        val song = tracks.getOrNull(index) ?: return
        val now = (audio.positionMs() - song.start).coerceAtLeast(0)
        // Only advance while the hardware clock moves. An explicit seek resets the reference below.
        val delta = (now - current.position).coerceAtLeast(0)
        elapsed += delta
        publish(current.copy(position = now, advancing = delta > 0 && audio.isPlaying()))
        if (elapsed >= 15_000) checkpoint()
    }

    override fun toggle() = command { if (current.playing || current.buffering) pauseNow() else resumeNow() }

    override fun resume() = command { resumeNow() }

    override fun pause() = command { pauseNow() }

    private fun pauseNow() {
        if (current.buffering) stopEngine()
        if (current.playing) {
            clock?.cancel()
            engine?.let {
                it.pause()
                sample(it)
            }
        }
        publish(current.copy(playing = false, buffering = false, advancing = false))
        checkpoint()
    }

    private fun resumeNow() {
        if (current.playing || current.buffering || index < 0) return
        val audio = engine
        when {
            !loaded || audio == null -> select(index, current.position)
            audio.ended() -> advance(1, automatic = true)
            else -> start(audio)
        }
    }

    override fun currentPosition(expectedId: String?) = current.position.takeIf { current.id == expectedId } ?: 0L

    private fun clamp(
        position: Long,
        duration: Long,
    ): Long = if (duration > 0) position.coerceIn(0, duration - 1) else position.coerceAtLeast(0)

    override fun seek(ms: Long) = seekAt(ms, current)

    fun seekAt(
        ms: Long,
        target: PlaybackState,
    ) = command {
        if (index < 0 || target.id != current.id || target.queueRevision != current.queueRevision || target.currentIndex != index || current.buffering) return@command
        seekNow(ms)
    }

    private fun seekNow(ms: Long) {
        val position = clamp(ms, current.duration)
        if (loaded) {
            engine?.let {
                if (current.playing) sample(it)
                it.seek(tracks[index].start + position)
            }
        }
        publish(current.copy(position = position, advancing = false))
        checkpoint()
    }

    fun switchOutput(device: OutputDevice?) =
        command {
            try {
                engine?.output(device)
                selectedDevice.value = device
                if (loaded) publish(current.copy(error = null))
            } catch (_: OutputUnavailable) {
                // The previous device still owns playback, so don't tear down the decoder.
                publish(current.copy(error = desktopText("audio.unavailable")))
            }
        }

    fun volume(value: Float) =
        command {
            gain = value.coerceIn(0f, 1f)
            engine?.setVolume(gain)
        }

    override fun next() = command { advance(1) }

    override fun previous() = command { previousNow() }

    private fun previousNow() {
        if (current.position > 3000) {
            finishTrack()
            select(index, 0)
        } else {
            advance(-1)
        }
    }

    internal fun systemCommand(request: MediaRequest) =
        command {
            if (index < 0 || request.track.index != index || request.track.revision != current.queueRevision) return@command
            when (request.command) {
                MediaCommand.Play -> resumeNow()
                MediaCommand.Pause -> pauseNow()
                MediaCommand.Previous -> previousNow()
                MediaCommand.Next -> advance(1)
                MediaCommand.Seek -> if (!current.buffering && current.duration > 0) seekNow(request.position)
            }
        }

    private fun advance(
        step: Int,
        automatic: Boolean = false,
    ) {
        if (order.isEmpty()) return
        if (automatic) checkpoint() else finishTrack()
        val repeat = automatic && current.repeat == PlayMode.One.repeat
        val target = if (repeat) index else order[(order.indexOf(index) + step).mod(order.size)]
        select(target, 0)
    }

    override fun mode(mode: PlayMode) =
        command {
            publish(current.copy(repeat = mode.repeat, shuffle = mode.shuffle))
            reorder()
            checkpoint()
        }

    override fun jump(index: Int) = jumpAt(index, current.queueRevision)

    fun jumpAt(
        at: Int,
        revision: Long,
    ) = command {
        if (at !in tracks.indices || revision != current.queueRevision) return@command
        finishTrack()
        select(at, 0)
    }

    fun edit(
        at: Int,
        next: Boolean,
        expected: PlaybackState,
    ) = command {
        if (!expected.sameSelection(current)) return@command
        val song = tracks.getOrNull(at) ?: return@command
        val destination = if (next) current.playNextDestination(at) ?: return@command else null
        applyEdit(QueueChange(song, at, destination))
    }

    fun move(
        from: Int,
        to: Int,
        expected: PlaybackState,
    ) = command {
        if (!expected.sameSelection(current)) return@command
        val song = tracks.getOrNull(from) ?: return@command
        applyEdit(QueueChange(song, from, to))
    }

    suspend fun enqueue(
        song: Song,
        next: Boolean,
        expected: PlaybackState,
    ): String? =
        withContext(thread) {
            if (closing.get() || clearing || !expected.sameSelection(current)) return@withContext desktopText("queue.changed")
            current.enqueueProblem(song, next)?.let { return@withContext it }
            if (tracks.any { it.neteaseId != null }) return@withContext desktopText("queue.local")
            applyEdit(QueueChange(song, null, if (next) index + 1 else tracks.size))
            null
        }

    private fun applyEdit(
        change: QueueChange,
        undoing: Boolean = false,
    ) {
        val edited = change.applyTo(tracks, index, undoing && !loaded && !current.buffering) ?: return
        inverse.value = if (undoing) null else change.inverse()
        if (edited.songs.isEmpty()) {
            resetQueue()
            save(current, 0)
        } else {
            assign(edited.songs, edited.index, current.position)
            checkpoint()
        }
    }

    fun undoEdit(expectedRevision: Long = current.queueRevision) =
        command {
            if (expectedRevision == current.queueRevision) inverse.value?.let { applyEdit(it, undoing = true) }
        }

    // Reconcile against the latest completed scan. Keep duplicate occurrences and online rows,
    // but never let undo, a pending load or a changed CUE boundary reopen a forgotten track.
    fun reconcile(lookup: (String) -> Song?) =
        command {
            fun resolveTrack(song: Song): Song? = if (song.neteaseId != null) song else lookup(song.id)
            if (inverse.value?.song?.let { resolveTrack(it) != it } == true) inverse.value = null
            val original = tracks
            val active = original.getOrNull(index) ?: return@command
            if (original.all { resolveTrack(it) == it }) return@command
            val selected = resolveTrack(active)
            val keep = selected != null && selected.uri == active.uri && selected.start == active.start && selected.end == active.end
            val before = original.subList(0, index).count { resolveTrack(it) != null }
            val remaining = original.mapNotNull(::resolveTrack)
            inverse.value = null
            if (!keep) {
                finishTrack()
                stopEngine()
                publish(current.copy(playing = false, buffering = false, advancing = false, error = null))
            }
            if (remaining.isEmpty()) {
                resetQueue()
                save(current, 0)
            } else {
                assign(remaining, before.coerceAtMost(remaining.lastIndex), if (keep) current.position else 0)
                checkpoint()
            }
        }

    private fun resetQueue() {
        order = intArrayOf()
        inverse.value = null
        publish(
            PlaybackState(connected = true, queueRevision = current.queueRevision + 1, shuffle = current.shuffle, repeat = current.repeat),
            emptyList(),
        )
    }

    suspend fun clear() = clearQueue(cloudOnly = false)

    suspend fun clearCloud() = clearQueue(cloudOnly = true)

    private suspend fun clearQueue(cloudOnly: Boolean) =
        withContext(thread + NonCancellable) {
            clearing = true
            try {
                if (!cloudOnly || tracks.any { it.neteaseId != null }) {
                    finishTrack()
                    stopEngine()
                    resetQueue()
                } else if (inverse.value?.song?.neteaseId != null) {
                    inverse.value = null
                }
                // A local track already selected after a cloud request must continue playing.
                loads.children
                    .filter { it !== load }
                    .toList()
                    .forEach { it.cancelAndJoin() }
            } finally {
                clearing = false
            }
        }

    suspend fun shutdown() {
        if (!closing.compareAndSet(false, true)) return
        withContext(NonCancellable) {
            try {
                withContext(thread) {
                    finishTrack()
                    stopEngine()
                    loads.cancelAndJoin()
                    runCatching { engine?.close() }.getOrNull()
                }
            } finally {
                scope.coroutineContext.job.cancelAndJoin()
                thread.close()
            }
        }
    }
}
