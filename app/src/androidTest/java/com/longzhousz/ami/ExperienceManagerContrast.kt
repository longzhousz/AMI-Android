package com.longzhousz.ami

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.core.graphics.ColorUtils
import androidx.test.platform.app.InstrumentationRegistry
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Collect every role before asserting, so a failing baseline still has full-frame and pixel evidence. */
internal fun managerContrastFailures(
    compose: ComposeContentTestRule,
    route: String,
): List<String> {
    val context = InstrumentationRegistry.getInstrumentation().targetContext
    val evidence = MaterialEvidence.open("manager-$route", "role,screenLeft,screenTop,x,y,backgroundX,ink,background,contrast")
    val labels =
        mapOf(
            "default" to R.string.experience_default,
            "status" to R.string.experience_preview,
            "edit" to R.string.experience_edit_layout,
            "save" to R.string.experience_save,
            "revert" to R.string.experience_discard_preview,
        )
    val roles = labels.mapValues { compose.onNodeWithText(context.getString(it.value), useUnmergedTree = true) }.toMutableMap()
    roles["title"] =
        compose.onNode(
            hasText(context.getString(R.string.experience_manage)) and SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading),
            useUnmergedTree = true,
        )
    roles["active"] = compose.onNodeWithText("Studio B", useUnmergedTree = true)
    roles["inactive"] = compose.onNodeWithText("Studio A", useUnmergedTree = true)
    roles["check"] = compose.onNodeWithContentDescription(context.getString(R.string.experience_selected), useUnmergedTree = true)
    val regions =
        roles.mapValues { (_, node) ->
            val bounds = node.assertIsDisplayed().fetchSemanticsNode().boundsInWindow
            Rect(bounds.left.roundToInt(), bounds.top.roundToInt(), bounds.right.roundToInt(), bounds.bottom.roundToInt())
        }
    // Semantics can be ready a frame before the native dialog is on screen. Match its rendered
    // glyphs in the system screenshot before sampling. This also waits for the busy/pressed state.
    val markers =
        listOf("title", "save", "inactive").flatMap { name ->
            val bitmap = roles.getValue(name).captureToImage().asAndroidBitmap()
            val area = regions.getValue(name)
            glyphInteriors(bitmap).map { point ->
                ScreenMarker(area.left + point.x, area.top + point.y, bitmap.getPixel(point.x, point.y))
            }
        }
    check(markers.isNotEmpty())
    val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
    var captured: Bitmap? = null
    compose.waitUntil(8_000) {
        captured?.recycle()
        val frame = checkNotNull(automation.takeScreenshot())
        captured = frame
        markers.all { it.matches(frame) }
    }
    val frame = checkNotNull(captured)
    evidence?.image("screen", frame)
    val failures = mutableListOf<String>()
    for ((name, bounds) in regions) {
        val bitmap = Bitmap.createBitmap(frame, bounds.left, bounds.top, bounds.width(), bounds.height())
        evidence?.image(name, bitmap)
        val samples = glyphInteriors(bitmap)
        for (probe in samples) {
            val ink = bitmap.getPixel(probe.x, probe.y)
            val background = bitmap.getPixel(probe.backgroundX, probe.y)
            evidence?.row(name, bounds.left, bounds.top, probe.x, probe.y, probe.backgroundX, evidenceArgb(ink), evidenceArgb(background), String.format(Locale.ROOT, "%.3f", probe.ratio))
        }
        val lowest = samples.minOfOrNull { it.ratio } ?: 1.0
        if (lowest < if (name == "check") 3.0 else 4.5) failures += "$route/$name=$lowest"
    }
    frame.recycle()
    return failures
}

private data class ScreenMarker(
    val x: Int,
    val y: Int,
    val expected: Int,
) {
    fun matches(frame: Bitmap): Boolean {
        val pixel = frame.getPixel(x, y)
        return abs(Color.red(pixel) - Color.red(expected)) <= 18 &&
            abs(Color.green(pixel) - Color.green(expected)) <= 18 &&
            abs(Color.blue(pixel) - Color.blue(expected)) <= 18
    }
}

private data class ManagerPixel(
    val x: Int,
    val y: Int,
    val backgroundX: Int,
    val ratio: Double,
)

/** Select solid strokes in the left, middle and right thirds of the ink, ignoring antialiasing and blank row space. */
private fun glyphInteriors(bitmap: Bitmap): List<ManagerPixel> {
    val width = bitmap.width
    val height = bitmap.height
    val pixels = IntArray(width * height)
    bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
    val luminance = DoubleArray(pixels.size) { ColorUtils.calculateLuminance(pixels[it]) }
    val columns = arrayOfNulls<ManagerPixel>(width)
    val neighbors = intArrayOf(-8, -4, 4, 8)
    for (y in 2 until height - 2) {
        for (x in 2 until width - 2) {
            val index = y * width + x
            val ink = luminance[index]
            if (abs(ink - luminance[index + width]) > .015) continue
            val margin = luminance[(height - 1) * width + x]
            for (dx in neighbors) {
                val adjacent = x + dx
                if (adjacent !in 1 until width - 1) continue
                val bg = luminance[index + dx]
                if (abs(bg - margin) >= abs(ink - margin) || abs(bg - luminance[index + dx + width]) > .015) continue
                val ratio = (max(ink, bg) + .05) / (min(ink, bg) + .05)
                if (ratio > (columns[x]?.ratio ?: 1.15)) columns[x] = ManagerPixel(x, y, adjacent, ratio)
            }
        }
    }
    val strokes = columns.filterNotNull()
    if (strokes.isEmpty()) return emptyList()
    val left = strokes.first().x
    val span = strokes.last().x - left + 1
    return strokes.groupBy { (it.x - left) * 3 / span }.values.map { group -> group.maxBy { it.ratio } }
}
