package com.longzhousz.ami.desktop

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.graphics.*
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.longzhousz.ami.core.Song
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.Surface
import kotlin.test.*

class FavoriteWallTest {
    private val song = Song("a", "a", title = "A", album = "Album", folder = "Music", lyricsVersion = "v1")

    @Test
    fun wallPicksDistinctAlbumsFromTheLoadedPrefixAndPrefersKnownArt() {
        val first = song.copy(id = "b", album = " album ", cover = "A.png")
        val shared = song.copy(id = "c", album = "Second", cover = first.cover)
        val other = song.copy(id = "d", album = "Third")
        assertEquals(listOf(first, other), wallAlbums(listOf(song, first, shared, other)))
        val cloud = song.copy(id = "netease:1", uri = "ami-cloud://song/1", neteaseId = "1", albumId = "42")
        val sameAlbum = cloud.copy(id = "netease:2", album = "Alias")
        val different = cloud.copy(id = "netease:3", albumId = "43")
        assertEquals(listOf(cloud, different), wallAlbums(listOf(cloud, sameAlbum, different)))
        val large = List(1000) { song.copy(id = "track:$it", album = "album:$it") }
        assertEquals(large.take(80), wallAlbums(large))
        assertEquals(listOf(song), wallAlbums(List(512) { song } + other))
    }

    @Test
    fun moreHorizontalRoomAddsCoversAndPixelScalingKeepsTheSameLayout() {
        val compact = wallTiles(800, 196, 96)
        val wide = wallTiles(1920, 360, 96)
        val highDpi = wallTiles(3840, 720, 192)
        assertEquals(IntOffset.Zero, wide.first())
        assertTrue(compact.size < wide.size)
        assertTrue(wide.count { it.y == 0 } >= 20)
        assertEquals(wide.map { IntOffset(it.x * 2, it.y * 2) }, highDpi)
        assertEquals(wide.size, wide.distinct().size)
    }

    @Test
    fun highDpiRequestUpgradesTheLocalThumbnailAndCanServeSmallerRows() {
        val cache = ThumbnailCache()
        val small = ImageBitmap(8, 8)
        val large = ImageBitmap(16, 16)
        assertSame(small, cache.get(song, 128) { small })
        assertSame(large, cache.get(song, 256) { large })
        assertSame(large, cache.get(song, 128) { fail("Larger thumbnail should be reused") })
        assertSame(small, cache.get(song.copy(lyricsVersion = "v2"), 128) { small })
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun aSingleCoverFillsTheTiltedWallAcrossAnUltrawideWindow() =
        runBlocking(Dispatchers.Main) {
            val art =
                Surface.makeRasterN32Premul(16, 16).use { surface ->
                    surface.canvas.clear(Color.Red.toArgb())
                    surface.makeImageSnapshot().use { it.toComposeImageBitmap() }
                }
            val scene =
                ImageComposeScene(3440, 360, coroutineContext = Dispatchers.Main) {
                    CompositionLocalProvider(LocalCover provides Cover(song.id, art, null)) {
                        FavoriteWall(listOf(song), 1440.dp)
                    }
                }
            try {
                scene.render(System.nanoTime()).use { frame ->
                    val pixels = frame.toComposeImageBitmap().toPixelMap()
                    for (x in listOf(4, 1720, 3435)) {
                        for (y in listOf(4, 135, 239)) {
                            val color = pixels[x, y]
                            assertTrue(color.red > .4f && color.green < .1f, "Missing cover at $x,$y")
                        }
                    }
                }
            } finally {
                scene.close()
            }
        }
}
