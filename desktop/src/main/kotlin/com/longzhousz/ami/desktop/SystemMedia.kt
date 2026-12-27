package com.longzhousz.ami.desktop

import com.longzhousz.ami.core.Song
import com.longzhousz.ami.playback.PlaybackState
import com.sun.jna.Callback
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.WString
import com.sun.jna.ptr.PointerByReference
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import java.io.IOException
import java.lang.ref.Reference
import java.util.concurrent.Executors
import com.sun.jna.Library as NativeLibrary

// A minimal projection only. The bridge cannot see paths, source identifiers,
// playlists, private lyrics, URLs, or credentials.
internal data class MediaTrack(
    val title: String,
    val artist: String,
    val album: String,
    val index: Int,
    val revision: Long,
)

internal data class MediaFrame(
    val track: MediaTrack,
    val status: Int,
    val duration: Long,
    val position: Long,
) {
    fun duplicate(other: MediaFrame): Boolean =
        track == other.track && status == other.status && duration == other.duration &&
            (position == other.position || (status == 1 && position / 1000 == other.position / 1000 && position < other.position))
}

internal fun mediaFrame(
    state: PlaybackState,
    songs: List<Song>,
): MediaFrame? {
    val index = state.currentIndex ?: return null
    val song = songs.getOrNull(index)?.takeIf { it.id == state.id } ?: return null
    val track = MediaTrack(song.title, song.artist, song.album, index, state.queueRevision)
    val status =
        when {
            state.buffering -> 2
            state.playing -> 1
            else -> 0
        }
    val duration = state.duration.coerceIn(0, 604_800_000)
    return MediaFrame(track, status, duration, state.position.coerceIn(0, duration))
}

internal enum class MediaCommand(
    val code: Int,
) {
    Play(1),
    Pause(2),
    Previous(3),
    Next(4),
    Seek(5),
}

internal data class MediaRequest(
    val command: MediaCommand,
    val position: Long,
    val track: MediaTrack,
)

internal fun interface MediaEvents : Callback {
    fun invoke(
        command: Int,
        position: Long,
        token: Long,
    )
}

internal interface MediaSession : AutoCloseable {
    fun publish(
        frame: MediaFrame,
        token: Long,
        metadata: Boolean,
        status: Boolean,
    )
}

internal enum class MediaAvailability { Idle, Active, Unavailable }

/** One owner mutates the session. Native callbacks only read the last accepted target. */
internal class MediaPublisher(
    private val create: (MediaEvents) -> MediaSession,
    private val dispatch: (MediaRequest) -> Unit,
) : AutoCloseable {
    private var device: MediaSession? = null
    private var last: MediaFrame? = null
    private var token = 0L
    private var unavailable = false

    @Volatile
    private var target: Pair<Long, MediaTrack>? = null
    private val events =
        MediaEvents { code, position, generation ->
            val accepted = target?.takeIf { it.first == generation } ?: return@MediaEvents
            val command = MediaCommand.entries.firstOrNull { it.code == code } ?: return@MediaEvents
            dispatch(MediaRequest(command, position, accepted.second))
        }

    fun accept(frame: MediaFrame?): MediaAvailability {
        if (frame == null) {
            close()
            unavailable = false
            return MediaAvailability.Idle
        }
        if (unavailable) return MediaAvailability.Unavailable
        if (device == null && frame.status != 1) return MediaAvailability.Idle
        val before = last
        if (before?.duplicate(frame) == true) return MediaAvailability.Active
        val metadata = frame.track != before?.track
        if (metadata) {
            target = null
            token++
        }
        try {
            val session = device ?: create(events).also { device = it }
            session.publish(frame, token, metadata, metadata || frame.status != before.status)
        } catch (_: IOException) {
            return failed()
        } catch (_: LinkageError) {
            return failed()
        } catch (_: MediaFailure) {
            return failed()
        }
        last = frame
        if (metadata) target = token to frame.track
        return MediaAvailability.Active
    }

    private fun failed(): MediaAvailability {
        close()
        unavailable = true
        return MediaAvailability.Unavailable
    }

    override fun close() {
        target = null
        last = null
        device?.close()
        device = null
    }
}

private interface MediaLibrary : NativeLibrary {
    fun mediaOpen(
        window: Pointer,
        callback: MediaEvents,
        out: PointerByReference,
    ): Int

    fun mediaUpdate(
        session: Pointer,
        token: Long,
        title: WString?,
        artist: WString?,
        album: WString?,
        status: Int,
        duration: Long,
        position: Long,
    ): Int

    fun mediaClose(session: Pointer): Int
}

internal class MediaFailure(
    val code: Int,
) : IllegalStateException()

private val bridge by lazy {
    // Resolve exclusively from our application resources, never a DLL on PATH.
    val dll = Native.extractFromResourcePath("/windows-x64/AMIMedia.dll", MediaLibrary::class.java.classLoader)
    if (dll.name.endsWith(".tmp")) dll.deleteOnExit()
    Native.load(dll.absolutePath, MediaLibrary::class.java)
}

internal class WindowsSession(
    window: Pointer,
    private val events: MediaEvents,
) : MediaSession {
    private val handle: Pointer

    init {
        val result = PointerByReference()
        val hr = bridge.mediaOpen(window, events, result)
        if (hr < 0) throw MediaFailure(hr)
        handle = checkNotNull(result.value)
    }

    override fun publish(
        frame: MediaFrame,
        token: Long,
        metadata: Boolean,
        status: Boolean,
    ) {
        fun field(text: String): WString? = if (metadata) WString(text.take(1024).replace('\u0000', ' ')) else null
        val hr =
            bridge.mediaUpdate(
                handle,
                token,
                field(frame.track.title),
                field(frame.track.artist),
                field(frame.track.album),
                if (status) frame.status else -1,
                frame.duration,
                frame.position,
            )
        if (hr < 0) throw MediaFailure(hr)
    }

    override fun close() {
        // The native side disconnects and drains callbacks before this reference can be GC'd.
        bridge.mediaClose(handle)
        Reference.reachabilityFence(events)
    }
}

internal suspend fun testMediaSession(window: Pointer) {
    Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { thread ->
        withContext(thread) {
            WindowsSession(window, MediaEvents { _, _, _ -> }).use { session ->
                val example = MediaFrame(MediaTrack("AMI", "Test", "Windows", 0, 1), 1, 2000, 0)
                session.publish(example, 1, metadata = true, status = true)
                session.publish(example.copy(position = 820), 1, metadata = false, status = false)
                session.publish(example.copy(status = 0, position = 1100), 1, metadata = false, status = true)
            }
        }
    }
}

internal fun mediaFrames(
    player: DesktopPlayer,
    enabled: Flow<Boolean>,
): Flow<MediaFrame?> =
    combine(player.playback, enabled) { playback, visible ->
        if (visible) mediaFrame(playback.state, playback.tracks) else null
    }

internal suspend fun serveMedia(
    window: Pointer,
    player: DesktopPlayer,
    enabled: Flow<Boolean>,
    report: (MediaAvailability) -> Unit,
) {
    val executor = Executors.newSingleThreadExecutor { Thread(it, "AMI media controls").apply { isDaemon = true } }
    executor.asCoroutineDispatcher().use { thread ->
        withContext(thread) {
            MediaPublisher({ WindowsSession(window, it) }, player::systemCommand).use { output ->
                mediaFrames(player, enabled).conflate().collect { report(output.accept(it)) }
            }
        }
    }
}
