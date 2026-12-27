package com.longzhousz.ami.desktop

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.layout.ContentScale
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
import org.jetbrains.skia.RuntimeEffect
import org.jetbrains.skia.RuntimeShaderBuilder
import org.jetbrains.skia.SamplingMode
import org.jetbrains.skia.Surface
import org.jetbrains.skia.ColorFilter as SkColorFilter
import org.jetbrains.skia.Image as SkImage
import org.jetbrains.skia.Paint as SkPaint
import org.jetbrains.skia.Shader as SkShader

private const val WIDTH = 304
private const val HEIGHT = 192

private class Backdrop(
    val bitmap: ImageBitmap,
    val size: IntSize,
)

private val LocalBackdrop = compositionLocalOf<Backdrop?> { null }

// The lens samples the window's actual, already blurred album backdrop. Only its curved
// rim refracts, so glyphs drawn afterwards are never blurred, shifted or duplicated.
private const val LENS = """
    uniform shader scene;
    uniform float2 bitmapScale;
    uniform float2 origin;
    uniform float2 halfSize;
    uniform float radius;
    uniform float density;
    uniform float strength;
    half4 main(float2 point) {
        float2 p = point - halfSize;
        float2 q = abs(p) - halfSize + radius;
        float2 v = max(q, float2(0));
        float distance = max(0.0, radius - length(v) - min(0.0, max(q.x, q.y)));
        float2 normal = length(v) > 0.001 ? sign(p)*v/length(v) :
            (q.x > q.y ? float2(sign(p.x),0) : float2(0,sign(p.y)));
        float rim = 1.0-smoothstep(0.0, min(radius, 12.0*density), distance);
        float2 delta = normal*rim*(10.0 + 8.0*strength)*density;
        float2 uv = point + origin;
        // Sample all channels together so neutral contours stay neutral during motion.
        half3 tone = scene.eval((uv - delta)*bitmapScale).rgb;
        float light = dot(normal, float2(-0.58, -0.81));
        float glint = (1.0-smoothstep(0.0, 1.35*density, distance))*(0.09 + 0.45*pow(abs(light), 3.0));
        float slope = 0.5 - 0.28*p.y/halfSize.y - 0.18*p.x/halfSize.x;
        float wash = (0.055 + strength*0.125)*(0.45 + slope);
        tone = mix(tone, half3(1.0), wash);
        tone += glint + rim*(0.036*light + 0.032*strength);
        return half4(tone, 1.0);
    }
"""

@Suppress("TooGenericExceptionCaught") // Skia reports shader compilation failures as java.lang.RuntimeException from JNI.
internal val lensEffect by lazy {
    try {
        RuntimeEffect.makeForShader(LENS)
    } catch (_: RuntimeException) {
        // An older or restricted renderer may reject runtime effects. Keep controls usable.
        null
    }
}

private fun Backdrop.material(
    origin: Offset,
    width: Float,
    height: Float,
    radius: Float,
    density: Float,
    highlight: Boolean,
): Brush {
    val effect = lensEffect ?: return SolidColor(if (highlight) raisedPanel else panel)
    val sampler = bitmap.asSkiaBitmap().makeShader(FilterTileMode.CLAMP, FilterTileMode.CLAMP, SamplingMode.LINEAR)
    return sampler.use {
        RuntimeShaderBuilder(effect).use { builder ->
            builder.child("scene", it)
            builder.uniform("bitmapScale", WIDTH.toFloat() / size.width, HEIGHT.toFloat() / size.height)
            builder.uniform("origin", origin.x, origin.y)
            builder.uniform("halfSize", width / 2, height / 2)
            builder.uniform("radius", minOf(radius, width / 2, height / 2))
            builder.uniform("density", density)
            builder.uniform("strength", if (highlight) 1f else 0f)
            ShaderBrush(builder.makeShader().asComposeShader())
        }
    }
}

@Composable
internal fun Modifier.lens(
    radius: Dp = 24.dp,
    highlight: Boolean = false,
): Modifier {
    val backdrop = LocalBackdrop.current
    val shape = RoundedCornerShape(radius)
    if (backdrop == null || backdrop.size == IntSize.Zero) return background(if (highlight) raisedPanel else panel, shape).glass(shape)
    var offset by remember { mutableStateOf(Offset.Zero) }
    return onGloballyPositioned { offset = it.positionInRoot() }
        .clip(shape)
        .drawWithCache {
            val brush =
                if (size.minDimension > 0f) {
                    backdrop.material(offset, size.width, size.height, radius.toPx(), density, highlight)
                } else {
                    SolidColor(ink)
                }
            onDrawBehind { drawRect(brush) }
        }.border(1.dp, Brush.linearGradient(listOf(Color.White.copy(.19f), Color.Transparent, Color.White.copy(.12f))), shape)
}

// Only one small background is rendered for each cover. No full-window readback or timer.
internal fun makeBackdrop(
    cover: Cover?,
    vivid: Boolean,
): ImageBitmap {
    val tone = gray(64 + (40 * (cover?.tint?.luminance() ?: .5f)).toInt())
    val amount = if (vivid) .35f else .23f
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
        wash(tone.copy(alpha = amount), .11f, .11f, .92f)
        wash(subtle.copy(.11f), .72f, -.22f, .87f)
        wash(accent.copy(.13f), .96f, .98f, .66f)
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
    val bitmap by produceState<ImageBitmap?>(null, cover, vivid) {
        value = withContext(Dispatchers.Default) { makeBackdrop(cover, vivid) }
    }
    var size by remember { mutableStateOf(IntSize.Zero) }
    Box(Modifier.fillMaxSize().onSizeChanged { size = it }.background(ink)) {
        Crossfade(bitmap, Modifier.matchParentSize(), animationSpec = tween(550)) {
            if (it != null) Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
        }
        val behind = remember(bitmap, size) { bitmap?.let { Backdrop(it, size) } }
        CompositionLocalProvider(LocalBackdrop provides behind, content = content)
    }
}
