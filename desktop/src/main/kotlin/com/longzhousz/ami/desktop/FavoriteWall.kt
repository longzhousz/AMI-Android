package com.longzhousz.ami.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.longzhousz.ami.core.Song
import com.longzhousz.ami.core.sleeveKey
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.sin

private const val TILT = 7f
private val radians = Math.toRadians(TILT.toDouble())
private val sine = sin(radians)
private val cosine = cos(radians)

// Only inspect the loaded prefix. Do not request another page or scan the whole library for a mosaic.
internal fun wallAlbums(songs: List<Song>): List<Song> {
    val albums = linkedMapOf<String, Song>()
    for (song in songs.asSequence().take(512)) {
        val album = song.sleeveKey()
        val previous = albums[album]
        if (previous == null || (previous.cover.isNullOrBlank() && !song.cover.isNullOrBlank())) albums[album] = song
        if (albums.size == 80) break
    }
    return albums.values.distinctBy { it.cover?.ifBlank { null } ?: it.id }
}

// Rotate the viewport back into the grid, then skip cells entirely beyond the clipped edges.
// The tile size is independent of the number of likes, even for a single album on an ultrawide display.
internal fun wallTiles(
    width: Int,
    height: Int,
    side: Int,
): List<IntOffset> {
    val columns = ceil((width * cosine + height * sine) / (2 * side)).toInt()
    val rows = ceil((height * cosine + width * sine) / (2 * side)).toInt()
    val halfTile = side * (cosine + sine) / 2
    return buildList {
        for (row in -rows..rows) {
            for (column in -columns..columns) {
                val x = column * side
                val y = row * side
                if (abs(x * cosine + y * sine) >= width / 2.0 + halfTile) continue
                if (abs(y * cosine - x * sine) >= height / 2.0 + halfTile) continue
                add(IntOffset(x, y))
            }
        }
    }.sortedBy { abs(it.y) * 4 + abs(it.x) }
}

@Composable
internal fun FavoriteWall(
    songs: List<Song>,
    viewportHeight: Dp,
    modifier: Modifier = Modifier.fillMaxWidth(),
    titleInset: Dp = 0.dp,
) {
    val albums = remember(songs) { wallAlbums(songs) }
    if (albums.isEmpty()) return
    val seeds = remember(albums) { albums.map { it.sleeveKey().hashCode() } }
    val base = ink
    val description = desktopText("library.recentCovers")
    val height = (viewportHeight * .38f).coerceIn(196.dp, 360.dp)
    BoxWithConstraints(modifier.height(height).clipToBounds()) {
        val side = 96.dp
        val pixels = with(LocalDensity.current) { side.roundToPx().coerceAtLeast(1) }
        val tiles = remember(constraints, pixels) { wallTiles(constraints.maxWidth, constraints.maxHeight, pixels) }
        val count = minOf(tiles.size, albums.size)
        val repeatRow = count * pixels < constraints.maxWidth
        val images =
            List(count) { i ->
                val song = albums[i]
                key(song.id) { coverFor(song, if (pixels > 128) 256 else 128)?.image }
            }
        Box(
            Modifier
                .matchParentSize()
                .graphicsLayer { rotationZ = -TILT }
                .clearAndSetSemantics { contentDescription = description },
            contentAlignment = Alignment.Center,
        ) {
            tiles.forEachIndexed { i, offset ->
                // If the albums cannot fill one row, stagger repeats instead of clustering identical covers.
                val index =
                    if (repeatRow) {
                        (offset.x / pixels + offset.y / pixels * ((count + 1) / 3)).mod(count)
                    } else {
                        i % count
                    }
                ArtworkImage(images[index], seeds[index], Modifier.offset { offset }.size(side))
            }
        }
        Box(
            Modifier.matchParentSize().background(
                Brush.verticalGradient(
                    0f to Color.Black.copy(.34f),
                    .36f to Color.Black.copy(.08f),
                    .68f to base.copy(.48f),
                    1f to base,
                ),
            ),
        )
        Text(
            desktopText("nav.likes"),
            Modifier
                .align(Alignment.BottomStart)
                .padding(start = titleInset + 24.dp, bottom = 16.dp)
                .floatingGlass(28.dp)
                .padding(horizontal = 22.dp, vertical = 10.dp),
            style = MaterialTheme.typography.h4,
        )
    }
}
