package com.longzhousz.ami.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.longzhousz.ami.CardSource
import com.longzhousz.ami.R
import com.longzhousz.ami.core.ListeningBrief
import com.longzhousz.ami.core.ListeningEntry
import com.longzhousz.ami.core.rankLookup
import com.longzhousz.ami.followUps

@Composable
internal fun AssistantListeningCard(
    brief: ListeningBrief,
    sources: List<CardSource>,
    enabled: Boolean,
    reply: ((String) -> Unit)?,
) {
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    Column(
        Modifier
            .fillMaxWidth()
            .background(colors.surfaceContainerHigh.copy(alpha = .72f), RoundedCornerShape(20.dp))
            .padding(16.dp)
            .testTag("assistant-listening-card"),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Icon(Icons.Rounded.GraphicEq, null, Modifier.size(18.dp))
            Text(brief.title, Modifier.semantics { heading() }, style = type.labelLarge)
        }
        Text(brief.dates.selected.label, style = type.bodySmall, color = colors.onSurfaceVariant)
        SelectionContainer {
            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text(brief.headline, style = type.titleLarge, fontWeight = FontWeight.SemiBold)
                for (line in brief.explanation) Text(line, style = type.bodyMedium)
            }
        }
        if (brief.ranking.isNotEmpty()) {
            HorizontalDivider(color = colors.outlineVariant)
            Text(brief.rankingLabel, style = type.labelMedium, color = colors.onSurfaceVariant)
            ListeningRanks(brief, sources, enabled, reply)
        }
        brief.caution?.let { Text(it, style = type.bodySmall, color = colors.onSurfaceVariant) }
        if (reply != null) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (text in brief.question.followUps) {
                    SuggestionChip(
                        onClick = { reply(text) },
                        enabled = enabled,
                        label = { Text(text) },
                        modifier = Modifier.heightIn(min = 48.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun ListeningRanks(
    brief: ListeningBrief,
    sources: List<CardSource>,
    enabled: Boolean,
    reply: ((String) -> Unit)?,
) {
    val choices =
        remember(brief, sources) {
            brief.ranking.indices.map { index -> sources.filter { brief.rankLookup(index, it.id) != null } }
        }
    var expanded by rememberSaveable { mutableIntStateOf(-1) }
    if (reply != null && choices.any { it.isNotEmpty() }) {
        Text(stringResource(R.string.assistant_rank_privacy), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    brief.ranking.forEachIndexed { index, entry ->
        val available = choices[index]
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) { ListeningRow(index + 1, entry, brief.figures.totalMillis) }
            if (reply != null && available.isNotEmpty()) {
                IconButton(
                    onClick = { expanded = if (expanded == index) -1 else index },
                    enabled = enabled,
                    modifier = Modifier.size(48.dp).semantics { selected = expanded == index },
                ) {
                    Icon(Icons.Rounded.Search, stringResource(R.string.assistant_rank_choices, index + 1, entry.title), Modifier.size(20.dp))
                }
            }
        }
        if (reply != null && available.isNotEmpty()) {
            GlassDisclosure(expanded == index) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (source in available) {
                        SuggestionChip(
                            onClick = { reply(source.rankCommand(index)) },
                            enabled = enabled && expanded == index,
                            label = { Text(stringResource(R.string.assistant_rank_search, source.name)) },
                            modifier = Modifier.heightIn(min = 48.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ListeningRow(
    number: Int,
    entry: ListeningEntry,
    total: Long,
) {
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(number.toString(), style = type.labelMedium, color = colors.onSurfaceVariant)
            Column(Modifier.weight(1f)) {
                Text(entry.title, style = type.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (entry.credit.isNotBlank()) Text(entry.credit, style = type.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis, color = colors.onSurfaceVariant)
            }
            Column(Modifier.widthIn(max = 96.dp), horizontalAlignment = Alignment.End) {
                Text(entry.timeLabel, style = type.labelMedium)
                Text(entry.shareLabel(total), style = type.labelMedium, color = colors.onSurfaceVariant)
            }
        }
        Box(Modifier.fillMaxWidth().height(3.dp).background(colors.outlineVariant, RoundedCornerShape(2.dp))) {
            Box(Modifier.fillMaxWidth(entry.shareOf(total)).fillMaxHeight().background(colors.onSurface, RoundedCornerShape(2.dp)))
        }
    }
}
