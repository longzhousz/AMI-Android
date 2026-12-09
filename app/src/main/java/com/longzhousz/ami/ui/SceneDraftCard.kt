package com.longzhousz.ami.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.longzhousz.ami.SceneController
import com.longzhousz.ami.core.durationLabel
import com.longzhousz.ami.core.scenes.*
import kotlinx.coroutines.launch

@Composable
internal fun SceneDraftCard(
    controller: SceneController,
    onSaved: (String) -> Unit = {},
) {
    val state by controller.state.collectAsStateWithLifecycle()
    val draft = state.draft ?: return
    val scope = rememberCoroutineScope()
    var discard by rememberSaveable(draft.revision) { mutableStateOf(false) }
    var conditions by rememberSaveable(draft.id) { mutableStateOf(false) }
    var picker by rememberSaveable(draft.id) { mutableStateOf<ScenePick?>(null) }
    var replaceIndex by rememberSaveable(draft.revision) { mutableIntStateOf(-1) }
    var page by rememberSaveable(draft.id) { mutableIntStateOf(0) }
    var retry by remember(draft.revision) { mutableStateOf<(suspend () -> Boolean)?>(null) }
    val execute: (suspend () -> Boolean) -> Unit = { action ->
        scope.launch { retry = if (action()) null else action }
    }
    var playing by remember(draft.revision) { mutableStateOf(false) }
    val rev = draft.revision
    val lastPage = (draft.tracks.size - 1).coerceAtLeast(0) / TRACK_PAGE
    val start = page.coerceAtMost(lastPage) * TRACK_PAGE

    Surface(
        Modifier.fillMaxWidth().testTag("assistant-scene-draft"),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = MaterialTheme.colorScheme.onSurface,
    ) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            SceneDraftSummary(draft, state, playing, retry?.let { action -> { execute(action) } })
            SceneDraftTracks(draft, start, !state.busy, { index, action ->
                val track = draft.tracks[index].ref
                when (action) {
                    TrackAction.Pin -> {
                        execute { controller.pin(rev, track) }
                    }

                    TrackAction.Exclude -> {
                        execute { controller.exclude(rev, track) }
                    }

                    TrackAction.Up -> {
                        execute { controller.move(rev, index, index - 1) }
                    }

                    TrackAction.Down -> {
                        execute { controller.move(rev, index, index + 1) }
                    }

                    TrackAction.Replace -> {
                        replaceIndex = index
                        picker = ScenePick.Replace
                    }
                }
            })
            SceneTrackPager(start / TRACK_PAGE, lastPage) { page = it }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton({ conditions = true }, enabled = !state.busy) { Text("调整来源与条件") }
                TextButton({ picker = ScenePick.Pin }, enabled = !state.busy) { Text("选择必听曲目") }
                if (draft.excluded.isNotEmpty()) TextButton({ picker = ScenePick.Restore }, enabled = !state.busy) { Text("已排除 (${draft.excluded.size})") }
                TextButton({ discard = true }, enabled = !state.busy) { Text("放弃草案") }
                TextButton({ execute { controller.reroll(rev) } }, enabled = !state.busy) { Text("重新选曲") }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button({ execute { controller.save(rev).also { if (it) onSaved(draft.spec.name) } } }, enabled = !state.busy && draft.tracks.isNotEmpty()) { Text("保存到首页") }
                OutlinedButton({ execute { controller.playDraft(rev).also { playing = it } } }, enabled = !state.busy && draft.tracks.isNotEmpty()) { Text("播放这版") }
            }
        }
    }
    if (discard) {
        SceneDiscardDialog(draft.spec.name, { discard = false }) {
            execute {
                controller.cancel {
                    controller.state.value.draft
                        ?.revision == rev
                }
            }
        }
    }
    if (conditions) SceneSpecDialog(controller, draft) { conditions = false }
    SceneDraftChoice(controller, draft, picker, replaceIndex, { picker = null }, execute)
}

private const val TRACK_PAGE = 6

private enum class TrackAction { Pin, Exclude, Up, Down, Replace }

private enum class ScenePick { Pin, Restore, Replace }

