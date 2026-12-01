package com.longzhousz.ami.ui

import android.view.WindowManager
import androidx.compose.animation.core.animate
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.dismiss
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import com.longzhousz.ami.R
import com.longzhousz.ami.core.experience.ExperienceSpacing
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

/** Shared by the toolbar, panel placement and scrim. Only the handle changes its offset. */
private class AssistantPanelMotion(
    private val scope: CoroutineScope,
) {
    var height by mutableIntStateOf(0)
    var fraction by mutableFloatStateOf(0f)
        private set
    private var settling: Job? = null

    fun interrupt() {
        settling?.cancel()
    }

    fun reset() {
        interrupt()
        fraction = 0f
    }

    fun drag(delta: Float) {
        if (height > 0) fraction = (fraction + delta / height).coerceIn(0f, 1f)
    }

    fun settle(
        close: Boolean,
        onDismiss: () -> Unit,
    ) {
        interrupt()
        settling =
            scope.launch {
                animate(fraction, if (close) 1f else 0f, animationSpec = AmiMotion.sheet) { value, _ ->
                    fraction = value.coerceIn(0f, 1f)
                }
                if (close) onDismiss()
            }
    }
}

private fun assistantDragCloses(
    fraction: Float,
    velocity: Float,
    flingThreshold: Float,
): Boolean =
    when {
        fraction <= 0f || velocity <= -flingThreshold -> false
        velocity >= flingThreshold -> true
        else -> fraction >= .35f
    }

private fun Modifier.dragAssistantPanel(
    motion: AssistantPanelMotion,
    onDismiss: () -> Unit,
): Modifier =
    pointerInput(motion) {
        val flingThreshold = 800.dp.toPx()
        try {
            awaitEachGesture {
                val down = awaitFirstDown()
                motion.interrupt()
                val tracker = VelocityTracker()
                var travel = Offset.Zero
                tracker.addPosition(down.uptimeMillis, travel)
                var dragging = false
                var close = false
                while (true) {
                    val event = awaitPointerEvent()
                    val change = event.changes.singleOrNull()?.takeIf { it.id == down.id && !it.isConsumed } ?: break
                    val delta = change.positionChange()
                    // Local coordinates move with the panel. Accumulate physical deltas for release velocity.
                    travel += delta
                    tracker.addPosition(change.uptimeMillis, travel)
                    if (!change.pressed) {
                        if (dragging) {
                            change.consume()
                            close = assistantDragCloses(motion.fraction, tracker.calculateVelocity().y, flingThreshold)
                        }
                        break
                    }
                    if (dragging) {
                        motion.drag(delta.y)
                        change.consume()
                    } else if (travel.getDistance() > viewConfiguration.touchSlop) {
                        if (abs(travel.x) >= abs(travel.y) || (travel.y < 0f && motion.fraction == 0f)) break
                        dragging = true
                        val overSlop = travel * (1f - viewConfiguration.touchSlop / travel.getDistance())
                        motion.drag(overSlop.y)
                        change.consume()
                    }
                }
                if (motion.fraction > 0f) motion.settle(close, onDismiss)
            }
        } finally {
            motion.reset()
        }
    }

private suspend fun AwaitPointerEventScope.stationaryRelease(down: PointerInputChange): Offset? {
    while (true) {
        val change = awaitPointerEvent().changes.singleOrNull() ?: return null
        if (change.id != down.id || change.isConsumed || (change.position - down.position).getDistance() > viewConfiguration.touchSlop) return null
        if (!change.pressed) return change.position
    }
}

@Composable
private fun AssistantPanelGrip(modifier: Modifier = Modifier) {
    Box(modifier, contentAlignment = Alignment.Center) {
        Box(
            Modifier
                .width(32.dp)
                .height(6.dp)
                .background(MaterialTheme.colorScheme.surface, CircleShape)
                .padding(1.dp)
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.onSurfaceVariant, CircleShape),
        )
    }
}

internal val AssistantCompactHeight = 200.dp

