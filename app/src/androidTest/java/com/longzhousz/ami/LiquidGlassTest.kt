package com.longzhousz.ami

import android.graphics.Bitmap
import android.os.SystemClock
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.longzhousz.ami.core.experience.ExperienceSurfaceRole
import com.longzhousz.ami.motion.ActionState
import com.longzhousz.ami.ui.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.math.abs
import kotlin.math.roundToInt

/** PixelCopy runs through Android's hardware renderer, including the library's RuntimeShaders. */
@RunWith(AndroidJUnit4::class)
class LiquidGlassTest {
    @get:Rule val compose = createComposeRule()
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    private fun capture(
        name: String,
        bitmap: Bitmap = compose.onRoot().captureToImage().asAndroidBitmap(),
    ): Bitmap {
        File(context.filesDir, "qa/$name.png").apply { parentFile!!.mkdirs() }.outputStream().use {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
        return bitmap
    }

    private fun captureMenu(
        mode: String,
        marker: Offset,
        color: Color,
    ): Bitmap {
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        val deadline = SystemClock.uptimeMillis() + 5_000
        val x = marker.x.roundToInt()
        val y = marker.y.roundToInt()
        val expected = color.toArgb()
        while (true) {
            val frame = requireNotNull(automation.takeScreenshot())
            val pixel = frame.getPixel(x, y)
            // The emulator compositor can round channels during display color conversion.
            val menuVisible =
                abs(android.graphics.Color.red(pixel) - android.graphics.Color.red(expected)) <= 8 &&
                    abs(android.graphics.Color.green(pixel) - android.graphics.Color.green(expected)) <= 8 &&
                    abs(android.graphics.Color.blue(pixel) - android.graphics.Color.blue(expected)) <= 8
            if (menuVisible || SystemClock.uptimeMillis() >= deadline) {
                capture("glass-menu-$mode", frame)
                assertTrue("$mode: Expected popup marker at ($x, $y), found ${Integer.toHexString(pixel)}", menuVisible)
                return frame
            }
            frame.recycle()
            SystemClock.sleep(32)
        }
    }

    private fun difference(
        a: Bitmap,
        b: Bitmap,
    ): Double {
        var total = 0L
        var count = 0
        for (y in 0 until a.height step 12) {
            for (x in 0 until a.width step 12) {
                val left = a.getPixel(x, y)
                val right = b.getPixel(x, y)
                total += abs(android.graphics.Color.red(left) - android.graphics.Color.red(right)) +
                    abs(android.graphics.Color.green(left) - android.graphics.Color.green(right)) +
                    abs(android.graphics.Color.blue(left) - android.graphics.Color.blue(right))
                count++
            }
        }
        return total.toDouble() / count.coerceAtLeast(1)
    }

    @Test fun searchDropSplitsOnInputAndReturnsFocusAfterAnEdgePress() {
        var query by mutableStateOf("")
        var direction by mutableStateOf(LayoutDirection.Ltr)
        var clears = 0
        compose.setContent {
            AmiTheme("light") {
                CompositionLocalProvider(LocalLayoutDirection provides direction) {
                    Box(Modifier.width(290.dp).background(Color.Black)) {
                        LibrarySearchField(
                            query,
                            { query = it },
                            remember { FocusRequester() },
                            "搜索",
                            "field",
                            onClear = {
                                clears++
                                query = ""
                            },
                        ) {}
                    }
                }
            }
        }
        val field = compose.onNodeWithTag("field")
        val clear = compose.onNodeWithContentDescription("清空搜索")

        fun neck(name: String): Float {
            val image = capture("glass-search-$name", field.captureToImage().asAndroidBitmap())
            val inset = (image.height * 52f / 48f).roundToInt()
            val x = if (direction == LayoutDirection.Rtl) inset else image.width - inset
            val bright = (0 until image.height).count { android.graphics.Color.red(image.getPixel(x, it)) > 180 }
            return bright.toFloat() / image.height
        }

        val original = field.fetchSemanticsNode()
        for (layout in listOf(LayoutDirection.Ltr, LayoutDirection.Rtl)) {
            compose.runOnIdle { direction = layout }
            val side = layout.name.lowercase()
            assertTrue(neck("$side-empty") > .85f)
            field.performTextInput("Maple")
            clear.assertWidthIsEqualTo(48.dp).assertHeightIsEqualTo(48.dp)
            assertTrue(neck("$side-split") < .05f)
            clear.performTouchInput { click(Offset(center.x + 19.dp.toPx(), center.y)) }
            clear.assertDoesNotExist()
            field.assertIsFocused()
            assertTrue(neck("$side-joined") > .85f)
            assertEquals(original.id, field.fetchSemanticsNode().id)
            field.performTextInput("Rain")
            field.assertTextEquals("Rain")
            field.performTextClearance()
        }
        assertEquals(2, clears)
    }

    @Test fun actionDropJoinsWithoutShiftingTheTargetAndSeparatesForRetry() {
        var state by mutableStateOf(ActionState.Idle)
        var motion by mutableStateOf(true)
        compose.setContent {
            AmiTheme("dark") {
                CompositionLocalProvider(LocalMotionEnabled provides motion) {
                    Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
                        GlassActionButton("保存设置", "保存中", state) { state = ActionState.Pending }
                    }
                }
            }
        }
        val button = compose.onNodeWithText("保存设置")
        val original = button.fetchSemanticsNode()

        fun neck(name: String): Float {
            val bounds = button.fetchSemanticsNode()
            assertEquals(original.id, bounds.id)
            assertEquals(original.boundsInRoot, bounds.boundsInRoot)
            val image = capture("glass-action-$name", button.captureToImage().asAndroidBitmap())
            // Midpoint of the 9 dp gap just before the 48 dp circle.
            val x = image.width - (image.height * 52.5f / 48f).roundToInt()
            val bright = (0 until image.height).count { android.graphics.Color.red(image.getPixel(x, it)) > 180 }
            return bright.toFloat() / image.height
        }

        assertTrue(neck("idle") < .05f)
        compose.mainClock.autoAdvance = false
        try {
            button.performClick()
            compose.mainClock.advanceTimeBy(144)
            neck("joining")
            compose.mainClock.advanceTimeBy(900)
            button.assertIsNotEnabled()
            assertTrue(neck("waiting") > .90f)
            compose.runOnIdle { state = ActionState.Retry }
            compose.mainClock.advanceTimeBy(1100)
            button.assertIsEnabled()
            assertTrue(neck("retry") < .05f)
            compose.runOnIdle {
                motion = false
                state = ActionState.Success
            }
            compose.mainClock.advanceTimeBy(64)
            assertTrue(neck("saved") > .90f)
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }

    @Test fun draggingAButtonMovesOnlyThePaintAndCancelsOutsideItsOriginalBounds() {
        var clicks = 0
        compose.setContent {
            AmiTheme("dark") {
                CompositionLocalProvider(LocalMotionEnabled provides true) {
                    GlassBackdropHost(
                        Modifier.fillMaxSize(),
                        background = { Box(Modifier.fillMaxSize().background(Color.Black)) },
                    ) {
                        Box(Modifier.align(Alignment.Center).size(184.dp, 112.dp).testTag("sample"), contentAlignment = Alignment.Center) {
                            GlassButton({ clicks++ }, Modifier.size(56.dp).testTag("button"), primary = true) {}
                        }
                    }
                }
            }
        }
        val button = compose.onNodeWithTag("button")
        val bounds = button.fetchSemanticsNode().boundsInRoot

        fun silhouette(state: String): IntRange {
            val image = capture("glass-button-$state", compose.onNodeWithTag("sample").captureToImage().asAndroidBitmap())
            val bright = (0 until image.width).filter { android.graphics.Color.red(image.getPixel(it, image.height / 2)) > 180 }
            assertTrue("Missing button fill in $state", bright.isNotEmpty())
            return bright.first()..bright.last()
        }

        val idle = silhouette("idle")
        compose.mainClock.autoAdvance = false
        try {
            button.performTouchInput { down(center) }
            compose.mainClock.advanceTimeBy(450)
            val held = silhouette("held")
            assertTrue("Pressed button should expand: $idle -> $held", held.count() > idle.count() * 1.035f)
            button.performTouchInput { moveTo(Offset(width * .8f, center.y)) }
            compose.mainClock.advanceTimeBy(350)
            val pulled = silhouette("pulled")
            val displacement = (pulled.first + pulled.last - held.first - held.last) / 2f
            assertTrue("Expected visible movement: $held -> $pulled", displacement > bounds.width * .04f)
            assertEquals(bounds, button.fetchSemanticsNode().boundsInRoot)
            button.performTouchInput {
                moveTo(Offset(width * 1.8f, center.y))
                up()
            }
            compose.mainClock.advanceTimeBy(1500)
            val settled = silhouette("settled")
            assertEquals(idle.first.toFloat(), settled.first.toFloat(), 2f)
            assertEquals(idle.last.toFloat(), settled.last.toFloat(), 2f)
            compose.runOnIdle { assertEquals(0, clicks) }
        } finally {
            compose.mainClock.autoAdvance = true
        }
        button.performTouchInput { click() }
        compose.runOnIdle { assertEquals(1, clicks) }
    }

    @Test fun glassIconLeavesLongPressAndScrollingToTheirNativeHandlers() {
        val actions = mutableListOf<String>()
        lateinit var scroll: ScrollState
        compose.setContent {
            AmiTheme("dark") {
                CompositionLocalProvider(LocalMotionEnabled provides true) {
                    GlassBackdropHost(Modifier.fillMaxSize()) {
                        scroll = rememberScrollState()
                        Column(Modifier.align(Alignment.Center).size(160.dp, 224.dp).verticalScroll(scroll)) {
                            Spacer(Modifier.height(100.dp))
                            ActionIcon(
                                Icons.Rounded.PlayArrow,
                                "试听",
                                { actions += "play" },
                                onLongClick = { actions += "more" },
                                onLongClickLabel = "更多选项",
                            )
                            Spacer(Modifier.height(320.dp))
                        }
                    }
                }
            }
        }
        val play = compose.onNodeWithContentDescription("试听")
        play.performTouchInput { longClick() }
        play.performTouchInput { click() }
        play.performTouchInput { swipe(center, Offset(center.x, -height.toFloat())) }
        compose.runOnIdle {
            assertTrue("Dragging from an icon should scroll its parent", scroll.value > 0)
            assertEquals(listOf("more", "play"), actions)
        }
    }

    @Test fun holdingTheActivePageRaisesTheLensWithoutChangingTheHitTarget() {
        val tabs = listOf(AppNavigationTab.LIBRARY, AppNavigationTab.SETTINGS, AppNavigationTab.FAVORITES)
        val events = mutableListOf<Int>()
        compose.setContent {
            AmiTheme("dark") {
                CompositionLocalProvider(LocalMotionEnabled provides true) {
                    GlassBackdropHost(Modifier.fillMaxSize()) {
                        Box(
                            Modifier
                                .align(Alignment.Center)
                                .fillMaxWidth()
                                .height(110.dp)
                                .testTag("sample"),
                            contentAlignment = Alignment.Center,
                        ) {
                            AppNavigation(tabs, AppNavigationTab.SETTINGS.ordinal, { events += it }, { events += it })
                        }
                    }
                }
            }
        }
        val tab = compose.onNodeWithContentDescription("设置")
        val lens = compose.onNodeWithTag("app-navigation-lens", useUnmergedTree = true)

        fun frame(name: String) = capture(name, compose.onNodeWithTag("sample").captureToImage().asAndroidBitmap())

        val rest = tab.fetchSemanticsNode().boundsInRoot
        val before = frame("glass-navigation-idle")
        lens.assertDoesNotExist()
        compose.mainClock.autoAdvance = false
        try {
            tab.performTouchInput { down(center) }
            compose.mainClock.advanceTimeBy(450)
            val held = lens.fetchSemanticsNode().boundsInRoot
            assertEquals(rest.center.x, held.center.x, 2f)
            assertEquals(rest.center.y, held.center.y, 2f)
            assertTrue(held.width > rest.width * 1.08f)
            assertTrue(held.height > rest.height * 1.08f)
            assertEquals(rest, tab.fetchSemanticsNode().boundsInRoot)
            val raised = frame("glass-navigation-held")
            assertTrue("The raised lens must visibly change the rail", difference(before, raised) > 1)
            tab.performTouchInput { moveTo(Offset(width * 3f, center.y)) }
            compose.mainClock.advanceTimeBy(180)
            val end = compose.onNodeWithContentDescription("我喜欢").fetchSemanticsNode().boundsInRoot
            val pulled = lens.fetchSemanticsNode().boundsInRoot
            assertTrue(pulled.center.x > end.center.x)
            assertTrue(pulled.center.x - end.center.x < end.width * .15f)
            frame("glass-navigation-pulled")
            tab.performTouchInput { cancel() }
            compose.mainClock.advanceTimeBy(1200)
            lens.assertDoesNotExist()
            tab.assertIsSelected()
            compose.runOnIdle { assertTrue(events.isEmpty()) }
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }

    @Test fun floatingLensBendsTheBackdropAtBothEdgesAndKeepsTheMiddleAligned() {
        var role by mutableStateOf(ExperienceSurfaceRole.Plain)
        compose.setContent {
            AmiTheme("light") {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    GlassBackdropHost(Modifier.size(168.dp, 136.dp), background = {
                        Canvas(Modifier.fillMaxSize()) {
                            drawRect(Color(0xFF3078D0))
                            val diagonal =
                                Path().apply {
                                    moveTo(0f, 0f)
                                    lineTo(size.width, 0f)
                                    lineTo(size.width, size.height * .75f)
                                    lineTo(0f, size.height * .25f)
                                    close()
                                }
                            drawPath(diagonal, Color(0xFFE05040))
                        }
                    }) {
                        GlassSurface(Modifier.fillMaxSize().testTag("lens"), role = role) {}
                    }
                }
            }
        }
        val lens = compose.onNodeWithTag("lens")
        val source = lens.captureToImage().asAndroidBitmap()
        compose.runOnIdle { role = ExperienceSurfaceRole.Floating }
        val glass = lens.captureToImage().asAndroidBitmap()
        val pxPerDp = glass.width / 168f

        // The red/blue crossing stays at the same coordinate under an ordinary tint or uniform blur.
        fun crossing(
            bitmap: Bitmap,
            x: Int,
        ): Int =
            (bitmap.height / 6 until bitmap.height * 5 / 6).first { y ->
                val color = bitmap.getPixel(x, y)
                android.graphics.Color.blue(color) > android.graphics.Color.red(color)
            }

        fun shift(x: Int) = (crossing(glass, x) - crossing(source, x)) / pxPerDp
        val inset = (2f * pxPerDp).roundToInt()
        assertTrue("Left bevel should sample farther right", shift(inset) >= 1f)
        assertTrue("Right bevel should sample farther left", shift(glass.width - 1 - inset) <= -1f)
        assertTrue("The center should preserve alignment", abs(shift(glass.width / 2)) <= 1f)
    }

    @Test fun pressingALensRefractsNeutralStripesWithoutColoredEdges() {
        var pressure by mutableFloatStateOf(0f)
        compose.setContent {
            AmiTheme("dark") {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    GlassBackdropHost(Modifier.size(168.dp, 96.dp), background = {
                        Canvas(Modifier.fillMaxSize()) {
                            drawRect(Color.Black)
                            val stripe = size.width / 28
                            repeat(14) { drawRect(Color.White, Offset(it * 2 * stripe, 0f), Size(stripe, size.height)) }
                        }
                    }) {
                        Box(Modifier.fillMaxSize().testTag("stripes").liquidGlass(material = GlassMaterial.TextLens, lensMotion = { pressure }))
                    }
                }
            }
        }
        val lens = compose.onNodeWithTag("stripes")
        val rest = lens.captureToImage().asAndroidBitmap()
        compose.runOnIdle { pressure = 1f }
        val pressed = lens.captureToImage().asAndroidBitmap()
        try {
            assertTrue("The lens should magnify the pattern", difference(rest, pressed) > 10)
            for (x in 0 until pressed.width) {
                val pixel = pressed.getPixel(x, pressed.height / 2)
                val r = android.graphics.Color.red(pixel)
                val g = android.graphics.Color.green(pixel)
                val b = android.graphics.Color.blue(pixel)
                assertTrue("Unexpected fringe at x=$x ($r, $g, $b)", maxOf(r, g, b) - minOf(r, g, b) <= 3)
            }
        } finally {
            rest.recycle()
            pressed.recycle()
        }
    }

