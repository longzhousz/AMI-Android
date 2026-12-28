package com.longzhousz.ami.desktop

import androidx.compose.runtime.*
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.window.ApplicationScope
import androidx.compose.ui.window.Tray
import com.sun.jna.Platform
import kotlinx.coroutines.*
import java.awt.SystemTray
import java.awt.TrayIcon
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent

internal class TrayAction(
    val label: String,
    val run: () -> Unit,
)

// A null row is a separator. Both platforms take a snapshot of the same commands.
internal fun DesktopModel.trayActions(
    open: () -> Unit,
    finish: () -> Unit,
): List<TrayAction?> =
    buildList {
        add(TrayAction(desktopText("floating.main"), open))
        add(TrayAction(desktopText("floating.mini")) { showMini(true) })
        add(TrayAction(desktopText("floating.playback"), player::toggle))
        add(TrayAction(desktopText("player.upcoming"), player::next))
        add(null)
        val visible = desktopLyrics
        add(TrayAction(desktopText(if (visible) "floating.close" else "floating.open")) { showDesktopLyrics(!visible) })
        if (visible && canLockLyrics()) {
            val locked = lyricsLocked
            add(TrayAction(desktopText(if (locked) "floating.unlock" else "floating.lock")) { lockLyrics(!locked) })
        }
        add(TrayAction(desktopText("floating.reset"), ::resetWindows))
        add(null)
        add(TrayAction(desktopText("floating.quit"), finish))
    }

@Composable
internal fun ApplicationScope.MediaTray(
    model: DesktopModel,
    icon: Painter,
    open: () -> Unit,
    finish: () -> Unit,
) {
    if (!Platform.isWindows()) {
        Tray(icon, tooltip = "AMI", onAction = open) {
            for (item in model.trayActions(open, finish)) {
                if (item == null) Separator() else Item(item.label, onClick = item.run)
            }
        }
        return
    }
    val scope = rememberCoroutineScope()
    val restore by rememberUpdatedState(open)
    val quit by rememberUpdatedState(finish)
    DisposableEffect(model, icon) {
        val tray = SystemTray.getSystemTray()
        val size = tray.trayIconSize
        val image = icon.toAwtImage(Density(1f), LayoutDirection.Ltr, Size(size.width.toFloat(), size.height.toFloat()))
        val entry = TrayIcon(image, "AMI")
        entry.isImageAutoSize = true
        entry.addActionListener { restore() }
        val listener =
            object : MouseAdapter() {
                var popup: Job? = null

                override fun mouseReleased(event: MouseEvent) {
                    if (event.button != MouseEvent.BUTTON3 || popup?.isActive == true) return
                    popup =
                        scope.launch {
                            val actions = model.trayActions(restore, quit)
                            val selected = withContext(Dispatchers.IO) { windowsTrayMenu(actions) }
                            selected?.run?.invoke()
                        }
                }
            }
        entry.addMouseListener(listener)
        tray.add(entry)
        onDispose {
            listener.popup?.cancel()
            tray.remove(entry)
        }
    }
}
