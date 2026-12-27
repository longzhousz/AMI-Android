package com.longzhousz.ami.desktop

import androidx.compose.runtime.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.input.key.*
import androidx.compose.ui.unit.DpSize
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
    if (!checkRuntime) {
        runWindow(applicationData(), false)
        exitProcess(0)
    }
    System.setProperty("skiko.renderApi", "SOFTWARE")
    val home = Files.createTempDirectory("ami-test").toFile()
    val report = System.getenv("AMI_SELF_TEST_REPORT")?.let(::File)
    val result =
        try {
            runCatching {
                if (Platform.isWindows()) {
                    report?.writeText("Media Foundation")
                    WindowsAudio.selfTest()
                    report?.writeText("DPAPI")
                    val secret = WindowsSecret(home.resolve("probe.dpapi").toPath())
                    secret.save("runtime-probe")
                    check(secret.read() == "runtime-probe")
                }
                report?.writeText("SQLite")
                Library(home).use { check(it.snapshot().songs.isEmpty()) }
                report?.writeText("Compose")
                runWindow(home, true)
                report?.writeText("OK")
            }
        } finally {
            home.deleteRecursively()
        }
    exitProcess(if (result.isSuccess) 0 else 1)
}

private fun runWindow(
    home: File,
    checkRuntime: Boolean,
) {
    var rendered = false
    application(exitProcessOnExit = false) {
        AmiWindow(home, checkRuntime) { rendered = true }
    }
    if (checkRuntime) check(rendered)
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
    var lastSize by remember { mutableStateOf<Dimension?>(null) }
    var lastPlacement by remember { mutableStateOf(state.placement) }
    Window(
        onCloseRequest = finish,
        title = "AMI",
        state = state,
        icon = icon,
        alwaysOnTop = mini,
        onKeyEvent = { event -> model.handleKey(event) },
    ) {
        val resize = {
            if (!mini) {
                lastPlacement = state.placement
                lastSize = window.size
                // AWT clamps setSize immediately against the old minimum, even before recomposition.
                window.minimumSize = Dimension(420, 145)
                state.placement = WindowPlacement.Floating
                state.size = DpSize(480.dp, 160.dp)
            } else {
                // Restore the real frame first so raising its minimum cannot send an intermediate resize.
                lastSize?.let { window.size = it }
                window.minimumSize = Dimension(800, 540)
                state.placement = lastPlacement
            }
            mini = !mini
        }
        DisposableEffect(window) {
            window.minimumSize = Dimension(800, 540)
            val keys = if (Platform.isWindows()) WindowsKeys(window, model.player) else null
            val drop = importTarget(window, model)
            onDispose {
                keys?.close()
                drop.isActive = false
            }
        }
        CompositionLocalProvider(LocalFrame provides window, LocalCover provides coverFor(model.active)) {
            DesktopTheme(vivid = model.immersive && !mini) {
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
        event.key == Key.Escape && immersive -> showPlayer(false)
        event.isCtrlPressed && event.key == Key.P -> showPlayer(!immersive)
        event.isCtrlPressed && event.key == Key.F -> focusSearch()
        event.isCtrlPressed && event.key == Key.K -> locateSong()
        event.isCtrlPressed && event.key == Key.DirectionRight -> player.next()
        event.isCtrlPressed && event.key == Key.DirectionLeft -> player.previous()
        event.isCtrlPressed && event.key == Key.Spacebar -> player.toggle()
        event.isCtrlPressed && event.key == Key.M -> toggleMute()
        event.isCtrlPressed && event.key == Key.DirectionUp -> adjustVolume(volume + .05f)
        event.isCtrlPressed && event.key == Key.DirectionDown -> adjustVolume(volume - .05f)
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
