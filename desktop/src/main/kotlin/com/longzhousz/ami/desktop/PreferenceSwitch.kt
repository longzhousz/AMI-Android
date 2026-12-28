package com.longzhousz.ami.desktop

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.skiaCanvas
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.math.abs

private val Travel = 20.dp

@Composable
internal fun PreferenceSwitch(
    label: String,
    checked: Boolean,
    change: (Boolean) -> Unit,
    detail: String? = null,
) {
    val source = remember { MutableInteractionSource() }
    val focus = source.collectIsFocusedAsState()
    val ring = accent
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .pointerHoverIcon(PointerIcon.Hand)
            .drawBehind {
                if (focus.value) {
                    val inset = 5.dp.toPx()
                    drawRoundRect(
                        ring,
                        Offset(-inset, -inset),
                        Size(size.width + 2 * inset, size.height + 2 * inset),
                        CornerRadius(14.dp.toPx()),
                        style = Stroke(1.5.dp.toPx()),
                    )
                }
            }.toggleable(checked, source, null, role = Role.Switch, onValueChange = change),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (detail == null) {
            Label(label, Modifier.weight(1f))
        } else {
            Column(Modifier.weight(1f)) {
                Label(label, bold = true)
                Hint(detail)
            }
        }
        SwitchTrack(checked, source, change)
    }
}

@Composable
private fun SwitchTrack(
    checked: Boolean,
    source: MutableInteractionSource,
    onChange: (Boolean) -> Unit,
) {
    val target = if (checked) 1f else 0f
    var springPosition by remember { mutableStateOf(Animatable(target)) }
    var drag by remember { mutableStateOf<Float?>(null) }
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val change by rememberUpdatedState(onChange)
    val pressed by source.collectIsPressedAsState()
    val hover by source.collectIsHoveredAsState()
    val held = drag != null
    val pressure =
        animateFloatAsState(
            if (pressed || held) {
                1f
            } else if (hover) {
                .4f
            } else {
                0f
            },
            spring(.74f, 420f),
        )
    LaunchedEffect(target, springPosition, held) {
        if (!held) springPosition.animateTo(target, spring(.73f, 500f))
    }
    val tones = LocalTones.current
    val lens = rememberLens(GlassFinish.Thumb)
    Canvas(
        Modifier.size(52.dp, 48.dp).pointerInput(checked, rtl) {
            val travel = Travel.toPx() * if (rtl) -1f else 1f
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                val start = springPosition.value.coerceIn(0f, 1f)
                try {
                    followSwitchDrag(down) { distance, released ->
                        val position = (start + distance / travel).coerceIn(0f, 1f)
                        drag = position
                        if (released && (position >= .5f) != checked) change(!checked)
                    }
                } finally {
                    // Keep the first settling frame at the pointer, even when a drag is cancelled.
                    drag?.let { springPosition = Animatable(it) }
                    drag = null
                }
            }
        },
    ) {
        drawSwitch(drag ?: springPosition.value, pressure.value, lens, tones)
    }
}

/** Leave clicks to the labelled row and vertical gestures to the surrounding settings list. */
private suspend fun AwaitPointerEventScope.followSwitchDrag(
    down: PointerInputChange,
    move: (Float, Boolean) -> Unit,
) {
    val mouse = down.type == PointerType.Mouse
    if (mouse && !currentEvent.buttons.isPrimaryPressed) return
    val slop = if (mouse) 3.dp.toPx() else viewConfiguration.touchSlop
    var claimed = false
    do {
        val pointer = awaitPointerEvent().changes.singleOrNull() ?: return
        if (pointer.isConsumed || pointer.id != down.id) return
        val delta = pointer.position - down.position
        if (!claimed) {
            if (abs(delta.y) > slop && abs(delta.y) >= abs(delta.x)) return
            if (abs(delta.x) <= slop) continue
            claimed = true
        }
        pointer.consume()
        move(delta.x, !pointer.pressed)
    } while (pointer.pressed)
}

private fun DrawScope.drawSwitch(
    progress: Float,
    pressure: Float,
    lens: LiveLens,
    tones: DesktopTones,
) {
    val t = progress.coerceIn(0f, 1f)
    val travel = 4f * t * (1f - t)
    val rtl = layoutDirection == LayoutDirection.Rtl
    val rail = Size(size.width, 32.dp.toPx())
    val start = Offset(0f, center.y - rail.height / 2)
    val corner = CornerRadius(rail.height / 2)
    drawRoundRect(tones.raised, start, rail, corner)
    val stop = if (rtl) size.width * (1f - t) else size.width * t
    clipRect(left = if (rtl) stop else 0f, right = if (rtl) size.width else stop) {
        this@drawSwitch.drawRoundRect(tones.accent, start, rail, corner)
    }
    drawRoundRect(lerp(tones.subtle.copy(.5f), tones.accent, t), start, rail, corner, style = Stroke(1.dp.toPx()))
    val dx = Travel.toPx() * (progress.coerceIn(-.08f, 1.08f) - .5f)
    val knob = Offset(center.x + if (rtl) -dx else dx, center.y)
    val r = 12.dp.toPx()
    val lift = maxOf(pressure, travel)
    scale(1f + .27f * travel + .1f * lift, 1f + .15f * lift, knob) {
        if (travel > .01f) {
            lens.draw(drawContext.canvas.skiaCanvas, knob.x - r, knob.y - r, r * 2f, r * 2f, density)
        }
        drawCircle(lerp(tones.accent, tones.inverse, t), r, knob, alpha = 1f - .9f * travel)
        drawCircle(Color.White.copy(.32f + .54f * lift), r, knob, style = Stroke(1.dp.toPx()))
    }
}
