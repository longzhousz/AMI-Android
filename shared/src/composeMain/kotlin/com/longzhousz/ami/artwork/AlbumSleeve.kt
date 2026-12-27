package com.longzhousz.ami.artwork

import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.unit.dp
import kotlin.random.Random

private fun gray(value: Int) = Color(value, value, value)

// Generate the same horizon at any density. Detail levels change after the last
// random number is consumed, so enlarging a thumbnail never changes the record.
@Composable
internal fun AlbumSleeve(
    seed: Int,
    modifier: Modifier,
) {
    Spacer(
        modifier.drawWithCache {
            val random = Random(seed)
            val w = size.width
            val h = size.height
            val center = Offset(w / 2, h / 2)
            val unit = size.minDimension
            val r = (unit * .402f).coerceAtLeast(1f)
            val paper = gray(random.nextInt(15, 173))
            val mist = gray(random.nextInt(178, 253))
            val shadow = gray(random.nextInt(9, 45))
            val x = (.12f + .76f * random.nextFloat()) * w
            val y = (.18f + .44f * random.nextFloat()) * h
            val sky = Brush.radialGradient(listOf(mist, paper, shadow), Offset(x, y), 2.2f * r)
            val start = .28f + .41f * random.nextFloat()
            val slope = random.nextFloat() * .64f - .32f
            val horizon =
                List(5) { i ->
                    val a = start + .09f * i
                    val b = a + slope
                    val ridge =
                        Path().apply {
                            moveTo(0f, h)
                            lineTo(0f, h * a)
                            cubicTo(.22f * w, (a + random.nextFloat() * .45f - .28f) * h, .68f * w, (b + random.nextFloat() * .65f - .32f) * h, w, b * h)
                            lineTo(w, h)
                            close()
                        }
                    val tone = lerp(mist, shadow, .35f + i * .15f)
                    ridge to Brush.verticalGradient(listOf(tone, shadow), h * (minOf(a, b) - .12f), h * 1.16f)
                }
            val pale = random.nextBoolean()
            val angles = random.nextFloat() * 180f
            val large = unit >= 80.dp.toPx()
            val glass = if (large) Path().apply { addOval(Rect(center, r)) } else null
            val record = recordBrush(center, pale)
            val rim = rimBrush(center)
            val edge = Stroke(maxOf(.72.dp.toPx(), r * .008f))
            val thin = Stroke(maxOf(.5.dp.toPx(), r * .003f))
            val grooves = if (large) 16 else 3
            val hub = Brush.linearGradient(listOf(Color.White.copy(.95f), mist), center - Offset(r * .19f, r * .19f), center + Offset(r * .19f, r * .19f))
            val radius = if (pale) .32f else .26f
            onDrawBehind {
                drawRect(sky)
                horizon.forEach { (ridge, tone) -> drawPath(ridge, tone) }
                // Refract only this cover. No window capture or bitmap per song.
                if (glass != null) {
                    clipPath(glass) {
                        scale(1.21f) {
                            drawRect(sky)
                            horizon.forEach { (ridge, tone) -> drawPath(ridge, tone) }
                        }
                    }
                }
                rotate(angles) {
                    drawCircle(record, r)
                    drawCircle(rim, r, style = edge)
                    repeat(grooves) { n ->
                        drawCircle(Color.White.copy(if (n % 4 == 0) .126f else .06f), r * (.36f + .56f * n / grooves), style = thin)
                    }
                    drawCircle(Color.White.copy(.26f), r * .955f, style = thin)
                }
                if (pale) drawCircle(shadow, r * radius) else drawCircle(hub, r * radius)
                if (large) {
                    drawCircle(if (pale) mist.copy(.46f) else shadow.copy(.18f), r * (radius - .04f), style = thin)
                    drawCircle(if (pale) mist.copy(.38f) else shadow.copy(.28f), r * .11f, style = thin)
                }
                drawCircle(if (pale) mist else shadow, r * .052f)
            }
        },
    )
}

private fun recordBrush(
    center: Offset,
    pale: Boolean,
): Brush {
    val dark = if (pale) Color.White.copy(.055f) else Color.Black.copy(.62f)
    val light = Color.White.copy(.40f)
    val clear = if (pale) Color.White.copy(.17f) else Color.Black.copy(.15f)
    return Brush.sweepGradient(
        0f to dark,
        .095f to clear,
        .166f to light,
        .224f to clear,
        .32f to dark,
        .5f to dark,
        .60f to clear,
        .666f to light,
        .73f to clear,
        .84f to dark,
        1f to dark,
        center = center,
    )
}

private fun rimBrush(center: Offset): Brush =
    Brush.sweepGradient(
        0f to Color.White.copy(.13f),
        .11f to Color.White.copy(.88f),
        .23f to Color.White.copy(.14f),
        .48f to Color.White.copy(.09f),
        .63f to Color.White.copy(.82f),
        .81f to Color.White.copy(.17f),
        1f to Color.White.copy(.13f),
        center = center,
    )
