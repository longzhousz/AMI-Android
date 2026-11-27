package com.longzhousz.ami.ui

import androidx.annotation.StringRes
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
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
import com.longzhousz.ami.core.experience.EXPERIENCE_ASSISTANT
import com.longzhousz.ami.core.experience.ExperienceComponent
import com.longzhousz.ami.core.experience.ExperienceLayout
import kotlinx.coroutines.launch

internal fun defaultPlayerExperienceComponents(lyricsVisible: Boolean): List<ExperienceComponent> =
    buildList {
        add(ExperienceComponent(id = "cover", type = "cover", properties = mapOf("size" to if (lyricsVisible) "small" else "large")))
        if (lyricsVisible) add(ExperienceComponent(id = "lyrics", type = "lyrics"))
        add(ExperienceComponent(id = "controls", type = "play_controls"))
    }

private val ExperienceLayout.assistantProperties: Map<String, String>
    get() = shell.firstOrNull { it.type == EXPERIENCE_ASSISTANT }?.properties.orEmpty()

internal val ExperienceLayout.assistantAtTopStart: Boolean
    get() = assistantProperties["position"] == "top_start"

internal val ExperienceLayout.assistantAtBottom: Boolean
    get() = assistantProperties["position"] in setOf("bottom_start", "bottom_end")

internal val ExperienceLayout.assistantEntryWidth: Dp
    get() = if (assistantProperties["label"].isNullOrBlank()) 48.dp else 148.dp

@Composable
internal fun ExperienceLayout.assistantEntryClearance(): Dp {
    if (assistantEntryWidth == 48.dp) return 60.dp
    val fontSize =
        with(LocalDensity.current) {
            MaterialTheme.typography.labelLarge.fontSize
                .toDp()
        }
    return maxOf(48.dp, fontSize * 2.8f + 16.dp) + 12.dp
}

@Composable
internal fun ExperiencePlayerLayout(
    components: List<ExperienceComponent>,
    song: Song,
    duration: Long,
    onAction: (ExperienceComponent) -> Unit,
    header: @Composable () -> Unit,
    lyrics: @Composable () -> Unit,
    onSelectComponent: ((ExperienceComponent) -> Unit)? = null,
    controls: @Composable (showLyrics: (() -> Unit)?, playButtonModifier: Modifier) -> Unit,
    layout: ExperienceLayout = ExperienceLayout(),
) {
    val list = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val sourceComponents = components.filter { it.contentSource?.let(layout::showsSource) != false }
    val showLyricsComponent = layout.hasControl("player_lyrics") && sourceComponents.any { it.type == "lyrics" }
    val showControls = layout.hasPlayerControls(lyricsToggleAvailable = showLyricsComponent)
    val visibleComponents =
        sourceComponents.filter { component ->
            when (component.type) {
                "cover" -> layout.hasControl("player_cover")
                "lyrics" -> showLyricsComponent
                "play_controls" -> showControls
                else -> true
            }
        }
    val lyricsIndex = visibleComponents.indexOfFirst { it.type == "lyrics" }
    val showLyrics: (() -> Unit)? =
        lyricsIndex.takeIf { it >= 0 }?.let { index ->
            { scope.launch { list.animateScrollToItem(index) } }
        }

    Column(Modifier.fillMaxSize().systemBarsPadding()) {
        header()
        if (visibleComponents.isEmpty()) return@Column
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
                items(visibleComponents, key = { it.id }, contentType = { it.type }) { component ->
                    val onSelect = onSelectComponent?.let { select -> { select(component) } }
                    val selection = Modifier.selectExperienceComponent(R.string.experience_player_select_component, onSelect)
                    Box(Modifier.widthIn(max = contentWidth).testTag("experience-player-${component.id}"), contentAlignment = Alignment.Center) {
                        when (component.type) {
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

@Composable
internal fun Modifier.selectExperienceComponent(
    @StringRes actionLabel: Int,
    onSelect: (() -> Unit)?,
): Modifier {
    if (onSelect == null) return this
    val label = stringResource(actionLabel)
    val select by rememberUpdatedState(onSelect)
    val haptics = LocalHapticFeedback.current
    return sizeIn(minWidth = 48.dp, minHeight = 48.dp)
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
