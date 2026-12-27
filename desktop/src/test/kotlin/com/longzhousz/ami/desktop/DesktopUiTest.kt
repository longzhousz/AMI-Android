package com.longzhousz.ami.desktop

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import com.longzhousz.ami.core.LyricWord
import com.longzhousz.ami.core.Song
import kotlin.test.*

class DesktopUiTest {
    @Test
    fun lensesCompileAndBackdropRendersRealAndMissingCovers() {
        assertNotNull(lensEffect)
        val icon = iconBitmap()
        val dim = makeBackdrop(null, false)
        val vivid = makeBackdrop(Cover("image", icon, Color.Cyan), true)
        assertEquals(dim.width, vivid.width)
        assertEquals(dim.height, vivid.height)
        val pixels = vivid.toPixelMap()
        assertEquals(1f, pixels[15, 15].alpha)
        assertNotEquals(pixels[15, 15], pixels[200, 120])
        assertNotEquals(pixels[15, 15], dim.toPixelMap()[15, 15])
    }

    @Test
    fun smallWindowsAndFractionalScalesKeepAllTargetsReachable() {
        for (scale in listOf(1f, 1.25f, 1.5f, 2f)) {
            for (height in listOf(275, 333, 436, 589, 1100)) {
                val pixels = (height * scale).toInt()
                val stops = NavStops(pixels, scale)
                assertTrue(stops.item >= 30 * scale)
                assertTrue(stops.offsets.zipWithNext().all { (y, next) -> next >= y + stops.item })
                for (page in Page.entries) {
                    assertEquals(page, stops.closest(stops.offsets[page.ordinal]))
                }
                assertEquals(0f, stops.clamp(-9999f))
                assertEquals(pixels - stops.item, stops.clamp(9999f))
            }
        }
    }

    @Test
    fun dragUsesTheThumbCenterAndStaysInRangeOffTheWindow() {
        assertEquals(0f, scrubPosition(-20f, 220, 10f))
        assertEquals(.5f, scrubPosition(110f, 220, 10f))
        assertEquals(1f, scrubPosition(248f, 220, 10f))
        assertTrue(scrubPosition(0f, 0, 10f).isFinite())
    }

    @Test
    fun wordHighlightUsesRealTimesAndHandlesZeroLengthSyllables() {
        val word = LyricWord(1200L, 1650L, 0, 1)
        assertEquals(0f, word.progressAt(1199))
        assertEquals(.5f, word.progressAt(1425))
        assertEquals(1f, word.progressAt(1750))
        assertEquals(1f, word.copy(end = word.start).progressAt(1200))
    }

    @Test
    fun displaySortingIsStableReversibleAndDoesNotChangePlaylistOccurrences() {
        val a = Song("a", "a", title = "Sun", folder = "", album = "A", duration = 2400, artist = "Z")
        val b = a.copy(id = "b", title = "Moon", album = "B", duration = 1500, artist = "N")
        val c = a.copy(id = "c", title = "Stars", artist = "C")
        val tracks = listOf(a, b, c, a)
        val byTime = null.cycle(TrackField.Duration)
        assertEquals(listOf(b, a, c, a), byTime?.apply(tracks))
        val descending = byTime.cycle(TrackField.Duration)
        assertEquals(listOf(a, c, a, b), descending?.apply(tracks))
        assertNull(descending.cycle(TrackField.Duration))
        assertEquals(listOf(b, c, a, a), descending.cycle(TrackField.Title)?.apply(tracks))
        assertEquals(listOf(c, b, a, a), TrackOrder(TrackField.Artist).apply(tracks))
        assertEquals(listOf(a, c, a, b), TrackOrder(TrackField.Album).apply(tracks))
        assertEquals(listOf(a, b, c, a), tracks)
    }

    @Test
    fun thumbnailsShareCueImagesInvalidateOnScanAndDoNotRetainOnlineMetadata() {
        val cache = ThumbnailCache(2)
        val song = Song("id", "source", folder = "", title = "test", lyricsVersion = "v1")
        var count = 0

        fun read(track: Song) =
            cache.get(track) {
                count++
                null
            }
        read(song)
        read(song.copy(id = "cue2"))
        assertEquals(1, count)
        read(song.copy(lyricsVersion = "v2"))
        read(song.copy(uri = "second"))
        read(song)
        assertEquals(4, count)
        repeat(2) { read(song.copy(neteaseId = "1")) }
        assertEquals(6, count)
    }
}
