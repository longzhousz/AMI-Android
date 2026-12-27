package com.longzhousz.ami.ui

import androidx.compose.animation.core.Animatable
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
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.longzhousz.ami.core.experience.ExperienceSurfaceRole
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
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
    navigation: Boolean = false,
    lensTag: String? = null,
    onDragStart: () -> Unit = {},
    content: @Composable RowScope.((Int) -> Modifier) -> Unit,
) {
    if (count == 0) return
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val motion = LocalMotionEnabled.current
    val select by rememberUpdatedState(onSelect)
    val pickup by rememberUpdatedState(onDragStart)
    val currentSelection = rememberUpdatedState(selected)
    val lens = remember(count, rtl, motion, navigation) { TabLensState(currentSelection, motion, navigation) }
    TabLensMotion(lens, selected)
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
            Modifier.tabGestures(count, rtl, lens, { pickup() }) { if (it != currentSelection.value) select(it) }
        }

    Box(modifier.then(scroll)) {
        Row(
            (pageAndLabels?.capture(Modifier) ?: Modifier)
                .then(track)
                .padding(horizontal = 4.dp, vertical = verticalPadding)
                .width(IntrinsicSize.Max)
                .tabHighlight(count, lens, rtl, selectionColor, 4.dp - verticalPadding)
                .selectableGroup()
                .then(fingers),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            content { index -> Modifier.segmentKeyboard(index, rtl, requests, select) }
        }
        if (pageAndLabels != null) MovingTabLens(pageAndLabels, count, lens, lensTag)
    }
}

/** Only pointer pickup and release affect composition. During a drag only placement and drawing observe x. */
@Stable
private class TabLensState(
    private val selected: State<Int>,
    val enabled: Boolean,
    val navigation: Boolean,
) {
    var pressed by mutableStateOf<Int?>(null)
    var drag by mutableStateOf<Float?>(null)
    val dragging by derivedStateOf { drag != null }
    var anchor by mutableStateOf(Animatable(selected.value.toFloat(), visibilityThreshold = .001f))
        private set
    val lift = Animatable(0f, visibilityThreshold = .002f)

    val position: Float
        get() = drag ?: if (enabled) anchor.value else (pressed ?: selected.value).toFloat()

    val strength: Float
        get() {
            if (!enabled) return 0f
            val travel = if (dragging || selected.value < 0) 0f else abs(position - selected.value) * 2f
            return maxOf(lift.value, travel).coerceIn(0f, 1f)
        }

    val visible by derivedStateOf { enabled && (dragging || (anchor.value != -1f && strength > .002f)) }

    fun release() {
        // Copy before clearing. A second touch may arrive before Compose renders the release.
        if (enabled) drag?.let { anchor = Animatable(it, visibilityThreshold = .001f) }
        drag = null
        pressed = null
    }
}

@Composable
private fun TabLensMotion(
    lens: TabLensState,
    selected: Int,
) {
    if (!lens.enabled) return
    val motion = LocalAmiMotion.current
    val pressed = lens.pressed
    val dragging = lens.dragging
    val anchor = lens.anchor
    LaunchedEffect(anchor, selected, pressed, dragging, motion) {
        // A quick segment tap should slide from the current tab, with no intermediate selection.
        if (!lens.navigation && !dragging && pressed != null && pressed != selected) {
            delay(motion.millis(100, 65).toLong())
        }
        launch {
            val target = if (pressed != null) 1f else 0f
            lens.lift.animateTo(target, motion.springSpec(1f, 640f, 1100f))
        }
        if (!dragging) {
            val target = (pressed ?: selected).toFloat()
            val settle =
                when {
                    pressed != null -> motion.springSpec<Float>(.9f, 990f, 1500f)
                    lens.navigation -> motion.springSpec(.85f, 250f, 540f)
                    else -> motion.springSpec(.78f, 300f, 620f)
                }
            if (target < 0f || anchor.value == -1f) anchor.snapTo(target) else anchor.animateTo(target, settle)
        }
    }
}

