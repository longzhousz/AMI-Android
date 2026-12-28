package com.longzhousz.ami.desktop

import androidx.compose.animation.*
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.longzhousz.ami.core.Song
import com.longzhousz.ami.playback.PlayMode

@Composable
internal fun Studio(model: DesktopModel) {
    val song = model.active ?: return
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val landscape = maxHeight < 558.dp && maxWidth >= 660.dp
        val split = maxWidth >= 830.dp && !landscape
        val margin = if (maxWidth >= 1024.dp) 56.dp else 24.dp
        var preference by remember { mutableStateOf<Boolean?>(null) }
        val lyrics = model.lyrics.isNotEmpty() && (preference ?: split)
        val short = maxHeight < 640.dp
        val showBoth = lyrics && split
        Column(Modifier.fillMaxSize()) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Symbol(Icons.Rounded.KeyboardArrowDown, desktopText("player.close"), floating = true) { model.showPlayer(false) }
                Spacer(Modifier.weight(1f))
                ModeMenu(model)
                PlayerMenu(model, floating = true)
                AssistantShortcut(model)
            }
            Row(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = margin)
                    .padding(bottom = if (short) 12.dp else 24.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(if (short) 24.dp else 48.dp, Alignment.CenterHorizontally),
            ) {
                if (landscape) {
                    Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.Center) {
                        ArtworkOrLyrics(model, song, lyrics)
                    }
                }
                val width = if (landscape || showBoth) Modifier.weight(1f) else Modifier.widthIn(max = 480.dp).fillMaxWidth()
                Column(
                    width.fillMaxHeight(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    if (!landscape) {
                        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                            ArtworkOrLyrics(model, song, lyrics && !split)
                        }
                        Spacer(Modifier.height(if (short) 12.dp else 20.dp))
                    }
                    PlayerControls(model, song, lyrics, short) { preference = !lyrics }
                }
                if (showBoth) {
                    LyricsView(model, Modifier.weight(1.12f).fillMaxHeight(), large = true)
                }
            }
        }
    }
}

@Composable
private fun ModeMenu(model: DesktopModel) {
    val state = controlState(model.player.state.collectAsState())
    val mode = PlayMode.from(state.shuffle, state.repeat)
    MoreMenu(icon = Icons.Rounded.Tune, label = desktopText("player.mode") + " · " + mode.label) { close ->
        ModeChoices(model, mode, close)
    }
}

@Composable
internal fun ModeChoices(
    model: DesktopModel,
    mode: PlayMode,
    close: () -> Unit,
) {
    for (choice in PlayMode.entries) {
        val icon =
            when {
                mode == choice -> Icons.Rounded.Check
                choice == PlayMode.Shuffle -> Icons.Rounded.Shuffle
                choice == PlayMode.Loop -> Icons.Rounded.Repeat
                else -> Icons.Rounded.RepeatOne
            }
        MenuAction(choice.label, icon, close) { model.player.mode(choice) }
    }
}

@Composable
private fun ArtworkOrLyrics(
    model: DesktopModel,
    song: Song,
    lyrics: Boolean,
) {
    Crossfade(lyrics, Modifier.fillMaxSize(), animationSpec = tween(220)) { showing ->
        if (showing) {
            LyricsView(model, Modifier.fillMaxSize(), large = true)
        } else {
            val playback = model.player.state.collectAsState()
            val playing by remember(playback) { derivedStateOf { playback.value.playing } }
            val scale = animateFloatAsState(if (playing) 1f else .965f, spring(.8f, 140f))
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                AnimatedContent(
                    song,
                    contentKey = { it.id to it.lyricsVersion },
                    transitionSpec = { (fadeIn(tween(360)) + scaleIn(initialScale = .95f)) togetherWith fadeOut(tween(190)) },
                    modifier =
                        Modifier
                            .aspectRatio(1f)
                            .graphicsLayer {
                                scaleX = scale.value
                                scaleY = scaleX
                            }.shadow(18.dp),
                ) { track -> Artwork(track, Modifier.fillMaxSize(), 0.dp, thumbnail = false) }
            }
        }
    }
}

@Composable
private fun PlayerControls(
    model: DesktopModel,
    song: Song,
    lyrics: Boolean,
    short: Boolean,
    toggleLyrics: () -> Unit,
) {
    Column(
        Modifier.widthIn(max = 480.dp).fillMaxWidth().verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            ExpandableTitle(song.title)
            val artist = listOf(song.artist, song.album).filter(String::isNotBlank).distinct().joinToString(" · ")
            Text(artist, style = MaterialTheme.typography.body1, color = subtle, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.height(if (short) 4.dp else 12.dp))
        Progress(model, expanded = !short)
        Spacer(Modifier.height(if (short) 4.dp else 12.dp))
        Transport(model, compact = short)
        Spacer(Modifier.height(if (short) 8.dp else 20.dp))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Row(Modifier.width(148.dp).volumeWheel(model), verticalAlignment = Alignment.CenterVertically) {
                MuteButton(model)
                VolumeSlider(model, Modifier.weight(1f))
            }
            if (model.lyrics.isNotEmpty()) {
                Row(Modifier.floatingGlass(), verticalAlignment = Alignment.CenterVertically) {
                    TranslationButton(model, compact = true, lyricsVisible = lyrics) { if (!lyrics) toggleLyrics() }
                    Symbol(
                        Icons.Rounded.Lyrics,
                        desktopText(if (lyrics) "player.hideLyrics" else "player.switch"),
                        selected = lyrics,
                        action = toggleLyrics,
                    )
                }
            }
        }
    }
}
