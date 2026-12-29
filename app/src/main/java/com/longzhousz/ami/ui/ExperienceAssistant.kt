package com.longzhousz.ami.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.ChatBubbleOutline
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.longzhousz.ami.AmiViewModel
import com.longzhousz.ami.ChatRecovery
import com.longzhousz.ami.ExperienceChatHolder
import com.longzhousz.ami.ExperienceChatMessage
import com.longzhousz.ami.ExperienceChatMessageKind
import com.longzhousz.ami.ExperienceChatState
import com.longzhousz.ami.ExperienceManagementState
import com.longzhousz.ami.ExperienceTrackResults
import com.longzhousz.ami.INSPECTION_ONLY
import com.longzhousz.ami.ONLINE_PLAY_ALREADY_DECIDED
import com.longzhousz.ami.ONLINE_PLAY_INTENT_REQUIRED
import com.longzhousz.ami.ONLINE_PLAY_NUMBER_MISMATCH
import com.longzhousz.ami.ONLINE_STALE_ACCOUNT
import com.longzhousz.ami.ONLINE_STALE_RESULTS
import com.longzhousz.ami.PLAYLIST_ORDER_REQUIRED
import com.longzhousz.ami.R
import com.longzhousz.ami.core.SongBrief
import com.longzhousz.ami.core.experience.ExperienceComponent
import com.longzhousz.ami.core.experience.ExperienceLayoutState
import com.longzhousz.ami.core.experience.ExperienceLimits
import com.longzhousz.ami.core.experience.ExperiencePage
import com.longzhousz.ami.core.experience.ExperienceSpacing
import com.longzhousz.ami.currentCard
import com.longzhousz.ami.data.ExperienceChatCode
import com.longzhousz.ami.requestsOffline
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filterNotNull

internal val ExperienceLayoutState.writable: Boolean get() = ready && !readOnly

@Composable
internal fun ExperienceEntry(
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
    component: ExperienceComponent? = null,
) {
    val icon =
        when (component?.properties?.get("icon")) {
            "chat" -> Icons.Rounded.ChatBubbleOutline
            "music" -> Icons.Rounded.MusicNote
            else -> Icons.Rounded.AutoAwesome
        }
    val label = component?.properties?.get("label").orEmpty()
    val action = stringResource(R.string.experience_entry_open)
    val entry = modifier.testTag("experience-open")
    if (label.isBlank()) {
        ActionIcon(icon, action, onOpen, modifier = entry)
    } else {
        GlassButton(
            onOpen,
            entry.widthIn(max = 148.dp),
            contentPadding = PaddingValues(horizontal = 16.dp),
        ) {
            Icon(icon, action, Modifier.size(24.dp))
            Spacer(Modifier.width(8.dp))
            Text(label, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelLarge)
        }
    }
}

private enum class AssistantPanelPage {
    Chat,
    Tracks,
    Manage,
    Editor,
    ;

    fun parent(manageOnly: Boolean): AssistantPanelPage? =
        when (this) {
            Chat -> null
            Manage -> Chat.takeUnless { manageOnly }
            Editor -> Manage
            Tracks -> Chat
        }
}

@Composable
internal fun ExperienceAssistantPanel(
    model: AmiViewModel,
    reading: AssistantReadingState,
    accountSession: Long,
    onOpenSettings: () -> Unit,
    onDismiss: () -> Unit,
    manageOnly: Boolean = false,
) {
    val chat by model.experienceChat.state.collectAsStateWithLifecycle()
    val layout by model.experiences.state.collectAsStateWithLifecycle()
    val hasKey by model.hasKey.collectAsStateWithLifecycle()
    val enteredAfter = key(accountSession, model.experienceChat.sessionId) { rememberSaveable { chat.messages.lastOrNull()?.id ?: 0L } }
    val runtime = model.experienceRuntime
    AssistantVisitEffect(model, manageOnly)
    val selected by runtime.selectedComponent.collectAsStateWithLifecycle()
    val management = runtime.management.collectAsStateWithLifecycle().value
    var page by rememberSaveable(manageOnly, accountSession) { mutableStateOf(if (manageOnly) AssistantPanelPage.Manage else AssistantPanelPage.Chat) }
    val editing = page == AssistantPanelPage.Editor
    val manage = page == AssistantPanelPage.Manage || editing
    val tracks = remember(chat.selectedTracks, accountSession) { chat.selectedTracks.filter { it.accountSession == accountSession } }
    var resumeTyping by rememberSaveable(accountSession) { mutableStateOf(false) }
    var editCurrentPage by rememberSaveable { mutableStateOf(false) }
    var namingRevision by rememberSaveable(layout.activeId) { mutableStateOf<Long?>(null) }
    var draftName by rememberSaveable(layout.activeId) { mutableStateOf("") }
    val noticeCode = management.outcome?.code?.takeIf { management.revision == layout.revision }
    val panelNotice = noticeCode.takeIf { namingRevision == null }

    LaunchedEffect(management) { namingRevision = management.nextNamingRevision(namingRevision) }

    BriefManagementNotice(management, runtime::clearManagementNotice)

    val manageLayout = { operation: String, target: String? -> runtime.manageInUi(operation, target, layout.revision) }
    val nameLayout = {
        runtime.clearManagementNotice()
        draftName =
            layout.saved
                .firstOrNull { it.id == layout.activeId }
                ?.name
                .orEmpty()
        namingRevision = layout.revision
    }
    val back: (() -> Unit)? = page.parent(manageOnly)?.let { parent -> { page = parent } }
    val confirmationLabel = chat.confirmationLabel.takeUnless { manageOnly }
    AssistantPanelDialog(
        dragEnabled = namingRevision == null && chat.confirmationLabel == null,
        onDismiss = onDismiss,
        onBack = if (confirmationLabel == null) back else ({ model.experienceChat.finishConfirmation(false) }),
        actions = { modifier -> AssistantActions(manage, editing, { page = AssistantPanelPage.Manage }, back, modifier) },
        leadingAction = { if (page == AssistantPanelPage.Chat) AssistantSceneAction(model, accountSession) },
        overlays = {
            GlassDialogHost(namingRevision) { revision ->
                ExperienceSaveDialog(
                    draftName,
                    { draftName = it },
                    noticeCode,
                    layout.writable && !management.running,
                    {
                        namingRevision = null
                        draftName = ""
                    },
                    { runtime.manageInUi("save", it, revision) },
                )
            }
            AssistantConfirmationDialog(confirmationLabel, chat.running, model.experienceChat::finishConfirmation)
        },
    ) { availableHeight ->
        if (page == AssistantPanelPage.Tracks) {
            AssistantTrackReview(tracks, onEmpty = { page = AssistantPanelPage.Chat }) { id -> model.experienceChat.removeTrack(accountSession, id) }
        } else if (manage) {
            AssistantTitle(manage, editing, selected)
            if (editing) {
                ExperienceLayoutEditor(
                    layout,
                    runtime,
                    panelNotice,
                    management.running,
                    selected,
                    runtime.presentedPage.takeIf { editCurrentPage || selected != null },
                    !manageOnly,
                    onViewPage = { area ->
                        if (area == ExperiencePage.ASSISTANT && !manageOnly) {
                            page = AssistantPanelPage.Chat
                        } else {
                            onDismiss()
                        }
                    },
                    Modifier.weight(1f),
                )
            } else {
                val visit by runtime.presentedVisit.collectAsStateWithLifecycle()
                key(accountSession, visit) {
                    ExperienceManager(layout, panelNotice, management.running, nameLayout, manageLayout, { id, revision ->
                        runtime.deleteSavedInUi(id, revision, visit, accountSession)
                    }, {
                        editCurrentPage = false
                        page = AssistantPanelPage.Editor
                    }, Modifier.weight(1f))
                }
            }
        } else {
            AssistantConversationLayout(
                model,
                layout,
                chat,
                reading,
                enteredAfter,
                accountSession,
                selected,
                panelNotice,
                management.running,
                modelReady = hasKey,
                onRetryReady = { resumeTyping = true },
                onPlaybackExample = { text ->
                    model.experienceChat.fillPlaybackExample(accountSession, text) { resumeTyping = true }
                },
                onEdit = {
                    editCurrentPage = true
                    page = AssistantPanelPage.Editor
                },
                onManage = manageLayout,
                onName = nameLayout,
            )
            AssistantComposer(
                model.experienceChat,
                accountSession,
                chat,
                hasKey,
                selected == null,
                availableHeight < AssistantCompactHeight,
                tracks.size,
                onReview = { typing ->
                    resumeTyping = typing
                    page = AssistantPanelPage.Tracks
                },
                resumeTyping = resumeTyping,
                onTypingRestored = { resumeTyping = false },
                onSent = reading::followSentTurn,
                onKey = onOpenSettings,
            )
        }
    }
}

