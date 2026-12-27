package com.longzhousz.ami.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DragHandle
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.longzhousz.ami.NEXT_LYRIC_LINE
import com.longzhousz.ami.PREVIOUS_LYRIC_LINE
import com.longzhousz.ami.R
import com.longzhousz.ami.REPLAY_CURRENT_LINE
import com.longzhousz.ami.SHUFFLE_LOCAL_FAVORITES
import com.longzhousz.ami.core.experience.*
import org.json.JSONObject

@Composable
internal fun compositionEditor(
    page: ExperiencePage,
    components: List<ExperienceComponent>,
    types: List<ExperienceCatalog.ComponentType>,
    state: ExperienceLayoutState,
    selectedId: String?,
    list: LazyListState,
    drop: MutableState<EditorDrop?>,
    enabled: Boolean,
    onEdit: (JSONObject) -> Unit,
): LazyListScope.() -> Unit {
    val byType = types.associateBy { it.id }
    val labels = editorComponentLabels(components, byType)
    val occupied =
        state.layout.pages.values
            .flatten()
            .mapTo(mutableSetOf()) { it.id } + components.map { it.id }
    val insertable = if (page in nativeSlotPages) types.filter { type -> components.none { it.type == type.id } } else types
    var adjustingId by rememberSaveable(page, selectedId) { mutableStateOf(selectedId) }
    GlassDialogHost(components.firstOrNull { it.id == adjustingId }) { node ->
        AdjustComponent(page, node, components, byType, labels, insertable, occupied, enabled, { adjustingId = null }, onEdit)
    }
    return {
        item(key = "compose-actions") {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                InsertComponent(insertable, occupied, enabled, onEdit)
                if (page == ExperiencePage.PLAYER) {
                    ChoiceMenu("播放器样例", listOf("commute" to "通勤播放器", "lyrics_first" to "歌词优先"), enabled) {
                        onEdit(JSONObject().put("op", "player_sample").put("name", it))
                    }
                }
                if (page in state.layout.pages) {
                    TextButton({ onEdit(JSONObject().put("op", "reset_page")) }, enabled = enabled) { Text("恢复此页默认") }
                }
            }
            if (components.size > 1) {
                Text("长按组件拖动，或点组件选择放置位置", style = MaterialTheme.typography.labelMedium)
            }
        }
        items(components, key = { "node-" + it.id }) { node ->
            val siblings = components.filter { it.parentId == node.parentId }
            val depth = generateSequence(node) { child -> components.firstOrNull { it.id == child.parentId } }.take(ExperienceLimits.DEPTH).count() - 1
            val title = labels.getValue(node.id)
            val dropColor = MaterialTheme.colorScheme.primary
            val row =
                Modifier
                    .fillMaxWidth()
                    .padding(start = (depth * 8).dp)
                    .background(
                        if (node.isGroup) MaterialTheme.colorScheme.secondaryContainer.copy(alpha = .6f) else MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = .55f),
                        RoundedCornerShape(18.dp),
                    ).drawBehind {
                        val mark = drop.value?.takeIf { it.targetId == node.id } ?: return@drawBehind
                        val line = 2.dp.toPx()
                        when (mark.side) {
                            EditorDropSide.Before -> drawLine(dropColor, Offset.Zero, Offset(size.width, 0f), line)
                            EditorDropSide.After -> drawLine(dropColor, Offset(0f, size.height), Offset(size.width, size.height), line)
                            EditorDropSide.Inside -> drawRect(dropColor, style = Stroke(line))
                        }
                    }
            Row(row, verticalAlignment = Alignment.CenterVertically) {
                TextButton(
                    { adjustingId = node.id },
                    Modifier.weight(1f).testTag("edit-node-" + node.id).editorDrag(page, node, components, list, drop, enabled, onEdit),
                    enabled = enabled,
                ) {
                    Icon(Icons.Rounded.DragHandle, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(title, Modifier.weight(1f), style = if (node.isGroup) MaterialTheme.typography.titleSmall else MaterialTheme.typography.bodyMedium)
                }
                ReorderComponent(title, siblings, siblings.indexOf(node), enabled, onEdit)
            }
        }
    }
}

@Composable
private fun Modifier.editorDrag(
    page: ExperiencePage,
    node: ExperienceComponent,
    components: List<ExperienceComponent>,
    list: LazyListState,
    drop: MutableState<EditorDrop?>,
    enabled: Boolean,
    onEdit: (JSONObject) -> Unit,
): Modifier {
    val submit by rememberUpdatedState(onEdit)
    return pointerInput(node, components, drop, enabled) {
        if (!enabled) return@pointerInput
        val key = "node-" + node.id
        detectDragGesturesAfterLongPress(
            onDragStart = { drop.value = null },
            onDragCancel = { drop.value = null },
            onDragEnd = {
                val destination = drop.value
                drop.value = null
                destination?.let { submit(it.move(node.id)) }
            },
        ) { change, _ ->
            change.consume()
            val layout = list.layoutInfo
            val source = layout.visibleItemsInfo.firstOrNull { it.key == key }
            // The title button is centered vertically in the lazy item alongside the arrow buttons.
            val y = source?.let { it.offset + (it.size - size.height) / 2f + change.position.y }
            val hit =
                y?.takeIf { it >= layout.viewportStartOffset && it < layout.viewportEndOffset }?.let { cursor ->
                    layout.visibleItemsInfo.firstOrNull { cursor >= it.offset && cursor < it.offset + it.size }
                }
            val target = components.firstOrNull { "node-" + it.id == hit?.key }
            drop.value = if (y == null || hit == null || target == null) null else editorDropAt(page, components, node, target, hit.offset, hit.size, y)
        }
    }
}

