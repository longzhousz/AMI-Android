package com.longzhousz.ami.desktop

import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.darkColors
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp

internal fun gray(level: Int): Color = Color(level, level, level)

internal val ink = gray(16)
internal val panel = gray(35)
internal val raisedPanel = gray(53)
internal val tile = Color.White.copy(.065f)
internal val edge = Color.White.copy(.14f)
internal val accent = gray(246)
internal val subtle = gray(207)
internal val pendingLyric = gray(188)
internal val trackGradient = listOf(subtle, Color.White)

// Supply all roles, including the defaults used by dropdowns, text fields and switches.
internal fun desktopColors() =
    darkColors(
        primary = accent,
        primaryVariant = subtle,
        secondary = accent,
        secondaryVariant = subtle,
        background = ink,
        surface = panel,
        error = Color.White,
        onPrimary = ink,
        onSecondary = ink,
        onBackground = Color.White,
        onSurface = Color.White,
        onError = ink,
    )

@Composable
internal fun Modifier.focusRing(
    source: InteractionSource,
    shape: Shape = CircleShape,
    inverse: Boolean = false,
    visible: Boolean = true,
): Modifier = if (source.collectIsFocusedAsState().value && visible) border(1.5.dp, if (inverse) ink else accent, shape) else this
