package com.longzhousz.ami.desktop

import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.longzhousz.ami.core.durationLabel
import kotlin.math.abs

internal fun scrubPosition(
    pointerX: Float,
    width: Int,
    inset: Float,
): Float = ((pointerX - inset) / (width - 2f * inset).coerceAtLeast(1f)).coerceIn(0f, 1f)

// The pointer keeps the same grab point when the pill expands. A click on the rail still jumps.
internal class SliderGrab(
    private val down: Float,
    private val width: Int,
    private val inset: Float,
    value: Float,
    halfPill: Float,
) {
    private val offset = down - (inset + value * (width - 2 * inset))
    private val anchored = abs(offset) <= halfPill
    private var moved = false

    fun position(x: Float): Float? {
        if (width <= 2 * inset) return null
        if (anchored && !moved && abs(x - down) < .5f) return null
        moved = true
        return scrubPosition(if (anchored) x - offset else x, width, inset)
    }
}

private fun thumbScale(amount: Float) = .545f + .455f * amount

private val ThumbWidth = 32.dp
internal val remainingTrack = Color.White.copy(.45f)

@Composable
internal fun VolumeSlider(
    model: DesktopModel,
    modifier: Modifier,
) {
    GlassSlider(model.volume, desktopText("audio.volume"), modifier, preview = { it?.let(model::adjustVolume) }, commit = model::adjustVolume)
}

@Composable
internal fun Progress(model: DesktopModel) {
    val state =
        model.player.state
            .collectAsState()
            .value
    var remaining by remember { mutableStateOf(false) }
    key(state.id, state.currentIndex, state.queueRevision) {
        var preview by remember { mutableStateOf<Float?>(null) }
        val duration = state.duration.coerceAtLeast(1)
        val now = preview?.let { (it * duration).toLong() } ?: state.position
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            Text(durationLabel(now), color = if (preview == null) subtle else accent, fontSize = 12.sp, maxLines = 1)
            GlassSlider(
                (state.position.toFloat() / duration).coerceIn(0f, 1f),
                desktopText("player.position"),
                Modifier.weight(1f),
                enabled = state.duration > 0 && !state.buffering,
                step = 5_000f / duration,
                preview = { preview = it },
                commit = { model.player.seekAt((it * duration).toLong(), state) },
            )
            val right = if (remaining) "−" + durationLabel((state.duration - now).coerceAtLeast(0)) else durationLabel(state.duration)
            Text(
                right,
                Modifier.clip(CircleShape).clickable(onClickLabel = desktopText("player.remaining")) { remaining = !remaining },
                color = subtle,
                fontSize = 12.sp,
                maxLines = 1,
            )
        }
    }
}

private fun sliderKey(
    event: KeyEvent,
    value: Float,
    step: Float,
): Float? {
    if (event.isCtrlPressed || event.type != KeyEventType.KeyDown) return null
    return when (event.key) {
        Key.DirectionRight, Key.DirectionUp -> value + step
        Key.DirectionLeft, Key.DirectionDown -> value - step
        Key.MoveHome -> 0f
        Key.MoveEnd -> 1f
        else -> return null
    }.coerceIn(0f, 1f)
}

