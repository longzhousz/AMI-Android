package com.longzhousz.ami.desktop

import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.dp
import com.longzhousz.ami.core.Song
import kotlin.random.Random

// A stable, offline sleeve for albums without an embedded picture. Artwork is drawn
// in the target's coordinates so the same landscape scales from a row to the player.
private data class Palette(
    val sky: Color,
    val light: Color,
    val land: Color,
)

private val landscapes =
    listOf(
        Palette(gray(65), gray(186), ink),
        Palette(ink, gray(150), panel),
        Palette(gray(93), gray(211), gray(46)),
        Palette(gray(44), gray(169), gray(9)),
        Palette(gray(122), gray(217), gray(62)),
        Palette(panel, gray(204), ink),
        Palette(gray(72), gray(151), panel),
        Palette(gray(98), gray(172), gray(26)),
    )

private fun Song?.seed(): Int = this?.run { album.ifBlank { title }.hashCode() } ?: 0

internal fun Song.sleeveTint(): Color = landscapes[seed().mod(landscapes.size)].light

internal fun Modifier.sleeve(song: Song?): Modifier =
    drawWithCache {
        val random = Random(song.seed())
        val (sky, light, land) = landscapes[song.seed().mod(landscapes.size)]
        val w = size.width
        val h = size.height
        val sun = Offset(w * (.28f + .44f * random.nextFloat()), .385f * h)
        val background = Brush.verticalGradient(0f to sky, .55f to light, 1f to land)
        val glow = Brush.radialGradient(listOf(light, Color.Transparent), sun, w.coerceAtLeast(1f) * .59f)
        val stars = List(44) { Offset(random.nextFloat() * w, random.nextFloat() * h * .39f) }
        val ridges =
            List(6) { layer ->
                val base = h * (.54f + layer * .07f)
                val path =
                    Path().apply {
                        moveTo(0f, h)
                        lineTo(0f, base - h * random.nextFloat() * .22f)
                        for (part in 0..2) {
                            val x = part * w / 3f

                            fun y() = base + (random.nextFloat() - .6f) * .27f * h
                            cubicTo(x + .13f * w, y(), x + .18f * w, y(), x + w / 3, y())
                        }
                        lineTo(w, h)
                        close()
                    }
                val color = lerp(light, land, .33f + layer * .134f)
                path to Brush.verticalGradient(listOf(color, lerp(color, sky, .38f)), base - h * .14f, h)
            }
        onDrawBehind {
            drawRect(background)
            drawRect(glow)
            if (w > 96.dp.toPx()) {
                stars.forEachIndexed { i, point -> drawCircle(Color.White.copy(.55f), w * (if (i % 4 == 0) .002f else .001f), point) }
                for (orbit in 1..3) drawCircle(Color.White.copy(.23f), (.16f + orbit * .08f) * w, sun, style = Stroke(.65.dp.toPx()))
            }
            drawCircle(Color.White, w * .139f, sun)
            ridges.forEach { (path, color) -> drawPath(path, color) }
        }
    }
