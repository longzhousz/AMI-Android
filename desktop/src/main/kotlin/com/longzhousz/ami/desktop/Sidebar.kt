package com.longzhousz.ami.desktop

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import kotlin.math.roundToInt

@Composable
internal fun Sidebar(
    model: DesktopModel,
    compact: Boolean,
) {
    BoxWithConstraints(
        Modifier
            .width(if (compact) 70.dp else 178.dp)
            .fillMaxHeight()
            .lens()
            .padding(10.dp),
    ) {
        val tight = maxHeight < 506.dp
        Column {
            Row(Modifier.padding(start = 6.dp, top = if (tight) 0.dp else 10.dp, bottom = if (tight) 7.dp else 20.dp), verticalAlignment = Alignment.CenterVertically) {
                Image(remember { iconBitmap() }, "AMI", Modifier.size(if (tight) 32.dp else 38.dp))
                if (!compact) Text("AMI", Modifier.padding(start = 12.dp), fontSize = 22.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp)
            }
            Navigation(model, compact)
        }
    }
}

@Composable
private fun Navigation(
    model: DesktopModel,
    compact: Boolean,
) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        if (constraints.maxHeight < Page.entries.size) return@BoxWithConstraints
        val density = LocalDensity.current
        val focus = LocalFocusManager.current
        val stops = remember(constraints.maxHeight, density) { NavStops(constraints.maxHeight, density.density) }
        val height = with(density) { stops.item.toDp() }
        val motion = remember(stops) { SidebarMotion(stops, model.page) }
        Box(
            Modifier.fillMaxSize().selectableGroup().dragNavigation(motion, { focus.clearFocus() }) { page ->
                if (page != model.page) model.navigate(page)
            },
        ) {
            SelectionLens(motion, model.page, height)
            Page.entries.forEach { page ->
                val y = stops.offsets[page.ordinal]
                if (page == Page.Likes || page == Page.Online) {
                    val midpoint = (y + stops.offsets[page.ordinal - 1] + stops.item) / 2
                    Divider(Modifier.offset { IntOffset(0, midpoint.roundToInt()) }.padding(horizontal = 8.dp), color = edge)
                }
                val position = Modifier.fillMaxWidth().height(height).offset { IntOffset(0, y.roundToInt()) }
                if (compact) {
                    Tip(page.title, position) { NavRow(page, model, true, motion, Modifier.fillMaxSize()) }
                } else {
                    NavRow(page, model, false, motion, position)
                }
            }
        }
    }
}

private fun Modifier.dragNavigation(
    motion: SidebarMotion,
    onPickup: () -> Unit,
    onDrop: (Page) -> Unit,
): Modifier =
    pointerInput(motion) {
        awaitEachGesture {
            val down = awaitFirstDown(pass = PointerEventPass.Initial)
            if (down.type == PointerType.Mouse && !currentEvent.buttons.isPrimaryPressed) return@awaitEachGesture
            if (!motion.begin(down.position.y)) return@awaitEachGesture
            val slop = if (down.type == PointerType.Mouse) 3.dp.toPx() else viewConfiguration.touchSlop
            var commit = false
            try {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val change = event.changes.singleOrNull() ?: break
                    if (change.id != down.id || change.isConsumed) break
                    // Leave taps to selectable. Once the pointer moves vertically, own the drag until release.
                    val carrying = motion.carrying
                    if (motion.move(change.position.y, slop)) {
                        if (!carrying) onPickup()
                        change.consume()
                    }
                    if (!change.pressed) {
                        commit = event.type == PointerEventType.Release && change.position.x in 0f..size.width.toFloat()
                        break
                    }
                }
            } finally {
                motion.finish(commit)?.let(onDrop)
            }
        }
    }

@Composable
private fun SelectionLens(
    motion: SidebarMotion,
    selected: Page,
    height: Dp,
) {
    val stops = motion.stops
    val pressed = motion.pressed
    val target = stops.offsets[(pressed ?: selected).ordinal]
    val position = motion.spring
    // Unit-mass springs with natural periods of 400 ms for travel and 250 ms for lift.
    LaunchedEffect(position, target) { position.animateTo(target, spring(.85f, 247f)) }
    val lift = animateFloatAsState(if (pressed != null) 1f else 0f, spring(.85f, 632f))
    Box(
        Modifier
            .fillMaxWidth()
            .height(height)
            .graphicsLayer {
                translationY = motion.top.coerceIn(-stops.endTravel, stops.offsets.last() + stops.endTravel)
                val amount = lift.value.coerceIn(0f, 1f)
                scaleX = 1f + amount * stops.liftWidth(size.width) / size.width.coerceAtLeast(1f)
                scaleY = 1f + amount * stops.liftHeight / stops.item
            }.liveLens(15.dp, GlassFinish.Selection),
    )
}

@Composable
private fun NavRow(
    page: Page,
    model: DesktopModel,
    compact: Boolean,
    motion: SidebarMotion,
    modifier: Modifier,
) {
    val emphasized by remember(motion, page) {
        derivedStateOf { if (motion.pressed != null) motion.preview == page else model.page == page }
    }
    val color by animateColorAsState(if (emphasized) accent else subtle, tween(150))
    val source = remember { MutableInteractionSource() }
    val shape = RoundedCornerShape(14.dp)
    Row(
        modifier
            .clip(shape)
            .focusRing(source, shape, visible = motion.pressed == null)
            .selectable(
                selected = model.page == page,
                interactionSource = source,
                indication = LocalIndication.current,
                role = Role.Tab,
                onClick = { if (model.page != page) model.navigate(page) },
            ).pointerHoverIcon(PointerIcon.Hand)
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            page.symbol,
            page.title,
            Modifier.size(22.dp),
            color,
        )
        if (!compact) Label(page.title, Modifier.padding(start = 14.dp), if (emphasized) Color.White else subtle, emphasized)
    }
}
