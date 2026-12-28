package com.longzhousz.ami.desktop

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.*
import com.longzhousz.ami.core.LyricWord
import com.longzhousz.ami.core.Song
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.Surface
import kotlin.test.*

class DesktopUiTest {
    @Test
    fun materialRolesAndLayeredTextRemainNeutralAndLegible() {
        for (tones in listOf(day, night)) {
            with(tones) {
                val colors = desktopColors(this)
                val surfaces = listOf(colors.background, colors.surface, raised, tile.compositeOver(raised))
                val actions = listOf(colors.primary, colors.primaryVariant, colors.secondary, colors.secondaryVariant, colors.error)
                val content = listOf(colors.onBackground, colors.onSurface, colors.onPrimary, colors.onSecondary, colors.onError)
                (surfaces + actions + content + listOf(edge, pendingLyric) + trackGradient).forEach(::assertNeutral)
                for (surface in surfaces) {
                    assertReadable(colors.onSurface, surface)
                    assertReadable(subtle, surface)
                    assertReadable(pendingLyric, surface)
                    assertReadable(colors.error, surface)
                }
                assertReadable(colors.onPrimary, colors.primary)
                assertReadable(colors.onSecondary, colors.secondary)
                assertReadable(colors.onError, colors.error)
            }
        }
    }

