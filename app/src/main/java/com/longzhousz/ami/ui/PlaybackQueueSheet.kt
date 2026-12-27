package com.longzhousz.ami.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.MyLocation
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.longzhousz.ami.AmiViewModel
import com.longzhousz.ami.R
import com.longzhousz.ami.core.CloudLikes
import com.longzhousz.ami.core.LibrarySnapshot
import com.longzhousz.ami.core.QueueRows
import com.longzhousz.ami.core.Song
import com.longzhousz.ami.core.experience.ExperienceLayout
import com.longzhousz.ami.core.experience.ExperiencePage
import com.longzhousz.ami.core.experience.surfaceSlots
import com.longzhousz.ami.core.isCloudSong
import com.longzhousz.ami.core.queueSourceFilter
import com.longzhousz.ami.core.queueTimeLabel
import com.longzhousz.ami.core.searchDocument
import com.longzhousz.ami.core.searchQueue
import com.longzhousz.ami.core.timing
import com.longzhousz.ami.playback.PlaybackState
import com.longzhousz.ami.playback.playNextDestination
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private class QueueNotice(
    val message: Int,
    val revision: Long?,
)

@Composable
private fun queueFeedback(
    model: AmiViewModel,
    hidden: Set<String>,
    snackbar: SnackbarHostState,
): (Int) -> Unit {
    val resources = LocalResources.current
    var notice by remember { mutableStateOf<QueueNotice?>(null) }
    // A newer edit replaces the previous action. The sheet owns the lifetime of the snackbar.
    LaunchedEffect(notice) {
        val result = notice ?: return@LaunchedEffect
        val revision = result.revision
        val answer =
            snackbar.showSnackbar(
                resources.getString(result.message),
                actionLabel = revision?.let { resources.getString(R.string.queue_undo) },
                duration = SnackbarDuration.Short,
            )
        if (answer == SnackbarResult.ActionPerformed && revision != null) {
            val restored = model.playback.undoQueueChange(revision, hidden) { model.experiences.state.value.layout.hiddenSources == hidden }
            model.showMessage(resources.getString(if (restored) R.string.queue_undo_done else R.string.queue_undo_unavailable))
        }
    }
    return { notice = QueueNotice(it, model.playback.undoableQueueRevision(hidden)) }
}

@Composable
internal fun AppPlaybackQueue(
    model: AmiViewModel,
    playback: PlaybackState,
    cover: String?,
    library: LibrarySnapshot,
    likes: CloudLikes,
    layout: ExperienceLayout,
    snackbar: SnackbarHostState,
    onDismiss: () -> Unit,
) {
    val catalog =
        model.cloud.catalog
            .collectAsStateWithLifecycle()
            .value
    val editable =
        playback.connected && model.cloud.radio
            .collectAsStateWithLifecycle()
            .value == null
    val visible = remember(layout.hiddenSources) { queueSourceFilter(layout.hiddenSources) }
    val report = queueFeedback(model, layout.hiddenSources, snackbar)
    val metadata: (String) -> Song? = { id -> library.songsById[id] ?: catalog[id] }
    PlaybackQueueSheet(
        playback.queue,
        playback.id,
        cover,
        songFor = { id ->
            metadata(id)?.let { if (it.isCloudSong()) it.copy(favorite = it.neteaseId in likes.ids) else it }
        },
        onDismiss = onDismiss,
        onPlay = { index -> model.playback.jumpInQueue(playback, index) },
        onFavorite = model::favorite,
        favoriteEnabled = { song ->
            !song.isCloudSong() || (model.cloud.direct && likes.ready && song.neteaseId !in likes.pending)
        },
        visible = visible,
        layout = layout,
        currentIndex = playback.currentIndex,
        timingSource = metadata.takeIf { editable },
        document = { id -> library.songDocument(id) ?: catalog[id]?.searchDocument() },
        queueActions = { index ->
            val next = playback.playNextDestination(index)
            QueueRowActions(
                playback.queueRevision,
                playback.currentIndex,
                if (editable && next != null && next != index) ({ if (model.playback.playNext(playback, index)) report(R.string.queue_next_done) }) else null,
                if (editable && index != playback.currentIndex) ({ if (model.playback.removeFromQueue(playback, index)) report(R.string.queue_remove_done) }) else null,
            )
        },
        snackbar = snackbar,
    )
}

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
    visible: ((String) -> Boolean)? = null,
    layout: ExperienceLayout = ExperienceLayout(),
    currentIndex: Int? = ids.indexOf(currentId).takeIf { it >= 0 },
    document: (String) -> String? = { songFor(it)?.searchDocument() },
    queueActions: ((Int) -> QueueRowActions)? = null,
    snackbar: SnackbarHostState? = null,
    timingSource: ((String) -> Song?)? = null,
) {
    val rows = remember(ids, visible) { QueueRows(ids, visible) }
    val slots = remember(layout) { layout.surfaceSlots(ExperiencePage.QUEUE) }
    val custom = ExperiencePage.QUEUE in layout.pages
    val hasSongs = LocalTrackSlots.current.isNotEmpty() && (!custom || slots.any { it.type == "queue_songs" })
    val title: @Composable (Modifier) -> Unit = { modifier -> QueueHeading(rows, timingSource.takeIf { hasSongs }, modifier) }
    PlayerListSheet("queue", cover, onDismiss, snackbar) { close, closing ->
        val headerOffset = if (custom) slots.indexOfFirst { it.type == "queue_songs" }.coerceAtLeast(0) else 0
        val active = rows.rowOf(currentIndex)?.plus(headerOffset)?.takeIf { hasSongs }
        QueueContent(rows, active, if (custom) null else title, hasSongs, document, close) { matches, searching ->
            val songs: LazyListScope.() -> Unit = {
                if (hasSongs) {
                    queueTracks(rows, matches, searching) { index, number ->
                        val song = songFor(ids[index])
                        if (song == null) {
                            Text(
                                stringResource(R.string.queue_track_unavailable, number),
                                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 18.dp),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            return@queueTracks
                        }
                        val current = index == currentIndex
                        SongRow(
                            song,
                            current,
                            {
                                if (!closing) {
                                    onPlay(index)
                                    close()
                                }
                            },
                            { if (!closing) onFavorite(song) },
                            number = number,
                            modifier = Modifier.testTag("queue-track-$index").semantics { selected = current },
                            favoriteEnabled = favoriteEnabled(song),
                            enabled = !closing,
                            searchDetails = if (searching) song.searchSubtitle() else null,
                            queue = queueActions?.invoke(index),
                        )
                    }
                }
            }
            if (custom) {
                slots.forEach { slot ->
                    when (slot.type) {
                        "queue_heading" -> item(key = "slot:${slot.id}") { title(Modifier) }
                        "queue_songs" -> songs()
                        else -> item(key = "slot:${slot.id}") { Text(stringResource(R.string.experience_library_component_unavailable)) }
                    }
                }
            } else {
                songs()
            }
        }
    }
}

