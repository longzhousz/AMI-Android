package com.longzhousz.ami.desktop

import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForwardIos
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.longzhousz.ami.motion.ActionState
import com.sun.jna.Platform
import java.io.File

@Composable
internal fun ScrollBody(
    state: LazyListState = rememberLazyListState(),
    gap: Int = 16,
    content: LazyListScope.() -> Unit,
) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(
            modifier = Modifier.widthIn(max = 760.dp).fillMaxSize(),
            state = state,
            verticalArrangement = Arrangement.spacedBy(gap.dp),
            contentPadding = PaddingValues(start = 24.dp, end = 24.dp, top = 12.dp, bottom = LocalBottomSpace.current + 12.dp),
            content = content,
        )
        VerticalScrollbar(rememberScrollbarAdapter(state), Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(vertical = 12.dp))
    }
}

@Composable
internal fun Section(
    title: String,
    icon: ImageVector,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(Modifier.fillMaxWidth().panelSurface().padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(icon, null, Modifier.size(24.dp), accent)
            Text(title, style = MaterialTheme.typography.subtitle1)
        }
        content()
    }
}

@Composable
internal fun Settings(model: DesktopModel) {
    val home = rememberLazyListState()
    AnimatedContent(
        model.setting,
        transitionSpec = {
            val direction = if (targetState == null) -1 else 1
            (slideInHorizontally(tween(235)) { it / 15 * direction } + fadeIn(tween(180))) togetherWith
                (slideOutHorizontally(tween(175)) { -it / 18 * direction } + fadeOut(tween(105)))
        },
    ) { setting ->
        if (setting == null) {
            SettingsHome(model, home)
        } else {
            Column(Modifier.fillMaxSize()) {
                SubpageBar(model, setting.label) { model.openSetting(null) }
                SettingBody(model, setting)
            }
        }
    }
}

@Composable
private fun SettingsHome(
    model: DesktopModel,
    home: LazyListState,
) {
    SettingsSurface(model) {
        ScrollBody(home) {
            item {
                SettingsLink(desktopText("buttons.title"), Icons.Rounded.EditNote, featured = true) { model.navigate(Page.Buttons) }
            }
            item {
                Column(Modifier.panelSurface()) {
                    SettingsLink(Setting.Account.label, Icons.Rounded.PersonOutline) { model.openSetting(Setting.Account) }
                    SettingsDivider()
                    SettingsLink(Setting.Assistant.label, Icons.Rounded.AutoAwesome) { model.openSetting(Setting.Assistant) }
                    SettingsDivider()
                    SettingsLink(Page.Stats.title, Icons.Rounded.Insights) { model.navigate(Page.Stats) }
                }
            }
            item {
                Column(Modifier.panelSurface()) {
                    SettingsLink(Setting.Audio.label, Icons.Rounded.Headphones) { model.openSetting(Setting.Audio) }
                    SettingsDivider()
                    SettingsLink(Setting.Windows.label, Icons.Rounded.Lyrics) { model.openSetting(Setting.Windows) }
                }
            }
            item {
                Column(Modifier.panelSurface()) {
                    SettingsLink(Setting.Folders.label, Icons.Rounded.LibraryMusic) { model.openSetting(Setting.Folders) }
                    SettingsDivider()
                    SettingsLink(Setting.Data.label, Icons.Rounded.Storage) { model.openSetting(Setting.Data) }
                    SettingsDivider()
                    SettingsLink(desktopText("handoff.title"), Icons.Rounded.Devices, action = model::openHandoff)
                }
            }
            item {
                Column(Modifier.panelSurface()) {
                    SettingsLink(Setting.Appearance.label, Icons.Rounded.Palette) { model.openSetting(Setting.Appearance) }
                    SettingsDivider()
                    SettingsLink(Setting.Shortcuts.label, Icons.Rounded.Keyboard) { model.openSetting(Setting.Shortcuts) }
                }
            }
        }
    }
}

@Composable
internal fun SettingsSurface(
    model: DesktopModel,
    content: @Composable () -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val inset = if (model.options.assistantShortcut && maxWidth < 862.dp) 56.dp else 0.dp
        Box(Modifier.padding(top = inset)) { content() }
        Box(Modifier.align(Alignment.TopEnd).padding(end = 16.dp, top = 12.dp)) { AssistantShortcut(model) }
    }
}

@Composable
private fun SettingsDivider() = Divider(Modifier.padding(start = 60.dp, end = 16.dp), color = edge)