    @Test
    fun onlyTheBackdropIsDesaturatedEvenForBrightAlbumArt() {
        for (original in listOf(Color.Red, Color.Green, Color.Blue, Color.White, Color.Black)) {
            val art =
                Surface.makeRasterN32Premul(16, 16).use { surface ->
                    surface.canvas.clear(original.toArgb())
                    surface.makeImageSnapshot().use { it.toComposeImageBitmap() }
                }
            for (vivid in listOf(false, true)) {
                val backdrop = makeBackdrop(Cover("image", art, original), vivid)
                val pixels = backdrop.toPixelMap()
                var brightest = Color.Black
                for (x in 0 until backdrop.width step 4) {
                    for (y in 0 until backdrop.height step 4) {
                        val pixel = pixels[x, y]
                        assertNeutral(pixel)
                        if (pixel.red > brightest.red) brightest = pixel
                    }
                }
                val glass = Color.White.copy(.095f).compositeOver(brightest)
                with(night) {
                    assertReadable(subtle, tile.compositeOver(glass))
                    assertReadable(pendingLyric, glass)
                    assertReadable(remainingTrack.compositeOver(glass), glass, minimum = 3f)
                }
                assertEquals(original, art.toPixelMap()[0, 0])
            }
        }
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun aMissingAlbumKeepsItsSleeveAcrossTracksWithoutTintingRealArtwork() =
        runBlocking(Dispatchers.Main) {
            val first = Song("a", "file:a", folder = "Music/CD 1", title = "A", album = "Night")
            val second = first.copy(id = "b", title = "B", album = " NIGHT ", folder = "Music/Disc 2")
            val other = second.copy(folder = "Day")
            val art =
                Surface.makeRasterN32Premul(16, 16).use { surface ->
                    surface.canvas.clear(Color.Red.toArgb())
                    surface.makeImageSnapshot().use { it.toComposeImageBitmap() }
                }

            fun samples(
                song: Song,
                side: Int,
                image: ImageBitmap? = null,
            ): List<Color> {
                val scene =
                    ImageComposeScene(side, side, coroutineContext = Dispatchers.Main) {
                        CompositionLocalProvider(LocalCover provides Cover(song.id, image, null)) {
                            Artwork(song, Modifier.fillMaxSize())
                        }
                    }
                try {
                    return scene.render(System.nanoTime()).use { frame ->
                        val pixels = frame.toComposeImageBitmap().toPixelMap()
                        List(256) { index ->
                            pixels[side * (index % 16 + 2) / 19, side * (index / 16 + 2) / 19]
                        }
                    }
                } finally {
                    scene.close()
                }
            }
            for (side in listOf(44, 176)) {
                val sleeve = samples(first, side)
                sleeve.forEach(::assertNeutral)
                assertEquals(sleeve, samples(second, side))
                assertTrue(sleeve.maxOf { it.red } - sleeve.minOf { it.red } > .35f)
                assertTrue(sleeve.zip(samples(other, side)) { a, b -> kotlin.math.abs(a.red - b.red) }.average() > .03)
                assertTrue(samples(first, side, art).all { it == Color.Red })
            }
        }

    private fun assertNeutral(color: Color) {
        assertEquals(color.red, color.green, 1f / 255f)
        assertEquals(color.red, color.blue, 1f / 255f)
    }

    private fun assertReadable(
        foreground: Color,
        background: Color,
        minimum: Float = 4.5f,
    ) {
        val light = maxOf(foreground.luminance(), background.luminance())
        val dark = minOf(foreground.luminance(), background.luminance())
        val ratio = (light + .05f) / (dark + .05f)
        assertTrue(ratio >= minimum, "$foreground on $background has contrast $ratio")
    }

    @Test
    fun lensesCompileAndBackdropRendersRealAndMissingCovers() {
        assertNotNull(lensEffect)
        val icon = iconBitmap()
        val dim = makeBackdrop(null, false)
        val vivid = makeBackdrop(Cover("image", icon, Color.Cyan), true)
        assertEquals(dim.width, vivid.width)
        assertEquals(dim.height, vivid.height)
        val pixels = vivid.toPixelMap()
        assertEquals(1f, pixels[15, 15].alpha)
        assertNotEquals(pixels[15, 15], pixels[200, 120])
        assertNotEquals(pixels[15, 15], dim.toPixelMap()[15, 15])
    }

    @Test
    fun smallWindowsAndFractionalScalesKeepAllTargetsReachable() {
        for (scale in listOf(1f, 1.25f, 1.5f, 2f)) {
            for (width in listOf(288, 331, 432)) {
                val pixels = (width * scale).toInt()
                val stops = TabStops(pixels, Destination.entries.size, scale)
                assertTrue(stops.slot >= 48 * scale)
                for (target in Destination.entries.indices) {
                    val center = (target + .5f) * stops.slot
                    assertEquals(target, stops.hit(center))
                    assertEquals(target, stops.closest(stops.carry(center)))
                }
                assertEquals(0, stops.hit(0f))
                assertEquals(Destination.entries.lastIndex, stops.hit(pixels - .01f))
            }
        }
    }

    @Test
    fun dragUsesTheThumbCenterAndStaysInRangeOffTheWindow() {
        assertEquals(0f, scrubPosition(-20f, 220, 10f))
        assertEquals(.5f, scrubPosition(110f, 220, 10f))
        assertEquals(1f, scrubPosition(248f, 220, 10f))
        assertTrue(scrubPosition(0f, 0, 10f).isFinite())
    }

    @Test
    fun pickingUpTheEdgeOfThePillDoesNotJumpOrCommitUntilDragged() {
        // The 86 dp volume slider has 66 dp of travel. Press 7 dp to the right of its center.
        val grab = SliderGrab(50f, 86, 10f, .5f, 8.7f)
        assertNull(grab.position(50f))
        assertNull(grab.position(50.2f))
        assertEquals(.75f, grab.position(66.5f))
        assertEquals(.5f, grab.position(50f))
        assertEquals(0f, grab.position(-1f))
        assertEquals(1f, grab.position(91f))
        assertEquals(.25f, SliderGrab(26.5f, 86, 10f, .5f, 8.7f).position(26.5f))
        assertNull(SliderGrab(10f, 20, 10f, .5f, 8.7f).position(3f))
    }

    @Test
    fun wordHighlightUsesRealTimesAndHandlesZeroLengthSyllables() {
        val word = LyricWord(1200L, 1650L, 0, 1)
        assertEquals(0f, word.progressAt(1199))
        assertEquals(.5f, word.progressAt(1425))
        assertEquals(1f, word.progressAt(1750))
        assertEquals(1f, word.copy(end = word.start).progressAt(1200))
    }

    @Test
    fun displaySortingIsStableReversibleAndDoesNotChangePlaylistOccurrences() {
        val a = Song("a", "a", title = "Sun", folder = "", album = "A", duration = 2400, artist = "Z")
        val b = a.copy(id = "b", title = "Moon", album = "B", duration = 1500, artist = "N")
        val c = a.copy(id = "c", title = "Stars", artist = "C")
        val tracks = listOf(a, b, c, a)
        val byTime = null.cycle(TrackField.Duration)
        assertEquals(listOf(b, a, c, a), byTime?.apply(tracks))
        val descending = byTime.cycle(TrackField.Duration)
        assertEquals(listOf(a, c, a, b), descending?.apply(tracks))
        assertNull(descending.cycle(TrackField.Duration))
        assertEquals(listOf(b, c, a, a), descending.cycle(TrackField.Title)?.apply(tracks))
        assertEquals(listOf(c, b, a, a), TrackOrder(TrackField.Artist).apply(tracks))
        assertEquals(listOf(a, c, a, b), TrackOrder(TrackField.Album).apply(tracks))
        assertEquals(listOf(a, b, c, a), tracks)
    }

    @Test
    fun thumbnailsShareCueImagesInvalidateOnScanAndDoNotRetainOnlineMetadata() {
        val cache = ThumbnailCache(2)
        val song = Song("id", "source", folder = "", title = "test", lyricsVersion = "v1")
        var count = 0

        fun read(track: Song) =
            cache.get(track) {
                count++
                null
            }
        read(song)
        read(song.copy(id = "cue2"))
        assertEquals(1, count)
        read(song.copy(lyricsVersion = "v2"))
        read(song.copy(uri = "second"))
        read(song)
        assertEquals(4, count)
        repeat(2) { read(song.copy(neteaseId = "1")) }
        assertEquals(6, count)
    }
}
