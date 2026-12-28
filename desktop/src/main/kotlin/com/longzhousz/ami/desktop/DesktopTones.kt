package com.longzhousz.ami.desktop

import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal fun gray(level: Int): Color = Color(level, level, level)

internal enum class Appearance { System, Light, Dark }

internal val Appearance.label get() = desktopText("settings." + name.lowercase())

// The same neutral roles and type scale as Android Theme.kt, mapped to desktop Material.
@Immutable
internal class DesktopTones(
    val dark: Boolean,
) {
    private fun tone(
        light: Int,
        night: Int,
    ) = gray(if (dark) night else light)

    val paper = tone(0xF8, 0x10)
    val text = tone(0x18, 0xF5)
    val panel = tone(0xFF, 0x20)
    val raised = tone(0xE7, 0x2A)
    val accent = tone(0x0A, 0xFF)
    val inverse = tone(0xFF, 0x10)
    val subtle = tone(0x52, 0xC4)

    // Secondary labels over scrolling artwork must remain legible at either contrast extreme.
    val onGlass = tone(0x32, 0xE6)
    val tile = accent.copy(.065f)
    val edge = accent.copy(if (dark) .14f else .10f)
    val pendingLyric = tone(0x56, 0xBC)
    val trackGradient = listOf(subtle, accent)
    val remainingTrack = accent.copy(if (dark) .45f else .52f)
}

internal val night = DesktopTones(true)
internal val day = DesktopTones(false)
internal val LocalTones = staticCompositionLocalOf { night }
internal val ink @Composable get() = LocalTones.current.paper
internal val foreground @Composable get() = LocalTones.current.text
internal val panel @Composable get() = LocalTones.current.panel
internal val raisedPanel @Composable get() = LocalTones.current.raised
internal val tile @Composable get() = LocalTones.current.tile
internal val edge @Composable get() = LocalTones.current.edge
internal val accent @Composable get() = LocalTones.current.accent
internal val subtle @Composable get() = LocalTones.current.subtle
internal val pendingLyric @Composable get() = LocalTones.current.pendingLyric

internal fun desktopColors(tones: DesktopTones = night) =
    with(tones) {
        (if (dark) darkColors() else lightColors()).copy(
            primary = accent,
            primaryVariant = subtle,
            secondary = accent,
            secondaryVariant = subtle,
            background = paper,
            surface = panel,
            error = accent,
            onPrimary = inverse,
            onSecondary = inverse,
            onBackground = text,
            onSurface = text,
            onError = inverse,
        )
    }

private fun type(
    size: Int,
    line: Int,
    weight: FontWeight = FontWeight.Normal,
) = TextStyle(fontWeight = weight, fontSize = size.sp, lineHeight = line.sp)

private val desktopType =
    Typography(
        h4 = type(32, 40, FontWeight.Bold),
        h5 = type(28, 36, FontWeight.SemiBold),
        h6 = type(21, 28, FontWeight.SemiBold),
        subtitle1 = type(16, 24, FontWeight.SemiBold),
        subtitle2 = type(14, 20, FontWeight.SemiBold),
        body1 = type(16, 24),
        body2 = type(14, 21),
        button = type(14, 20, FontWeight.Medium),
        caption = type(13, 19),
        overline = type(12, 16, FontWeight.Medium),
    )
private val desktopShapes = Shapes(RoundedCornerShape(14.dp), RoundedCornerShape(24.dp), RoundedCornerShape(32.dp))

@Composable
internal fun DesktopTheme(
    vivid: Boolean = false,
    appearance: Appearance = Appearance.System,
    content: @Composable () -> Unit,
) {
    val dark = vivid || appearance == Appearance.Dark || (appearance == Appearance.System && isSystemInDarkTheme())
    val tones = if (dark) night else day
    MaterialTheme(colors = desktopColors(tones), typography = desktopType, shapes = desktopShapes) {
        CompositionLocalProvider(
            LocalTones provides tones,
            LocalContentColor provides tones.text,
            LocalContentAlpha provides 1f,
            LocalElevationOverlay provides null,
        ) {
            Atmosphere(vivid, content)
        }
    }
}

@Composable
internal fun Modifier.focusRing(
    source: InteractionSource,
    shape: Shape = CircleShape,
    inverse: Boolean = false,
    visible: Boolean = true,
): Modifier = if (source.collectIsFocusedAsState().value && visible) border(1.5.dp, if (inverse) ink else accent, shape) else this
