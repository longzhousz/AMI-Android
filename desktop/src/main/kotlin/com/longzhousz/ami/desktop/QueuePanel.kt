package com.longzhousz.ami.desktop

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.PlaylistPlay
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.longzhousz.ami.core.*
import com.longzhousz.ami.playback.PlaybackState
import com.longzhousz.ami.playback.playNextDestination
import kotlinx.coroutines.*
import java.awt.Cursor
import kotlin.math.roundToInt

private val rowShape = RoundedCornerShape(12.dp)
private val rowHeight = 60.dp
private val movePointer = PointerIcon(Cursor.getPredefinedCursor(Cursor.MOVE_CURSOR))

internal suspend fun queueLength(songs: List<Song>): String? {
    var total = 0L
    val context = currentCoroutineContext()
    songs.forEachIndexed { i, track ->
        if (i % 64 == 0) context.ensureActive()
        if (track.duration <= 0 || track.duration > Long.MAX_VALUE - total) return null
        total += track.duration
    }
    return queueTimeLabel(total)
}

@Composable
internal fun ColumnScope.QueuePanel(
    model: DesktopModel,
    overlay: PanelFocus? = null,
) {
    val player = model.player
    val playback = player.playback.collectAsState()
    val controls by remember(playback) {
        derivedStateOf {
            val frame = playback.value
            frame.copy(state = frame.state.copy(position = 0, advancing = false))
        }
    }
    val (state, queue) = controls
    val search = remember { FocusRequester() }
    LaunchedEffect(overlay, queue.isEmpty()) {
        if (overlay != null) (if (queue.isEmpty()) overlay.close else search).requestFocus()
    }
    if (queue.isEmpty()) {
        Hint(desktopText("queue.none"))
        return
    }
    var query by remember { mutableStateOf("") }
    val term = query.trim()
    val list = rememberLazyListState()
    var locate by remember { mutableIntStateOf(0) }
    var total by remember(state.queueRevision) { mutableStateOf<String?>(null) }
    LaunchedEffect(state.queueRevision) {
        total = withContext(Dispatchers.Default) { queueLength(queue) }
    }
    var results by remember(state.queueRevision, term) { mutableStateOf<List<Int>?>(null) }
    LaunchedEffect(state.queueRevision, term) {
        if (term.isNotEmpty()) {
            results = withContext(Dispatchers.Default) { searchQueue(queue.size, term) { queue[it].searchDocument() }.indices }
        }
    }
    val matches = if (term.isBlank()) null else results.orEmpty()
    LaunchedEffect(state.id, term, locate) {
        val at = if (term.isEmpty()) ((state.currentIndex ?: 0) - 1).coerceAtLeast(0) else 0
        list.scrollToItem(at)
    }
    Search(query, { query = it }, desktopText("queue.find"), Modifier.fillMaxWidth().focusRequester(search))
    Row(verticalAlignment = Alignment.CenterVertically) {
        val summary =
            when {
                term.isNotEmpty() -> desktopText("queue.results").format(matches?.size ?: 0, queue.size)
                else -> listOfNotNull(desktopText("queue.size").format(queue.size), total).joinToString("  ·  ")
            }
        Hint(summary, Modifier.weight(1f))
        if (player.undoable.collectAsState().value != null) {
            Symbol(Icons.AutoMirrored.Rounded.Undo, desktopText("queue.undo")) { model.undoFromPanel(state.queueRevision) }
        }
        Symbol(Icons.Rounded.MyLocation, desktopText("queue.locate")) {
            query = ""
            locate++
        }
    }
    if (term.isNotEmpty()) {
        val hint =
            when {
                results == null -> "chat.wait"
                matches.isNullOrEmpty() -> "queue.empty"
                else -> "queue.filtered"
            }
        Hint(desktopText(hint), Modifier.padding(bottom = 6.dp))
    }
    QueueList(model, state, queue, matches, list, Modifier.weight(1f))
}

