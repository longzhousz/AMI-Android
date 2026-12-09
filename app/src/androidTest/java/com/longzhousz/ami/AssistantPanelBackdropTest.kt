package com.longzhousz.ami

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.longzhousz.ami.ui.AmiTheme
import com.longzhousz.ami.ui.AssistantPanelDialog
import com.longzhousz.ami.ui.GlassBackdropHost
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AssistantPanelBackdropTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun dragUpExpandsTheSamePanelAndCollapseReturnsToThePeekHeight() {
        var closed = 0
        compose.setContent {
            AmiTheme("light") {
                AssistantPanelDialog(true, { closed++ }, null, actions = {}, overlays = {}) {}
            }
        }
        val panel = compose.onNodeWithTag("experience-panel")
        val handle = compose.onNodeWithTag("experience-panel-handle")
        val peek = panel.fetchSemanticsNode().boundsInRoot
        handle.performTouchInput { swipe(center, center - Offset(0f, peek.height * .7f), durationMillis = 350) }
        val expanded = panel.fetchSemanticsNode().boundsInRoot
        assertTrue(expanded.height > peek.height && expanded.top < peek.top)
        handle.performSemanticsAction(SemanticsActions.Collapse)
        assertEquals(peek.height, panel.fetchSemanticsNode().boundsInRoot.height, 1f)
        compose.runOnIdle { assertEquals(0, closed) }
    }

    @Test
    fun outsideTapClosesOnceWhileAnOutsideSwipeLeavesThePanelOpen() {
        var closed = 0
        compose.setContent {
            AmiTheme("light") {
                AssistantPanelDialog(true, { closed++ }, null, actions = { modifier -> Spacer(modifier.size(48.dp)) }, overlays = {}) {}
            }
        }
        val dialog = compose.onNode(isDialog())
        dialog.performTouchInput {
            val outside = Offset(4.dp.toPx(), centerY)
            swipe(outside, outside + Offset(64.dp.toPx(), 0f), durationMillis = 300)
        }
        compose.runOnIdle { assertEquals(0, closed) }
        dialog.performTouchInput { click(Offset(4.dp.toPx(), centerY)) }
        compose.runOnIdle { assertEquals(1, closed) }
    }

    @Test
    fun dialogSamplesTheScreenUnderTheHeldPanelAndReturnsToItsOriginalColor() {
        val evidence = MaterialEvidence.open("assistant-drag", "phase,probeX,probeY,probeScreenX,probeScreenY,splitScreenY,argb,redMinusBlue")
        var splitOnScreen by mutableFloatStateOf(0f)
        var canvasTop by mutableFloatStateOf(0f)
        var probeCenter = Offset.Zero
        var closed = 0
        compose.setContent {
            AmiTheme("light") {
                GlassBackdropHost(Modifier.fillMaxSize(), background = {
                    Canvas(Modifier.fillMaxSize().onGloballyPositioned { canvasTop = it.positionOnScreen().y }) {
                        val split = (splitOnScreen - canvasTop).coerceIn(0f, size.height)
                        drawRect(Color.Red)
                        drawRect(Color.Blue, Offset(0f, split), Size(size.width, size.height - split))
                    }
                }) {
                    AssistantPanelDialog(
                        dragEnabled = true,
                        onDismiss = { closed++ },
                        onBack = null,
                        actions = { modifier -> Spacer(modifier.size(48.dp)) },
                        overlays = {},
                    ) {
                        Spacer(Modifier.height(48.dp))
                        Spacer(Modifier.height(16.dp))
                        Spacer(
                            Modifier
                                .size(36.dp)
                                .align(androidx.compose.ui.Alignment.CenterHorizontally)
                                .testTag("glass-probe")
                                .onGloballyPositioned { probeCenter = it.positionOnScreen() + Offset(it.size.width / 2f, it.size.height / 2f) },
                        )
                    }
                }
            }
        }
        val panelHeight =
            compose
                .onNodeWithTag("experience-panel")
                .fetchSemanticsNode()
                .boundsInRoot.height
        val distance = panelHeight * .27f
        compose.runOnIdle { splitOnScreen = probeCenter.y + distance / 2f }
        val handle = compose.onNodeWithTag("experience-panel-handle")
        val probe = compose.onNodeWithTag("glass-probe")

        fun redMinusBlue(phase: String): Int {
            val image = probe.captureToImage().asAndroidBitmap()
            val x = image.width / 2
            val y = image.height / 2
            val pixel = image.getPixel(x, y)
            val delta = android.graphics.Color.red(pixel) - android.graphics.Color.blue(pixel)
            evidence?.let {
                val center = compose.runOnIdle { probeCenter }
                it.image("$phase-probe", image)
                it.image("$phase-dialog", compose.onNode(isDialog()).captureToImage().asAndroidBitmap())
                it.row(phase, x, y, center.x, center.y, splitOnScreen, evidenceArgb(pixel), delta)
            }
            return delta
        }

        assertTrue("The expanded panel should sample the red band", redMinusBlue("expanded") > 10)
        handle.performTouchInput {
            down(center)
            repeat(4) { moveBy(Offset(0f, distance / 4), delayMillis = 50) }
        }
        assertTrue("The held panel should sample the blue band under its new screen position", redMinusBlue("held") < -10)
        handle.performTouchInput { cancel() }
        assertTrue("Cancelling returns to the red band", redMinusBlue("restored") > 10)
        compose.runOnIdle { assertEquals(0, closed) }
    }
}
