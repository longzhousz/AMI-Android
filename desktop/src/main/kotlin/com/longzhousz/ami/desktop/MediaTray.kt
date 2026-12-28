package com.longzhousz.ami.desktop

import androidx.compose.runtime.*
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.window.ApplicationScope
import androidx.compose.ui.window.MenuScope
import androidx.compose.ui.window.Tray
import androidx.compose.ui.window.setContent
import com.sun.jna.Platform
import java.awt.Font
import java.awt.GraphicsEnvironment
import java.awt.MenuItem
import java.awt.PopupMenu
import java.awt.SystemTray
import java.awt.Toolkit
import java.awt.TrayIcon

// Windows paints AWT menus with a single physical typeface. A missing family silently
// maps to Java's logical Dialog font, whose fallback glyphs need not be available to GDI.
private val logicalFonts = setOf(Font.DIALOG, Font.DIALOG_INPUT, Font.SANS_SERIF, Font.SERIF, Font.MONOSPACED)

private fun trayFamilies() =
    sequence {
        yieldAll(listOf("Microsoft YaHei UI", "Microsoft YaHei", "DengXian", "SimSun", "Noto Sans CJK SC"))
        yieldAll(GraphicsEnvironment.getLocalGraphicsEnvironment().availableFontFamilyNames.iterator())
    }

internal fun trayFont(
    size: Int,
    candidates: Sequence<Font> = trayFamilies().map { Font(it, Font.PLAIN, size) },
): Font {
    val actions = listOf("main", "mini", "playback", "open", "close", "lock", "unlock", "reset", "quit")
    val labels = actions.joinToString("") { desktopText("floating.$it") } + desktopText("player.upcoming")
    return candidates.firstOrNull { it.family !in logicalFonts && it.canDisplayUpTo(labels) == -1 }
        ?: Font(Font.DIALOG, Font.PLAIN, size)
}

internal class TrayPopup(
    menuFont: Font,
) : PopupMenu() {
    init {
        font = menuFont
    }

    // Menu.insert also calls add, including when Compose inserts the lyrics lock action.
    override fun add(item: MenuItem): MenuItem {
        item.font = font
        return super.add(item)
    }
}

@Composable
internal fun ApplicationScope.AmiTray(
    icon: Painter,
    onAction: () -> Unit,
    menu: @Composable MenuScope.() -> Unit,
) {
    if (!Platform.isWindows()) {
        Tray(icon, tooltip = "AMI", onAction = onAction, menu = menu)
        return
    }
    val parent = rememberCompositionContext()
    val action by rememberUpdatedState(onAction)
    val content by rememberUpdatedState(menu)
    DisposableEffect(icon, parent) {
        val tray = SystemTray.getSystemTray()
        val size = tray.trayIconSize
        val image = icon.toAwtImage(Density(1f), LayoutDirection.Ltr, Size(size.width.toFloat(), size.height.toFloat()))
        val systemFont = Toolkit.getDefaultToolkit().getDesktopProperty("win.menu.font") as? Font
        val popup = TrayPopup(trayFont(systemFont?.size ?: 13))
        val entry = TrayIcon(image, "AMI", popup)
        entry.isImageAutoSize = true
        entry.addActionListener { action() }
        val composition = popup.setContent(parent) { content() }
        tray.add(entry)
        onDispose {
            tray.remove(entry)
            composition.dispose()
        }
    }
}
