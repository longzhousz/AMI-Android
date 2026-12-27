package com.longzhousz.ami.ui

import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.drawable.BitmapDrawable
import android.util.LruCache
import androidx.compose.animation.animateColor
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.updateTransition
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import coil.imageLoader
import coil.request.CachePolicy
import coil.request.ImageRequest
import coil.request.SuccessResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.cos
import kotlin.math.sin
import android.graphics.Color as AndroidColor

private data class ArtworkColors(
    val top: Color,
    val bottom: Color,
    val glow: Color,
    val accent: Color,
)

// Reserve separate brightness ranges for the base gradient and moving pools of light.
private fun artworkTones(
    darkest: Float,
    brightest: Float,
): ArtworkColors {
    fun gray(level: Float) = Color(level, level, level)
    return ArtworkColors(
        top = gray(.10f + .09f * brightest),
        bottom = gray(.025f + .05f * darkest),
        glow = gray(.36f + .18f * brightest),
        accent = gray(.24f + .15f * darkest),
    )
}

private val FallbackColors = artworkTones(darkest = .32f, brightest = .66f)
private val ArtworkColorCache = LruCache<String, ArtworkColors>(32)

internal fun clearArtworkColorCache() {
    ArtworkColorCache.evictAll()
}

/** Only the imminent neighbor, cancelled when playback/UI stops. Uses the existing bounded caches. */
internal suspend fun preparePlayerArtwork(
    context: Context,
    cover: String?,
) {
    if (cover == null) return
    val remote = cover.startsWith("https://")
    context.imageLoader.execute(
        ImageRequest
            .Builder(context)
            .data(if (remote) cover else File(cover))
            .size(
                context.resources.displayMetrics.widthPixels
                    .coerceIn(512, 1280),
            ).apply { if (remote) memoryCacheKey(cover) }
            .build(),
    )
    currentCoroutineContext().ensureActive()
    artworkColors(context, cover)
}

private suspend fun artworkColors(
    context: Context,
    cover: String?,
): ArtworkColors =
    withContext(Dispatchers.IO) {
        try {
            if (cover == null) return@withContext FallbackColors
            val remote = cover.startsWith("https://")
            val key = if (remote) cover else "$cover:${File(cover).lastModified()}"
            ArtworkColorCache.get(key)?.let { return@withContext it }
            val bitmap =
                if (remote) {
                    val result =
                        context.imageLoader.execute(
                            ImageRequest
                                .Builder(context)
                                .data(cover)
                                .size(48)
                                .allowHardware(false)
                                // Do not replace the prewarmed full cover's memory entry with a 48 px sample.
                                .memoryCachePolicy(CachePolicy.DISABLED)
                                .build(),
                        ) as? SuccessResult
                    (result?.drawable as? BitmapDrawable)?.bitmap
                } else {
                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeFile(cover, bounds)
                    var sample = 1
                    while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 48) sample *= 2
                    BitmapFactory.decodeFile(cover, BitmapFactory.Options().apply { inSampleSize = sample })
                } ?: return@withContext FallbackColors
            try {
                val regionLuma = LongArray(4)
                val regionCount = IntArray(4)
                val row = IntArray(bitmap.width)
                val height = bitmap.height
                for (y in 0 until height) {
                    bitmap.getPixels(row, 0, row.size, 0, y, row.size, 1)
                    val firstRegion = if (y >= height / 2) 2 else 0
                    for (x in row.indices) {
                        val pixel = row[x]
                        if (AndroidColor.alpha(pixel) > 128) {
                            val region = firstRegion + if (x >= row.size / 2) 1 else 0
                            // Rec. 709 luma weights scaled to 256 for these sRGB samples.
                            regionLuma[region] += 54L * AndroidColor.red(pixel) + 183L * AndroidColor.green(pixel) + 19L * AndroidColor.blue(pixel)
                            regionCount[region]++
                        }
                    }
                }
                val tones =
                    regionLuma.indices.filter { regionCount[it] > 0 }.map { region ->
                        regionLuma[region] / (256f * 255f * regionCount[region])
                    }
                if (tones.isEmpty()) return@withContext FallbackColors
                artworkTones(darkest = tones.min(), brightest = tones.max())
                    .also { ArtworkColorCache.put(key, it) }
            } finally {
                if (!remote) bitmap.recycle()
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            FallbackColors
        }
    }