@Composable
private fun BriefManagementNotice(
    management: ExperienceManagementState,
    consume: (ExperienceManagementState) -> Unit,
) {
    if (management.outcome?.ok == true && (management.operation == "save" || management.operation == "delete")) {
        val accessibility = LocalAccessibilityManager.current
        LaunchedEffect(management) {
            delay(accessibility?.calculateRecommendedTimeoutMillis(3_000L, containsText = true) ?: 3_000L)
            consume(management)
        }
        DisposableEffect(management) { onDispose { consume(management) } }
    }
}

private fun ExperienceManagementState.nextNamingRevision(current: Long?): Long? =
    when {
        current == null || operation != "save" -> current
        outcome?.ok == true -> null
        outcome?.code == "stale_revision" -> revision
        else -> current
    }

@Composable
private fun AssistantConfirmationDialog(
    label: String?,
    running: Boolean,
    onFinish: (Boolean) -> Unit,
) {
    GlassDialogHost(label) { prompt ->
        val dismiss = { onFinish(false) }
        GlassAlertDialog(
            dismiss,
            title = { Text(stringResource(R.string.experience_confirm_action)) },
            text = { Text(prompt, Modifier.verticalScroll(rememberScrollState())) },
            confirmButton = {
                TextButton({ onFinish(true) }, Modifier.heightIn(min = 48.dp), enabled = !running) { Text(stringResource(R.string.experience_confirm)) }
            },
            dismissButton = { TextButton(dismiss, Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.common_cancel)) } },
        )
    }
}

@Composable
private fun AssistantActions(
    manage: Boolean,
    editing: Boolean,
    onManage: () -> Unit,
    onBack: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    Row(Modifier.padding(end = 16.dp).then(modifier), horizontalArrangement = Arrangement.spacedBy(ExperienceSpacing.Compact.groupDp.dp)) {
        if (onBack != null) {
            ActionIcon(
                Icons.AutoMirrored.Rounded.ArrowBack,
                stringResource(if (editing) R.string.experience_back_to_layout else R.string.experience_back_to_chat),
                onBack,
                modifier = Modifier.testTag("experience-panel-back"),
            )
        } else if (!manage) {
            ActionIcon(Icons.Rounded.Tune, stringResource(R.string.experience_manage), onManage, modifier = Modifier.testTag("experience-manage"))
        }
    }
}

@Composable
internal fun AssistantTitle(
    manage: Boolean,
    editing: Boolean,
    selected: ExperienceComponent?,
) {
    val title =
        when {
            editing -> R.string.experience_edit_layout
            manage -> R.string.experience_manage
            else -> R.string.experience_assistant
        }
    val target = selected?.takeUnless { manage }?.let { stringResource(R.string.experience_selected_target, selectedComponentLabel(it)) }
    Text(
        stringResource(title),
        Modifier.padding(start = 4.dp, top = 12.dp, bottom = 4.dp).semantics {
            heading()
            if (target != null) stateDescription = target
        },
        style = MaterialTheme.typography.titleLarge,
        color = MaterialTheme.colorScheme.onSurface,
    )
}

@Composable
internal fun selectedComponentLabel(component: ExperienceComponent): String =
    when (component.type) {
        "album_shelf" -> {
            stringResource(R.string.experience_selected_album_shelf)
        }

        "cover" -> {
            stringResource(R.string.experience_selected_cover)
        }

        "lyrics" -> {
            stringResource(R.string.experience_selected_lyrics)
        }

        "play_controls" -> {
            stringResource(R.string.experience_selected_player_controls)
        }

        "track_duration" -> {
            stringResource(R.string.experience_selected_duration)
        }

        "action_button" -> {
            component.displayLabel ?: stringResource(R.string.experience_selected_button)
        }

        "row" -> {
            "横向组 · " + component.id
        }

        "column" -> {
            "纵向组 · " + component.id
        }

        else -> {
            com.longzhousz.ami.core.experience.PlayerLeaf
                .of(component.type)
                ?.let { it.label + " · " + component.id } ?: component.id
        }
    }

