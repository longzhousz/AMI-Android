package com.longzhousz.ami.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp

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

/** The parent row owns toggling, focus and the Switch role. The lens travels within its track. */
@Composable
internal fun GlassSwitchThumb(
    checked: Boolean,
    enabled: Boolean = true,
) {
    val position by animateFloatAsState(if (checked) 1f else 0f, spring(dampingRatio = .88f, stiffness = 520f), label = "switch-lens")
    val colors = MaterialTheme.colorScheme
    val t = position.coerceIn(0f, 1f)
    val travel = 4f * t * (1f - t)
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
                .offset(x = 4.dp + 20.dp * t)
                .size(24.dp)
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
    AnimatedVisibility(visible, enter = scaleIn(initialScale = .62f) + fadeIn(), exit = scaleOut(targetScale = .62f) + fadeOut()) {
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
