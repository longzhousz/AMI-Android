package com.longzhousz.ami

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import androidx.core.graphics.ColorUtils
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.longzhousz.ami.core.experience.ExperienceSurfaceRole
import com.longzhousz.ami.ui.AmiTheme
import com.longzhousz.ami.ui.GlassBackdropHost
import com.longzhousz.ami.ui.GlassSurface
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ExperienceMaterialTest {
    @get:Rule val compose = createComposeRule()

    @Test fun textAndIconColorsRemainReadableOverSyntheticCovers() {
        val evidence = MaterialEvidence.open("contrast", "image,swatch,x,foregroundY,backgroundY,foregroundARGB,backgroundARGB,contrast")
        var theme by mutableStateOf("light")
        var cover by mutableIntStateOf(0)
        val roles = listOf(ExperienceSurfaceRole.Floating, ExperienceSurfaceRole.Group, ExperienceSurfaceRole.Panel)
        compose.setContent {
            AmiTheme(theme) {
                GlassBackdropHost(Modifier.fillMaxSize(), background = { ContrastCover(cover) }) {
                    Column(Modifier.align(Alignment.Center), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        roles.forEach { role ->
                            GlassSurface(role = role) {
                                val colors = MaterialTheme.colorScheme
                                val samples =
                                    if (role == ExperienceSurfaceRole.Floating) {
                                        listOf(colors.onSurface)
                                    } else {
                                        listOf(colors.onSurface, colors.onSurfaceVariant, colors.primary, colors.error)
                                    }
                                Canvas(Modifier.size(160.dp, 56.dp).testTag(role.id)) {
                                    samples.forEachIndexed { index, color ->
                                        val x = size.width * (index + 1) / (samples.size + 1)
                                        drawRect(color, Offset(x - 3.dp.toPx(), size.height * .4f), Size(6.dp.toPx(), size.height * .2f))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        val failures = mutableListOf<String>()
        for (mode in listOf("light", "dark")) {
            for (pattern in 0..2) {
                compose.runOnIdle {
                    theme = mode
                    cover = pattern
                }
                val coverName = listOf("black", "white", "stripes")[pattern]
                evidence?.image("$mode-$coverName-overview", compose.onRoot().captureToImage().asAndroidBitmap())
                roles.forEach { role ->
                    val bitmap = compose.onNodeWithTag(role.id).captureToImage().asAndroidBitmap()
                    val name = "$mode-$coverName-${role.id}"
                    evidence?.image(name, bitmap)
                    val swatches = if (role == ExperienceSurfaceRole.Floating) listOf("onSurface") else listOf("onSurface", "onSurfaceVariant", "primary", "error")
                    for ((index, swatch) in swatches.withIndex()) {
                        val x = bitmap.width * (index + 1) / (swatches.size + 1)
                        val foreground = bitmap.getPixel(x, bitmap.height / 2)
                        val background = bitmap.getPixel(x, bitmap.height * 2 / 3)
                        val ratio = ColorUtils.calculateContrast(foreground, background)
                        evidence?.row("$name.png", swatch, x, bitmap.height / 2, bitmap.height * 2 / 3, evidenceArgb(foreground), evidenceArgb(background), ratio)
                        if (ratio < 4.5) failures += "$name / $swatch: ${evidenceArgb(foreground)} on ${evidenceArgb(background)} = $ratio"
                    }
                }
            }
        }
        assertTrue("Contrast below 4.5:1\n${failures.joinToString("\n")}", failures.isEmpty())
    }

    @Test fun groupChildrenShareTheirParentSurface() {
        val evidence = MaterialEvidence.open("shared", "image,x,y,argb")
        var nested by mutableStateOf(false)
        compose.setContent {
            AmiTheme("light") {
                GlassBackdropHost(Modifier.fillMaxSize(), background = { ContrastCover(0) }) {
                    GlassSurface(Modifier.align(Alignment.Center), role = ExperienceSurfaceRole.Group) {
                        GlassSurface(
                            Modifier.size(128.dp, 64.dp).testTag("group-child"),
                            role = if (nested) ExperienceSurfaceRole.Floating else ExperienceSurfaceRole.Plain,
                        ) {}
                    }
                }
            }
        }
        val node = compose.onNodeWithTag("group-child")
        val before = node.captureToImage().asAndroidBitmap()
        compose.runOnIdle { nested = true }
        val after = node.captureToImage().asAndroidBitmap()

        fun center(
            name: String,
            image: android.graphics.Bitmap,
        ): Int {
            val x = image.width / 2
            val y = image.height / 2
            val pixel = image.getPixel(x, y)
            evidence?.image(name, image)
            evidence?.row("$name.png", x, y, evidenceArgb(pixel))
            return pixel
        }
        assertEquals(center("plain-child", before), center("floating-child", after))
    }

    @Test fun missingBackdropUsesAnOpaquePanelAndPlainPreservesTheCover() {
        val evidence = MaterialEvidence.open("fallback", "image,x,y,argb")
        var cover by mutableStateOf(Color.Black)
        compose.setContent {
            AmiTheme("light") {
                Column(Modifier.background(cover).padding(16.dp)) {
                    GlassSurface(Modifier.size(100.dp, 56.dp).testTag("fallback"), role = ExperienceSurfaceRole.Panel) {}
                    GlassSurface(Modifier.size(100.dp, 56.dp).testTag("plain"), role = ExperienceSurfaceRole.Plain) {}
                }
            }
        }

        fun center(tag: String): Int {
            val bitmap = compose.onNodeWithTag(tag).captureToImage().asAndroidBitmap()
            val x = bitmap.width / 2
            val y = bitmap.height / 2
            val pixel = bitmap.getPixel(x, y)
            val name = "$tag-${if (cover == Color.Black) "black" else "white"}"
            evidence?.image(name, bitmap)
            evidence?.row("$name.png", x, y, evidenceArgb(pixel))
            return pixel
        }
        val panel = center("fallback")
        assertEquals(android.graphics.Color.BLACK, center("plain"))
        compose.runOnIdle { cover = Color.White }
        assertEquals(panel, center("fallback"))
        assertEquals(android.graphics.Color.WHITE, center("plain"))
    }
}

@Composable
private fun ContrastCover(pattern: Int) {
    Canvas(Modifier.fillMaxSize()) {
        drawRect(if (pattern == 0) Color.Black else Color.White)
        if (pattern == 2) {
            val stripe = 2.dp.toPx()
            var x = 0f
            while (x < size.width) {
                drawRect(Color.Black, Offset(x, 0f), Size(stripe, size.height))
                x += stripe * 2
            }
        }
    }
}
