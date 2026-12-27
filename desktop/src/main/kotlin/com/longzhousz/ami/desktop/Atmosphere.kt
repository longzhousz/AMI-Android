package com.longzhousz.ami.desktop

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.skia.Color4f
import org.jetbrains.skia.FilterTileMode
import org.jetbrains.skia.Gradient
import org.jetbrains.skia.ImageFilter
import org.jetbrains.skia.InversionMode
import org.jetbrains.skia.Rect
import org.jetbrains.skia.RuntimeShaderBuilder
import org.jetbrains.skia.SamplingMode
import org.jetbrains.skia.Surface
import org.jetbrains.skia.ColorFilter as SkColorFilter
import org.jetbrains.skia.Image as SkImage
import org.jetbrains.skia.Paint as SkPaint
import org.jetbrains.skia.Shader as SkShader

private const val WIDTH = 304
private const val HEIGHT = 192

// The window and its glass must sample the same fade, including during rapid track changes.
private class Lighting(
    val current: ImageBitmap,
    val previous: ImageBitmap? = null,
) {
    val reveal = Animatable(if (previous == null) 1f else 0f)

    val dominant: ImageBitmap get() = if (previous != null && reveal.value < .5f) previous else current
}

private class Backdrop(
    val light: Lighting,
    val size: IntSize,
)

private val LocalBackdrop = compositionLocalOf<Backdrop?> { null }

private fun Backdrop.material(
    bitmap: ImageBitmap,
    origin: Offset,
    width: Float,
    height: Float,
    radius: Float,
    density: Float,
): Brush {
    val effect = lensEffect ?: return SolidColor(panel)
    val sampler = bitmap.asSkiaBitmap().makeShader(FilterTileMode.CLAMP, FilterTileMode.CLAMP, SamplingMode.LINEAR)
    return sampler.use {
        RuntimeShaderBuilder(effect).use { builder ->
            builder.child("scene", it)
            builder.uniform("scale", WIDTH.toFloat() / size.width, HEIGHT.toFloat() / size.height)
            builder.uniform("origin", origin.x, origin.y)
            builder.configureLens(GlassFinish.Rail, width, height, radius, density)
            ShaderBrush(builder.makeShader().asComposeShader())
        }
    }
}

@Composable
internal fun Modifier.lens(radius: Dp = 24.dp): Modifier {
    val backdrop = LocalBackdrop.current
    val shape = RoundedCornerShape(radius)
    if (backdrop == null || backdrop.size == IntSize.Zero) return background(panel, shape).glass(shape)
    var offset by remember { mutableStateOf(Offset.Zero) }
    return onGloballyPositioned { offset = it.positionInRoot() }
        .clip(shape)
        .drawWithCache {
            fun brush(bitmap: ImageBitmap): Brush =
                if (size.minDimension > 0f) {
                    backdrop.material(bitmap, offset, size.width, size.height, radius.toPx(), density)
                } else {
                    SolidColor(ink)
                }
            val light = backdrop.light
            val start = light.previous?.let(::brush)
            val target = brush(light.current)
            onDrawBehind {
                start?.let { drawRect(it) }
                drawRect(target, alpha = light.reveal.value)
            }
        }
}

// Only one small background is rendered for each cover. No full-window readback or timer.
internal fun makeBackdrop(
    cover: Cover?,
    vivid: Boolean,
): ImageBitmap {
    val tone = gray(64 + (40 * (cover?.tint?.luminance() ?: .5f)).toInt())
    val amount = if (vivid) .55f else .405f
    val width = WIDTH.toFloat()
    val height = HEIGHT.toFloat()
    return Surface.makeRasterN32Premul(WIDTH, HEIGHT).use { surface ->
        val canvas = surface.canvas
        val rect = Rect.makeWH(width, height)

        fun wash(
            tint: Color,
            x: Float,
            y: Float,
            r: Float,
        ) {
            val pair = arrayOf(Color4f(tint.toArgb()), Color4f(tint.copy(alpha = 0f).toArgb()))
            val gradient = Gradient(Gradient.Colors(pair, null, FilterTileMode.CLAMP, null))
            SkShader.makeRadialGradient(x * width, y * height, r * height, gradient).use { shader ->
                SkPaint().use { paint ->
                    paint.shader = shader
                    canvas.drawRect(rect, paint)
                }
            }
        }
        canvas.clear(ink.toArgb())
        cover?.image?.let { image ->
            SkImage.makeFromBitmap(image.asSkiaBitmap()).use { source ->
                ImageFilter.makeBlur(22f, 22f, FilterTileMode.CLAMP).use { blur ->
                    // Filter only the blurred copy. Artwork and its cached source keep their original colors.
                    SkColorFilter.makeHighContrast(true, InversionMode.NO, 0f).use { monochrome ->
                        SkPaint().use { paint ->
                            paint.imageFilter = blur
                            paint.colorFilter = monochrome
                            paint.alpha = if (vivid) 38 else 22
                            canvas.drawImageRect(source, rect, paint)
                        }
                    }
                }
            }
        }
        wash(tone.copy(alpha = amount), .08f, .12f, .82f)
        wash(subtle.copy(.11f), .72f, -.22f, .87f)
        wash(accent.copy(.17f), .95f, .97f, .72f)
        wash(tone.copy(alpha = amount * .57f), .32f, 1.2f, .68f)
        SkPaint().use { paint ->
            paint.color = Color.Black.copy(.32f).toArgb()
            canvas.drawRect(rect, paint)
        }
        surface.makeImageSnapshot().use { it.toComposeImageBitmap() }
    }
}

@Composable
internal fun Atmosphere(
    vivid: Boolean,
    content: @Composable () -> Unit,
) {
    val cover = LocalCover.current
    val light by produceState<Lighting?>(null, cover, vivid) {
        val target = withContext(Dispatchers.Default) { makeBackdrop(cover, vivid) }
        val previous = value?.dominant
        if (previous != null) {
            val transition = Lighting(target, previous)
            value = transition
            transition.reveal.animateTo(1f, tween(550))
        }
        // Release the outgoing texture and its brushes as soon as the fade settles.
        value = Lighting(target)
    }
    var size by remember { mutableStateOf(IntSize.Zero) }
    Box(Modifier.fillMaxSize().onSizeChanged { size = it }.background(ink)) {
        val behind = remember(light, size) { light?.let { Backdrop(it, size) } }
        if (behind != null) {
            Spacer(
                Modifier.matchParentSize().drawBehind {
                    val stage = behind.light
                    stage.previous?.let { drawImage(it, dstSize = behind.size) }
                    drawImage(stage.current, dstSize = behind.size, alpha = stage.reveal.value)
                },
            )
        }
        CompositionLocalProvider(LocalBackdrop provides behind, content = content)
    }
}
