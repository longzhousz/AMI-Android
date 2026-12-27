package com.longzhousz.ami.desktop

import androidx.compose.animation.*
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.longzhousz.ami.core.*
import com.longzhousz.ami.playback.PlayMode
import com.longzhousz.ami.playback.PlaybackState
import com.longzhousz.ami.playback.playNextDestination
import kotlinx.coroutines.*

// A 200 ms hardware tick affects the time display and active word only.
@Composable
internal fun controlState(playback: State<PlaybackState>): PlaybackState {
    val controls by remember(playback) {
        derivedStateOf { playback.value.copy(position = 0, advancing = false) }
    }
    return controls
}

@Composable
internal fun PlayerStrip(
    model: DesktopModel,
    resize: () -> Unit,
    narrow: Boolean,
) {
    val song = model.active
    Row(
        Modifier
            .fillMaxWidth()
            .height(102.dp)
            .lens(26.dp)
            .padding(horizontal = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val open = desktopText(if (model.immersive) "player.close" else "player.open")
        Artwork(song, Modifier.size(if (narrow) 48.dp else 62.dp).clip(RoundedCornerShape(10.dp)).clickable(onClickLabel = open) { model.showPlayer(!model.immersive) })
        TrackTitle(song, Modifier.weight(.9f).clickable(onClickLabel = open) { model.showPlayer(!model.immersive) })
        if (song != null && !narrow) Heart(model, song)
        Column(Modifier.weight(1.95f), horizontalAlignment = Alignment.CenterHorizontally) {
            Transport(model)
            Progress(model)
        }
        Row(Modifier.weight(if (narrow) 1.3f else 1.5f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.End) {
            if (!narrow) {
                MuteButton(model)
                VolumeSlider(model, Modifier.width(86.dp))
            }
            if (model.immersive) {
                Symbol(Icons.Rounded.KeyboardArrowDown, open) { model.showPlayer(false) }
            } else {
                Symbol(Icons.Rounded.Lyrics, desktopText("player.panel"), model.panel == Panel.Lyrics) { model.show(Panel.Lyrics.takeUnless { model.panel == it }) }
            }
            Symbol(Icons.Rounded.QueueMusic, "播放队列", model.panel == Panel.Queue) { model.show(Panel.Queue.takeUnless { model.panel == it }) }
            Symbol(Icons.Rounded.PictureInPictureAlt, "迷你播放器", action = resize)
        }
    }
}

@Composable
internal fun MuteButton(model: DesktopModel) {
    val muted = model.options.muted
    Symbol(if (muted) Icons.Rounded.VolumeOff else Icons.Rounded.VolumeUp, desktopText(if (muted) "audio.restore" else "audio.mute"), muted, model::toggleMute)
}

@Composable
internal fun MiniPlayer(
    model: DesktopModel,
    resize: () -> Unit,
) {
    Row(Modifier.fillMaxSize().padding(10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Artwork(model.active, Modifier.size(56.dp))
        Column(Modifier.weight(1f)) {
            TrackTitle(model.active, Modifier.fillMaxWidth())
            Progress(model)
        }
        Transport(model, mini = true)
        Symbol(Icons.Rounded.OpenInFull, "展开窗口", action = resize)
    }
}

@Composable
private fun TrackTitle(
    song: Song?,
    modifier: Modifier,
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Label(song?.title ?: "尚未播放", bold = true)
        Label(song?.artist ?: "AMI 音乐", color = subtle)
    }
}

@Composable
private fun Transport(
    model: DesktopModel,
    mini: Boolean = false,
) {
    val player = model.player
    val state = controlState(player.state.collectAsState())
    val mode = PlayMode.from(state.shuffle, state.repeat)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(if (mini) 0.dp else 5.dp)) {
        if (!mini) Symbol(Icons.Rounded.Shuffle, "随机播放", state.shuffle) { player.mode(if (state.shuffle) PlayMode.Loop else PlayMode.Shuffle) }
        Symbol(Icons.Rounded.SkipPrevious, "上一首", action = player::previous)
        IconButton(onClick = {
            if (state.id == null && model.data.songs.isNotEmpty()) {
                player.play(model.data.songs)
            } else if (state.id == null) {
                model.notice = "请先从音乐库选择歌曲"
            } else {
                player.toggle()
            }
        }, Modifier.size(44.dp).background(accent, CircleShape)) {
            when {
                state.buffering -> CircularProgressIndicator(Modifier.size(22.dp), ink, 2.dp)
                state.playing -> Icon(Icons.Rounded.Pause, "暂停", tint = ink)
                else -> Icon(Icons.Rounded.PlayArrow, "播放", tint = ink)
            }
        }
        Symbol(Icons.Rounded.SkipNext, "下一首", action = player::next)
        if (!mini) {
            Symbol(if (mode == PlayMode.One) Icons.Rounded.RepeatOne else Icons.Rounded.Repeat, "单曲循环", mode == PlayMode.One) {
                player.mode(if (mode == PlayMode.One) PlayMode.Loop else PlayMode.One)
            }
        }
    }
}

@Composable
internal fun PanelBody(
    model: DesktopModel,
    showing: Panel,
    modifier: Modifier,
) {
    Column(modifier.padding(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(showing.title, Modifier.weight(1f), fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Symbol(Icons.Rounded.Close, "关闭") { model.show(null) }
        }
        Divider(Modifier.padding(vertical = 10.dp), color = edge)
        when (showing) {
            Panel.Queue -> Queue(model)
            Panel.Assistant -> Chat(model)
            Panel.Lyrics -> LyricsView(model, Modifier.fillMaxWidth().weight(1f), large = false)
        }
    }
}

@Composable
private fun Queue(model: DesktopModel) {
    val player = model.player
    val state = controlState(player.state.collectAsState())
    val queue by player.queue.collectAsState()
    val list = rememberLazyListState()
    if (queue.isEmpty()) {
        Hint("从音乐库播放歌曲后，可在此调整曲序。")
        return
    }
    LaunchedEffect(state.currentIndex) {
        list.scrollToItem((state.currentIndex ?: 0).coerceIn(queue.indices))
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Hint("${queue.size} 首", Modifier.weight(1f))
        TextButton(enabled = player.canUndo, onClick = { player.undoEdit(state.queueRevision) }) { Text("撤销调整") }
    }
    LazyColumn(state = list, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        itemsIndexed(queue) { index, song ->
            val selected = state.currentIndex == index
            val revision = state.queueRevision
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(if (selected) tile else Color.Transparent)
                    .clickable { player.jumpAt(index, revision) }
                    .padding(7.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Label((index + 1).toString(), Modifier.width(32.dp), if (selected) accent else subtle)
                TrackTitle(song, Modifier.weight(1f))
                if (!selected) {
                    val expected = state
                    if (expected.playNextDestination(index) != null) {
                        Symbol(Icons.Rounded.PlaylistPlay, "下一首播放") { player.edit(index, true, expected) }
                    }
                    Symbol(Icons.Rounded.RemoveCircleOutline, "移出队列") { player.edit(index, false, expected) }
                } else {
                    Icon(Icons.Rounded.GraphicEq, "当前项", tint = accent)
                }
            }
        }
    }
}

@Composable
private fun ColumnScope.Chat(model: DesktopModel) {
    val assistant = model.assistant
    var input by remember { mutableStateOf("") }
    var question by remember { mutableStateOf("") }

    fun send(value: String) {
        if (value.isBlank()) return
        question = value
        input = ""
        assistant.send(value)
    }
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (question.isNotEmpty()) Label(question, Modifier.align(Alignment.End).background(tile, glassShape).padding(14.dp), accent)
        Text(assistant.reply, lineHeight = 24.sp, fontSize = 15.sp)
        if (assistant.busy) LinearProgressIndicator()
        assistant.confirmation?.let {
            Text(it, color = accent)
            Row {
                TextButton(onClick = assistant::confirm) { Text("确认") }
                TextButton(onClick = assistant::cancel) { Text("取消") }
            }
        }
        listOf("播放进度", "从我喜欢安排 30 分钟", "打开我的聆听").forEach { example ->
            Label(example, Modifier.glass(CircleShape).clickable { send(example) }.padding(12.dp, 8.dp))
        }
    }
    Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Search(input, { input = it }, "输入指令", Modifier.weight(1f)) { send(input) }
        if (assistant.busy) {
            Symbol(Icons.Rounded.Stop, "停止", action = assistant::cancel)
        } else {
            Symbol(Icons.Rounded.Send, "发送", true) { send(input) }
        }
    }
}
