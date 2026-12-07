package com.longzhousz.ami.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.longzhousz.ami.R
import com.longzhousz.ami.core.Song
import com.longzhousz.ami.core.experience.ExperienceLayout
import com.longzhousz.ami.core.experience.ExperiencePage
import com.longzhousz.ami.core.experience.surfaceSlots
import kotlinx.coroutines.launch

/** The dialog owns its backdrop. Never draw another window's GraphicsLayer in a moving sheet. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PlaybackQueueSheet(
    ids: List<String>,
    currentId: String?,
    cover: String?,
    songFor: (String) -> Song?,
    onDismiss: () -> Unit,
    onPlay: (Int) -> Unit,
    onFavorite: (Song) -> Unit,
    favoriteEnabled: (Song) -> Boolean = { true },
    visible: (String) -> Boolean = { true },
    layout: ExperienceLayout = ExperienceLayout(),
) {
    val tracks = ids.withIndex().filter { visible(it.value) }
    val slots = layout.surfaceSlots(ExperiencePage.QUEUE)
    val custom = ExperiencePage.QUEUE in layout.pages
    val hasRowSlots = LocalTrackSlots.current.isNotEmpty()
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    var closing by remember { mutableStateOf(false) }
    val close = {
        if (!closing) {
            closing = true
            scope.launch { sheet.hide() }.invokeOnCompletion {
                closing = false
                if (!sheet.isVisible) onDismiss()
            }
        }
        Unit
    }
    MaterialTheme(colorScheme = PlayerColors) {
        ModalBottomSheet(
            onDismiss,
            sheetState = sheet,
            dragHandle = null,
            shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
            containerColor = PlayerColors.surface,
            contentColor = Color.White,
        ) {
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                GlassBackdropHost(
                    Modifier.fillMaxWidth().height((maxHeight * .82f).coerceAtMost(640.dp)).testTag("queue-surface"),
                    background = {
                        CompositionLocalProvider(LocalVisualsActive provides false) { PlayerBackdrop(cover, dark = true) }
                    },
                ) {
                    Column(Modifier.fillMaxSize()) {
                        BottomSheetDefaults.DragHandle(
                            Modifier.align(Alignment.CenterHorizontally).testTag("queue-drag-handle"),
                            color = Color.White.copy(alpha = .3f),
                        )
                        val listLayer = rememberLayerBackdrop()
                        val toolbarBackdrop = rememberGlassBackdropOver(LocalGlassBackdrop.current, listLayer)
                        val density = LocalDensity.current
                        var toolbarHeight by remember { mutableStateOf(56.dp) }
                        val headerOffset = if (custom) slots.indexOfFirst { it.type == "queue_songs" }.coerceAtLeast(0) else 0
                        val list = rememberLazyListState((tracks.indexOfFirst { it.value == currentId } + headerOffset - 1).coerceAtLeast(0))
                        Box(Modifier.fillMaxWidth().weight(1f)) {
                            LazyColumn(
                                Modifier.fillMaxSize().layerBackdrop(listLayer).testTag("queue-tracks"),
                                state = list,
                                contentPadding =
                                    PaddingValues(
                                        top = toolbarHeight,
                                        start = 16.dp,
                                        end = 16.dp,
                                        bottom =
                                            24.dp + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding(),
                                    ),
                            ) {
                                val songs: LazyListScope.() -> Unit = {
                                    if (hasRowSlots) {
                                        itemsIndexed(tracks, key = { _, track -> "${track.index}:${track.value}" }) { position, (index, id) ->
                                            songFor(id)?.let { song ->
                                                SongRow(
                                                    song,
                                                    id == currentId,
                                                    {
                                                        if (!closing) {
                                                            onPlay(index)
                                                            close()
                                                        }
                                                    },
                                                    { if (!closing) onFavorite(song) },
                                                    number = position + 1,
                                                    modifier = Modifier.testTag("queue-track-$index"),
                                                    favoriteEnabled = !closing && favoriteEnabled(song),
                                                )
                                            }
                                        }
                                    }
                                }
                                if (custom) {
                                    slots.forEach { slot ->
                                        when (slot.type) {
                                            "queue_heading" -> item(key = "slot:${slot.id}") { Text("播放队列 · ${tracks.size}", style = MaterialTheme.typography.titleLarge) }
                                            "queue_songs" -> songs()
                                            else -> item(key = "slot:${slot.id}") { Text(stringResource(R.string.experience_library_component_unavailable)) }
                                        }
                                    }
                                } else {
                                    songs()
                                }
                            }
                            CompositionLocalProvider(LocalGlassBackdrop provides toolbarBackdrop) {
                                Box(
                                    Modifier
                                        .align(Alignment.TopEnd)
                                        .onSizeChanged { toolbarHeight = with(density) { it.height.toDp() } }
                                        .padding(start = 16.dp, end = 16.dp, bottom = 8.dp),
                                ) {
                                    if (custom) {
                                        ActionIcon(Icons.Rounded.Close, "关闭播放队列", close)
                                    } else {
                                        GlassSurface(
                                            // The fixed title covers scrolling rows. Keep touches on
                                            // its body out of the tracks behind it; the sheet can still drag.
                                            Modifier.pointerInput(Unit) {
                                                awaitPointerEventScope { while (true) awaitPointerEvent() }
                                            },
                                            shape = CircleShape,
                                        ) {
                                            Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                                Text("播放队列 · ${tracks.size}", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                                                ActionIcon(Icons.Rounded.Close, "关闭播放队列", close, glass = false)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
