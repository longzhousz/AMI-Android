package com.longzhousz.ami.desktop

import androidx.compose.runtime.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.input.key.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.*
import com.sun.jna.Platform
import kotlinx.coroutines.*
import java.awt.Dimension
import java.awt.FileDialog
import java.awt.Frame
import java.awt.datatransfer.DataFlavor
import java.awt.dnd.*
import java.io.File
import java.nio.file.Files
import javax.swing.JFileChooser
import javax.swing.SwingUtilities
import kotlin.system.exitProcess

internal fun iconBitmap(): ImageBitmap =
    org.jetbrains.skia.Image
        .makeFromEncoded(checkNotNull(DesktopModel::class.java.getResourceAsStream("/ami.png")).use { it.readBytes() })
        .toComposeImageBitmap()

private fun applicationData(): File =
    System.getenv("LOCALAPPDATA")?.let { File(it, "longzhousz/AMI") }
        ?: File(System.getProperty("user.home"), ".local/share/AMI")

fun main(args: Array<String>) {
    val checkRuntime = args.contentEquals(arrayOf("--self-test"))
    val home = if (checkRuntime) Files.createTempDirectory("ami-test").toFile() else applicationData()
    if (checkRuntime) {
        System.setProperty("skiko.renderApi", "SOFTWARE")
        if (Platform.isWindows()) WindowsAudio.selfTest()
        Library(home).use { check(it.snapshot().songs.isEmpty()) }
    }
    var rendered = false
    try {
        application(exitProcessOnExit = false) {
            AmiWindow(home, checkRuntime) { rendered = true }
        }
        if (checkRuntime) check(rendered)
    } finally {
        if (checkRuntime) home.deleteRecursively()
    }
    exitProcess(0)
}

@Composable
private fun ApplicationScope.AmiWindow(
    home: File,
    checkRuntime: Boolean,
    rendered: () -> Unit,
) {
    val model = remember { DesktopModel(home) }
    val icon = remember { BitmapPainter(iconBitmap()) }
    val scope = rememberCoroutineScope()
    var closing by remember { mutableStateOf(false) }
    val finish = {
        if (!closing) {
            closing = true
            scope.launch {
                try {
                    model.shutdown()
                } finally {
                    exitApplication()
                }
            }
        }
    }
    val state = rememberWindowState(width = 1216.dp, height = 800.dp)
    var mini by remember { mutableStateOf(false) }
    var lastSize by remember { mutableStateOf(state.size) }
    val resize = {
        if (!mini) lastSize = state.size
        state.placement = WindowPlacement.Floating
        mini = !mini
        state.size =
            if (mini) {
                androidx.compose.ui.unit
                    .DpSize(480.dp, 160.dp)
            } else {
                lastSize
            }
    }
    Window(
        onCloseRequest = finish,
        title = "AMI",
        state = state,
        icon = icon,
        alwaysOnTop = mini,
        onKeyEvent = { event -> model.handleKey(event) },
    ) {
        SideEffect { window.minimumSize = if (mini) Dimension(420, 145) else Dimension(800, 540) }
        DisposableEffect(window) {
            val keys = if (Platform.isWindows()) WindowsKeys(window, model.player) else null
            val drop = importTarget(window, model)
            onDispose {
                keys?.close()
                drop.isActive = false
            }
        }
        CompositionLocalProvider(LocalFrame provides window) {
            DesktopTheme {
                if (mini) MiniPlayer(model, resize) else Workspace(model, resize)
            }
        }
        if (checkRuntime) {
            LaunchedEffect(Unit) {
                withFrameNanos { }
                withFrameNanos { }
                rendered()
                finish()
            }
        }
    }
    if (!checkRuntime && isTraySupported) {
        Tray(icon, tooltip = "AMI", menu = {
            Item("显示窗口") { state.isMinimized = false }
            Item("播放 / 暂停", onClick = model.player::toggle)
            Item("下一首", onClick = model.player::next)
            Item("退出", onClick = finish)
        })
    }
}

internal val LocalFrame = staticCompositionLocalOf<Frame> { error("缺少窗口") }

private fun DesktopModel.handleKey(event: KeyEvent): Boolean {
    if (event.type != KeyEventType.KeyDown) return false
    when {
        event.key == Key.Escape && panel != null -> show(null)
        event.isCtrlPressed && event.key == Key.DirectionRight -> player.next()
        event.isCtrlPressed && event.key == Key.DirectionLeft -> player.previous()
        event.isCtrlPressed && event.key == Key.Spacebar -> player.toggle()
        event.isCtrlPressed && event.key == Key.L -> show(Panel.Lyrics)
        event.isCtrlPressed && event.key == Key.J -> show(Panel.Assistant)
        event.isCtrlPressed && event.key == Key.Q -> show(Panel.Queue)
        else -> return false
    }
    return true
}

private fun importTarget(
    window: Frame,
    model: DesktopModel,
) = DropTarget(
    window,
    DnDConstants.ACTION_COPY,
    object : DropTargetAdapter() {
        override fun drop(event: DropTargetDropEvent) {
            if (!event.isDataFlavorSupported(DataFlavor.javaFileListFlavor)) return event.rejectDrop()
            event.acceptDrop(DnDConstants.ACTION_COPY)
            val files = event.transferable.getTransferData(DataFlavor.javaFileListFlavor) as? List<*>
            val folder = files?.singleOrNull() as? File
            event.dropComplete(folder != null)
            SwingUtilities.invokeLater {
                if (folder != null && folder.isDirectory) model.scan(folder) else model.notice = "请一次拖入一个音乐文件夹"
            }
        }
    },
)

internal fun chooseFolder(
    frame: Frame,
    model: DesktopModel,
) {
    val chooser =
        JFileChooser().apply {
            fileSelectionMode = JFileChooser.DIRECTORIES_ONLY
            dialogTitle = "选择音乐目录"
            isAcceptAllFileFilterUsed = false
        }
    if (chooser.showOpenDialog(frame) == JFileChooser.APPROVE_OPTION) model.scan(chooser.selectedFile)
}

internal fun backupPicker(
    frame: Frame,
    model: DesktopModel,
    export: Boolean,
) {
    val picker = FileDialog(frame, if (export) "导出个人数据" else "导入个人数据", if (export) FileDialog.SAVE else FileDialog.LOAD)
    try {
        if (export) picker.file = "AMI-personal.json"
        picker.isVisible = true
        val selected = picker.files.singleOrNull() ?: return
        val file = if (export && !selected.name.endsWith(".json", true)) File(selected.path + ".json") else selected
        if (export && file.exists()) {
            model.dialog = Confirmation("覆盖已有备份", "原文件将由此次导出的个人数据替换。") { model.backup(file, true) }
        } else {
            model.backup(file, export)
        }
    } finally {
        picker.dispose()
    }
}
