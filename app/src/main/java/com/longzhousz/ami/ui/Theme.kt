package com.longzhousz.ami.ui

import android.app.Activity
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import com.longzhousz.ami.core.MotionTempo

internal val LocalMotionTempo = compositionLocalOf { MotionTempo.Default }

// Set every role, including fixed tones: Material defaults otherwise reintroduce a purple
// selection handle, switch track, ripple or date picker even on a neutral surface.
private fun monochromeColors(dark: Boolean): ColorScheme {
    fun tone(
        light: Int,
        night: Int = light,
    ): Color {
        val level = if (dark) night else light
        return Color(level, level, level)
    }
    val paper = tone(0xF8, 0x10)
    val ink = tone(0x18, 0xF5)
    val accent = tone(0x0A, 0xFF)
    val onAccent = tone(0xFF, 0x10)
    val selected = tone(0xE0, 0x3A)
    val quiet = tone(0xEB, 0x2C)
    val secondaryInk = tone(0x52, 0xC4)
    return ColorScheme(
        primary = accent,
        onPrimary = onAccent,
        primaryContainer = selected,
        onPrimaryContainer = accent,
        inversePrimary = onAccent,
        secondary = tone(0x3C, 0xDB),
        onSecondary = onAccent,
        secondaryContainer = quiet,
        onSecondaryContainer = ink,
        tertiary = tone(0x5E, 0xB4),
        onTertiary = onAccent,
        tertiaryContainer = selected,
        onTertiaryContainer = ink,
        background = paper,
        onBackground = ink,
        surface = paper,
        onSurface = ink,
        surfaceVariant = quiet,
        onSurfaceVariant = secondaryInk,
        surfaceTint = accent,
        inverseSurface = tone(0x24, 0xED),
        inverseOnSurface = onAccent,
        error = tone(0x00, 0xFF),
        onError = onAccent,
        errorContainer = tone(0xD6, 0x44),
        onErrorContainer = accent,
        outline = tone(0x72, 0x98),
        outlineVariant = tone(0xD3, 0x43),
        scrim = Color.Black,
        surfaceBright = tone(0xFF, 0x38),
        surfaceDim = tone(0xD8, 0x10),
        surfaceContainer = tone(0xEE, 0x20),
        surfaceContainerHigh = tone(0xE7, 0x2A),
        surfaceContainerHighest = selected,
        surfaceContainerLow = tone(0xFF, 0x18),
        surfaceContainerLowest = tone(0xFF, 0x08),
        primaryFixed = tone(0xE2),
        primaryFixedDim = tone(0xC6),
        onPrimaryFixed = tone(0x12),
        onPrimaryFixedVariant = tone(0x3C),
        secondaryFixed = tone(0xEA),
        secondaryFixedDim = tone(0xCE),
        onSecondaryFixed = tone(0x18),
        onSecondaryFixedVariant = tone(0x40),
        tertiaryFixed = tone(0xDD),
        tertiaryFixedDim = tone(0xC3),
        onTertiaryFixed = tone(0x12),
        onTertiaryFixedVariant = tone(0x3C),
    )
}

internal val AmiLightColors = monochromeColors(dark = false)
internal val AmiDarkColors = monochromeColors(dark = true)
internal val FavoritesColors =
    AmiDarkColors.copy(
        surfaceContainer = Color(0xFF1B1B1B),
        surfaceContainerHigh = Color(0xFF262626),
    )

private val GlassShapes =
    Shapes(
        extraSmall = RoundedCornerShape(8.dp),
        small = RoundedCornerShape(14.dp),
        medium = RoundedCornerShape(20.dp),
        large = RoundedCornerShape(28.dp),
        extraLarge = RoundedCornerShape(38.dp),
    )

// Android's sans family follows the user's locale, including Chinese glyph fallback.
private val Type =
    Typography(
        displaySmall = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Bold, fontSize = 36.sp, lineHeight = 44.sp, letterSpacing = (-1).sp),
        headlineLarge = TextStyle(fontWeight = FontWeight.Bold, fontSize = 32.sp, lineHeight = 40.sp, letterSpacing = (-.8).sp),
        headlineMedium = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 28.sp, lineHeight = 36.sp, letterSpacing = (-.6).sp),
        headlineSmall = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 24.sp, lineHeight = 32.sp),
        titleLarge = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 21.sp, lineHeight = 28.sp),
        titleMedium = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 16.sp, lineHeight = 24.sp),
        titleSmall = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 14.sp, lineHeight = 20.sp),
        bodyLarge = TextStyle(fontSize = 16.sp, lineHeight = 24.sp),
        bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 21.sp),
        bodySmall = TextStyle(fontSize = 13.sp, lineHeight = 19.sp),
        labelLarge = TextStyle(fontWeight = FontWeight.Medium, fontSize = 14.sp, lineHeight = 20.sp),
        labelSmall = TextStyle(fontWeight = FontWeight.Medium, fontSize = 12.sp, lineHeight = 16.sp, fontFeatureSettings = "tnum"),
    )

@Composable internal fun resolveDarkTheme(preference: String): Boolean =
    when (preference) {
        "dark" -> true
        "light" -> false
        else -> isSystemInDarkTheme()
    }

@Composable fun AmiTheme(
    preference: String,
    immersive: Boolean = false,
    statusBarImmersive: Boolean = immersive,
    navigationBarImmersive: Boolean = immersive,
    motionTempo: MotionTempo = LocalMotionTempo.current,
    content: @Composable () -> Unit,
) {
    val dark = resolveDarkTheme(preference)
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val activity = view.context as? Activity
            if (activity != null) {
                WindowCompat.getInsetsController(activity.window, view).apply {
                    isAppearanceLightStatusBars = !dark && !statusBarImmersive
                    isAppearanceLightNavigationBars = !dark && !navigationBarImmersive
                }
                // Keep the window geometry/background stable while the player hands back to its bar.
                if (Build.VERSION.SDK_INT >= 29) activity.window.isNavigationBarContrastEnforced = false
            }
        }
    }
    CompositionLocalProvider(LocalMotionEnabled provides systemMotionEnabled(), LocalMotionTempo provides motionTempo) {
        MaterialTheme(colorScheme = if (dark) AmiDarkColors else AmiLightColors, typography = Type, shapes = GlassShapes, content = content)
    }
}
