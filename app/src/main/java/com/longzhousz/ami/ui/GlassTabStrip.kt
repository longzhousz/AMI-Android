package com.longzhousz.ami.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.longzhousz.ami.core.MotionTempo
import com.longzhousz.ami.core.experience.ExperienceSurfaceRole
import kotlin.math.abs
import kotlin.math.roundToInt

/** One measured, equal-width strip: navigation changes at release; the glass moves with the finger. */
@Composable
internal fun GlassTabStrip(
    count: Int,
    selected: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    scrollable: Boolean = false,
    verticalPadding: Dp = 0.dp,
    lensTag: String? = null,
    onDragStart: () -> Unit = {},
    content: @Composable RowScope.((Int) -> Modifier) -> Unit,
) {
    if (count == 0) return
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    var pressed by remember(count, rtl) { mutableStateOf<Int?>(null) }
    var drag by remember(count, rtl) { mutableStateOf<Float?>(null) }
    val select by rememberUpdatedState(onSelect)
    val currentSelection by rememberUpdatedState(selected)
    val pickup by rememberUpdatedState(onDragStart)
    val lens = tabLensState(selected, pressed, drag)
    val pageAndLabels = if (lens.visible) rememberGlassLayer() else null
    val requests = remember(count) { List(count) { FocusRequester() } }
    val scroll = if (scrollable) Modifier.clip(CircleShape).horizontalScroll(rememberScrollState()) else Modifier
    val selectionColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = .78f)
    val track =
        if (LocalInsideGlass.current) {
            Modifier.background(MaterialTheme.colorScheme.surfaceContainerHigh, CircleShape)
        } else {
            Modifier.liquidGlass(CircleShape, ExperienceSurfaceRole.Group)
        }
    val fingers =
        if (scrollable || count < 2) {
            Modifier
        } else {
            Modifier.tabGestures(count, rtl, { pressed = it }, { drag = it }, { pickup() }) { if (it != currentSelection) select(it) }
        }

    Box(modifier.then(scroll)) {
        Row(
            (pageAndLabels?.capture(Modifier) ?: Modifier)
                .then(track)
                .padding(horizontal = 4.dp, vertical = verticalPadding)
                .width(IntrinsicSize.Max)
                .then(if (!lens.visible && lens.position >= 0f) Modifier.tabHighlight(count, lens.position, rtl, selectionColor, 4.dp - verticalPadding) else Modifier)
                .selectableGroup()
                .then(fingers),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            content { index -> Modifier.segmentKeyboard(index, rtl, requests, select) }
        }
        if (pageAndLabels != null) MovingTabLens(pageAndLabels, count, lens, selected, lensTag)
    }
}

private data class TabLensState(
    val position: Float,
    val pressure: Float,
    val visible: Boolean,
)

@Composable
private fun tabLensState(
    selected: Int,
    pressed: Int?,
    drag: Float?,
): TabLensState {
    val motion = LocalMotionEnabled.current
    val target = drag ?: (pressed ?: selected).toFloat()
    if (!motion) return TabLensState(target, 0f, false)
    val quick = LocalMotionTempo.current == MotionTempo.Quick
    val springPosition by animateFloatAsState(
        target,
        if (drag != null) snap() else spring(dampingRatio = .84f, stiffness = if (quick) 900f else 480f),
        label = "tab-settle",
    )
    val position = drag ?: springPosition
    val held = pressed != null || drag != null
    val pressure by animateFloatAsState(if (held) 1f else 0f, tween(if (quick) 75 else 120), label = "tab-pressure")
    val settling = pressure > .001f || abs(position - selected) > .001f
    return TabLensState(position, pressure, held || (selected >= 0 && settling))
}

