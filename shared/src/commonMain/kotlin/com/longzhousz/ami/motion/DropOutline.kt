package com.longzhousz.ami.motion

enum class ActionState {
    Idle,
    Pending,
    Success,
    Retry,
    ;

    val merged get() = this == Pending || this == Success

    fun title(
        label: String,
        progress: String,
        success: String,
        retry: String,
    ) = when (this) {
        Idle -> label
        Pending -> progress
        Success -> success
        Retry -> retry
    }
}

/** Implement once around the platform Path. Coordinates and the gap use the same units. */
interface DropPath {
    fun moveTo(
        x: Float,
        y: Float,
    )

    fun lineTo(
        x: Float,
        y: Float,
    )

    fun cubicTo(
        x1: Float,
        y1: Float,
        x2: Float,
        y2: Float,
        x3: Float,
        y3: Float,
    )

    fun close()
}

private const val K = .55228475f // Quarter circle as a cubic Bézier.

private fun smooth(x: Float) = x * x * (3f - 2f * x)

/** Cache by size and direction. Clear the destination Path before each trace. */
class DropOutline(
    width: Float,
    height: Float,
    gap: Float,
    rtl: Boolean = false,
) {
    private val diameter = minOf(width, height).coerceAtLeast(0f)
    private val r = diameter * .5f
    private val mid = height * .5f
    private val direction = if (rtl) -1f else 1f
    private val start = if (rtl) width else 0f
    private val space = gap.coerceIn(0f, (width - 2f * diameter).coerceAtLeast(0f))
    private val first = start + direction * r
    private val canSplit = width >= 2f * diameter && diameter > 0f
    private val bodyWidth = if (canSplit) width - diameter - space else width.coerceAtLeast(0f)
    private val dropCenter = start + direction * (width - r)

    fun trace(
        path: DropPath,
        progress: Float,
    ) {
        if (r == 0f) return
        val p = if (progress.isFinite()) progress.coerceIn(0f, 1f) else 0f
        val top = mid - r
        val bottom = mid + r
        val radiusX = direction * r

        // Each end has a horizontal tangent on the flats and a vertical tangent at its tip.
        fun cap(
            x: Float,
            dx: Float,
            dy: Float,
        ) {
            path.cubicTo(x + K * dx, mid - dy, x + dx, mid - K * dy, x + dx, mid)
            path.cubicTo(x + dx, mid + K * dy, x + K * dx, mid + dy, x, mid + dy)
        }

        path.moveTo(first, top)
        if (!canSplit || p == 1f) {
            path.lineTo(dropCenter, top)
            cap(dropCenter, radiusX, r)
        } else {
            val left = start + direction * (bodyWidth - r)
            val contact = .24f * minOf(1f, space / (.15f * diameter))
            path.lineTo(left, top)
            if (p <= contact) {
                // Stretch only the two facing caps. The label and icon do not slide.
                val approach = if (contact == 0f) 1f else smooth(p / contact)
                val span = direction * (r + space * .5f * approach)
                cap(left, span, r)
                path.lineTo(first, bottom)
                cap(first, -radiusX, -r)
                path.close()
                path.moveTo(dropCenter, top)
                cap(dropCenter, radiusX, r)
                cap(dropCenter, -span, -r)
                path.close()
                return
            }

            // Keep the first part of the original quarter ellipse by de Casteljau
            // subdivision. Its next control point is also tangent to the neck.
            val depth = 1f - smooth((p - contact) / (1f - contact))
            val u = depth * (.55f + .45f * depth)
            val v = 1f - u
            val a = K * u
            val bx = 2f * a * v + u * u
            val by = (1f - K) * u * u
            val cx = 1f - (1f - K) * v * v
            val cy = 2f * (1f - K) * u * v + u * u
            val ex = bx * v + cx * u
            val ey = by * v + cy * u

            fun bridge(
                x: Float,
                end: Float,
                y: Float,
                dy: Float,
            ) {
                val dx = (end - x) * .5f
                val waist = y + dy * depth
                path.cubicTo(x + dx * a, y, x + dx * bx, y + dy * by, x + dx * ex, y + dy * ey)
                path.cubicTo(x + dx * cx, y + dy * cy, x + dx * cx, waist, x + dx, waist)
                path.cubicTo(end - dx * cx, waist, end - dx * cx, y + dy * cy, end - dx * ex, y + dy * ey)
                path.cubicTo(end - dx * bx, y + dy * by, end - dx * a, y, end, y)
            }

            bridge(left, dropCenter, top, r)
            cap(dropCenter, radiusX, r)
            bridge(dropCenter, left, bottom, -r)
        }
        path.lineTo(first, bottom)
        cap(first, -radiusX, -r)
        path.close()
    }
}
