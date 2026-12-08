package com.longzhousz.ami.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.longzhousz.ami.ExperienceRuntime
import com.longzhousz.ami.R
import com.longzhousz.ami.core.experience.EXPERIENCE_ASSISTANT
import com.longzhousz.ami.core.experience.ExperienceComponent
import com.longzhousz.ami.core.experience.ExperienceLayout
import com.longzhousz.ami.core.experience.ExperienceLayoutState
import com.longzhousz.ami.core.experience.ExperienceLimits
import com.longzhousz.ami.core.experience.ExperiencePage
import com.longzhousz.ami.core.experience.LibraryHeaderProjection
import com.longzhousz.ami.core.experience.experienceControlDefaults
import com.longzhousz.ami.core.experience.experienceControlNames
import com.longzhousz.ami.core.experience.libraryHeader
import org.json.JSONArray
import org.json.JSONObject

private enum class EditorSection(
    @param:StringRes val title: Int,
    val page: ExperiencePage? = null,
) {
    ENTRY(R.string.experience_editor_entry),
    LIBRARY(R.string.experience_page_library, ExperiencePage.LIBRARY),
    NAVIGATION(R.string.experience_editor_navigation),
    PLAYER(R.string.experience_page_player, ExperiencePage.PLAYER),
    ASSISTANT(R.string.experience_assistant, ExperiencePage.ASSISTANT),
    FAVORITES(R.string.composition_favorites, ExperiencePage.FAVORITES),
    ALBUM(R.string.composition_album, ExperiencePage.ALBUM),
    TRACK_ROW(R.string.composition_track_row, ExperiencePage.TRACK_ROW),
    SEARCH(R.string.composition_search, ExperiencePage.SEARCH),
    QUEUE(R.string.composition_queue, ExperiencePage.QUEUE),
    LISTENING(R.string.composition_listening, ExperiencePage.LISTENING),
    SETTINGS(R.string.experience_page_settings, ExperiencePage.SETTINGS),
}

private fun controlSection(type: String): EditorSection =
    when {
        type == EXPERIENCE_ASSISTANT -> EditorSection.ENTRY
        type.startsWith("navigation_") || type == "bottom_navigation" || type.startsWith("mini_") -> EditorSection.NAVIGATION
        type.startsWith("player_") -> EditorSection.PLAYER
        type.startsWith("settings_") -> EditorSection.SETTINGS
        else -> EditorSection.LIBRARY
    }

