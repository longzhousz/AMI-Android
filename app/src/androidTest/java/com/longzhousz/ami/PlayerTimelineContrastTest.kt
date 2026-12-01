package com.longzhousz.ami

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import androidx.core.graphics.ColorUtils
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.longzhousz.ami.ui.LocalVisualsActive
import com.longzhousz.ami.ui.PlayerBackdrop
import com.longzhousz.ami.ui.PlayerColors
import com.longzhousz.ami.ui.PlayerTimeline
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PlayerTimelineContrastTest {
    @get:Rule val compose = createComposeRule()

    @Test fun elapsedBufferingAndDurationGlyphsMeetBodyTextContrast() {
        val evidence = MaterialEvidence.open("timeline", "image,backdropImage,x,y,glyphARGB,backgroundARGB,contrast")
        val buffering = InstrumentationRegistry.getInstrumentation().targetContext.getString(R.string.player_buffering)
        val labels = mapOf("elapsed" to "0:05", "buffering" to buffering, "duration" to "0:18")
        var scene by mutableStateOf("commute")
        var showInk by mutableStateOf(true)
        compose.setContent {
            MaterialTheme(colorScheme = PlayerColors) {
                CompositionLocalProvider(LocalVisualsActive provides false) {
                    Box(Modifier.size(300.dp, 160.dp), contentAlignment = Alignment.Center) {
                        when (scene) {
                            // Most frequent background pixel under 0:05 in verified-commute-cold.png.
                            "commute" -> Box(Modifier.fillMaxSize().background(Color(0xFF32334D)))

                            "bright" -> Box(Modifier.fillMaxSize().background(Color(0xFF686878)))

                            else -> PlayerBackdrop(cover = null, dark = true)
                        }
                        Box(Modifier.drawWithContent { if (showInk) drawContent() }) {
                            PlayerTimeline("synthetic", 18_000L, buffering = true, position = { 5_000L }, onSeek = {})
                        }
                    }
                }
            }
        }

        for (name in listOf("commute", "bright", "fallback")) {
            compose.runOnIdle {
                scene = name
                showInk = true
            }
            val rendered = labels.mapValues { (_, text) -> compose.onNodeWithText(text).captureToImage().asAndroidBitmap() }
            compose.runOnIdle { showInk = false }
            for ((role, text) in labels) {
                val glyphs = rendered.getValue(role)
                val background = compose.onNodeWithText(text).captureToImage().asAndroidBitmap()
                val image = "$name-$role"
                evidence?.image(image, glyphs)
                evidence?.image("$image-background", background)
                val index = glyphCore(glyphs, background)
                val x = index % glyphs.width
                val y = index / glyphs.width
                val color = glyphs.getPixel(x, y)
                val backing = background.getPixel(x, y)
                val contrast = ColorUtils.calculateContrast(color, backing)
                evidence?.row("$image.png", "$image-background.png", x, y, evidenceArgb(color), evidenceArgb(backing), contrast)
                assertTrue("$image glyph at ($x, $y) has contrast $contrast", contrast >= 4.5)
            }
        }
    }

    // The 90th percentile of painted pixels samples stroke interiors across the label,
    // excluding untouched background and avoiding reliance on a single brightest pixel.
    private fun glyphCore(
        glyphs: Bitmap,
        background: Bitmap,
    ): Int {
        val ink =
            (0 until glyphs.width * glyphs.height)
                .mapNotNull { index ->
                    val x = index % glyphs.width
                    val y = index / glyphs.width
                    val contrast = ColorUtils.calculateContrast(glyphs.getPixel(x, y), background.getPixel(x, y))
                    if (contrast > 1.05) index to contrast else null
                }.sortedBy { it.second }
        assertTrue("Expected rendered text pixels", ink.isNotEmpty())
        return ink[ink.lastIndex * 9 / 10].first
    }
}
