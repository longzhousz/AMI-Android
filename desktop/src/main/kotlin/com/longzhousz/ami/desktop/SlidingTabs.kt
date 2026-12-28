package com.longzhousz.ami.desktop

import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.*
import kotlinx.coroutines.delay
import kotlin.math.abs

@Composable
internal fun tabWidth(
    labels: List<String>,
    icons: Boolean = false,
): Dp {
    val measure = rememberTextMeasurer()
    val style = MaterialTheme.typography.button.copy(fontWeight = FontWeight.SemiBold)
    val density = LocalDensity.current
    return remember(labels, style, density, icons) {
        val widest = labels.maxOf { measure.measure(it, style).size.width }
        maxOf(48.dp, with(density) { widest.toDp() } + if (icons) 56.dp else 28.dp)
    }
}

internal enum class TabLayout { Row, Rail, CompactRail }

private enum class TabAxis {
    Horizontal,
    Reversed,
    Vertical,
    ;

    fun along(point: Offset) = if (this == Vertical) point.y else point.x

    fun across(point: Offset) = if (this == Vertical) point.x else point.y

    fun step(key: Key): Int =
        when (this) {
            Vertical -> {
                when (key) {
                    Key.DirectionUp -> -1
                    Key.DirectionDown -> 1
                    else -> 0
                }
            }

            else -> {
                when (key) {
                    Key.DirectionLeft -> if (this == Reversed) 1 else -1
                    Key.DirectionRight -> if (this == Reversed) -1 else 1
                    else -> 0
                }
            }
        }
}

@Composable
internal fun SlidingTabs(
    labels: List<String>,
    selected: Int,
    modifier: Modifier = Modifier,
    icons: List<ImageVector> = emptyList(),
    layout: TabLayout = TabLayout.Row,
    onRefresh: ((Int) -> Unit)? = null,
    onSelect: (Int) -> Unit,
) {
    val density = LocalDensity.current
    val vertical = layout != TabLayout.Row
    val axis =
        when {
            vertical -> TabAxis.Vertical
            LocalLayoutDirection.current == LayoutDirection.Rtl -> TabAxis.Reversed
            else -> TabAxis.Horizontal
        }
    val focus = LocalFocusManager.current
    val tabs = remember(labels) { List(labels.size) { FocusRequester() } }
    val select by rememberUpdatedState(onSelect)
    var length by remember { mutableIntStateOf(0) }
    val motion = remember(length, labels, density, axis) { TabMotion(TabStops(length.coerceAtLeast(1), labels.size, density.density), selected) }
    val state = motion.preview ?: selected
    val timeout = LocalViewConfiguration.current.doubleTapTimeoutMillis
    val taps = remember(labels) { TabTaps() }
    val strip =
        Modifier
            .padding(horizontal = 4.dp, vertical = if (vertical) 4.dp else 0.dp)
            .onSizeChanged { length = if (vertical) it.height else it.width }
            .selectableGroup()
            .tabLens(motion, selected, axis)
            .dragTabs(motion, axis, {
                taps.clear()
                focus.clearFocus()
            }) { select(it) }

    TabStrip(modifier, strip, layout, labels, icons.isNotEmpty()) { index, bounds ->
        val emphasized = index == state
        val refresh = onRefresh?.takeUnless { index == Destination.Settings.ordinal }
        val text = labels[index]
        val source = remember { MutableInteractionSource() }
        val hover by source.collectIsHoveredAsState()
        val target =
            bounds
                .focusRequester(tabs[index])
                .tabArrows(index, labels.size, axis) { next ->
                    taps.clear()
                    tabs[next].requestFocus()
                    select(next)
                }.clip(CircleShape)
                .focusRing(source, visible = motion.pressed == null)
                .background(if (!emphasized && hover && !motion.carrying) tile else Color.Transparent)
                .selectable(index == selected, source, indication = null, role = Role.Tab) {
                    if (refresh != null && taps.repeat(index, motion.releaseTime, timeout)) refresh(index) else select(index)
                }.semantics {
                    if (refresh != null) {
                        customActions =
                            listOf(
                                CustomAccessibilityAction(desktopText("nav.refresh") + text) {
                                    if (index != selected) select(index)
                                    refresh(index)
                                    true
                                },
                            )
                    }
                }.pointerHoverIcon(PointerIcon.Hand)
        TabFace(target, text, icons.getOrNull(index), layout, emphasized)
    }
}

