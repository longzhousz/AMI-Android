package com.longzhousz.ami.desktop

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.isActive
import kotlin.math.abs
import kotlin.math.roundToInt

internal val handleWidth = 48.dp

/** The pointer belongs to the list. Its original row may leave the viewport mid-drag. */
internal class QueueDrag(
    val from: Int,
    private val grab: Float,
    private val step: Int,
) {
    var top by mutableFloatStateOf(0f)
        private set
    var target by mutableIntStateOf(from)
        private set
    var speed = 0f
        private set

    fun update(
        y: Float,
        list: LazyListState,
    ) {
        val layout = list.layoutInfo
        val first = layout.visibleItemsInfo.firstOrNull() ?: return
        val bottom = layout.viewportEndOffset
        val margin = minOf(step.toFloat(), bottom / 3f)
        if (margin <= 0) return
        val edge = (y - bottom + margin).coerceAtLeast(0f) + (y - margin).coerceAtMost(0f)
        speed = (edge / margin).coerceIn(-1f, 1f) * step * 10f
        top = (y - grab).coerceIn(0f, (bottom - first.size).coerceAtLeast(0).toFloat())
        retarget(first.index, first.offset, layout.totalItemsCount)
    }

    fun retarget(
        firstIndex: Int,
        firstOffset: Int,
        count: Int,
    ) {
        if (count > 0) target = (firstIndex + ((top - firstOffset) / step).roundToInt()).coerceIn(0, count - 1)
    }

    fun shift(index: Int): Float =
        when {
            index > from && index <= target -> -step.toFloat()
            index < from && index >= target -> step.toFloat()
            else -> 0f
        }
}

@Composable
internal fun ScrollDuringDrag(
    drag: QueueDrag?,
    list: LazyListState,
) {
    LaunchedEffect(drag, list) {
        if (drag == null) return@LaunchedEffect
        var last = withFrameNanos { it }
        while (isActive) {
            val now = withFrameNanos { it }
            val dy = drag.speed * (now - last).coerceIn(0L, 50_000_000L) / 1_000_000_000f
            last = now
            if (dy == 0f || list.scrollBy(dy) == 0f) continue
            val layout = list.layoutInfo
            val first = layout.visibleItemsInfo.firstOrNull() ?: break
            drag.retarget(first.index, first.offset, layout.totalItemsCount)
        }
    }
}

private fun LazyListState.pressedRow(
    y: Float,
    selected: Int?,
): QueueDrag? {
    if (y < 0f) return null
    val layout = layoutInfo
    val source = layout.visibleItemsInfo.firstOrNull { y >= it.offset && y < it.offset + it.size } ?: return null
    if (source.index == selected) return null
    return QueueDrag(source.index, y - source.offset, source.size + layout.mainAxisItemSpacing)
}

internal fun Modifier.queueDrag(
    list: LazyListState,
    revision: Long,
    selected: Int?,
    preview: (QueueDrag?) -> Unit,
    move: (Int, Int) -> Unit,
) = pointerInput(list, revision, selected) {
    val grip = handleWidth.toPx()
    val threshold = 4.dp.toPx()
    awaitEachGesture {
        val down = awaitFirstDown(pass = PointerEventPass.Initial)
        // Positions in LazyListLayoutInfo exclude the floating header's top padding.
        val origin = -list.layoutInfo.viewportStartOffset
        val y = down.position.y - origin
        if (down.position.x !in 0f..grip) return@awaitEachGesture
        val drag = list.pressedRow(y, selected) ?: return@awaitEachGesture
        down.consume()
        var moved = false
        try {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                if (change.isConsumed) break
                change.consume()
                if (!change.pressed) {
                    if (moved && drag.from != drag.target && change.position.x in 0f..size.width.toFloat()) move(drag.from, drag.target)
                    break
                }
                if (!moved && abs(change.position.y - origin - y) < threshold) continue
                drag.update(change.position.y - origin, list)
                if (!moved) preview(drag)
                moved = true
            }
        } finally {
            preview(null)
        }
    }
}
