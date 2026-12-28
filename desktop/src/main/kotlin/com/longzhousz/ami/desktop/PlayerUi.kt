package com.longzhousz.ami.desktop

import androidx.compose.animation.*
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.automirrored.rounded.VolumeMute
import androidx.compose.material.icons.rounded.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.*
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.LocalDensity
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
    modifier: Modifier = Modifier,
) {
    val song = model.active ?: return
    BoxWithConstraints(modifier) {
        val extraText = 112.dp * (LocalDensity.current.fontScale - 1f).coerceAtLeast(0f)
        val wide = maxWidth >= 632.dp + extraText
        val compact = maxWidth < 528.dp + extraText
        Box(Modifier.matchParentSize().floatingGlass(20.dp))
        Row(
            Modifier.fillMaxWidth().padding(start = 8.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.weight(1f)) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .clickable(onClickLabel = desktopText("player.open")) { model.showPlayer(true) }
                        .pointerHoverIcon(PointerIcon.Hand),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Artwork(song, Modifier.size(46.dp), 9.dp)
                    AnimatedContent(
                        song.title to song.artist,
                        modifier = Modifier.weight(1f).padding(start = 12.dp, end = 12.dp, bottom = 14.dp),
                        transitionSpec = { fadeIn() togetherWith fadeOut() },
                    ) { (title, artist) ->
                        Column {
                            Label(title, bold = true)
                            Text(artist, color = LocalTones.current.onGlass, style = MaterialTheme.typography.caption, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
                // A sibling keeps the scrubber and the open-player action separate in the accessibility tree.
                Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(start = 58.dp, end = 12.dp)) { MiniProgress(model) }
            }
            if (!compact) Heart(model, song)
            MiniTransport(model, compact)
            if (!compact) MuteButton(model)
            if (wide) VolumeSlider(model, Modifier.width(86.dp).volumeWheel(model))
            QueueButton(model)
            PlayerMenu(model, compact = compact)
        }
    }
}

@Composable
private fun MiniTransport(
    model: DesktopModel,
    compact: Boolean,
) {
    val player = model.player
    val state = controlState(player.state.collectAsState())
    Row(Modifier.background(tile, CircleShape), verticalAlignment = Alignment.CenterVertically) {
        if (!compact) Symbol(Icons.Rounded.SkipPrevious, desktopText("player.previous"), action = player::previous)
        Box(contentAlignment = Alignment.Center) {
            Symbol(if (state.playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, desktopText(if (state.playing) "player.pause" else "player.play"), action = player::toggle)
            if (state.buffering) CircularProgressIndicator(Modifier.size(32.dp), strokeWidth = 2.dp)
        }
        Symbol(Icons.Rounded.SkipNext, desktopText("player.upcoming"), action = player::next)
    }
}

@Composable
internal fun QueueButton(
    model: DesktopModel,
    floating: Boolean = false,
) {
    Symbol(Icons.AutoMirrored.Rounded.QueueMusic, desktopText("player.queue"), model.panel == Panel.Queue, floating = floating) {
        model.show(Panel.Queue.takeUnless { model.panel == it })
    }
}

@Composable
internal fun PlayerMenu(
    model: DesktopModel,
    floating: Boolean = false,
    compact: Boolean = false,
) {
    MoreMenu(floating) { close ->
        val state = controlState(model.player.state.collectAsState())
        val details =
            listOfNotNull(
                state.currentIndex?.let { desktopText("player.at").format(it + 1, state.queue.size) },
                model.active?.format?.takeIf { it.isNotBlank() },
            )
        if (details.isNotEmpty()) Hint(details.joinToString(" · "), Modifier.padding(horizontal = 16.dp, vertical = 10.dp))
        if (compact) {
            MenuAction(desktopText("player.previous"), Icons.Rounded.SkipPrevious, close, model.player::previous)
            MenuAction(desktopText(if (model.options.muted) "audio.restore" else "audio.mute"), Icons.AutoMirrored.Rounded.VolumeMute, close, model::toggleMute)
        }
        if (!model.immersive) {
            MenuAction(desktopText("player.open"), Icons.Rounded.OpenInFull, close) { model.showPlayer(true) }
            MenuAction(desktopText("player.panel"), Icons.Rounded.Lyrics, close) { model.show(Panel.Lyrics.takeUnless { model.panel == it }) }
        }
        MenuAction(desktopText(if (model.desktopLyrics) "floating.close" else "floating.open"), Icons.Rounded.Subtitles, close) {
            model.showDesktopLyrics(!model.desktopLyrics)
        }
        MenuAction(desktopText("floating.mini"), Icons.Rounded.PictureInPictureAlt, close) { model.showMini(true) }
        MenuAction(desktopText("table.locate"), Icons.Rounded.MyLocation, close, model::locateSong)
        MenuAction(desktopText("handoff.title"), Icons.Rounded.Devices, close, model::openHandoff)
        if (!model.immersive) {
            Divider(color = edge)
            ModeChoices(model, PlayMode.from(state.shuffle, state.repeat), close)
        }
    }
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
    compact: Boolean = false,
) {
    val player = model.player
    val state = controlState(player.state.collectAsState())
    val source = remember { MutableInteractionSource() }
    val size =
        if (mini) {
            48.dp
        } else if (compact) {
            64.dp
        } else {
            80.dp
        }
    Row(
        if (mini) Modifier else Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = if (mini) Arrangement.Start else Arrangement.SpaceBetween,
    ) {
        if (!mini) model.active?.let { Heart(model, it) }
        Symbol(Icons.Rounded.SkipPrevious, desktopText("player.previous"), action = player::previous)
        IconButton(
            onClick = {
                when {
                    state.id != null -> player.toggle()
                    model.data.songs.isNotEmpty() -> player.play(model.data.songs)
                    else -> model.notice = desktopText("player.choose")
                }
            },
            Modifier
                .size(size)
                .pointerHoverIcon(PointerIcon.Hand)
                .buttonFeedback(source)
                .background(accent, CircleShape)
                .focusRing(source, inverse = true),
            interactionSource = source,
        ) {
            when {
                state.buffering -> CircularProgressIndicator(Modifier.size(22.dp), ink, 2.dp)
                state.playing -> Icon(Icons.Rounded.Pause, desktopText("player.pause"), Modifier.size(size * .52f), tint = ink)
                else -> Icon(Icons.Rounded.PlayArrow, desktopText("player.play"), Modifier.size(size * .52f), tint = ink)
            }
        }
        Symbol(Icons.Rounded.SkipNext, desktopText("player.upcoming"), action = player::next)
        if (!mini) QueueButton(model)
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
        if (showing == Panel.Queue) {
            QueuePanel(model, overlay)
            overlay?.End()
            return@Column
        }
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
        Spacer(Modifier.height(8.dp))
        if (showing == Panel.Assistant) {
            AssistantPanel(model)
        } else {
            LaunchedEffect(overlay) { overlay?.close?.requestFocus() }
            LyricsView(model, Modifier.fillMaxWidth().weight(1f), large = false)
        }
        overlay?.End()
    }
}
