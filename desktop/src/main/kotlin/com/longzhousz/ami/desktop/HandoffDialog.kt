package com.longzhousz.ami.desktop

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.longzhousz.ami.core.*
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection

@Composable
internal fun HandoffDialog(
    model: DesktopModel,
    request: HandoffRequest,
) {
    val scope = rememberCoroutineScope()
    val reader = remember(scope, request) { HandoffReader(scope, request) }
    val input by reader.input.collectAsState()
    var sending by remember(request) { mutableStateOf(request.code.isEmpty() && model.active?.let(Handoff::canSend) == true) }

    fun preview() {
        if (input.text.isNotBlank() && !input.searching && input.match !is HandoffPlan) {
            reader.preview(model.data.songs, model.player.state.value)
        }
    }
    AlertDialog(
        onDismissRequest = model::closeHandoff,
        shape = RoundedCornerShape(22.dp),
        backgroundColor = ink,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Icon(Icons.Rounded.Devices, null, tint = accent)
                Text(desktopText("handoff.title"), fontWeight = FontWeight.Bold)
            }
        },
        text = {
            Column(Modifier.width(400.dp).heightIn(max = 350.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Action(desktopText("handoff.send"), Icons.Rounded.NorthEast, sending) { sending = true }
                    Action(desktopText("handoff.receive"), Icons.Rounded.SouthWest, !sending) { sending = false }
                }
                AnimatedContent(sending, label = "handoff-mode") { send ->
                    if (send) Sender(model) else Receiver(input, reader::edit, ::preview)
                }
            }
        },
        confirmButton = {
            if (!sending && input.text.isNotBlank() && !input.searching) {
                val ready = input.match is HandoffPlan
                Action(desktopText(if (ready) "handoff.play" else "handoff.match"), if (ready) Icons.Rounded.PlayArrow else Icons.Rounded.Search, true) {
                    if (ready) reader.confirm(model.data.songs, model::acceptHandoff) else preview()
                }
            }
        },
        dismissButton = { TextButton(onClick = model::closeHandoff) { Text(desktopText("handoff.close")) } },
    )
}

@Composable
private fun Sender(model: DesktopModel) {
    val state by model.player.state.collectAsState()
    val song = model.active?.takeIf { it.id == state.id && it.id in model.data.positions }
    var refresh by remember { mutableIntStateOf(0) }
    val position = remember(song?.id, state.queueRevision, state.currentIndex, refresh) { state.position }
    val code = remember(song, position) { song?.let { Handoff.code(it, position) } }
    if (song == null || code == null) {
        Hint(desktopText("handoff.none"))
        return
    }
    var copied by remember(code) { mutableStateOf<Boolean?>(null) }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Hint(desktopText("handoff.about"))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            LocalQr(code, desktopText("handoff.qr"), Modifier.size(128.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                PreviewTrack(song)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Label(desktopText("handoff.time").format(durationLabel(position)), color = accent)
                    Symbol(Icons.Rounded.Refresh, desktopText("handoff.refresh")) { refresh++ }
                }
                Action(desktopText(if (copied == true) "handoff.copied" else "handoff.copy"), Icons.Rounded.ContentCopy) {
                    copied = copyCode(code)
                }
            }
        }
        SelectionContainer {
            Text(code, fontSize = 15.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold)
        }
        Hint(desktopText(if (copied == false) "handoff.copyFailed" else "handoff.scan"))
    }
}

private fun copyCode(code: String): Boolean =
    try {
        Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(code), null)
        true
    } catch (_: IllegalStateException) {
        false
    } catch (_: SecurityException) {
        false
    }

@Composable
private fun Receiver(
    input: HandoffInput,
    edit: (String) -> Unit,
    preview: () -> Unit,
) {
    val focus = LocalFocusManager.current
    LaunchedEffect(input.match) { if (input.match != null) focus.clearFocus() }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Hint(desktopText("handoff.privacy"))
        OutlinedTextField(
            input.text,
            edit,
            Modifier.fillMaxWidth().onPreviewKeyEvent {
                if (it.key != Key.Enter && it.key != Key.NumPadEnter) return@onPreviewKeyEvent false
                if (it.type == KeyEventType.KeyDown) preview()
                true
            },
            label = { Text(desktopText("handoff.input")) },
            maxLines = 3,
            shape = RoundedCornerShape(12.dp),
        )
        if (input.searching) Hint(desktopText("handoff.searching"))
        if (input.stale) Hint(desktopText("handoff.stale"))
        when (val match = input.match) {
            null -> {
                Unit
            }

            HandoffMatch.Invalid -> {
                Hint(desktopText("handoff.invalid"))
            }

            HandoffMatch.Missing -> {
                Hint(desktopText("handoff.missing"))
            }

            HandoffMatch.Ambiguous -> {
                Hint(desktopText("handoff.ambiguous"))
            }

            is HandoffPlan -> {
                PreviewTrack(match.song)
                val key =
                    when (match.action) {
                        HandoffAction.Select -> "handoff.select"
                        HandoffAction.Start -> "handoff.start"
                        HandoffAction.Replace -> "handoff.replace"
                        HandoffAction.Append -> "handoff.append"
                    }
                Text(desktopText(key).format(durationLabel(match.positionMs)), fontSize = 14.sp, color = accent)
            }
        }
    }
}

@Composable
private fun PreviewTrack(song: Song) {
    Label(song.title, bold = true)
    Label(listOf(song.artist, song.album).filter { it.isNotBlank() }.joinToString("  ·  "), color = subtle)
}
