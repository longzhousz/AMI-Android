package com.longzhousz.ami.desktop

import com.longzhousz.ami.core.PlaybackSnapshot
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import kotlin.test.*

class ContinuityTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test
    fun editingOtherOccurrencesKeepsLyricsButChangingTheSidecarReloadsThem() =
        runBlocking(Dispatchers.Main) {
            val home = temporary.newFolder()
            val music = temporary.newFolder()
            val lyrics = music.resolve("River.lrc")
            withContext(Dispatchers.IO) {
                music.silence("River")
                music.silence("Hill")
                lyrics.writeText("[00:00.00]River\n[00:01.00]River 2")
                Library(home).use { it.scan(music) }
            }
            val model = DesktopModel(home)
            val player = model.player
            try {
                withTimeout(20_000) {
                    while (model.busy) delay(10)
                    val songs = model.data.songs
                    val river = songs.single { it.title == "River" }
                    val hill = songs.single { it.title == "Hill" }
                    val ids = List(12_000) { if (it % 2 == 0) river.id else hill.id }
                    player.restore(PlaybackSnapshot(ids, 6100, 1600), songs)
                    while (model.lyrics.isEmpty()) delay(10)
                    val initial = model.lyrics
                    assertEquals("River", initial.first().text)
                    val observations = CoroutineScope(coroutineContext + Dispatchers.Unconfined)
                    // Eager observation exposes intermediate values even if a busy UI might conflate them.
                    val frames = mediaFrames(player, flowOf(true)).produceIn(observations)
                    try {
                        assertEquals(6100, frames.receive()?.track?.index)
                        repeat(12) { i ->
                            val before = player.state.value
                            if (i % 2 == 0) player.move(0, ids.lastIndex, before) else player.undoEdit(before.queueRevision)
                            val next = assertNotNull(frames.receive())
                            assertEquals(before.queueRevision + 1, next.track.revision)
                            assertEquals(if (i % 2 == 0) 6099 else 6100, next.track.index)
                            assertEquals(river.title, next.track.title)
                            assertEquals(1600L, next.position)
                            player.state.first { it.queueRevision == next.track.revision }
                            assertSame(initial, model.lyrics)
                        }
                        withContext(Dispatchers.IO) { lyrics.writeText("[00:00.00]Updated") }
                        model.refresh()
                        while (model.busy || model.lyrics.firstOrNull()?.text != "Updated") delay(10)
                        assertEquals(6100, frames.receive()?.track?.index)
                        assertEquals(1600L, player.state.value.position)
                        player.clear()
                        assertNull(frames.receive())
                        while (model.active != null) delay(10)
                        assertTrue(model.lyrics.isEmpty())
                    } finally {
                        frames.cancel()
                    }
                }
            } finally {
                model.shutdown()
            }
        }
}
