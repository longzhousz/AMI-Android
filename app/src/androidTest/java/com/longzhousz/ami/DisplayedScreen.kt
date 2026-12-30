package com.longzhousz.ami

import android.graphics.Bitmap
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.onRoot
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Whole-screen QA evidence only. Keep node captures for assertions about the app's own pixels. */
internal fun ComposeTestRule.saveDisplayedScreen(
    name: String,
    overlay: Boolean = false,
) {
    waitForIdle()
    // Menus and dialogs have separate roots. Their evidence uses the system composition directly.
    if (!overlay) {
        // Compose can go idle before a glass layer reaches the display. Wait for its frame
        // and the following display tick without a second PixelCopy redraw on API 33.
        val view = (onRoot().fetchSemanticsNode().root as ViewRootForTest).view
        val presented = CountDownLatch(1)
        runOnIdle {
            view.viewTreeObserver.registerFrameCommitCallback {
                view.postOnAnimation { presented.countDown() }
            }
            view.invalidate()
        }
        check(presented.await(10, TimeUnit.SECONDS)) { "No frame committed for $name" }
    }
    val instrumentation = InstrumentationRegistry.getInstrumentation()
    val bitmap = checkNotNull(instrumentation.uiAutomation.takeScreenshot()) { "No screen captured for $name" }
    try {
        val file = File(instrumentation.targetContext.filesDir, "qa/$name.png")
        file.parentFile!!.mkdirs()
        file.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) { "Could not save $name" } }
    } finally {
        bitmap.recycle()
    }
}
