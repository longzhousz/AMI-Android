package com.longzhousz.ami.core

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class SharedMusicCoreTest {
    private val track = Song("a", "file:///a", folder = "music/CD1", title = "First", album = "Demo", duration = 10_000, importedAt = 1)

    @Test fun cueParsesFrameOffsetsAndDefaultTitlesAcrossPlatforms() {
        val sheet = Cue.parse("\uFEFFFILE \"disc one.flac\" WAVE\nTRACK 02 AUDIO\nINDEX 01 01:02:37")
        assertEquals(CueTrack("disc one.flac", 2, "Track 02", "", 62_493), sheet.tracks.single())
        assertFailsWith<IllegalArgumentException> { Cue.parse("FILE a.flac WAVE\nTRACK 01 AUDIO\nINDEX 01 00:00:75") }
    }

    @Test fun lrcBoundsOffsetArithmeticAndKeepsUntimedText() {
        val lines = parseLrc("[offset:50]\n[00:02][00:01.1]A\n[${Long.MAX_VALUE}:11]B")
        assertEquals(listOf(1_150L, 2_050L, null), lines.map { it.time })
        assertEquals(listOf("A", "A", "B"), lines.map { it.text })
        assertNull(parseLrc("[offset:${Long.MAX_VALUE}]\n[00:00.01]C").single().time)
        assertEquals(0L, parseLrc("[offset:${Long.MIN_VALUE}]\n[00:01]D").single().time)
        assertEquals(1, Lyrics.active(lines, 2_050))
    }

    @Test fun structuredRowsPreserveProviderTimesAndMalformedMetadataDoesNotReachTheScreen() {
        val raw =
            """
            [offset:+250]
            {"t":1200,"c":[{"tx":"First "},{"tx":"part"}]}
            {"t":333,"c":"bad"}
            [00:00.25]Second
            """.trimIndent()
        assertEquals(listOf(LyricLine(500, "Second"), LyricLine(1200, "First part")), parseLrc(raw))
    }

    @Test fun wordTimingAttachesToOnlyTheMatchingOccurrence() {
        val lines = WordLyrics.enrich(parseLrc("[00:01][00:04]风🌙"), "[4000,1000](4000,500,0)风(4500,500,0)🌙")
        assertEquals(emptyList(), lines.first().words)
        assertEquals(listOf(LyricWord(4000, 4500, 0, 1), LyricWord(4500, 5000, 1, 3)), lines.last().words)
    }

    @Test fun albumGroupingAndSearchPreserveDiscOrderAndNormalizeCompatibilityForms() =
        runTest {
            val next = track.copy(id = "b", folder = "music/disc 2", title = "Ｓｅｃｏｎｄ", disc = 2)
            val album = albumsOf(listOf(next, track)).single()
            assertEquals(listOf(track, next), album.songs)
            val queue = listOf(track, next, track, next)
            val matches = searchQueue(queue.size, "second Demo", offset = 1, limit = 1) { queue[it].searchDocument() }
            assertEquals(QueueMatches(listOf(3), 2, 2), matches)
            val rows = QueueRows(queue.map { it.id }, null)
            assertEquals(12_000L, rows.timing(2) { track }?.remainingMs(8_000))
        }

    @Test fun restoringRepeatedOccurrencesDropsMissingSongsWithoutChangingTheSelectedTrack() {
        val saved = PlaybackSnapshot(listOf("a", "missing", "a"), 2, 50_000)
        val (tracks, selected) = saved.restore(listOf(track))
        assertEquals(listOf(track, track), tracks)
        assertEquals(1 to 9_999L, selected)
        assertEquals(1 to 0L, saved.copy(index = 1).restore(listOf(track)).second)
        assertEquals(9_999L, relativeSeekTarget(5_000, track.duration, Long.MAX_VALUE))
        assertEquals(0L, relativeSeekTarget(5_000, track.duration, Long.MIN_VALUE))
    }

    @Test fun jsonNumbersRequireIntegerValuesWithinBounds() {
        assertEquals(3, jsonInt(3L, 0..3))
        assertEquals(3L, jsonLong(3))
        assertNull(jsonInt(Long.MAX_VALUE, Int.MIN_VALUE..Int.MAX_VALUE))
        assertNull(jsonLong(3.0))
        assertNull(jsonLong("3"))
    }
}