@Composable
internal fun AssistantHistory(
    chat: ExperienceChatState,
    modifier: Modifier,
    reading: AssistantReadingState = remember { AssistantReadingState() },
    enteredAfter: Long = rememberSaveable(reading) { chat.messages.lastOrNull()?.id ?: 0L },
    header: (@Composable () -> Unit)? = null,
    task: (@Composable () -> Unit)? = null,
    taskStartedAt: Long = 0L,
    retry: (() -> Unit)? = null,
    onMessageReply: ((ExperienceChatMessage, String) -> Unit)? = null,
    onPlaybackExample: ((String) -> Unit)? = null,
    replyEnabled: Boolean = false,
    onOpenResult: (Long, String, Int) -> Unit = { _, _, _ -> },
) {
    val hasHeader = header != null
    val list = rememberAssistantHistoryList(chat, reading, hasHeader)
    val messages = chat.messages
    val currentMessages by rememberUpdatedState(messages)
    val latestId = messages.lastOrNull()?.id ?: 0L
    val card = chat.currentCard()
    val search = chat.currentSearch()
    val taskAnchor = remember(messages, taskStartedAt) { messages.activeTaskMessage(taskStartedAt) }
    val latestUser = remember(messages) { messages.lastOrNull { it.kind == ExperienceChatMessageKind.USER }?.id ?: 0L }
    val showNewMessages by remember(reading, list, latestId) {
        derivedStateOf { latestId > reading.position.latestReadId && list.canScrollForward }
    }
    val visibleStatus = assistantHistoryStatus(messages, announce = !chat.running && !showNewMessages)
    val label = stringResource(R.string.experience_new_messages)
    Column(modifier.fillMaxWidth()) {
        LazyColumn(
            Modifier.fillMaxWidth().weight(1f).testTag("experience-history").semantics {
                // Announce the latest settled status at the list level. Recycled rows keep only their own reading role.
                if (visibleStatus != null) {
                    liveRegion = LiveRegionMode.Polite
                    stateDescription = visibleStatus
                }
            },
            state = list,
            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            assistantHistoryHeader(header, task, messages.isEmpty())
            items(messages, key = { it.id }, contentType = { it.kind }) { message ->
                Column(Modifier.fillMaxWidth().testTag("experience-message-${message.id}")) {
                    val reply =
                        onMessageReply.takeIf {
                            when {
                                message.searchResults != null -> message === search
                                message.advice != null || message.listening != null -> message === card
                                else -> message.id == latestId
                            }
                        }
                    AssistantMessage(message, latestUser > enteredAfter && message.id > latestUser, onOpenResult, reply, replyEnabled) {
                        val index = currentMessages.indexOfFirst { it.id == message.id }
                        if (index >= 0 && !list.isScrollInProgress) {
                            reading.stopFollowingTurn()
                            list.requestScrollToItem(index + if (hasHeader) 1 else 0)
                        }
                    }
                    if (message.id == latestId) AssistantReplyActions(message, retry, onPlaybackExample)
                    if (message.id == taskAnchor) task?.invoke()
                }
            }
            // An end marker also reaches the bottom of a reply taller than the viewport.
            if (messages.isNotEmpty()) item(key = "$ASSISTANT_END_KEY$latestId") { Spacer(Modifier.height(1.dp)) }
        }
        if (showNewMessages) {
            TextButton(
                reading::followLatest,
                Modifier.align(Alignment.End).heightIn(min = 48.dp).semantics { liveRegion = LiveRegionMode.Polite },
            ) {
                Text(label)
            }
        }
    }
}

@Composable
private fun AssistantReplyActions(
    message: ExperienceChatMessage,
    retry: (() -> Unit)?,
    onPlaybackExample: ((String) -> Unit)?,
) {
    if (message.recovery == ChatRecovery.REVIEW) {
        Text(stringResource(R.string.assistant_review_receipts), style = MaterialTheme.typography.bodyMedium)
    } else if (retry != null) {
        TextButton(retry, Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.assistant_chat_retry)) }
    }
    if (onPlaybackExample != null && message.offersPlaybackExamples()) {
        AssistantPlaybackExamples(initiallyExpanded = message.code == "playback_help", fillDraft = onPlaybackExample)
    }
}

private const val ASSISTANT_HEADER_KEY = "assistant-header"
private const val ASSISTANT_END_KEY = "assistant-end-"

@Composable
private fun rememberAssistantHistoryList(
    chat: ExperienceChatState,
    reading: AssistantReadingState,
    hasHeader: Boolean,
): LazyListState {
    val messages = chat.messages
    val touchExploration by rememberTouchExplorationEnabled()
    val latestId = messages.lastOrNull()?.id ?: 0L
    val followRequest = reading.followRequest
    // Keep the viewport that existed before the incoming batch was laid out.
    val previousPosition = remember(reading, messages, followRequest) { Snapshot.withoutReadObservation { reading.position } }
    val list =
        remember(reading) {
            val initial = previousPosition.scrollTarget(messages, restore = true, follow = previousPosition.atEnd && !touchExploration, hasHeader = hasHeader)
            LazyListState(initial?.index ?: 0, initial?.offset ?: 0)
        }
    val followTarget = previousPosition.scrollTarget(messages, restore = false, follow = true, hasHeader = hasHeader)
    LaunchedEffect(reading, messages, chat.running, followRequest, hasHeader) {
        val explicitFollow = reading.consumeFollowRequest(followRequest)
        val sentTurn = reading.followsTurnUpdate(latestId, chat.running)
        if (!explicitFollow && list.isScrollInProgress) return@LaunchedEffect
        // The final reply may arrive before the viewport has reached the just-sent message.
        val appendedAtEnd = previousPosition.atEnd && latestId > previousPosition.latestReadId
        val follow = explicitFollow || (!touchExploration && (sentTurn || appendedAtEnd))
        val target = if (follow) followTarget else previousPosition.scrollTarget(messages, restore = false, follow = false, hasHeader = hasHeader)
        if (target != null) {
            // IME resizing can compose this effect during a parent measure. Apply the anchor on the list's next layout.
            list.requestScrollToItem(target.index, target.offset)
        }
    }
    RecordAssistantViewport(list, reading, latestId, followTarget.takeUnless { touchExploration })
    return list
}

@Composable
private fun assistantHistoryStatus(
    messages: List<ExperienceChatMessage>,
    announce: Boolean,
): String? {
    if (!announce) return null
    val code =
        remember(messages) {
            messages
                .asReversed()
                .takeWhile { it.kind != ExperienceChatMessageKind.USER }
                .firstOrNull { it.kind == ExperienceChatMessageKind.RECEIPT || it.kind == ExperienceChatMessageKind.STATUS }
                ?.code
        }
    return code?.let { stringResource(experienceStatus(it)) }
}

@Composable
private fun RecordAssistantViewport(
    list: LazyListState,
    reading: AssistantReadingState,
    latestId: Long,
    followTarget: AssistantScrollTarget?,
) {
    LaunchedEffect(list, reading, latestId, followTarget) {
        var previousHeight = 0
        snapshotFlow {
            val visible = list.layoutInfo.visibleItemsInfo
            val firstKey = visible.firstOrNull { it.index == list.firstVisibleItemIndex }?.key
            val messageId = if (firstKey == ASSISTANT_HEADER_KEY) 0L else firstKey as? Long
            val endId =
                if (list.canScrollForward) {
                    null
                } else if (visible.lastOrNull()?.key == ASSISTANT_HEADER_KEY) {
                    0L
                } else {
                    (visible.lastOrNull()?.key as? String)?.removePrefix(ASSISTANT_END_KEY)?.toLongOrNull()
                }
            val anchorId = messageId ?: endId ?: return@snapshotFlow null
            AssistantViewport(anchorId, if (messageId == null) 0 else list.firstVisibleItemScrollOffset, endId, list.layoutInfo.viewportSize.height)
        }.filterNotNull().collect { viewport ->
            // Hiding the IME can shrink the panel after a reply was already visible.
            // Preserve the end only for that same reply, never while reading older messages.
            val shrank = viewport.height in 1 until previousHeight
            previousHeight = viewport.height
            val wasAtLatest = reading.position.atEnd && reading.position.latestReadId == latestId
            if (shrank && wasAtLatest && viewport.endId == null && followTarget != null && !list.isScrollInProgress) {
                list.requestScrollToItem(followTarget.index, followTarget.offset)
            } else {
                reading.updateViewport(viewport.messageId, viewport.offset, viewport.endId)
            }
        }
    }
}

private data class AssistantViewport(
    val messageId: Long,
    val offset: Int,
    val endId: Long?,
    val height: Int,
)

