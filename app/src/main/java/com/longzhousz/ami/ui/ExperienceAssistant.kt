package com.longzhousz.ami.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.longzhousz.ami.AmiViewModel
import com.longzhousz.ami.ExperienceChatMessage
import com.longzhousz.ami.ExperienceChatMessageKind
import com.longzhousz.ami.ExperienceChatState
import com.longzhousz.ami.R
import com.longzhousz.ami.core.experience.ExperienceComponent
import com.longzhousz.ami.core.experience.ExperiencePage
import com.longzhousz.ami.data.ExperienceChatCode

@Composable
internal fun ExperienceEntry(
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
) {
    ActionIcon(
        Icons.Rounded.AutoAwesome,
        stringResource(R.string.experience_assistant),
        onOpen,
        modifier = modifier.liquidGlass(CircleShape, prominent = true).testTag("experience-open"),
        glass = false,
    )
}

@Composable
internal fun ExperienceAssistantPanel(
    model: AmiViewModel,
    page: ExperiencePage,
    onDismiss: () -> Unit,
) {
    val chat by model.experienceChat.state.collectAsStateWithLifecycle()
    val layout by model.experiences.state.collectAsStateWithLifecycle()
    val hasKey by model.hasKey.collectAsStateWithLifecycle()
    val selected by model.experienceRuntime.selectedComponent.collectAsStateWithLifecycle()
    var manage by rememberSaveable { mutableStateOf(false) }
    var keyDialog by remember { mutableStateOf(false) }
    var input by rememberSaveable { mutableStateOf("") }
    var notice by remember { mutableStateOf<String?>(null) }
    val manageLayout: (String, String?) -> Unit = { operation, target ->
        model.experienceRuntime.manageInUi(operation, target) { notice = it.code }
    }
    val dismiss = { if (manage) manage = false else onDismiss() }
    val source = LocalGlassBackdrop.current
    Dialog(dismiss, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        BoxWithConstraints(
            Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 12.dp, vertical = 8.dp),
            contentAlignment = Alignment.BottomCenter,
        ) {
            val shape = RoundedCornerShape(28.dp)
            Column(
                Modifier
                    .widthIn(max = 560.dp)
                    .fillMaxWidth()
                    .height(minOf(maxHeight, 570.dp))
                    .liquidGlass(shape, prominent = true, backdrop = (source as? GlassLayer)?.inPopup ?: source, forMenu = true)
                    .clip(shape)
                    .padding(horizontal = 16.dp)
                    .testTag("experience-panel"),
            ) {
                AssistantHeader(page, manage, selected, { manage = !manage }, onDismiss)
                if (manage) {
                    ExperienceManager(
                        model,
                        notice,
                        manageLayout,
                        Modifier.weight(1f),
                    )
                } else {
                    AssistantHistory(chat, Modifier.weight(1f))
                    notice?.let { Text(stringResource(experienceStatus(it)), style = MaterialTheme.typography.labelMedium) }
                    if (layout.previewing) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(stringResource(R.string.experience_preview), Modifier.weight(1f), style = MaterialTheme.typography.labelMedium)
                            TextButton({ manageLayout("cancel_preview", null) }) { Text(stringResource(R.string.experience_discard_preview)) }
                        }
                    }
                    AssistantComposer(chat.running, hasKey, input, { input = it }, {
                        model.experienceChat.send(input)
                        input = ""
                    }, model.experienceChat::cancel, { keyDialog = true })
                }
            }
        }
        if (keyDialog) DeepSeekKeyDialog(model) { keyDialog = false }
    }
}

