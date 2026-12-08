package com.longzhousz.ami.ui

import android.view.WindowManager
import androidx.compose.animation.core.animate
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.dismiss
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import com.longzhousz.ami.R
import kotlin.math.abs
import kotlin.math.roundToInt

/** Shared by the toolbar, panel placement and scrim. The handle can interrupt its entrance and settling motion. */
private class AssistantPanelMotion(
    animateEntrance: Boolean,
) {
    var height by mutableIntStateOf(0)

    var fraction by mutableFloatStateOf(if (animateEntrance) .07f else 0f)
    var target by mutableStateOf<Float?>(0f)

    fun drag(delta: Float) {
        if (height > 0) fraction = (fraction + delta / height).coerceIn(0f, 1f)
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
): Modifier =
    pointerInput(motion) {
        val flingThreshold = 800.dp.toPx()
        try {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                motion.target = null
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
                        if (abs(travel.x) >= abs(travel.y) || (travel.y < 0f && motion.fraction == 0f)) {
                            change.consume()
                            break
                        }
                        dragging = true
                        val overSlop = travel * (1f - viewConfiguration.touchSlop / travel.getDistance())
                        motion.drag(overSlop.y)
                        change.consume()
                    }
                }
                motion.target = if (close) 1f else 0f
            }
        } finally {
            if (motion.target == null) motion.target = 0f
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
    actions: @Composable (Modifier) -> Unit,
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
    val enabled = LocalMotionEnabled.current
    val spec = LocalAmiMotion.current.sheet
    val motion = remember { AssistantPanelMotion(enabled) }
    val close = { motion.target = 1f }
    val target = motion.target
    LaunchedEffect(target, spec) {
        if (target == null) return@LaunchedEffect
        animate(motion.fraction, target, animationSpec = spec) { value, _ ->
            if (motion.target == target) motion.fraction = value.coerceIn(0f, 1f)
        }
        if (target == 1f && motion.target == target) finish()
    }
    val backdrop = popupGlassBackdrop()
    val windowContent = rememberDialogGlassLayer()
    Dialog(onDismissRequest = onBack ?: close, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        val window = (LocalView.current.parent as? DialogWindowProvider)?.window
        val dim = remember(window) { (window?.attributes?.dimAmount ?: .48f).coerceAtLeast(.48f) }
        SideEffect {
            window?.let {
                it.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
                WindowCompat.getInsetsController(it, it.decorView).apply {
                    isAppearanceLightStatusBars = false
                    isAppearanceLightNavigationBars = false
                }
            }
        }
        val keyboard = LocalSoftwareKeyboardController.current
        LaunchedEffect(target) { if (target == 1f) keyboard?.hide() }
        val collapse = stringResource(R.string.experience_collapse_assistant)
        val title = stringResource(R.string.settings_assistant_section)
        val handle =
            Modifier
                .testTag("experience-panel-handle")
                .clickable(onClickLabel = collapse, role = Role.Button, onClick = close)
                .then(if (dragEnabled) Modifier.dragAssistantPanel(motion) else Modifier)
                .semantics {
                    contentDescription = collapse
                    dismiss(collapse) {
                        close()
                        true
                    }
                }
        var panelBounds by remember { mutableStateOf<Rect?>(null) }
        val outsideTap by rememberUpdatedState(onBack ?: close)
        CompositionLocalProvider(LocalGlassBackdrop provides backdrop, LocalContentColor provides MaterialTheme.colorScheme.onSurface) {
            BoxWithConstraints(
                windowContent
                    .capture(Modifier.fillMaxSize())
                    .drawBehind { drawRect(Color.Black.copy(alpha = dim * (1f - motion.fraction))) }
                    .pointerInput(Unit) {
                        awaitEachGesture {
                            val down = awaitFirstDown()

                            fun outside(position: Offset): Boolean = panelBounds?.contains(position) == false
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
                ) {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .height(570.dp)
                            .testTag("experience-panel")
                            .semantics { paneTitle = title }
                            .onGloballyPositioned { panelBounds = it.boundsInRoot() },
                    ) {
                        Box(Modifier.fillMaxWidth()) {
                            AssistantPanelGrip(handle.align(Alignment.Center).size(width = 80.dp, height = 48.dp))
                            CompositionLocalProvider(LocalWindowGlassBackdrop provides windowContent) { actions(Modifier.align(Alignment.CenterEnd)) }
                        }
                        WindowGlassPanel(shape, Modifier.weight(1f).fillMaxWidth()) { surface ->
                            CompositionLocalProvider(LocalWindowGlassBackdrop provides windowContent) {
                                Column(surface.clip(shape).padding(horizontal = 16.dp)) { content(availableHeight) }
                            }
                        }
                    }
                }
            }
            CompositionLocalProvider(LocalWindowGlassBackdrop provides windowContent) { overlays() }
        }
    }
}
