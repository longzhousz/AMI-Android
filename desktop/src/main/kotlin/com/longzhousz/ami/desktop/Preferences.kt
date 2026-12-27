package com.longzhousz.ami.desktop

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.longzhousz.ami.core.Song
import com.longzhousz.ami.motion.ActionState
import com.sun.jna.Platform
import java.io.File
import kotlin.math.roundToInt

@Composable
private fun ScrollBody(content: LazyListScope.() -> Unit) {
    val state = rememberLazyListState()
    Box(Modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            state = state,
            verticalArrangement = Arrangement.spacedBy(14.dp),
            contentPadding = PaddingValues(end = 12.dp, bottom = 12.dp),
            content = content,
        )
        VerticalScrollbar(rememberScrollbarAdapter(state), Modifier.align(Alignment.CenterEnd).fillMaxHeight())
    }
}

@Composable
private fun Section(
    title: String,
    icon: ImageVector,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(Modifier.fillMaxWidth().glass().padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Icon(icon, null, Modifier.size(21.dp), accent)
            Text(title, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
        }
        content()
    }
}

@Composable
internal fun Settings(model: DesktopModel) {
    val frame = LocalFrame.current
    ScrollBody {
        item {
            Section("音乐目录", Icons.Rounded.FolderOpen) {
                val roots = model.data.roots
                Hint("已收录 " + model.data.songs.size + " 首本地歌曲。也可以把一个音乐文件夹拖入窗口。")
                for (path in roots) {
                    Row(
                        Modifier.fillMaxWidth().background(tile, RoundedCornerShape(12.dp)).padding(start = 14.dp, end = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(path, Modifier.weight(1f).padding(vertical = 10.dp), fontSize = 13.sp, lineHeight = 20.sp)
                        Symbol(Icons.Rounded.RemoveCircleOutline, "移除 $path") { model.forget(File(path)) }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Action("添加目录", Icons.Rounded.CreateNewFolder, true) { chooseFolder(frame, model) }
                    if (roots.isNotEmpty()) Action("重新扫描", Icons.Rounded.Refresh, onClick = model::refresh)
                }
            }
        }
        item {
            Section(desktopText("handoff.title"), Icons.Rounded.Devices) {
                Hint(desktopText("handoff.about"))
                Action(desktopText("handoff.shortcut"), Icons.Rounded.SwapHoriz, onClick = model::openHandoff)
            }
        }
        item {
            Section("备份与恢复", Icons.Rounded.SwapHoriz) {
                Hint("与 Android 交换本地收藏、歌单、聆听记录和译文。导入后，请添加存有原音乐的目录。")
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Action("导出备份", Icons.Rounded.FileDownload) { backupPicker(frame, model, true) }
                    Action("导入合并", Icons.Rounded.FileUpload) { backupPicker(frame, model, false) }
                }
                Hint("JSON 文件未经加密，可能包含歌词和听歌习惯。备份不含音频、登录凭据或 API Key。")
            }
        }
        item { AudioPreferences(model) }
        item { WindowPreferences(model) }
        item { ModelPreferences(model) }
        item {
            Section("键盘快捷键", Icons.Rounded.Keyboard) {
                Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Shortcut("播放或暂停", "Ctrl + 空格")
                        Shortcut("上一首", "Ctrl + ←")
                        Shortcut("下一首", "Ctrl + →")
                        Shortcut(desktopText("player.closeKey"), "Esc")
                        Shortcut(desktopText("player.title"), "Ctrl + P")
                        Shortcut(desktopText("table.locate"), "Ctrl + K")
                        Shortcut(desktopText("floating.keys"), "Ctrl + I")
                        Shortcut(desktopText("audio.mute"), "Ctrl + M")
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Shortcut(desktopText("player.find"), "Ctrl + F")
                        Shortcut("歌词", "Ctrl + L")
                        Shortcut(desktopText("floating.lyrics"), "Ctrl + D")
                        if (canLockLyrics()) Shortcut(desktopText("floating.lockKey"), "Ctrl + Shift + D")
                        Shortcut("播放队列", "Ctrl + Q")
                        Shortcut(desktopText("handoff.title"), "Ctrl + H")
                        Shortcut(desktopText("buttons.title"), "Ctrl + B")
                        Shortcut("AMI 助手", "Ctrl + J")
                        Shortcut(desktopText("audio.keys"), "Ctrl + ↑ / ↓")
                    }
                }
            }
        }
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
                        .glass()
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
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).padding(end = 18.dp)) {
                    Label(desktopText("media.title"), bold = true)
                    Hint(desktopText(if (availability == MediaAvailability.Unavailable) "media.unavailable" else "media.hint"))
                }
                Switch(model.options.systemMedia, model::systemControls)
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            MuteButton(model)
            VolumeSlider(model, Modifier.weight(1f))
            Label("${(model.volume * 100).roundToInt()}%", Modifier.width(52.dp))
        }
    }
}

