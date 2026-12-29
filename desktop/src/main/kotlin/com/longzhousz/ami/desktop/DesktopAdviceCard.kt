package com.longzhousz.ami.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.longzhousz.ami.MusicSource
import com.longzhousz.ami.core.SongAdvice
import com.longzhousz.ami.core.SuggestedSong

@Composable
internal fun AdviceCard(
    model: DesktopModel,
    page: SongAdvice,
    turn: Long,
) {
    val assistant = model.assistant
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Icon(Icons.Rounded.AutoAwesome, null, Modifier.size(20.dp), accent)
        Text(desktopText("advice.title"), Modifier.semantics { heading() }, style = MaterialTheme.typography.h6)
    }
    Text(page.brief.text, style = MaterialTheme.typography.body2, maxLines = 4, overflow = TextOverflow.Ellipsis)
    if (assistant.reply.isNotBlank()) Hint(assistant.reply)
    AiSettingsLink(model, turn)
    MusicLoginAction(model, turn)
    if (page.question != null) {
        Text(requireNotNull(page.question), style = MaterialTheme.typography.subtitle1)
        ReferenceChoices(assistant, page, turn)
    } else {
        Hint(desktopText("advice.unverified"))
        val source = model.activeSource
        page.songs.forEachIndexed { index, song ->
            SuggestionRow(song, index, source) {
                assistant.onTurn(turn) { searchSuggestion(page, index, source) }
            }
        }
        Hint(desktopText("advice.anotherHint"))
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (page.songs.isNotEmpty()) {
            Action(desktopText("advice.another"), Icons.Rounded.Refresh) {
                assistant.onTurn(turn) { askForMore(page) }
            }
        }
        Action(desktopText("advice.edit"), Icons.Rounded.Edit) {
            assistant.onTurn(turn) { suggest("AI 选歌 " + page.brief.text) }
        }
    }
    if (assistant.music.loginRequired && model.cloudUser == null) {
        Action(desktopText("login.open"), Icons.Rounded.Settings) {
            assistant.onTurn(turn) {
                model.show(null)
                model.navigate(Page.Online)
            }
        }
    }
}

@Composable
private fun ReferenceChoices(
    assistant: Assistant,
    page: SongAdvice,
    turn: Long,
) {
    if (page.canPickRecent) {
        Action(desktopText("advice.recent"), Icons.Rounded.GraphicEq) { assistant.onTurn(turn) { chooseRecent(page) } }
    }
    for (choice in page.references) {
        TextButton(
            onClick = { assistant.onTurn(turn) { suggest(choice.draft) } },
            modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp),
            colors = ButtonDefaults.textButtonColors(backgroundColor = tile, contentColor = accent),
            shape = MaterialTheme.shapes.small,
        ) {
            Text(desktopText("advice.reference").format(choice.title, choice.artist), maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun SuggestionRow(
    song: SuggestedSong,
    index: Int,
    source: String,
    search: () -> Unit,
) {
    val type = MaterialTheme.typography
    Column(
        Modifier.fillMaxWidth().background(raisedPanel, RoundedCornerShape(18.dp)).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Label((index + 1).toString(), color = subtle)
            Column(Modifier.weight(1f)) {
                Text(song.title, style = type.subtitle1, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Label(song.artist, color = subtle)
            }
        }
        SelectionContainer { Text(song.reason, color = subtle, style = type.body2) }
        val target = desktopText(if (source == MusicSource.LOCAL) "nav.local" else "nav.cloud")
        TextButton(
            onClick = search,
            modifier =
                Modifier
                    .heightIn(min = 44.dp)
                    .semantics { contentDescription = desktopText("advice.searchLabel").format(target, song.artist, song.title) },
        ) {
            Icon(Icons.Rounded.Search, null, Modifier.size(17.dp))
            Spacer(Modifier.width(6.dp))
            Text(desktopText("advice.search").format(target))
        }
    }
}

@Composable
private fun AiSettingsLink(
    model: DesktopModel,
    turn: Long,
) {
    val assistant = model.assistant
    if (assistant.aiIssue?.settings == true || (!model.hasKey && assistant.advice.draft != null)) {
        Action(desktopText("advice.configure"), Icons.Rounded.Settings) {
            assistant.onTurn(turn) { openAiSettings() }
        }
    }
}

@Composable
internal fun AiRecovery(
    model: DesktopModel,
    turn: Long,
) {
    val assistant = model.assistant
    AiSettingsLink(model, turn)
    val brief = assistant.advice.draft
    val edit =
        when {
            brief != null -> "AI 选歌 " + brief.text
            assistant.aiIssue != null && assistant.question.isNotBlank() -> assistant.editQuestion()
            else -> return
        }
    val label =
        when {
            brief != null -> "advice.edit"
            edit != assistant.question -> "chat.fresh"
            else -> "chat.edit"
        }
    Action(desktopText(label), Icons.Rounded.Edit) {
        assistant.onTurn(turn) { suggest(edit) }
    }
}