    @Test fun auroraMovesWhileVisibleAndStopsWhenCovered() {
        var active by mutableStateOf(true)
        compose.mainClock.autoAdvance = false
        compose.setContent {
            AmiTheme("dark") {
                CompositionLocalProvider(LocalVisualsActive provides active) {
                    GlassBackdropHost(Modifier.fillMaxSize(), background = { PlayerBackdrop(null, dark = true) }) {
                        GlassSurface(
                            Modifier
                                .align(Alignment.BottomCenter)
                                .padding(32.dp)
                                .fillMaxWidth()
                                .height(100.dp),
                            role = ExperienceSurfaceRole.Group,
                        ) {
                            Text("AMI", Modifier.align(Alignment.Center))
                        }
                    }
                }
            }
        }
        compose.mainClock.advanceTimeBy(1000)
        compose.waitForIdle()
        val start = capture("glass-aurora-start")
        compose.mainClock.advanceTimeBy(6500)
        compose.waitForIdle()
        val moving = capture("glass-aurora-moving")
        assertTrue("The artwork glow must actually flow", difference(start, moving) > 2)
        compose.runOnIdle { active = false }
        compose.mainClock.advanceTimeBy(600)
        compose.waitForIdle()
        val paused = capture("glass-aurora-paused")
        compose.mainClock.advanceTimeBy(6500)
        compose.waitForIdle()
        val still = capture("glass-aurora-still")
        assertTrue("Covered pages must stop drawing animation", difference(paused, still) < .2)
        compose.mainClock.autoAdvance = true
    }

