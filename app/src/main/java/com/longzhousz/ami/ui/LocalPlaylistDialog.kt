package com.longzhousz.ami.ui

import android.database.sqlite.SQLiteException
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.longzhousz.ami.R
import com.longzhousz.ami.core.LibrarySnapshot
import com.longzhousz.ami.core.Song
import com.longzhousz.ami.core.durationLabel
import com.longzhousz.ami.core.experience.ExperienceLayout
import com.longzhousz.ami.core.experience.ExperiencePage
import com.longzhousz.ami.core.experience.surfaceSlots
import com.longzhousz.ami.core.harness.PlaylistChange
import com.longzhousz.ami.data.LOCAL_PLAYLIST_NAME_LIMIT
import com.longzhousz.ami.data.LocalPlaylistLibrary
import com.longzhousz.ami.data.LocalPlaylistMember
import com.longzhousz.ami.data.LocalPlaylistSnapshot
import com.longzhousz.ami.data.LocalPlaylistStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class PlaylistDialogPage { Library, Create, Rename, Add, Delete }

@Composable
internal fun LocalPlaylistDialog(
    store: LocalPlaylistStore,
    library: LibrarySnapshot,
    onPlay: (List<Song>, Int) -> Unit,
    layout: ExperienceLayout = ExperienceLayout(),
    close: () -> Unit,
) {
    val version by store.changes.collectAsState()
    var error by remember { mutableStateOf(false) }
    val state by produceState<LocalPlaylistLibrary?>(null, store, version) {
        try {
            value = store.load()
        } catch (_: SQLiteException) {
            error = true
        }
    }
    var details by rememberSaveable { mutableStateOf(true) }
    var page by rememberSaveable { mutableStateOf(PlaylistDialogPage.Library) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val selected = state?.selected?.takeIf { details }
    val back = { if (page == PlaylistDialogPage.Library) close() else page = PlaylistDialogPage.Library }

    fun run(action: suspend () -> Boolean) {
        if (busy) return
        busy = true
        error = false
        scope.launch {
            try {
                error = !action()
                page = PlaylistDialogPage.Library
            } catch (_: SQLiteException) {
                error = true
                page = PlaylistDialogPage.Library
            } finally {
                busy = false
            }
        }
    }

    fun write(change: PlaylistChange) =
        run {
            store.edit(change).also { if (it && change is PlaylistChange.Create) details = true }
        }

    GlassAlertDialog(
        onDismissRequest = back,
        title = { Text(localPlaylistDialogTitle(page, selected.takeUnless { ExperiencePage.ALBUM in layout.pages })) },
        text = {
            LocalPlaylistDialogContent(
                state,
                selected,
                page,
                library,
                busy,
                error,
                layout,
                onSelect = { id ->
                    run {
                        store.select(id)
                        details = true
                        true
                    }
                },
                onBrowse = { details = false },
                onChangePage = { page = it },
                onEdit = ::write,
                onTrack = { id, member ->
                    run {
                        val playback = store.preparePlayback(id, member.reference) ?: return@run false
                        store.submitPlayback(playback, onPlay).also { if (it) close() }
                    }
                },
            )
        },
        confirmButton = { TextButton(back, enabled = !busy) { Text(stringResource(if (page == PlaylistDialogPage.Library) R.string.common_close else R.string.common_cancel)) } },
    )
}

@Composable
private fun LocalPlaylistDialogContent(
    current: LocalPlaylistLibrary?,
    selected: LocalPlaylistSnapshot?,
    page: PlaylistDialogPage,
    library: LibrarySnapshot,
    busy: Boolean,
    error: Boolean,
    layout: ExperienceLayout,
    onSelect: (String) -> Unit,
    onBrowse: () -> Unit,
    onChangePage: (PlaylistDialogPage) -> Unit,
    onEdit: (PlaylistChange) -> Unit,
    onTrack: (String, LocalPlaylistMember) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (error) Text("操作未完成，请重试。", color = MaterialTheme.colorScheme.error)
        when (page) {
            PlaylistDialogPage.Library -> {
                if (current == null && !error) CircularProgressIndicator()
                current?.let {
                    LocalPlaylistContents(it, selected, busy, layout, onSelect, onBrowse, onChangePage, onEdit) { member ->
                        selected?.let { list -> onTrack(list.summary.id, member) }
                    }
                }
            }

            PlaylistDialogPage.Create -> {
                LocalPlaylistNameField("", busy) { onEdit(PlaylistChange.Create(it)) }
            }

            PlaylistDialogPage.Rename -> {
                selected?.let { list ->
                    LocalPlaylistNameField(list.summary.name, busy) { onEdit(PlaylistChange.Rename(list.summary.id, it)) }
                }
            }

            PlaylistDialogPage.Add -> {
                selected?.let { list ->
                    LocalPlaylistTrackPicker(library, list, busy) { onEdit(PlaylistChange.Add(list.summary.id, it.id)) }
                }
            }

            PlaylistDialogPage.Delete -> {
                selected?.let { list ->
                    Text("删除「${list.summary.name}」？音乐文件、收藏和聆听记录会保留。")
                    TextButton({ onEdit(PlaylistChange.Delete(list.summary.id)) }, enabled = !busy) {
                        Text("删除歌单", color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        }
    }
}

private fun localPlaylistDialogTitle(
    page: PlaylistDialogPage,
    selected: LocalPlaylistSnapshot?,
): String =
    when (page) {
        PlaylistDialogPage.Library -> selected?.summary?.name ?: "本地歌单"
        PlaylistDialogPage.Create -> "新建歌单"
        PlaylistDialogPage.Rename -> "修改歌单名称"
        PlaylistDialogPage.Add -> "添加歌曲"
        PlaylistDialogPage.Delete -> "删除歌单"
    }

@Composable
private fun LocalPlaylistContents(
    current: LocalPlaylistLibrary,
    selected: LocalPlaylistSnapshot?,
    busy: Boolean,
    layout: ExperienceLayout,
    onSelect: (String) -> Unit,
    onBrowse: () -> Unit,
    onChangePage: (PlaylistDialogPage) -> Unit,
    onEdit: (PlaylistChange) -> Unit,
    onTrack: (LocalPlaylistMember) -> Unit,
) {
    if (selected == null) {
        TextButton({ onChangePage(PlaylistDialogPage.Create) }, enabled = !busy) { Text("新建歌单") }
        if (current.playlists.isEmpty()) Text("暂无本地歌单")
        LazyColumn(Modifier.heightIn(max = 300.dp)) {
            items(current.playlists, key = { it.id }) { playlist ->
                PlaylistChoice(playlist.name, "${playlist.count} 首", !busy) { onSelect(playlist.id) }
            }
        }
        return
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        TextButton(onBrowse, enabled = !busy) { Text("所有歌单") }
        TextButton({ onChangePage(PlaylistDialogPage.Add) }, enabled = !busy) { Text("添加歌曲") }
        TextButton({ onChangePage(PlaylistDialogPage.Rename) }, enabled = !busy) { Text("改名") }
        TextButton({ onChangePage(PlaylistDialogPage.Delete) }, enabled = !busy) { Text("删除") }
    }
    val rowSlots = LocalTrackSlots.current
    val custom = ExperiencePage.ALBUM in layout.pages
    val slots = layout.surfaceSlots(ExperiencePage.ALBUM)
    LazyColumn(Modifier.heightIn(max = 300.dp)) {
        val songs: LazyListScope.() -> Unit = {
            if (selected.members.isEmpty()) item { Text("歌单还没有歌曲") }
            if (rowSlots.isNotEmpty()) {
                itemsIndexed(selected.members, key = { _, member -> member.reference }) { index, member ->
                    PlaylistMemberRow(
                        member,
                        index,
                        selected.members.lastIndex,
                        busy,
                        customRow = ExperiencePage.TRACK_ROW in layout.pages,
                        onPlay = { onTrack(member) },
                        onMove = { target ->
                            val ids = selected.members.map(LocalPlaylistMember::reference).toMutableList()
                            ids.add(target, ids.removeAt(index))
                            onEdit(PlaylistChange.Reorder(selected.summary.id, ids))
                        },
                        onRemove = { onEdit(PlaylistChange.Remove(selected.summary.id, member.reference)) },
                    )
                }
            }
        }
        if (custom) {
            slots.forEach { slot ->
                when (slot.type) {
                    "collection_songs" -> {
                        songs()
                    }

                    "collection_heading" -> {
                        item(key = "slot:${slot.id}") { Text(selected.summary.name, style = MaterialTheme.typography.titleLarge) }
                    }

                    "collection_summary" -> {
                        item(key = "slot:${slot.id}") { Text("${selected.summary.count} 首歌曲") }
                    }

                    "collection_artwork" -> {
                        item(key = "slot:${slot.id}") {
                            val edge =
                                when (slot.properties["size"]) {
                                    "small" -> 64.dp
                                    "large" -> 144.dp
                                    else -> 96.dp
                                }
                            val cover = remember(selected) { selected.members.firstNotNullOfOrNull { it.song?.cover } }
                            Cover(cover, selected.summary.name, Modifier.size(edge))
                        }
                    }

                    else -> {
                        item(key = "slot:${slot.id}") { Text(stringResource(R.string.experience_library_component_unavailable)) }
                    }
                }
            }
        } else {
            songs()
        }
    }
}

@Composable
private fun PlaylistMemberRow(
    member: LocalPlaylistMember,
    index: Int,
    lastIndex: Int,
    busy: Boolean,
    customRow: Boolean,
    onPlay: () -> Unit,
    onMove: (Int) -> Unit,
    onRemove: () -> Unit,
) {
    val song = member.song
    val slots = LocalTrackSlots.current
    val target = if (customRow && slots.none { it.type == "row_heading" }) Modifier.playlistPlaybackTarget(member, busy, onPlay) else Modifier
    Row(Modifier.fillMaxWidth().then(target), verticalAlignment = Alignment.CenterVertically) {
        if (!customRow) {
            Box(Modifier.weight(1f)) { PlaylistMemberHeading(member, showArtist = true, busy, onPlay) }
            PlaylistMemberMenu(index, lastIndex, busy, onMove, onRemove)
        } else {
            slots.forEach { slot ->
                when (slot.type) {
                    "row_leading" -> {
                        Cover(song?.cover, member.album, Modifier.size(40.dp))
                    }

                    "row_heading" -> {
                        Box(Modifier.weight(1f)) {
                            PlaylistMemberHeading(member, slot.properties["artist"] != "hidden", busy, onPlay)
                        }
                    }

                    "row_duration" -> {
                        song?.let { Text(durationLabel(it.duration), style = MaterialTheme.typography.labelSmall) }
                    }

                    "row_actions" -> {
                        PlaylistMemberMenu(index, lastIndex, busy, onMove, onRemove)
                    }

                    else -> {
                        Text(stringResource(R.string.experience_library_component_unavailable))
                    }
                }
            }
        }
    }
}

private fun Modifier.playlistPlaybackTarget(
    member: LocalPlaylistMember,
    busy: Boolean,
    onPlay: () -> Unit,
): Modifier = heightIn(min = 48.dp).clickable(enabled = member.song != null && !busy, onClick = onPlay).semantics { contentDescription = member.song?.title ?: member.title }

@Composable
private fun PlaylistMemberHeading(
    member: LocalPlaylistMember,
    showArtist: Boolean,
    busy: Boolean,
    onPlay: () -> Unit,
) {
    val song = member.song
    val subtitle =
        when {
            song == null -> "暂不可播放 · ${member.artist} · ${member.album}"
            showArtist -> "${song.artist} · ${song.album}"
            else -> ""
        }
    PlaylistChoice(song?.title ?: member.title, subtitle, song != null && !busy, onPlay)
}

@Composable
private fun PlaylistMemberMenu(
    index: Int,
    lastIndex: Int,
    busy: Boolean,
    onMove: (Int) -> Unit,
    onRemove: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    Box {
        ActionIcon(Icons.Rounded.MoreHoriz, "歌曲操作", { menu = true })
        GlassDropdownMenu(menu, { menu = false }) {
            DropdownMenuItem({ Text("上移") }, {
                menu = false
                onMove(index - 1)
            }, enabled = !busy && index > 0)
            DropdownMenuItem({ Text("下移") }, {
                menu = false
                onMove(index + 1)
            }, enabled = !busy && index < lastIndex)
            DropdownMenuItem({ Text("从歌单移除") }, {
                menu = false
                onRemove()
            }, enabled = !busy)
        }
    }
}

@Composable
private fun PlaylistChoice(
    title: String,
    subtitle: String,
    enabled: Boolean,
    onSelect: () -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(enabled = enabled, onClick = onSelect)
            .padding(vertical = 6.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        Text(title, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge)
        if (subtitle.isNotBlank()) Text(subtitle, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun LocalPlaylistNameField(
    initial: String,
    busy: Boolean,
    onSave: (String) -> Unit,
) {
    var name by rememberSaveable(initial) { mutableStateOf(initial) }
    OutlinedTextField(name, { if (it.length <= LOCAL_PLAYLIST_NAME_LIMIT) name = it }, label = { Text("歌单名称") }, singleLine = true, enabled = !busy)
    TextButton({ onSave(name) }, enabled = !busy && name.isNotBlank()) { Text("保存") }
}

@Composable
private fun LocalPlaylistTrackPicker(
    library: LibrarySnapshot,
    list: LocalPlaylistSnapshot,
    busy: Boolean,
    onAdd: (Song) -> Unit,
) {
    var query by rememberSaveable { mutableStateOf("") }
    val existing = remember(list.members) { list.members.mapNotNullTo(mutableSetOf()) { it.song?.id } }
    val tracks by produceState(emptyList(), library, query, existing) {
        value =
            withContext(Dispatchers.Default) {
                library
                    .matchingSongs(query)
                    .filterNot { it.id in existing }
                    .take(40)
                    .toList()
            }
    }
    OutlinedTextField(query, { if (it.length <= 100) query = it }, label = { Text("搜索本地歌曲") }, singleLine = true, enabled = !busy)
    if (tracks.isEmpty()) Text("没有可以添加的匹配歌曲")
    LazyColumn(Modifier.heightIn(max = 260.dp)) {
        items(tracks, key = { it.id }) { song ->
            PlaylistChoice(song.title, "${song.artist} · ${song.album}", !busy) { onAdd(song) }
        }
    }
}
