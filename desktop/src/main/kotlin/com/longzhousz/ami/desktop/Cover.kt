package com.longzhousz.ami.desktop

import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import com.longzhousz.ami.core.Song
import com.longzhousz.ami.core.cloudMediaUrl
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import org.jetbrains.skia.Image
import org.jetbrains.skia.Rect
import org.jetbrains.skia.Surface
import java.net.HttpURLConnection
import java.net.URI

private val decoders = Dispatchers.IO.limitedParallelism(3)
private const val MAX_BYTES = 4 * 1024 * 1024

internal data class Cover(
    val songId: String,
    val image: ImageBitmap?,
    val tint: Color?,
)

internal val LocalCover = staticCompositionLocalOf<Cover?> { null }

@Composable
internal fun coverFor(
    song: Song?,
    thumbnail: Boolean = false,
): Cover? {
    if (song == null) return null
    val active = LocalCover.current
    if (active?.songId == song.id) return active
    val cover by produceState<Cover?>(null, song.id, song.cover, song.lyricsVersion, thumbnail) {
        value = null
        value =
            runInterruptible(decoders) {
                // Treat damaged or missing artwork as optional. The coroutine still propagates cancellation.
                val image =
                    runCatching {
                        val bytes = if (song.neteaseId == null) loadCover(song) else song.cover?.let(::remoteCover)
                        bytes?.let { resizeCover(it, if (thumbnail) 128 else 512) }
                    }.getOrNull()
                Cover(song.id, image, if (thumbnail) null else image?.tint())
            }
    }
    return cover?.takeIf { it.songId == song.id }
}

private fun remoteCover(url: String): ByteArray? {
    val request = URI(cloudMediaUrl(url, artwork = true)).toURL().openConnection() as HttpURLConnection
    return try {
        request.connectTimeout = 5000
        request.readTimeout = 8000
        request.instanceFollowRedirects = false
        if (request.responseCode != 200 || request.contentLengthLong > MAX_BYTES) return null
        request.inputStream.use { it.readNBytes(MAX_BYTES + 1) }.takeIf { it.size <= MAX_BYTES }
    } finally {
        request.disconnect()
    }
}

private fun resizeCover(
    bytes: ByteArray,
    limit: Int,
): ImageBitmap =
    Image.makeFromEncoded(bytes).use { source ->
        require(source.width.toLong() * source.height <= 25_000_000)
        val scale = minOf(1f, limit.toFloat() / maxOf(source.width, source.height))
        val w = (source.width * scale).toInt().coerceAtLeast(1)
        val h = (source.height * scale).toInt().coerceAtLeast(1)
        Surface.makeRasterN32Premul(w, h).use { surface ->
            surface.canvas.drawImageRect(source, Rect.makeWH(w.toFloat(), h.toFloat()))
            surface.makeImageSnapshot().use { it.toComposeImageBitmap() }
        }
    }

private fun ImageBitmap.tint(): Color {
    val pixels = toPixelMap()
    var saturation = 0f
    var chosen = Color(0xFF50659A)
    for (x in 0 until width step maxOf(1, width / 12)) {
        for (y in 0 until height step maxOf(1, height / 12)) {
            val color = pixels[x, y]
            val range = maxOf(color.red, color.green, color.blue) - minOf(color.red, color.green, color.blue)
            if (color.alpha > .75f && range > saturation) {
                chosen = color
                saturation = range
            }
        }
    }
    return chosen
}
