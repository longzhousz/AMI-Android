package com.longzhousz.ami.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.longzhousz.ami.R
import com.longzhousz.ami.core.experience.EXPERIENCE_ASSISTANT
import com.longzhousz.ami.core.experience.ExperienceComponent
import com.longzhousz.ami.core.experience.ExperienceLayout
import com.longzhousz.ami.core.experience.ExperienceLayoutState
import com.longzhousz.ami.core.experience.ExperienceLimits
import com.longzhousz.ami.core.experience.ExperiencePage
import com.longzhousz.ami.core.experience.experienceControlDefaults
import com.longzhousz.ami.core.experience.experienceControlNames
import org.json.JSONArray
import org.json.JSONObject

private enum class EditorSection(
    @param:StringRes val title: Int,
) {
    ENTRY(R.string.experience_editor_entry),
    LIBRARY(R.string.experience_page_library),
    NAVIGATION(R.string.experience_editor_navigation),
    PLAYER(R.string.experience_page_player),
    SETTINGS(R.string.experience_page_settings),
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
    sourceNames: Map<String, String>,
    notice: String?,
    applying: Boolean,
    onEdit: (ExperiencePage, JSONArray) -> Unit,
    modifier: Modifier = Modifier,
) {
    var section by rememberSaveable { mutableStateOf(EditorSection.ENTRY) }
    var confirmClear by rememberSaveable { mutableStateOf(false) }
    val enabled = state.writable && !applying
    val layout = state.layout
    val editShell: (JSONObject) -> Unit = { onEdit(ExperiencePage.SHELL, JSONArray().put(it)) }
    Column(modifier.fillMaxWidth()) {
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            EditorSection.entries.forEach { option ->
                FilterChip(
                    section == option,
                    { section = option },
                    { Text(stringResource(option.title)) },
                    modifier = Modifier.testTag("experience-editor-${option.name.lowercase()}"),
                )
            }
        }
        ExperienceNotice(notice)
        key(section) {
            LazyColumn(
                Modifier.fillMaxWidth().weight(1f).testTag("experience-editor-list"),
                contentPadding = PaddingValues(top = 4.dp, bottom = 12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (section == EditorSection.ENTRY) {
                    entrySettings(layout, sourceNames, enabled, editShell) { confirmClear = true }
                } else {
                    editorControls(layout, section, enabled, editShell)
                    val page =
                        when (section) {
                            EditorSection.LIBRARY -> ExperiencePage.LIBRARY
                            EditorSection.PLAYER -> ExperiencePage.PLAYER
                            else -> null
                        }
                    if (page != null) {
                        pageComponents(layout.pages[page].orEmpty(), enabled) { onEdit(page, JSONArray().put(it)) }
                    }
                }
            }
        }
    }
    if (confirmClear) {
        GlassAlertDialog(
            { confirmClear = false },
            title = { Text(stringResource(R.string.experience_clear_optional)) },
            text = { Text(stringResource(R.string.experience_clear_explanation)) },
            confirmButton = {
                TextButton({
                    confirmClear = false
                    editShell(layoutOperation("clear_optional"))
                }, Modifier.testTag("experience-editor-confirm-clear"), enabled = enabled) {
                    Text(stringResource(R.string.experience_editor_confirm))
                }
            },
            dismissButton = { TextButton({ confirmClear = false }) { Text(stringResource(android.R.string.cancel)) } },
        )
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
        AssistantEntrySettings(
            assistant,
            layout.shell.filter { it.type in assistantToolbarOrder },
            enabled,
            onEdit,
        )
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
    toolbar: List<ExperienceComponent>,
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
        if (position == "toolbar" && toolbar.size > 1) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.experience_entry_toolbar_order), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                ReorderComponent(stringResource(R.string.experience_assistant), toolbar, toolbar.indexOf(assistant), enabled, onEdit)
            }
        }
        EditorHeading(R.string.experience_entry_icon)
        EntryOptions(entryIcons, "icon", assistant.properties["icon"] ?: "spark", enabled, onConfigure)
        OutlinedTextField(
            value = label,
            onValueChange = { if (it.length <= ExperienceLimits.TEXT) label = it },
            modifier = Modifier.fillMaxWidth().testTag("experience-editor-assistant-label"),
            enabled = enabled,
            singleLine = true,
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
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        options.forEach { (value, title) ->
            FilterChip(
                selected == value,
                { onConfigure(property, value) },
                { Text(stringResource(title)) },
                modifier = Modifier.testTag("experience-assistant-$property-$value"),
                enabled = enabled,
            )
        }
    }
}

private val entryPositions =
    mapOf(
        "top_end" to R.string.experience_entry_top_end,
        "top_start" to R.string.experience_entry_top_start,
        "bottom_end" to R.string.experience_entry_bottom_end,
        "bottom_start" to R.string.experience_entry_bottom_start,
        "toolbar" to R.string.experience_entry_toolbar,
    )

private val entryIcons =
    mapOf(
        "spark" to R.string.experience_entry_spark,
        "chat" to R.string.experience_entry_chat,
        "music" to R.string.experience_entry_music,
    )

private val assistantToolbarOrder = setOf(EXPERIENCE_ASSISTANT, "library_search", "favorites_search", "discover", "discover_search")

private fun LazyListScope.editorControls(
    layout: ExperienceLayout,
    section: EditorSection,
    enabled: Boolean,
    onEdit: (JSONObject) -> Unit,
) {
    val present = layout.shell.filter { it.type in experienceControlNames && controlSection(it.type) == section }
    val reorderable = present.filter { it.type.startsWith("navigation_") }
    val defaults = experienceControlDefaults.filter { controlSection(it.type) == section }
    val entries = if (reorderable.isEmpty()) defaults else reorderable + defaults.filter { it !in reorderable }
    items(entries, key = { it.id }) { component ->
        val included = layout.hasControl(component.type)
        val title = experienceControlNames.getValue(component.type)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            val index = reorderable.indexOf(component)
            if (index >= 0) {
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

private fun LazyListScope.pageComponents(
    components: List<ExperienceComponent>,
    enabled: Boolean,
    onEdit: (JSONObject) -> Unit,
) {
    if (components.isEmpty()) return
    item { EditorHeading(R.string.experience_editor_custom_components) }
    items(components, key = { "page-${it.id}" }) { component ->
        val name = selectedComponentLabel(component)
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
            ReorderComponent(name, components, components.indexOf(component), enabled, onEdit)
            Text(name, Modifier.weight(1f).padding(start = 4.dp), style = MaterialTheme.typography.bodyMedium)
            TextButton({ onEdit(layoutOperation("remove", component.id)) }, enabled = enabled) {
                Text(stringResource(R.string.experience_editor_remove))
            }
        }
    }
}

@Composable
private fun ReorderComponent(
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
    Row(modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Switch(checked, { onToggle() }, Modifier.testTag(tag).semantics { contentDescription = label }, enabled = enabled)
    }
}

@Composable
private fun EditorHeading(
    @StringRes title: Int,
) {
    Text(stringResource(title), Modifier.padding(start = 4.dp, top = 8.dp), style = MaterialTheme.typography.titleSmall)
}

private fun layoutOperation(
    op: String,
    id: String? = null,
): JSONObject = JSONObject().put("op", op).apply { if (id != null) put("id", id) }
