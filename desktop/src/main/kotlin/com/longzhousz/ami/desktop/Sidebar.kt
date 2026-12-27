package com.longzhousz.ami.desktop

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectVerticalDragGestures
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
import kotlin.math.abs
import kotlin.math.roundToInt

// Work in pixels, including the pinned Settings row, so hit testing and drawing
// agree at fractional display scales and with short windows.
internal class NavStops(
    height: Int,
    density: Float,
) {
    private val count = Page.entries.size
    private val tight = height < 432f * density
    private val dense = height < (count * 30 + 2 * (count - 1) + 12) * density
    private val gap =
        when {
            dense -> 0f
            tight -> 2f * density
            else -> 6f * density
        }
    private val split =
        when {
            dense -> 0f
            tight -> 6f * density
            else -> 19f * density
        }
    val item = minOf((height - gap * (count - 1) - 2 * split) / count, 46 * density).toInt().coerceAtLeast(1).toFloat()
    val offsets =
        Page.entries.map { page ->
            val groups =
                when (page) {
                    Page.Library, Page.Albums, Page.Artists -> 0
                    Page.Likes, Page.Lists, Page.Buttons -> 1
                    else -> 2
                }
            if (page == Page.Settings) height - item else page.ordinal * (item + gap) + groups * split
        }

    fun clamp(top: Float) = top.coerceIn(0f, offsets.last().coerceAtLeast(0f))

    fun closest(top: Float): Page = Page.entries.minBy { abs(offsets[it.ordinal] - top) }
}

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
        val density = LocalDensity.current
        val focus = LocalFocusManager.current
        val stops = remember(constraints.maxHeight, density) { NavStops(constraints.maxHeight, density.density) }
        val height = with(density) { stops.item.toDp() }
        val selected = stops.offsets[model.page.ordinal]
        var drag by remember(stops) { mutableStateOf<Float?>(null) }
        val motion = remember(stops) { Animatable(selected) }
        val stretch = animateFloatAsState(if (drag == null) 1f else 1.10f, spring(.68f, 490f))
        val preview = drag?.let(stops::closest) ?: model.page
        LaunchedEffect(selected, drag, motion) {
            val position = drag
            if (position == null) motion.animateTo(selected, spring(.82f, 490f)) else motion.snapTo(position)
        }

        Box(
            Modifier.fillMaxSize().selectableGroup().pointerInput(stops) {
                detectVerticalDragGestures(
                    onDragStart = {
                        // Leave a single visible destination while the pointer carries the lens.
                        focus.clearFocus()
                        drag = stops.clamp(it.y - stops.item / 2)
                    },
                    onVerticalDrag = { change, _ ->
                        change.consume()
                        drag = stops.clamp(change.position.y - stops.item / 2)
                    },
                    onDragCancel = { drag = null },
                    onDragEnd = {
                        drag?.let(stops::closest)?.takeUnless { it == model.page }?.let(model::navigate)
                        drag = null
                    },
                )
            },
        ) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(height)
                    .offset { IntOffset(0, (drag ?: motion.value).roundToInt()) }
                    .graphicsLayer { scaleY = stretch.value }
                    .liveLens(15.dp, GlassFinish.Selection),
            )
            Page.entries.forEach { page ->
                val y = stops.offsets[page.ordinal]
                if (page == Page.Likes || page == Page.Online) {
                    val midpoint = (y + stops.offsets[page.ordinal - 1] + stops.item) / 2
                    Divider(Modifier.offset { IntOffset(0, midpoint.roundToInt()) }.padding(horizontal = 8.dp), color = edge)
                }
                val position = Modifier.fillMaxWidth().height(height).offset { IntOffset(0, y.roundToInt()) }
                if (compact) {
                    Tip(page.title, position) { NavRow(page, model, true, preview == page, Modifier.fillMaxSize()) }
                } else {
                    NavRow(page, model, false, preview == page, position)
                }
            }
        }
    }
}

@Composable
private fun NavRow(
    page: Page,
    model: DesktopModel,
    compact: Boolean,
    emphasized: Boolean,
    modifier: Modifier,
) {
    val color by animateColorAsState(if (emphasized) accent else subtle, tween(150))
    val source = remember { MutableInteractionSource() }
    val shape = RoundedCornerShape(14.dp)
    Row(
        modifier
            .clip(shape)
            .focusRing(source, shape)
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