@Composable
private fun SettingsLink(
    label: String,
    icon: ImageVector,
    featured: Boolean = false,
    action: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val shape = RoundedCornerShape(if (featured) 36.dp else 12.dp)
    val material = if (featured) Modifier.floatingGlass(36.dp) else Modifier
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = if (featured) 84.dp else 56.dp)
            .then(material)
            .background(if (hovered) tile else Color.Transparent)
            .focusRing(interaction, shape)
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(interaction, LocalIndication.current, role = Role.Button, onClick = action)
            .padding(horizontal = if (featured) 24.dp else 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(if (featured) 16.dp else 12.dp),
    ) {
        val iconStyle = if (featured) Modifier.size(32.dp) else Modifier.size(32.dp).background(tile, RoundedCornerShape(10.dp)).padding(6.dp)
        Icon(icon, null, iconStyle, tint = foreground)
        Text(label, Modifier.weight(1f), style = if (featured) MaterialTheme.typography.h6 else MaterialTheme.typography.subtitle1)
        Icon(Icons.AutoMirrored.Rounded.ArrowForwardIos, null, Modifier.size(14.dp), tint = subtle)
    }
}

@Composable
private fun SettingBody(
    model: DesktopModel,
    setting: Setting,
) {
    val frame = LocalFrame.current
    ScrollBody {
        when (setting) {
            Setting.Account -> {
                item { AccountSettings(model) }
            }

            Setting.Assistant -> {
                item {
                    Column(Modifier.fillMaxWidth().panelSurface().padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        PreferenceSwitch(desktopText("settings.assistantButton"), model.options.assistantShortcut, model::assistantShortcut, desktopText("settings.assistantHint"))
                        Action(desktopText("settings.assistantChat"), Icons.Rounded.AutoAwesome) { model.show(Panel.Assistant) }
                    }
                }
                item { ModelPreferences(model) }
            }

            Setting.Appearance -> {
                item { AppearanceSettings(model) }
            }

            Setting.Audio -> {
                item { AudioPreferences(model) }
            }

            Setting.Windows -> {
                item { WindowPreferences(model) }
            }

            Setting.Folders -> {
                item {
                    Section("音乐目录", Icons.Rounded.FolderOpen) {
                        val roots = model.data.roots
                        Hint(desktopText("settings.importCount").format(model.data.songs.size))
                        for (path in roots) {
                            Row(
                                Modifier.fillMaxWidth().background(tile, RoundedCornerShape(12.dp)).padding(start = 14.dp, end = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(path, Modifier.weight(1f).padding(vertical = 10.dp), fontSize = 13.sp, lineHeight = 20.sp)
                                Symbol(Icons.Rounded.RemoveCircleOutline, desktopText("settings.folderRemove").format(path)) { model.forget(File(path)) }
                            }
                        }
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Action("添加目录", Icons.Rounded.CreateNewFolder, true) { chooseFolder(frame, model) }
                            if (roots.isNotEmpty()) Action("重新扫描", Icons.Rounded.Refresh, onClick = model::refresh)
                        }
                    }
                }
            }

            Setting.Data -> {
                item {
                    Section("备份与恢复", Icons.Rounded.SwapHoriz) {
                        Hint("与 Android 交换本地收藏、歌单、聆听记录和译文。导入后，请添加存有原音乐的目录。")
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Action("导出备份", Icons.Rounded.FileDownload) { backupPicker(frame, model, true) }
                            Action("导入合并", Icons.Rounded.FileUpload) { backupPicker(frame, model, false) }
                        }
                        Hint("JSON 文件未经加密，可能包含歌词和听歌习惯。备份不含音频、登录凭据或 API Key。")
                    }
                }
            }

            Setting.Shortcuts -> {
                item {
                    Column(Modifier.fillMaxWidth().panelSurface().padding(24.dp)) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Column(Modifier.widthIn(min = 260.dp).weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Shortcut("播放或暂停", "Ctrl + 空格")
                                Shortcut("上一首", desktopText("settings.left"))
                                Shortcut("下一首", desktopText("settings.right"))
                                Shortcut(desktopText("player.closeKey"), "Esc")
                                Shortcut(desktopText("player.title"), "Ctrl + P")
                                Shortcut(desktopText("table.locate"), "Ctrl + K")
                                Shortcut(desktopText("floating.keys"), "Ctrl + I")
                                Shortcut(desktopText("audio.mute"), "Ctrl + M")
                            }
                            Column(Modifier.widthIn(min = 260.dp).weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Shortcut(desktopText("player.find"), "Ctrl + F")
                                Shortcut("歌词", "Ctrl + L")
                                Shortcut(desktopText("floating.lyrics"), "Ctrl + D")
                                if (canLockLyrics()) Shortcut(desktopText("floating.lockKey"), "Ctrl + Shift + D")
                                Shortcut("播放队列", "Ctrl + Q")
                                Shortcut(desktopText("handoff.title"), "Ctrl + H")
                                Shortcut(desktopText("buttons.title"), "Ctrl + B")
                                Shortcut("AMI 助手", "Ctrl + J")
                                Shortcut(desktopText("audio.keys"), desktopText("settings.vertical"))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AccountSettings(model: DesktopModel) {
    Section(Page.Online.title, Icons.Rounded.PersonOutline) {
        val user = model.cloudUser
        Hint(if (user == null) desktopText("settings.webHint") else desktopText("settings.logged").format(user))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Action(desktopText("settings.goCloud"), Icons.Rounded.LibraryMusic, true) { model.navigate(Page.Online) }
            if (user != null) {
                Action(desktopText("nav.logout"), Icons.AutoMirrored.Rounded.Logout) {
                    model.dialog = Confirmation(desktopText("nav.logout"), desktopText("settings.logoutBody"), model::logout)
                }
            }
        }
    }
}

@Composable
private fun AppearanceSettings(model: DesktopModel) {
    Section(desktopText("settings.theme"), Icons.Rounded.Palette) {
        Column(Modifier.selectableGroup()) {
            Appearance.entries.forEach { choice ->
                val selected = model.options.appearance == choice
                val source = remember { MutableInteractionSource() }
                Row(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 52.dp)
                        .focusRing(source, RoundedCornerShape(12.dp))
                        .pointerHoverIcon(PointerIcon.Hand)
                        .selectable(selected, source, LocalIndication.current, role = Role.RadioButton) { model.appearance(choice) }
                        .padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(choice.label, Modifier.weight(1f), style = MaterialTheme.typography.body1)
                    if (selected) Icon(Icons.Rounded.Check, null, Modifier.size(24.dp))
                }
            }
        }
        Hint(desktopText("settings.themeHint"))
    }
}

@Composable
private fun AudioPreferences(model: DesktopModel) {
    val device by model.player.device.collectAsState()
    var expanded by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { model.refreshDevices() }
    Section(desktopText("audio.output"), Icons.Rounded.Speaker) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.weight(1f)) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .panelSurface()
                        .clickable {
                            model.refreshDevices()
                            expanded = true
                        }.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Label(device?.title ?: desktopText("audio.default"), Modifier.weight(1f))
                    Icon(Icons.Rounded.ExpandMore, desktopText("audio.list"))
                }
                DropdownMenu(expanded, { expanded = false }) {
                    for (target in listOf(null) + model.outputs) {
                        DropdownMenuItem(onClick = {
                            expanded = false
                            model.player.switchOutput(target)
                        }) {
                            Icon(if (device == target) Icons.Rounded.Check else Icons.Rounded.Speaker, null, tint = if (device == target) accent else subtle)
                            Spacer(Modifier.width(12.dp))
                            Label(target?.title ?: desktopText("audio.default"), Modifier.widthIn(max = 360.dp))
                        }
                    }
                    if (model.outputs.isEmpty()) DropdownMenuItem(enabled = false, onClick = {}) { Hint(desktopText("audio.noDevices")) }
                }
            }
            Symbol(Icons.Rounded.Refresh, desktopText("audio.refresh"), action = model::refreshDevices)
        }
        Hint(desktopText("audio.session"))
        if (Platform.isWindows()) {
            val availability by model.systemMedia.collectAsState()
            PreferenceSwitch(
                desktopText("media.title"),
                model.options.systemMedia,
                model::systemControls,
                detail = desktopText(if (availability == MediaAvailability.Unavailable) "media.unavailable" else "media.hint"),
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            MuteButton(model, inlineLevel = true)
            VolumeSlider(model, Modifier.weight(1f))
            Label(model.options.volumeLabel, Modifier.width(52.dp))
        }
    }
}

