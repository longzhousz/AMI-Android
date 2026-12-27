package com.longzhousz.ami.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.longzhousz.ami.SceneController
import com.longzhousz.ami.ScenePreview
import com.longzhousz.ami.acceptsPreview
import com.longzhousz.ami.core.scenes.*
import com.longzhousz.ami.motion.ActionState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val sourceSelectionSaver =
    listSaver<List<SceneSourceRef>, String>(
        save = { refs -> refs.flatMap { listOf(it.source.name, it.kind.name, it.id, it.title, it.owner.orEmpty()) } },
        restore = { fields -> fields.chunked(5).map { SceneSourceRef(SceneSource.valueOf(it[0]), SceneSourceKind.valueOf(it[1]), it[2], it[3], it[4].ifBlank { null }) } },
    )

@Composable
internal fun SceneSpecDialog(
    controller: SceneController,
    draft: SceneDraft?,
    close: () -> Unit,
) {
    val state by controller.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var name by rememberSaveable { mutableStateOf(draft?.spec?.name.orEmpty()) }
    var minutes by rememberSaveable { mutableStateOf(draft?.spec?.targetMinutes?.toString() ?: "30") }
    var mode by rememberSaveable { mutableStateOf(draft?.spec?.mode ?: SceneMode.DYNAMIC) }
    var selected by rememberSaveable(stateSaver = sourceSelectionSaver) { mutableStateOf(draft?.spec?.sources.orEmpty()) }
    val revision = rememberSaveable { mutableStateOf(draft?.revision) }.value
    val stale = revision != draft?.revision
    var provider by rememberSaveable { mutableStateOf(SceneSource.LOCAL) }
    var query by rememberSaveable { mutableStateOf("") }
    var reload by remember { mutableIntStateOf(0) }
    val matches =
        key(controller, provider, reload) {
            val options by produceState<List<SceneSourceRef>?>(null) { value = controller.sources(provider) }
            options?.let { sources -> matchingSources(sources, query.trim()) }
        }
    val preview = remember(controller, scope) { ScenePreview(controller, scope) }
    val pending by preview.pending.collectAsStateWithLifecycle()

    fun currentSpec() = SceneSpec(name.trim(), selected, minutes.toIntOrNull() ?: 0, mode)

    val spec = currentSpec()
    val dismiss = {
        preview.clear()
        close()
    }
    SettingsEditorDialog(
        dismiss,
        title = if (draft == null) "制作听歌场景" else "调整场景条件",
        editing = true,
        keepActionsWithKeyboard = true,
        text = {
            LazyColumn(Modifier.heightIn(max = 510.dp).testTag("scene-spec-fields"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val error = if (stale) "草案已更新，请重新打开条件。" else state.error
                if (error != null) {
                    item {
                        Text(error, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    }
                }
                item {
                    OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth().testTag("scene-name"), label = { Text("按钮名称") }, singleLine = true)
                }
                item {
                    OutlinedTextField(
                        minutes,
                        { minutes = it },
                        Modifier.fillMaxWidth().testTag("scene-minutes"),
                        label = { Text("时长") },
                        supportingText = { Text("1 到 240 分钟") },
                        isError = minutes.isNotBlank() && minutes.toIntOrNull() !in 1..240,
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    )
                }
                item {
                    SceneModePicker(mode) { mode = it }
                }
                item {
                    Text("已选来源 (${selected.size})", style = MaterialTheme.typography.titleSmall)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        selected.forEach { ref ->
                            InputChip(true, { selected -= ref }, { Text("${ref.title} ×") })
                        }
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (source in SceneSource.entries) FilterChip(provider == source, { provider = source }, { Text(source.label()) })
                    }
                    val focus = LocalFocusManager.current
                    LibrarySearchField(query, { query = it }, remember { FocusRequester() }, "搜索来源", "scene-source-search") { focus.clearFocus() }
                }
                sceneSourceRows(provider, matches, query, selected, { selected = it }, { reload++ })
            }
        },
        confirmButton = {
            GlassActionButton(
                if (draft == null) "生成曲序" else "应用条件",
                "生成中",
                if (pending == spec) ActionState.Pending else ActionState.Idle,
                enabled = state.acceptsPreview(pending) && !stale && spec.problem() == null,
            ) {
                preview.submit(spec, revision, matches = { currentSpec() == spec }, onReady = close)
            }
        },
        dismissButton = { TextButton(dismiss) { Text("返回") } },
    )
}

@Composable
private fun matchingSources(
    sources: List<SceneSourceRef>,
    term: String,
): List<SceneSourceRef>? {
    if (term.isEmpty()) return sources
    return key(term) {
        val matches by produceState<List<SceneSourceRef>?>(null) {
            value = withContext(Dispatchers.Default) { sources.findSources(term) }
        }
        matches
    }
}

private fun LazyListScope.sceneSourceRows(
    provider: SceneSource,
    matches: List<SceneSourceRef>?,
    query: String,
    selected: List<SceneSourceRef>,
    onSelect: (List<SceneSourceRef>) -> Unit,
    reload: () -> Unit,
) {
    when {
        matches == null -> {
            item { LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 8.dp)) }
        }

        matches.isEmpty() -> {
            item {
                Text(if (query.isBlank()) "当前没有可选的${provider.label()}来源" else "未找到匹配来源", Modifier.padding(vertical = 8.dp))
                if (query.isBlank()) TextButton({ reload() }) { Text("重新读取") }
            }
        }

        else -> {
            items(matches) { ref ->
                val match = selected.find { it.source == ref.source && it.kind == ref.kind && it.id == ref.id && it.owner == ref.owner }
                val checked = match != null
                Row(
                    Modifier
                        .fillMaxWidth()
                        .toggleable(checked, enabled = checked || selected.size < 24, role = Role.Checkbox) {
                            onSelect(if (it) selected + ref else selected - requireNotNull(match))
                        }.heightIn(min = 48.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(checked, null)
                    Column(Modifier.weight(1f).padding(start = 8.dp)) {
                        Text(ref.title, style = MaterialTheme.typography.bodyMedium)
                        Text(
                            when (ref.kind) {
                                SceneSourceKind.ALBUM -> "专辑"
                                SceneSourceKind.PLAYLIST -> "歌单"
                                SceneSourceKind.FAVORITES -> "收藏"
                            },
                            style = MaterialTheme.typography.labelSmall,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SceneModePicker(
    mode: SceneMode,
    choose: (SceneMode) -> Unit,
) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (choice in SceneMode.entries) FilterChip(mode == choice, { choose(choice) }, { Text(if (choice == SceneMode.DYNAMIC) "动态规则" else "固定曲序") })
    }
    Text(mode.description(), style = MaterialTheme.typography.bodySmall)
}
