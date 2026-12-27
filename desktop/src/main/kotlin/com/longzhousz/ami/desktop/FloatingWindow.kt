package com.longzhousz.ami.desktop

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.WindowState
import androidx.compose.ui.window.rememberWindowState
import com.sun.jna.Native
import com.sun.jna.Platform
import com.sun.jna.platform.win32.User32
import com.sun.jna.platform.win32.WinDef.HWND
import com.sun.jna.platform.win32.WinUser
import java.awt.GraphicsDevice
import java.awt.GraphicsEnvironment
import java.awt.MouseInfo
import java.awt.Rectangle
import java.awt.Toolkit
import java.awt.Window
import kotlin.math.abs

internal fun supportsTransparency() =
    !GraphicsEnvironment.isHeadless() &&
        GraphicsEnvironment
            .getLocalGraphicsEnvironment()
            .defaultScreenDevice
            .isWindowTranslucencySupported(GraphicsDevice.WindowTranslucency.PERPIXEL_TRANSLUCENT)

internal fun canLockLyrics() = Platform.isWindows() && supportsTransparency()

private fun displays(): List<Rectangle> {
    val screens = GraphicsEnvironment.getLocalGraphicsEnvironment()
    return (listOf(screens.defaultScreenDevice) + screens.screenDevices).distinct().map { device ->
        val config = device.defaultConfiguration
        val bounds = config.bounds
        val insets = Toolkit.getDefaultToolkit().getScreenInsets(config)
        Rectangle(
            bounds.x + insets.left,
            bounds.y + insets.top,
            (bounds.width - insets.left - insets.right).coerceAtLeast(1),
            (bounds.height - insets.top - insets.bottom).coerceAtLeast(1),
        )
    }
}

// AWT coordinates already account for display scaling and may be negative. Restore
// on the monitor containing the most of the window, or the primary after unplugging.
internal fun floatingBounds(
    screens: List<Rectangle>,
    saved: WindowAnchor?,
    width: Int,
    height: Int,
    centered: Boolean,
): Rectangle {
    val candidate = saved?.let { Rectangle(it.x, it.y, width, height) }
    val screen =
        screens.maxBy { area ->
            val overlap = candidate?.intersection(area)
            if (overlap == null || overlap.isEmpty) 0 else overlap.width * overlap.height
        }
    val w = minOf(width, screen.width)
    val h = minOf(height, screen.height)
    val right = screen.x + screen.width - w
    val bottom = screen.y + screen.height - h
    val visible = candidate?.intersects(screen) == true

    fun snap(
        value: Int,
        low: Int,
        high: Int,
    ): Int {
        val margin = minOf(12, (high - low) / 2)
        return when {
            value < low + 22 -> low + margin
            value > high - 22 -> high - margin
            else -> value
        }
    }
    val x =
        when {
            visible -> candidate.x
            centered -> (right + screen.x) / 2
            else -> right
        }
    return Rectangle(
        snap(x, screen.x, right),
        snap(
            when {
                visible -> candidate.y
                centered -> bottom
                else -> screen.y
            },
            screen.y,
            bottom,
        ),
        w,
        h,
    )
}

@Composable
internal fun floatingState(
    anchor: WindowAnchor?,
    captions: Boolean,
): WindowState {
    val bounds =
        remember {
            if (captions) {
                floatingBounds(displays(), anchor, 850, 151, true)
            } else {
                floatingBounds(displays(), anchor, 508, 124, false)
            }
        }
    return rememberWindowState(
        width = bounds.width.dp,
        height = bounds.height.dp,
        position = WindowPosition(bounds.x.dp, bounds.y.dp),
    )
}

internal fun Modifier.moveWindow(
    window: Window,
    save: (WindowAnchor) -> Unit,
) = pointerInput(window) {
    awaitEachGesture {
        // Child buttons and sliders claim their own presses before the parent sees them.
        val down = awaitFirstDown()
        val start = MouseInfo.getPointerInfo()?.location ?: return@awaitEachGesture
        val original = window.location
        var moved = false
        while (true) {
            val pointer = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
            if (!pointer.pressed || pointer.isConsumed) break
            val mouse = MouseInfo.getPointerInfo()?.location ?: break
            val dx = mouse.x - start.x
            val dy = mouse.y - start.y
            if (!moved && abs(dx) + abs(dy) < 4) continue
            moved = true
            pointer.consume()
            window.setLocation(original.x + dx, original.y + dy)
        }
        if (moved) {
            val target = floatingBounds(displays(), WindowAnchor(window.x, window.y), window.width, window.height, false)
            window.setLocation(target.x, target.y)
            save(WindowAnchor(target.x, target.y))
        }
    }
}

private const val TRANSPARENT = 0x20
private const val LAYERED = 0x80000
private const val NO_ACTIVATE = 0x08000000
internal const val PASS_THROUGH = TRANSPARENT or LAYERED or NO_ACTIVATE

// Never replace another window's styles. Remove only bits that this lock introduced.
internal fun lockWindow(window: Window): AutoCloseable? {
    if (!canLockLyrics() || !window.isDisplayable) return null
    val handle = HWND(Native.getWindowPointer(window))
    val api = User32.INSTANCE
    val before = api.GetWindowLong(handle, WinUser.GWL_EXSTYLE)
    val added = PASS_THROUGH and before.inv()
    api.SetWindowLong(handle, WinUser.GWL_EXSTYLE, before or PASS_THROUGH)
    val restore =
        AutoCloseable {
            if (window.isDisplayable && api.IsWindow(handle) && handle.pointer == Native.getWindowPointer(window)) {
                val current = api.GetWindowLong(handle, WinUser.GWL_EXSTYLE)
                api.SetWindowLong(handle, WinUser.GWL_EXSTYLE, current and added.inv())
            }
        }
    if ((api.GetWindowLong(handle, WinUser.GWL_EXSTYLE) and PASS_THROUGH) == PASS_THROUGH) return restore
    restore.close()
    return null
}