@Composable
private fun BoxScope.MovingTabLens(
    source: GlassLayer,
    count: Int,
    state: TabLensState,
    tag: String?,
) {
    CompositionLocalProvider(LocalInsideGlass provides false) {
        Box(
            Modifier
                .matchParentSize()
                .padding(4.dp)
                .layout { measurable, constraints ->
                    val slot = constraints.maxWidth.toFloat() / count
                    val height = constraints.maxHeight
                    val extraWidth = if (state.navigation) minOf(slot * .20f, 16.dp.toPx()) else minOf(slot * .12f, 12.dp.toPx())
                    val extraHeight = minOf(height * .32f, if (state.navigation) 14.dp.toPx() else 10.dp.toPx())
                    val lift = state.strength
                    val w = (slot + extraWidth * lift).roundToInt()
                    val h = (height + extraHeight * lift).roundToInt()
                    val lens = measurable.measure(Constraints.fixed(w, h))
                    layout(constraints.maxWidth, height) {
                        val x = slot * state.position - (w - slot) / 2
                        lens.placeRelative(x.roundToInt(), (height - h) / 2)
                    }
                }.liquidGlass(CircleShape, ExperienceSurfaceRole.Floating, backdrop = source, material = GlassMaterial.TextLens, lensMotion = { state.strength })
                .border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = .16f), CircleShape)
                .then(if (tag == null) Modifier else Modifier.testTag(tag)),
        )
    }
}

private fun Modifier.tabHighlight(
    count: Int,
    state: TabLensState,
    rtl: Boolean,
    color: Color,
    padding: Dp,
): Modifier =
    drawWithCache {
        val slot = size.width / count
        val inset = padding.toPx()
        val h = (size.height - 2 * inset).coerceAtLeast(0f)
        val pill = Size(slot, h)
        val corner = CornerRadius(h / 2)
        val glint = Brush.verticalGradient(listOf(Color.White.copy(.27f), Color.White.copy(.03f), Color.Black.copy(.08f)))
        val hairline = Stroke(.8.dp.toPx())
        onDrawBehind {
            if (state.position == -1f) return@onDrawBehind
            val position = state.position.coerceIn(0f, count - 1f)
            val column = if (rtl) count - 1f - position else position
            val start = Offset(slot * column, inset)
            val resting = 1f - state.strength
            drawRoundRect(color, start, pill, corner, alpha = .4f + .6f * resting)
            drawRoundRect(glint, start, pill, corner, alpha = resting, style = hairline)
        }
    }

/** Claim only horizontal drags; child tabs retain clicks, long presses and accessibility actions. */
private fun Modifier.tabGestures(
    count: Int,
    rtl: Boolean,
    lens: TabLensState,
    onPickup: () -> Unit,
    onDrop: (Int) -> Unit,
): Modifier =
    pointerInput(count, rtl, lens) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)

            val width = size.width.coerceAtLeast(1).toFloat()
            val slot = width / count

            fun position(x: Float): Float = ((if (rtl) width - x else x) / slot - .5f).coerceIn(0f, count - 1f)

            // Only the lens follows an outward pull. Keep the rail and its hit targets fixed.
            fun carry(x: Float): Float {
                val outside = x - x.coerceIn(0f, width)
                if (outside == 0f || !lens.enabled || !lens.navigation) return position(x)
                val limit = minOf(slot * .12f, 7.dp.toPx())
                val pull = limit * outside / (limit + abs(outside))
                return position(x) + (if (rtl) -pull else pull) / slot
            }
            lens.pressed = position(down.position.x).roundToInt()
            try {
                var change = awaitHorizontalPickup(down) ?: return@awaitEachGesture
                onPickup()
                while (change.pressed) {
                    change.consume()
                    lens.drag = carry(change.position.x)
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    change = event.changes.firstOrNull { it.id == down.id && !it.isConsumed } ?: return@awaitEachGesture
                }
                change.consume()
                onDrop(position(change.position.x).roundToInt())
            } finally {
                lens.release()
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
