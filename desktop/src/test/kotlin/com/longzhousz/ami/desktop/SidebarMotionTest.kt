package com.longzhousz.ami.desktop

import kotlin.test.*

class SidebarMotionTest {
    @Test
    fun fractionalDpiStopsAndLiftFitTheRail() {
        for (density in listOf(1f, 1.25f, 1.5f, 2f)) {
            for (height in listOf(275, 320, 431, 432, 606, 1350)) {
                val pixels = (height * density).toInt()
                val stops = NavStops(pixels, density)
                assertEquals(pixels.toFloat(), stops.offsets.last() + stops.item)
                assertTrue(stops.offsets.zipWithNext().all { (a, b) -> a + stops.item + stops.liftHeight / 2 <= b })
                assertTrue(stops.liftHeight / 2 + stops.endTravel <= 10 * density)
                assertTrue(stops.liftWidth(50 * density) < stops.liftWidth(158 * density))
                assertTrue(stops.liftWidth(158 * density) <= 16 * density)
                for (page in Page.entries) {
                    val top = stops.offsets[page.ordinal]
                    assertEquals(top.toInt().toFloat(), top)
                    assertEquals(page, stops.hit(top + stops.item / 2))
                    assertEquals(page, stops.destination(top))
                }
            }
        }
    }

    @Test
    fun tapStaysNativeAndFastReversalTracksTheLastPointerWithoutChangingSelection() {
        val stops = NavStops(860, 1.25f)
        val motion = SidebarMotion(stops, Page.Library)
        val first = stops.item / 2
        val last = stops.offsets.last() + first
        assertTrue(motion.begin(last))
        assertEquals(Page.Settings, motion.preview)
        assertFalse(motion.move(last - 1f, 3f))
        assertNull(motion.finish(commit = true))

        assertTrue(motion.begin(first))
        val initial = motion.spring
        assertTrue(motion.move(last, 3f))
        assertEquals(Page.Settings, motion.preview)
        assertTrue(motion.move(first + 1f, 3f))
        assertEquals(1f, motion.top)
        assertEquals(Page.Library, motion.preview)
        assertSame(initial, motion.spring)
        assertTrue(motion.move(last - 2f, 3f))
        val released = motion.top
        assertEquals(Page.Settings, motion.finish(commit = true))
        assertEquals(released, motion.top)
        assertFalse(motion.carrying)
        assertNull(motion.pressed)
    }

    @Test
    fun cancellationAndEmptySpaceNeverNavigate() {
        val stops = NavStops(1600, 1f)
        val motion = SidebarMotion(stops, Page.Albums)
        assertFalse(motion.begin(1100f))
        assertTrue(motion.begin(20f))
        motion.move(1100f, 3f)
        assertNull(motion.preview)
        assertNull(motion.finish(commit = true))

        assertTrue(motion.begin(20f))
        motion.move(2000f, 3f)
        assertEquals(Page.Settings, motion.preview)
        assertTrue(motion.top > stops.offsets.last() && motion.top <= stops.offsets.last() + stops.endTravel)
        motion.move(-500f, 3f)
        assertTrue(motion.top in -stops.endTravel..0f)
        val canceled = motion.top
        assertNull(motion.finish(commit = false))
        assertEquals(canceled, motion.top)
        assertNull(motion.preview)
    }
}
