package com.longzhousz.ami.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.longzhousz.ami.AmiViewModel
import com.longzhousz.ami.ChatRecovery
import com.longzhousz.ami.ExperienceChatState
import com.longzhousz.ami.R
import com.longzhousz.ami.core.experience.ExperienceComponent
import com.longzhousz.ami.core.experience.ExperienceLayoutState
import com.longzhousz.ami.core.experience.ExperiencePage
import com.longzhousz.ami.core.similarMusicDraft
import com.longzhousz.ami.visibleReferenceSong

/** Only this optional portion participates in edits. History, composer and recovery keep their owner. */
@Composable
internal fun AssistantLayoutHeader(
    state: ExperienceLayoutState,
    components: List<ExperienceComponent>,
    onEdit: () -> Unit,
    onUndo: () -> Unit,
    title: @Composable () -> Unit,
) {
    val children = remember(components) { components.groupBy(ExperienceComponent::parentId) }
    Column(Modifier.fillMaxWidth()) {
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
private fun stockPlayerControlLabel(
    type: String,
    page: ExperiencePage,
    layout: ExperienceLayoutState,
): String? {
    if (page != ExperiencePage.PLAYER || page in layout.layout.pages) return null
    return when (type) {
        "favorite_toggle" -> stringResource(R.string.experience_favorite_control)
        "play_pause" -> stringResource(R.string.player_play)
        "previous_track" -> stringResource(R.string.player_previous)
        "next_track" -> stringResource(R.string.player_next)
        else -> null
    }
}

@Composable
private fun AssistantIntro(
    model: AmiViewModel,
    layout: ExperienceLayoutState,
    modelReady: Boolean,
    fill: (String) -> Unit,
) {
    val similar =
        if (modelReady) {
            val song by model.playback.currentSong.collectAsStateWithLifecycle()
            remember(song, layout.layout) { layout.layout.visibleReferenceSong(song)?.let { similarMusicDraft(it.title, it.artist) } }
        } else {
            null
        }
    AssistantPlaybackExamples(modelReady = modelReady, similarDraft = similar, fillDraft = fill)
}

@Composable
internal fun ColumnScope.AssistantConversationLayout(
    model: AmiViewModel,
    layout: ExperienceLayoutState,
    chat: ExperienceChatState,
    reading: AssistantReadingState,
    enteredAfter: Long,
    accountSession: Long,
    selected: ExperienceComponent?,
    notice: String?,
    running: Boolean,
    modelReady: Boolean,
    onRetryReady: () -> Unit,
    onPlaybackExample: (String) -> Unit,
    onEdit: () -> Unit,
    onManage: (String, String?) -> Unit,
    onName: () -> Unit,
) {
    val runtime = model.experienceRuntime
    val scenes by model.scenes.state.collectAsStateWithLifecycle()
    val draft = model.experienceChat.draft.collectAsStateWithLifecycle()
    // Edits within an existing draft only need to recompose the input field.
    val hasDraft by remember(draft) { derivedStateOf { draft.value != null } }
    val replyEnabled = selected == null && chat.canReplyToMessage(hasDraft)
    val fillExample = onPlaybackExample.takeIf { replyEnabled && scenes.draft == null }
    var savedName by rememberSaveable(accountSession) { mutableStateOf<String?>(null) }
    val taskStart = rememberSaveable(scenes.draft?.id, accountSession) { chat.messages.lastOrNull()?.id ?: 0L }
    LaunchedEffect(scenes.draft?.id) { if (scenes.draft != null) savedName = null }
    val failed = chat.messages.lastOrNull()?.takeIf { it.recovery == ChatRecovery.EDIT }
    val components = remember(layout) { runtime.editorPage(ExperiencePage.ASSISTANT, layout).displayedInstances }
    val nativeControl = selected?.let { stockPlayerControlLabel(it.type, runtime.presentedPage, layout) }
    val header: @Composable () -> Unit = {
        CompositionLocalProvider(
            LocalExperienceGroupReport provides { id, lines, gap -> runtime.reportGroupLayout(ExperiencePage.ASSISTANT, layout.revision, id, lines, gap) },
        ) {
            AssistantLayoutHeader(layout, components, onEdit, { onManage("undo", null) }) {
                AssistantTitle(false, false, selected)
            }
            if (chat.messages.isEmpty() && ExperiencePage.ASSISTANT !in layout.layout.pages && fillExample != null) {
                AssistantIntro(model, layout, modelReady, fillExample)
            }
        }
    }
    val userScroll =
        remember(reading) {
            object : NestedScrollConnection {
                override fun onPostScroll(
                    consumed: Offset,
                    available: Offset,
                    source: NestedScrollSource,
                ): Offset {
                    if (source == NestedScrollSource.UserInput && consumed.y != 0f) reading.stopFollowingTurn()
                    return Offset.Zero
                }
            }
        }
    // Reserve the composer first. The editorial heading, optional controls and messages share one scroll.
    Column(Modifier.weight(1f).fillMaxWidth().clipToBounds()) {
        AssistantHistory(
            chat,
            Modifier.weight(1f).nestedScroll(userScroll),
            reading,
            enteredAfter = enteredAfter,
            header = header.takeIf { components.isNotEmpty() },
            onMessageReply = { reply, text ->
                model.experienceChat.replyToMessage(reply, text)?.let(reading::followSentTurn)
            },
            replyEnabled = replyEnabled,
            onPlaybackExample = fillExample,
            onOpenResult = model::openResultPage,
            taskStartedAt = taskStart,
            task =
                when {
                    scenes.draft != null -> ({ SceneDraftCard(model.scenes) { savedName = it } })
                    savedName != null -> ({ Text("已保存到首页 · ${savedName.orEmpty()}", style = androidx.compose.material3.MaterialTheme.typography.labelLarge) })
                    else -> null
                },
            retry =
                if (replyEnabled && failed != null) {
                    { if (model.experienceChat.editFailedMessage(failed)) onRetryReady() }
                } else {
                    null
                },
        )
        if (nativeControl != null) {
            TextButton(onEdit, Modifier.heightIn(min = 48.dp).testTag("experience-adjust-selected"), enabled = layout.writable) {
                Text(stringResource(R.string.experience_adjust_selected_control, nativeControl))
            }
        }
        ExperienceNotice(notice)
        if (layout.hasUnsavedChanges) {
            PendingExperienceLayout(layout, !running, onManage) {
                if (layout.activeId == null) onName() else onManage("save", null)
            }
        }
    }
}
