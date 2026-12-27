package com.longzhousz.ami.motion

import kotlin.test.*

class ButtonGeometryTest {
    @Test
    fun compactButtonsFollowOffCenterPressesAndResistBothDirections() {
        for (density in listOf(1f, 1.25f, 1.5f, 2.625f, 4f)) {
            val round = ButtonGeometry(48 * density, 48 * density, density)
            val origin = 19 * density
            val dx = round.pullX(origin, origin + 14 * density)
            assertEquals(0f, round.pullX(origin, origin))
            assertEquals(-dx, round.pullY(origin, origin - 14 * density), .001f)
            assertTrue(dx in 4 * density..5 * density)
            assertTrue(round.pullX(origin, 10000f) < 11.2f * density)
            assertTrue(round.scaleX(1f, dx, 0f) > 1.08f)
            assertTrue(round.scaleY(1f, dx, 0f) < 1.08f)
            assertEquals(1f, round.scaleX(0f, 0f, 0f))
            assertEquals(1f, round.scaleY(0f, 0f, 0f))
        }
    }

    @Test
    fun wideButtonsWaitAtTheEdgeAndKeepTheLabelInsideItsNeighbors() {
        val small = ButtonGeometry(72f, 48f, 1f)
        val play = ButtonGeometry(80f, 80f, 1f)
        val wide = ButtonGeometry(320f, 48f, 1f)
        assertTrue(small.pullX(30f, 40f) > 0f)
        assertTrue(play.pullX(30f, 40f) > 0f)
        assertTrue(small.followStiffness > wide.followStiffness)
        assertEquals(0f, wide.pullX(10f, 320f))
        assertEquals(0f, wide.pullY(10f, 2f))
        assertEquals(-wide.pullX(50f, 356f), wide.pullX(10f, -36f))
        assertTrue(wide.pullX(100f, 10000f) < 10f)
        assertEquals(332f, 320f * wide.scaleX(1f, 0f, 0f), .001f)
        assertTrue(wide.scaleY(1f, 0f, 10f) > wide.scaleX(1f, 0f, 10f))
    }
}