@Composable
private fun WindowPreferences(model: DesktopModel) {
    val options = model.options
    Section(desktopText("floating.style"), Icons.Rounded.PictureInPictureAlt) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Action(desktopText("floating.mini"), Icons.Rounded.PictureInPictureAlt) { model.showMini(true) }
            Label(desktopText("floating.pin"))
            Switch(options.pinned, model::pinMini)
            Spacer(Modifier.weight(1f))
            Action(desktopText("floating.reset"), Icons.Rounded.Restore, onClick = model::resetWindows)
        }
        Hint(desktopText("floating.drag"))
        Divider(color = edge)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Action(desktopText(if (model.desktopLyrics) "floating.close" else "floating.open"), Icons.Rounded.Subtitles, model.desktopLyrics) {
                model.showDesktopLyrics(!model.desktopLyrics)
            }
            if (model.desktopLyrics && canLockLyrics()) {
                Symbol(
                    if (model.lyricsLocked) Icons.Rounded.LockOpen else Icons.Rounded.Lock,
                    desktopText(if (model.lyricsLocked) "floating.unlock" else "floating.lock"),
                    model.lyricsLocked,
                ) { model.lockLyrics(!model.lyricsLocked) }
            }
            Spacer(Modifier.weight(1f))
            Symbol(Icons.Rounded.TextDecrease, desktopText("floating.smaller")) { model.lyricSize(-2) }
            Label(options.captionSize.toString())
            Symbol(Icons.Rounded.TextIncrease, desktopText("floating.larger")) { model.lyricSize(2) }
            Label(desktopText("floating.double"))
            Switch(options.secondLine, model::secondLine)
        }
        Hint(desktopText("floating.lines"))
        if (canLockLyrics()) Hint(desktopText("floating.help"))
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
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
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

private data class ListeningRank(
    val title: String,
    val subtitle: String,
    val tracks: List<Song>,
    val millis: Long,
)

private fun listeningTime(ms: Long): String {
    val seconds = ms / 1000
    return when {
        ms in 1..999 -> "不足 1 秒"
        seconds < 60 -> "$seconds 秒"
        seconds < 3600 -> (seconds / 60).toString() + " 分 " + (seconds % 60) + " 秒"
        else -> (seconds / 3600).toString() + " 小时 " + (seconds / 60 % 60) + " 分"
    }
}