private fun LazyListScope.queueTracks(
    rows: QueueRows,
    matches: List<Int>?,
    searching: Boolean,
    track: @Composable (index: Int, number: Int) -> Unit,
) {
    if (rows.size == 0) {
        item(key = "queue-empty") {
            SearchEmpty(stringResource(if (rows.ids.isEmpty()) R.string.queue_empty else R.string.queue_all_hidden))
        }
        return
    }
    if (searching) {
        if (matches == null) {
            item(key = "queue-search-loading") { LinearProgressIndicator(Modifier.fillMaxWidth()) }
            return
        }
        item(key = "queue-search-results") {
            val text = if (matches.isEmpty()) stringResource(R.string.queue_search_empty) else stringResource(R.string.queue_search_count, matches.size)
            Text(text, Modifier.padding(horizontal = 12.dp, vertical = 8.dp), style = MaterialTheme.typography.bodyMedium)
        }
    }
    items(matches?.size ?: rows.size, key = { position ->
        val index = rows.indexAt(matches?.get(position) ?: position)
        "$index:${rows.ids[index]}"
    }) { position ->
        val row = matches?.get(position) ?: position
        track(rows.indexAt(row), row + 1)
    }
}

@Composable
private fun QueueContent(
    rows: QueueRows,
    active: Int?,
    title: (@Composable (Modifier) -> Unit)?,
    hasSongs: Boolean,
    document: (String) -> String?,
    close: () -> Unit,
    content: LazyListScope.(matches: List<Int>?, searching: Boolean) -> Unit,
) {
    var expanded by rememberSaveable(hasSongs) { mutableStateOf(false) }
    var query by rememberSaveable(hasSongs) { mutableStateOf("") }
    val focus = LocalFocusManager.current
    val collapse = {
        focus.clearFocus()
        query = ""
        expanded = false
    }
    BackHandler(expanded, onBack = collapse)
    val text = query.trim()
    val matches =
        if (text.isEmpty()) {
            null
        } else {
            key(rows, text, document) {
                val result by produceState<List<Int>?>(null) {
                    value =
                        withContext(Dispatchers.Default) {
                            searchQueue(rows.size, text) { row -> document(rows.ids[rows.indexAt(row)]) }.indices
                        }
                }
                result
            }
        }
    val browsing = rememberLazyListState(((active ?: 0) - 1).coerceAtLeast(0))
    val list = rememberQueryScrollState(text, browsing) { rememberLazyListState() }
    val listLayer = rememberLayerBackdrop()
    val toolbarBackdrop = rememberGlassBackdropOver(LocalGlassBackdrop.current, listLayer)
    val density = LocalDensity.current
    var toolbarHeight by remember { mutableStateOf(56.dp) }
    val motion = LocalAmiMotion.current
    Box(Modifier.fillMaxSize()) {
        LazyColumn(
            Modifier.fillMaxSize().layerBackdrop(listLayer).testTag("queue-tracks"),
            state = list,
            contentPadding =
                PaddingValues(
                    top = toolbarHeight,
                    start = 16.dp,
                    end = 16.dp,
                    bottom = 24.dp + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding(),
                ),
        ) {
            content(matches, text.isNotEmpty())
        }
        CompositionLocalProvider(LocalGlassBackdrop provides toolbarBackdrop) {
            AnimatedContent(
                expanded,
                modifier =
                    Modifier
                        .align(Alignment.TopEnd)
                        .onSizeChanged { toolbarHeight = with(density) { it.height.toDp() } }
                        .padding(start = 16.dp, end = 16.dp, bottom = 8.dp),
                transitionSpec = { motion.page(targetState) },
                contentAlignment = Alignment.TopEnd,
                label = "queue-search",
            ) { searching ->
                if (searching) {
                    val requester = remember { FocusRequester() }
                    LaunchedEffect(expanded) { if (expanded) requester.requestFocus() }
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ActionIcon(Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.library_search_collapse), collapse)
                        LibrarySearchField(
                            query,
                            { query = it.take(100) },
                            requester,
                            stringResource(R.string.queue_search_hint),
                            "queue-search",
                            Modifier.weight(1f),
                        ) { focus.clearFocus() }
                    }
                } else {
                    QueueToolbar(rows.size, title, hasSongs, active, browsing, { expanded = true }, close)
                }
            }
        }
    }
}

