package com.longzhousz.ami.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.longzhousz.ami.core.experience.ExperienceSurfaceRole

private val ConfirmThumbSize = 48.dp

private class ConfirmSlideState(
    initial: Float,
) {
    var progress by mutableFloatStateOf(initial)
    var dragging by mutableStateOf(false)
    var keyHeld by mutableStateOf(false)

    fun handleKey(
        event: KeyEvent,
        rtl: Boolean,
        confirm: () -> Unit,
    ): Boolean {
        if (event.key == Key.Enter || event.key == Key.NumPadEnter || event.key == Key.Spacebar) {
            keyHeld = event.type == KeyEventType.KeyDown
            if (!keyHeld) progress = 0f
            return true
        }
        if (event.type != KeyEventType.KeyDown) return false
        when (event.key) {
            Key.MoveEnd -> {
                confirm()
            }

            Key.MoveHome -> {
                progress = 0f
            }

            Key.DirectionLeft, Key.DirectionRight -> {
                val forward = (event.key == Key.DirectionRight) != rtl
                progress = (progress + if (forward) .1f else -.1f).coerceIn(0f, 1f)
                if (progress >= 1f) confirm()
            }

            else -> {
                return false
            }
        }
        return true
    }
}

private suspend fun PointerInputScope.readConfirmationDrag(
    state: ConfirmSlideState,
    rtl: Boolean,
    thumbPosition: () -> Float,
    confirm: () -> Unit,
) {
    val thumb = ConfirmThumbSize.toPx()
    awaitEachGesture {
        val down = awaitFirstDown()
        val start = if (rtl) size.width - down.position.x else down.position.x
        val travel = size.width - thumb
        val initial = thumbPosition()
        val thumbStart = travel * initial
        val thumbTop = (size.height - thumb) / 2
        if (travel <= 0f || start !in thumbStart..(thumbStart + thumb) || down.position.y !in thumbTop..(thumbTop + thumb)) return@awaitEachGesture
        down.consume()
        state.progress = initial
        state.dragging = true
        try {
            do {
                val event = awaitPointerEvent()
                val change = event.changes.singleOrNull() ?: break
                if (change.id != down.id || change.isConsumed || change.position.y !in 0f..size.height.toFloat()) break
                val delta = (change.position.x - down.position.x) * if (rtl) -1f else 1f
                state.progress = (initial + delta / travel).coerceIn(0f, 1f)
                change.consume()
                if (!change.pressed) {
                    if (state.progress >= .9f && delta >= viewConfiguration.touchSlop) confirm()
                    break
                }
            } while (true)
        } finally {
            state.dragging = false
            state.progress = 0f
        }
    }
}

/** The knob must be picked up at the start. The rest of the track never responds to taps. */
@Composable internal fun GlassSlideToConfirm(
    label: String,
    pendingLabel: String,
    pending: Boolean,
    modifier: Modifier = Modifier,
    onConfirm: () -> Unit,
) {
    val confirm by rememberUpdatedState(onConfirm)
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val state = remember(pending) { ConfirmSlideState(if (pending) 1f else 0f) }
    var focused by remember { mutableStateOf(false) }
    val motion = LocalAmiMotion.current
    val settled by animateFloatAsState(state.progress, motion.springSpec(1f, 580f, 950f), label = "confirm-thumb")
    val position = if (state.dragging || state.keyHeld) state.progress else settled
    val thumbPosition = rememberUpdatedState(position)
    val shape = CircleShape
    val colors = MaterialTheme.colorScheme

    LaunchedEffect(state.keyHeld, pending) {
        if (state.keyHeld && !pending) {
            val start = withFrameMillis { it }
            while (state.progress < 1f) state.progress = withFrameMillis { ((it - start) / 700f).coerceIn(0f, 1f) }
            confirm()
        }
    }
    BoxWithConstraints(
        modifier
            .widthIn(max = 360.dp)
            .fillMaxWidth()
            .clip(shape)
            .border(if (focused) 2.dp else 1.dp, if (focused) colors.primary else colors.outlineVariant, shape)
            .onFocusChanged {
                focused = it.isFocused
                if (!focused && !state.dragging && !pending) {
                    state.keyHeld = false
                    state.progress = 0f
                }
            }.onKeyEvent { event ->
                !pending && state.handleKey(event, rtl) { confirm() }
            }.semantics(mergeDescendants = true) {
                progressBarRangeInfo = ProgressBarRangeInfo(state.progress, 0f..1f)
                if (pending) {
                    disabled()
                    liveRegion = LiveRegionMode.Polite
                } else {
                    onClick(label = label) {
                        confirm()
                        true
                    }
                    setProgress {
                        state.progress = it.coerceIn(0f, 1f)
                        if (state.progress == 1f) confirm()
                        true
                    }
                }
            }.focusable(enabled = !pending)
            .pointerInput(pending, rtl) {
                if (pending) return@pointerInput
                readConfirmationDrag(state, rtl, { thumbPosition.value }) { confirm() }
            },
    ) {
        val travel = (maxWidth - ConfirmThumbSize).coerceAtLeast(0.dp)
        ConfirmTrack(if (pending) pendingLabel else label, pending, position, travel, state.dragging)
    }
}

@Composable
private fun ConfirmTrack(
    label: String,
    pending: Boolean,
    position: Float,
    travel: Dp,
    dragging: Boolean,
) {
    val colors = MaterialTheme.colorScheme
    GlassBackdropHost(background = {
        Box(Modifier.fillMaxSize().background(colors.surfaceContainerHigh)) {
            if (position > 0f) Box(Modifier.width(ConfirmThumbSize / 2 + travel * position).fillMaxHeight().background(colors.errorContainer))
        }
    }) {
        Text(
            label,
            Modifier
                .align(Alignment.Center)
                .heightIn(min = 48.dp)
                .wrapContentHeight()
                .padding(horizontal = 48.dp, vertical = 4.dp),
            style = MaterialTheme.typography.labelLarge,
            color = colors.onSurface,
        )
        Box(
            Modifier
                .align(Alignment.CenterStart)
                .offset(x = travel * position)
                .size(ConfirmThumbSize)
                .padding(3.dp)
                .liquidGlass(CircleShape, ExperienceSurfaceRole.Floating, lensMotion = { if (dragging) 1f else 0f }),
            contentAlignment = Alignment.Center,
        ) {
            if (pending) {
                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            } else {
                Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = colors.onSurface)
            }
        }
        Spacer(Modifier.fillMaxWidth().height(48.dp))
    }
}
