package com.longzhousz.ami.desktop

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import com.sun.jna.Native
import com.sun.jna.Platform
import com.sun.jna.platform.win32.User32
import com.sun.jna.platform.win32.WinDef.DWORD
import com.sun.jna.platform.win32.WinDef.HWND
import com.sun.jna.platform.win32.WinUser
import com.sun.jna.ptr.IntByReference
import com.sun.jna.win32.StdCallLibrary
import java.awt.Window
import java.awt.event.HierarchyEvent
import java.awt.event.HierarchyListener
import java.beans.PropertyChangeListener

private const val HIGH_CONTRAST = "win.highContrast.on"
private const val DARK_MODE = 20
private const val DARK_MODE_LEGACY = 19
private const val CAPTION_COLOR = 35
private const val TEXT_COLOR = 36
private const val DEFAULT_COLOR = -1

@Suppress("ktlint:standard:function-naming") // JNA resolves the exported Win32 function by name.
private interface DwmApi : StdCallLibrary {
    fun DwmSetWindowAttribute(
        window: HWND,
        attribute: Int,
        data: IntByReference,
        size: Int,
    ): Int
}

private val dwm by lazy {
    try {
        Native.load("dwmapi", DwmApi::class.java)
    } catch (_: UnsatisfiedLinkError) {
        null
    }
}

// DWM accepts COLORREF (0x00BBGGRR), not Compose's ARGB.
internal fun Color.colorRef(): Int = Integer.reverseBytes(toArgb()) ushr 8

internal fun applyCaption(
    tones: DesktopTones?,
    set: (attribute: Int, value: Int) -> Int,
): Boolean {
    val dark = if (tones?.dark == true) 1 else 0
    val modeApplied = set(DARK_MODE, dark) >= 0 || set(DARK_MODE_LEGACY, dark) >= 0
    // Explicit caption colors are available on Windows 11. Keep the system's
    // text color if the background was rejected, e.g. on Windows 10.
    if (set(CAPTION_COLOR, tones?.paper?.colorRef() ?: DEFAULT_COLOR) < 0) return modeApplied
    if (set(TEXT_COLOR, tones?.text?.colorRef() ?: DEFAULT_COLOR) >= 0) return true
    return set(CAPTION_COLOR, DEFAULT_COLOR) >= 0 || modeApplied
}

@Composable
internal fun WindowsTitleBar(window: Window) {
    if (!Platform.isWindows()) return
    val tones = LocalTones.current
    DisposableEffect(window, tones) {
        val toolkit = window.toolkit

        fun refresh() {
            val api = dwm ?: return
            if (!window.isDisplayable) return
            val handle = HWND(Native.getWindowPointer(window))
            val contrast = toolkit.getDesktopProperty(HIGH_CONTRAST) == true
            val applied =
                applyCaption(if (contrast) null else tones) { attribute, value ->
                    api.DwmSetWindowAttribute(handle, attribute, IntByReference(value), Int.SIZE_BYTES)
                }
            if (!applied) return
            val flags = WinUser.RDW_FRAME or WinUser.RDW_INVALIDATE or WinUser.RDW_NOCHILDREN
            User32.INSTANCE.RedrawWindow(handle, null, null, DWORD(flags.toLong()))
        }

        val showing =
            HierarchyListener { event ->
                if (event.changeFlags and HierarchyEvent.SHOWING_CHANGED.toLong() != 0L && window.isShowing) refresh()
            }
        val contrast = PropertyChangeListener { refresh() }
        window.addHierarchyListener(showing)
        toolkit.addPropertyChangeListener(HIGH_CONTRAST, contrast)
        refresh()
        onDispose {
            window.removeHierarchyListener(showing)
            toolkit.removePropertyChangeListener(HIGH_CONTRAST, contrast)
        }
    }
}
