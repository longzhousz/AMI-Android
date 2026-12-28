package com.longzhousz.ami.desktop

import org.junit.Assume.assumeFalse
import java.awt.Font
import java.awt.GraphicsEnvironment
import java.awt.MenuItem
import kotlin.test.*

class MediaTrayTest {
    @Test
    fun selectsPhysicalFontCoveringAllActionsIncludingChangingLyricsLabels() {
        val logical = ProbeFont(Font.DIALOG)
        val partial = ProbeFont("Partial", "透")
        val complete = ProbeFont("Full")
        assertSame(complete, trayFont(14, sequenceOf(logical, partial, complete)))
        val labels = complete.probe
        for (action in listOf("main", "mini", "playback", "open", "close", "lock", "unlock", "reset", "quit")) {
            assertContains(labels, desktopText("floating.$action"))
        }
        assertContains(labels, desktopText("player.upcoming"))
        assertContains(labels, "退出 AMI")
    }

    @Test
    fun missingChineseFontsPreserveSystemMenuSize() {
        val fallback = trayFont(16, sequenceOf(ProbeFont("Latin", "播放")))
        assertEquals(Font.DIALOG, fallback.family)
        assertEquals(16, fallback.size)
    }

    @Test
    fun insertedAndUpdatedItemsUseTheSameMenuFont() {
        assumeFalse(GraphicsEnvironment.isHeadless())
        val font = trayFont(14)
        val menu = TrayPopup(font)
        menu.add(MenuItem(desktopText("floating.open")))
        menu.add(MenuItem(desktopText("floating.quit")))
        menu.getItem(0).label = desktopText("floating.close")
        menu.insert(MenuItem(desktopText("floating.lock")), 1)
        assertEquals(3, menu.itemCount)
        repeat(menu.itemCount) { assertEquals(font, menu.getItem(it).font) }
    }

    private class ProbeFont(
        private val face: String,
        private val missing: String = "",
    ) : Font(face, Font.PLAIN, 14) {
        var probe = ""

        override fun getFamily(): String = face

        override fun canDisplayUpTo(str: String): Int {
            probe = str
            return if (missing.isEmpty()) -1 else str.indexOf(missing)
        }
    }
}
