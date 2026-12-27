package com.longzhousz.ami.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.longzhousz.ami.R
import com.longzhousz.ami.core.Song
import com.longzhousz.ami.core.durationLabel
import com.longzhousz.ami.core.experience.ExperienceComponent
import com.longzhousz.ami.core.experience.ExperiencePlayerProjection
import com.longzhousz.ami.core.experience.PlayerLeaf
import kotlinx.coroutines.launch

internal fun defaultPlayerExperienceComponents(lyricsVisible: Boolean): List<ExperienceComponent> =
    com.longzhousz.ami.core.experience
        .defaultPlayerExperienceComponents(lyricsVisible)

@Composable
internal fun ExperiencePlayerLayout(
    projection: ExperiencePlayerProjection,
    song: Song,
    duration: Long,
    onAction: (ExperienceComponent) -> Unit,
    header: @Composable ((() -> Unit)?) -> Unit,
    lyrics: @Composable () -> Unit,
    onSelectComponent: ((ExperienceComponent) -> Unit)? = null,
    atom: @Composable (PlayerLeaf, ExperienceComponent, Modifier, (() -> Unit)?, (() -> Unit)?) -> Unit,
    controls: @Composable (showLyrics: (() -> Unit)?, playButtonModifier: Modifier) -> Unit,
) {
    val list = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val children = remember(projection) { projection.instances.groupBy { it.component.parentId } }
    val roots = children[null].orEmpty()
    val firstLyrics = projection.instances.getOrNull(projection.lyricsIndex)?.component
    val lyricsRequester = remember { BringIntoViewRequester() }
    val lyricsRootIndex =
        remember(projection) {
            val byId = projection.instances.associateBy { it.component.id }
            val root = generateSequence(firstLyrics) { node -> byId[node.parentId]?.component }.lastOrNull()
            roots.indexOfFirst { it.component.id == root?.id }
        }
    val showLyrics: (() -> Unit)? =
        if (lyricsRootIndex >= 0) {
            {
                scope.launch {
                    list.animateScrollToItem(lyricsRootIndex)
                    lyricsRequester.bringIntoView()
                }
            }
        } else {
            null
        }
    Column(Modifier.fillMaxSize().systemBarsPadding()) {
        header(showLyrics)
        if (roots.isEmpty()) return@Column
        BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
            val contentWidth = maxWidth.coerceAtMost(600.dp)
            val coverLimit = minOf(contentWidth - 32.dp, maxHeight.coerceAtLeast(180.dp), 360.dp).coerceAtLeast(0.dp)
            val lyricsHeight = (maxHeight * .70f).coerceAtMost(460.dp)
            LazyColumn(
                Modifier.fillMaxSize().testTag("experience-player-layout"),
                state = list,
                contentPadding = PaddingValues(top = 8.dp, bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                items(roots, key = { it.component.id }, contentType = { it.component.type }) { root ->
                    Box(Modifier.widthIn(max = contentWidth), contentAlignment = Alignment.Center) {
                        PlayerNode(root, children, atFullWidth = true) { component, renderable ->
                            val select = onSelectComponent?.takeIf { renderable }?.let { { it(component) } }
                            val leaf = PlayerLeaf.of(component.type)
                            val focusKey = "player:${component.id}"
                            val hasControlFocus =
                                when (leaf) {
                                    null -> component.type == "action_button" || component.type == "play_controls"
                                    PlayerLeaf.Title, PlayerLeaf.Artist -> false
                                    else -> true
                                }
                            val selection = Modifier.selectExperienceComponent(R.string.experience_player_select_component, select, focusKey, hasControlFocus)
                            when {
                                !renderable -> {
                                    Text(stringResource(R.string.experience_player_component_unavailable), color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }

                                leaf == PlayerLeaf.Translation && select != null -> {
                                    // Translation owns the long press for its source menu. Its menu can open the assistant.
                                    val focus = LocalAssistantReturnFocus.current
                                    Box(Modifier.assistantFocusTarget(focusKey)) {
                                        atom(leaf, component, Modifier, {
                                            focus?.origin = focusKey
                                            select()
                                        }, showLyrics)
                                    }
                                }

                                leaf != null -> {
                                    atom(leaf, component, selection, select, showLyrics)
                                }

                                component.type == "cover" -> {
                                    PlayerCoverNode(component, song, coverLimit, selection, select != null)
                                }

                                component.type == "lyrics" -> {
                                    val target = if (component == firstLyrics) Modifier.bringIntoViewRequester(lyricsRequester) else Modifier
                                    Column(target) {
                                        if (select != null) {
                                            Box(Modifier.padding(horizontal = 24.dp).then(selection).semantics { heading() }, contentAlignment = Alignment.CenterStart) {
                                                Text(stringResource(R.string.experience_player_lyrics), style = MaterialTheme.typography.titleMedium)
                                            }
                                        }
                                        Box(Modifier.fillMaxWidth().height(lyricsHeight)) { lyrics() }
                                    }
                                }

                                component.type == "play_controls" -> {
                                    controls(showLyrics, selection)
                                }

                                component.type == "action_button" -> {
                                    ExperienceActionButton(component, onClick = { onAction(component) }, modifier = selection)
                                }

                                component.type == "track_duration" -> {
                                    Text(
                                        stringResource(R.string.experience_player_track_duration, durationLabel(duration)),
                                        selection,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        style = MaterialTheme.typography.bodyMedium,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PlayerNode(
    instance: ExperiencePlayerProjection.Instance,
    children: Map<String?, List<ExperiencePlayerProjection.Instance>>,
    atFullWidth: Boolean,
    leaf: @Composable (ExperienceComponent, Boolean) -> Unit,
) {
    val component = instance.component
    val tag = Modifier.testTag("experience-player-${component.id}")
    if (instance.renderable && component.isGroup) {
        val width = if (atFullWidth) Modifier.fillMaxWidth() else Modifier
        val inset = if (component.parentId == null) 24.dp else 0.dp
        ExperienceGroup(component, tag.then(width).padding(horizontal = inset)) {
            for (child in children[component.id].orEmpty()) {
                key(child.component.id) { PlayerNode(child, children, atFullWidth = component.type == "column", leaf) }
            }
        }
    } else {
        val inset = if (component.parentId == null && PlayerLeaf.of(component.type) != null) 24.dp else 0.dp
        Box(tag.padding(horizontal = inset), contentAlignment = Alignment.Center) { leaf(component, instance.renderable) }
    }
}

@Composable
private fun PlayerCoverNode(
    component: ExperienceComponent,
    song: Song,
    limit: Dp,
    modifier: Modifier,
    selectable: Boolean,
) {
    val size =
        when (component.properties["size"]) {
            "small" -> 72.dp
            "large" -> limit
            else -> 168.dp
        }.coerceAtMost(limit)
    val label = stringResource(R.string.experience_player_cover)
    val artwork = if (selectable) modifier.clearAndSetSemantics { contentDescription = label } else Modifier
    Cover(song.cover, song.album, artwork.size(size).playerCoverTarget(), animateChanges = true)
}

@Composable
private fun Modifier.assistantFocusTarget(focusKey: String): Modifier {
    val focus = LocalAssistantReturnFocus.current
    val requester = remember { FocusRequester() }
    DisposableEffect(focus, focusKey, requester) {
        focus?.targets?.set(focusKey, requester)
        onDispose { focus?.targets?.remove(focusKey, requester) }
    }
    return focusRequester(requester).focusProperties { canFocus = true }
}

internal fun Modifier.selectExperienceComponent(
    @StringRes actionLabel: Int,
    onSelect: (() -> Unit)?,
    focusKey: String,
    hasControlFocus: Boolean = false,
): Modifier {
    if (onSelect == null) return this
    // Bind the requester only when the modifier is actually installed on the control.
    return composed {
        val focus = LocalAssistantReturnFocus.current
        val label = stringResource(actionLabel)
        val select by rememberUpdatedState {
            focus?.origin = focusKey
            onSelect()
        }
        val haptics = LocalHapticFeedback.current
        Modifier
            .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
            .assistantFocusTarget(focusKey)
            .then(if (hasControlFocus) Modifier else Modifier.focusable())
            .semantics(mergeDescendants = true) {
                onLongClick(label) {
                    select()
                    true
                }
            }.pointerInput(haptics) {
                awaitEachGesture {
                    // Let the native button or scrollable handle the gesture until the hold is recognized.
                    val down = awaitFirstDown(requireUnconsumed = false)
                    if (awaitLongPressOrCancellation(down.id) == null) return@awaitEachGesture
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    select()
                    // Consume the release before any button click handler sees it.
                    do {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        event.changes.forEach { it.consume() }
                    } while (event.changes.any { it.pressed })
                }
            }
    }
}
