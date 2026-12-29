package com.longzhousz.ami.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Search
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.longzhousz.ami.MusicSource
import com.longzhousz.ami.core.ListeningBrief
import com.longzhousz.ami.core.rankLookup
import com.longzhousz.ami.followUps

@Composable
internal fun AssistantListening(
    model: DesktopModel,
    brief: ListeningBrief,
    turn: Long,
) {
    val assistant = model.assistant
    val type = MaterialTheme.typography
    val source = model.activeSource
    val target = desktopText(if (source == MusicSource.LOCAL) "nav.local" else "nav.cloud")
    val searches = remember(brief, source) { brief.ranking.indices.map { brief.rankLookup(it, source) != null } }
    if (assistant.reply.isNotBlank() && assistant.reply != brief.headline) Hint(assistant.reply)
    MusicLoginAction(model, turn)
    Column(
        Modifier.fillMaxWidth().background(raisedPanel, RoundedCornerShape(20.dp)).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(Icons.Rounded.GraphicEq, null, Modifier.size(18.dp), accent)
            Text(brief.title, Modifier.semantics { heading() }, style = type.subtitle2)
        }
        Hint(brief.dates.selected.label)
        SelectionContainer {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(brief.headline, style = type.h6, fontWeight = FontWeight.Bold)
                for (line in brief.explanation) Text(line, style = type.body2)
            }
        }
        if (brief.ranking.isNotEmpty()) {
            Divider(color = edge)
            Hint(brief.rankingLabel)
            if (searches.any { it }) {
                Hint(if (source == MusicSource.LOCAL) desktopText("chat.chartLocal") else desktopText("chat.chartHint").format(target))
            }
            brief.ranking.forEachIndexed { index, entry ->
                Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Label((index + 1).toString(), color = subtle)
                        Column(Modifier.weight(1f)) {
                            Text(entry.title, style = type.subtitle2, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            if (entry.credit.isNotBlank()) Label(entry.credit, color = subtle)
                        }
                        Column(Modifier.widthIn(max = 80.dp), horizontalAlignment = Alignment.End) {
                            Text(entry.timeLabel, style = type.caption)
                            Text(entry.shareLabel(brief.figures.totalMillis), style = type.caption, color = subtle)
                        }
                        if (searches[index]) {
                            val label = desktopText("chat.chartSearch").format(target, entry.title)
                            IconButton(
                                onClick = { assistant.onTurn(turn) { searchRank(brief, index, source) } },
                                modifier = Modifier.size(44.dp),
                            ) { Icon(Icons.Rounded.Search, label, Modifier.size(18.dp), accent) }
                        }
                    }
                    Box(Modifier.fillMaxWidth().height(3.dp).background(tile, RoundedCornerShape(2.dp))) {
                        Box(Modifier.fillMaxWidth(entry.shareOf(brief.figures.totalMillis)).fillMaxHeight().background(accent, RoundedCornerShape(2.dp)))
                    }
                }
            }
        }
        brief.caution?.let { Hint(it) }
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for (text in brief.question.followUps) {
            TextButton(
                onClick = { assistant.onTurn(turn) { followListening(brief, text) } },
                shape = MaterialTheme.shapes.small,
                colors = ButtonDefaults.textButtonColors(backgroundColor = tile, contentColor = accent),
                modifier = Modifier.heightIn(min = 44.dp),
            ) { Text(text) }
        }
    }
}