@Composable
private fun BoxScope.MovingTabLens(
    source: GlassLayer,
    count: Int,
    lensState: TabLensState,
    selected: Int,
    tag: String?,
) {
    CompositionLocalProvider(LocalInsideGlass provides false) {
        Box(
            Modifier
                .matchParentSize()
                .padding(4.dp)
                .layout { measurable, constraints ->
                    val slot = constraints.maxWidth.toFloat() / count
                    val swell = 1f + .045f * lensState.pressure
                    val width = (slot * swell).roundToInt()
                    val height = (constraints.maxHeight * swell).roundToInt()
                    val lens = measurable.measure(Constraints.fixed(width, height))
                    layout(constraints.maxWidth, constraints.maxHeight) {
                        val x = slot * lensState.position.coerceIn(0f, count - 1f) - (width - slot) / 2
                        lens.placeRelative(x.roundToInt(), (constraints.maxHeight - height) / 2)
                    }
                }.liquidGlass(CircleShape, ExperienceSurfaceRole.Floating, backdrop = source, material = GlassMaterial.TextLens, lensMotion = {
                    maxOf(lensState.pressure, abs(lensState.position - selected) * 2f).coerceIn(0f, 1f)
                })
                .border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = .35f), CircleShape)
                .then(if (tag == null) Modifier else Modifier.testTag(tag)),
        )
    }
}

private fun Modifier.tabHighlight(
    count: Int,
    position: Float,
    rtl: Boolean,
    color: Color,
    padding: Dp,
): Modifier =
    drawBehind {
        val slot = size.width / count
        val inset = padding.toPx()
        val h = (size.height - 2 * inset).coerceAtLeast(0f)
        val column = if (rtl) count - 1f - position else position
        drawRoundRect(color, Offset(slot * column, inset), Size(slot, h), CornerRadius(h / 2))
    }

/** Claim only horizontal drags; child tabs retain clicks, long presses and accessibility actions. */
private fun Modifier.tabGestures(
    count: Int,
    rtl: Boolean,
    onPress: (Int?) -> Unit,
    onDrag: (Float?) -> Unit,
    onPickup: () -> Unit,
    onDrop: (Int) -> Unit,
): Modifier =
    pointerInput(count, rtl) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)

            fun position(x: Float): Float {
                val fraction = x / size.width.coerceAtLeast(1)
                return ((if (rtl) 1f - fraction else fraction) * count - .5f).coerceIn(0f, count - 1f)
            }
            onPress(position(down.position.x).roundToInt())
            try {
                var change = awaitHorizontalPickup(down) ?: return@awaitEachGesture
                onPickup()
                while (change.pressed) {
                    change.consume()
                    onDrag(position(change.position.x))
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    change = event.changes.firstOrNull { it.id == down.id && !it.isConsumed } ?: return@awaitEachGesture
                }
                change.consume()
                onDrop(position(change.position.x).roundToInt())
            } finally {
                onDrag(null)
                onPress(null)
            }
        }
    }

private suspend fun AwaitPointerEventScope.awaitHorizontalPickup(down: PointerInputChange): PointerInputChange? {
    val slop = viewConfiguration.touchSlop
    while (true) {
        val change = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id } ?: return null
        if (!change.pressed || change.isConsumed) return null
        val offset = change.position - down.position
        if (abs(offset.x) > slop && abs(offset.x) >= abs(offset.y)) return change
        if (abs(offset.y) > slop) return null
        val final = awaitPointerEvent(PointerEventPass.Final).changes.firstOrNull { it.id == down.id } ?: return null
        if (final.isConsumed && final.position != final.previousPosition) return null
    }
}

private fun Modifier.segmentKeyboard(
    index: Int,
    rtl: Boolean,
    requests: List<FocusRequester>,
    onSelect: (Int) -> Unit,
): Modifier =
    focusRequester(requests[index]).onPreviewKeyEvent { event ->
        val count = requests.size
        if (event.type != KeyEventType.KeyDown || count < 2) return@onPreviewKeyEvent false
        val step = if (rtl) -1 else 1
        val next =
            when (event.key) {
                Key.DirectionRight -> (index + step + count) % count
                Key.DirectionLeft -> (index - step + count) % count
                Key.MoveHome -> 0
                Key.MoveEnd -> count - 1
                else -> return@onPreviewKeyEvent false
            }
        requests[next].requestFocus()
        onSelect(next)
        true
    }
