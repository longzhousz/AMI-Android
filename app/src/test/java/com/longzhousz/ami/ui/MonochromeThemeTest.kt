package com.longzhousz.ami.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MonochromeThemeTest {
    @Test fun textAndSelectionStayReadableWithoutHue() {
        for (scheme in listOf(AmiLightColors, AmiDarkColors, FavoritesColors, PlayerColors)) {
            with(scheme) {
                val surfaces =
                    listOf(
                        background,
                        surface,
                        surfaceContainer,
                        surfaceContainerLow,
                        surfaceContainerHigh,
                        surfaceContainerHighest,
                        surfaceVariant,
                    )
                for (surfaceTone in surfaces) {
                    contrast(onSurface, surfaceTone)
                    contrast(onSurfaceVariant, surfaceTone)
                    contrast(primary, surfaceTone)
                    contrast(error, surfaceTone)
                }
                contrast(onPrimary, primary)
                contrast(onSecondary, secondary)
                contrast(onTertiary, tertiary)
                contrast(onPrimaryContainer, primaryContainer)
                contrast(onSecondaryContainer, secondaryContainer)
                contrast(onTertiaryContainer, tertiaryContainer)
                contrast(onErrorContainer, errorContainer)
                contrast(inverseOnSurface, inverseSurface)
                contrast(outline, surface, minimum = 3f)
            }
        }
    }

    private fun contrast(
        a: Color,
        b: Color,
        minimum: Float = 4.5f,
    ) {
        for (tone in listOf(a, b)) {
            assertEquals(tone.red, tone.green, 0f)
            assertEquals(tone.red, tone.blue, 0f)
        }
        val light = maxOf(a.luminance(), b.luminance())
        val dark = minOf(a.luminance(), b.luminance())
        val ratio = (light + .05f) / (dark + .05f)
        assertTrue("$a on $b has contrast $ratio", ratio >= minimum)
    }
}