@Composable
private fun AdjustComponent(
    page: ExperiencePage,
    node: ExperienceComponent,
    components: List<ExperienceComponent>,
    types: Map<String, ExperienceCatalog.ComponentType>,
    labels: Map<String, String>,
    insertable: List<ExperienceCatalog.ComponentType>,
    occupied: Set<String>,
    enabled: Boolean,
    dismiss: () -> Unit,
    onEdit: (JSONObject) -> Unit,
) {
    val send: (JSONObject) -> Unit = { operation ->
        dismiss()
        onEdit(operation)
    }
    val candidates =
        components.filter { other ->
            generateSequence(other) { child -> components.firstOrNull { it.id == child.parentId } }.none { it.id == node.id }
        }
    val nestable = node.type.canNestOn(page)
    val targets = candidates.filter { nestable || it.parentId == null }.map { it.id to labels.getValue(it.id) }

    fun relocate(
        anchor: String,
        field: String,
    ) {
        val parent = candidates.first { it.id == anchor }.parentId ?: ExperienceLimits.ROOT
        send(layoutOperation("move", node.id).put("parentId", parent).put(field, anchor))
    }
    GlassAlertDialog(
        dismiss,
        title = { Text(componentName(node, types)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(node.id, style = MaterialTheme.typography.labelMedium)
                if (node.type == "play_controls") {
                    TextButton({ send(layoutOperation("expand", node.id)) }, Modifier.testTag("expand-" + node.id), enabled = enabled) { Text("展开原生播放控件") }
                }
                val groups = candidates.filter { it.isGroup }.map { it.id to labels.getValue(it.id) }
                if (nestable && (groups.isNotEmpty() || node.parentId != null)) {
                    ChoiceMenu("移入分组", listOf(ExperienceLimits.ROOT to "页面根") + groups, enabled) {
                        send(layoutOperation("move", node.id).put("parentId", it))
                    }
                }
                ChoiceMenu("移到组件之前", targets, enabled) { relocate(it, "beforeId") }
                ChoiceMenu("移到组件之后", targets, enabled) { relocate(it, "afterId") }
                InsertComponent(insertable, occupied, enabled, send, "在上方插入", node.parentId, "beforeId", node.id)
                InsertComponent(insertable, occupied, enabled, send, "在下方插入", node.parentId, "afterId", node.id)
                if (node.isGroup) InsertComponent(insertable, occupied, enabled, send, "添加到组内", node.id)
                types[node.type]?.let { ComponentProperties(node, it, enabled, send) }
                TextButton({ send(layoutOperation("remove", node.id)) }, enabled = enabled) {
                    Text(if (node.isGroup) "移除分组和组内成员" else "移除组件")
                }
            }
        },
        confirmButton = { TextButton(dismiss) { Text("完成") } },
    )
}

@Composable
private fun ComponentProperties(
    node: ExperienceComponent,
    type: ExperienceCatalog.ComponentType,
    enabled: Boolean,
    onEdit: (JSONObject) -> Unit,
) {
    for ((key, spec) in type.properties) {
        val value = node.properties[key] ?: spec.default
        val set: (String) -> Unit = {
            onEdit(layoutOperation("configure", node.id).put("properties", JSONObject().put(key, it)))
        }
        if (spec.options.isNotEmpty()) {
            val name =
                when (key) {
                    "gap" -> stringResource(R.string.experience_group_gap)
                    "sectionGap" -> stringResource(R.string.experience_section_gap)
                    else -> propertyNames[key] ?: spec.description
                }
            ChoiceMenu(
                "$name · ${componentOptionLabel(node, key, value)}",
                spec.options.map { it to componentOptionLabel(node, key, it) },
                enabled,
                set,
            )
        } else {
            var input by rememberSaveable(node.id, key, value) { mutableStateOf(value) }
            OutlinedTextField(
                input,
                { if (it.length <= ExperienceLimits.TEXT) input = it },
                modifier = Modifier.fillMaxWidth(),
                enabled = enabled,
                label = { Text(spec.description) },
                singleLine = true,
                shape = GlassFieldShape,
                colors = glassFieldColors(),
            )
            TextButton({ set(input) }, enabled = enabled && spec.accepts(input) && input != value) { Text("应用文字") }
        }
    }
    if (type.clickActions.isNotEmpty()) {
        val selected = actionNames[node.binding]?.let { "点击动作 · $it" } ?: "点击动作"
        ChoiceMenu(selected, listOf("" to "清除绑定") + type.clickActions.map { it to (actionNames[it] ?: it) }, enabled) {
            onEdit(layoutOperation("bind", node.id).put("binding", it.takeIf(String::isNotEmpty) ?: JSONObject.NULL))
        }
    }
}

