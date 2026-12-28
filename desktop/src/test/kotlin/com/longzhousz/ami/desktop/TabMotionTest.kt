package com.longzhousz.ami.desktop

import kotlin.test.*

class TabMotionTest {
    @Test
    fun centersAndOvertravelUseMeasuredSlots() {
        for (density in listOf(1f, 1.25f, 1.5f, 2f)) {
            for (count in 2..4) {
                val width = (density * (count * 77 + 1)).toInt()
                val stops = TabStops(width, count, density)
                for (i in 0 until count) {
                    val x = (i + .5f) * stops.slot
                    assertEquals(i, stops.hit(x))
                    assertEquals(i.toFloat(), stops.carry(x), .001f)
                }
                assertTrue(stops.carry(-500f) * stops.slot >= -7f * density - .001f)
                assertTrue((stops.carry(10000f) - count + 1) * stops.slot <= 7f * density + .001f)
            }
        }
    }

    @Test
    fun reversingADragKeepsTheActualPickupPointOnRelease() {
        val motion = TabMotion(TabStops(300, 3, 1f), 0)
        assertTrue(motion.begin(250f))
        assertEquals(2, motion.preview)
        assertFalse(motion.move(249f, 3f))
        assertNull(motion.release(commit = true))

        assertTrue(motion.begin(50f))
        val initial = motion.anchor
        assertTrue(motion.move(250f, 3f))
        assertEquals(2, motion.preview)
        assertTrue(motion.move(51f, 3f))
        assertEquals(.01f, motion.position, .0001f)
        assertEquals(0, motion.preview)
        assertSame(initial, motion.anchor)
        assertTrue(motion.move(248f, 3f))
        val released = motion.position
        assertEquals(2, motion.release(commit = true))
        assertEquals(released, motion.position)
        assertFalse(motion.carrying)
        assertNull(motion.pressed)
    }

    @Test
    fun cancellationAndEmptySpaceNeverNavigate() {
        val motion = TabMotion(TabStops(300, 3, 1f), 1)
        assertFalse(motion.begin(-1f))
        assertFalse(motion.begin(301f))
        assertTrue(motion.begin(20f))
        motion.move(2000f, 3f)
        assertEquals(2, motion.preview)
        assertTrue(motion.position > 2f)
        motion.move(-500f, 3f)
        assertTrue(motion.position in -motion.stops.travel..0f)
        val canceled = motion.position
        assertNull(motion.release(commit = false))
        assertEquals(canceled, motion.position)
        assertNull(motion.preview)
    }
}
