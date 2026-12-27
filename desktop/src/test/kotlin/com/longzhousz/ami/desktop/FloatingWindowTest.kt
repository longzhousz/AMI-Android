package com.longzhousz.ami.desktop

import com.longzhousz.ami.core.LyricLine
import com.longzhousz.ami.core.Song
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.awt.Rectangle
import kotlin.test.*

class FloatingWindowTest {
    @get:Rule
    val temporary = TemporaryFolder()

    @Test
    fun negativeOriginsAndDisconnectedDisplaysHonorTheWorkArea() {
        val primary = Rectangle(0, 40, 1366, 728)
        val left = Rectangle(-1920, -120, 1920, 1040)
        val screens = listOf(primary, left)
        val onLeft = WindowAnchor(-900, 233)
        assertEquals(Rectangle(-900, 233, 508, 124), floatingBounds(screens, onLeft, 508, 124, false))
        assertEquals(Rectangle(846, 52, 508, 124), floatingBounds(listOf(primary), onLeft, 508, 124, false))
        val clipped = floatingBounds(screens, WindowAnchor(-140, 890), 508, 124, false)
        assertTrue(left.contains(clipped))
        val mini = floatingBounds(screens, null, 508, 124, false)
        val captions = floatingBounds(screens, null, 850, 151, true)
        assertTrue(primary.contains(mini))
        assertTrue(primary.contains(captions))
        assertEquals(primary.centerX, captions.centerX)
        assertFalse(captions.intersects(mini))
        assertEquals(12, primary.y + primary.height - captions.y - captions.height)
        assertEquals(Rectangle(0, 0, 400, 141), floatingBounds(listOf(Rectangle(400, 141)), null, 850, 151, true))
    }

    @Test
    fun oldOptionsReadWithDefaultsAndNeverPersistLockOrVisibility() {
        val home = temporary.newFolder()
        val file = home.resolve("desktop.json")
        file.writeText("""{"gain":0.75,"muted":true}""")
        val old = DesktopOptions.read(home)
        assertEquals(DesktopOptions(.75f, true), old)
        val next = old.copy(pinned = false, captionSize = 38, secondLine = false, miniAnchor = WindowAnchor(-1240, 20), lyricsAnchor = WindowAnchor(75, 152))
        next.write(home)
        assertEquals(next, DesktopOptions.read(home))
        assertFalse(file.readText().contains("locked", true))
        file.writeText("""{"captionSize":900,"lyricsAnchor":{"x":999999,"y":12}}""")
        val invalid = DesktopOptions.read(home)
        assertNull(invalid.lyricsAnchor)
        assertEquals(40, invalid.captionSize)
    }

    @Test
    fun desktopCaptionUsesTranslationOrNextTimedLineWithoutInventingTimes() {
        val song = Song("id", "source", folder = "", title = "Demo", artist = "Artist")
        val lines = listOf(LyricLine(400, "one"), LyricLine(800, "two"), LyricLine(null, "credit"))
        assertEquals(Caption("Demo", "Artist"), captionAt(song, emptyList(), null, -1))
        assertEquals(Caption("Demo", "one"), captionAt(song, lines, null, -1))
        assertEquals(Caption("one", "translation"), captionAt(song, lines, listOf("translation"), 0))
        assertEquals(Caption("one", "two"), captionAt(song, lines, listOf(" "), 0))
        assertEquals(Caption("two", "Artist"), captionAt(song, lines, null, 1))
    }
}
