package com.longzhousz.ami.desktop

import androidx.compose.animation.*
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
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
        // Equal side columns keep Play and the progress track stationary when the player opens.
        val immersive = model.immersive
        val side = if (narrow) 1.3f else 1.5f
        Row(Modifier.weight(side), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (immersive) {
                MuteButton(model)
                VolumeSlider(model, Modifier.width(114.dp))
            } else {
                SongSummary(model, song, narrow)
            }
        }
        Column(Modifier.weight(1.95f), horizontalAlignment = Alignment.CenterHorizontally) {
            Transport(model)
            Progress(model)
        }
        Row(Modifier.weight(side), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.End) {
            if (!immersive) {
                if (!narrow) {
                    MuteButton(model)
                    VolumeSlider(model, Modifier.width(86.dp))
                }
                Symbol(Icons.Rounded.Lyrics, desktopText("player.panel"), model.panel == Panel.Lyrics) { model.show(Panel.Lyrics.takeUnless { model.panel == it }) }
            }
            if (immersive || !narrow || model.desktopLyrics) CaptionsButton(model)
            Symbol(Icons.Rounded.QueueMusic, desktopText("player.queue"), model.panel == Panel.Queue) { model.show(Panel.Queue.takeUnless { model.panel == it }) }
            Symbol(Icons.Rounded.PictureInPictureAlt, desktopText("floating.mini"), action = resize)
        }
    }
}

@Composable
private fun RowScope.SongSummary(
    model: DesktopModel,
    song: Song?,
    narrow: Boolean,
) {
    val open = desktopText("player.open")
    Row(
        Modifier.weight(1f).clickable(onClickLabel = open) { model.showPlayer(true) },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Artwork(song, Modifier.size(if (narrow) 48.dp else 62.dp).clip(RoundedCornerShape(10.dp)))
        TrackTitle(song, Modifier.weight(1f))
    }
    if (song != null && !narrow) Heart(model, song)
}

@Composable
internal fun MuteButton(model: DesktopModel) {
    val muted = model.options.muted
    Symbol(if (muted) Icons.Rounded.VolumeOff else Icons.Rounded.VolumeUp, desktopText(if (muted) "audio.restore" else "audio.mute"), muted, model::toggleMute)
}

@Composable
internal fun TrackTitle(
    song: Song?,
    modifier: Modifier,
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Label(song?.title ?: "尚未播放", bold = true)
        Label(song?.artist ?: "AMI 音乐", color = subtle)
    }
}

@Composable
internal fun Transport(
    model: DesktopModel,
    mini: Boolean = false,
) {
    val player = model.player
    val state = controlState(player.state.collectAsState())
    val mode = PlayMode.from(state.shuffle, state.repeat)
    val source = remember { MutableInteractionSource() }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(if (mini) 0.dp else 5.dp)) {
        if (!mini) Symbol(Icons.Rounded.Shuffle, "随机播放", state.shuffle) { player.mode(if (state.shuffle) PlayMode.Loop else PlayMode.Shuffle) }
        Symbol(Icons.Rounded.SkipPrevious, "上一首", action = player::previous)
        IconButton(
            onClick = {
                if (state.id == null && model.data.songs.isNotEmpty()) {
                    player.play(model.data.songs)
                } else if (state.id == null) {
                    model.notice = "请先从音乐库选择歌曲"
                } else {
                    player.toggle()
                }
            },
            Modifier
                .size(44.dp)
                .pointerHoverIcon(PointerIcon.Hand)
                .buttonFeedback(source)
                .background(accent, CircleShape)
                .focusRing(source, inverse = true),
            interactionSource = source,
        ) {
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
    overlay: PanelFocus?,
) {
    Column(modifier.padding(14.dp).then(overlay?.group() ?: Modifier)) {
        overlay?.Start()
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(showing.title, Modifier.weight(1f), fontSize = 18.sp, fontWeight = FontWeight.Bold)
            if (showing == Panel.Assistant && !model.assistant.welcome) {
                val turn = model.assistant.generation
                Symbol(Icons.Rounded.Widgets, desktopText("chat.home")) {
                    model.assistant.onTurn(turn) { home() }
                }
            }
            Box(if (overlay == null) Modifier else Modifier.focusRequester(overlay.close)) {
                Symbol(Icons.Rounded.Close, "关闭") { if (model.panel == showing) model.show(null) }
            }
        }
        Divider(Modifier.padding(vertical = 10.dp), color = edge)
        when (showing) {
            Panel.Queue -> {
                QueuePanel(model, overlay)
            }

            Panel.Assistant -> {
                AssistantPanel(model)
            }

            Panel.Lyrics -> {
                LaunchedEffect(overlay) { overlay?.close?.requestFocus() }
                LyricsView(model, Modifier.fillMaxWidth().weight(1f), large = false)
            }
        }
        overlay?.End()
    }
}
