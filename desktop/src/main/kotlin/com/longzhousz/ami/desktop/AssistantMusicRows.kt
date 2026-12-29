package com.longzhousz.ami.desktop

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.Icon
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Text
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.automirrored.rounded.PlaylistPlay
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.longzhousz.ami.core.durationLabel

@Composable
internal fun AssistantMusicRows(
    assistant: Assistant,
    page: MusicPage,
) {
    val turn = assistant.generation

    fun choose(text: String) = assistant.onTurn(turn) { chooseMusic(page, text) }
    if (page.parent != null) {
        Action(desktopText(page.parent.backLabel), Icons.AutoMirrored.Rounded.ArrowBack) {
            assistant.onTurn(turn) { backToCard(page) }
        }
    }
    if (page.albums != null) {
        Action(desktopText("music.back"), Icons.AutoMirrored.Rounded.ArrowBack) { choose("返回专辑结果") }
    }
    Label(desktopText("music.title").format(page.sourceLabel(), page.request.query), color = accent, bold = true)
    Hint(assistant.reply.ifEmpty { desktopText(if (page.request.album) "music.albumHint" else "music.version") })
    for (index in page.offset until page.end) {
        val hit = page.matches.items[index]
        val number = index + 1
        val track = hit as? MusicHit.Track
        val playable = track?.available != false
        val label = desktopText(if (track == null) "music.open" else "chat.play").format(number)
        Row(
            Modifier.resultRow(false, label, enabled = playable) { choose(if (track == null) "打开第${number}张" else "播放第${number}首") },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Label(number.toString(), Modifier.widthIn(min = 30.dp), subtle)
            MusicArt(hit)
            Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                Label(hit.title, bold = true)
                Text(hit.subtitle(), style = MaterialTheme.typography.caption, color = subtle, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            when {
                !playable -> {
                    Hint(desktopText("music.locked"))
                }

                track == null -> {
                    Icon(Icons.Rounded.ChevronRight, null, Modifier.size(22.dp), accent)
                }

                page.catalog is MusicCatalog.Local -> {
                    MoreMenu(floating = false, icon = Icons.Rounded.MoreVert, label = desktopText("library.more") + " · " + track.title) { close ->
                        MenuAction(desktopText("queue.next"), Icons.AutoMirrored.Rounded.PlaylistPlay, close) { choose("第${number}首排到下一首") }
                        MenuAction(desktopText("queue.add"), Icons.AutoMirrored.Rounded.PlaylistAdd, close) { choose("第${number}首加入队尾") }
                    }
                }

                else -> {
                    Icon(Icons.Rounded.PlayArrow, null, Modifier.size(22.dp), accent)
                }
            }
        }
    }
    if (page.matches.limited) Hint(desktopText("music.limited"))
}

@Composable
private fun MusicArt(hit: MusicHit) {
    val modifier = Modifier.size(44.dp).clip(RoundedCornerShape(8.dp))
    when (hit) {
        is MusicHit.Track -> Artwork(hit.song, modifier)
        is MusicHit.LocalAlbum -> Artwork(hit.album.songs.firstOrNull(), modifier)
        is MusicHit.OnlineAlbum -> ArtworkImage(playlistCover(hit.album.cover), hit.album.id.hashCode(), modifier)
    }
}

private fun MusicHit.subtitle(): String {
    val metadata =
        when (this) {
            is MusicHit.Track -> listOfNotNull(artist, song.album, song.duration.takeIf { it > 0 }?.let(::durationLabel))
            is MusicHit.LocalAlbum -> listOf(artist, desktopText("music.tracks").format(album.songs.size))
            is MusicHit.OnlineAlbum -> listOfNotNull(artist, album.count.takeIf { it > 0 }?.let { desktopText("music.tracks").format(it) })
        }
    return metadata.filter(String::isNotBlank).joinToString(" · ")
}