@Composable
private fun SceneDraftTracks(
    draft: SceneDraft,
    start: Int,
    enabled: Boolean,
    onAction: (Int, TrackAction) -> Unit,
) {
    for (index in start until minOf(start + TRACK_PAGE, draft.tracks.size)) {
        val track = draft.tracks[index]
        val pinned = track.ref in draft.pinned
        key(track.ref) {
            var menu by remember { mutableStateOf(false) }
            HorizontalDivider()
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("${index + 1}", Modifier.widthIn(min = 26.dp), style = MaterialTheme.typography.labelMedium)
                Column(Modifier.weight(1f)) {
                    Text(if (pinned) "${track.title} · 必听" else track.title, style = MaterialTheme.typography.titleSmall)
                    Text(track.detail(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Box {
                    IconButton({ menu = true }, enabled = enabled) { Icon(Icons.Rounded.MoreVert, "调整第 ${index + 1} 首 ${track.title}") }
                    DropdownMenu(menu, { menu = false }) {
                        val entries =
                            listOf(
                                TrackAction.Pin to if (pinned) "取消必听" else "每次必听",
                                TrackAction.Replace to "仅这次换歌",
                                TrackAction.Exclude to "以后排除这首",
                                TrackAction.Up to "上移",
                                TrackAction.Down to "下移",
                            )
                        for ((action, label) in entries) {
                            DropdownMenuItem(
                                { Text(label) },
                                {
                                    menu = false
                                    onAction(index, action)
                                },
                                enabled =
                                    when (action) {
                                        TrackAction.Up -> index > 0
                                        TrackAction.Down -> index < draft.tracks.lastIndex
                                        TrackAction.Replace -> !pinned
                                        else -> true
                                    },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SceneTrackPicker(
    draft: SceneDraft,
    mode: ScenePick,
    original: SceneTrackRef?,
    close: () -> Unit,
    select: (SceneTrackRef?) -> Unit,
) {
    var query by rememberSaveable { mutableStateOf("") }
    val rows =
        remember(draft, mode, original, query) {
            val current = draft.tracks.mapTo(hashSetOf()) { it.ref }
            val byRef = draft.candidates.associateBy(SceneTrack::ref)
            val options =
                when (mode) {
                    ScenePick.Restore -> draft.excluded.map { it to byRef[it] }
                    ScenePick.Pin -> draft.candidates.filterNot { it.ref in draft.pinned }.map { it.ref to it }
                    ScenePick.Replace -> draft.candidates.filterNot { it.ref in current || it.ref in draft.excluded }.map { it.ref to it }
                }
            options.filter { (_, track) -> query.isBlank() || track?.let { "${it.title} ${it.artist} ${it.album}".contains(query.trim(), true) } == true }
        }
    val title =
        when (mode) {
            ScenePick.Pin -> "选择每次必听的录音"
            ScenePick.Replace -> "选择本次替换的录音"
            ScenePick.Restore -> "移出排除清单"
        }
    GlassAlertDialog(
        close,
        title = { Text(title) },
        text = {
            Column {
                OutlinedTextField(query, { query = it }, singleLine = true, label = { Text("歌曲、艺人或专辑") })
                if (rows.isEmpty()) Text("没有符合条件的录音", Modifier.padding(vertical = 12.dp))
                LazyColumn(Modifier.heightIn(max = 380.dp)) {
                    items(rows) { (ref, track) ->
                        Column(Modifier.fillMaxWidth().clickable { select(ref) }.padding(vertical = 10.dp)) {
                            Text(track?.title ?: "原来源中已不可用的曲目", style = MaterialTheme.typography.titleSmall)
                            Text(track?.detail() ?: ref.source.label(), style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        },
        confirmButton = { if (mode == ScenePick.Replace) TextButton({ select(null) }, enabled = rows.isNotEmpty() && query.isBlank()) { Text("随机换一首") } },
        dismissButton = { TextButton(close) { Text("返回") } },
    )
}

private fun SceneTrack.detail() = listOf(artist, album, durationLabel(durationMs), ref.source.label()).filter(String::isNotBlank).joinToString(" · ")

internal fun SceneSource.label() = if (this == SceneSource.LOCAL) "本地" else "网易云"

internal fun SceneMode.description() = if (this == SceneMode.DYNAMIC) "动态 · 每次按条件重新选曲" else "固定 · 每次播放此曲序"

@Composable
private fun SceneDraftSummary(
    draft: SceneDraft,
    state: SceneState,
    playing: Boolean,
    retry: (() -> Unit)?,
) {
    Text(draft.spec.name, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
    Text(draft.spec.sources.joinToString("、") { it.title }, style = MaterialTheme.typography.bodyMedium)
    Text(
        "目标 ${draft.spec.targetMinutes} 分钟 · 实际 ${durationLabel(draft.totalDurationMs)} · ${draft.tracks.size} 首",
        style = MaterialTheme.typography.labelLarge,
    )
    Text(draft.spec.mode.description(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    if (playing) Text("已提交播放", Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.labelMedium)
    if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
    state.error?.let { error ->
        Text(error, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = MaterialTheme.colorScheme.error)
        retry?.let { action -> TextButton(action, enabled = !state.busy) { Text("重试本次操作") } }
    }
}

@Composable
private fun SceneDiscardDialog(
    name: String,
    close: () -> Unit,
    confirm: () -> Unit,
) {
    GlassAlertDialog(
        close,
        title = { Text("放弃「$name」的未保存修改？") },
        confirmButton = {
            TextButton({
                close()
                confirm()
            }) { Text("放弃") }
        },
        dismissButton = { TextButton({ close() }) { Text("继续编辑") } },
    )
}

@Composable
private fun SceneDraftChoice(
    controller: SceneController,
    draft: SceneDraft,
    mode: ScenePick?,
    replaceIndex: Int,
    close: () -> Unit,
    execute: (suspend () -> Boolean) -> Unit,
) {
    if (mode != null) {
        val original = draft.tracks.getOrNull(replaceIndex)?.ref
        if (mode == ScenePick.Replace && original == null) {
            LaunchedEffect(mode) { close() }
        } else {
            SceneTrackPicker(draft, mode, original, { close() }) { chosen ->
                close()
                when (mode) {
                    ScenePick.Pin -> execute { controller.pin(draft.revision, requireNotNull(chosen)) }
                    ScenePick.Restore -> execute { controller.include(draft.revision, requireNotNull(chosen)) }
                    ScenePick.Replace -> execute { controller.replace(draft.revision, requireNotNull(original), chosen) }
                }
            }
        }
    }
}

@Composable
private fun SceneTrackPager(
    page: Int,
    lastPage: Int,
    select: (Int) -> Unit,
) {
    if (lastPage == 0) return
    Row(verticalAlignment = Alignment.CenterVertically) {
        TextButton({ select(page - 1) }, enabled = page > 0) { Text("上一页") }
        Text("${page + 1} / ${lastPage + 1}", style = MaterialTheme.typography.labelMedium)
        TextButton({ select(page + 1) }, enabled = page < lastPage) { Text("下一页") }
    }
}
