package com.longzhousz.ami.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Equalizer
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.FastForward
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Lyrics
import androidx.compose.material.icons.rounded.MyLocation
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.longzhousz.ami.DisplayedLyricTimes
import com.longzhousz.ami.DisplayedQueue
import com.longzhousz.ami.ExperienceChatHolder
import com.longzhousz.ami.ExperienceChatMessage
import com.longzhousz.ami.R
import com.longzhousz.ami.data.ExperienceChatCode

internal fun ExperienceChatHolder.fillPlaybackExample(
    accountSession: Long,
    text: String,
    onEditTerm: () -> Unit,
) {
    if (!state.value.canReplyToMessage(draft.value != null)) return
    if (text.startsWith("AI 选歌 ")) {
        val start = if (text.startsWith("AI 选歌 参考「")) text.length else "AI 选歌 ".length
        updateDraft(accountSession, text, start, text.length)
        if (draft.value?.accountSession == accountSession) onEditTerm()
        return
    }
    val opening = text.indexOfAny(charArrayOf('《', '「'))
    if (opening < 0) {
        updateDraft(accountSession, text, text.length, text.length)
    } else {
        // Focus the selected title or lyric fragment so typing replaces just the search term.
        updateDraft(accountSession, text, opening + 1, text.lastIndex)
        if (draft.value?.accountSession == accountSession) onEditTerm()
    }
}

/** Choosing an example always edits the draft. Sending remains a separate user action. */
@Composable
internal fun AssistantPlaybackExamples(
    initiallyExpanded: Boolean = false,
    modelReady: Boolean = false,
    similarDraft: String? = null,
    fillDraft: (String) -> Unit,
) {
    var expanded by remember(initiallyExpanded) { mutableStateOf(initiallyExpanded) }
    Column(Modifier.padding(start = 4.dp, top = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(stringResource(if (modelReady) R.string.assistant_model_examples else R.string.assistant_examples), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            ExampleChip(Icons.Rounded.Search, stringResource(R.string.assistant_example_search), fillDraft)
            if (modelReady) {
                ExampleChip(Icons.Rounded.AutoAwesome, stringResource(R.string.assistant_example_advice), fillDraft)
                if (similarDraft != null) {
                    ExampleChip(Icons.Rounded.Equalizer, similarDraft, fillDraft, stringResource(R.string.assistant_similar))
                }
            }
            ExampleChip(Icons.Rounded.Schedule, stringResource(R.string.assistant_example_listening), fillDraft)
            ExampleChip(Icons.Rounded.GraphicEq, stringResource(R.string.assistant_example_now), fillDraft)
            ExampleChip(Icons.AutoMirrored.Rounded.QueueMusic, stringResource(R.string.assistant_example_queue), fillDraft)
            ExampleChip(Icons.Rounded.Lyrics, stringResource(R.string.assistant_example_replay), fillDraft)
            SuggestionChip(
                onClick = { expanded = !expanded },
                label = { Text(stringResource(if (expanded) R.string.assistant_less_commands else R.string.assistant_more_commands)) },
                icon = {
                    val rotation by animateFloatAsState(if (expanded) 180f else 0f, tween(LocalAmiMotion.current.millis(220, 145)), label = "commands-arrow")
                    Icon(Icons.Rounded.ExpandMore, null, Modifier.size(18.dp).rotate(rotation))
                },
            )
        }
        GlassDisclosure(expanded) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                ExampleChip(Icons.Rounded.SkipPrevious, stringResource(R.string.assistant_example_previous), fillDraft)
                ExampleChip(Icons.Rounded.SkipNext, stringResource(R.string.assistant_example_next), fillDraft)
                ExampleChip(Icons.Rounded.FastForward, stringResource(R.string.player_fast_forward, 15), fillDraft)
                ExampleChip(Icons.Rounded.GraphicEq, stringResource(R.string.player_quality), fillDraft)
                ExampleChip(Icons.Rounded.Schedule, stringResource(R.string.queue_time), fillDraft)
                ExampleChip(Icons.Rounded.FavoriteBorder, stringResource(R.string.assistant_example_heart), fillDraft)
                ExampleChip(Icons.AutoMirrored.Rounded.QueueMusic, stringResource(R.string.assistant_example_queue_search), fillDraft)
                ExampleChip(Icons.Rounded.Lyrics, stringResource(R.string.assistant_example_lyric_search), fillDraft)
                ExampleChip(Icons.AutoMirrored.Rounded.Undo, stringResource(R.string.assistant_example_undo), fillDraft)
            }
        }
    }
}