@Composable
private fun QueueToolbar(
    size: Int,
    title: (@Composable (Modifier) -> Unit)?,
    hasSongs: Boolean,
    active: Int?,
    list: LazyListState,
    expand: () -> Unit,
    close: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val motion = LocalAmiMotion.current
    val locate by remember(list, active) {
        derivedStateOf {
            val layout = list.layoutInfo
            active != null && layout.totalItemsCount > 0 &&
                layout.visibleItemsInfo.none {
                    it.index == active && it.offset >= 0 && it.offset + it.size <= layout.viewportEndOffset
                }
        }
    }
    val searchable = hasSongs && size > 0
    QueueBar(size, title, searchable) {
        AnimatedVisibility(
            locate,
            enter = expandHorizontally(tween(motion.millis(220, 150))) + fadeIn(tween(motion.millis(180, 125))),
            exit = shrinkHorizontally(tween(motion.millis(200, 150))) + fadeOut(tween(motion.millis(140, 100))),
        ) {
            ActionIcon(Icons.Rounded.MyLocation, stringResource(R.string.queue_current), {
                if (active != null) {
                    scope.launch {
                        val target = (active - 1).coerceAtLeast(0)
                        if (motion.enabled) list.animateScrollToItem(target) else list.scrollToItem(target)
                    }
                }
            }, glass = false)
        }
        if (searchable) ActionIcon(Icons.Rounded.Search, stringResource(R.string.queue_search), expand, glass = false)
        ActionIcon(Icons.Rounded.Close, stringResource(R.string.queue_close), close, glass = false)
    }
}

@Composable
private fun QueueBar(
    size: Int,
    title: (@Composable (Modifier) -> Unit)?,
    searchable: Boolean,
    controls: @Composable RowScope.() -> Unit,
) {
    BoxWithConstraints {
        // Reserve all three touch targets even while Locate is hidden. Scrolling must not change the bar's height.
        val available = maxWidth - if (searchable) 168.dp else 72.dp
        val split =
            if (title == null) {
                false
            } else {
                val width = rememberTextMeasurer().measure(stringResource(R.string.queue_heading, size), MaterialTheme.typography.titleLarge).size.width
                width > with(LocalDensity.current) { available.roundToPx() }
            }
        GlassSurface(
            // The fixed title covers scrolling rows. Keep touches on its body out of the tracks behind it.
            Modifier.pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent() } },
            shape = RoundedCornerShape(28.dp),
        ) {
            Column {
                if (split) title?.invoke(Modifier.fillMaxWidth().padding(start = 20.dp, end = 16.dp, top = 10.dp))
                val row = if (title == null) Modifier else Modifier.fillMaxWidth().padding(start = 20.dp, end = 4.dp)
                Row(row, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.End) {
                    if (!split) title?.invoke(Modifier.weight(1f).padding(vertical = 4.dp))
                    controls()
                }
            }
        }
    }
}

@Composable
private fun QueueHeading(
    rows: QueueRows,
    metadata: ((String) -> Song?)?,
    modifier: Modifier,
) {
    Column(modifier) {
        Text(stringResource(R.string.queue_heading, rows.size), style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (metadata != null && rows.size > 1 && LocalTrackSlots.current.any { it.type == "row_duration" }) {
            key(rows, metadata) {
                val duration by produceState<String?>(null) {
                    value = withContext(Dispatchers.Default) { rows.timing(read = metadata)?.let { queueTimeLabel(it.totalMs) } }
                }
                duration?.let { label ->
                    val caption = if (rows.size < rows.ids.size) R.string.queue_duration_visible else R.string.queue_duration
                    Text(stringResource(caption, label), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}
