package com.longzhousz.ami.ui

import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import com.longzhousz.ami.AmiViewModel
import com.longzhousz.ami.R
import com.longzhousz.ami.core.Song

internal val LocalSendSearchGroup = staticCompositionLocalOf<((List<Song>) -> Unit)?> { null }

@Composable
internal fun rememberSearchGroupAction(
    model: AmiViewModel,
    enabled: Boolean,
    session: Long,
    onOpenAssistant: () -> Unit,
): ((List<Song>) -> Unit)? {
    if (!enabled) return null
    val focus = LocalFocusManager.current
    var replacement by remember(session) { mutableStateOf<List<Song>?>(null) }

    fun sendToChat(picks: List<Song>) {
        if (model.experienceChat.selectSearchTracks(session, picks)) {
            focus.clearFocus()
            onOpenAssistant()
        }
    }

    fun chooseGroup(picks: List<Song>) {
        val previous = model.experienceChat.state.value.selectedTracks
        if (previous.isEmpty() || previous.map { it.songId } == picks.map { it.id }) sendToChat(picks) else replacement = picks
    }
    GlassDialogHost(replacement) { picks ->
        GlassAlertDialog(
            { replacement = null },
            title = { Text(stringResource(R.string.unified_replace_title)) },
            text = { Text(stringResource(R.string.unified_replace_body, picks.size)) },
            confirmButton = {
                TextButton(onClick = {
                    replacement = null
                    sendToChat(picks)
                }) { Text(stringResource(R.string.unified_replace_confirm)) }
            },
            dismissButton = { TextButton(onClick = { replacement = null }) { Text(stringResource(R.string.common_cancel)) } },
        )
    }
    return ::chooseGroup
}

@Composable
internal fun SearchGroupAction(
    songs: List<Song>,
    onSelect: (List<Song>) -> Unit,
) {
    TextButton(onClick = { onSelect(songs) }) { Text(stringResource(R.string.unified_group_to_chat, songs.size)) }
}
