package com.longzhousz.ami.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.longzhousz.ami.AmiViewModel
import com.longzhousz.ami.ExperienceChatState
import com.longzhousz.ami.R
import com.longzhousz.ami.core.experience.ExperienceComponent
import com.longzhousz.ami.core.experience.ExperienceLayoutState
import com.longzhousz.ami.core.experience.ExperiencePage
import kotlinx.coroutines.flow.first

/** Only this optional portion participates in edits. History, composer and recovery keep their owner. */
@Composable
internal fun AssistantLayoutHeader(
    state: ExperienceLayoutState,
    components: List<ExperienceComponent>,
    maxHeight: Dp,
    onEdit: () -> Unit,
    onUndo: () -> Unit,
    selectedControl: String? = null,
    title: @Composable () -> Unit,
) {
    if (components.isEmpty() && selectedControl == null) return
    val children = remember(components) { components.groupBy(ExperienceComponent::parentId) }
    Column(Modifier.fillMaxWidth().heightIn(max = maxHeight).verticalScroll(rememberScrollState())) {
        if (selectedControl != null) {
            TextButton(onEdit, Modifier.heightIn(min = 48.dp).testTag("experience-adjust-selected"), enabled = state.writable) {
                Text(stringResource(R.string.experience_adjust_selected_control, selectedControl))
            }
        }
        AssistantGroupChildren(null, children) { node ->
            when (node.type) {
                "assistant_title" -> title()
                "assistant_edit" -> TextButton(onEdit, Modifier.heightIn(min = 48.dp).testTag("assistant-edit-page")) { Text("编辑当前页面") }
                "assistant_undo" -> TextButton(onUndo, Modifier.heightIn(min = 48.dp), enabled = state.canUndo && state.writable) { Text("撤销最近调整") }
                else -> Text("组件暂不可用")
            }
        }
    }
}

@Composable
private fun AssistantGroupChildren(
    parent: String?,
    children: Map<String?, List<ExperienceComponent>>,
    leaf: @Composable (ExperienceComponent) -> Unit,
) {
    children[parent].orEmpty().forEach { node ->
        key(node.id) {
            if (node.isGroup) {
                if (!children[node.id].isNullOrEmpty()) {
                    ExperienceGroup(node) { AssistantGroupChildren(node.id, children, leaf) }
                }
            } else {
                leaf(node)
            }
        }
    }
}

@Composable
internal fun AssistantVisitEffect(
    model: AmiViewModel,
    manageOnly: Boolean,
) {
    if (manageOnly) return
    DisposableEffect(model) {
        model.experienceRuntime.setAssistantVisible(true)
        onDispose {
            model.experienceRuntime.setAssistantVisible(false)
            model.experienceChat.finishConfirmation(false)
        }
    }
}

@Composable
internal fun ColumnScope.AssistantConversationLayout(
    model: AmiViewModel,
    layout: ExperienceLayoutState,
    chat: ExperienceChatState,
    reading: AssistantReadingState,
    enteredAfter: Long,
    selected: ExperienceComponent?,
    optionalHeaderHeight: Dp,
    notice: String?,
    running: Boolean,
    onEdit: () -> Unit,
    onManage: (String, String?) -> Unit,
    onName: () -> Unit,
) {
    val runtime = model.experienceRuntime
    val components = remember(layout) { runtime.editorPage(ExperiencePage.ASSISTANT, layout).displayedInstances }
    val nativeControl =
        if (selected != null && runtime.presentedPage == ExperiencePage.PLAYER && ExperiencePage.PLAYER !in layout.layout.pages) {
            when (selected.type) {
                "favorite_toggle" -> stringResource(R.string.experience_favorite_control)
                "play_pause" -> stringResource(R.string.player_play)
                "previous_track" -> stringResource(R.string.player_previous)
                "next_track" -> stringResource(R.string.player_next)
                else -> null
            }
        } else {
            null
        }
    val list = rememberAssistantHistoryList(chat, reading)
    val hideTitle = reading.titleHidden
    val userScroll =
        remember(list) {
            object : NestedScrollConnection {
                override fun onPostScroll(
                    consumed: Offset,
                    available: Offset,
                    source: NestedScrollSource,
                ): Offset {
                    if (source == NestedScrollSource.UserInput && consumed.y != 0f) {
                        reading.stopFollowingTurn()
                        if (list.canScrollBackward) reading.showTitle(false)
                    }
                    return Offset.Zero
                }
            }
        }
    LaunchedEffect(list, hideTitle) {
        if (hideTitle) {
            snapshotFlow { list.layoutInfo.totalItemsCount > 0 && !list.canScrollBackward }.first { it }
            reading.showTitle(true)
        }
    }
    val tools = remember(components, hideTitle) { if (hideTitle) assistantToolsWithoutTitle(components) else components }
    // Reserve the composer's height before allocating space to optional tools and conversation history.
    Column(Modifier.weight(1f).fillMaxWidth().clipToBounds()) {
        CompositionLocalProvider(
            LocalExperienceGroupReport provides { id, lines, gap -> runtime.reportGroupLayout(ExperiencePage.ASSISTANT, layout.revision, id, lines, gap) },
        ) {
            AssistantLayoutHeader(layout, tools, optionalHeaderHeight, onEdit, { onManage("undo", null) }, nativeControl) {
                AssistantTitle(false, false, selected)
            }
        }
        AssistantHistory(chat, Modifier.weight(1f).nestedScroll(userScroll), reading, list, enteredAfter, model::openResultPage)
        ExperienceNotice(notice)
        if (layout.hasUnsavedChanges) {
            PendingExperienceLayout(layout, !running, onManage) {
                if (layout.activeId == null) onName() else onManage("save", null)
            }
        }
    }
}

// Retain only ancestors of visible controls so a nested title cannot leave an empty glass group.
private fun assistantToolsWithoutTitle(components: List<ExperienceComponent>): List<ExperienceComponent> {
    val byId = components.associateBy { it.id }
    val keep = mutableSetOf<String>()
    for (leaf in components.filter { !it.isGroup && it.type != "assistant_title" }) {
        var node: ExperienceComponent? = leaf
        while (node != null && keep.add(node.id)) node = byId[node.parentId]
    }
    return components.filter { it.id in keep }
}
