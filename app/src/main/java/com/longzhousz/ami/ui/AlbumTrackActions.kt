package com.longzhousz.ami.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChatBubbleOutline
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.PlaylistRemove
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.res.stringResource
import com.longzhousz.ami.R
import com.longzhousz.ami.core.Song

internal val LocalAddSongToChat = staticCompositionLocalOf<((Song) -> Unit)?> { null }

internal class QueueRowActions(
    val revision: Long,
    val currentIndex: Int?,
    val playNext: (() -> Unit)?,
    val remove: (() -> Unit)?,
)

@Composable
internal fun TrackOptionsMenu(
    expanded: Boolean,
    onDismiss: () -> Unit,
    song: Song,
    onFavorite: (() -> Unit)?,
    favoriteEnabled: Boolean,
    onRemove: (() -> Unit)?,
    onAddToChat: ((Song) -> Unit)?,
    kind: GlassMenuKind = GlassMenuKind.Action,
    onReopen: (() -> Unit)? = null,
    queue: QueueRowActions? = null,
    trigger: @Composable () -> Unit,
) {
    GlassDropdownMenu(expanded, onDismiss, kind = kind, onReopen = onReopen, trigger = trigger) {
        if (queue?.playNext != null) {
            DropdownMenuItem(
                { Text(stringResource(R.string.queue_play_next)) },
                {
                    onDismiss()
                    queue.playNext.invoke()
                },
                leadingIcon = { Icon(Icons.Rounded.SkipNext, null) },
            )
        }
        if (onAddToChat != null) {
            DropdownMenuItem(
                { Text(stringResource(R.string.album_song_add_to_chat)) },
                {
                    onDismiss()
                    onAddToChat(song)
                },
                leadingIcon = { Icon(Icons.Rounded.ChatBubbleOutline, null) },
            )
        }
        if (onFavorite != null) {
            DropdownMenuItem(
                { Text(stringResource(if (song.favorite) R.string.player_unlike else R.string.player_like)) },
                {
                    onDismiss()
                    onFavorite()
                },
                enabled = favoriteEnabled,
                leadingIcon = {
                    Icon(
                        if (song.favorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                        null,
                        tint = if (song.favorite && favoriteEnabled) FavoriteRed else LocalContentColor.current,
                    )
                },
            )
        }
        if (onRemove != null) {
            DropdownMenuItem(
                { Text(stringResource(R.string.album_song_remove)) },
                {
                    onDismiss()
                    onRemove()
                },
                leadingIcon = { Icon(Icons.Rounded.PlaylistRemove, null) },
            )
        }
        if (queue?.remove != null) {
            DropdownMenuItem(
                { Text(stringResource(R.string.queue_remove)) },
                {
                    onDismiss()
                    queue.remove.invoke()
                },
                leadingIcon = { Icon(Icons.Rounded.PlaylistRemove, null) },
            )
        }
    }
}