private fun Modifier.tabArrows(
    index: Int,
    count: Int,
    axis: TabAxis,
    select: (Int) -> Unit,
) = onPreviewKeyEvent { event ->
    if (event.type != KeyEventType.KeyDown || event.isCtrlPressed) return@onPreviewKeyEvent false
    val step = axis.step(event.key)
    if (step == 0) return@onPreviewKeyEvent false
    select((index + step).mod(count))
    true
}

@Composable
private fun TabStrip(
    modifier: Modifier,
    strip: Modifier,
    layout: TabLayout,
    labels: List<String>,
    hasIcons: Boolean,
    item: @Composable (Int, Modifier) -> Unit,
) {
    if (layout != TabLayout.Row) {
        val compact = layout == TabLayout.CompactRail
        val width = if (compact) 56.dp else 72.dp
        val height = if (compact) 54.dp else 72.dp
        Box(modifier.size(width, height * labels.size + 8.dp)) {
            Box(Modifier.matchParentSize().floatingGlass())
            Column(strip.fillMaxSize()) {
                labels.indices.forEach { item(it, Modifier.weight(1f).fillMaxWidth()) }
            }
        }
    } else {
        val height =
            with(LocalDensity.current) {
                maxOf(
                    48.dp,
                    MaterialTheme.typography.button.lineHeight
                        .toDp() + 12.dp,
                )
            }
        Box(modifier.width(tabWidth(labels, hasIcons) * labels.size + 8.dp)) {
            Box(Modifier.matchParentSize().floatingGlass())
            Row(strip.fillMaxWidth().height(height)) {
                labels.indices.forEach { item(it, Modifier.weight(1f).fillMaxHeight()) }
            }
        }
    }
}

@Composable
private fun TabFace(
    modifier: Modifier,
    label: String,
    icon: ImageVector?,
    layout: TabLayout,
    emphasized: Boolean,
) {
    val color = if (emphasized) foreground else LocalTones.current.onGlass
    val weight = if (emphasized) FontWeight.SemiBold else FontWeight.Medium
    when (layout) {
        TabLayout.Row -> {
            Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                if (icon != null) {
                    Icon(icon, null, Modifier.size(20.dp), color)
                    Spacer(Modifier.width(6.dp))
                }
                Text(label, color = color, style = MaterialTheme.typography.button, fontWeight = weight, maxLines = 1)
            }
        }

        TabLayout.Rail -> {
            Column(modifier, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                Icon(requireNotNull(icon), null, Modifier.size(23.dp), color)
                Spacer(Modifier.height(3.dp))
                Text(label, color = color, style = MaterialTheme.typography.caption, fontWeight = weight, maxLines = 1)
            }
        }

        TabLayout.CompactRail -> {
            Tip(label, modifier) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Icon(requireNotNull(icon), label, Modifier.size(23.dp), color)
                }
            }
        }
    }
}

private fun TabAxis.bounds(
    size: Size,
    motion: TabMotion,
    inset: Float,
): Rect {
    val count = motion.stops.count
    val position = motion.position
    if (this == TabAxis.Vertical) {
        val slot = size.height / count
        return Rect(Offset(0f, position * slot), Size(size.width, slot))
    }
    val slot = size.width / count
    val x = if (this == TabAxis.Reversed) size.width - (position + 1f) * slot else position * slot
    return Rect(Offset(x, inset), Size(slot, size.height - inset * 2))
}

