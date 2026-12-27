package com.longzhousz.ami.desktop

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.skiaCanvas
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.jetbrains.skia.Canvas
import org.jetbrains.skia.FilterTileMode
import org.jetbrains.skia.ImageFilter
import org.jetbrains.skia.Paint
import org.jetbrains.skia.RRect
import org.jetbrains.skia.Rect
import org.jetbrains.skia.RuntimeEffect
import org.jetbrains.skia.RuntimeShaderBuilder

// Local coordinates in physical pixels. Sample towards the interior, since Skiko's
// runtime image filter doesn't expose Skia's maxSampleRadius overload.
private const val OPTICS = """
    uniform shader scene;
    uniform float2 halfSize;
    uniform float2 scale;
    uniform float2 origin;
    uniform float radius;
    uniform float density;
    uniform float3 surface;

    half4 glass(float2 point, float slope, float shine) {
        half4 pixel = scene.eval((point + origin) * scale);
        float gray = dot(float3(pixel.rgb), float3(0.2126, 0.7152, 0.0722));
        // An isolated alpha layer may contain transparent pixels. Supply a neutral base.
        float value = surface.x + surface.y * (gray + 0.09 * (1.0 - pixel.a));
        value += slope * surface.z + shine;
        return half4(half3(clamp(value, 0.0, 1.0)), 1.0);
    }

    half4 main(float2 point) {
        float2 p = point - halfSize;
        float slope = 0.55 - 0.27*p.y/halfSize.y - 0.18*p.x/halfSize.x;
        // Skip the curved profile over the flat interior of large panels.
        if (abs(p.x) < halfSize.x - radius && abs(p.y) < halfSize.y - radius) {
            return glass(point, slope, 0.0);
        }
        float2 q = abs(p) - halfSize + radius;
        float2 v = max(q, float2(0.0));
        float len = length(v);
        float depth = max(0.0, radius - len - min(max(q.x, q.y), 0.0));
        float2 normal = len > 0.001 ? sign(p) * (v / len)
            : (q.x > q.y ? float2(sign(p.x), 0) : float2(0, sign(p.y)));
        float span = min(radius, 10.0 * density);
        float bevel = 1.0 - smoothstep(0.0, span, depth);
        float bend = span * 0.58 * bevel;
        float light = dot(normal, float2(-0.60, -0.80));
        float rim = 1.0 - smoothstep(0.0, 1.45 * density, depth);
        float light2 = light * light;
        float glint = light2 * light2 * abs(light) * (0.58 + 0.24 * light);
        float shine = (0.073 + glint) * rim + bevel * (0.046 * light + 0.016);
        return glass(point - normal * bend, slope, shine);
    }
"""

// One compiled program for the process, including a cached failed compilation.
@Suppress("TooGenericExceptionCaught") // Skia reports shader compilation failures as RuntimeException from JNI.
internal val lensEffect by lazy {
    try {
        RuntimeEffect.makeForShader(OPTICS)
    } catch (_: RuntimeException) {
        null
    }
}

internal enum class GlassFinish(
    val base: Float,
    val transmission: Float,
    val sheen: Float,
    val blur: Float = 0f,
) {
    Rail(.027f, .77f, .086f),
    Selection(.088f, .62f, .125f),
    Search(.06f, .22f, .064f, 1.65f),
    Thumb(.23f, .59f, .061f),
}

// Large containers reuse the blurred album texture. Small lenses sample their current canvas.
internal fun RuntimeShaderBuilder.configureLens(
    finish: GlassFinish,
    width: Float,
    height: Float,
    radius: Float,
    density: Float,
) {
    uniform("halfSize", width / 2, height / 2)
    uniform("radius", minOf(radius, width / 2, height / 2))
    uniform("density", density)
    uniform("surface", finish.base, finish.transmission, finish.sheen)
}

/** The filter is local to one control. Screen position is deliberately absent from the cache key. */
internal class LiveLens(
    private val finish: GlassFinish,
) : AutoCloseable {
    private var filter: ImageFilter? = null
    private var layer: Canvas.SaveLayerRec? = null
    private var shape: RRect? = null
    private var lastDensity = 0f
    private var lastRadius = 0f
    private var failed = false

    @Suppress("TooGenericExceptionCaught") // A Skia backend can reject constructing a runtime image filter.
    private fun prepare(
        width: Float,
        height: Float,
        radius: Float,
        density: Float,
    ) {
        if (shape?.width == width && shape?.height == height && lastRadius == radius && lastDensity == density) return
        close()
        shape = RRect.makeXYWH(0f, 0f, width, height, radius)
        lastDensity = density
        lastRadius = radius
        if (failed) return
        val effect = lensEffect ?: return
        try {
            filter =
                RuntimeShaderBuilder(effect).use { builder ->
                    builder.configureLens(finish, width, height, radius, density)
                    builder.uniform("origin", 0f, 0f)
                    builder.uniform("scale", 1f, 1f)
                    val sigma = finish.blur * density
                    if (sigma > 0f) {
                        ImageFilter.makeBlur(sigma, sigma, FilterTileMode.CLAMP).use { blur ->
                            ImageFilter.makeRuntimeShader(builder, "scene", blur)
                        }
                    } else {
                        ImageFilter.makeRuntimeShader(builder, "scene", null)
                    }
                }
            layer = Canvas.SaveLayerRec(bounds = Rect.makeWH(width, height), backdrop = filter)
        } catch (_: RuntimeException) {
            failed = true
        }
    }

    fun draw(
        canvas: Canvas,
        left: Float,
        top: Float,
        width: Float,
        height: Float,
        density: Float,
        radius: Float = minOf(width, height) / 2f,
    ) {
        if (!(width > 0f && height > 0f && density > 0f && radius > 0f)) return
        prepare(width, height, minOf(radius, width / 2, height / 2), density)
        val rounded = shape ?: return
        val saved = canvas.save()
        try {
            canvas.translate(left, top)
            val rec = layer
            if (rec != null) {
                canvas.clipRRect(rounded, true)
                canvas.saveLayer(rec)
                // Restore immediately. The layer starts with the filtered pixels
                // that were already painted underneath this local clip.
                canvas.restore()
            } else {
                Paint().use {
                    it.color =
                        when (finish) {
                            GlassFinish.Selection -> 0xFF454545.toInt()
                            GlassFinish.Thumb -> 0xFFE4E4E4.toInt()
                            else -> 0xFF232323.toInt()
                        }
                    it.isAntiAlias = true
                    canvas.drawRRect(rounded, it)
                }
            }
        } finally {
            canvas.restoreToCount(saved)
        }
    }

    override fun close() {
        layer = null
        filter?.close()
        filter = null
        shape = null
    }
}

@Composable
internal fun rememberLens(finish: GlassFinish): LiveLens {
    val lens = remember(finish) { LiveLens(finish) }
    DisposableEffect(lens) {
        onDispose { lens.close() }
    }
    return lens
}

@Composable
internal fun Modifier.liveLens(
    radius: Dp,
    finish: GlassFinish,
): Modifier {
    val lens = rememberLens(finish)
    return drawBehind {
        lens.draw(drawContext.canvas.skiaCanvas, 0f, 0f, size.width, size.height, density, radius.toPx())
    }.clip(RoundedCornerShape(radius))
}
