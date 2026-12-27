package com.longzhousz.ami.desktop

import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.Paint
import org.jetbrains.skia.PictureRecorder
import org.jetbrains.skia.Rect
import org.jetbrains.skia.Surface
import kotlin.test.*

class LiveLensTest {
    private fun Surface.pixels(): Bitmap = makeImageSnapshot().use { Bitmap.makeFromImage(it) }

    @Test
    fun thumbRefractsTheCurrentTrackAtEachPositionAndDensity() {
        Surface.makeRasterN32Premul(192, 96).use { surface ->
            val canvas = surface.canvas
            val dark = 0xFF101010.toInt()
            val foreground = 0xFF00FF00.toInt()
            LiveLens(GlassFinish.Thumb).use { lens ->
                for (density in listOf(1f, 1.5f, 2f)) {
                    for (left in listOf(12, 40)) {
                        val top = 10
                        val x = left + (2 * density).toInt()
                        val y = top + (18 * density).toInt()

                        fun drawLens() = lens.draw(canvas, left.toFloat(), top.toFloat(), 64 * density, 36 * density, density)

                        canvas.clear(dark)
                        drawLens()
                        val baseline = surface.pixels().use { it.getColor(x, y) and 255 }
                        canvas.clear(dark)
                        Paint().use { paint ->
                            // A stripe at 6–9 dp should bend into the 2 dp sample, outside its actual bounds.
                            paint.color = 0xFFFFFFFF.toInt()
                            canvas.drawRect(Rect.makeXYWH(left + 6 * density, 0f, 3 * density, 96f), paint)
                            drawLens()
                            paint.color = foreground
                            canvas.drawRect(Rect.makeXYWH(x.toFloat(), y + 1f, 1f, 1f), paint)
                        }
                        surface.pixels().use { pixels ->
                            assertTrue((pixels.getColor(x, y) and 255) > baseline + 80, "left=$left density=$density")
                            assertEquals(dark, pixels.getColor(left + 1, top + 1))
                            assertEquals(dark, pixels.getColor(left - 1, y))
                            assertEquals(foreground, pixels.getColor(x, y + 1))
                        }
                    }
                }
            }
        }
    }

    @Test
    fun recordedSearchLensUsesThePlaybackSurfaceAndCoversTransparentInput() {
        val picture =
            PictureRecorder().use { recorder ->
                val canvas = recorder.beginRecording(Rect.makeWH(80f, 36f))
                LiveLens(GlassFinish.Search).use { it.draw(canvas, 0f, 0f, 80f, 36f, 1f) }
                recorder.finishRecordingAsPicture()
            }
        picture.use {
            Surface.makeRasterN32Premul(80, 36).use { surface ->
                fun center(background: Int): Int {
                    surface.canvas.clear(background)
                    picture.playback(surface.canvas)
                    return surface.pixels().use { it.getColor(40, 18) }
                }
                val empty = center(0)
                assertEquals(255, empty ushr 24)
                assertTrue((center(0xFFFFFFFF.toInt()) and 255) > (empty and 255) + 20)
            }
        }
    }
}
