package com.longzhousz.ami.desktop

import com.sun.jna.Native
import com.sun.jna.WString
import com.sun.jna.platform.win32.BaseTSD.ULONG_PTR
import com.sun.jna.platform.win32.User32
import com.sun.jna.platform.win32.WinDef.HMENU
import com.sun.jna.platform.win32.WinDef.HWND
import com.sun.jna.platform.win32.WinDef.POINT
import com.sun.jna.platform.win32.WinUser
import com.sun.jna.win32.StdCallLibrary

private const val MF_SEPARATOR = 0x0800
private const val TPM_RIGHTBUTTON = 0x0002
private const val TPM_NONOTIFY = 0x0080
private const val TPM_RETURNCMD = 0x0100

// AWT owner-draws PopupMenu text with a single GDI font. Native string items let
// Windows choose the menu font and perform its own fallback for Chinese glyphs.
@Suppress("ktlint:standard:function-naming")
private interface MenuApi : StdCallLibrary {
    fun CreatePopupMenu(): HMENU?

    fun DestroyMenu(menu: HMENU): Boolean

    fun AppendMenuW(
        menu: HMENU,
        flags: Int,
        command: ULONG_PTR,
        text: WString?,
    ): Boolean

    fun GetMenuStringW(
        menu: HMENU,
        command: Int,
        text: CharArray,
        size: Int,
        flags: Int,
    ): Int

    fun TrackPopupMenuEx(
        menu: HMENU,
        flags: Int,
        x: Int,
        y: Int,
        owner: HWND,
        params: com.sun.jna.Pointer?,
    ): Int
}

private val menus by lazy { Native.load("user32", MenuApi::class.java) }

private fun <T> withTrayMenu(
    actions: List<TrayAction?>,
    use: (HMENU) -> T,
): T? {
    val menu = menus.CreatePopupMenu() ?: return null
    try {
        for ((index, action) in actions.withIndex()) {
            // Command zero is reserved for dismissal. Keep separator positions in the index.
            val id = ULONG_PTR(index + 1L)
            val flags = if (action == null) MF_SEPARATOR else 0
            if (!menus.AppendMenuW(menu, flags, id, action?.label?.let(::WString))) return null
        }
        return use(menu)
    } finally {
        menus.DestroyMenu(menu)
    }
}

// TrackPopupMenuEx runs a modal Win32 loop. Keep its short-lived owner and menu
// on the same worker thread, independent of the visibility of either AMI window.
internal fun windowsTrayMenu(actions: List<TrayAction?>): TrayAction? =
    withTrayMenu(actions) { menu ->
        val user = User32.INSTANCE
        val point = POINT()
        if (!user.GetCursorPos(point)) return@withTrayMenu null
        val owner =
            user.CreateWindowEx(0, "STATIC", "AMI", WinUser.WS_POPUP, 0, 0, 0, 0, null, null, null, null)
                ?: return@withTrayMenu null
        try {
            user.SetForegroundWindow(owner)
            val flags = TPM_RIGHTBUTTON or TPM_NONOTIFY or TPM_RETURNCMD
            val command = menus.TrackPopupMenuEx(menu, flags, point.x, point.y, owner, null)
            actions.getOrNull(command - 1)
        } finally {
            user.DestroyWindow(owner)
        }
    }

// Packaged Windows self-test: read back the real native items by command ID without
// showing an interactive menu on the build runner.
internal fun checkTrayLabels(actions: List<TrayAction?>) {
    check(
        withTrayMenu(actions) { menu ->
            actions.withIndex().all { (index, action) ->
                if (action == null) return@all true
                val buffer = CharArray(action.label.length + 1)
                val count = menus.GetMenuStringW(menu, index + 1, buffer, buffer.size, 0)
                count > 0 && buffer.concatToString(0, count) == action.label
            }
        } == true,
    )
}