@Composable
private fun AssistantHeader(
    page: ExperiencePage,
    manage: Boolean,
    selected: ExperienceComponent?,
    onManage: () -> Unit,
    onDismiss: () -> Unit,
) {
    Row(Modifier.fillMaxWidth().padding(top = 5.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        if (manage) ActionIcon(Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.experience_back_to_chat), onManage)
        Column(Modifier.weight(1f).padding(start = 4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(stringResource(if (manage) R.string.experience_manage else R.string.experience_assistant), style = MaterialTheme.typography.titleLarge)
            if (!manage) {
                pageLabel(page)?.let {
                    Text(stringResource(it), Modifier.testTag("experience-page"), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                selected?.let {
                    Text(
                        stringResource(R.string.experience_selected_target, selectedComponentLabel(it)),
                        Modifier.testTag("experience-selected-component"),
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
            }
        }
        if (!manage) ActionIcon(Icons.Rounded.Tune, stringResource(R.string.experience_manage), onManage, modifier = Modifier.testTag("experience-manage"))
        ActionIcon(Icons.Rounded.Close, stringResource(R.string.common_close), onDismiss, modifier = Modifier.testTag("experience-close"))
    }
}

@Composable
private fun selectedComponentLabel(component: ExperienceComponent): String =
    when (component.type) {
        "album_shelf" -> stringResource(R.string.experience_selected_album_shelf)
        "cover" -> stringResource(R.string.experience_selected_cover)
        "lyrics" -> stringResource(R.string.experience_selected_lyrics)
        "play_controls" -> stringResource(R.string.experience_selected_player_controls)
        "track_duration" -> stringResource(R.string.experience_selected_duration)
        "action_button" -> component.properties["label"].orEmpty().ifBlank { stringResource(R.string.experience_selected_button) }
        else -> component.id
    }

@Composable
private fun AssistantHistory(
    chat: ExperienceChatState,
    modifier: Modifier,
) {
    val list = rememberLazyListState()
    LaunchedEffect(chat.messages.lastOrNull()) {
        // The dialog can compose this list during measurement; scroll on its next layout.
        if (chat.messages.isNotEmpty()) list.requestScrollToItem(chat.messages.lastIndex)
    }
    LazyColumn(
        modifier.fillMaxWidth(),
        state = list,
        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (chat.messages.isEmpty()) {
            item {
                Text(stringResource(R.string.experience_intent), style = MaterialTheme.typography.headlineSmall)
                Spacer(Modifier.height(8.dp))
                Text(stringResource(R.string.experience_privacy), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        items(chat.messages) { message -> AssistantMessage(message) }
    }
}

@Composable
private fun AssistantMessage(message: ExperienceChatMessage) {
    val code = message.code
    val text = if (code != null) stringResource(experienceStatus(code)) else message.text
    when (message.kind) {
        ExperienceChatMessageKind.USER -> {
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
                Text(
                    text,
                    Modifier
                        .fillMaxWidth(.86f)
                        .clip(RoundedCornerShape(18.dp))
                        .background(MaterialTheme.colorScheme.secondaryContainer)
                        .padding(12.dp),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                )
            }
        }

        ExperienceChatMessageKind.ASSISTANT -> {
            Text(text, Modifier.padding(horizontal = 4.dp), style = MaterialTheme.typography.bodyMedium)
        }

        else -> {
            Text(text, Modifier.padding(horizontal = 4.dp), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun AssistantComposer(
    running: Boolean,
    hasKey: Boolean,
    input: String,
    onInput: (String) -> Unit,
    onSend: () -> Unit,
    onCancel: () -> Unit,
    onKey: () -> Unit,
) {
    val keyboard = LocalSoftwareKeyboardController.current
    if (running) LinearProgressIndicator(Modifier.fillMaxWidth())
    if (hasKey) {
        Row(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                input,
                { if (it.length <= 1200) onInput(it) },
                Modifier.weight(1f).testTag("experience-input"),
                placeholder = { Text(stringResource(R.string.experience_prompt)) },
                maxLines = 4,
                shape = RoundedCornerShape(20.dp),
            )
            Spacer(Modifier.width(4.dp))
            if (running) {
                ActionIcon(Icons.Rounded.Stop, stringResource(R.string.experience_stop), onCancel)
            } else {
                ActionIcon(Icons.AutoMirrored.Rounded.Send, stringResource(R.string.experience_send), {
                    keyboard?.hide()
                    onSend()
                }, enabled = input.isNotBlank())
            }
        }
    } else {
        OutlinedButton(onKey, Modifier.fillMaxWidth().padding(bottom = 12.dp)) { Text(stringResource(R.string.experience_set_key)) }
    }
}

@Composable
private fun ExperienceManager(
    model: AmiViewModel,
    notice: String?,
    onChange: (String, String?) -> Unit,
    modifier: Modifier,
) {
    val state by model.experiences.state.collectAsStateWithLifecycle()
    val current = state.saved.firstOrNull { it.id == state.activeId }
    var name by rememberSaveable(current?.id) { mutableStateOf(current?.name.orEmpty()) }
    LazyColumn(modifier.fillMaxWidth(), contentPadding = PaddingValues(vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        item {
            val status =
                when {
                    state.readOnly -> R.string.experience_storage_read_only
                    state.previewing -> R.string.experience_preview
                    state.dirty -> R.string.experience_draft
                    else -> null
                }
            status?.let { Text(stringResource(it), Modifier.padding(horizontal = 4.dp), style = MaterialTheme.typography.bodyMedium) }
            notice?.let { Text(stringResource(experienceStatus(it)), Modifier.padding(horizontal = 4.dp, vertical = 4.dp), style = MaterialTheme.typography.labelMedium) }
        }
        item {
            ExperienceChoice(stringResource(R.string.experience_default), state.activeId == null, state.ready && !state.readOnly) { onChange("switch", null) }
        }
        items(state.saved, key = { it.id }) { entry ->
            ExperienceChoice(entry.name, state.activeId == entry.id, state.ready && !state.readOnly) { onChange("switch", entry.id) }
        }
        if (state.ready && !state.readOnly) {
            item {
                OutlinedTextField(
                    name,
                    { if (it.length <= 48) name = it },
                    Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.experience_save_name)) },
                    singleLine = true,
                )
            }
            item {
                Button({ onChange("save", name) }, Modifier.fillMaxWidth(), enabled = name.isNotBlank()) { Text(stringResource(R.string.experience_save)) }
                if (state.canUndo) TextButton({ onChange("undo", null) }) { Text(stringResource(R.string.experience_undo)) }
                if (state.previewing) TextButton({ onChange("cancel_preview", null) }) { Text(stringResource(R.string.experience_discard_preview)) }
            }
        }
    }
}

@Composable
private fun ExperienceChoice(
    name: String,
    active: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    TextButton(onClick, Modifier.fillMaxWidth().heightIn(min = 48.dp).semantics { selected = active }, enabled = enabled) {
        Text(name, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        if (active) Icon(Icons.Rounded.Check, stringResource(R.string.experience_selected))
    }
}

private fun pageLabel(page: ExperiencePage) =
    when (page) {
        ExperiencePage.LIBRARY -> R.string.experience_page_library
        ExperiencePage.FAVORITES -> R.string.experience_page_favorites
        ExperiencePage.ALBUM -> R.string.experience_page_album
        ExperiencePage.PLAYER -> R.string.experience_page_player
        ExperiencePage.SETTINGS -> R.string.experience_page_settings
        ExperiencePage.OTHER -> null
    }

internal fun experienceStatus(code: String): Int =
    when (code) {
        "layout_updated" -> R.string.experience_layout_changed
        "invalid_index" -> R.string.experience_invalid_index
        "invalid_anchor" -> R.string.experience_invalid_anchor
        "unknown_instance" -> R.string.experience_unknown_instance
        "duplicate_instance" -> R.string.experience_duplicate_instance
        "unknown_component" -> R.string.experience_unknown_component
        "invalid_placement" -> R.string.experience_invalid_placement
        "invalid_properties" -> R.string.experience_invalid_properties
        "invalid_binding" -> R.string.experience_invalid_binding
        "invalid_operation" -> R.string.experience_invalid_operation
        "layout_limit" -> R.string.experience_layout_limit
        "unchanged" -> R.string.experience_layout_unchanged
        "preview_applied" -> R.string.experience_preview_applied
        "preview_cancelled" -> R.string.experience_preview_cancelled
        "layout_undone" -> R.string.experience_undone
        "experience_saved" -> R.string.experience_saved
        "experience_switched" -> R.string.experience_switched
        "stale_page", "stale_revision" -> R.string.experience_stale
        "page_read_only" -> R.string.experience_read_only
        "storage_read_only" -> R.string.experience_storage_read_only
        "storage_failed" -> R.string.experience_save_failed
        "name_required" -> R.string.experience_name_required
        "name_taken" -> R.string.experience_name_taken
        "nothing_to_undo" -> R.string.experience_no_changes
        "no_changes", ExperienceChatCode.NO_OPERATION -> R.string.experience_no_action
        ExperienceChatCode.MISSING_KEY, ExperienceChatCode.KEY_UNAVAILABLE -> R.string.experience_key_required
        ExperienceChatCode.API_AUTH -> R.string.experience_api_auth
        ExperienceChatCode.API_BALANCE -> R.string.experience_api_balance
        ExperienceChatCode.API_RATE_LIMITED -> R.string.experience_api_rate
        ExperienceChatCode.CHAT_FAILED, ExperienceChatCode.NETWORK_ERROR, ExperienceChatCode.API_UNAVAILABLE, ExperienceChatCode.INVALID_RESPONSE -> R.string.experience_chat_failed
        "chat_cancelled" -> R.string.experience_chat_cancelled
        ExperienceChatCode.CHAT_LIMIT -> R.string.experience_chat_limit
        "line_replayed" -> R.string.experience_line_replayed
        "no_current_song" -> R.string.experience_no_song
        "stale_song" -> R.string.experience_stale_song
        "seek_unavailable" -> R.string.experience_seek_unavailable
        "no_timed_lyric_line" -> R.string.experience_no_timed_line
        "binding_unavailable" -> R.string.experience_binding_unavailable
        "local_library_loading" -> R.string.experience_local_loading
        "local_access_unavailable" -> R.string.experience_local_access
        "local_favorites_changed" -> R.string.experience_favorites_changed
        "local_favorites_empty" -> R.string.experience_favorites_empty
        "local_shuffle_started" -> R.string.experience_shuffle_started
        "playback_unavailable" -> R.string.experience_play_unavailable
        "netease_sign_in" -> R.string.experience_netease_sign_in
        "netease_unsupported" -> R.string.experience_netease_unsupported
        else -> R.string.experience_failed
    }