@Composable
internal fun ExperienceLayoutEditor(
    state: ExperienceLayoutState,
    runtime: ExperienceRuntime,
    notice: String?,
    applying: Boolean,
    selected: ExperienceComponent?,
    initialPage: ExperiencePage?,
    canViewAssistant: Boolean,
    onViewPage: (ExperiencePage) -> Unit,
    modifier: Modifier = Modifier,
) {
    var section by rememberSaveable {
        mutableStateOf(EditorSection.entries.firstOrNull { it.page != null && it.page == initialPage } ?: EditorSection.ENTRY)
    }
    val directNativeSelection = initialPage == ExperiencePage.PLAYER && selected != null && initialPage !in state.layout.pages
    var preview by rememberSaveable { mutableStateOf(directNativeSelection) }
    // A source toggle can change the underlying route while this editor stays open.
    val editVisit = runtime.presentedVisit.collectAsState().value
    var confirmClear by rememberSaveable { mutableStateOf(false) }
    val enabled = state.writable && !applying
    val layout = state.layout
    val headerVisible by runtime.nativeLibraryHeaderVisible.collectAsState()
    val header = remember(layout, headerVisible) { layout.libraryHeader(headerVisible) }
    val editShell: (JSONObject) -> Unit = { runtime.editShellInUi(JSONArray().put(it), state.revision, preview, expectedVisit = editVisit) }
    Column(modifier.fillMaxWidth()) {
        LibrarySegments(
            labels = EditorSection.entries.map { stringResource(it.title) },
            selected = section.ordinal,
            tags = EditorSection.entries.map { "experience-editor-${it.name.lowercase()}" },
            scrollable = true,
        ) { section = EditorSection.entries[it] }
        val page = section.page
        val projection = page?.let { runtime.editorPage(it, state) }
        GlassDisclosure(page != null) {
            EditorPreviewActions(
                preview,
                state,
                enabled,
                page == runtime.presentedPage || (canViewAssistant && page == ExperiencePage.ASSISTANT),
                onPreview = { preview = !preview },
                onView = { page?.let(onViewPage) },
                onManage = { action, id -> runtime.manageInUi(action, id, state.revision) },
            )
        }
        ExperienceNotice(notice)
        key(section, editVisit, selected?.id) {
            val list = rememberLazyListState(initialFirstVisibleItemIndex = editorStartIndex(section, projection?.editableInstances, selected?.id, header))
            val drop = remember(state.revision, section) { mutableStateOf<EditorDrop?>(null) }
            val componentRows =
                if (page != null && projection != null && projection.editable) {
                    compositionEditor(
                        page,
                        projection.editableInstances,
                        runtime.editorTypes(page),
                        state,
                        selected?.id,
                        list,
                        drop,
                        enabled,
                    ) { operation -> runtime.editLayoutInUi(page, JSONArray().put(operation), state.revision, preview, expectedVisit = editVisit) }
                } else {
                    null
                }
            LazyColumn(
                Modifier.fillMaxWidth().weight(1f).testTag("experience-editor-list"),
                state = list,
                contentPadding = PaddingValues(top = 4.dp, bottom = 12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (section == EditorSection.ENTRY) {
                    entrySettings(layout, runtime.sourceNames, enabled, editShell) { confirmClear = true }
                } else {
                    if (section == EditorSection.LIBRARY) {
                        libraryHeaderSettings(header, enabled, editShell) { operation ->
                            runtime.editShellInUi(JSONArray().put(operation), state.revision, preview = true, expectedVisit = editVisit)
                        }
                    }
                    componentRows?.invoke(this)
                    editorControls(layout, section, header, enabled, editShell)
                }
            }
        }
    }
    GlassDialogHost(confirmClear) {
        GlassAlertDialog(
            { confirmClear = false },
            title = { Text(stringResource(R.string.experience_clear_optional)) },
            text = { Text(stringResource(R.string.experience_clear_explanation)) },
            confirmButton = {
                TextButton({
                    if (confirmClear) {
                        confirmClear = false
                        editShell(layoutOperation("clear_optional"))
                    }
                }, Modifier.testTag("experience-editor-confirm-clear"), enabled = enabled) {
                    Text(stringResource(R.string.experience_editor_confirm))
                }
            },
            dismissButton = { TextButton({ confirmClear = false }) { Text(stringResource(android.R.string.cancel)) } },
        )
    }
}

private fun editorStartIndex(
    section: EditorSection,
    components: List<ExperienceComponent>?,
    selectedId: String?,
    header: LibraryHeaderProjection,
): Int {
    val selectedIndex = components?.indexOfFirst { it.id == selectedId } ?: -1
    if (selectedIndex < 0) return 0
    val headerItems = if (section == EditorSection.LIBRARY) header.controls.size + 1 else 0
    return selectedIndex + 1 + headerItems
}

@Composable
private fun EditorPreviewActions(
    preview: Boolean,
    state: ExperienceLayoutState,
    enabled: Boolean,
    canView: Boolean,
    onPreview: () -> Unit,
    onView: () -> Unit,
    onManage: (String, String?) -> Unit,
) {
    val checked = preview || state.previewing
    val canToggle = enabled && !state.previewing
    Row(Modifier.horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
        Row(
            Modifier
                .heightIn(min = 48.dp)
                .clip(GlassFieldShape)
                .toggleable(checked, enabled = canToggle, role = Role.Switch) { onPreview() }
                .padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            GlassSwitchThumb(checked, canToggle) { onPreview() }
            Text("预览编辑", style = MaterialTheme.typography.labelLarge)
        }
        ExperienceRevertButton(state, enabled, onManage)
        if (canView) TextButton(onView, Modifier.heightIn(min = 48.dp)) { Text("查看页面") }
    }
}

private fun LazyListScope.entrySettings(
    layout: ExperienceLayout,
    sourceNames: Map<String, String>,
    enabled: Boolean,
    onEdit: (JSONObject) -> Unit,
    onClear: () -> Unit,
) {
    item { EditorHeading(R.string.experience_editor_sources) }
    items(sourceNames.entries.toList(), key = { it.key }) { (id, name) ->
        val visible = layout.showsSource(id)
        EditorToggle(name, visible, enabled, "experience-source-$id") {
            onEdit(layoutOperation(if (visible) "hide_source" else "show_source", id))
        }
    }
    item {
        val assistant = layout.shell.first { it.type == EXPERIENCE_ASSISTANT }
        AssistantEntrySettings(assistant, enabled, onEdit)
    }
    item {
        OutlinedButton(onClear, Modifier.heightIn(min = 48.dp).testTag("experience-editor-clear"), enabled = enabled && layout.shell.size > 1) {
            Text(stringResource(R.string.experience_clear_optional))
        }
    }
}

@Composable
private fun AssistantEntrySettings(
    assistant: ExperienceComponent,
    enabled: Boolean,
    onEdit: (JSONObject) -> Unit,
) {
    val appliedLabel = assistant.properties["label"].orEmpty()
    var label by rememberSaveable(appliedLabel) { mutableStateOf(appliedLabel) }
    val position = assistant.properties["position"] ?: "top_end"
    val onConfigure: (String, String) -> Unit = { property, value ->
        onEdit(layoutOperation("configure", assistant.id).put("properties", JSONObject().put(property, value)))
    }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        EditorHeading(R.string.experience_entry_position)
        EntryOptions(entryPositions, "position", position, enabled, onConfigure)
        EditorHeading(R.string.experience_entry_icon)
        EntryOptions(entryIcons, "icon", assistant.properties["icon"] ?: "spark", enabled, onConfigure)
        OutlinedTextField(
            value = label,
            onValueChange = { if (it.length <= ExperienceLimits.TEXT) label = it },
            modifier = Modifier.fillMaxWidth().testTag("experience-editor-assistant-label"),
            enabled = enabled,
            singleLine = true,
            shape = GlassFieldShape,
            colors = glassFieldColors(),
            label = { Text(stringResource(R.string.experience_entry_label)) },
        )
        TextButton({ onConfigure("label", label.trim()) }, Modifier.heightIn(min = 48.dp).testTag("experience-editor-apply-label"), enabled = enabled && label.trim() != appliedLabel) {
            Text(stringResource(R.string.experience_entry_apply_label))
        }
    }
}

