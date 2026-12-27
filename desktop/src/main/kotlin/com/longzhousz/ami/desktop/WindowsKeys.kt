package com.longzhousz.ami.desktop

import com.longzhousz.ami.playback.PlaybackPort
import com.sun.jna.CallbackReference
import com.sun.jna.Native
import com.sun.jna.Platform
import com.sun.jna.Pointer
import com.sun.jna.platform.win32.User32
import com.sun.jna.platform.win32.WinDef.HWND
import com.sun.jna.platform.win32.WinDef.LRESULT
import com.sun.jna.platform.win32.WinUser
import java.awt.EventQueue
import java.awt.Window
import java.awt.event.WindowAdapter
import java.awt.event.WindowEvent
import java.util.concurrent.ConcurrentHashMap

private const val WM_APPCOMMAND = 0x0319
private const val WM_NCDESTROY = 0x0082
private const val MEDIA_NEXTTRACK = 11
private const val MEDIA_PREVIOUSTRACK = 12
private const val MEDIA_STOP = 13
private const val MEDIA_PLAY_PAUSE = 14
private const val MEDIA_PLAY = 46
private const val MEDIA_PAUSE = 47

/** Only respond to WM_APPCOMMAND messages addressed to the foreground AMI window. */
internal class WindowsKeys(
    private val window: Window,
    private val playback: PlaybackPort,
    private val systemActive: () -> Boolean,
) : WindowAdapter(),
    AutoCloseable {
    private var target: HWND? = null

    @Volatile
    private var previous: Pointer? = null

    @Volatile
    private var closed = false

    private val handler =
        WinUser.WindowProc { hwnd, message, wParam, lParam ->
            if (message == WM_APPCOMMAND && !closed && !systemActive() && playback.state.value.id != null &&
                hwnd == User32.INSTANCE.GetForegroundWindow() && dispatch((lParam.toInt() ushr 16) and 0xfff)
            ) {
                LRESULT(1)
            } else {
                val result = User32.INSTANCE.CallWindowProc(previous, hwnd, message, wParam, lParam)
                if (message == WM_NCDESTROY) active.remove(hwnd, this)
                result
            }
        }

    init {
        if (Platform.isWindows() && Platform.is64Bit()) {
            window.addWindowListener(this)
            if (window.isDisplayable) attach()
        }
    }

    private fun dispatch(command: Int): Boolean {
        val action =
            when (command) {
                MEDIA_NEXTTRACK -> playback::next
                MEDIA_PREVIOUSTRACK -> playback::previous
                MEDIA_PLAY_PAUSE -> playback::toggle
                MEDIA_PLAY -> playback::resume
                MEDIA_STOP, MEDIA_PAUSE -> playback::pause
                else -> return false
            }
        EventQueue.invokeLater {
            if (!closed && window.isFocused) action()
        }
        return true
    }

    override fun windowOpened(event: WindowEvent) = attach()

    private fun attach() {
        if (closed || target != null) return
        val hwnd = HWND(Native.getWindowPointer(window))
        val api = User32.INSTANCE
        val procedure = api.GetWindowLongPtr(hwnd, WinUser.GWL_WNDPROC)
        if (procedure.toLong() == 0L) return
        previous = procedure.toPointer()
        if (active.putIfAbsent(hwnd, this) != null) return
        val old = api.SetWindowLongPtr(hwnd, WinUser.GWL_WNDPROC, CallbackReference.getFunctionPointer(handler))
        if (old == null) {
            active.remove(hwnd, this)
        } else {
            previous = old
            target = hwnd
        }
    }

    override fun close() {
        closed = true
        window.removeWindowListener(this)
        val hwnd = target ?: return
        target = null
        val api = User32.INSTANCE
        if (active[hwnd] === this && api.GetWindowLongPtr(hwnd, WinUser.GWL_WNDPROC).toPointer() == CallbackReference.getFunctionPointer(handler)) {
            if (api.SetWindowLongPtr(hwnd, WinUser.GWL_WNDPROC, previous) != null) active.remove(hwnd, this)
        }
    }

    private companion object {
        // Windows holds a native pointer, not a JVM reference. Keep it alive until detached
        // or WM_NCDESTROY, including when another window procedure was installed above ours.
        val active = ConcurrentHashMap<HWND, WindowsKeys>()
    }
}
