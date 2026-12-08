package com.longzhousz.ami.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.longzhousz.ami.core.MotionTempo
import kotlin.math.abs

internal val GlassFieldShape = RoundedCornerShape(20.dp)

@Composable
internal fun glassFieldColors(): TextFieldColors {
    val colors = MaterialTheme.colorScheme
    return OutlinedTextFieldDefaults.colors(
        focusedBorderColor = colors.primary,
        unfocusedBorderColor = colors.outline.copy(alpha = .62f),
        focusedContainerColor = colors.surfaceContainerLowest.copy(alpha = .86f),
        unfocusedContainerColor = colors.surfaceContainerLow.copy(alpha = .62f),
        errorContainerColor = colors.errorContainer.copy(alpha = .34f),
    )
}

/** The row remains the single toggle/keyboard target. Only horizontal drags are owned by the track. */
@Composable
internal fun GlassSwitchThumb(
    checked: Boolean,
    enabled: Boolean = true,
    onCheckedChange: (Boolean) -> Unit,
) {
    var dragged by remember { mutableStateOf<Float?>(null) }
    val change by rememberUpdatedState(onCheckedChange)
    val motion = LocalMotionEnabled.current
    val quick = LocalMotionTempo.current == MotionTempo.Quick
    val target = dragged ?: if (checked) 1f else 0f
    val settled by animateFloatAsState(
        target,
        if (dragged != null || !motion) snap() else spring(dampingRatio = .72f, stiffness = if (quick) 940f else 520f),
        label = "switch-lens",
    )
    val position = dragged ?: if (motion) settled else target
    val currentPosition by rememberUpdatedState(position)
    val gesture = Modifier.switchTrackDrag(checked, enabled, LocalLayoutDirection.current == LayoutDirection.Rtl, { currentPosition }, { dragged = it }) { change(it) }
    Box(Modifier.size(52.dp, 48.dp).testTag("glass-switch-track").then(gesture), contentAlignment = Alignment.Center) {
        SwitchFace(position, enabled, motion)
    }
}

private val SwitchTravel = 20.dp

private fun Modifier.switchTrackDrag(
    checked: Boolean,
    enabled: Boolean,
    rtl: Boolean,
    position: () -> Float,
    onDrag: (Float?) -> Unit,
    onCheckedChange: (Boolean) -> Unit,
): Modifier =
    pointerInput(checked, enabled, rtl) {
        if (!enabled) return@pointerInput
        val travel = SwitchTravel.toPx() * if (rtl) -1f else 1f
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            val start = position().coerceIn(0f, 1f)
            var dragging = false
            try {
                do {
                    val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                    if (change.isConsumed) break
                    val delta = change.position - down.position
                    if (!dragging) {
                        if (abs(delta.y) > viewConfiguration.touchSlop && abs(delta.y) >= abs(delta.x)) break
                        if (abs(delta.x) <= viewConfiguration.touchSlop) continue
                        dragging = true
                    }
                    val fraction = (start + delta.x / travel).coerceIn(0f, 1f)
                    change.consume()
                    onDrag(fraction)
                    if (!change.pressed && (fraction >= .5f) != checked) onCheckedChange(!checked)
                } while (change.pressed)
            } finally {
                onDrag(null)
            }
        }
    }

@Composable
private fun SwitchFace(
    position: Float,
    enabled: Boolean,
    motion: Boolean,
) {
    val colors = MaterialTheme.colorScheme
    val t = position.coerceIn(0f, 1f)
    val travel = if (motion) 4f * t * (1f - t) else 0f
    val frame = Modifier.size(52.dp, 32.dp).graphicsLayer { alpha = if (enabled) 1f else .38f }
    val moving = travel > .01f
    val track: @Composable () -> Unit = {
        Box(
            Modifier
                .fillMaxSize()
                .clip(CircleShape)
                .background(colors.surfaceContainerHighest)
                .border(1.dp, lerp(colors.outline, colors.primary, t), CircleShape),
        ) {
            Spacer(Modifier.fillMaxHeight().fillMaxWidth(t).background(colors.primary, CircleShape))
        }
    }
    val knob: @Composable BoxScope.() -> Unit = {
        val tone = lerp(colors.onSurfaceVariant, colors.onPrimary, t)
        val lens =
            Modifier
                .align(Alignment.CenterStart)
                .offset(x = 4.dp + SwitchTravel * position.coerceIn(-.08f, 1.08f))
                .size(24.dp)
                .testTag("glass-switch-thumb")
                .graphicsLayer {
                    scaleX = 1f + .40f * travel
                    scaleY = 1f + .17f * travel
                    shape = CircleShape
                    shadowElevation = 2.dp.toPx()
                }
        val optics = if (moving) lens.liquidGlass(CircleShape, lensMotion = { travel }) else lens
        Spacer(
            optics
                .background(
                    Brush.verticalGradient(listOf(lerp(tone, Color.White, .38f).copy(alpha = 1f - .56f * travel), tone.copy(alpha = 1f - .82f * travel))),
                    CircleShape,
                ).border(1.dp, Color.White.copy(alpha = .48f), CircleShape),
        )
    }
    // Capture only the moving switch's track. Resting rows do not allocate a backdrop layer.
    if (moving) {
        GlassBackdropHost(frame, background = track, content = knob)
    } else {
        Box(frame) {
            track()
            knob()
        }
    }
}

@Composable
internal fun GlassChoiceRow(
    title: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    subtitle: String? = null,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .clip(GlassFieldShape)
            .background(if (selected) colors.primaryContainer.copy(alpha = .78f) else Color.Transparent)
            .selectable(selected, enabled = enabled, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                title,
                style = MaterialTheme.typography.bodyLarge,
                color =
                    if (!enabled) {
                        colors.onSurfaceVariant
                    } else if (selected) {
                        colors.onPrimaryContainer
                    } else {
                        colors.onSurface
                    },
            )
            if (subtitle != null && subtitle != title) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = if (selected) colors.onPrimaryContainer else colors.onSurfaceVariant)
        }
        if (selected) {
            Icon(Icons.Rounded.Check, null, Modifier.size(24.dp), tint = colors.onPrimaryContainer)
        }
    }
}

@Composable
internal fun GlassFieldClearButton(
    visible: Boolean,
    description: String,
    onClear: () -> Unit,
) {
    val motion = LocalAmiMotion.current
    val open = motion.millis(180, 125)
    val close = motion.millis(140, 100)
    AnimatedVisibility(
        visible,
        enter = scaleIn(tween(open), initialScale = .62f) + fadeIn(tween(open)),
        exit = scaleOut(tween(close), targetScale = .62f) + fadeOut(tween(close)),
    ) {
        IconButton(onClear, modifier = Modifier.size(48.dp), enabled = visible) {
            Box(
                Modifier.size(28.dp).background(MaterialTheme.colorScheme.surfaceContainerHighest, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Rounded.Close, description, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurface)
            }
        }
    }
}
