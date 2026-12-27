package com.longzhousz.ami.desktop

import androidx.compose.animation.core.Animatable
import androidx.compose.runtime.*
import kotlin.math.abs
import kotlin.math.roundToInt

// Keep hit targets and lens stops on the same physical pixels at fractional DPI.
internal class NavStops(
    height: Int,
    private val density: Float,
) {
    private val count = Page.entries.size
    private val tight = height < 432f * density
    private val dense = height < (count * 30 + 2 * (count - 1) + 12) * density
    private val gap =
        when {
            dense -> 0f
            tight -> 2f * density
            else -> 6f * density
        }
    private val split =
        when {
            dense -> 0f
            tight -> 6f * density
            else -> 19f * density
        }
    val item = minOf((height - gap * (count - 1) - 2 * split) / count, 46 * density).toInt().coerceAtLeast(1).toFloat()
    val offsets =
        Page.entries.map { page ->
            val groups =
                when (page) {
                    Page.Library, Page.Albums, Page.Artists -> 0
                    Page.Likes, Page.Lists, Page.Buttons -> 1
                    else -> 2
                }
            if (page == Page.Settings) height - item else (page.ordinal * (item + gap) + groups * split).roundToInt().toFloat()
        }
    private val padding = offsets.zipWithNext { a, b -> b - a - item }.min().coerceAtLeast(0f)
    val liftHeight = minOf(item * .25f, 2f * padding)
    val endTravel = minOf(4f * density, item * .14f)

    fun liftWidth(width: Float) = minOf(width * .18f, 16f * density)

    fun clamp(top: Float) = top.coerceIn(0f, offsets.last().coerceAtLeast(0f))

    fun closest(top: Float): Page = Page.entries.minBy { abs(offsets[it.ordinal] - top) }

    fun hit(y: Float): Page? = Page.entries.firstOrNull { y >= offsets[it.ordinal] && y < offsets[it.ordinal] + item }

    // Bridge ordinary separators, but do not turn a tall window's blank area into a Settings target.
    fun destination(top: Float): Page? = closest(top).takeIf { abs(top - offsets[it.ordinal]) <= (item + gap + split) / 2 + 1f }

    fun carry(y: Float): Float {
        val top = y - item / 2
        val bound = clamp(top)
        val extra = top - bound
        return bound + endTravel * extra / (endTravel + abs(extra))
    }
}

internal class SidebarMotion(
    val stops: NavStops,
    selected: Page,
) {
    var pressed by mutableStateOf<Page?>(null)
        private set
    var spring by mutableStateOf(Animatable(stops.offsets[selected.ordinal]))
        private set
    private var down = 0f
    private var drag by mutableStateOf<Float?>(null)
    val carrying get() = drag != null
    val top get() = drag ?: spring.value
    val preview by derivedStateOf { if (carrying) drag?.let(stops::destination) else pressed }

    fun begin(y: Float): Boolean {
        pressed = stops.hit(y) ?: return false
        down = y
        return true
    }

    fun move(
        y: Float,
        slop: Float,
    ): Boolean {
        if (pressed == null || (!carrying && abs(y - down) < slop)) return false
        drag = stops.carry(y)
        return true
    }

    fun finish(commit: Boolean): Page? {
        val target = if (commit && carrying) preview else null
        // The first settling frame must match the last pointer position, even after a reversal.
        drag?.let { spring = Animatable(it) }
        drag = null
        pressed = null
        return target
    }
}
