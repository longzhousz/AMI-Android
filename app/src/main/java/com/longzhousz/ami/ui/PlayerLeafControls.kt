package com.longzhousz.ami.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.longzhousz.ami.R
import com.longzhousz.ami.core.LyricLine
import com.longzhousz.ami.core.Song
import com.longzhousz.ami.core.experience.ExperienceComponent
import com.longzhousz.ami.core.experience.PlayerLeaf
import com.longzhousz.ami.playback.PlayMode
import com.longzhousz.ami.playback.PlaybackState

@Composable
internal fun PlayerFavorite(
    song: Song,
    actions: PlayerActions,
    modifier: Modifier = Modifier,
) {
    ActionIcon(
        if (song.favorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
        if (song.favorite) stringResource(R.string.player_unlike) else stringResource(R.string.player_like),
        actions.favorite,
        tint = if (song.favorite) FavoriteRed else Color.White.copy(alpha = .55f),
        enabled = actions.canFavorite,
        modifier = modifier,
        glass = false,
    )
}

@Composable
internal fun PlayerTransportControl(
    type: String,
    playback: PlaybackState,
    actions: PlayerActions,
    skipSize: Dp,
    playSize: Dp,
    modifier: Modifier = Modifier,
) {
    when (type) {
        "player_mode" -> {
            PlayerModeControl(actions.external, PlayMode.from(playback.shuffle, playback.repeat), actions.mode, modifier)
        }

        "player_previous" -> {
            TransportButton(
                Icons.Rounded.SkipPrevious,
                stringResource(R.string.player_previous),
                actions.previous,
                modifier,
                enabled = actions.canPrevious,
                size = skipSize,
                iconSize = 34.dp,
            )
        }

        "player_play" -> {
            TransportButton(
                if (playback.playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                if (playback.playing) stringResource(R.string.player_pause) else stringResource(R.string.player_play),
                actions.toggle,
                modifier = modifier,
                enabled = actions.canToggle,
                primary = true,
                size = playSize,
                iconSize = 40.dp,
            )
        }

        "player_next" -> {
            TransportButton(
                Icons.Rounded.SkipNext,
                stringResource(R.string.player_next),
                actions.next,
                modifier,
                enabled = actions.canNext,
                size = skipSize,
                iconSize = 34.dp,
            )
        }

        "player_queue" -> {
            TransportButton(
                if (actions.external) Icons.AutoMirrored.Rounded.OpenInNew else Icons.AutoMirrored.Rounded.QueueMusic,
                if (actions.external) stringResource(R.string.player_open_netease) else stringResource(R.string.player_queue),
                actions.queue,
                modifier,
                tint = Color.White.copy(alpha = .65f),
            )
        }
    }
}

@Composable
internal fun PlayerLeafContent(
    leaf: PlayerLeaf,
    component: ExperienceComponent,
    song: Song,
    playback: PlaybackState,
    actions: PlayerActions,
    duration: Long,
    position: () -> Long,
    previewLines: List<LyricLine>,
    modifier: Modifier,
    onSelect: (() -> Unit)?,
    onLyrics: (() -> Unit)?,
    translating: Boolean,
    translated: Boolean,
    showTranslation: Boolean,
    onTranslation: () -> Unit,
    onChooseTranslation: (Boolean) -> Unit,
) {
    when (leaf) {
        PlayerLeaf.Title, PlayerLeaf.Artist -> {
            val title = leaf == PlayerLeaf.Title
            val emphasized =
                when (component.properties["emphasis"]) {
                    "quiet" -> false
                    "strong" -> true
                    else -> title
                }
            Text(
                if (title) song.title else song.artist,
                modifier.then(if (title) Modifier.semantics { heading() } else Modifier),
                style = if (emphasized) MaterialTheme.typography.titleLarge else MaterialTheme.typography.bodyMedium,
                color =
                    when {
                        emphasized -> MaterialTheme.colorScheme.onSurface
                        title -> MaterialTheme.colorScheme.onSurfaceVariant
                        else -> MaterialTheme.colorScheme.artworkSupportingText
                    },
            )
        }

        PlayerLeaf.Timeline -> {
            PlayerTimeline(song.id, duration, playback.buffering, position, actions.seek, modifier, actions.canSeek, previewLines, playback.currentIndex)
        }

        PlayerLeaf.Favorite -> {
            if (!actions.external) PlayerFavorite(song, actions, modifier)
        }

        PlayerLeaf.LyricsJump -> {
            if (onLyrics != null) ActionIcon(Icons.Rounded.Lyrics, stringResource(R.string.experience_player_show_lyrics), onLyrics, modifier = modifier, glass = false)
        }

        PlayerLeaf.Translation -> {
            TranslationControl(song, translating, translated, showTranslation, onTranslation, onChooseTranslation, onSelect)
        }

        PlayerLeaf.Previous, PlayerLeaf.Play, PlayerLeaf.Next, PlayerLeaf.Mode, PlayerLeaf.Queue -> {
            PlayerTransportControl(leaf.shellControl, playback, actions, 48.dp, 72.dp, modifier)
        }
    }
}
