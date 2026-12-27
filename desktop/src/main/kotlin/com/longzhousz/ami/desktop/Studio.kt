package com.longzhousz.ami.desktop

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.longzhousz.ami.core.Song

@Composable
internal fun Studio(model: DesktopModel) {
    val song = model.active ?: return
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val available = maxWidth
        val compact = available < 730.dp || maxHeight < 385.dp
        var lyricsOnly by remember { mutableStateOf(true) }
        val showLyrics = lyricsOnly && model.lyrics.isNotEmpty()
        val lyricsHeader = compact && showLyrics
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Symbol(Icons.Rounded.KeyboardArrowDown, desktopText("player.close")) { model.showPlayer(false) }
                if (lyricsHeader) {
                    Artwork(song, Modifier.padding(horizontal = 10.dp).size(40.dp), 8.dp)
                    TrackTitle(song, Modifier.weight(1f))
                    Heart(model, song)
                    PositionInQueue(model)
                    Spacer(Modifier.width(8.dp))
                } else {
                    Text(desktopText("player.title"), Modifier.padding(start = 10.dp), fontSize = 17.sp, fontWeight = FontWeight.Bold)
                    PositionInQueue(model)
                    Spacer(Modifier.weight(1f))
                }
                if (compact && model.lyrics.isNotEmpty()) {
                    Symbol(
                        if (lyricsOnly) Icons.Rounded.Album else Icons.Rounded.Lyrics,
                        desktopText(if (lyricsOnly) "player.art" else "player.switch"),
                    ) { lyricsOnly = !lyricsOnly }
                }
                Symbol(Icons.Rounded.Devices, desktopText("handoff.shortcut"), action = model::openHandoff)
                Action(desktopText("player.assistant"), Icons.Rounded.AutoAwesome, model.panel == Panel.Assistant) {
                    model.show(Panel.Assistant.takeUnless { model.panel == it })
                }
            }
            Row(
                Modifier.fillMaxWidth().weight(1f).padding(horizontal = if (compact) 10.dp else minOf(52.dp, available * .045f)),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (!lyricsHeader) {
                    AlbumHero(model, song, Modifier.weight(.94f).fillMaxHeight())
                }
                if (!compact) Spacer(Modifier.width(available * .065f))
                if (!compact || showLyrics) {
                    LyricsView(model, Modifier.weight(1.06f).fillMaxHeight(), large = true)
                }
            }
        }
    }
}

@Composable
private fun PositionInQueue(model: DesktopModel) {
    val playback = model.player.state.collectAsState()
    val position by remember(playback) {
        derivedStateOf {
            val state = playback.value
            state.currentIndex?.let { desktopText("player.at").format(it + 1, state.queue.size) }
        }
    }
    position?.let {
        Label(
            it,
            Modifier
                .padding(start = 14.dp)
                .glass(CircleShape)
                .clickable { model.show(Panel.Queue) }
                .padding(12.dp, 4.dp),
            subtle,
        )
    }
}

@Composable
private fun AlbumHero(
    model: DesktopModel,
    song: Song,
    modifier: Modifier,
) {
    val playback = model.player.state.collectAsState()
    val playing by remember(playback) { derivedStateOf { playback.value.playing } }
    val scale = animateFloatAsState(if (playing) 1f else .95f, spring(.8f, 140f))
    BoxWithConstraints(modifier, contentAlignment = Alignment.Center) {
        val diameter = minOf(maxWidth, 560.dp, (maxHeight - 110.dp).coerceAtLeast(80.dp))
        val detailsWidth = maxOf(diameter, minOf(maxWidth, 300.dp))
        Column(Modifier.width(detailsWidth), horizontalAlignment = Alignment.CenterHorizontally) {
            AnimatedContent(
                song,
                contentKey = { it.id to it.lyricsVersion },
                transitionSpec = { (fadeIn(tween(360)) + scaleIn(initialScale = .95f)) togetherWith fadeOut(tween(190)) },
                modifier =
                    Modifier
                        .size(diameter)
                        .graphicsLayer {
                            scaleX = scale.value
                            scaleY = scale.value
                        }.shadow(32.dp, RoundedCornerShape(26.dp)),
            ) { track -> Artwork(track, Modifier.fillMaxSize(), 26.dp) }
            Spacer(Modifier.height(18.dp))
            Row(Modifier.fillMaxWidth().padding(horizontal = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(song.title, fontSize = if (diameter > 310.dp) 26.sp else 20.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Label(listOf(song.artist, song.album).filter(String::isNotBlank).distinct().joinToString("  ·  "), color = Color.White.copy(.78f))
                }
                if (diameter > 300.dp && song.format.isNotBlank()) {
                    Text(song.format, Modifier.padding(start = 10.dp).glass(RoundedCornerShape(7.dp)).padding(8.dp, 4.dp), fontSize = 11.sp, maxLines = 1)
                }
                Heart(model, song)
            }
        }
    }
}
