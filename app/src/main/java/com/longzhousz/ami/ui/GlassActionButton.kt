package com.longzhousz.ami.ui

import androidx.compose.animation.core.*
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.longzhousz.ami.motion.ActionState
import com.longzhousz.ami.motion.DropOutline
import com.longzhousz.ami.motion.DropPath

internal class ActionOutline : DropPath {
    val path = Path()

    override fun moveTo(
        x: Float,
        y: Float,
    ) = path.moveTo(x, y)

    override fun lineTo(
        x: Float,
        y: Float,
    ) = path.lineTo(x, y)

    override fun cubicTo(
        x1: Float,
        y1: Float,
        x2: Float,
        y2: Float,
        x3: Float,
        y3: Float,
    ) = path.cubicTo(x1, y1, x2, y2, x3, y3)

    override fun close() = path.close()
}

private fun Modifier.droplet(
    merged: State<Float>,
    focus: State<Boolean>,
    base: Color,
    ink: Color,
) = drawWithCache {
    val shape = DropOutline(size.width, size.height, 9.dp.toPx(), layoutDirection == LayoutDirection.Rtl)
    val outline = ActionOutline()
    val material =
        Brush.verticalGradient(
            0f to lerp(base, Color.White, .28f),
            .07f to base,
            .25f to base.copy(.94f),
            .80f to base.copy(.91f),
            1f to base.copy(.84f),
        )
    val rim =
        Brush.linearGradient(
            0f to Color.White.copy(.85f),
            .36f to Color.White.copy(.24f),
            .62f to Color.White.copy(.12f),
            1f to Color.White.copy(.68f),
        )
    val hairline = Stroke(1.dp.toPx())
    val outer = Stroke(6.dp.toPx())
    val inner = Stroke(3.5.dp.toPx())
    onDrawBehind {
        val path = outline.path
        path.rewind()
        shape.trace(outline, merged.value)
        if (focus.value) {
            drawPath(path, base, style = outer)
            drawPath(path, ink, style = inner)
        }
        drawPath(path, material)
        drawPath(path, rim, style = hairline)
    }
}

@Composable
internal fun GlassActionButton(
    label: String,
    progress: String,
    state: ActionState,
    enabled: Boolean = true,
    success: String = "已保存",
    retry: String = "重试",
    onClick: () -> Unit,
) {
    val source = remember { MutableInteractionSource() }
    val focus = source.collectIsFocusedAsState()
    val held by source.collectIsPressedAsState()
    val motion = LocalAmiMotion.current
    val colors = MaterialTheme.colorScheme
    val ink = colors.onPrimary
    val merged = state.merged
    val ready = enabled && !merged
    val join =
        animateFloatAsState(
            when {
                merged -> 1f
                ready && held && motion.enabled -> .20f
                else -> 0f
            },
            motion.springSpec(.77f, 196f, 440f),
            label = "merge",
        )
    val title = state.title(label, progress, success, retry)
    val style = MaterialTheme.typography.labelLarge
    val measure = rememberTextMeasurer()
    val labelWidth =
        remember(label, progress, success, retry, measure, style) {
            listOf(label, progress, success, retry).maxOf { measure.measure(it, style, maxLines = 1).size.width }
        }
    val bodyWidth = with(LocalDensity.current) { labelWidth.toDp() + 36.dp }
    val enter = remember { Animatable(1f) }
    LaunchedEffect(state, motion) {
        if (state != ActionState.Idle && motion.enabled) {
            enter.snapTo(0f)
            enter.animateTo(1f, tween(motion.millis(175, 110)))
        } else {
            enter.snapTo(1f)
        }
    }
    Row(
        Modifier
            .height(48.dp)
            .graphicsLayer { alpha = if (enabled || merged) 1f else .48f }
            .semantics {
                text = AnnotatedString(label)
                liveRegion = LiveRegionMode.Polite
                if (state != ActionState.Idle) stateDescription = title
                if (merged) disabled()
            }.droplet(join, focus, colors.primary, ink)
            .clickable(interactionSource = source, indication = null, role = Role.Button, enabled = enabled || merged) { if (ready) onClick() },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.weight(1f, fill = false).width(bodyWidth).padding(horizontal = 18.dp), contentAlignment = Alignment.Center) {
            Text(
                title,
                Modifier.clearAndSetSemantics { }.graphicsLayer {
                    alpha = .56f + .44f * enter.value
                    translationY = (1f - enter.value) * 3.dp.toPx()
                },
                color = ink,
                maxLines = 1,
                style = style,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(9.dp))
        Box(Modifier.size(48.dp).clearAndSetSemantics { }, contentAlignment = Alignment.Center) {
            ActionGlyph(state, ink, enter.asState())
        }
    }
}

@Composable
private fun ActionGlyph(
    state: ActionState,
    ink: Color,
    enter: State<Float>,
) {
    val motion = LocalAmiMotion.current
    when (state) {
        ActionState.Pending -> {
            if (motion.enabled) {
                CircularProgressIndicator(modifier = Modifier.size(18.dp), color = ink, strokeWidth = 2.dp)
            } else {
                CircularProgressIndicator(progress = { .75f }, modifier = Modifier.size(18.dp), color = ink, strokeWidth = 2.dp)
            }
        }

        ActionState.Success -> {
            Icon(
                Icons.Rounded.Check,
                null,
                Modifier.size(21.dp).graphicsLayer {
                    scaleX = .6f + .4f * enter.value
                    scaleY = scaleX
                },
                ink,
            )
        }

        else -> {
            Icon(Icons.AutoMirrored.Rounded.ArrowForward, null, Modifier.size(20.dp), ink)
        }
    }
}