@Composable
private fun EntryOptions(
    options: Map<String, Int>,
    property: String,
    selected: String,
    enabled: Boolean,
    onConfigure: (String, String) -> Unit,
) {
    val cellWidth =
        with(LocalDensity.current) {
            MaterialTheme.typography.bodyLarge.fontSize
                .toDp()
        } * 4 + 68.dp
    BoxWithConstraints(
        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = .6f), GlassFieldShape).padding(4.dp),
    ) {
        val columns = (maxWidth / cellWidth).toInt().coerceIn(1, options.size)
        FlowRow(Modifier.fillMaxWidth().selectableGroup(), maxItemsInEachRow = columns) {
            options.forEach { (value, title) ->
                GlassChoiceRow(
                    title = stringResource(title),
                    selected = selected == value,
                    enabled = enabled,
                    modifier = Modifier.weight(1f).testTag("experience-assistant-$property-$value"),
                ) { onConfigure(property, value) }
            }
        }
    }
}

private val entryPositions =
    mapOf(
        "top_start" to R.string.experience_entry_top_start,
        "top_end" to R.string.experience_entry_top_end,
        "bottom_start" to R.string.experience_entry_bottom_start,
        "bottom_end" to R.string.experience_entry_bottom_end,
        "toolbar" to R.string.experience_entry_toolbar,
    )

private val entryIcons =
    mapOf(
        "spark" to R.string.experience_entry_spark,
        "chat" to R.string.experience_entry_chat,
        "music" to R.string.experience_entry_music,
    )

private fun LazyListScope.libraryHeaderSettings(
    header: LibraryHeaderProjection,
    enabled: Boolean,
    onEdit: (JSONObject) -> Unit,
    onPreview: (JSONObject) -> Unit,
) {
    item {
        EditorHeading(R.string.experience_library_header)
        val locationHint =
            when {
                header.controls.any { it.hiddenReason == "different_surface" } -> R.string.experience_header_off_page
                header.controls.any { it.hiddenReason == "header_collapsed" } -> R.string.experience_header_collapsed
                else -> null
            }
        locationHint?.let { Text(stringResource(it), style = MaterialTheme.typography.bodySmall) }
    }
    header.controls.forEachIndexed { index, control ->
        item(key = "header-${control.type}") {
            val title = experienceControlNames.getValue(control.type)
            Column {
                EditorToggle(title, control.id != null, enabled, "experience-control-${control.type}") {
                    val operation = control.id?.let { layoutOperation("remove", it) } ?: layoutOperation("add", control.restoreId).put("type", control.type)
                    onEdit(operation)
                }
                val anchor = control.anchorId
                GlassDisclosure(anchor != null) {
                    val group = stringResource(if (control.type == "source_switch") R.string.experience_header_sources else R.string.experience_header_views)
                    val label = stringResource(if (index == 0) R.string.experience_header_preview_below else R.string.experience_header_preview_above, group)
                    TextButton(
                        {
                            val field = if (index == 0) "afterId" else "beforeId"
                            if (anchor != null) onPreview(layoutOperation("move", control.id).put(field, anchor))
                        },
                        Modifier.heightIn(min = 48.dp).testTag("library-header-move-${control.id}"),
                        enabled = enabled && anchor != null,
                    ) { Text(label) }
                }
                when (control.hiddenReason) {
                    "single_source" -> Text(stringResource(R.string.experience_header_one_source))
                    "source_hidden" -> Text(stringResource(R.string.experience_header_local_hidden))
                }
            }
        }
    }
}

