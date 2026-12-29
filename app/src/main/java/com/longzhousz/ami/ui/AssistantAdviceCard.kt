package com.longzhousz.ami.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.longzhousz.ami.AdviceOptions
import com.longzhousz.ami.CHOOSE_RECENT
import com.longzhousz.ami.CardSource
import com.longzhousz.ami.EDIT_SUGGESTIONS
import com.longzhousz.ami.NEW_SUGGESTIONS
import com.longzhousz.ami.R
import com.longzhousz.ami.core.SuggestedSong

@Composable
internal fun AssistantAdviceCard(
    options: AdviceOptions,
    enabled: Boolean,
    reply: ((String) -> Unit)?,
) {
    val guide = options.guide
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    var selected by rememberSaveable { mutableIntStateOf(0) }
    val source = options.sources.getOrNull(selected)
    Column(
        Modifier
            .fillMaxWidth()
            .background(colors.surfaceContainerHigh.copy(alpha = .72f), RoundedCornerShape(20.dp))
            .padding(16.dp)
            .testTag("assistant-advice-card"),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(Icons.Rounded.AutoAwesome, null, Modifier.size(20.dp))
            Text(stringResource(R.string.assistant_advice_title), Modifier.semantics { heading() }, style = type.titleMedium)
        }
        guide.question?.let { Text(it, style = type.bodyLarge) }
        if (reply != null) ReferenceChoices(options, enabled, reply)
        if (guide.songs.isNotEmpty()) {
            Text(stringResource(R.string.assistant_advice_hint), style = type.bodySmall, color = colors.onSurfaceVariant)
            if (reply != null && options.sources.size > 1) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    options.sources.forEachIndexed { index, entry ->
                        FilterChip(
                            selected = index == selected,
                            onClick = { selected = index },
                            enabled = enabled,
                            label = { Text(entry.name) },
                        )
                    }
                }
            }
            guide.songs.forEachIndexed { index, item ->
                HorizontalDivider(color = colors.outlineVariant)
                AdviceRow(index, item, source, enabled, reply)
            }
        }
        if (reply != null) {
            if (guide.songs.isNotEmpty()) {
                Text(stringResource(R.string.assistant_advice_another_hint), style = type.bodySmall, color = colors.onSurfaceVariant)
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (guide.songs.isNotEmpty()) {
                    SuggestionChip(
                        onClick = { reply(NEW_SUGGESTIONS) },
                        enabled = enabled,
                        label = { Text(NEW_SUGGESTIONS) },
                        icon = { Icon(Icons.Rounded.Refresh, null, Modifier.size(18.dp)) },
                    )
                }
                SuggestionChip(
                    onClick = { reply(EDIT_SUGGESTIONS) },
                    enabled = enabled,
                    label = { Text(EDIT_SUGGESTIONS) },
                    icon = { Icon(Icons.Rounded.Edit, null, Modifier.size(18.dp)) },
                )
            }
        }
    }
}

@Composable
private fun ReferenceChoices(
    options: AdviceOptions,
    enabled: Boolean,
    reply: (String) -> Unit,
) {
    if (options.guide.canPickRecent) {
        SuggestionChip(onClick = { reply(CHOOSE_RECENT) }, label = { Text(CHOOSE_RECENT) }, enabled = enabled)
    }
    options.guide.references.forEachIndexed { index, choice ->
        OutlinedButton(onClick = { reply(options.referenceCommand(index)) }, enabled = enabled, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
            Text(stringResource(R.string.assistant_advice_reference, choice.title, choice.artist), maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun AdviceRow(
    index: Int,
    item: SuggestedSong,
    source: CardSource?,
    enabled: Boolean,
    reply: ((String) -> Unit)?,
) {
    val type = MaterialTheme.typography
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Text(stringResource(R.string.experience_search_track, index + 1, item.title), maxLines = 2, overflow = TextOverflow.Ellipsis, style = type.titleSmall)
        Text(item.artist, style = type.labelLarge, color = muted)
        SelectionContainer { Text(item.reason, style = type.bodyMedium) }
        if (reply != null && source != null) {
            val label = stringResource(R.string.assistant_advice_search_label, source.name, item.artist, item.title)
            TextButton(
                enabled = enabled,
                onClick = { reply(source.command(index)) },
                modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = label },
            ) {
                Icon(Icons.Rounded.Search, null, Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.assistant_advice_search, source.name))
            }
        }
    }
}