@Composable
private fun ExampleChip(
    image: ImageVector,
    text: String,
    fillDraft: (String) -> Unit,
    label: String = text,
) {
    SuggestionChip(
        onClick = { fillDraft(text) },
        label = { Text(label) },
        icon = { Icon(image, null, Modifier.size(18.dp)) },
    )
}

internal fun ExperienceChatMessage.offersPlaybackExamples(): Boolean = code == "playback_help" || code == ExperienceChatCode.MISSING_KEY

internal fun ExperienceChatMessage.hasPlaybackChoices(): Boolean =
    when (playbackPage) {
        is DisplayedQueue -> code == "queue_list" || code == "queue_first_page" || code == "queue_page_unavailable"
        is DisplayedLyricTimes -> code == "lyric_positions" || code == "lyric_first_page"
        null -> false
    }

/** Only the latest answer has live controls. Earlier answers stay readable as conversation history. */
@Composable
internal fun AssistantPlaybackChoices(
    message: ExperienceChatMessage,
    enabled: Boolean,
    onReply: (String) -> Unit,
) {
    val page = checkNotNull(message.playbackPage)
    val lyrics = page is DisplayedLyricTimes
    Text(
        stringResource(if (lyrics) R.string.player_lyric_matches else R.string.player_queue),
        Modifier.padding(horizontal = 8.dp, vertical = 4.dp).semantics { heading() },
        style = MaterialTheme.typography.titleSmall,
    )
    if (page is DisplayedQueue && page.tracks.isEmpty()) {
        Text(stringResource(R.string.queue_page_unavailable), Modifier.padding(8.dp), style = MaterialTheme.typography.bodyMedium)
    }
    when (page) {
        is DisplayedQueue -> for (track in page.tracks) {
            val request = stringResource(R.string.assistant_queue_play, track.number.toString())
            PlaybackChoice(
                stringResource(R.string.experience_search_track, track.number, track.title),
                request,
                if (track.current) Icons.Rounded.Equalizer else Icons.Rounded.PlayArrow,
                "assistant-queue-" + track.number,
                enabled,
                subtitle = track.subtitle,
                current = track.current,
            ) { onReply(request) }
        }

        is DisplayedLyricTimes -> for (index in page.positions.indices) {
            val occurrence = page.offset + index + 1
            val request = stringResource(R.string.assistant_lyric_seek, occurrence.toString(), page.query)
            PlaybackChoice(
                page.label(index),
                request,
                Icons.Rounded.MyLocation,
                "assistant-lyric-" + occurrence,
                enabled,
            ) { onReply(request) }
        }
    }
    if (page.previousOffset == null && page.nextOffset == null) return
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = if (page.previousOffset == null) Arrangement.End else Arrangement.SpaceBetween) {
        if (page.previousOffset != null) {
            val previous = stringResource(if (lyrics) R.string.assistant_lyric_previous else R.string.assistant_queue_previous)
            TextButton({ onReply(previous) }, enabled = enabled) { Text(previous) }
        }
        if (page.nextOffset != null) {
            val next = stringResource(if (lyrics) R.string.assistant_lyric_next else R.string.assistant_queue_next)
            TextButton({ onReply(next) }, enabled = enabled) { Text(next) }
        }
    }
}

@Composable
internal fun PlaybackChoice(
    label: String,
    request: String,
    icon: ImageVector,
    tag: String,
    enabled: Boolean,
    subtitle: String = "",
    subtitleLines: Int = 1,
    current: Boolean = false,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier
            .fillMaxWidth()
            .testTag(tag)
            .clip(RoundedCornerShape(14.dp))
            .then(if (current) Modifier.background(colors.primaryContainer.copy(alpha = .7f)).semantics { selected = true } else Modifier)
            .clickable(enabled, request, Role.Button, onClick = onClick)
            .heightIn(min = 48.dp)
            .padding(8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                label,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = if (current) colors.onPrimaryContainer else colors.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (subtitle.isNotEmpty()) {
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant, maxLines = subtitleLines, overflow = TextOverflow.Ellipsis)
            }
        }
        Icon(icon, null, Modifier.size(20.dp), tint = colors.primary.copy(alpha = if (enabled) 1f else .38f))
    }
}
