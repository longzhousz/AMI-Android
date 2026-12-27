package com.longzhousz.ami.core

import com.longzhousz.ami.playback.PlaybackState
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlin.test.*

class HandoffTest {
    private val desktop = Song("a", "D:/Private/Music.flac", folder = "Home", title = "Test Mix", artist = "Name", duration = 195_040, start = 523_000, end = 718_040)
    private val android = desktop.copy(id = "b", uri = "content://private/id", title = "  ＴＥＳＴ   mix ", artist = "NAME", album = "another", duration = 194_501)
    private val connected = PlaybackState(connected = true)
    private val fixed = "AMI1-4NCE-DX34-SSGF-0063-000M-21EC"

    @Test
    fun pastedInputIsLocalEvenWithConversationalTextOrCompactFormatting() {
        val compact = fixed.replace("-", "").lowercase()
        assertEquals(fixed, Handoff.request("帮我接力 $fixed。")?.code)
        assertEquals(compact, Handoff.request(compact)?.code)
        assertTrue(Handoff.request("请打开接力播放")?.code.isNullOrEmpty())
        assertNull(Handoff.request("播放下一首"))
        assertNotNull(Handoff.request(fixed.dropLast(2)))
        assertFalse(Handoff.request(fixed).toString().contains(fixed))
    }

    @Test
    fun editingCancelsAPreviewAndOnlyOneExplicitConfirmationCanConsumeIt() =
        runTest {
            val songs = listOf(android)
            val reader = HandoffReader(this)
            reader.edit(fixed)
            reader.preview(songs, connected)
            reader.edit("wrong")
            assertEquals(HandoffInput("wrong"), reader.input.value)
            assertFalse(reader.confirm(songs) { error("old search") })
            reader.edit(fixed)
            reader.preview(songs, connected)
            reader.input.first { !it.searching }
            assertFalse(reader.confirm(listOf(android)) { error("catalog changed") })
            assertTrue(reader.input.value.stale)
            reader.preview(songs, connected)
            reader.input.first { !it.searching }
            assertFalse(reader.confirm(songs) { false })
            assertTrue(reader.input.value.stale)
            reader.preview(songs, connected)
            reader.input.first { !it.searching }
            assertTrue(reader.confirm(songs) { it.song.id == android.id })
            assertEquals(HandoffInput(), reader.input.value)
            assertFalse(reader.confirm(songs) { error("duplicate") })
        }

    @Test
    fun knownCodeIsIdenticalAcrossPlatformsAndRelativeToCueStart() =
        runTest {
            assertEquals(fixed, Handoff.code(desktop, 64_299))
            assertEquals(fixed, Handoff.code(android, 64_200))
            val entered =
                fixed
                    .lowercase()
                    .replace("-", " ")
                    .replace('0', 'o')
                    .replace("21ec", "2lec")
            val plan = assertIs<HandoffPlan>(Handoff.match(entered, listOf(android), connected))
            assertEquals(64_200L, plan.positionMs)
            assertSame(android, plan.song)
            assertEquals(HandoffAction.Start, plan.action)
            assertTrue(plan.current(connected, android))
        }

    @Test
    fun noMatchOrAmbiguousNeverGuessesAnAlbumOrStreamingSource() =
        runTest {
            val second = android.copy(id = "other")
            assertEquals(HandoffMatch.Ambiguous, Handoff.match(fixed, listOf(android, second), connected))
            val stranger = second.copy(artist = "Other artist")
            val live = second.copy(duration = 199_000)
            val online = second.copy(id = "netease:3", uri = "ami-cloud://song/3", neteaseId = "3")
            assertEquals(HandoffMatch.Missing, Handoff.match(fixed, listOf(stranger, live, online), connected))
            assertNull(Handoff.code(online, 0))
            assertNull(Handoff.code(second.copy(uri = "https://example.invalid"), 0))
        }

    @Test
    fun rejectsTyposUnsupportedVersionsAndInvalidBounds() =
        runTest {
            for (value in listOf("", fixed.dropLast(1), fixed.replace("4NCE", "4NCD"), fixed.replace("AMI1", "AMI2"), "X".repeat(1000), fixed + "?", fixed.replace("DX", "◆X"))) {
                assertEquals(HandoffMatch.Invalid, Handoff.match(value, listOf(android), connected))
            }
            assertNull(Handoff.code(desktop, -1))
            assertNull(Handoff.code(desktop, desktop.duration))
            assertNull(Handoff.code(desktop.copy(duration = 0), 1))
            assertNull(Handoff.code(desktop.copy(duration = Long.MAX_VALUE), 3450))
            val long = desktop.copy(duration = 604_800_000)
            val code = assertNotNull(Handoff.code(long, long.duration - 1))
            assertEquals(long.duration - 100, assertIs<HandoffPlan>(Handoff.match(code, listOf(long), connected)).positionMs)
        }

    @Test
    fun preservesRepeatedQueueOccurrenceAndGuardsThePreviewAtConfirmation() =
        runTest {
            val state = connected.copy(queue = listOf("b", "c", "b"), id = "b", currentIndex = 2, queueRevision = 7)
            val plan = assertIs<HandoffPlan>(Handoff.match(fixed, listOf(android), state))
            assertEquals(HandoffAction.Select, plan.action)
            assertEquals(2, plan.index)
            assertTrue(plan.current(state.copy(position = 28_000), android))
            assertFalse(plan.current(state.copy(currentIndex = 0), android))
            assertFalse(plan.current(state.copy(queueRevision = 8), android))
            assertFalse(plan.current(state.copy(queue = listOf("b")), android))
            assertFalse(plan.current(state.copy(connected = false), android))
            assertFalse(plan.current(state, null))
            assertFalse(plan.current(state, android.copy(start = 0)))
            assertFalse(plan.current(state, android.copy(uri = "new local path")))
        }

    @Test
    fun appendsToLocalButExplainsReplacementOfAnAccountQueue() =
        runTest {
            val state = connected.copy(queue = listOf("a", "c"), id = "c", currentIndex = 1)
            val append = assertIs<HandoffPlan>(Handoff.match(fixed, listOf(android), state))
            assertEquals(HandoffAction.Append, append.action)
            assertEquals(2, append.index)
            val online = state.copy(queue = listOf("b", "netease:1"), id = "netease:1")
            val replace = assertIs<HandoffPlan>(Handoff.match(fixed, listOf(android), online))
            assertEquals(HandoffAction.Replace, replace.action)
            assertEquals(0, replace.index)
            val end = assertNotNull(Handoff.code(desktop, 195_001))
            val short = android.copy(duration = 193_001)
            assertEquals(short.duration - 1, assertIs<HandoffPlan>(Handoff.match(end, listOf(short), state)).positionMs)
        }
}