@Composable
private fun componentOptionLabel(
    node: ExperienceComponent,
    key: String,
    value: String,
): String {
    if (!node.isGroup) return optionNames[value] ?: value
    val name = groupOptionNames[value]?.let { stringResource(it) } ?: optionNames[value] ?: value
    val dp =
        when (key) {
            "gap" -> ExperienceSpacing.groupGap(value)
            "sectionGap" -> ExperienceSpacing.sectionGap(value, node.groupStyle.gapDp)
            else -> return name
        }
    return stringResource(R.string.experience_group_spacing_value, name, dp)
}

private val groupOptionNames =
    mapOf(
        "tight" to R.string.experience_spacing_tight,
        "section" to R.string.experience_spacing_section,
        "spacious" to R.string.experience_spacing_spacious,
        "inherit" to R.string.experience_spacing_inherit,
        "floating" to R.string.experience_surface_floating,
        "group" to R.string.experience_surface_group,
        "panel" to R.string.experience_surface_panel,
        "solid" to R.string.experience_surface_solid,
        "card" to R.string.experience_surface_card,
    )

private val propertyNames = mapOf("align" to "对齐", "surface" to "表面", "size" to "大小", "emphasis" to "强调", "artist" to "艺人", "source" to "来源", "cover" to "封面")
private val optionNames =
    mapOf(
        "compact" to "紧凑",
        "regular" to "常规",
        "start" to "起始",
        "center" to "居中",
        "end" to "末端",
        "plain" to "平面",
        "small" to "小",
        "medium" to "中",
        "large" to "大",
        "quiet" to "弱",
        "default" to "标准",
        "strong" to "强",
        "visible" to "显示",
        "hidden" to "隐藏",
        "local" to "本地",
        "netease" to "网易云",
    )

private val actionNames =
    mapOf(
        REPLAY_CURRENT_LINE to "重听当前歌词",
        PREVIOUS_LYRIC_LINE to "上一句歌词",
        NEXT_LYRIC_LINE to "下一句歌词",
        SHUFFLE_LOCAL_FAVORITES to "随机播放本地收藏",
    )

internal val ExperienceComponent.displayLabel: String?
    get() = properties["label"]?.takeIf(String::isNotBlank) ?: actionNames[binding]

private fun typeName(type: ExperienceCatalog.ComponentType): String =
    when (type.id) {
        "row" -> "横向组"
        "column" -> "纵向组"
        else -> type.description.removeSuffix("。")
    }

private fun editorComponentLabels(
    components: List<ExperienceComponent>,
    types: Map<String, ExperienceCatalog.ComponentType>,
): Map<String, String> {
    val titles = components.associate { it.id to componentName(it, types) }
    val counts = titles.values.groupingBy { it }.eachCount()
    return titles.mapValues { (id, title) -> if (counts.getValue(title) > 1) "$title · $id" else title }
}

private fun componentName(
    node: ExperienceComponent,
    types: Map<String, ExperienceCatalog.ComponentType>,
): String = node.displayLabel ?: types[node.type]?.let(::typeName) ?: node.type + "（不可用）"

@Composable
private fun InsertComponent(
    types: List<ExperienceCatalog.ComponentType>,
    occupied: Set<String>,
    enabled: Boolean,
    onEdit: (JSONObject) -> Unit,
    label: String = "添加组件",
    parent: String? = null,
    anchorField: String? = null,
    anchor: String? = null,
) {
    ChoiceMenu(label, types.filter { parent == null || it.id != "album_shelf" }.map { it.id to typeName(it) }, enabled) { type ->
        val id = generateSequence(1, Int::inc).map { type.take(32) + "_" + it }.first { it !in occupied }
        val operation = layoutOperation("add", id).put("type", type)
        parent?.let { operation.put("parentId", it) }
        if (anchorField != null) operation.put(anchorField, anchor)
        onEdit(operation)
    }
}

@Composable
private fun ChoiceMenu(
    label: String,
    items: List<Pair<String, String>>,
    enabled: Boolean,
    onChoose: (String) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Box {
        GlassDropdownMenu(
            open,
            { open = false },
            kind = GlassMenuKind.Select,
            onReopen = { open = true },
            trigger = {
                TextButton(
                    { open = true },
                    enabled = enabled && items.isNotEmpty(),
                    modifier = Modifier.heightIn(min = 48.dp),
                    colors = ButtonDefaults.textButtonColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = .7f)),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                ) {
                    Text(label, Modifier.weight(1f, fill = false))
                    Spacer(Modifier.width(6.dp))
                    Icon(Icons.Rounded.ExpandMore, null, Modifier.size(18.dp).glassMenuChevron())
                }
            },
        ) {
            for ((id, name) in items) {
                DropdownMenuItem(text = { Text(name) }, onClick = {
                    open = false
                    onChoose(id)
                }, modifier = Modifier.testTag("choose-" + id))
            }
        }
    }
}
