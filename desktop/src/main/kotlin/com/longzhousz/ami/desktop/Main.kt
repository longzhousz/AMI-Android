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

private val preview = java.lang.Boolean.getBoolean("ami.preview")
internal val mainWindowTitle = if (preview) "AMI · 测试版" else "AMI"

private fun applicationData(): File {
    val folder = if (preview) "AMI-Preview" else "AMI"
    return System.getenv("LOCALAPPDATA")?.let { File(it, "longzhousz/$folder") }
        ?: File(System.getProperty("user.home"), ".local/share/$folder")
}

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
    // Read the small preferences file before starting the Compose event
    // loop. The first key or wheel event must see the saved gain and pins.
    val options = DesktopOptions.read(home)
    var rendered = false
    application(exitProcessOnExit = false) {
        AmiWindow(home, options, checkRuntime) { rendered = true }
    }
    if (checkRuntime) check(rendered)
}

@Composable
private fun ApplicationScope.AmiWindow(
    home: File,
    options: DesktopOptions,
    checkRuntime: Boolean,
    rendered: () -> Unit,
) {
    val model = remember { DesktopModel(home, options) }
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
    val cover = coverFor(model.active)
    var activate by remember { mutableIntStateOf(0) }
    Window(
        onCloseRequest = finish,
        title = mainWindowTitle,
        state = state,
        icon = icon,
        visible = !model.mini,
        onKeyEvent = model::handleKey,
    ) {
        if (!checkRuntime && Platform.isWindows()) {
            LaunchedEffect(window) {
                withFrameNanos { }
                if (window.isDisplayable) {
                    model.attachMedia(
                        com.sun.jna.Native
                            .getWindowPointer(window),
                    )
                }
            }
        }
        LaunchedEffect(activate, model.mini) {
            if (!model.mini && activate != 0) {
                state.isMinimized = false
                window.toFront()
                window.requestFocus()
            }
        }
        DisposableEffect(window) {
            window.minimumSize = Dimension(800, 540)
            val keys = if (Platform.isWindows()) WindowsKeys(window, model.player) { model.systemMedia.value == MediaAvailability.Active } else null
            val drop = importTarget(window, model)
            onDispose {
                keys?.close()
                drop.isActive = false
            }
        }
        CompositionLocalProvider(LocalFrame provides window, LocalCover provides cover) {
            DesktopTheme(vivid = model.immersive, appearance = model.pageAppearance) {
                WindowsTitleBar(window)
                Workspace(model)
            }
        }
    }
    LaunchedEffect(model.mini) {
        if (model.mini) state.isMinimized = false
    }
    if (checkRuntime) {
        LaunchedEffect(Unit) {
            try {
                windowSelfTest(model)
                rendered()
            } finally {
                finish()
            }
        }
    }
    key(model.windowRevision) {
        if (model.mini) MiniWindow(model, cover, icon)
        if (model.desktopLyrics) CaptionWindow(model, icon)
    }
    if (!checkRuntime && isTraySupported) {
        val open = {
            model.showMini(false)
            state.isMinimized = false
            activate++
            Unit
        }
        MediaTray(model, icon, open, finish)
    }
}

@Composable
private fun ApplicationScope.MediaTray(
    model: DesktopModel,
    icon: BitmapPainter,
    open: () -> Unit,
    finish: () -> Unit,
) {
    AmiTray(icon, onAction = open, menu = {
        Item(desktopText("floating.main"), onClick = open)
        Item(desktopText("floating.mini")) { model.showMini(true) }
        Item(desktopText("floating.playback"), onClick = model.player::toggle)
        Item(desktopText("player.upcoming"), onClick = model.player::next)
        Separator()
        Item(desktopText(if (model.desktopLyrics) "floating.close" else "floating.open")) { model.showDesktopLyrics(!model.desktopLyrics) }
        if (model.desktopLyrics && canLockLyrics()) {
            Item(desktopText(if (model.lyricsLocked) "floating.unlock" else "floating.lock")) { model.lockLyrics(!model.lyricsLocked) }
        }
        Item(desktopText("floating.reset"), onClick = model::resetWindows)
        Separator()
        Item(desktopText("floating.quit"), onClick = finish)
    })
}

internal val LocalFrame = staticCompositionLocalOf<Frame> { error("缺少窗口") }

internal fun DesktopModel.handleKey(event: KeyEvent): Boolean {
    if (event.type != KeyEventType.KeyDown) return false
    if (event.key == Key.Escape) {
        when {
            handoff != null -> closeHandoff()
            mini -> showMini(false)
            panel != null -> show(null)
            immersive -> showPlayer(false)
            browserOpen -> cancelCloud()
            else -> return back()
        }
        return true
    }
    if (!event.isCtrlPressed) return false
    when (event.key) {
        Key.B -> {
            show(null)
            navigate(Page.Buttons)
        }

        Key.H -> {
            openHandoff()
        }

        Key.I -> {
            showMini(!mini)
        }

        Key.D -> {
            if (event.isShiftPressed) lockLyrics(!lyricsLocked) else showDesktopLyrics(!desktopLyrics)
        }

        Key.P -> {
            showPlayer(!immersive)
        }

        Key.F -> {
            focusSearch()
        }

        Key.K -> {
            locateSong()
        }

        Key.L -> {
            show(Panel.Lyrics)
        }

        Key.J -> {
            show(Panel.Assistant)
        }

        Key.Q -> {
            show(Panel.Queue)
        }

        else -> {
            return transportKey(event.key)
        }
    }
    return true
}

private fun DesktopModel.transportKey(key: Key): Boolean {
    when (key) {
        Key.DirectionRight -> player.next()
        Key.DirectionLeft -> player.previous()
        Key.Spacebar -> player.toggle()
        Key.M -> toggleMute()
        Key.DirectionUp -> adjustVolume(volume + .05f)
        Key.DirectionDown -> adjustVolume(volume - .05f)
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
