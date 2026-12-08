package com.longzhousz.ami.ui

import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GlassMenuGeometryTest {
    private val window = IntSize(360, 800)
    private val list = IntSize(180, 240)

    @Test fun menusOpenFromTheTriggerAndFlipAtTheWindowEdges() {
        val start = IntRect(8, 100, 106, 148)
        val below = placeGlassMenu(start, window, list, 12, false)
        assertFalse(below.above)
        assertEquals(IntRect(8, 160, 188, 400), below.menu)
        val end = IntRect(273, 730, 345, 778)
        val above = placeGlassMenu(end, window, list, 12, true)
        assertTrue(above.above)
        assertEquals(IntRect(165, 478, 345, 718), above.menu)
        assertEquals(180, placeGlassMenu(end, window, list, 12, false).menu.left)
        for (position in listOf(below, above)) {
            for (selector in listOf(false, true)) {
                assertEquals(position.anchor, position.frame(0f, selector))
                assertEquals(position.menu, position.frame(1f, selector))
            }
            val bridge = position.frame(.75f, true)
            assertTrue(if (position.above) bridge.bottom < position.anchor.top else bridge.top > position.anchor.bottom)
        }
    }

    @Test fun visibleRowsArriveInOrderAndDepartInReverse() {
        val distances = listOf(0f, .5f, 1f)
        assertEquals(listOf(0f, 0f, 0f), distances.map { menuRowReveal(0f, it) })
        val partial = distances.map { menuRowReveal(.5f, it) }
        assertTrue(partial[0] > partial[1] && partial[1] > partial[2])
        assertEquals(listOf(1f, 1f, 1f), distances.map { menuRowReveal(1f, it) })
    }
}