@Composable
private fun WindowPreferences(model: DesktopModel) {
    val options = model.options
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Section(desktopText("floating.mini"), Icons.Rounded.PictureInPictureAlt) {
            PreferenceSwitch(desktopText("floating.pin"), options.pinned, model::pinMini, desktopText("floating.drag"))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Action(desktopText("floating.mini"), Icons.AutoMirrored.Rounded.OpenInNew) { model.showMini(true) }
                Action(desktopText("settings.windowReset"), Icons.Rounded.Restore, onClick = model::resetWindows)
            }
        }
        Section(desktopText("floating.lyrics"), Icons.Rounded.Lyrics) {
            PreferenceSwitch(desktopText("floating.lyrics"), model.desktopLyrics, model::showDesktopLyrics)
            if (model.desktopLyrics && canLockLyrics()) {
                PreferenceSwitch(desktopText("floating.lock"), model.lyricsLocked, model::lockLyrics, desktopText("floating.help"))
            }
            PreferenceSwitch(desktopText("settings.lyricLines"), options.secondLine, model::secondLine, desktopText("floating.lines"))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(desktopText("settings.lyricSize"), Modifier.weight(1f), style = MaterialTheme.typography.body2)
                Symbol(Icons.Rounded.TextDecrease, desktopText("floating.smaller")) { model.lyricSize(-2) }
                Label(options.captionSize.toString())
                Symbol(Icons.Rounded.TextIncrease, desktopText("floating.larger")) { model.lyricSize(2) }
            }
        }
    }
}