@Composable
internal fun AssistantPanelDialog(
    dragEnabled: Boolean,
    onDismiss: () -> Unit,
    onBack: (() -> Unit)?,
    actions: @Composable (Modifier, dismiss: () -> Unit) -> Unit,
    overlays: @Composable () -> Unit,
    content: @Composable ColumnScope.(availableHeight: Dp) -> Unit,
) {
    val dismissed by rememberUpdatedState(onDismiss)
    val finish =
        remember {
            var done = false
            {
                if (!done) {
                    done = true
                    dismissed()
                }
            }
        }
    val backdrop = popupGlassBackdrop()
    Dialog(onDismissRequest = onBack ?: finish, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        val window = (LocalView.current.parent as? DialogWindowProvider)?.window
        val dim = remember(window) { window?.attributes?.dimAmount ?: .32f }
        val light = !MaterialTheme.colorScheme.isDark
        SideEffect {
            window?.let {
                it.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
                WindowCompat.getInsetsController(it, it.decorView).apply {
                    isAppearanceLightStatusBars = light
                    isAppearanceLightNavigationBars = light
                }
            }
        }
        val keyboard = LocalSoftwareKeyboardController.current
        val close =
            remember(keyboard, finish) {
                {
                    keyboard?.hide()
                    finish()
                }
            }
        val scope = rememberCoroutineScope()
        val motion = remember(scope) { AssistantPanelMotion(scope) }
        val currentClose by rememberUpdatedState(close)
        val collapse = stringResource(R.string.experience_collapse_assistant)
        val handle =
            if (dragEnabled) {
                Modifier.testTag("experience-panel-handle").dragAssistantPanel(motion) { currentClose() }.semantics {
                    contentDescription = collapse
                    dismiss(collapse) {
                        currentClose()
                        true
                    }
                }
            } else {
                null
            }
        var panelBounds by remember { mutableStateOf<Rect?>(null) }
        var actionsBounds by remember { mutableStateOf<Rect?>(null) }
        var gripBounds by remember { mutableStateOf<Rect?>(null) }
        val outsideTap by rememberUpdatedState(onBack ?: close)
        CompositionLocalProvider(LocalGlassBackdrop provides backdrop, LocalContentColor provides MaterialTheme.colorScheme.onSurface) {
            BoxWithConstraints(
                Modifier
                    .fillMaxSize()
                    .drawBehind { drawRect(Color.Black.copy(alpha = dim * (1f - motion.fraction))) }
                    .pointerInput(Unit) {
                        awaitEachGesture {
                            val down = awaitFirstDown()

                            fun outside(position: Offset): Boolean =
                                panelBounds?.contains(position) == false && actionsBounds?.contains(position) == false &&
                                    gripBounds?.contains(position) != true
                            if (outside(down.position) && stationaryRelease(down)?.let(::outside) == true) outsideTap()
                        }
                    }.safeDrawingPadding()
                    .clipToBounds()
                    .padding(horizontal = 12.dp),
                contentAlignment = Alignment.BottomCenter,
            ) {
                val availableHeight = maxHeight
                val compact = availableHeight < AssistantCompactHeight
                val shape = RoundedCornerShape(28.dp)
                Column(
                    Modifier
                        .widthIn(max = 560.dp)
                        .fillMaxWidth()
                        .onSizeChanged { motion.height = it.height }
                        // Placement keeps pointer hits, popup backdrop sampling and toolbar in the same screen coordinates.
                        .offset { IntOffset(0, (motion.height * motion.fraction).roundToInt()) }
                        .padding(vertical = if (compact) 0.dp else 8.dp),
                    verticalArrangement = Arrangement.spacedBy(ExperienceSpacing.Compact.groupDp.dp),
                ) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                        if (handle != null) {
                            DisposableEffect(Unit) { onDispose { gripBounds = null } }
                            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                                AssistantPanelGrip(handle.width(80.dp).height(48.dp).onGloballyPositioned { gripBounds = it.boundsInRoot() })
                            }
                        }
                        actions(Modifier.onGloballyPositioned { actionsBounds = it.boundsInRoot() }, close)
                    }
                    WindowGlassPanel(
                        shape,
                        Modifier
                            .fillMaxWidth()
                            .weight(1f, fill = false)
                            .height(570.dp)
                            .testTag("experience-panel")
                            .onGloballyPositioned { panelBounds = it.boundsInRoot() },
                    ) { surface ->
                        Column(surface.clip(shape).padding(horizontal = 16.dp)) { content(availableHeight) }
                    }
                }
            }
            overlays()
        }
    }
}
