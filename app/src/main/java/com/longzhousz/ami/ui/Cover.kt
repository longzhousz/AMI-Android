package com.longzhousz.ami.ui

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import coil.imageLoader
import coil.memory.MemoryCache
import coil.request.ImageRequest
import coil.request.SuccessResult
import coil.transition.CrossfadeTransition
import coil.transition.Transition
import com.longzhousz.ami.AmiApplication
import com.longzhousz.ami.artwork.AlbumSleeve
import com.longzhousz.ami.core.Song
import com.longzhousz.ami.core.sleeveKey
import com.longzhousz.ami.data.ArtworkDownloader
import java.io.File

@Composable internal fun Cover(
    song: Song,
    modifier: Modifier = Modifier,
    animateChanges: Boolean = false,
) {
    Cover(song.cover, song.album, modifier, animateChanges, remember(song) { song.sleeveKey() })
}

@Composable internal fun Cover(
    path: String?,
    title: String,
    modifier: Modifier = Modifier,
    animateChanges: Boolean = false,
    sleeveKey: String = title,
) {
    Box(modifier) {
        if (path == null) {
            Fallback(title, sleeveKey)
        } else {
            RequestedCover(path, title, sleeveKey, animateChanges)
        }
    }
}

@Composable
private fun Fallback(
    title: String,
    sleeveKey: String,
) {
    AlbumSleeve(sleeveKey.hashCode(), Modifier.fillMaxSize().semantics { contentDescription = "《$title》占位封面" })
}

private data class DecodedCover(
    val key: MemoryCache.Key?,
    val painter: Painter,
)

private fun Bitmap.previewFor(path: String) = DecodedCover(MemoryCache.Key(path), BitmapPainter(asImageBitmap()))

@Composable
private fun RequestedCover(
    path: String,
    title: String,
    sleeveKey: String,
    animateChanges: Boolean,
) {
    val context = LocalContext.current
    val artwork = (context.applicationContext as? AmiApplication)?.artwork
    val imagePath = remember(path) { ArtworkDownloader.sharedUrl(path) ?: path }
    val latestPath by rememberUpdatedState(imagePath)
    var previous by remember { mutableStateOf<DecodedCover?>(null) }
    var failed by remember(imagePath) { mutableStateOf(false) }
    var retry by remember(imagePath) { mutableStateOf(false) }
    var showingImage by remember(imagePath, retry) { mutableStateOf(false) }
    val cached =
        remember(imagePath, context) {
            if (imagePath.startsWith("https://")) {
                (
                    context.imageLoader.memoryCache
                        ?.get(MemoryCache.Key(imagePath))
                        ?.bitmap ?: artwork?.preview(imagePath)
                )?.previewFor(imagePath)
            } else {
                null
            }
        }
    // Only failed, visible rows subscribe to later preview successes.
    if (failed) {
        Fallback(title, sleeveKey)
        if (artwork != null) {
            val revision by artwork.revision.collectAsStateWithLifecycle()
            LaunchedEffect(imagePath, revision) {
                artwork.preview(imagePath)?.let {
                    previous = it.previewFor(imagePath)
                    retry = true
                    failed = false
                }
            }
        }
        return
    }
    val retained = previous ?: cached
    // Draw before Coil's first frame. Once it has a painter it must be the only
    // layer, otherwise translucent pixels reveal the sleeve or double in opacity.
    if (!showingImage) {
        if (retained == null) {
            AlbumSleeve(sleeveKey.hashCode(), Modifier.fillMaxSize())
        } else {
            Image(retained.painter, null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
        }
    }
    val trackMillis = LocalAmiMotion.current.trackMillis
    // A completed request updates 'previous' for the next track. It must not
    // restart the current request, including on an immediate memory hit.
    val request =
        remember(imagePath, context, animateChanges, retry, trackMillis) {
            coverRequest(context, path, imagePath, previous, animateChanges, trackMillis)
        }
    key(imagePath, retry) {
        AsyncImage(
            request,
            "《$title》封面",
            Modifier.fillMaxSize(),
            contentScale = ContentScale.Fit,
            placeholder = retained?.painter,
            onLoading = { showingImage = it.painter != null },
            onSuccess = {
                if (imagePath == latestPath) {
                    showingImage = true
                    previous = DecodedCover(it.result.memoryCacheKey, it.painter)
                }
            },
            onError = {
                if (imagePath == latestPath) {
                    showingImage = false
                    val preview = artwork?.preview(imagePath)
                    previous = preview?.previewFor(imagePath)
                    failed = preview == null
                    retry = true
                }
            },
        )
    }
}

private fun coverRequest(
    context: Context,
    path: String,
    imagePath: String,
    previous: DecodedCover?,
    animateChanges: Boolean,
    trackMillis: Int,
): ImageRequest {
    val builder = ImageRequest.Builder(context)
    if (imagePath.startsWith("https://")) {
        builder.data(ArtworkDownloader.originalUrl(path) ?: imagePath).memoryCacheKey(imagePath)
        builder.placeholderMemoryCacheKey(previous?.key ?: MemoryCache.Key(imagePath))
    } else {
        builder.data(File(imagePath)).placeholderMemoryCacheKey(previous?.key)
    }
    if (trackMillis > 0 && previous != null && animateChanges) {
        // Coil skips cached results by default. The player's prewarmed next
        // cover needs the same transition, while shelf re-entry stays immediate.
        builder.transitionFactory { target, result ->
            if (result is SuccessResult) {
                CrossfadeTransition(target, result, trackMillis)
            } else {
                Transition.Factory.NONE.create(target, result)
            }
        }
    } else {
        builder.crossfade(if (previous == null) 0 else trackMillis)
    }
    return builder.build()
}
