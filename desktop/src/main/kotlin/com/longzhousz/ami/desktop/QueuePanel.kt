package com.longzhousz.ami.desktop

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.*
import androidx.compose.material.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.PlaylistPlay
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.longzhousz.ami.core.*
import com.longzhousz.ami.playback.PlaybackState
import com.longzhousz.ami.playback.playNextDestination
import kotlinx.coroutines.*
import java.awt.Cursor
import kotlin.math.roundToInt

private val rowShape = RoundedCornerShape(14.dp)
private val barShape = RoundedCornerShape(28.dp)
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
    if (queue.isEmpty()) {
        LaunchedEffect(overlay) { overlay?.close?.requestFocus() }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(Panel.Queue.title, Modifier.weight(1f), style = MaterialTheme.typography.h6)
            CloseQueue(model, overlay)
        }
        Column(
            Modifier.fillMaxSize().padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Icon(Icons.AutoMirrored.Rounded.QueueMusic, null, Modifier.size(40.dp), subtle)
            Hint(desktopText("queue.none"))
        }
    } else {
        QueueContents(model, overlay, state, queue)
    }
}

@Composable
private fun ColumnScope.QueueContents(
    model: DesktopModel,
    overlay: PanelFocus?,
    state: PlaybackState,
    queue: List<Song>,
) {
    val search = remember { FocusRequester() }
    val draft = remember { TextFieldState() }
    var expanded by remember { mutableStateOf(false) }
    val editing = expanded || draft.text.isNotEmpty()
    val term = draft.text.toString().trim()
    val active = state.currentIndex
    val anchor = ((active ?: 0) - 1).coerceAtLeast(0)
    val browsing = rememberLazyListState(anchor)
    val filtered = rememberLazyListState()
    val list = if (term.isEmpty()) browsing else filtered
    val locate = browsing.showLocate(active)
    LaunchedEffect(state.id, active) {
        if (term.isEmpty() && locate) browsing.scrollToItem(anchor)
    }
    LaunchedEffect(term) {
        if (term.isNotEmpty()) filtered.scrollToItem(0)
    }
    val (results, summary) = queueSummary(queue, term, state.queueRevision)
    val matches = if (term.isEmpty()) null else results.orEmpty()
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    var inset by remember { mutableStateOf(68.dp) }

    fun collapse() {
        draft.edit { replace(0, length, "") }
        expanded = false
        search.requestFocus()
    }
    Box(
        Modifier.fillMaxWidth().weight(1f).onPreviewKeyEvent {
            if (editing && it.type == KeyEventType.KeyDown && it.key == Key.Escape) {
                collapse()
                true
            } else {
                false
            }
        },
    ) {
        QueueBar(
            draft,
            editing,
            summary,
            search,
            autofocus = overlay != null,
            activate = { expanded = true },
            modifier = Modifier.zIndex(1f).onSizeChanged { inset = with(density) { it.height.toDp() } },
        ) {
            if (model.player.undoable
                    .collectAsState()
                    .value != null
            ) {
                Symbol(Icons.AutoMirrored.Rounded.Undo, desktopText("queue.undo")) { model.undoFromPanel(state.queueRevision) }
            }
            AnimatedVisibility(
                visible = locate || matches != null,
                enter = expandHorizontally(tween(220)) + fadeIn(tween(180)),
                exit = shrinkHorizontally(tween(200)) + fadeOut(tween(140)),
            ) {
                Symbol(Icons.Rounded.MyLocation, desktopText("queue.locate")) {
                    collapse()
                    scope.launch { browsing.animateScrollToItem(anchor) }
                }
            }
            if (editing) {
                Symbol(Icons.AutoMirrored.Rounded.ArrowBack, desktopText("nav.cancelSearch")) { collapse() }
            } else {
                Symbol(Icons.Rounded.Search, desktopText("nav.search")) {
                    expanded = true
                    search.requestFocus()
                }
            }
            CloseQueue(model, overlay)
        }
        QueueList(model, state, queue, matches, list, inset)
        if (results?.isEmpty() == true) {
            Box(Modifier.fillMaxSize().padding(top = inset), contentAlignment = Alignment.Center) {
                Hint(desktopText("queue.empty"))
            }
        }
    }
}

@Composable
private fun LazyListState.showLocate(active: Int?): Boolean {
    val outside by remember(this, active) {
        derivedStateOf {
            val layout = layoutInfo
            active != null && layout.totalItemsCount > 0 &&
                layout.visibleItemsInfo.none { it.index == active && it.offset >= 0 && it.offset + it.size <= layout.viewportEndOffset }
        }
    }
    return outside
}