@Composable
private fun GlassSlider(
    value: Float,
    label: String,
    modifier: Modifier,
    enabled: Boolean = true,
    step: Float = .05f,
    preview: (Float?) -> Unit,
    commit: (Float) -> Unit,
) {
    var thumb by remember { mutableStateOf<Float?>(null) }
    val onScreen by rememberUpdatedState(value)
    val onPreview by rememberUpdatedState(preview)
    val onCommit by rememberUpdatedState(commit)
    val interaction = remember { MutableInteractionSource() }
    val focus = remember { FocusRequester() }
    val hovering by interaction.collectIsHoveredAsState()
    val focused by interaction.collectIsFocusedAsState()
    val rail = if (enabled) remainingTrack else Color.White.copy(.20f)
    val lens = rememberLens(GlassFinish.Thumb)
    val expand = sliderExpansion(thumb != null, hovering, focused)
    val fraction = thumb ?: value
    val input =
        Modifier
            .focusRequester(focus)
            .hoverable(interaction)
            .pointerHoverIcon(PointerIcon.Hand)
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                val padding = 10.dp.toPx()
                awaitEachGesture {
                    val down = awaitFirstDown()
                    down.consume()
                    focus.requestFocus()
                    // Freeze the target at press, so a late release cannot seek the next queue item.
                    val finish = onCommit
                    val radius = ThumbWidth.toPx() * thumbScale(expand.value) / 2
                    val grab = SliderGrab(down.position.x, size.width, padding, onScreen, radius)
                    thumb = onScreen
                    try {
                        var pointer = down
                        while (true) {
                            val position = grab.position(pointer.position.x)
                            position?.let {
                                thumb = it
                                onPreview(it)
                            }
                            if (!pointer.pressed) {
                                position?.let(finish)
                                break
                            }
                            val next = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                            if (next.isConsumed) break
                            next.consume()
                            pointer = next
                        }
                    } finally {
                        thumb = null
                        onPreview(null)
                    }
                }
            }.onKeyEvent { event ->
                val next = sliderKey(event, value, step) ?: return@onKeyEvent false
                onCommit(next)
                true
            }.focusable(enabled, interaction)
    Canvas(
        modifier
            .height(32.dp)
            .semantics {
                contentDescription = label
                progressBarRangeInfo = ProgressBarRangeInfo(fraction, 0f..1f)
                if (!enabled) {
                    disabled()
                } else {
                    setProgress {
                        onCommit(it.coerceIn(0f, 1f))
                        true
                    }
                }
            }.then(if (enabled) input else Modifier),
    ) {
        val pad = 10.dp.toPx().coerceAtMost(size.width * .5f)
        val start = Offset(pad, center.y)
        val end = Offset(size.width - pad, center.y)
        val point = Offset(pad + (end.x - pad) * fraction, center.y)
        val amount = expand.value
        val width = (4f + 2f * amount).dp.toPx()
        drawLine(rail, start, end, width, StrokeCap.Round)
        if (!enabled) return@Canvas
        drawLine(Brush.horizontalGradient(trackGradient), start, point, width, StrokeCap.Round)
        drawThumb(point, amount, focused, lens)
    }
}

@Composable
private fun sliderExpansion(
    held: Boolean,
    hovering: Boolean,
    focused: Boolean,
): State<Float> {
    val target =
        when {
            held -> 1f
            hovering -> .24f
            focused -> .14f
            else -> 0f
        }
    return animateFloatAsState(target, spring(.76f, 460f))
}

private fun DrawScope.drawThumb(
    point: Offset,
    amount: Float,
    focused: Boolean,
    lens: LiveLens,
) {
    // Scale the canvas around the track value. The filter and geometry can survive the entire gesture.
    val pill = Size(ThumbWidth.toPx(), 20.dp.toPx())
    val top = point - Offset(pill.width / 2, pill.height / 2)
    val radius = CornerRadius(pill.height / 2)
    val clear = ((amount - .2f) / .8f).coerceIn(0f, 1f)
    scale(thumbScale(amount), .57f + .43f * amount, point) {
        drawRoundRect(Color.Black.copy(.32f), top + Offset(0f, 1.5.dp.toPx()), pill, radius)
        if (clear > 0f) lens.draw(drawContext.canvas.skiaCanvas, top.x, top.y, pill.width, pill.height, density)
        drawRoundRect(accent.copy(alpha = 1f - clear), top, pill, radius)
        val contour = if (focused) Color.White else Color.White.copy(.45f * clear)
        drawRoundRect(contour, top, pill, radius, style = Stroke(1.dp.toPx()))
        if (focused && clear < 1f) drawCircle(ink.copy(alpha = 1f - clear), 3.5.dp.toPx(), point)
    }
}
