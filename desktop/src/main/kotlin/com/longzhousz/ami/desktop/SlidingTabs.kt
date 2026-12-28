package com.longzhousz.ami.desktop

import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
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

@Composable
internal fun SlidingTabs(
    labels: List<String>,
    selected: Int,
    modifier: Modifier = Modifier,
    icons: List<ImageVector> = emptyList(),
    onRefresh: ((Int) -> Unit)? = null,
    onSelect: (Int) -> Unit,
) {
    val density = LocalDensity.current
    val navigation = icons.isNotEmpty()
    val slot = tabWidth(labels, navigation)
    val height =
        with(density) {
            maxOf(
                48.dp,
                MaterialTheme.typography.button.lineHeight
                    .toDp() + 12.dp,
            )
        }
    val focus = LocalFocusManager.current
    val tabs = remember(labels) { List(labels.size) { FocusRequester() } }
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val select by rememberUpdatedState(onSelect)
    var width by remember { mutableIntStateOf(0) }
    val motion = remember(width, labels, density, rtl) { TabMotion(TabStops(width.coerceAtLeast(1), labels.size, density.density), selected) }
    val showIcons = navigation && width >= with(density) { ((slot - 12.dp) * labels.size).roundToPx() }
    val state = motion.preview ?: selected
    val timeout = LocalViewConfiguration.current.doubleTapTimeoutMillis
    val taps = remember(labels) { TabTaps() }
    Box(modifier.width(slot * labels.size + 8.dp)) {
        Box(Modifier.matchParentSize().floatingGlass())
        Row(
            Modifier
                .padding(horizontal = 4.dp, vertical = if (navigation) 4.dp else 0.dp)
                .fillMaxWidth()
                .height(height)
                .onSizeChanged { width = it.width }
                .selectableGroup()
                .tabLens(motion, selected, navigation, rtl)
                .dragTabs(motion, rtl, {
                    taps.clear()
                    focus.clearFocus()
                }) { select(it) },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            labels.forEachIndexed { index, text ->
                val emphasized = index == state
                val refresh = onRefresh?.takeIf { navigation && index != Destination.Settings.ordinal }
                val color = if (emphasized) foreground else LocalTones.current.onGlass
                val source = remember { MutableInteractionSource() }
                Row(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .focusRequester(tabs[index])
                        .tabArrows(index, labels.size, rtl) { next ->
                            taps.clear()
                            tabs[next].requestFocus()
                            select(next)
                        }.clip(CircleShape)
                        .focusRing(source, visible = motion.pressed == null)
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
                        }.pointerHoverIcon(PointerIcon.Hand),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (showIcons) {
                        Icon(icons[index], null, Modifier.size(20.dp), color)
                        Spacer(Modifier.width(6.dp))
                    }
                    Text(text, color = color, style = MaterialTheme.typography.button, fontWeight = if (emphasized) FontWeight.SemiBold else FontWeight.Medium, maxLines = 1)
                }
            }
        }
    }
}

private fun Modifier.tabArrows(
    index: Int,
    count: Int,
    rtl: Boolean,
    select: (Int) -> Unit,
) = onPreviewKeyEvent { event ->
    if (event.type != KeyEventType.KeyDown || event.isCtrlPressed) return@onPreviewKeyEvent false
    val offset =
        when (event.key) {
            Key.DirectionLeft -> if (rtl) 1 else -1
            Key.DirectionRight -> if (rtl) -1 else 1
            else -> return@onPreviewKeyEvent false
        }
    select((index + offset).mod(count))
    true
}

@Composable
private fun Modifier.tabLens(
    motion: TabMotion,
    selected: Int,
    navigation: Boolean,
    rtl: Boolean,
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
        val slot = size.width / motion.stops.count
        val x = if (rtl) size.width - (motion.position + 1f) * slot else motion.position * slot
        val inset = if (navigation) 0f else 4.dp.toPx()
        val h = size.height - inset * 2
        val intensity = maxOf(lift.value, abs(motion.position - selected) * 2f).coerceIn(0f, 1f)
        drawRoundRect(fill.copy(.78f), Offset(x, inset), Size(slot, h), CornerRadius(h / 2))
        drawContent()
        if (intensity > .01f) {
            val dw = minOf(slot * .20f, (if (navigation) 16 else 12).dp.toPx()) * intensity
            val dh = minOf(h * .32f, (if (navigation) 14 else 10).dp.toPx()) * intensity
            // The lens reads the already-drawn labels at this pointer position. It owns no input node.
            lens.draw(drawContext.canvas.skiaCanvas, x - dw / 2, inset - dh / 2, slot + dw, h + dh, density, lift = intensity)
        }
    }
}

private fun Modifier.dragTabs(
    motion: TabMotion,
    rtl: Boolean,
    onPickup: () -> Unit,
    onDrop: (Int) -> Unit,
): Modifier =
    pointerInput(motion) {
        awaitEachGesture {
            val down = awaitFirstDown(pass = PointerEventPass.Initial)
            if (down.type == PointerType.Mouse && !currentEvent.buttons.isPrimaryPressed) return@awaitEachGesture

            fun logical(point: Offset) = if (rtl) size.width - point.x else point.x
            if (!motion.begin(logical(down.position))) return@awaitEachGesture
            val slop = if (down.type == PointerType.Mouse) 3.dp.toPx() else viewConfiguration.touchSlop
            var commit = false
            try {
                commit = trackTab(motion, down, slop, ::logical, onPickup)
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
    logical: (Offset) -> Float,
    pickup: () -> Unit,
): Boolean {
    while (true) {
        val event = awaitPointerEvent(PointerEventPass.Initial)
        val change = event.changes.singleOrNull() ?: return false
        if (change.id != down.id || change.isConsumed) return false
        val carrying = motion.carrying
        val delta = change.position - down.position
        if (!carrying && abs(delta.y) > slop && abs(delta.y) > abs(delta.x)) return false
        if (motion.move(logical(change.position), slop)) {
            if (!carrying) pickup()
            change.consume()
        }
        if (!change.pressed) {
            motion.releaseTime = change.uptimeMillis
            return event.type == PointerEventType.Release && change.position.y in 0f..size.height.toFloat()
        }
    }
}
