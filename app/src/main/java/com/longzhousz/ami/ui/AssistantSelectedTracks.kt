package com.longzhousz.ami.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.QueueMusic
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.longzhousz.ami.AmiViewModel
import com.longzhousz.ami.ChatSelectedTrack
import com.longzhousz.ami.ChatTrackAddResult
import com.longzhousz.ami.R
import com.longzhousz.ami.core.Song

@Composable
internal fun rememberAlbumChatAction(
    model: AmiViewModel,
    enabled: Boolean,
    accountSession: Long,
): ((Song) -> Unit)? {
    if (!enabled) return null
    val resources = LocalResources.current
    return remember(model, accountSession, resources) {
        { song ->
            val chat = model.experienceChat
            val message =
                when (chat.addTrack(accountSession, song)) {
                    ChatTrackAddResult.ADDED -> resources.getString(R.string.chat_tracks_added, chat.state.value.selectedTracks.size)
                    ChatTrackAddResult.ALREADY_ADDED -> resources.getString(R.string.chat_track_already_selected)
                    ChatTrackAddResult.LIMIT_REACHED -> resources.getString(R.string.chat_tracks_at_limit)
                    ChatTrackAddResult.UNAVAILABLE -> resources.getString(R.string.chat_track_unavailable)
                }
            model.showMessage(message)
        }
    }
}

@Composable
internal fun AssistantTrackSelectionButton(
    count: Int,
    compact: Boolean,
    onReview: (resumeTyping: Boolean) -> Unit,
) {
    val label = stringResource(R.string.chat_tracks_count, count)
    val ime = WindowInsets.ime
    val density = LocalDensity.current
    val keyboard = LocalSoftwareKeyboardController.current
    TextButton(
        {
            val typing = ime.getBottom(density) > 0
            keyboard?.hide()
            onReview(typing)
        },
        modifier = Modifier.heightIn(min = 48.dp).testTag("experience-review-tracks").semantics { contentDescription = label },
        contentPadding = PaddingValues(horizontal = 8.dp),
    ) {
        Icon(Icons.Rounded.QueueMusic, null, Modifier.size(20.dp))
        Spacer(Modifier.width(if (compact) 4.dp else 8.dp))
        Text(if (compact) count.toString() else label)
        if (!compact) Icon(Icons.Rounded.ExpandMore, null, Modifier.size(20.dp))
    }
}

@Composable
internal fun AssistantTrackReview(
    tracks: List<ChatSelectedTrack>,
    onEmpty: () -> Unit,
    onRemove: (String) -> Unit,
) {
    if (tracks.isEmpty()) {
        LaunchedEffect(Unit) { onEmpty() }
        return
    }
    LazyColumn(
        Modifier.fillMaxWidth().testTag("experience-track-review"),
        contentPadding = PaddingValues(vertical = 16.dp),
    ) {
        item(key = "selection-title") {
            Text(
                stringResource(R.string.chat_tracks_count, tracks.size),
                Modifier.padding(start = 4.dp, bottom = 8.dp).semantics { heading() },
                style = MaterialTheme.typography.titleLarge,
            )
        }
        itemsIndexed(tracks, key = { _, track -> track.songId }) { index, track ->
            val top = if (index == 0) 20.dp else 0.dp
            val bottom = if (index == tracks.lastIndex) 20.dp else 0.dp
            val shape = RoundedCornerShape(topStart = top, topEnd = top, bottomStart = bottom, bottomEnd = bottom)
            Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = .68f), shape).padding(horizontal = 10.dp)) {
                if (index > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = .55f))
                Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        (index + 1).toString(),
                        Modifier.background(MaterialTheme.colorScheme.secondaryContainer, CircleShape).padding(horizontal = 9.dp, vertical = 3.dp),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                    )
                    Spacer(Modifier.width(8.dp))
                    Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
                        Text(track.title, style = MaterialTheme.typography.titleSmall)
                        val source = stringResource(if (track.source == "netease") R.string.chat_track_source_netease else R.string.chat_track_source_local)
                        Text(
                            listOf(source, track.artist, track.album).filter(String::isNotBlank).joinToString(" · "),
                            Modifier.padding(top = 4.dp),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    ActionIcon(Icons.Rounded.Close, stringResource(R.string.chat_track_remove, index + 1, track.title), { onRemove(track.songId) }, glass = false)
                }
            }
        }
    }
}
