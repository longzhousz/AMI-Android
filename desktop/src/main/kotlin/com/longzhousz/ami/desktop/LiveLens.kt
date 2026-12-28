package com.longzhousz.ami.desktop

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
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

// Port of Android GlassOptics.kt to Skia's local, uniformly rounded backdrop.
// The sampled layer already contains the cover and scrolling content. Only the glass is neutralized.
private const val OPTICS = """
    uniform shader scene;
    uniform float2 halfSize;
    uniform float radius;
    uniform float bevel;
    uniform float hairline;
    uniform float dark;
    uniform float frosted;
    uniform float motion;
    uniform float opacity;
    uniform float2 tintRange;

    half4 main(float2 point) {
        float2 p = point - halfSize;
        float2 q = abs(p) - halfSize + radius;
        float2 corner = max(q, float2(0.0));
        float arc = length(corner);
        float depth = max(0.0, radius - arc - min(max(q.x, q.y), 0.0));
        float2 axis = q.x > q.y ? float2(1, 0) : float2(0, 1);
        float2 normal = sign(p) * (arc > 0.001 ? corner / max(arc, 0.001) : axis);

        float edge = 1.0 - smoothstep(0.0, bevel, depth);
        float2 bend = normal * (bevel * 0.54 * edge);
        float2 sampleAt = halfSize + p / (1.0 + 0.12 * motion) - bend;
        half4 pixel = scene.eval(sampleAt);
        float tint = mix(1.0, 32.0 / 255.0, dark);
        float luma = dot(float3(pixel.rgb), float3(0.2126, 0.7152, 0.0722)) + (1.0 - pixel.a) * tint;
        float glare = mix(1.0 - luma, luma, dark);
        float body = mix(luma, tint, mix(tintRange.x, tintRange.y, smoothstep(0.12, 0.88, glare)));

        float2 light = normalize(float2(-0.60 + 0.92 * motion, -0.80));
        float facing = dot(normal, light);
        float rim = 1.0 - smoothstep(0.0, hairline, depth);
        float spark = pow(abs(facing), 5.0) * (0.54 + 0.26 * facing);
        float reflection = rim * (0.105 + spark) + edge * (0.025 + 0.060 * max(facing, 0.0));
        float shade = (0.11 * rim + 0.035 * edge) * (1.0 - facing) * 0.5;
        body *= 1.0 - shade * (1.0 - frosted);
        body = mix(body, 1.0, mix(reflection, rim * 0.24 * dark, frosted));
        half4 glass = half4(half3(body), 1.0);
        if (opacity < 1.0) return mix(scene.eval(point), glass, opacity);
        return glass;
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
    val blur: Float,
    val rim: Float,
    val lightTint: ClosedFloatingPointRange<Float>,
    val darkTint: ClosedFloatingPointRange<Float>,
    val frosted: Boolean = false,
) {
    Group(3f, 12f, 0.12f..0.64f, 0.12f..0.71f),
    Floating(2f, 8f, 0.12f..0.56f, 0.12f..0.66f),
    Selection(0f, 8f, 0.02f..0.09f, 0.02f..0.09f),
    Search(10.25f, 12f, 0.40f..0.68f, 0.40f..0.74f, true),
    Card(3f, 12f, 0.85f..0.85f, 0.62f..0.62f, true),
    Thumb(0f, 10f, 0.08f..0.16f, 0.08f..0.16f),
}

private fun RuntimeShaderBuilder.configureLens(
    finish: GlassFinish,
    width: Float,
    height: Float,
    radius: Float,
    density: Float,
    dark: Boolean,
    lift: Float,
) {
    val tint = if (dark) finish.darkTint else finish.lightTint
    uniform("halfSize", width / 2, height / 2)
    uniform("radius", radius)
    uniform("bevel", minOf(finish.rim * density, radius))
    uniform("hairline", 1.25f * density)
    uniform("dark", if (dark) 1f else 0f)
    uniform("frosted", if (finish.frosted) 1f else 0f)
    uniform("motion", if (finish == GlassFinish.Selection) lift else 0f)
    uniform("opacity", lift)
    uniform("tintRange", tint.start, tint.endInclusive)
}

/** The filter is local to one control. Screen position is deliberately absent from the cache key. */
internal class LiveLens(
    private val finish: GlassFinish,
    private val dark: Boolean = true,
) : AutoCloseable {
    private var filter: ImageFilter? = null
    private var layer: Canvas.SaveLayerRec? = null
    private var shape: RRect? = null
    private var lastDensity = 0f
    private var lastRadius = 0f
    private var lastLift = 1f
    private var failed = false

    @Suppress("TooGenericExceptionCaught") // A Skia backend can reject constructing a runtime image filter.
    private fun prepare(
        width: Float,
        height: Float,
        radius: Float,
        density: Float,
        lift: Float,
    ) {
        if (shape?.width == width && shape?.height == height && lastRadius == radius && lastDensity == density && lastLift == lift) return
        close()
        shape = RRect.makeXYWH(0f, 0f, width, height, radius)
        lastDensity = density
        lastLift = lift
        lastRadius = radius
        if (failed) return
        val effect = lensEffect ?: return
        try {
            filter =
                RuntimeShaderBuilder(effect).use { builder ->
                    builder.configureLens(finish, width, height, radius, density, dark, lift)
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
        lift: Float = 1f,
    ) {
        if (!(width > 0f && height > 0f && density > 0f && radius > 0f)) return
        prepare(width, height, minOf(radius, width / 2, height / 2), density, lift.coerceIn(0f, 1f))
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
                            GlassFinish.Selection -> if (dark) 0x24FFFFFF else 0x24000000
                            GlassFinish.Thumb -> if (dark) 0xFFE4E4E4.toInt() else 0xFF181818.toInt()
                            else -> if (dark) 0xFF232323.toInt() else 0xFFF8F8F8.toInt()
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
    val dark = LocalTones.current.dark
    val lens = remember(finish, dark) { LiveLens(finish, dark) }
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

@Composable
internal fun Modifier.floatingGlass(
    radius: Dp = 50.dp,
    finish: GlassFinish = GlassFinish.Group,
): Modifier {
    val shape = RoundedCornerShape(radius)
    val shadowColor = Color.Black.copy(if (LocalTones.current.dark) .22f else .11f)
    return shadow(finish.rim.dp, shape, clip = false, ambientColor = shadowColor, spotColor = shadowColor)
        .liveLens(radius, finish)
}
