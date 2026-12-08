package com.longzhousz.ami.ui

import android.app.Activity
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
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

private val Light =
    lightColorScheme(
        primary = Color(0xFF1756B8),
        onPrimary = Color.White,
        primaryContainer = Color(0xFFDCE9FF),
        onPrimaryContainer = Color(0xFF133B78),
        background = Color(0xFFF7F8FA),
        onBackground = Color(0xFF171B23),
        surface = Color(0xFFF7F8FA),
        surfaceContainer = Color(0xFFEBEEF3),
        surfaceContainerLow = Color.White,
        surfaceContainerHigh = Color(0xFFE2E5EB),
        onSurface = Color(0xFF171B23),
        onSurfaceVariant = Color(0xFF515866),
        tertiary = Color(0xFF876C93),
        outlineVariant = Color(0xFFD0D6E0),
    )
private val DarkBackground = Color(0xFF101217)
private val Dark =
    darkColorScheme(
        primary = Color(0xFFA7C8FF),
        onPrimary = Color(0xFF12307A),
        primaryContainer = Color(0xFF25395F),
        onPrimaryContainer = Color(0xFFD9E3FF),
        background = DarkBackground,
        onBackground = Color.White,
        surface = DarkBackground,
        surfaceContainer = Color(0xFF20242D),
        surfaceContainerLow = Color(0xFF181B22),
        surfaceContainerHigh = Color(0xFF2C323E),
        onSurface = Color.White,
        onSurfaceVariant = Color(0xFFB3BAC7),
        tertiary = Color(0xFFC7A9CE),
        outlineVariant = Color(0xFF414957),
    )
internal val FavoritesColors =
    PlayerColors.copy(
        background = DarkBackground,
        surface = DarkBackground,
        surfaceContainer = Color(0xFF171D30),
        surfaceContainerHigh = Color(0xFF20273B),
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
        MaterialTheme(colorScheme = if (dark) Dark else Light, typography = Type, shapes = GlassShapes, content = content)
    }
}