@Composable
private fun QueueList(
    model: DesktopModel,
    state: PlaybackState,
    songs: List<Song>,
    matches: List<Int>?,
    list: LazyListState,
    modifier: Modifier,
) {
    val player = model.player
    val enabled = matches == null && model.panel == Panel.Queue
    val revision = state.queueRevision
    var drag by remember(enabled, revision, state.currentIndex) { mutableStateOf<QueueDrag?>(null) }
    ScrollDuringDrag(drag, list)
    val target =
        if (enabled) {
            Modifier.queueDrag(list, revision, state.currentIndex, { drag = it }) { from, to ->
                if (model.panel == Panel.Queue) player.move(from, to, state)
            }
        } else {
            Modifier
        }
    Box(modifier.fillMaxWidth().clipToBounds().then(target)) {
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(end = 6.dp),
            state = list,
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            items(matches?.size ?: songs.size) { row ->
                val index = matches?.get(row) ?: row
                val shift = key(revision) { animateFloatAsState(drag?.shift(index) ?: 0f, tween(137)) }
                val lifted = drag?.from == index
                val item =
                    Modifier.graphicsLayer {
                        translationY = shift.value
                        alpha = if (lifted) 0f else 1f
                    }
                QueueRow(player, state, songs[index], index, enabled, item)
            }
        }
        VerticalScrollbar(rememberScrollbarAdapter(list), Modifier.align(Alignment.CenterEnd).fillMaxHeight())
        drag?.let { preview -> LiftedTrack(songs[preview.from], preview) }
    }
}

@Composable
private fun QueueRow(
    player: DesktopPlayer,
    state: PlaybackState,
    song: Song,
    index: Int,
    enabled: Boolean,
    modifier: Modifier,
) {
    val selected = index == state.currentIndex
    val movable = !selected && enabled
    val input = remember { MutableInteractionSource() }
    val focused by input.collectIsFocusedAsState()
    val hovered by input.collectIsHoveredAsState()
    val focus = LocalFocusManager.current
    val surface =
        when {
            selected -> tile
            focused || hovered -> Color.White.copy(.04f)
            else -> Color.Transparent
        }
    Row(
        modifier
            .fillMaxWidth()
            .height(rowHeight)
            .clip(rowShape)
            .background(surface)
            .then(if (focused) Modifier.border(1.dp, accent, rowShape) else Modifier),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val grip = if (movable) Modifier.pointerHoverIcon(movePointer) else Modifier
        Column(grip.width(handleWidth).fillMaxHeight(), Arrangement.Center, Alignment.CenterHorizontally) {
            Text((index + 1).toString(), color = if (selected) accent else subtle, fontSize = if (index >= 9999) 10.sp else 12.sp, maxLines = 1)
            if (movable) Icon(Icons.Rounded.DragHandle, desktopText("queue.drag"), Modifier.size(18.dp), subtle)
        }
        Row(
            Modifier
                .weight(1f)
                .fillMaxHeight()
                .onKeyEvent { movable && it.moveInQueue(player, state, index, focus) }
                .clickable(interactionSource = input, indication = LocalIndication.current, onClickLabel = desktopText("queue.jump").format(index + 1)) { player.jumpAt(index, state.queueRevision) }
                .pointerHoverIcon(PointerIcon.Hand),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Artwork(song, Modifier.size(36.dp), 8.dp)
            TrackTitle(song, Modifier.weight(1f).padding(horizontal = 8.dp))
        }
        if (selected) {
            Icon(Icons.Rounded.GraphicEq, desktopText("queue.current"), Modifier.padding(horizontal = 8.dp), accent)
        } else {
            val destination = state.playNextDestination(index)
            if (destination != null && destination != index) {
                Symbol(Icons.AutoMirrored.Rounded.PlaylistPlay, desktopText("queue.next")) { player.edit(index, true, state) }
            }
            Symbol(Icons.Rounded.RemoveCircleOutline, desktopText("chat.remove")) { player.edit(index, false, state) }
        }
    }
}

private fun KeyEvent.moveInQueue(
    player: DesktopPlayer,
    state: PlaybackState,
    index: Int,
    focus: FocusManager,
): Boolean {
    if (!isAltPressed || type != KeyEventType.KeyDown) return false
    val to =
        when (key) {
            Key.DirectionUp -> index - 1
            Key.DirectionDown -> index + 1
            else -> return false
        }
    if (to in state.queue.indices && state.sameSelection(player.state.value)) {
        focus.moveFocus(if (to < index) FocusDirection.Up else FocusDirection.Down)
        player.move(index, to, state)
    }
    return true
}

@Composable
private fun LiftedTrack(
    song: Song,
    drag: QueueDrag,
) {
    Row(
        Modifier
            .offset { IntOffset(0, drag.top.roundToInt()) }
            .padding(end = 6.dp)
            .fillMaxWidth()
            .height(rowHeight)
            .shadow(10.dp, rowShape)
            .background(ink.copy(.96f), rowShape)
            .glass(rowShape)
            .border(1.dp, accent.copy(.55f), rowShape)
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Rounded.DragHandle, null, Modifier.padding(end = 8.dp).size(18.dp), accent)
        Artwork(song, Modifier.size(36.dp), 8.dp)
        TrackTitle(song, Modifier.weight(1f).padding(horizontal = 8.dp))
        Label(desktopText("queue.to").format(drag.target + 1), color = accent, bold = true)
    }
}
