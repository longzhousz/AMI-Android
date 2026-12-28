package com.longzhousz.ami.desktop

import com.sun.jna.Native
import com.sun.jna.Platform
import com.sun.jna.platform.win32.User32
import com.sun.jna.platform.win32.WinDef.HWND
import com.sun.jna.platform.win32.WinUser
import kotlinx.coroutines.*
import java.awt.Frame
import java.io.File

private suspend fun awaitWindow(title: String): Frame {
    while (true) {
        val frame = Frame.getFrames().firstOrNull { it.title == title && it.isShowing }
        if (frame != null) return frame
        delay(25)
    }
}

// Only runs for the isolated --self-test invoked on both the portable and installed
// Windows application. Report fixed stage names, never exception text or paths.
internal suspend fun windowSelfTest(model: DesktopModel) =
    withTimeout(25_000) {
        val report = System.getenv("AMI_SELF_TEST_REPORT")?.let(::File)

        suspend fun stage(name: String) = withContext(Dispatchers.IO) { report?.writeText(name) }

        val main = awaitWindow(mainWindowTitle)
        while (model.busy) delay(25)
        if (Platform.isWindows()) {
            stage("Unicode tray menu")
            checkTrayLabels(model.trayActions({}, {}))
            stage("System media loading")
            val hwnd = Native.getWindowPointer(main)
            try {
                testMediaSession(hwnd)
            } catch (failure: MediaFailure) {
                stage("System media HRESULT " + failure.code.toUInt().toString(16))
                throw failure
            }
        }
        stage("Desktop lyrics")
        model.showDesktopLyrics(true)
        val captions = awaitWindow(desktopText("floating.title"))
        check(captions.isAlwaysOnTop)
        if (canLockLyrics()) {
            stage("Lyrics pointer lock")
            val hwnd = HWND(Native.getWindowPointer(captions))

            fun styles() = User32.INSTANCE.GetWindowLong(hwnd, WinUser.GWL_EXSTYLE) and PASS_THROUGH
            val original = styles()
            model.lockLyrics(true)
            while (styles() != PASS_THROUGH) delay(25)
            stage("Unicode tray menu with locked lyrics")
            checkTrayLabels(model.trayActions({}, {}))
            stage("Lyrics pointer unlock")
            model.lockLyrics(false)
            while (styles() != original) delay(25)
        }
        stage("Mini player")
        model.showMini(true)
        val mini = awaitWindow(desktopText("floating.miniTitle"))
        while (main.isShowing) delay(25)
        check(captions.isShowing && mini.isAlwaysOnTop)
        stage("Main window restore")
        model.showMini(false)
        model.showDesktopLyrics(false)
        while (!main.isShowing || mini.isShowing || captions.isShowing) delay(25)
    }
