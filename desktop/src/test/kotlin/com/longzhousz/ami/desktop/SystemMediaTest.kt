package com.longzhousz.ami.desktop

import com.longzhousz.ami.core.Song
import com.longzhousz.ami.playback.PlaybackState
import java.io.IOException
import kotlin.test.*

class SystemMediaTest {
    private val song = Song("id", "private/source", folder = "local", title = "Track", artist = "Artist", album = "Album")
    private val tracks = listOf(song, song)
    private val playing =
        PlaybackState(
            id = "id",
            currentIndex = 0,
            playing = true,
            queue = listOf("id", "id"),
            position = 1440,
            duration = 6120,
            queueRevision = 6,
        )

    private class Device : MediaSession {
        val calls = mutableListOf<Triple<Long, Boolean, Boolean>>()
        var closed = 0

        override fun publish(
            frame: MediaFrame,
            token: Long,
            metadata: Boolean,
            status: Boolean,
        ) {
            calls += Triple(token, metadata, status)
        }

        override fun close() {
            closed++
        }
    }

    @Test
    fun inactiveRestoreDoesNotStealFocusAndSubsecondTicksDoNotRepublishMetadata() {
        val device = Device()
        val publisher = MediaPublisher({ device }, {})
        publisher.use {
            assertEquals(MediaAvailability.Idle, it.accept(mediaFrame(playing.copy(playing = false), tracks)))
            assertTrue(device.calls.isEmpty())
            val frame = assertNotNull(mediaFrame(playing, tracks))
            assertEquals(MediaAvailability.Active, it.accept(frame))
            it.accept(frame.copy(position = 1800))
            it.accept(frame.copy(position = 2200))
            it.accept(frame.copy(position = 2000))
            it.accept(frame.copy(position = 2000, status = 0))
            assertEquals(listOf(Triple(1L, true, true), Triple(1L, false, false), Triple(1L, false, false), Triple(1L, false, true)), device.calls)
            assertEquals(MediaAvailability.Idle, it.accept(null))
        }
        assertEquals(1, device.closed)
    }

    @Test
    fun editingAPausedQueueKeepsTheSessionAndRoutesResumeOnlyToTheNewOccurrence() {
        val device = Device()
        val commands = mutableListOf<MediaRequest>()
        lateinit var events: MediaEvents
        MediaPublisher({
            events = it
            device
        }, commands::add).use { publisher ->
            val original = assertNotNull(mediaFrame(playing, tracks))
            publisher.accept(original)
            publisher.accept(original.copy(status = 0))
            val updated = original.track.copy(index = 1, revision = 7)
            assertEquals(MediaAvailability.Active, publisher.accept(original.copy(track = updated, status = 0)))
            assertEquals(0, device.closed)
            events.invoke(MediaCommand.Play.code, 0, 1)
            events.invoke(MediaCommand.Play.code, 0, 2)
            assertEquals(listOf(MediaRequest(MediaCommand.Play, 0, updated)), commands)
            assertEquals(MediaAvailability.Idle, publisher.accept(null))
            assertEquals(1, device.closed)
            events.invoke(MediaCommand.Play.code, 0, 2)
            assertEquals(1, commands.size)
        }
    }

    @Test
    fun callbacksAreInvalidAfterARepeatedTrackQueueEditOrDisable() {
        val commands = mutableListOf<MediaRequest>()
        lateinit var events: MediaEvents
        MediaPublisher({
            events = it
            Device()
        }, commands::add).use { publisher ->
            val first = assertNotNull(mediaFrame(playing, tracks))
            publisher.accept(first)
            events.invoke(MediaCommand.Pause.code, 0, 1)
            publisher.accept(mediaFrame(playing.copy(currentIndex = 1), tracks))
            events.invoke(MediaCommand.Next.code, 0, 1)
            events.invoke(9999, 0, 2)
            events.invoke(MediaCommand.Seek.code, 4140, 2)
            publisher.accept(mediaFrame(playing.copy(currentIndex = 1, queueRevision = 7), tracks))
            events.invoke(MediaCommand.Play.code, 0, 2)
            publisher.accept(null)
            events.invoke(MediaCommand.Play.code, 0, 3)
            assertEquals(listOf(MediaCommand.Pause, MediaCommand.Seek), commands.map { it.command })
            assertEquals(4140L, commands.last().position)
            assertEquals(1, commands.last().track.index)
        }
    }

    @Test
    fun unavailableComponentsFallBackOnceUntilExplicitReset() {
        var attempts = 0
        MediaPublisher({
            attempts++
            throw IOException()
        }, {}).use { publisher ->
            repeat(3) { assertEquals(MediaAvailability.Unavailable, publisher.accept(mediaFrame(playing, tracks))) }
            assertEquals(1, attempts)
            publisher.accept(null)
            publisher.accept(mediaFrame(playing, tracks))
            assertEquals(2, attempts)
        }
    }

    @Test
    fun projectionOmitsPathsAndRejectsTransientTrackMismatch() {
        assertNull(mediaFrame(playing.copy(id = "another"), tracks))
        assertNull(mediaFrame(playing.copy(currentIndex = -1), tracks))
        val frame = assertNotNull(mediaFrame(playing.copy(position = Long.MAX_VALUE), tracks))
        assertEquals(6120L, frame.position)
        assertFalse(frame.toString().contains(song.uri))
        assertEquals(song.title, frame.track.title)
        assertEquals(0, mediaFrame(playing.copy(duration = 0), tracks)?.position)
    }
}