private fun LazyListScope.editorControls(
    layout: ExperienceLayout,
    section: EditorSection,
    header: LibraryHeaderProjection,
    enabled: Boolean,
    onEdit: (JSONObject) -> Unit,
) {
    val present = layout.shell.filter { it.type in experienceControlNames && controlSection(it.type) == section }
    val defaults = experienceControlDefaults.filter { controlSection(it.type) == section }
    val entries = (present + defaults.filter { candidate -> present.none { it.id == candidate.id } }).filterNot { entry -> header.controls.any { it.type == entry.type } }
    items(entries, key = { it.id }) { component ->
        val included = layout.hasControl(component.type)
        val title = experienceControlNames.getValue(component.type)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            val reorderable = entries.filter { it in present && shellOrderGroup(it.type) == shellOrderGroup(component.type) }
            val index = reorderable.indexOf(component)
            if (index >= 0 && reorderable.size > 1 && shellOrderGroup(component.type) != null) {
                ReorderComponent(title, reorderable, index, enabled, onEdit)
            }
            EditorToggle(title, included, enabled, "experience-control-${component.type}", Modifier.weight(1f)) {
                if (included) {
                    onEdit(layoutOperation("remove", component.id))
                } else {
                    onEdit(layoutOperation("add", component.id).put("type", component.type))
                }
            }
        }
    }
}

@Composable
internal fun ReorderComponent(
    title: String,
    components: List<ExperienceComponent>,
    index: Int,
    enabled: Boolean,
    onEdit: (JSONObject) -> Unit,
) {
    val id = components[index].id
    ActionIcon(
        Icons.Rounded.KeyboardArrowUp,
        stringResource(R.string.experience_editor_move_up, title),
        { onEdit(layoutOperation("move", id).put("beforeId", components[index - 1].id)) },
        enabled = enabled && index > 0,
        glass = false,
    )
    ActionIcon(
        Icons.Rounded.KeyboardArrowDown,
        stringResource(R.string.experience_editor_move_down, title),
        { onEdit(layoutOperation("move", id).put("afterId", components[index + 1].id)) },
        enabled = enabled && index < components.lastIndex,
        glass = false,
    )
}

@Composable
private fun EditorToggle(
    label: String,
    checked: Boolean,
    enabled: Boolean,
    tag: String,
    modifier: Modifier = Modifier,
    onToggle: () -> Unit,
) {
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .testTag(tag)
            .toggleable(checked, enabled = enabled, role = Role.Switch) { onToggle() }
            .padding(horizontal = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        GlassSwitchThumb(checked, enabled) { onToggle() }
    }
}

@Composable
private fun EditorHeading(
    @StringRes title: Int,
) {
    Text(
        stringResource(title),
        Modifier.padding(start = 4.dp, top = 12.dp, bottom = 2.dp).semantics { heading() },
        style = MaterialTheme.typography.titleMedium,
    )
}

internal fun layoutOperation(
    op: String,
    id: String? = null,
): JSONObject = JSONObject().put("op", op).apply { if (id != null) put("id", id) }

private fun shellOrderGroup(type: String): String? =
    when {
        type.startsWith("navigation_") -> "navigation"
        type == "mini_play" || type == "mini_next" -> "mini"
        type in setOf("library_search", "discover") -> "toolbar"
        type in setOf("discover_fm", "discover_daily", "discover_search") -> "discover"
        type in com.longzhousz.ami.core.experience.PlayerTransportTypes -> "transport"
        type == "player_close" || type == "player_more" -> "player_header"
        else -> null
    }
