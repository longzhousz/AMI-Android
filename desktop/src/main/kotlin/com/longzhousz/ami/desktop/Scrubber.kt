package com.longzhousz.ami.desktop

import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.LocalTextStyle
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.longzhousz.ami.core.durationLabel
import com.longzhousz.ami.playback.PlaybackState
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

@Composable
internal fun VolumeSlider(
    model: DesktopModel,
    modifier: Modifier,
) {
    GlassSlider(model.volume, desktopText("audio.volume"), modifier, preview = { it?.let(model::adjustVolume) }, commit = model::adjustVolume)
}

@Composable
internal fun MiniProgress(model: DesktopModel) {
    val state by model.player.state.collectAsState()
    key(state.id, state.currentIndex, state.queueRevision) {
        val target = state
        val duration = target.duration.coerceAtLeast(1)
        GlassSlider(
            (target.position.toFloat() / duration).coerceIn(0f, 1f),
            desktopText("player.position"),
            Modifier.fillMaxWidth(),
            enabled = target.duration > 0 && !target.buffering,
            compact = true,
            step = 5000f / duration,
            preview = {},
            commit = { model.player.seekAt((it * duration).toLong(), target) },
        )
    }
}

@Composable
internal fun Progress(
    model: DesktopModel,
    expanded: Boolean = false,
) {
    val state =
        model.player.state
            .collectAsState()
            .value
    PlaybackProgress(state, expanded) { model.player.seekAt(it, state) }
}