@Composable
private fun Modifier.tabLens(
    motion: TabMotion,
    selected: Int,
    axis: TabAxis,
): Modifier {
    val position = motion.anchor
    val pressed = motion.pressed
    val dragging = motion.carrying
    val lift = remember(motion) { Animatable(0f) }
    val lens = rememberLens(GlassFinish.Selection)
    val fill = if (LocalTones.current.dark) gray(0x3A) else gray(0xE0)
    LaunchedEffect(position, selected, pressed, dragging) {
        if (pressed != null && !dragging) delay(100)
        if (!dragging) position.animateTo((pressed ?: selected).toFloat(), spring(.79f, 345f))
    }
    LaunchedEffect(pressed, dragging) {
        if (pressed != null && !dragging) delay(100)
        lift.animateTo(if (pressed != null) 1f else 0f, spring(.82f, 610f))
    }
    return drawWithContent {
        val vertical = axis == TabAxis.Vertical
        val bounds = axis.bounds(size, motion, 4.dp.toPx())
        val w = bounds.width
        val h = bounds.height
        val intensity = maxOf(lift.value, abs(motion.position - selected) * 2f).coerceIn(0f, 1f)
        drawRoundRect(fill.copy(if (vertical) .98f else .78f), bounds.topLeft, bounds.size, CornerRadius(minOf(w, h) / 2))
        drawContent()
        if (intensity > .01f) {
            val dw = minOf(w * .20f, 12.dp.toPx()) * intensity
            val dh = minOf(h * .32f, (if (vertical) 16 else 10).dp.toPx()) * intensity
            // The lens reads the already-drawn labels at this pointer position. It owns no input node.
            lens.draw(drawContext.canvas.skiaCanvas, bounds.left - dw / 2, bounds.top - dh / 2, w + dw, h + dh, density, lift = intensity)
        }
    }
}

private fun Modifier.dragTabs(
    motion: TabMotion,
    axis: TabAxis,
    onPickup: () -> Unit,
    onDrop: (Int) -> Unit,
): Modifier =
    pointerInput(motion) {
        awaitEachGesture {
            val down = awaitFirstDown(pass = PointerEventPass.Initial)
            if (down.type == PointerType.Mouse && !currentEvent.buttons.isPrimaryPressed) return@awaitEachGesture

            fun logical(point: Offset) = if (axis == TabAxis.Reversed) size.width - point.x else axis.along(point)
            if (!motion.begin(logical(down.position))) return@awaitEachGesture
            val slop = if (down.type == PointerType.Mouse) 3.dp.toPx() else viewConfiguration.touchSlop
            var commit = false
            try {
                commit = trackTab(motion, down, slop, axis, ::logical, onPickup)
            } finally {
                motion.release(commit)?.let(onDrop)
            }
            // Selectable handles clicks on the Main pass. Keyboard activations have no pointer timestamp.
            if (motion.releaseTime != null) {
                awaitPointerEvent(PointerEventPass.Final)
                motion.releaseTime = null
            }
        }
    }

private suspend fun AwaitPointerEventScope.trackTab(
    motion: TabMotion,
    down: PointerInputChange,
    slop: Float,
    axis: TabAxis,
    logical: (Offset) -> Float,
    pickup: () -> Unit,
): Boolean {
    while (true) {
        val event = awaitPointerEvent(PointerEventPass.Initial)
        val change = event.changes.singleOrNull() ?: return false
        if (change.id != down.id || change.isConsumed) return false
        val carrying = motion.carrying
        val delta = change.position - down.position
        if (!carrying && abs(axis.across(delta)) > slop && abs(axis.across(delta)) > abs(axis.along(delta))) return false
        if (motion.move(logical(change.position), slop)) {
            if (!carrying) pickup()
            change.consume()
        }
        if (!change.pressed) {
            motion.releaseTime = change.uptimeMillis
            return event.type == PointerEventType.Release && axis.across(change.position) in 0f..(if (axis == TabAxis.Vertical) size.width else size.height).toFloat()
        }
    }
}