@Composable
internal fun Listening(model: DesktopModel) {
    val data = model.data
    val stats = data.stats
    val total = remember(stats) { stats.values.sum() }
    val tracks = remember(data) { data.songs.filter { it.id in stats }.sortedByDescending { stats[it.id] } }
    var artists by remember { mutableStateOf(false) }
    val rankings =
        remember(tracks, stats, artists) {
            if (artists) {
                tracks
                    .groupBy { it.artist }
                    .map { (artist, songs) ->
                        ListeningRank(artist, songs.size.toString() + " 首 · " + songs.first().title, songs, songs.sumOf { stats.getValue(it.id) })
                    }.sortedByDescending { it.millis }
            } else {
                tracks.map { ListeningRank(it.title, it.artist, listOf(it), stats.getValue(it.id)) }
            }
        }
    ScrollBody {
        item { ListeningSummary(total, data, tracks) }
        if (tracks.isEmpty()) {
            item {
                Section("本地聆听榜", Icons.Rounded.Headphones) {
                    Hint(if (total == 0L) "听过的歌曲会按实际播放时长出现在这里。" else "还没有可匹配的本地歌曲。添加音乐目录后可以查看已关联曲目。")
                    Row {
                        Action("前往音乐库", Icons.Rounded.LibraryMusic, true) { model.navigate(Page.Library) }
                    }
                }
            }
        } else {
            item {
                Row(Modifier.fillMaxWidth().padding(start = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("本地聆听榜", Modifier.weight(1f), fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                    Action("歌曲", Icons.Rounded.MusicNote, !artists) { artists = false }
                    Action("艺人", Icons.Rounded.Mic, artists) { artists = true }
                }
            }
            itemsIndexed(rankings.take(30)) { index, rank ->
                RankRow(index, rank, rankings.first().millis) {
                    if (artists) model.player.play(rank.tracks, 0) else model.player.play(tracks, index)
                }
            }
        }
    }
}

@Composable
private fun ListeningSummary(
    total: Long,
    data: LibrarySnapshot,
    tracks: List<Song>,
) {
    val local = remember(tracks, data.stats) { tracks.sumOf { data.stats.getValue(it.id) } }
    val liked = remember(data) { data.favorites.sumOf { data.stats[it] ?: 0L } }
    val groups =
        listOf(
            Triple("我喜欢的本地音乐", liked, accent),
            Triple("其他本地音乐", local - liked, gray(182)),
            Triple("在线与未关联曲目", total - local, gray(126)),
        )
    Column(Modifier.fillMaxWidth().glass().padding(24.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(22.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Rounded.GraphicEq, null, Modifier.size(23.dp), accent)
                    Label("累计聆听", color = subtle)
                }
                Text(listeningTime(total), fontSize = 33.sp, fontWeight = FontWeight.Bold)
                Hint("共听过 " + data.stats.size + " 首，已匹配 " + tracks.size + " 首本地音乐")
            }
            Box(Modifier.size(108.dp), contentAlignment = Alignment.Center) {
                Canvas(Modifier.fillMaxSize().padding(6.dp)) {
                    val ring = Stroke(10.dp.toPx())
                    drawCircle(ink, style = ring)
                    var start = -90f
                    if (total > 0L) {
                        val separate = groups.count { it.second > 0L } > 1
                        for ((_, ms, color) in groups) {
                            val sweep = ms.toFloat() / total * 360f
                            val gap = if (separate) minOf(2.5f, sweep / 4f) else 0f
                            drawArc(color, start + gap / 2, sweep - gap, false, style = ring)
                            start += sweep
                        }
                    }
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(Icons.Rounded.Favorite, null, Modifier.size(19.dp), accent)
                    Label(if (total > 0) (liked.toDouble() / total * 100).roundToInt().toString() + "%" else "—", bold = true)
                }
            }
        }
        Divider(color = edge)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            groups.forEach { (name, elapsed, color) ->
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Box(Modifier.size(8.dp).background(color, CircleShape))
                        Hint(name)
                    }
                    Label(listeningTime(elapsed), bold = true)
                }
            }
        }
    }
}

@Composable
private fun RankRow(
    index: Int,
    rank: ListeningRank,
    maximum: Long,
    play: () -> Unit,
) {
    val fraction by animateFloatAsState(rank.millis.toFloat() / maximum, tween(320))
    Row(
        Modifier
            .fillMaxWidth()
            .glass()
            .clickable(onClickLabel = "播放" + rank.title, onClick = play)
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text((index + 1).toString().padStart(2, '0'), color = if (index < 3) accent else subtle, fontSize = 20.sp, fontWeight = FontWeight.Bold)
        Artwork(rank.tracks.first(), Modifier.size(46.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Label(rank.title, bold = true)
            Label(rank.subtitle, color = subtle)
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(4.dp)
                    .clip(CircleShape)
                    .background(edge),
            ) {
                Box(Modifier.fillMaxWidth(fraction).fillMaxHeight().background(Brush.horizontalGradient(trackGradient)))
            }
        }
        Label(listeningTime(rank.millis), color = subtle)
        Icon(Icons.Rounded.PlayArrow, null, Modifier.size(23.dp), accent)
    }
}