@Composable
internal fun PlaybackProgress(
    state: PlaybackState,
    expanded: Boolean = false,
    onSeek: (Long) -> Unit,
) {
    var remaining by remember { mutableStateOf(false) }
    key(state.id, state.currentIndex, state.queueRevision) {
        var preview by remember { mutableStateOf<Float?>(null) }
        val duration = state.duration.coerceAtLeast(1)
        val total = remember(state.duration) { durationLabel(state.duration) }
        // The pointer is local to the rail. If 9:59 becoming 10:00 moves its
        // left edge, the same stationary pointer will seek a different time.
        val style = LocalTextStyle.current.copy(fontSize = 12.sp, fontFeatureSettings = "tnum")
        val measure = rememberTextMeasurer()
        val density = LocalDensity.current
        val gutter =
            remember(total, style, measure, density) {
                with(density) {
                    measure
                        .measure("-" + total, style, softWrap = false)
                        .size.width
                        .toDp() + 8.dp
                }
            }
        val now = preview?.let { (it * duration).toLong() } ?: state.position
        val elapsed = remember(now / 1000) { durationLabel(now) }

        @Composable
        fun Timeline(modifier: Modifier) {
            GlassSlider(
                (state.position.toFloat() / duration).coerceIn(0f, 1f),
                desktopText("player.position"),
                modifier.semantics { stateDescription = "$elapsed / $total" },
                enabled = state.duration > 0 && !state.buffering,
                step = 5_000f / duration,
                preview = { preview = it },
                commit = { onSeek((it * duration).toLong()) },
            )
        }
        if (expanded) Timeline(Modifier.fillMaxWidth())
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            Text(
                elapsed,
                Modifier.width(gutter).padding(horizontal = 4.dp),
                textAlign = if (expanded) TextAlign.Start else TextAlign.End,
                color = if (preview == null) subtle else accent,
                style = style,
                maxLines = 1,
            )
            if (expanded) Spacer(Modifier.weight(1f)) else Timeline(Modifier.weight(1f))
            val right = if (remaining) "-" + durationLabel((state.duration - now).coerceAtLeast(0)) else total
            Text(
                right,
                Modifier
                    .width(gutter)
                    .height(32.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .clickable(onClickLabel = desktopText(if (remaining) "player.total" else "player.remaining")) { remaining = !remaining }
                    .padding(horizontal = 4.dp)
                    .wrapContentHeight(),
                color = subtle,
                style = style,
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

private suspend fun PointerInputScope.scrub(
    focus: FocusRequester,
    inset: Dp,
    current: () -> Float,
    expansion: () -> Float,
    commit: () -> (Float) -> Unit,
    preview: (Float?) -> Unit,
) {
    awaitEachGesture {
        val down = awaitFirstDown()
        if (down.type == PointerType.Mouse && !currentEvent.buttons.isPrimaryPressed) return@awaitEachGesture
        down.consume()
        focus.requestFocus()
        // Freeze the target at press, so a late release cannot seek the next queue item.
        val finish = commit()
        val radius = ThumbWidth.toPx() * thumbScale(expansion()) / 2
        val grab = SliderGrab(down.position.x, size.width, inset.toPx(), current(), radius)
        try {
            var pointer = down
            while (true) {
                val position = grab.position(pointer.position.x)
                position?.let(preview)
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
            preview(null)
        }
    }
}

@Composable
private fun GlassSlider(
    value: Float,
    label: String,
    modifier: Modifier,
    enabled: Boolean = true,
    step: Float = .05f,
    compact: Boolean = false,
    preview: (Float?) -> Unit,
    commit: (Float) -> Unit,
) {
    var held by remember { mutableStateOf(false) }
    var lastDrag by remember { mutableStateOf<Float?>(null) }
    val onScreen by rememberUpdatedState(value)
    val onPreview by rememberUpdatedState(preview)
    val onCommit by rememberUpdatedState(commit)
    val interaction = remember { MutableInteractionSource() }
    val focus = remember { FocusRequester() }
    val hovering by interaction.collectIsHoveredAsState()
    val focused by interaction.collectIsFocusedAsState()
    val tones = LocalTones.current
    val rail =
        if (compact) {
            tones.edge
        } else if (enabled) {
            tones.remainingTrack
        } else {
            tones.accent.copy(.20f)
        }
    val inset = if (compact) 3.dp else 10.dp
    val lens = rememberLens(GlassFinish.Thumb)
    val expand = sliderExpansion(held, hovering, focused)
    val fraction = if (held) lastDrag ?: value else value
    val lag = dragLag(lastDrag)
    val input =
        Modifier
            .focusRequester(focus)
            .hoverable(interaction)
            .pointerHoverIcon(PointerIcon.Hand)
            .pointerInput(inset) {
                scrub(focus, inset, { onScreen }, { expand.value }, { onCommit }) {
                    held = it != null
                    if (it != null) lastDrag = it
                    onPreview(it)
                }
            }.onKeyEvent { event ->
                val next = sliderKey(event, value, step) ?: return@onKeyEvent false
                onCommit(next)
                true
            }.focusable(enabled, interaction)
    Canvas(
        modifier
            .height(if (compact) 14.dp else 32.dp)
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
        val pad = inset.toPx().coerceAtMost(size.width * .5f)
        val start = Offset(pad, center.y)
        val end = Offset(size.width - pad, center.y)
        val point = Offset(pad + (end.x - pad) * fraction, center.y)
        val amount = expand.value
        val width = if (compact) (2.5f + 2f * amount).dp.toPx() else (4f + 2f * amount).dp.toPx()
        drawLine(rail, start, end, width, StrokeCap.Round)
        if (!enabled) return@Canvas
        drawLine(Brush.horizontalGradient(tones.trackGradient), start, point, width, StrokeCap.Round)
        if (compact) {
            if (amount > .01f) drawCircle(tones.accent, 5.dp.toPx() * amount, point)
            return@Canvas
        }
        val travel = abs(lag()) * (end.x - pad)
        val stretch = 1f + (travel / ThumbWidth.toPx() * .22f).coerceAtMost(.18f) * amount
        drawThumb(point, amount, focused, lens, stretch, tones)
    }
}

// Read in the draw pass. Keep the last drag target on release so the contour
// settles naturally without following playback ticks.
@Composable
private fun dragLag(target: Float?): () -> Float {
    if (target == null) return { 0f }
    val follower = animateFloatAsState(target, spring(1f, 600f), visibilityThreshold = .0005f)
    return { target - follower.value }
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
    stretch: Float,
    tones: DesktopTones,
) {
    // Scale the canvas around the track value. The filter and geometry can survive the entire gesture.
    val pill = Size(ThumbWidth.toPx(), 20.dp.toPx())
    val top = point - Offset(pill.width / 2, pill.height / 2)
    val radius = CornerRadius(pill.height / 2)
    val clear = ((amount - .2f) / .8f).coerceIn(0f, 1f)
    scale(thumbScale(amount) * stretch, (.57f + .43f * amount) / stretch, point) {
        drawRoundRect(Color.Black.copy(.32f), top + Offset(0f, 1.5.dp.toPx()), pill, radius)
        if (clear > 0f) lens.draw(drawContext.canvas.skiaCanvas, top.x, top.y, pill.width, pill.height, density)
        drawRoundRect(tones.accent.copy(alpha = 1f - clear), top, pill, radius)
        val contour = if (focused) tones.accent else Color.White.copy(.45f * clear)
        drawRoundRect(contour, top, pill, radius, style = Stroke(1.dp.toPx()))
        if (focused && clear < 1f) drawCircle(tones.inverse.copy(alpha = 1f - clear), 3.5.dp.toPx(), point)
    }
}
