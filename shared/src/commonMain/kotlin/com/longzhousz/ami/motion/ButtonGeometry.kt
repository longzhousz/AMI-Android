package com.longzhousz.ami.motion

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Draw-space response of a glass button. All positions are physical pixels in the
 * original hit box. A small button follows the contact point, a long one waits
 * until the pointer reaches its edge. Both platforms keep their native tap handling.
 */
class ButtonGeometry(
    private val width: Float,
    private val height: Float,
    density: Float,
) {
    private val span = maxOf(width, height, 1f) / density

    // The full-size player has an 80 dp round control. It follows the finger just like the mini player.
    private val compact = span <= 72f || width == height
    private val reach = density * if (compact) 4f + .15f * span else minOf(10f, 3f + .04f * span)
    private val swell = minOf(.08f, 12f / span)

    val followStiffness: Float
        get() {
            val frequency = (2f * PI.toFloat()) / (.18f + .0005f * span)
            return frequency * frequency
        }

    fun pullX(
        start: Float,
        x: Float,
    ): Float = pull(start, x, width)

    fun pullY(
        start: Float,
        y: Float,
    ): Float = pull(start, y, height)

    private fun pull(
        start: Float,
        at: Float,
        extent: Float,
    ): Float {
        val origin = if (compact) start else at.coerceIn(0f, extent)
        val distance = (at - origin) * .55f
        return reach * distance / (reach + abs(distance))
    }

    // Stretch the direction of the pull and narrow the other axis. The pressure
    // adds at most 6 dp per edge, including on full-width buttons.
    fun scaleX(
        pressure: Float,
        dx: Float,
        dy: Float,
    ): Float = scale(pressure, stretch(dx, width), stretch(dy, height))

    fun scaleY(
        pressure: Float,
        dx: Float,
        dy: Float,
    ): Float = scale(pressure, stretch(dy, height), stretch(dx, width))

    private fun stretch(
        delta: Float,
        extent: Float,
    ) = minOf(if (compact) .20f else .12f, .5f * abs(delta) / extent.coerceAtLeast(1f))

    private fun scale(
        pressure: Float,
        along: Float,
        across: Float,
    ) = (1f + swell * pressure.coerceIn(-.1f, 1f)) * (1f + along) / sqrt(1f + across)
}
