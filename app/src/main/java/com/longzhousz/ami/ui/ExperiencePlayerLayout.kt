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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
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
import kotlinx.coroutines.launch

internal fun defaultPlayerExperienceComponents(lyricsVisible: Boolean): List<ExperienceComponent> =
    buildList {
        add(ExperienceComponent(id = "cover", type = "cover", properties = mapOf("size" to if (lyricsVisible) "small" else "large")))
        if (lyricsVisible) add(ExperienceComponent(id = "lyrics", type = "lyrics"))
        add(ExperienceComponent(id = "controls", type = "play_controls"))
    }

@Composable
internal fun ExperiencePlayerLayout(
    projection: ExperiencePlayerProjection,
    song: Song,
    duration: Long,
    onAction: (ExperienceComponent) -> Unit,
    header: @Composable () -> Unit,
    lyrics: @Composable () -> Unit,
    onSelectComponent: ((ExperienceComponent) -> Unit)? = null,
    controls: @Composable (showLyrics: (() -> Unit)?, playButtonModifier: Modifier) -> Unit,
) {
    val list = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val showLyrics: (() -> Unit)? =
        remember(list, scope, projection.lyricsIndex) {
            projection.lyricsIndex.takeIf { it >= 0 }?.let { index ->
                { scope.launch { list.animateScrollToItem(index) } }
            }
        }

    Column(Modifier.fillMaxSize().systemBarsPadding()) {
        header()
        if (projection.instances.isEmpty()) return@Column
        BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
            val contentWidth = maxWidth.coerceAtMost(600.dp)
            val coverLimit = minOf(contentWidth - 32.dp, maxHeight.coerceAtLeast(180.dp), 360.dp).coerceAtLeast(0.dp)
            // Leave room to scroll the page around the nested lyric list, including in landscape.
            val lyricsHeight = (maxHeight * .70f).coerceAtMost(460.dp)
            LazyColumn(
                Modifier.fillMaxSize().testTag("experience-player-layout"),
                state = list,
                contentPadding = PaddingValues(top = 8.dp, bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                items(
                    projection.instances,
                    key = { it.component.id },
                    contentType = { instance -> instance.component.type.takeIf { instance.renderable } },
                ) { (component, renderable) ->
                    val onSelect = onSelectComponent?.let { select -> { select(component) } }
                    val selection =
                        Modifier.selectExperienceComponent(
                            R.string.experience_player_select_component,
                            onSelect.takeIf { renderable },
                            focusKey = "player:${component.id}",
                            hasControlFocus = component.type == "action_button" || component.type == "play_controls",
                        )
                    Box(Modifier.widthIn(max = contentWidth).testTag("experience-player-${component.id}"), contentAlignment = Alignment.Center) {
                        when (component.type.takeIf { renderable }) {
                            "cover" -> {
                                val size =
                                    when (component.properties["size"]) {
                                        "small" -> 72.dp
                                        "large" -> coverLimit
                                        else -> 168.dp
                                    }.coerceAtMost(coverLimit)
                                val artwork =
                                    if (onSelect != null) {
                                        val label = stringResource(R.string.experience_player_cover)
                                        selection.clearAndSetSemantics { contentDescription = label }
                                    } else {
                                        Modifier
                                    }
                                Cover(song.cover, song.album, artwork.size(size), animateChanges = true)
                            }

                            "lyrics" -> {
                                Column {
                                    if (onSelect != null) {
                                        Box(
                                            Modifier.padding(horizontal = 30.dp).then(selection).semantics { heading() },
                                            contentAlignment = Alignment.CenterStart,
                                        ) {
                                            Text(stringResource(R.string.experience_player_lyrics), style = MaterialTheme.typography.titleMedium)
                                        }
                                    }
                                    Box(Modifier.fillMaxWidth().height(lyricsHeight)) { lyrics() }
                                }
                            }

                            "play_controls" -> {
                                controls(showLyrics, selection)
                            }

                            "action_button" -> {
                                ExperienceActionButton(
                                    component,
                                    onClick = { onAction(component) },
                                    modifier = Modifier.padding(horizontal = 16.dp).then(selection),
                                )
                            }

                            "track_duration" -> {
                                Text(
                                    stringResource(R.string.experience_player_track_duration, durationLabel(duration)),
                                    selection.padding(horizontal = 16.dp, vertical = 10.dp),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                            }

                            else -> {
                                Text(
                                    stringResource(R.string.experience_player_component_unavailable),
                                    Modifier.padding(16.dp),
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
        val requester = remember { FocusRequester() }
        DisposableEffect(focus, focusKey, requester) {
            focus?.targets?.set(focusKey, requester)
            onDispose { focus?.targets?.remove(focusKey, requester) }
        }
        val label = stringResource(actionLabel)
        val select by rememberUpdatedState {
            focus?.origin = focusKey
            onSelect()
        }
        val haptics = LocalHapticFeedback.current
        Modifier
            .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
            .focusRequester(requester)
            .focusProperties { canFocus = true }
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
