package com.longzhousz.ami.desktop

import androidx.compose.animation.core.Animatable
import androidx.compose.runtime.*
import kotlin.math.abs

// Logical positions are in slots. A resize or fractional DPI change never rounds the pickup point.
internal class TabStops(
    val length: Int,
    val count: Int,
    density: Float,
) {
    init {
        require(length > 0 && count > 0 && density > 0)
    }

    val slot = length.toFloat() / count
    val travel = minOf(7f * density / slot, .24f)

    fun hit(x: Float): Int? = if (x >= 0f && x < length) closest(x / slot - .5f) else null

    fun closest(position: Float): Int = (position + .5f).toInt().coerceIn(0, count - 1)

    fun carry(x: Float): Float {
        val position = x / slot - .5f
        val end = position.coerceIn(0f, count - 1f)
        val extra = position - end
        return end + travel * extra / (travel + abs(extra))
    }
}

@Stable
internal class TabMotion(
    val stops: TabStops,
    selected: Int,
) {
    var pressed by mutableStateOf<Int?>(null)
        private set
    var anchor by mutableStateOf(Animatable(selected.toFloat(), .001f))
        private set
    var releaseTime: Long? = null
    private var down = 0f
    private var drag by mutableStateOf<Float?>(null)
    val carrying by derivedStateOf { drag != null }
    val position get() = drag ?: anchor.value
    val preview by derivedStateOf { drag?.let(stops::closest) ?: pressed }

    fun begin(x: Float): Boolean {
        pressed = stops.hit(x) ?: return false
        down = x
        return true
    }

    fun move(
        x: Float,
        slop: Float,
    ): Boolean {
        if (pressed == null || (!carrying && abs(x - down) < slop)) return false
        drag = stops.carry(x)
        return true
    }

    fun release(commit: Boolean): Int? {
        // Taps stay with selectable, including activation by keyboard or assistive technology.
        val target = if (commit && carrying) preview else null
        drag?.let { anchor = Animatable(it, .001f) }
        drag = null
        pressed = null
        return target
    }
}

internal class TabTaps {
    private var previous = -1
    private var time = 0L
    private var pointer = false

    fun clear() {
        previous = -1
    }

    fun repeat(
        index: Int,
        release: Long?,
        timeout: Long,
    ): Boolean {
        val now = release ?: System.nanoTime() / 1_000_000L
        val double = index == previous && pointer == (release != null) && now - time in 0L..timeout
        previous = if (double) -1 else index
        pointer = release != null
        time = now
        return double
    }
}