@Composable
private fun queueSummary(
    queue: List<Song>,
    term: String,
    revision: Long,
): Pair<List<Int>?, String> {
    var total by remember(revision) { mutableStateOf<String?>(null) }
    LaunchedEffect(revision) {
        total = withContext(Dispatchers.Default) { queueLength(queue) }
    }
    var results by remember(revision, term) { mutableStateOf<List<Int>?>(null) }
    LaunchedEffect(revision, term) {
        if (term.isNotEmpty()) {
            results = withContext(Dispatchers.Default) { searchQueue(queue.size, term) { queue[it].searchDocument() }.indices }
        }
    }
    val found = results
    val summary =
        when {
            term.isEmpty() -> listOfNotNull(desktopText("queue.size").format(queue.size), total).joinToString(" · ")
            found == null -> desktopText("chat.wait")
            else -> desktopText("queue.results").format(found.size, queue.size)
        }
    return found to summary
}

@Composable
private fun CloseQueue(
    model: DesktopModel,
    overlay: PanelFocus?,
) {
    Box(if (overlay == null) Modifier else Modifier.focusRequester(overlay.close)) {
        Symbol(Icons.Rounded.Close, desktopText("nav.close")) { if (model.panel == Panel.Queue) model.show(null) }
    }
}

// The heading is the empty field's placeholder. One mounted editor preserves the IME
// composition when typing directly into a newly opened overlay.
@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun QueueBar(
    draft: TextFieldState,
    editing: Boolean,
    summary: String,
    search: FocusRequester,
    autofocus: Boolean,
    activate: () -> Unit,
    modifier: Modifier,
    controls: @Composable RowScope.() -> Unit,
) {
    val source = remember { MutableInteractionSource() }
    val density = LocalDensity.current
    val hint = desktopText("queue.find")
    val keyboard = LocalInputModeManager.current.inputMode == InputMode.Keyboard
    BoxWithConstraints(
        modifier
            .fillMaxWidth()
            .padding(bottom = 8.dp)
            .floatingGlass(28.dp, GlassFinish.Search)
            .focusRing(source, barShape, visible = editing || keyboard)
            .pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent() } }
            .padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
    ) {
        // Reserve space for Locate and Undo even when they are hidden.
        val split = maxWidth < 216.dp + with(density) { 96.sp.toDp() }
        val heading: @Composable (Modifier) -> Unit = { width ->
            Column(
                width
                    .heightIn(min = 48.dp)
                    .onPointerEvent(PointerEventType.Press) {
                        activate()
                        search.requestFocus()
                    }.padding(vertical = 4.dp),
            ) {
                // This editor only attaches during BoxWithConstraints measurement.
                LaunchedEffect(autofocus) { if (autofocus) search.requestFocus() }
                BasicTextField(
                    state = draft,
                    inputTransformation = InputTransformation.maxLengthReject(256),
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .semantics { contentDescription = hint }
                            .focusRequester(search),
                    lineLimits = TextFieldLineLimits.SingleLine,
                    interactionSource = source,
                    textStyle = MaterialTheme.typography.body1.copy(color = foreground),
                    cursorBrush = SolidColor(if (editing) accent else Color.Transparent),
                    decorator = { input ->
                        Box(contentAlignment = Alignment.CenterStart) {
                            if (draft.text.isEmpty()) {
                                Crossfade(editing, animationSpec = tween(165)) { expanded ->
                                    Text(
                                        if (expanded) hint else Panel.Queue.title,
                                        style = if (expanded) MaterialTheme.typography.body2 else MaterialTheme.typography.h6,
                                        color = if (expanded) subtle else foreground,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                            input()
                        }
                    },
                )
                if (draft.text.isNotBlank()) {
                    Tip(desktopText("queue.filtered")) { Hint(summary, Modifier.semantics { stateDescription = desktopText("queue.filtered") }) }
                } else {
                    Hint(summary)
                }
            }
        }
        if (split) {
            Column {
                heading(Modifier.fillMaxWidth().padding(end = 12.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End), content = controls)
            }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                heading(Modifier.weight(1f))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), content = controls)
            }
        }
    }
}

@Composable
private fun QueueList(
    model: DesktopModel,
    state: PlaybackState,
    songs: List<Song>,
    matches: List<Int>?,
    list: LazyListState,
    inset: Dp,
) {
    val player = model.player
    val density = LocalDensity.current
    val rowHeight = with(density) { maxOf(60.dp, 44.sp.toDp() + 12.dp) }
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
    Box(Modifier.fillMaxSize().clipToBounds().then(target)) {
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(end = 8.dp),
            contentPadding = PaddingValues(top = inset),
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
                QueueRow(player, state, songs[index], index, enabled, item.height(rowHeight))
            }
        }
        VerticalScrollbar(rememberScrollbarAdapter(list), Modifier.align(Alignment.CenterEnd).padding(top = inset).fillMaxHeight())
        drag?.let { preview -> LiftedTrack(songs[preview.from], preview, Modifier.padding(top = inset).height(rowHeight)) }
    }
}

