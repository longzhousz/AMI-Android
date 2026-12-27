package com.longzhousz.ami.motion

import kotlin.test.*

class DropOutlineTest {
    private class Trace : DropPath {
        val controls = mutableListOf<Pair<Float, Float>>()
        var starts = 0
        var closes = 0

        override fun moveTo(
            x: Float,
            y: Float,
        ) {
            starts++
            controls += x to y
        }

        override fun lineTo(
            x: Float,
            y: Float,
        ) {
            controls += x to y
        }

        override fun cubicTo(
            x1: Float,
            y1: Float,
            x2: Float,
            y2: Float,
            x3: Float,
            y3: Float,
        ) {
            controls += x1 to y1
            controls += x2 to y2
            controls += x3 to y3
        }

        override fun close() {
            closes++
        }
    }

    @Test
    fun theTwoPartsJoinOnceAndKeepOneOuterContourUntilCompletion() {
        val outline = DropOutline(148f, 40f, 9f)
        var previous = 2
        for (step in 0..100) {
            val trace = Trace()
            outline.trace(trace, step / 100f)
            assertEquals(trace.starts, trace.closes)
            assertTrue(trace.closes in 1..previous)
            if (step == 0) assertEquals(2, trace.closes)
            previous = trace.closes
        }
        assertEquals(1, previous)
    }

    @Test
    fun narrowButtonsAndMirroredLayoutsStayWithinTheOriginalHitBox() {
        for (width in listOf(24f, 93f, 96f, 101.5f, 168f, 302f)) {
            for (step in 0..40) {
                val a = Trace()
                val b = Trace()
                DropOutline(width, 48f, 9f).trace(a, step / 40f)
                DropOutline(width, 48f, 9f, rtl = true).trace(b, step / 40f)
                if (width < 96f) assertEquals(1, a.closes)
                assertEquals(a.controls.size, b.controls.size)
                for ((i, point) in a.controls.withIndex()) {
                    val (x, y) = point
                    assertTrue(x in 0f..width && y in 0f..48f)
                    assertEquals(width - x, b.controls[i].first, .001f)
                    assertEquals(y, b.controls[i].second)
                }
            }
        }
    }
}
