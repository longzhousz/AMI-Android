package com.longzhousz.ami.ui

import androidx.compose.foundation.gestures.AnchoredDraggableState
import androidx.compose.foundation.gestures.DraggableAnchors
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import kotlin.math.abs

internal enum class SheetAnchor { Expanded, Collapsed }

internal fun playerSheetAnchors(travel: Float) =
    DraggableAnchors {
        SheetAnchor.Expanded at 0f
        SheetAnchor.Collapsed at travel
    }

/** One state for the original finger on the mini bar and the sheet it opens. */
internal class MiniPlayerLift(
    travel: Float,
) {
    val state = AnchoredDraggableState(SheetAnchor.Collapsed, playerSheetAnchors(travel))
    var release by mutableStateOf<SheetAnchor?>(null)

    fun finish(
        velocity: Float,
        fling: Float,
        threshold: Float,
    ) {
        val distance = state.anchors.positionOf(SheetAnchor.Collapsed) - state.requireOffset()
        val expand = velocity <= -fling || (velocity < fling && distance >= threshold)
        release = if (expand) SheetAnchor.Expanded else SheetAnchor.Collapsed
    }
}

@Composable
internal fun Modifier.liftMiniPlayer(
    travel: Float,
    onStart: (MiniPlayerLift) -> Unit,
): Modifier {
    val start by rememberUpdatedState(onStart)
    return pointerInput(travel) {
        if (travel <= 0f) return@pointerInput
        val threshold = minOf(travel * .22f, 96.dp.toPx())
        val fling = 125.dp.toPx()
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            val tracker = VelocityTracker()
            tracker.addPosition(down.uptimeMillis, down.position)
            var lift: MiniPlayerLift? = null
            try {
                while (true) {
                    val change = awaitPointerEvent().changes.singleOrNull()?.takeIf { it.id == down.id && !it.isConsumed } ?: break
                    val travelFromDown = change.position - down.position
                    tracker.addPosition(change.uptimeMillis, change.position)
                    if (!change.pressed) {
                        val active = lift ?: break
                        change.consume()
                        active.finish(tracker.calculateVelocity().y, fling, threshold)
                        break
                    }
                    val active = lift
                    if (active != null) {
                        active.state.dispatchRawDelta(change.position.y - change.previousPosition.y)
                        change.consume()
                    } else if (travelFromDown.getDistance() > viewConfiguration.touchSlop) {
                        if (-travelFromDown.y <= abs(travelFromDown.x)) {
                            // A deliberate sideways/downward swipe on the bar is not a tap.
                            change.consume()
                            break
                        }
                        lift =
                            MiniPlayerLift(travel).also {
                                it.state.dispatchRawDelta(travelFromDown.y + viewConfiguration.touchSlop)
                                start(it)
                            }
                        change.consume()
                    }
                }
            } finally {
                lift?.let { if (it.release == null) it.release = SheetAnchor.Collapsed }
            }
        }
    }
}

/** The target is measured in sheet coordinates, independent of its translation or clipping. */
internal class PlayerCoverFlight(
    private val progress: State<Float>,
    private val source: Rect,
) {
    var host: LayoutCoordinates? = null
    var target by mutableStateOf<LayoutCoordinates?>(null)
    var bounds by mutableStateOf<Rect?>(null)
    val moving get() = bounds != null && progress.value < 1f

    fun measure() {
        val parent = host?.takeIf { it.isAttached }
        val child = target?.takeIf { it.isAttached }
        bounds =
            if (parent != null && child != null) {
                parent.localBoundingBoxOf(child, clipBounds = false).takeIf { it.width > 0f && it.height > 0f && it.bottom > 0f && it.top < parent.size.height }
            } else {
                null
            }
    }

    @Composable fun Draw(content: @Composable (Modifier) -> Unit) {
        val inFlight by remember(this) { derivedStateOf { moving } }
        val dest = bounds ?: return
        if (!inFlight) return
        content(
            Modifier
                .size(with(LocalDensity.current) { dest.width.toDp() })
                .graphicsLayer {
                    val p = progress.value
                    val width = source.width + (dest.width - source.width) * p
                    translationX = source.left + (dest.left - source.left) * p
                    translationY = source.top + (dest.top - source.top) * p
                    transformOrigin = TransformOrigin(0f, 0f)
                    scaleX = width / size.width
                    scaleY = scaleX
                    clip = true
                    shape = RoundedCornerShape(9.dp * ((1f - p) / scaleX))
                }.clearAndSetSemantics { this[SemanticsProperties.TestTag] = "player-moving-cover" },
        )
    }
}

@Composable internal fun rememberPlayerCoverFlight(
    progress: State<Float>,
    bar: Rect?,
    cover: Rect?,
): PlayerCoverFlight? {
    if (bar == null || cover == null || cover.width <= 0f) return null
    return remember(progress, bar, cover) { PlayerCoverFlight(progress, cover.translate(0f, -bar.top)) }
}

internal val LocalPlayerCoverFlight = staticCompositionLocalOf<PlayerCoverFlight?> { null }

@Composable internal fun Modifier.playerCoverTarget(): Modifier {
    val flight = LocalPlayerCoverFlight.current ?: return this
    // Custom layouts may mount more than one cover; the first visible target owns this transition.
    var coordinates by remember(flight) { mutableStateOf<LayoutCoordinates?>(null) }
    DisposableEffect(flight) {
        onDispose {
            if (flight.target === coordinates) {
                flight.target = null
                flight.measure()
            }
        }
    }
    return onGloballyPositioned {
        coordinates = it
        if (flight.target == null || flight.target === it || flight.target?.isAttached == false || flight.bounds == null) {
            flight.target = it
            flight.measure()
        }
    }.graphicsLayer { alpha = if (flight.target === coordinates && flight.moving) 0f else 1f }
}