@OptIn(ExperimentalComposeUiApi::class, ExperimentalFoundationApi::class)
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
    val hovered by input.collectIsHoveredAsState()
    val focus = LocalFocusManager.current
    val more = desktopText("library.more")
    var menu by remember(state.queueRevision, state.currentIndex, index) { mutableStateOf(false) }
    var atPointer by remember { mutableStateOf(false) }

    fun open(pointer: Boolean) {
        atPointer = pointer
        menu = true
    }
    val surface =
        when {
            selected -> tile
            hovered || menu -> accent.copy(.04f)
            else -> Color.Transparent
        }
    val destination = state.playNextDestination(index)
    val next = destination != null && destination != index
    Row(
        modifier
            .fillMaxWidth()
            .clip(rowShape)
            .background(surface)
            .focusRing(input, rowShape),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        QueueGrip(index, selected, movable)
        Row(
            Modifier
                .weight(1f)
                .fillMaxHeight()
                .semantics {
                    this.selected = selected
                    if (!selected) {
                        customActions = queueActions(player, state, index, next, movable)
                    }
                }.onKeyEvent { movable && it.moveInQueue(player, state, index, focus) }
                .onPointerEvent(PointerEventType.Press, PointerEventPass.Initial) { event ->
                    if (!selected && event.buttons.isSecondaryPressed) {
                        event.changes.forEach { it.consume() }
                        open(true)
                    }
                }.combinedClickable(
                    interactionSource = input,
                    indication = LocalIndication.current,
                    onClickLabel = desktopText("queue.jump").format(index + 1),
                    onLongClickLabel = more.takeUnless { selected },
                    onLongClick = if (selected) null else ({ open(true) }),
                    onClick = { player.jumpAt(index, state.queueRevision) },
                ).pointerHoverIcon(PointerIcon.Hand),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(48.dp).clip(RoundedCornerShape(10.dp))) {
                Artwork(song, Modifier.fillMaxSize())
                if (selected) {
                    Icon(
                        Icons.Rounded.GraphicEq,
                        desktopText("queue.current"),
                        Modifier.fillMaxSize().background(Color.Black.copy(.52f)).padding(12.dp),
                        Color.White,
                    )
                }
            }
            Column(Modifier.weight(1f).padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    song.title,
                    style = MaterialTheme.typography.subtitle1,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(song.artist, style = MaterialTheme.typography.caption, color = subtle, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (!selected) {
            Box {
                Symbol(Icons.Rounded.MoreVert, more, selected = menu && !atPointer) { open(false) }
                val close = { menu = false }
                // An exiting popup must never retarget a new occurrence in the same list slot.
                key(state.queueRevision, state.currentIndex, index) {
                    ActionMenu(menu, close, atPointer) {
                        if (next) {
                            MenuAction(desktopText("queue.next"), Icons.AutoMirrored.Rounded.PlaylistPlay, close) {
                                player.edit(index, true, state)
                            }
                        }
                        MenuAction(desktopText("chat.remove"), Icons.Rounded.RemoveCircleOutline, close) {
                            player.edit(index, false, state)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun QueueGrip(
    index: Int,
    selected: Boolean,
    movable: Boolean,
) {
    val grip = if (movable) Modifier.pointerHoverIcon(movePointer) else Modifier
    Column(grip.width(handleWidth).fillMaxHeight(), Arrangement.Center, Alignment.CenterHorizontally) {
        Text((index + 1).toString(), color = if (selected) accent else subtle, fontSize = if (index >= 9999) 10.sp else 12.sp, maxLines = 1)
        if (movable) Icon(Icons.Rounded.DragHandle, desktopText("queue.drag"), Modifier.size(20.dp), subtle)
    }
}

private fun queueActions(
    player: DesktopPlayer,
    state: PlaybackState,
    index: Int,
    next: Boolean,
    movable: Boolean,
): List<CustomAccessibilityAction> =
    buildList {
        fun action(
            label: String,
            execute: () -> Unit,
        ) {
            add(
                CustomAccessibilityAction(desktopText(label)) {
                    execute()
                    true
                },
            )
        }
        if (next) action("queue.next") { player.edit(index, true, state) }
        if (movable && index > 0) action("buttons.up") { player.move(index, index - 1, state) }
        if (movable && index < state.queue.lastIndex) action("buttons.down") { player.move(index, index + 1, state) }
        action("chat.remove") { player.edit(index, false, state) }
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
    modifier: Modifier,
) {
    Row(
        modifier
            .offset { IntOffset(0, drag.top.roundToInt()) }
            .padding(end = 8.dp)
            .fillMaxWidth()
            .shadow(10.dp, rowShape)
            .clip(rowShape)
            .background(raisedPanel)
            .border(1.dp, accent.copy(.55f), rowShape)
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Rounded.DragHandle, null, Modifier.padding(end = 8.dp).size(18.dp), accent)
        Artwork(song, Modifier.size(48.dp))
        TrackTitle(song, Modifier.weight(1f).padding(horizontal = 8.dp))
        Label(desktopText("queue.to").format(drag.target + 1), color = accent, bold = true)
    }
}
