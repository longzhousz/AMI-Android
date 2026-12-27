package com.longzhousz.ami.ui

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.os.PersistableBundle
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.longzhousz.ami.AmiViewModel
import com.longzhousz.ami.R
import com.longzhousz.ami.core.*

@Composable
internal fun HandoffDialog(
    model: AmiViewModel,
    request: HandoffRequest,
) {
    val scope = rememberCoroutineScope()
    val reader = remember(scope) { HandoffReader(scope, request) }
    val input by reader.input.collectAsStateWithLifecycle()
    val loading by model.repository.loading.collectAsStateWithLifecycle()
    var sending by remember { mutableStateOf(request.code.isEmpty() && model.findSong(model.player.state.value.id)?.let(Handoff::canSend) == true) }

    fun preview() {
        if (!loading && input.text.isNotBlank() && !input.searching && input.match !is HandoffPlan) {
            reader.preview(model.repository.library.value.songs, model.player.state.value)
        }
    }
    GlassAlertDialog(
        onDismissRequest = model::closeHandoff,
        modifier = Modifier.testTag("handoff-dialog"),
        icon = { Icon(Icons.Rounded.Devices, null) },
        title = { Text(stringResource(R.string.handoff_title)) },
        text = {
            Column(Modifier.fillMaxWidth().heightIn(max = 440.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    GlassButton({ sending = true }, Modifier.weight(1f), primary = sending) { Text(stringResource(R.string.handoff_send)) }
                    GlassButton({ sending = false }, Modifier.weight(1f), primary = !sending) { Text(stringResource(R.string.handoff_receive)) }
                }
                if (loading) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                } else {
                    AnimatedContent(sending, label = "handoff-mode") { send ->
                        if (send) HandoffSender(model) else HandoffReceiver(input, reader::edit, ::preview)
                    }
                }
            }
        },
        confirmButton = {
            if (!sending) {
                val matched = input.match is HandoffPlan
                GlassButton(
                    onClick = {
                        if (matched) {
                            val library = model.repository.library.value
                            reader.confirm(library.songs) { model.acceptHandoff(it, library) }
                        } else {
                            preview()
                        }
                    },
                    modifier = Modifier.testTag("handoff-submit"),
                    enabled = !loading && input.text.isNotBlank() && !input.searching,
                    primary = true,
                ) { Text(stringResource(if (matched) R.string.handoff_play else R.string.handoff_match)) }
            }
        },
        dismissButton = { TextButton(model::closeHandoff) { Text(stringResource(R.string.handoff_close)) } },
    )
}

@Composable
private fun HandoffSender(model: AmiViewModel) {
    val context = LocalContext.current
    val label = stringResource(R.string.handoff_code)
    val state by model.player.state.collectAsStateWithLifecycle()
    val library by model.repository.library.collectAsStateWithLifecycle()
    val song = library.songsById[state.id]
    var refresh by remember { mutableIntStateOf(0) }
    val position = remember(song?.id, state.queueRevision, state.currentIndex, refresh) { model.player.currentPosition(state.id) }
    val code = remember(song, position) { song?.let { Handoff.code(it, position) } }
    if (code == null || song == null) {
        Text(stringResource(R.string.handoff_none))
        return
    }
    var copied by remember(code) { mutableStateOf<Boolean?>(null) }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(stringResource(R.string.handoff_about))
        HandoffSong(song)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(stringResource(R.string.handoff_time, durationLabel(position)))
            TextButton({ refresh++ }) { Text(stringResource(R.string.handoff_refresh)) }
        }
        SelectionContainer {
            Text(code, Modifier.testTag("handoff-code"), fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
        }
        GlassButton(
            {
                val clip = ClipData.newPlainText(label, code)
                clip.description.extras = PersistableBundle().apply { putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true) }
                copied =
                    try {
                        context.getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
                        true
                    } catch (_: SecurityException) {
                        false
                    }
            },
            Modifier.fillMaxWidth(),
            primary = true,
        ) {
            Icon(Icons.Rounded.ContentCopy, null)
            Spacer(Modifier.width(8.dp))
            Text(stringResource(if (copied == true) R.string.handoff_copied else R.string.handoff_copy))
        }
        if (copied == false) Text(stringResource(R.string.handoff_copy_failed))
    }
}

@Composable
private fun HandoffReceiver(
    input: HandoffInput,
    edit: (String) -> Unit,
    preview: () -> Unit,
) {
    val focus = LocalFocusManager.current
    LaunchedEffect(input.match) { if (input.match != null) focus.clearFocus() }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(stringResource(R.string.handoff_privacy))
        OutlinedTextField(
            input.text,
            edit,
            Modifier.fillMaxWidth().testTag("handoff-input"),
            label = { Text(stringResource(R.string.handoff_input)) },
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, autoCorrectEnabled = false, imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { preview() }),
            shape = GlassFieldShape,
            colors = glassFieldColors(),
            maxLines = 3,
        )
        if (input.searching) Text(stringResource(R.string.handoff_searching))
        if (input.stale) Text(stringResource(R.string.handoff_stale))
        when (val match = input.match) {
            null -> {}

            HandoffMatch.Invalid -> {
                Text(stringResource(R.string.handoff_invalid))
            }

            HandoffMatch.Ambiguous -> {
                Text(stringResource(R.string.handoff_ambiguous))
            }

            HandoffMatch.Missing -> {
                Text(stringResource(R.string.handoff_missing))
            }

            is HandoffPlan -> {
                HandoffSong(match.song)
                val result =
                    when (match.action) {
                        HandoffAction.Start -> R.string.handoff_start
                        HandoffAction.Select -> R.string.handoff_select
                        HandoffAction.Append -> R.string.handoff_append
                        HandoffAction.Replace -> R.string.handoff_replace
                    }
                Text(stringResource(result, durationLabel(match.positionMs)), Modifier.testTag("handoff-preview"))
            }
        }
    }
}

@Composable
private fun HandoffSong(song: Song) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(song.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Text(listOf(song.artist, song.album, durationLabel(song.duration)).joinToString(" · "), style = MaterialTheme.typography.bodyMedium)
    }
}