/** Supporting text sits directly on the moving artwork palette in album and player views. */
internal val ColorScheme.artworkSupportingText: Color get() = lerp(onSurfaceVariant, onSurface, .45f)

/** A 48 px sample shares the artwork cache. Motion only invalidates drawing while visible/resumed. */
@Composable internal fun PlayerBackdrop(
    cover: String?,
    dark: Boolean = MaterialTheme.colorScheme.isDark,
) {
    val context = LocalContext.current
    // A prewarmed remote palette is available in the very same frame as the new cover/title.
    val cached = remember(cover) { cover?.takeIf { it.startsWith("https://") }?.let(ArtworkColorCache::get) }
    val loaded by produceState(cached ?: FallbackColors, cover) {
        value = artworkColors(context, cover)
    }
    val motion = LocalAmiMotion.current
    val transition = updateTransition(cached ?: loaded, label = "artwork-palette")
    val top = transition.animateColor({ tween(motion.trackMillis) }, label = "artwork-top") { it.top }
    val bottom = transition.animateColor({ tween(motion.trackMillis) }, label = "artwork-bottom") { it.bottom }
    val glow = transition.animateColor({ tween(motion.trackMillis) }, label = "artwork-glow") { it.glow }
    val accent = transition.animateColor({ tween(motion.trackMillis) }, label = "artwork-accent") { it.accent }
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val active = motion.enabled && LocalVisualsActive.current && lifecycle.isAtLeast(Lifecycle.State.RESUMED)
    val lastFrame = remember { floatArrayOf(0f) }
    val startPhase = remember(active) { lastFrame[0] }
    val phase =
        if (active) {
            rememberInfiniteTransition(label = "artwork-aurora").animateFloat(
                initialValue = startPhase,
                targetValue = startPhase + (Math.PI * 2).toFloat(),
                animationSpec = infiniteRepeatable(tween(26000, easing = LinearEasing), RepeatMode.Restart),
                label = "aurora-phase",
            )
        } else {
            remember(active) { mutableFloatStateOf(startPhase) }
        }
    Spacer(
        Modifier.fillMaxSize().drawWithCache {
            // Only a new palette or viewport changes the shaders. A clock tick moves the canvas.
            val base =
                Brush.verticalGradient(
                    if (dark) {
                        listOf(top.value, bottom.value)
                    } else {
                        listOf(lerp(Color.White, glow.value, .10f), lerp(Color(0xFFF7F7F7), accent.value, .07f))
                    },
                )
            val shade = if (dark) Brush.verticalGradient(listOf(Color.Black.copy(alpha = .05f), Color.Black.copy(alpha = .28f))) else null

            fun halo(
                color: Color,
                radius: Float,
                alpha: Float,
            ) = Brush.radialGradient(
                listOf(color.copy(alpha = alpha), color.copy(alpha = alpha * .35f), Color.Transparent),
                center = Offset.Zero,
                radius = (size.maxDimension * radius).coerceAtLeast(1f),
            )

            val upper = halo(glow.value, .64f, if (dark) .62f else .24f)
            val lower = halo(accent.value, .57f, if (dark) .55f else .20f)
            val foot = halo(glow.value, .44f, if (dark) .23f else .12f)
            onDrawBehind {
                val t = phase.value
                lastFrame[0] = t % (Math.PI * 2).toFloat()
                drawRect(base)

                fun drawHalo(
                    brush: Brush,
                    x: Float,
                    y: Float,
                ) {
                    val center = Offset(size.width * x, size.height * y)
                    translate(center.x, center.y) { drawRect(brush, topLeft = -center, size = size) }
                }
                drawHalo(upper, .38f + .36f * sin(t), .32f + .24f * cos(t))
                drawHalo(lower, .68f + .30f * cos(t), .65f + .22f * sin(t))
                drawHalo(foot, .5f + .40f * cos(t * 2), .85f + .16f * sin(t * 2))
                if (shade != null) drawRect(shade)
            }
        },
    )
}