    @Test fun opticsFollowTheSourceAndControlsRemainUsableAcrossThemes() {
        var dark by mutableStateOf(false)
        var shifted by mutableStateOf(false)
        var clicks = 0
        compose.setContent {
            AmiTheme(if (dark) "dark" else "light") {
                GlassBackdropHost(Modifier.fillMaxSize(), background = {
                    Canvas(Modifier.fillMaxSize()) {
                        drawRect(Color(if (shifted) 0xFF243F72 else 0xFFA8CCDB))
                        repeat(12) { i ->
                            drawCircle(
                                if (i % 2 == 0) Color(0xFFDE917E) else Color(0xFF5B83B9),
                                size.width * .24f,
                                Offset(size.width * (if (shifted) .85f else .15f), size.height * i / 10),
                            )
                        }
                    }
                }) {
                    Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                        GlassSurface(Modifier.size(260.dp, 120.dp).testTag("optical-panel"), role = ExperienceSurfaceRole.Group) {
                            Text("AMI · 液态玻璃", Modifier.align(Alignment.Center))
                        }
                        Spacer(Modifier.height(24.dp))
                        ActionIcon(Icons.Rounded.PlayArrow, "玻璃播放", { clicks++ })
                    }
                }
            }
        }
        compose.waitForIdle()
        val light = capture("glass-optics-light")
        compose.onNodeWithContentDescription("玻璃播放").performClick()
        compose.runOnIdle {
            assertEquals(1, clicks)
            shifted = true
            dark = true
        }
        compose.waitForIdle()
        val changed = capture("glass-optics-dark")
        assertTrue("Glass must update when the underlying layer changes", difference(light, changed) > 10)
        compose.onNodeWithContentDescription("玻璃播放").performClick()
        compose.runOnIdle { assertEquals(2, clicks) }
    }

    @Test fun menuSoftensTheBackdropAtItsScreenPositionInBothThemes() {
        val colorBoundary = 200.dp
        val markers = mapOf("light" to Color.Green, "dark" to Color.Magenta)
        var theme by mutableStateOf("light")
        var backdropOrigin = Offset.Unspecified
        var menuOrigin = Offset.Unspecified
        lateinit var markerLayout: LayoutCoordinates
        compose.setContent {
            AmiTheme(theme) {
                val page = rememberGlassLayer()
                val samplePage = theme == "dark"
                val stripes: @Composable () -> Unit = {
                    Canvas(Modifier.fillMaxSize().onGloballyPositioned { backdropOrigin = it.localToScreen(Offset.Zero) }) {
                        val split = colorBoundary.toPx()
                        drawRect(Color(0xFFE1463E))
                        drawRect(Color(0xFF3056D2), topLeft = Offset(0f, split), size = Size(size.width, size.height - split))
                    }
                }
                GlassBackdropHost(page.capture(Modifier.fillMaxSize()), background = { if (samplePage) GlassCanvas() else stripes() }) {
                    if (samplePage) stripes()
                    CompositionLocalProvider(LocalWindowGlassBackdrop provides page.takeIf { samplePage }, LocalMotionEnabled provides false) {
                        Box(Modifier.offset(54.dp, 96.dp)) {
                            GlassDropdownMenu(
                                true,
                                {},
                                Modifier.width(160.dp).onGloballyPositioned { menuOrigin = it.localToScreen(Offset.Zero) },
                                trigger = { Spacer(Modifier.size(48.dp)) },
                            ) {
                                Box {
                                    DropdownMenuItem({ Text("默认") }, {})
                                    // Draw above the row's focus indication so the marker keeps its own color.
                                    Spacer(
                                        Modifier
                                            .align(Alignment.CenterEnd)
                                            .offset(x = (-16).dp)
                                            .size(8.dp)
                                            .background(markers.getValue(theme))
                                            .onGloballyPositioned { markerLayout = it },
                                    )
                                }
                                DropdownMenuItem({ Text("随机") }, {})
                            }
                        }
                    }
                }
            }
        }
        val density = context.resources.displayMetrics.density
        for ((mode, color) in markers) {
            compose.runOnIdle { theme = mode }
            compose.onNodeWithText("默认").assertIsDisplayed()
            compose.onNodeWithText("随机").assertIsDisplayed()
            val (source, menu, marker) =
                compose.runOnIdle {
                    val markerCenter = markerLayout.localToScreen(Offset(markerLayout.size.width / 2f, markerLayout.size.height / 2f))
                    Triple(backdropOrigin, menuOrigin, markerCenter)
                }
            val bitmap = captureMenu(mode, marker, color)
            val x = (menu.x + 125 * density).roundToInt()
            val split = source.y + colorBoundary.value * density

            fun redMinusBlue(distanceDp: Int): Int {
                val pixel = bitmap.getPixel(x, (split + distanceDp * density).roundToInt())
                return android.graphics.Color.red(pixel) - android.graphics.Color.blue(pixel)
            }
            val tintChange = redMinusBlue(-24) - redMinusBlue(24)
            val edgeChange = abs(redMinusBlue(-2) - redMinusBlue(2))
            assertTrue("$mode: Glass must pick up both underlying colors ($tintChange)", tintChange > 50)
            assertTrue("$mode: The color boundary must look blurred ($edgeChange / $tintChange)", edgeChange * 3 < tintChange)
        }
    }
}