@Composable
private fun Shortcut(
    action: String,
    key: String,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Label(action, Modifier.weight(1f))
        Text(key, Modifier.background(tile, RoundedCornerShape(7.dp)).padding(9.dp, 5.dp), color = subtle, fontSize = 13.sp)
    }
}

private fun keyHint(
    key: String,
    result: ActionState,
    configured: Boolean,
) = when {
    key.length > 512 -> "密钥不能超过 512 个字符。"
    !DesktopAi.validKey(key) -> "请检查密钥里的空格或中文字符。"
    result == ActionState.Retry -> "未能保存全部设置，已保留输入。请检查目录权限后重试。"
    configured -> "密钥已加密保存，留空可保留原密钥。"
    else -> "密钥由 Windows 当前用户加密保存。"
}

@Composable
private fun ModelOptions(
    selected: String,
    select: (String) -> Unit,
) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for (name in DesktopAi.models) {
            val active = selected == name
            Action(name, if (active) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked, active) {
                if (!active) select(name)
            }
        }
    }
}

@Composable
internal fun ModelPreferences(model: DesktopModel) {
    var key by remember(model) { mutableStateOf("") }
    var selection by remember(model) { mutableStateOf<String?>(null) }
    var revision by remember(model) { mutableIntStateOf(0) }
    var result by remember(model) { mutableStateOf(ActionState.Idle) }
    val selected = selection ?: model.aiModel
    val valid = DesktopAi.validKey(key)

    fun edited() {
        revision++
        result = ActionState.Idle
    }

    fun submit(remove: Boolean = false) {
        val sent = revision
        model.configure(if (remove) "" else key.ifBlank { null }, if (remove) model.aiModel else selected) { saved ->
            if (revision == sent) {
                if (saved) key = ""
                if (!remove && saved) selection = null
                result =
                    when {
                        remove -> ActionState.Idle
                        saved -> ActionState.Success
                        else -> ActionState.Retry
                    }
            } else if (saved) {
                model.notice = "刚才的操作已完成，当前修改尚未保存"
            }
        }
    }

    Section("DeepSeek", Icons.Rounded.AutoAwesome) {
        Hint("问答和歌词翻译共用一个模型。仅在你主动使用时发送问题或歌词，可能产生 API 费用。本地播放无需密钥。")
        ModelOptions(selected) {
            selection = it
            edited()
        }
        OutlinedTextField(
            value = key,
            onValueChange = {
                val next = it.trim()
                if (key != next) {
                    key = next
                    edited()
                }
            },
            isError = !valid,
            modifier = Modifier.fillMaxWidth(),
            label = { Text("API Key") },
            visualTransformation = PasswordVisualTransformation(),
            singleLine = true,
            shape = RoundedCornerShape(12.dp),
            leadingIcon = { Icon(Icons.Rounded.Lock, null, tint = subtle) },
        )
        Hint(keyHint(key, result, model.hasKey))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            val update = model.modelUpdate
            DropAction(
                "保存设置",
                "保存中",
                if (update == ModelUpdate.Save) ActionState.Pending else result,
                enabled = valid && update != ModelUpdate.Remove,
                retry = "重新保存",
            ) { submit() }
            AnimatedVisibility(model.hasKey) {
                TextButton(
                    onClick = {
                        model.dialog =
                            Confirmation("删除密钥", "删除后，模型问答和新翻译将暂停。已保存的译文会保留。") {
                                submit(remove = true)
                            }
                    },
                    enabled = update == null,
                ) { Text(if (update == ModelUpdate.Remove) "删除中" else "删除密钥") }
            }
        }
    }
}