@Composable
private fun AssistantMessage(
    message: ExperienceChatMessage,
    currentTurn: Boolean,
    onOpenResult: (Long, String, Int) -> Unit,
    onMessageReply: ((ExperienceChatMessage, String) -> Unit)?,
    replyEnabled: Boolean,
    onExpandDetail: () -> Unit,
) {
    val choose = onMessageReply?.let { reply -> { text: String -> reply(message, text) } }
    if (message.advice != null) {
        AssistantAdviceCard(message.advice, replyEnabled, choose)
        return
    }
    if (message.listening != null) {
        AssistantListeningCard(message.listening, message.listeningSources, replyEnabled, choose)
        return
    }
    if (choose != null && message.hasPlaybackChoices()) {
        AssistantPlaybackChoices(message, replyEnabled, choose)
        return
    }
    val code = message.code
    val text = if (code != null) stringResource(experienceStatus(code)) else message.text
    when (message.kind) {
        ExperienceChatMessageKind.USER -> {
            val speaker = stringResource(R.string.experience_speaker_user)
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
                Box(Modifier.fillMaxWidth(.86f), contentAlignment = Alignment.CenterEnd) {
                    Text(
                        text,
                        Modifier
                            .clip(RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp, bottomStart = 20.dp, bottomEnd = 6.dp))
                            .background(MaterialTheme.colorScheme.secondaryContainer)
                            .padding(horizontal = 14.dp, vertical = 10.dp)
                            .semantics { stateDescription = speaker },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                    )
                }
            }
        }

        ExperienceChatMessageKind.ASSISTANT -> {
            val speaker = stringResource(R.string.experience_assistant)
            Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                Text(text, Modifier.padding(horizontal = 14.dp, vertical = 10.dp).semantics { stateDescription = speaker }, style = MaterialTheme.typography.bodyLarge)
            }
        }

        ExperienceChatMessageKind.ASSISTANT_DETAIL -> {
            AssistantDetail(message.id, text, currentTurn, onExpandDetail)
        }

        ExperienceChatMessageKind.SEARCH_RESULTS -> {
            message.searchResults?.let { results ->
                AssistantSearchResults(results, replyEnabled, choose) { number -> onOpenResult(message.id, results.id, number) }
            }
        }

        ExperienceChatMessageKind.RECEIPT, ExperienceChatMessageKind.STATUS -> {
            val receipt = message.text.takeIf { code != null && it.isNotBlank() }?.let { "$text\n$it" } ?: text
            val role = stringResource(if (message.kind == ExperienceChatMessageKind.RECEIPT) R.string.experience_operation_result else R.string.experience_status_update)
            Row(
                Modifier
                    .fillMaxWidth()
                    .height(IntrinsicSize.Min)
                    .padding(horizontal = 4.dp)
                    .semantics(mergeDescendants = true) { stateDescription = role },
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Spacer(Modifier.width(3.dp).fillMaxHeight().background(MaterialTheme.colorScheme.outlineVariant, CircleShape))
                Text(receipt, Modifier.padding(vertical = 2.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun AssistantSearchResults(
    results: ExperienceTrackResults,
    enabled: Boolean,
    onPlay: ((String) -> Unit)?,
    onOpenResult: (Int) -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = .72f), RoundedCornerShape(20.dp))
            .padding(horizontal = 14.dp, vertical = 12.dp)
            .testTag("experience-search-results"),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (results.incomplete) {
            Text(stringResource(R.string.music_library_partial), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        results.sourceLabel?.let { Text(it, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        results.tracks.forEachIndexed { index, track ->
            if (index > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = .55f))
            val number = index + 1
            val title = stringResource(R.string.experience_search_track, number, track.title)
            val artist = track.artist.ifBlank { stringResource(R.string.experience_search_unknown_artist) }
            val album = track.album.ifBlank { stringResource(R.string.experience_search_unknown_album) }
            val isAlbum = track.kind == "album"
            val description =
                when {
                    isAlbum -> stringResource(R.string.music_result_album, artist)
                    track.canOpenInProvider && track.album.isBlank() -> artist
                    else -> stringResource(R.string.experience_search_metadata, artist, album)
                }
            val metadata = if (results.sourceLabel == null && track.providerLabel.isNotBlank()) "${track.providerLabel} · $description" else description
            val tag = "experience-search-result-$number"
            if (onPlay != null && track.kind == "track" && track.available && !track.canOpenInProvider) {
                val request = stringResource(R.string.assistant_search_play, number.toString())
                PlaybackChoice(title, request, Icons.Rounded.PlayArrow, tag, enabled, subtitle = metadata, subtitleLines = 2) { onPlay(request) }
                return@forEachIndexed
            }
            Column(
                Modifier.fillMaxWidth().testTag(tag).semantics(mergeDescendants = true) {},
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(title, style = MaterialTheme.typography.titleSmall)
                Text(
                    metadata,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (track.canOpenInProvider || isAlbum) {
                    TextButton(
                        onClick = { onOpenResult(index + 1) },
                        modifier = Modifier.heightIn(min = 48.dp).testTag("experience-open-result-${index + 1}"),
                    ) {
                        Text(stringResource(if (isAlbum) R.string.music_open_album_tracks else R.string.experience_open_in_qq_music))
                    }
                } else if (!track.available) {
                    Text(
                        stringResource(R.string.experience_search_unavailable),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun AssistantDetail(
    id: Long,
    text: String,
    currentTurn: Boolean,
    onExpand: () -> Unit,
) {
    var expanded by rememberSaveable(id) { mutableStateOf(false) }
    Column(Modifier.padding(horizontal = 4.dp)) {
        if (currentTurn) {
            Text(stringResource(R.string.experience_assistant_detail), style = MaterialTheme.typography.labelMedium)
        } else {
            val state = stringResource(if (expanded) R.string.experience_detail_expanded else R.string.experience_detail_collapsed)
            TextButton(
                {
                    expanded = !expanded
                    if (expanded) onExpand()
                },
                Modifier.heightIn(min = 48.dp).testTag("experience-assistant-detail").semantics { stateDescription = state },
            ) {
                Text(stringResource(if (expanded) R.string.experience_assistant_detail else R.string.experience_show_assistant_detail))
                Spacer(Modifier.width(4.dp))
                val rotation = animateFloatAsState(if (expanded) 180f else 0f, tween(LocalAmiMotion.current.millis(220, 145)), label = "assistant-detail-arrow")
                Icon(Icons.Rounded.ExpandMore, null, Modifier.size(18.dp).graphicsLayer { rotationZ = rotation.value })
            }
        }
        GlassDisclosure(currentTurn || expanded) { Text(text, style = MaterialTheme.typography.bodyMedium) }
    }
}

@Composable
private fun AssistantComposer(
    chat: ExperienceChatHolder,
    accountSession: Long,
    state: ExperienceChatState,
    hasKey: Boolean,
    canUseShortcuts: Boolean,
    compact: Boolean,
    selectedCount: Int,
    onReview: (Boolean) -> Unit,
    resumeTyping: Boolean,
    onTypingRestored: () -> Unit,
    onSent: (Long) -> Unit,
    onKey: () -> Unit,
) {
    val keyboard = LocalSoftwareKeyboardController.current
    val running = state.running
    val picker: @Composable () -> Unit = {
        if (selectedCount > 0) AssistantTrackSelectionButton(selectedCount, compact, onReview)
    }
    if (running) {
        val processing = stringResource(R.string.assistant_chat_waiting)
        LinearProgressIndicator(
            Modifier.fillMaxWidth().semantics {
                stateDescription = processing
                liveRegion = LiveRegionMode.Polite
            },
        )
    }
    key(accountSession) {
        val focus = remember { FocusRequester() }
        LaunchedEffect(resumeTyping) {
            if (resumeTyping) {
                focus.requestFocus()
                // Give the returning field a frame to attach its text input session.
                withFrameNanos { }
                keyboard?.show()
                onTypingRestored()
            }
        }
        val stored by chat.draft.collectAsStateWithLifecycle()
        val draft = stored?.takeIf { it.accountSession == accountSession }
        var composition by remember { mutableStateOf<TextRange?>(null) }
        val input = TextFieldValue(draft?.text.orEmpty(), TextRange(draft?.selectionStart ?: 0, draft?.selectionEnd ?: 0), composition)
        if (SongBrief.starts(input.text.trimStart())) {
            val message =
                when {
                    requestsOffline(input.text) -> R.string.assistant_offline_pending
                    hasKey -> R.string.assistant_advice_pending
                    else -> R.string.assistant_advice_needs_key
                }
            Text(
                stringResource(message),
                Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp).semantics { liveRegion = LiveRegionMode.Polite },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        AssistantInputDock(
            input,
            focus,
            compact,
            picker,
            localHint = !hasKey && canUseShortcuts && selectedCount == 0,
            onChange = {
                composition = it.composition
                chat.updateDraft(accountSession, it.text, it.selection.start, it.selection.end)
            },
            sendAction = {
                if (!hasKey && !running && input.text.isBlank() && selectedCount == 0) {
                    AssistantKeyAction(onKey)
                } else {
                    AssistantSendAction(chat, accountSession, running, input.text.isNotBlank(), onSent)
                }
            },
        )
    }
}

@Composable
private fun AssistantKeyAction(onKey: () -> Unit) {
    val label = stringResource(R.string.experience_set_key)
    val type = MaterialTheme.typography
    BoxWithConstraints {
        // Leave room for the example, the button label and both sets of horizontal padding.
        val hint = stringResource(R.string.assistant_playback_hint)
        val textWidth = with(LocalDensity.current) { type.bodyLarge.fontSize.toDp() * hint.length + type.labelLarge.fontSize.toDp() * label.length }
        if (maxWidth < textWidth + 48.dp) {
            ActionIcon(Icons.Rounded.Key, label, onKey, tint = MaterialTheme.colorScheme.primary, glass = false)
        } else {
            TextButton(onKey, Modifier.heightIn(min = 48.dp)) { Text(label, maxLines = 1) }
        }
    }
}

@Composable
private fun AssistantInputHint(localHint: Boolean) {
    val style = MaterialTheme.typography.bodyLarge
    BoxWithConstraints {
        val prompt = stringResource(if (localHint) R.string.assistant_playback_hint else R.string.experience_prompt)
        val compact = localHint && maxWidth < with(LocalDensity.current) { style.fontSize.toDp() * prompt.length }
        val text = if (compact) stringResource(R.string.assistant_short_hint) else prompt
        Text(text, maxLines = 1, overflow = TextOverflow.Ellipsis, style = style, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun AssistantInputDock(
    input: TextFieldValue,
    focus: FocusRequester,
    compact: Boolean,
    picker: @Composable () -> Unit,
    localHint: Boolean,
    onChange: (TextFieldValue) -> Unit,
    sendAction: @Composable () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val keyboard = LocalSoftwareKeyboardController.current
    val imeVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    var wasTyping by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        if (wasTyping) {
            focus.requestFocus()
            keyboard?.show()
        }
    }
    LaunchedEffect(focused, imeVisible) {
        if (focused || imeVisible) wasTyping = focused && imeVisible
    }
    val colors = MaterialTheme.colorScheme
    val shell = RoundedCornerShape(26.dp)
    val outline by animateColorAsState(if (focused) colors.primary else colors.outlineVariant, tween(LocalAmiMotion.current.millis(180, 125)), label = "composer-focus")
    Column(
        Modifier
            .fillMaxWidth()
            .padding(top = if (compact) 0.dp else 8.dp, bottom = if (compact) 0.dp else 12.dp)
            .background(colors.surfaceContainerHigh.copy(alpha = .82f), shell)
            .border(1.dp, outline, shell)
            .padding(4.dp),
    ) {
        if (!compact) picker()
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (compact) picker()
            BasicTextField(
                value = input,
                onValueChange = onChange,
                modifier = Modifier.weight(1f).focusRequester(focus).testTag("experience-input"),
                interactionSource = interaction,
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.onSurface),
                cursorBrush = SolidColor(colors.primary),
                maxLines = if (compact) 1 else 4,
                decorationBox = { field ->
                    Box(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 12.dp, vertical = 8.dp),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        if (input.text.isEmpty()) AssistantInputHint(localHint)
                        field()
                    }
                },
            )
            sendAction()
        }
    }
}

@Composable
private fun AssistantSendAction(
    chat: ExperienceChatHolder,
    accountSession: Long,
    running: Boolean,
    enabled: Boolean,
    onSent: (Long) -> Unit,
) {
    if (running) {
        ActionIcon(
            Icons.Rounded.Stop,
            stringResource(R.string.experience_stop),
            chat::cancel,
            tint = MaterialTheme.colorScheme.onErrorContainer,
            modifier = Modifier.background(MaterialTheme.colorScheme.errorContainer, CircleShape),
            glass = false,
        )
        return
    }
    val keyboard = LocalSoftwareKeyboardController.current
    val focus = LocalFocusManager.current
    ActionIcon(
        Icons.AutoMirrored.Rounded.Send,
        stringResource(R.string.experience_send),
        {
            focus.clearFocus()
            keyboard?.hide()
            chat.sendDraft(accountSession)?.let(onSent)
        },
        tint = if (enabled) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
        enabled = enabled,
        modifier = Modifier.background(if (enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant, CircleShape),
        glass = false,
    )
}

@Composable
internal fun PendingExperienceLayout(
    state: ExperienceLayoutState,
    idle: Boolean,
    onChange: (String, String?) -> Unit,
    onSave: () -> Unit,
) {
    val enabled = state.writable && idle
    Column(Modifier.fillMaxWidth().padding(horizontal = 4.dp).testTag("experience-pending-layout")) {
        HorizontalDivider()
        ExperienceDraftStatus(state, Modifier.padding(top = 6.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), itemVerticalAlignment = Alignment.CenterVertically) {
            Button(onSave, Modifier.heightIn(min = 48.dp).testTag("experience-quick-save"), enabled = enabled) {
                Text(stringResource(R.string.experience_save_layout))
            }
            ExperienceRevertButton(state, enabled, onChange)
        }
    }
}

@Composable
private fun ExperienceManager(
    state: ExperienceLayoutState,
    notice: String?,
    managing: Boolean,
    onName: () -> Unit,
    onChange: (String, String?) -> Unit,
    onDelete: (String, Long) -> Unit,
    onEdit: () -> Unit,
    modifier: Modifier,
) {
    var deleteId by rememberSaveable { mutableStateOf<String?>(null) }
    var deleteRevision by rememberSaveable { mutableLongStateOf(0L) }
    val candidate = state.saved.firstOrNull { it.id == deleteId }
    GlassDialogHost(candidate) { entry ->
        val current = entry.id == state.activeId
        val message =
            when {
                current && state.hasUnsavedChanges -> R.string.experience_delete_current_draft
                current -> R.string.experience_delete_current
                else -> R.string.experience_delete_named
            }
        GlassAlertDialog(
            { deleteId = null },
            title = { Text(stringResource(R.string.experience_delete_title, entry.name)) },
            text = { Text(stringResource(message)) },
            confirmButton = {
                TextButton({
                    if (deleteId == entry.id) {
                        deleteId = null
                        onDelete(entry.id, deleteRevision)
                    }
                }, enabled = state.writable && !managing, modifier = Modifier.testTag("experience-delete-confirm")) {
                    Text(stringResource(R.string.experience_delete), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton({ deleteId = null }) { Text(stringResource(R.string.common_cancel)) } },
        )
    }
    val enabled = state.writable && !managing
    Column(modifier.fillMaxWidth()) {
        ExperienceChoice(
            stringResource(R.string.experience_default),
            state.activeId == null,
            enabled,
            Modifier.testTag("experience-default-choice"),
        ) { onChange("switch", null) }
        LazyColumn(
            Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(bottom = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            item {
                if (state.readOnly) {
                    Text(
                        stringResource(R.string.experience_storage_read_only),
                        Modifier.padding(horizontal = 4.dp),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                if (state.hasUnsavedChanges) ExperienceDraftStatus(state, Modifier.padding(horizontal = 4.dp))
                ExperienceNotice(notice)
                if (state.writable) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                        OutlinedButton(onEdit, Modifier.heightIn(min = 48.dp).testTag("experience-edit-layout"), enabled = enabled, colors = ButtonDefaults.outlinedButtonColors(disabledContentColor = MaterialTheme.colorScheme.onSurfaceVariant)) {
                            Text(stringResource(R.string.experience_edit_layout))
                        }
                        Button(onName, Modifier.heightIn(min = 48.dp).testTag("experience-manage-save"), enabled = enabled, colors = ButtonDefaults.buttonColors(disabledContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh, disabledContentColor = MaterialTheme.colorScheme.onSurfaceVariant)) {
                            Text(stringResource(R.string.experience_save))
                        }
                        ExperienceRevertButton(state, enabled, onChange)
                    }
                }
            }
            items(state.saved, key = { it.id }) { entry ->
                ExperienceChoice(
                    entry.name,
                    state.activeId == entry.id,
                    enabled,
                    Modifier.testTag("experience-choice-${entry.id}"),
                    revision = state.revision,
                    onRequestDelete = { revision ->
                        deleteRevision = revision
                        deleteId = entry.id
                    },
                ) { onChange("switch", entry.id) }
            }
        }
    }
}

@Composable
private fun ExperienceSaveDialog(
    name: String,
    onNameChange: (String) -> Unit,
    notice: String?,
    enabled: Boolean,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
) {
    val focus = remember { FocusRequester() }
    val canSave = enabled && name.isNotBlank()
    val submit = { onSave(name) }
    SettingsEditorDialog(
        onDismiss,
        title = stringResource(R.string.experience_save),
        editing = true,
        confirmButton = {
            Button(submit, Modifier.heightIn(min = 48.dp).testTag("experience-save-confirm"), enabled = canSave) {
                Text(stringResource(R.string.experience_save_layout))
            }
        },
        dismissButton = { TextButton(onDismiss, Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.common_cancel)) } },
        text = { compact ->
            val label = stringResource(R.string.experience_save_name)
            val nameLabel: @Composable () -> Unit = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            val keyboard = LocalSoftwareKeyboardController.current
            Column(Modifier.verticalScroll(rememberScrollState())) {
                OutlinedTextField(
                    name,
                    { if (enabled && it.length <= ExperienceLimits.TEXT) onNameChange(it) },
                    Modifier
                        .fillMaxWidth()
                        .focusRequester(focus)
                        .testTag("experience-save-name")
                        .then(if (compact) Modifier.semantics { contentDescription = label } else Modifier),
                    label = if (compact) null else nameLabel,
                    placeholder = if (compact) nameLabel else null,
                    singleLine = true,
                    shape = GlassFieldShape,
                    colors = glassFieldColors(),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions =
                        KeyboardActions(onDone = {
                            if (canSave) {
                                keyboard?.hide()
                                submit()
                            }
                        }),
                )
                if (!compact) ExperienceNotice(notice)
                LaunchedEffect(Unit) { focus.requestFocus() }
            }
        },
    )
}

@Composable
internal fun ExperienceRevertButton(
    state: ExperienceLayoutState,
    enabled: Boolean,
    onChange: (String, String?) -> Unit,
) {
    if (state.previewing) {
        TextButton({ onChange("cancel_preview", null) }, Modifier.heightIn(min = 48.dp).testTag("experience-cancel-preview"), enabled = enabled, colors = ButtonDefaults.textButtonColors(disabledContentColor = MaterialTheme.colorScheme.onSurfaceVariant)) {
            Text(stringResource(R.string.experience_discard_preview))
        }
    } else if (state.canUndo) {
        TextButton({ onChange("undo", null) }, Modifier.heightIn(min = 48.dp).testTag("experience-undo"), enabled = enabled, colors = ButtonDefaults.textButtonColors(disabledContentColor = MaterialTheme.colorScheme.onSurfaceVariant)) {
            Text(stringResource(R.string.experience_undo))
        }
    }
}

@Composable
private fun ExperienceDraftStatus(
    state: ExperienceLayoutState,
    modifier: Modifier,
) {
    Text(
        stringResource(if (state.previewing) R.string.experience_preview else R.string.experience_draft),
        modifier.semantics { liveRegion = LiveRegionMode.Polite },
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
internal fun ExperienceNotice(code: String?) {
    if (code != null) {
        Text(
            stringResource(if (code == "stale_revision") R.string.experience_management_stale else experienceStatus(code)),
            Modifier.padding(horizontal = 4.dp, vertical = 4.dp).testTag("experience-management-result").semantics { liveRegion = LiveRegionMode.Polite },
            style = MaterialTheme.typography.labelMedium,
        )
    }
}

@Composable
private fun ExperienceChoice(
    name: String,
    active: Boolean,
    enabled: Boolean,
    modifier: Modifier,
    revision: Long = 0L,
    onRequestDelete: ((Long) -> Unit)? = null,
    onClick: () -> Unit,
) {
    var menuRevision by rememberSaveable { mutableStateOf<Long?>(null) }
    val colors = MaterialTheme.colorScheme
    val ink =
        when {
            active -> colors.onPrimaryContainer
            enabled -> colors.onSurface
            else -> colors.onSurfaceVariant
        }
    val shape = RoundedCornerShape(20.dp)
    val deleteLabel = stringResource(R.string.experience_delete_title, name)
    Box {
        GlassDropdownMenu(
            expanded = menuRevision != null,
            onDismissRequest = { menuRevision = null },
            kind = GlassMenuKind.Context,
            trigger = {
                Row(
                    modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .clip(shape)
                        .background(if (active) colors.primaryContainer else colors.surfaceContainerHigh.copy(alpha = .58f))
                        .combinedClickable(
                            enabled = enabled,
                            role = Role.Button,
                            onClick = onClick,
                            onLongClickLabel = deleteLabel.takeIf { onRequestDelete != null },
                            onLongClick = onRequestDelete?.let { { menuRevision = revision } },
                        ).semantics { selected = active }
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(name, Modifier.weight(1f), color = ink, style = MaterialTheme.typography.bodyLarge)
                    if (active) Icon(Icons.Rounded.Check, stringResource(R.string.experience_selected), tint = ink)
                }
            },
        ) {
            DropdownMenuItem(
                text = { Text(deleteLabel, color = MaterialTheme.colorScheme.error) },
                onClick = {
                    menuRevision?.let { captured ->
                        menuRevision = null
                        onRequestDelete?.invoke(captured)
                    }
                },
            )
        }
    }
}

internal fun experienceStatus(code: String): Int =
    when (code) {
        "layout_updated" -> R.string.experience_layout_changed
        "invalid_parent" -> R.string.composition_parent_error
        "layout_cycle" -> R.string.composition_cycle_error
        "layout_depth" -> R.string.composition_depth_error
        "group_not_empty" -> R.string.composition_group_occupied
        "duplicate_component" -> R.string.composition_duplicate_slot
        "invalid_index" -> R.string.experience_invalid_index
        "invalid_anchor" -> R.string.experience_invalid_anchor
        "unknown_instance" -> R.string.experience_unknown_instance
        "duplicate_instance" -> R.string.experience_duplicate_instance
        "unknown_component" -> R.string.experience_unknown_component
        "invalid_placement" -> R.string.experience_invalid_placement
        "invalid_properties" -> R.string.experience_invalid_properties
        "invalid_binding" -> R.string.experience_invalid_binding
        "invalid_operation" -> R.string.experience_invalid_operation
        "assistant_required" -> R.string.experience_entry_required
        "unknown_source" -> R.string.experience_source_unknown
        "layout_limit" -> R.string.experience_layout_limit
        "unchanged" -> R.string.experience_layout_unchanged
        "preview_applied" -> R.string.experience_preview_applied
        "preview_cancelled" -> R.string.experience_preview_cancelled
        "layout_undone" -> R.string.experience_undone
        "experience_deleted" -> R.string.experience_deleted
        "unknown_experience" -> R.string.experience_unknown_named
        "experience_saved" -> R.string.experience_saved
        "experience_switched" -> R.string.experience_switched
        "stale_page", "stale_revision" -> R.string.experience_stale
        "page_read_only" -> R.string.experience_read_only
        "storage_read_only" -> R.string.experience_storage_read_only
        "storage_failed" -> R.string.experience_save_failed
        "name_required" -> R.string.experience_name_required
        "name_taken" -> R.string.experience_name_taken
        "invalid_name" -> R.string.experience_name_invalid
        "saved_limit" -> R.string.experience_saved_limit
        "nothing_to_undo" -> R.string.experience_no_changes
        "no_changes", ExperienceChatCode.NO_OPERATION -> R.string.experience_no_action
        ExperienceChatCode.MISSING_KEY -> R.string.experience_key_required
        ExperienceChatCode.KEY_UNAVAILABLE -> R.string.assistant_key_unavailable
        ExperienceChatCode.MODEL_REQUIRED -> R.string.experience_model_required
        ExperienceChatCode.API_AUTH -> R.string.experience_api_auth
        ExperienceChatCode.API_BALANCE -> R.string.experience_api_balance
        ExperienceChatCode.API_RATE_LIMITED -> R.string.experience_api_rate
        ExperienceChatCode.CHAT_FAILED -> R.string.experience_chat_failed
        ExperienceChatCode.NETWORK_ERROR -> R.string.assistant_network_error
        ExperienceChatCode.API_UNAVAILABLE -> R.string.assistant_service_error
        ExperienceChatCode.INVALID_RESPONSE -> R.string.assistant_response_invalid
        "chat_cancelled" -> R.string.experience_chat_cancelled
        ExperienceChatCode.CHAT_LIMIT -> R.string.experience_chat_limit
        "line_replayed" -> R.string.experience_line_replayed
        "line_positioned" -> R.string.experience_line_positioned
        "lyric_no_previous" -> R.string.experience_lyric_no_previous
        "lyric_no_next" -> R.string.experience_lyric_no_next
        "no_current_song" -> R.string.experience_no_song
        "stale_song" -> R.string.experience_stale_song
        "seek_unavailable" -> R.string.experience_seek_unavailable
        "no_timed_lyric_line" -> R.string.experience_no_timed_line
        "binding_unavailable" -> R.string.experience_binding_unavailable
        "local_library_loading" -> R.string.experience_local_loading
        "local_access_unavailable" -> R.string.experience_local_access
        "local_favorites_changed" -> R.string.experience_favorites_changed
        "local_favorites_empty" -> R.string.experience_favorites_empty
        "local_shuffle_started" -> R.string.experience_shuffle_started
        "playback_unavailable" -> R.string.experience_play_unavailable
        "netease_sign_in" -> R.string.experience_netease_sign_in
        "netease_unsupported" -> R.string.experience_netease_unsupported
        else -> musicStatus(code)
    }

private fun musicStatus(code: String): Int =
    when (code) {
        "online_search_empty" -> R.string.experience_search_empty
        "assistant_private" -> R.string.assistant_private
        "assistant_choose_version" -> R.string.assistant_choose_version
        "advice_check" -> R.string.assistant_advice_check
        "advice_invalid" -> R.string.assistant_advice_invalid
        "music_private_terms" -> R.string.music_private_terms
        "assistant_offline" -> R.string.assistant_offline
        "music_clarify_source" -> R.string.music_clarify_source
        "music_source_conflict" -> R.string.music_source_conflict
        "music_named_choose" -> R.string.music_named_choose
        "music_search_limited" -> R.string.music_search_limited
        "music_library_incomplete" -> R.string.music_library_incomplete
        "music_source_unavailable" -> R.string.experience_search_source_unavailable
        "music_source_cannot_play" -> R.string.experience_search_source_cannot_play
        "online_login_required" -> R.string.experience_netease_sign_in
        ONLINE_STALE_ACCOUNT -> R.string.experience_search_account_changed
        ONLINE_STALE_RESULTS -> R.string.experience_search_stale
        "online_invalid_number" -> R.string.experience_search_number_invalid
        "online_track_unavailable" -> R.string.experience_search_track_unavailable
        "online_play_submitted" -> R.string.experience_search_play_submitted
        ONLINE_PLAY_ALREADY_DECIDED -> R.string.experience_search_play_already_decided
        INSPECTION_ONLY -> R.string.assistant_inspection_only
        ONLINE_PLAY_INTENT_REQUIRED -> R.string.experience_search_play_intent_required
        ONLINE_PLAY_NUMBER_MISMATCH -> R.string.experience_search_play_number_mismatch
        else -> sceneStatusLabels[code] ?: nativeExperienceStatus(code)
    }

private fun nativeExperienceStatus(code: String): Int =
    when (code) {
        "motion_tempo_default" -> R.string.experience_motion_tempo_default
        "motion_tempo_quick" -> R.string.experience_motion_tempo_quick
        "native_result" -> R.string.experience_native_result
        "native_submitted" -> R.string.experience_native_submitted
        "playlist_list" -> R.string.experience_playlist_list
        "playlist_read" -> R.string.experience_playlist_read
        "playlist_saved" -> R.string.experience_playlist_saved
        "qq_music_key_rejected" -> R.string.experience_qq_music_key_rejected
        "qq_music_rate_limited" -> R.string.experience_qq_music_rate_limited
        "qq_music_search_failed" -> R.string.experience_qq_music_search_failed
        "qq_music_page_opened" -> R.string.experience_qq_music_page_opened
        "playlist_order_verified" -> R.string.experience_playlist_order_verified
        "playlist_order_unverified" -> R.string.experience_playlist_order_unverified
        PLAYLIST_ORDER_REQUIRED -> R.string.experience_playlist_order_required
        "playlist_deleted" -> R.string.experience_playlist_deleted
        "playlist_workflow_preview" -> R.string.experience_playlist_draft
        "playlist_workflow_complete" -> R.string.experience_playlist_workflow_complete
        "playlist_workflow_partial" -> R.string.experience_playlist_workflow_partial
        "playlist_workflow_cancelled" -> R.string.experience_playlist_workflow_cancelled
        "playlist_choices_required" -> R.string.experience_playlist_choices_required
        "requires_confirmation" -> R.string.experience_native_confirmation
        "confirmation_pending" -> R.string.experience_confirmation_pending
        "stale_context" -> R.string.experience_search_account_changed
        "stale_reference" -> R.string.experience_search_stale
        "invalid_number" -> R.string.experience_search_number_invalid
        "unavailable_object" -> R.string.experience_search_track_unavailable
        "unknown_outcome" -> R.string.experience_native_unknown
        "request_limit" -> R.string.experience_native_request_limit
        "cancelled" -> R.string.experience_chat_cancelled
        "system_stats_ready" -> R.string.experience_system_stats_ready
        "system_translation_ready" -> R.string.experience_system_translation_ready
        "system_scan_submitted" -> R.string.experience_system_scan_submitted
        "system_scan_cancelled" -> R.string.experience_system_scan_cancelled
        "system_no_authorized_folders" -> R.string.experience_system_no_folders
        "system_scan_busy" -> R.string.experience_system_scan_busy
        "system_cache_preview" -> R.string.experience_system_cache_preview
        "system_cache_confirm" -> R.string.experience_native_confirmation
        "system_cache_stale" -> R.string.experience_system_cache_stale
        "system_cache_complete" -> R.string.experience_system_cache_complete
        "system_cache_empty" -> R.string.experience_system_cache_empty
        "system_navigation_requested" -> R.string.experience_system_navigation
        "system_navigation_unavailable" -> R.string.experience_system_navigation_unavailable
        else -> playbackStatusLabel(code)
    }

private fun playbackStatusLabel(code: String): Int =
    when (code) {
        "private_fm_queue_locked" -> R.string.experience_private_fm_queue_locked
        "queue_next_unavailable" -> R.string.queue_next_unavailable
        "queue_already_current" -> R.string.queue_already_current
        "queue_current_track" -> R.string.queue_current_track
        "playback_help" -> R.string.assistant_commands
        "quality_online" -> R.string.player_quality
        "quality_local" -> R.string.player_quality_local
        "quality_cached" -> R.string.player_quality_cached
        "quality_loading" -> R.string.player_quality_loading
        "quality_unknown" -> R.string.assistant_quality_unknown
        "queue_paused_track" -> R.string.queue_paused_track
        "queue_buffering" -> R.string.player_buffering
        "queue_page_missing" -> R.string.queue_page_missing
        "lyric_page_missing" -> R.string.assistant_lyric_missing
        "queue_at_start" -> R.string.queue_at_start
        "queue_last_page" -> R.string.queue_last_page
        "queue_empty" -> R.string.queue_empty
        "queue_time" -> R.string.queue_time
        "queue_time_visible" -> R.string.queue_time_visible
        "queue_time_incomplete" -> R.string.queue_time_incomplete
        "queue_time_radio" -> R.string.queue_time_radio
        "queue_all_hidden" -> R.string.queue_all_hidden
        "queue_already_next" -> R.string.queue_already_next
        "queue_undo_unavailable" -> R.string.queue_undo_unavailable
        "queue_undo_submitted" -> R.string.queue_undo_submitted
        "queue_next_submitted" -> R.string.queue_next_submitted
        "favorite_on" -> R.string.assistant_favorite_on
        "favorite_off" -> R.string.assistant_favorite_off
        "like_unavailable" -> R.string.assistant_favorite_unavailable
        "queue_remove_submitted" -> R.string.queue_remove_submitted
        "seek_submitted" -> R.string.player_seek_submitted
        "lyrics_unavailable" -> R.string.player_no_timed_lyrics
        "lyric_positions" -> R.string.player_lyric_matches
        "lyric_first_page" -> R.string.player_lyric_first_page
        "lyric_occurrence_missing" -> R.string.player_lyric_occurrence_missing
        "lyric_no_matches" -> R.string.player_lyric_empty
        "queue_no_matches" -> R.string.queue_search_empty
        "queue_first_page" -> R.string.queue_first_page
        "queue_list" -> R.string.player_queue
        "queue_page_unavailable" -> R.string.queue_page_unavailable
        else -> R.string.experience_failed
    }

@Composable
private fun AssistantSceneAction(
    model: AmiViewModel,
    accountSession: Long,
) {
    val scenes by model.scenes.state.collectAsStateWithLifecycle()
    var open by rememberSaveable(accountSession) { mutableStateOf(false) }
    ActionIcon(
        Icons.Rounded.Headphones,
        if (scenes.draft == null) stringResource(R.string.assistant_scene_create) else "调整场景条件",
        { open = true },
        enabled = scenes.ready && !scenes.busy,
        modifier = Modifier.testTag("assistant-scene-conditions"),
    )
    if (open) SceneSpecDialog(model.scenes, scenes.draft) { open = false }
}

private fun List<ExperienceChatMessage>.activeTaskMessage(since: Long): Long? = lastOrNull { it.id >= since && it.code?.startsWith("scene_") == true }?.id ?: firstOrNull { it.id >= since }?.id ?: lastOrNull()?.id

private val sceneStatusLabels =
    mapOf(
        "scene_draft_changed" to R.string.scene_tool_draft_changed,
        "scene_saved" to R.string.scene_tool_saved,
        "scene_play_requested" to R.string.scene_tool_play_requested,
        "scene_update_failed" to R.string.scene_tool_update_failed,
    )

private fun LazyListScope.assistantHistoryHeader(
    header: (@Composable () -> Unit)?,
    task: (@Composable () -> Unit)?,
    empty: Boolean,
) {
    if (header != null || (task != null && empty)) {
        item(key = ASSISTANT_HEADER_KEY) {
            header?.invoke()
            if (empty) task?.invoke()
        }
    }
}
