package com.longzhousz.ami.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogWindowProvider
import com.longzhousz.ami.core.MotionTempo

private val LocalDialogProgress = compositionLocalOf<State<Float>?> { null }
private val LocalDialogOpen = compositionLocalOf { true }

/** Holds the last payload while its native window is closing. A new request can reverse the same transition. */
@Composable
internal fun <T : Any> GlassDialogHost(
    target: T?,
    content: @Composable (T) -> Unit,
) {
    val enabled = LocalMotionEnabled.current
    var retained by remember { mutableStateOf<T?>(null) }
    if (!enabled && target == null) {
        SideEffect { retained = null }
        return
    }
    val shown = target ?: retained ?: return
    val open = target != null
    if (target != null) SideEffect { retained = target }
    val progress = remember { Animatable(if (enabled) 0f else 1f) }
    val duration = LocalAmiMotion.current.millis(220, 145)
    val stiffness = if (LocalMotionTempo.current == MotionTempo.Quick) 1050f else 580f
    LaunchedEffect(open, duration) {
        when {
            !enabled -> progress.snapTo(1f)
            open -> progress.animateTo(1f, spring(dampingRatio = .68f, stiffness = stiffness))
            else -> progress.animateTo(0f, tween(duration))
        }
        if (!open) retained = null
    }
    CompositionLocalProvider(LocalDialogProgress provides progress.asState(), LocalDialogOpen provides open) { content(shown) }
}

@Composable
internal fun GlassDialogHost(
    visible: Boolean,
    content: @Composable () -> Unit,
) {
    GlassDialogHost(if (visible) Unit else null) { content() }
}

@Composable
internal fun glassDialogDismiss(onDismiss: () -> Unit): () -> Unit {
    val open = LocalDialogOpen.current
    return { if (open) onDismiss() }
}

/** Materialize inside the Dialog, where LocalView belongs to the window that owns the dim layer. */
internal fun Modifier.glassDialogMotion(): Modifier =
    composed {
        val progress = LocalDialogProgress.current
        val open = LocalDialogOpen.current
        val window = (LocalView.current.parent as? DialogWindowProvider)?.window
        if (window != null) {
            val fullDim = remember(window) { window.attributes.dimAmount }
            LaunchedEffect(window, progress) {
                if (progress != null) snapshotFlow { progress.value }.collect { window.setDimAmount(fullDim * it.coerceIn(0f, 1f)) }
            }
        }
        val panel =
            if (progress == null) {
                this
            } else {
                graphicsLayer {
                    alpha = progress.value.coerceIn(0f, 1f)
                    translationY = 8.dp.toPx() * (1f - progress.value)
                    scaleX = .94f + .06f * progress.value
                    scaleY = scaleX
                }
            }
        if (open) {
            panel
        } else {
            panel.clearAndSetSemantics {}.onPreviewKeyEvent { true }.pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() }
                }
            }
        }
    }
