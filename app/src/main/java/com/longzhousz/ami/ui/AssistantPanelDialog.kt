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
import androidx.compose.runtime.saveable.rememberSaveable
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.collapse
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.dismiss
import androidx.compose.ui.semantics.expand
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
    expanded: Boolean,
    animateEntrance: Boolean,
) {
    var peekHeight = 0f
    var extraHeight = 0f
    var anchor by mutableFloatStateOf(if (expanded) -1f else 0f)

    var fraction by mutableFloatStateOf(
        if (expanded) {
            -1f
        } else if (animateEntrance) {
            .07f
        } else {
            0f
        },
    )
    var target by mutableStateOf<Float?>(anchor)

    fun drag(delta: Float) {
        if (peekHeight <= 0) return
        val offset = fraction * (if (fraction < 0) extraHeight else peekHeight) + delta
        fraction = if (offset < 0 && extraHeight > 0) (offset / extraHeight).coerceAtLeast(-1f) else (offset / peekHeight).coerceIn(0f, 1f)
    }
}

internal fun assistantPanelAnchor(
    fraction: Float,
    velocity: Float,
    flingThreshold: Float,
): Float =
    when {
        velocity <= -flingThreshold -> if (fraction > .1f) 0f else -1f
        velocity >= flingThreshold -> if (fraction < -.1f) 0f else 1f
        fraction <= -.35f -> -1f
        fraction >= .35f -> 1f
        else -> 0f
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
                var destination = motion.anchor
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
                            destination = assistantPanelAnchor(motion.fraction, tracker.calculateVelocity().y, flingThreshold)
                        }
                        break
                    }
                    if (dragging) {
                        motion.drag(delta.y)
                        change.consume()
                    } else if (travel.getDistance() > viewConfiguration.touchSlop) {
                        if (abs(travel.x) >= abs(travel.y)) {
                            change.consume()
                            break
                        }
                        dragging = true
                        val overSlop = travel * (1f - viewConfiguration.touchSlop / travel.getDistance())
                        motion.drag(overSlop.y)
                        change.consume()
                    }
                }
                motion.target = destination
            }
        } finally {
            if (motion.target == null) motion.target = motion.anchor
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
    leadingAction: @Composable () -> Unit = {},
    content: @Composable ColumnScope.(availableHeight: Dp) -> Unit,
) {
    val motion = rememberAssistantPanelMotion(onDismiss)
    val close = { motion.target = 1f }
    val target = motion.target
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
        val title = stringResource(R.string.settings_assistant_section)
        val handle = assistantPanelHandle(motion, dragEnabled, close)
        var panelBounds by remember { mutableStateOf<Rect?>(null) }
        val outsideTap by rememberUpdatedState(onBack ?: close)
        CompositionLocalProvider(LocalGlassBackdrop provides backdrop, LocalContentColor provides MaterialTheme.colorScheme.onSurface) {
            BoxWithConstraints(
                windowContent
                    .capture(Modifier.fillMaxSize())
                    .drawBehind { drawRect(Color.Black.copy(alpha = dim * (1f - motion.fraction.coerceAtLeast(0f)))) }
                    .pointerInput(Unit) {
                        awaitEachGesture {
                            val down = awaitFirstDown()

                            fun outside(position: Offset): Boolean = panelBounds?.contains(position) == false
                            if (outside(down.position) && stationaryRelease(down)?.let(::outside) == true) outsideTap()
                        }
                    }.safeDrawingPadding()
                    .clipToBounds(),
                contentAlignment = Alignment.BottomCenter,
            ) {
                val availableHeight = maxHeight
                val density = LocalDensity.current
                val typing = WindowInsets.ime.getBottom(density) > 0
                val peek = if (typing) availableHeight else (availableHeight * .56f).coerceIn(280.dp.coerceAtMost(availableHeight), availableHeight)
                val growth = (-motion.fraction).coerceIn(0f, 1f)
                val height = peek + (availableHeight - peek) * growth
                val margin = 1f - growth
                val compact = height < AssistantCompactHeight
                SideEffect {
                    motion.peekHeight = with(density) { peek.toPx() }
                    motion.extraHeight = with(density) { (availableHeight - peek).toPx() }
                }
                val shape = RoundedCornerShape((28.dp * margin))
                Column(
                    Modifier
                        .widthIn(max = 560.dp + (maxWidth - 560.dp).coerceAtLeast(0.dp) * growth)
                        .fillMaxWidth()
                        .height(height)
                        // Placement keeps pointer hits, popup backdrop sampling and toolbar in the same screen coordinates.
                        .offset { IntOffset(0, (motion.peekHeight * motion.fraction.coerceAtLeast(0f)).roundToInt()) }
                        .padding(horizontal = 12.dp * margin, vertical = if (compact) 0.dp else 8.dp * margin),
                ) {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .fillMaxHeight()
                            .testTag("experience-panel")
                            .semantics { paneTitle = title }
                            .onGloballyPositioned { panelBounds = it.boundsInRoot() },
                    ) {
                        Box(Modifier.fillMaxWidth()) {
                            Box(Modifier.align(Alignment.CenterStart)) { leadingAction() }
                            AssistantPanelGrip(handle.align(Alignment.Center).size(width = 80.dp, height = 48.dp))
                            CompositionLocalProvider(LocalWindowGlassBackdrop provides windowContent) { actions(Modifier.align(Alignment.CenterEnd)) }
                        }
                        WindowGlassPanel(shape, Modifier.weight(1f).fillMaxWidth()) { surface ->
                            CompositionLocalProvider(LocalWindowGlassBackdrop provides windowContent) {
                                Column(surface.clip(shape).padding(horizontal = 16.dp)) { content(height) }
                            }
                        }
                    }
                }
            }
            CompositionLocalProvider(LocalWindowGlassBackdrop provides windowContent) { overlays() }
        }
    }
}

@Composable
private fun rememberAssistantPanelMotion(onDismiss: () -> Unit): AssistantPanelMotion {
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
    var expanded by rememberSaveable { mutableStateOf(false) }
    val motion = remember { AssistantPanelMotion(expanded, enabled) }
    val target = motion.target
    LaunchedEffect(target, spec) {
        if (target == null) return@LaunchedEffect
        if (target != 1f) {
            expanded = target < 0
            motion.anchor = target
        }
        animate(motion.fraction, target, animationSpec = spec) { value, _ ->
            if (motion.target == target) motion.fraction = value.coerceIn(-1f, 1f)
        }
        if (target == 1f && motion.target == target) finish()
    }
    return motion
}

@Composable
private fun assistantPanelHandle(
    motion: AssistantPanelMotion,
    dragEnabled: Boolean,
    close: () -> Unit,
): Modifier {
    val closeLabel = stringResource(R.string.experience_collapse_assistant)
    val expandLabel = stringResource(R.string.assistant_expand_panel)
    val peekLabel = stringResource(R.string.assistant_peek_panel)
    return Modifier
        .testTag("experience-panel-handle")
        .clickable(onClickLabel = closeLabel, role = Role.Button, onClick = close)
        .then(if (dragEnabled) Modifier.dragAssistantPanel(motion) else Modifier)
        .semantics {
            contentDescription = closeLabel
            if (dragEnabled) {
                if (motion.anchor < 0f) {
                    collapse(peekLabel) {
                        motion.target = 0f
                        true
                    }
                } else {
                    expand(expandLabel) {
                        motion.target = -1f
                        true
                    }
                }
            }
            dismiss(closeLabel) {
                close()
                true
            }
        }
}
