package com.longzhousz.ami.desktop

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.longzhousz.ami.core.Song
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun DesktopDialog(
    title: String,
    icon: ImageVector?,
    close: () -> Unit,
    dismiss: String = desktopText("dialog.cancel"),
    confirmButton: @Composable () -> Unit,
    content: @Composable () -> Unit,
) {
    Dialog(onDismissRequest = close) {
        val appear = remember { Animatable(0f) }
        LaunchedEffect(Unit) { appear.animateTo(1f, tween(175)) }
        Surface(
            modifier =
                Modifier.width(488.dp).padding(vertical = 12.dp).graphicsLayer {
                    scaleX = .96f + appear.value * .04f
                    scaleY = scaleX
                    alpha = appear.value
                },
            shape = RoundedCornerShape(28.dp),
            color = panel,
        ) {
            Column(
                Modifier.padding(start = 24.dp, top = 24.dp, end = 24.dp, bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (icon != null) Icon(icon, null)
                    Text(title, style = MaterialTheme.typography.h6)
                }
                Box(Modifier.fillMaxWidth().weight(1f, fill = false)) { content() }
                Row(
                    Modifier.align(Alignment.End),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(close, Modifier.heightIn(min = 48.dp).pointerHoverIcon(PointerIcon.Hand), shape = CircleShape) {
                        Text(dismiss)
                    }
                    confirmButton()
                }
            }
        }
    }
}

@Composable
internal fun LibraryDialog(
    title: String,
    confirm: String,
    accept: () -> Unit,
    close: () -> Unit,
    enabled: Boolean = true,
    icon: ImageVector? = null,
    content: @Composable () -> Unit,
) {
    DesktopDialog(
        title,
        icon,
        close,
        confirmButton = {
            Button(
                onClick = accept,
                modifier = Modifier.heightIn(min = 48.dp).pointerHoverIcon(if (enabled) PointerIcon.Hand else PointerIcon.Default),
                enabled = enabled,
                shape = CircleShape,
                elevation = null,
            ) { Text(confirm) }
        },
        content = content,
    )
}

@Composable
internal fun MixPicker(
    model: DesktopModel,
    songs: List<Song>,
    close: () -> Unit,
) {
    var minutes by remember { mutableStateOf("30") }
    val pins = remember { mutableStateMapOf<String, Boolean>() }
    val target = minutes.toIntOrNull() ?: 0
    LibraryDialog(
        desktopText("nav.time"),
        desktopText("mix.play"),
        accept = {
            model.scene(songs, target, pins.filterValues { it }.keys, pins.filterValues { !it }.keys)
            close()
        },
        close = close,
        enabled = target in 1..240 && songs.isNotEmpty(),
        icon = Icons.Rounded.Schedule,
    ) {
        var query by remember { mutableStateOf("") }
        val rows by produceState(songs, songs, query) {
            value = withContext(Dispatchers.Default) { selectTracks(songs, query) }
        }
        val list = rememberLazyListState()
        Box(Modifier.fillMaxWidth().heightIn(max = 412.dp)) {
            LazyColumn(Modifier.fillMaxWidth().padding(end = 12.dp), state = list) {
                item {
                    OutlinedTextField(
                        minutes,
                        { minutes = it.filter(Char::isDigit).take(3) },
                        Modifier.fillMaxWidth(),
                        label = { Text(desktopText("mix.minutes")) },
                        isError = target !in 1..240,
                        singleLine = true,
                        shape = MaterialTheme.shapes.small,
                    )
                    Hint(desktopText("mix.rules"), Modifier.padding(vertical = 12.dp))
                }
                if (songs.size > 12) item { Search(query, { query = it }, desktopText("nav.searchLocal"), Modifier.fillMaxWidth().padding(bottom = 8.dp)) }
                if (rows.isEmpty()) item { Hint(desktopText("library.noResults")) }
                items(rows) { song ->
                    MixTrack(song, pins[song.id]) {
                        when (pins[song.id]) {
                            null -> pins[song.id] = true
                            true -> pins[song.id] = false
                            else -> pins.remove(song.id)
                        }
                    }
                }
            }
            Box(Modifier.matchParentSize()) {
                VerticalScrollbar(rememberScrollbarAdapter(list), Modifier.fillMaxHeight().align(Alignment.CenterEnd))
            }
        }
    }
}

@Composable
private fun MixTrack(
    song: Song,
    pinned: Boolean?,
    toggle: () -> Unit,
) {
    val source = remember { MutableInteractionSource() }
    val shape = MaterialTheme.shapes.small
    val state =
        desktopText(
            when (pinned) {
                true -> "buttons.pins"
                false -> "buttons.excluded"
                null -> "mix.automatic"
            },
        )
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clip(shape)
            .focusRing(source, shape)
            .semantics { stateDescription = state }
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(source, LocalIndication.current, role = Role.Button, onClick = toggle)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Artwork(song, Modifier.size(40.dp), 8.dp)
        Column(Modifier.weight(1f)) {
            Label(song.title, bold = true)
            if (song.artist.isNotBlank()) Label(song.artist, color = subtle)
        }
        val tint =
            when (pinned) {
                true -> LocalTones.current.inverse
                false -> foreground
                null -> subtle
            }
        val mark =
            when (pinned) {
                true -> Modifier.background(accent, CircleShape)
                false -> Modifier.border(1.dp, foreground, CircleShape)
                null -> Modifier
            }
        Label(state, mark.padding(horizontal = 10.dp, vertical = 4.dp), tint, pinned != null)
    }
}

@Composable
internal fun NameList(
    model: DesktopModel,
    ids: List<String>,
    close: () -> Unit,
) {
    var name by remember { mutableStateOf("") }
    val duplicate = name.trim() in model.data.playlists
    val valid = name.isNotBlank() && !duplicate

    fun save() {
        if (!valid) return
        model.saveList(name, ids)
        close()
    }
    LibraryDialog(
        desktopText("nav.newList"),
        desktopText("dialog.save"),
        ::save,
        close,
        valid,
        Icons.AutoMirrored.Rounded.PlaylistAdd,
    ) {
        val field = remember { FocusRequester() }
        LaunchedEffect(field) { field.requestFocus() }
        OutlinedTextField(
            name,
            { name = it.take(80) },
            Modifier.fillMaxWidth().focusRequester(field),
            isError = duplicate,
            singleLine = true,
            shape = MaterialTheme.shapes.small,
            label = { Text(desktopText(if (duplicate) "dialog.listExists" else "dialog.listName")) },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { save() }),
        )
    }
}
