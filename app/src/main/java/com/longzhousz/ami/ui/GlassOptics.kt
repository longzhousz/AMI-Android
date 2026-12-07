package com.longzhousz.ami.ui

import android.graphics.RenderEffect
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.BackdropEffectScope
import com.kyant.backdrop.effects.effect

// The normal comes from the rounded rectangle, so the same lens works on a circle,
// a long capsule, and a panel with different corner radii.
private const val GLASS_SHADER = """
uniform shader content;
uniform float2 halfSize;
uniform float2 origin;
uniform float4 radii;
uniform float bevel;
uniform float displacement;
uniform float hairline;
uniform float dark;
uniform float frosted;
uniform float motion;
uniform float2 tintRange;
layout(color) uniform half4 tint;

half3 sceneAt(float2 point) {
    half4 pixel = content.eval(point);
    return pixel.rgb + (1.0 - pixel.a) * tint.rgb;
}

half4 main(float2 position) {
    float2 p = position - origin - halfSize;
    float radius = p.y < 0.0 ? (p.x < 0.0 ? radii.x : radii.y)
                             : (p.x < 0.0 ? radii.w : radii.z);
    float2 q = abs(p) - halfSize + radius;
    float2 corner = max(q, 0.0);
    float arc = length(corner);
    float depth = max(0.0, radius - arc - min(max(q.x, q.y), 0.0));
    float2 axis = q.x > q.y ? float2(1, 0) : float2(0, 1);
    float2 normal = sign(p) * (arc > 0.001 ? corner / max(arc, 0.001) : axis);

    // Bend the scene strongly at grazing angles and leave the interior undistorted.
    float slope = max(1.0 - depth / bevel, 0.0);
    float2 bend = normal * (displacement * slope * slope * slope);
    float2 sampleAt = origin + halfSize + p / (1.0 + 0.12 * motion) - bend;
    half3 scene = sceneAt(sampleAt);
    if (motion > 0.0 && slope > 0.0) {
        float2 split = bend * (0.12 * motion);
        scene.r = sceneAt(sampleAt + split).r;
        scene.b = sceneAt(sampleAt - split).b;
    }
    float luma = dot(scene, half3(0.2126, 0.7152, 0.0722));
    float glare = mix(1.0 - luma, luma, dark);
    half3 body = mix(scene, tint.rgb, mix(tintRange.x, tintRange.y, smoothstep(0.12, 0.88, glare)));

    // A thin reflection follows the surface normal around corners, under the foreground.
    float facing = dot(normal, float2(-0.6, -0.8));
    float rim = 1.0 - smoothstep(0.0, hairline, depth);
    float specular = 0.12 + 0.56 * max(facing, 0.0);
    body = mix(body, half3(1.0), rim * mix(specular, 0.24 * dark, frosted));
    body *= 1.0 - rim * (1.0 - frosted) * 0.15 * max(-facing, 0.0);
    return half4(body, 1.0);
}
"""

internal fun BackdropEffectScope.glassOptics(
    outlineShape: CornerBasedShape,
    tint: Color,
    dark: Boolean,
    minimumTint: Float,
    maximumTint: Float,
    rimWidth: Dp,
    motion: Float,
    frosted: Boolean,
) {
    if (!size.isSpecified || size.isEmpty()) return
    val halfShortSide = size.minDimension / 2f
    val bevel = minOf(rimWidth.toPx(), halfShortSide)
    val corners = (outlineShape.createOutline(size, layoutDirection, this) as? Outline.Rounded)?.roundRect
    val shader = obtainRuntimeShader("ami-glass-optics", GLASS_SHADER)
    shader.setFloatUniform("halfSize", size.width / 2f, size.height / 2f)
    shader.setFloatUniform("origin", padding, padding)
    shader.setFloatUniform(
        "radii",
        minOf(corners?.topLeftCornerRadius?.x ?: 0f, halfShortSide),
        minOf(corners?.topRightCornerRadius?.x ?: 0f, halfShortSide),
        minOf(corners?.bottomRightCornerRadius?.x ?: 0f, halfShortSide),
        minOf(corners?.bottomLeftCornerRadius?.x ?: 0f, halfShortSide),
    )
    shader.setFloatUniform("bevel", bevel)
    shader.setFloatUniform("displacement", minOf(bevel * 1.65f, halfShortSide * .7f))
    shader.setFloatUniform("hairline", 1.25.dp.toPx())
    shader.setFloatUniform("motion", motion.coerceIn(0f, 1f))
    shader.setFloatUniform("frosted", if (frosted) 1f else 0f)
    shader.setFloatUniform("dark", if (dark) 1f else 0f)
    shader.setFloatUniform("tintRange", minimumTint, maximumTint)
    shader.setColorUniform("tint", tint.toArgb())
    effect(RenderEffect.createRuntimeShaderEffect(shader, "content"))
}
