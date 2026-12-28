package com.longzhousz.ami.desktop

import androidx.compose.animation.core.*
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.material.CircularProgressIndicator
import androidx.compose.material.Icon
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Text
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Check
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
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
    dark: Boolean,
) = drawWithCache {
    val shape = DropOutline(size.width, size.height, 9.dp.toPx(), layoutDirection == LayoutDirection.Rtl)
    val outline = ActionOutline()
    val material =
        if (!dark) {
            Brush.verticalGradient(listOf(gray(38), gray(10)))
        } else {
            Brush.verticalGradient(
                0f to gray(255),
                .06f to gray(250).copy(.98f),
                .2f to gray(244).copy(.93f),
                .7f to gray(247).copy(.91f),
                .95f to gray(231).copy(.84f),
                1f to gray(250).copy(.93f),
            )
        }
    val rim =
        Brush.linearGradient(
            0f to Color.White,
            .36f to Color.White.copy(.35f),
            .62f to Color.White.copy(.24f),
            1f to Color.White,
        )
    val hairline = Stroke(1.dp.toPx())
    val outer = Stroke(6.dp.toPx())
    val inner = Stroke(3.5.dp.toPx())
    onDrawBehind {
        val path = outline.path
        path.rewind()
        shape.trace(outline, merged.value)
        if (focus.value) {
            drawPath(path, Color.White, style = outer)
            drawPath(path, gray(16), style = inner)
        }
        drawPath(path, material)
        drawPath(path, rim, style = hairline)
    }
}

@Composable
internal fun DropAction(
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
    val merged = state.merged
    val ready = enabled && !merged
    val join = animateFloatAsState(if (merged) 1f else 0f, spring(.77f, 196f), label = "merge")
    val title = state.title(label, progress, success, retry)
    val style = MaterialTheme.typography.button
    val measure = rememberTextMeasurer()
    val labelWidth =
        remember(label, progress, success, retry, measure, style) {
            listOf(label, progress, success, retry).maxOf { measure.measure(it, style, maxLines = 1).size.width }
        }
    val bodyWidth = with(LocalDensity.current) { labelWidth.toDp() + 36.dp }
    val height = with(LocalDensity.current) { maxOf(48.dp, style.lineHeight.toDp() + 16.dp) }
    val enter = remember { Animatable(1f) }
    LaunchedEffect(state) {
        if (state != ActionState.Idle) {
            enter.snapTo(0f)
            enter.animateTo(1f, tween(175))
        } else {
            enter.snapTo(1f)
        }
    }
    Row(
        Modifier
            .height(height)
            .pointerHoverIcon(if (ready) PointerIcon.Hand else PointerIcon.Default)
            .graphicsLayer { alpha = if (enabled || merged) 1f else .48f }
            .semantics {
                text = AnnotatedString(label)
                liveRegion = LiveRegionMode.Polite
                if (state != ActionState.Idle) stateDescription = title
                if (merged) disabled()
            }.then(if (ready) Modifier.buttonFeedback(source) else Modifier)
            .droplet(join, focus, LocalTones.current.dark)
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
        Box(Modifier.size(height).clearAndSetSemantics { }, contentAlignment = Alignment.Center) {
            when (state) {
                ActionState.Pending -> {
                    CircularProgressIndicator(Modifier.size(17.dp), ink, 2.dp)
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
    }
}
