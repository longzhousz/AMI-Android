package com.longzhousz.ami.desktop

import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import com.longzhousz.ami.core.Song
import com.longzhousz.ami.core.cloudMediaUrl
import com.longzhousz.ami.core.sleeveKey
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import org.jetbrains.skia.Image
import org.jetbrains.skia.Rect
import org.jetbrains.skia.SamplingMode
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

// At most 96 local thumbnails (6 MiB at 128², 24 MiB at 256²). Never retain account artwork or URLs.
// The scan stamp changes on media, tag, sidecar or CUE edits. Decode outside the lock.
internal class ThumbnailCache(
    private val capacity: Int = 96,
) {
    private data class Sample(
        val size: Int,
        val image: ImageBitmap?,
    )

    private val images = LinkedHashMap<Pair<String, String>, Sample>(capacity, .75f, true)

    fun get(
        song: Song,
        size: Int = 128,
        decode: () -> ImageBitmap?,
    ): ImageBitmap? {
        if (song.neteaseId != null || song.lyricsVersion.isEmpty()) return decode()
        val key = song.uri to song.lyricsVersion
        synchronized(images) {
            val cached = images[key]
            if (cached != null && (cached.size >= size || cached.image == null)) return cached.image
        }
        val image = decode()
        synchronized(images) {
            // A smaller list thumbnail may have finished after a high-DPI wall request.
            if ((images[key]?.size ?: 0) < size) images[key] = Sample(size, image)
            if (images.size > capacity) images.remove(images.keys.first())
        }
        return image
    }
}

private val thumbnails = ThumbnailCache()

private fun decode(
    song: Song,
    limit: Int,
): ImageBitmap? =
    decodeCover(limit) {
        if (song.neteaseId == null) loadCover(song) else song.cover?.let(::remoteCover)
    }

@Suppress("TooGenericExceptionCaught") // Skia and third-party tag readers signal corrupt files in several ways.
private inline fun decodeCover(limit: Int, read: () -> ByteArray?): ImageBitmap? =
    try {
        read()?.let { resizeCover(it, limit) }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        checkActive()
        null
    }

@Composable
internal fun coverFor(
    song: Song?,
    thumbnailPixels: Int? = null,
): Cover? {
    if (song == null) return null
    val active = LocalCover.current
    if (active?.songId == song.id) return active
    val cover by produceState<Cover?>(null, song.id, song.cover, song.lyricsVersion, thumbnailPixels) {
        value = null
        value =
            runInterruptible(decoders) {
                if (thumbnailPixels == null) {
                    val image = decode(song, 768)
                    Cover(song.id, image, image?.tint() ?: song.sleeveTint())
                } else {
                    val image = thumbnails.get(song, thumbnailPixels) { decode(song, thumbnailPixels) }
                    Cover(song.id, image, null)
                }
            }
    }
    return cover?.takeIf { it.songId == song.id }
}

// Shelf entries are not playback tracks. Keep account artwork local to the visible cell.
@Composable
internal fun playlistCover(url: String?): ImageBitmap? {
    if (url == null) return null
    return key(url) {
        val image by produceState<ImageBitmap?>(null) {
            value = runInterruptible(decoders) { decodeCover(512) { remoteCover(url) } }
        }
        image
    }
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
            val original = Rect.makeWH(source.width.toFloat(), source.height.toFloat())
            val target = Rect.makeWH(w.toFloat(), h.toFloat())
            surface.canvas.drawImageRect(source, original, target, SamplingMode.LINEAR, null, true)
            surface.makeImageSnapshot().use { it.toComposeImageBitmap() }
        }
    }

internal fun Song.sleeveTint(): Color = gray(130 + sleeveKey().hashCode().mod(85))

private fun ImageBitmap.tint(): Color {
    val pixels = toPixelMap()
    var saturation = 0f
    var chosen = gray(175)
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
