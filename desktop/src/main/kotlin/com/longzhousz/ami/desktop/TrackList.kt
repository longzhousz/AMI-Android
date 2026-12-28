package com.longzhousz.ami.desktop

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.automirrored.rounded.PlaylistPlay
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material.icons.rounded.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.longzhousz.ami.core.Song
import com.longzhousz.ami.core.durationLabel
import com.longzhousz.ami.core.queueTimeLabel
import com.longzhousz.ami.playback.PlaybackState

@Composable
private fun LocateTrack(
    model: DesktopModel,
    rows: List<Song>,
    list: LazyListState,
) {
    val locate = model.locateId?.takeIf { model.page == Page.Library }
    LaunchedEffect(rows.firstOrNull()?.id, locate, if (locate != null) rows.size else 0) {
        if (locate != null) {
            val index = model.data.positions[locate] ?: return@LaunchedEffect
            if (rows.size == model.data.songs.size && rows.getOrNull(index)?.id == locate) {
                // The leading actions occupy one list position before the songs.
                list.scrollToItem(index)
                model.located(locate)
            }
        }
    }
}

@Composable
internal fun TrackList(
    model: DesktopModel,
    songs: List<Song>,
    entry: ShelfItem? = null,
    cover: Modifier = Modifier,
    likes: Boolean = false,
    more: (() -> Unit)? = null,
    list: LazyListState = rememberLazyListState(),
    save: ((List<String>) -> Unit)? = null,
) {
    val rows = sortedTracks(songs, model.order)
    val current = model.active?.id
    val playing = controlState(model.player.state.collectAsState()).playing
    ObserveTop(list)
    LocateTrack(model, rows, list)
    val hero = likes && model.query.isBlank() && rows.isNotEmpty()
    val top = if (hero) 0.dp else LocalTopSpace.current
    val bottom = LocalBottomSpace.current
    var mixing by remember { mutableStateOf(false) }
    if (mixing) MixPicker(model, rows) { mixing = false }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide =
            maxWidth >= 760.dp *
                androidx.compose.ui.platform.LocalDensity.current.fontScale
                    .coerceAtLeast(1f) && !(entry != null && (model.page == Page.Albums || entry.cloud?.kind == "album"))
        val hasRoom = maxWidth >= 520.dp
        // Keep the list aligned to the header, but let its decorative first item span behind the rail.
        val wallWidth = if (hero) maxOf(maxWidth, LocalBrowserWidth.current) else maxWidth
        val inset = wallWidth - maxWidth
        val span = if (inset > 0.dp) Modifier.wrapContentWidth(Alignment.End, unbounded = true).width(wallWidth) else Modifier.fillMaxWidth()
        LazyColumn(
            span.fillMaxHeight(),
            state = list,
            contentPadding = PaddingValues(start = inset, top = top, bottom = bottom + 12.dp),
        ) {
            if (hero) item { FavoriteWall(songs, this@BoxWithConstraints.maxHeight, span, inset) }
            item {
                ListHeading(
                    model,
                    entry,
                    cover,
                    rows,
                    list,
                    mix = { mixing = true },
                    save = save?.let { create -> { create(rows.map { it.id }) } },
                )
            }
            if (rows.isEmpty()) {
                item {
                    Hint(desktopText(if (save == null) "library.noResults" else "library.emptyList"), Modifier.padding(24.dp))
                }
            }
            itemsIndexed(rows) { index, song ->
                TrackRow(
                    model,
                    song,
                    wide,
                    hasRoom,
                    song.id == current,
                    playing,
                    play = { model.player.play(rows, index) },
                    create = save?.let { create -> { create(listOf(song.id)) } },
                )
            }
            if (more != null) {
                item {
                    Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                        if (model.cloudBusy) {
                            CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                        } else {
                            Action(desktopText("library.loadMore"), Icons.Rounded.ExpandMore, onClick = more)
                        }
                    }
                }
            }
        }
        VerticalScrollbar(
            rememberScrollbarAdapter(list),
            Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(top = LocalTopSpace.current, bottom = 12.dp),
        )
    }
}

@Composable
private fun ListHeading(
    model: DesktopModel,
    entry: ShelfItem?,
    cover: Modifier,
    tracks: List<Song>,
    list: LazyListState,
    mix: () -> Unit,
    save: (() -> Unit)?,
) {
    val total = remember(tracks) { queueTimeLabel(tracks.sumOf { it.duration }) }
    val partial = model.page.cloud && model.cloudPage?.more == true
    val summary = if (partial) desktopText("library.loaded").format(tracks.size) else desktopText("library.stats").format(tracks.size, total)
    Column(Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, bottom = 8.dp)) {
        if (entry != null) {
            Row(
                Modifier.fillMaxWidth().padding(bottom = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(24.dp),
            ) {
                ShelfCover(entry, Modifier.size(176.dp).then(cover))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    ExpandableTitle(entry.title)
                    if (entry.subtitle.isNotBlank() && entry.subtitle != desktopText("library.count").format(tracks.size)) {
                        Text(entry.subtitle, color = subtle, style = MaterialTheme.typography.body1)
                    }
                    Hint(summary)
                }
                if (model.page == Page.Lists) {
                    Symbol(Icons.Rounded.DeleteOutline, desktopText("library.removeList")) { model.deleteList(entry.id) }
                }
            }
        }
        if (tracks.isEmpty()) return@Column
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Action(desktopText(if (partial) "library.playLoaded" else "nav.playAll"), Icons.Rounded.PlayArrow) { model.player.play(tracks) }
            if (entry == null) Hint(summary, Modifier.weight(1f).padding(start = 8.dp)) else Spacer(Modifier.weight(1f))
            if (save != null) {
                OrderMenu(model, list)
                MoreMenu(floating = false) { close ->
                    MenuAction(desktopText("nav.time"), Icons.Rounded.Schedule, close, mix)
                    MenuAction(desktopText("nav.saveList"), Icons.AutoMirrored.Rounded.PlaylistAdd, close, save)
                }
            }
        }
    }
}

@Composable
internal fun ExpandableTitle(
    title: String,
    modifier: Modifier = Modifier,
) {
    var full by remember(title) { mutableStateOf(false) }
    var overflow by remember(title) { mutableStateOf(false) }
    val expand =
        if (full || overflow) {
            Modifier.pointerHoverIcon(PointerIcon.Hand).clickable(onClickLabel = desktopText(if (full) "nav.collapse" else "nav.expand")) { full = !full }
        } else {
            Modifier
        }
    Text(
        title,
        modifier.animateContentSize().then(expand),
        style = MaterialTheme.typography.h5,
        maxLines = if (full) Int.MAX_VALUE else 2,
        overflow = TextOverflow.Ellipsis,
        onTextLayout = { overflow = it.hasVisualOverflow },
    )
}

@Composable
private fun OrderMenu(
    model: DesktopModel,
    list: LazyListState,
) {
    val current = model.order
    val icon =
        when (current?.descending) {
            true -> Icons.Rounded.ArrowDownward
            false -> Icons.Rounded.ArrowUpward
            null -> Icons.AutoMirrored.Rounded.Sort
        }
    MoreMenu(false, icon, desktopText("nav.sort")) { close ->
        TrackField.entries.forEach { field ->
            val next = current.cycle(field) ?: TrackOrder(field)
            val name = desktopText(field.label)
            val descending = next.descending
            val label = desktopText(if (descending) "table.down" else "table.up").format(name)
            val direction = if (descending) Icons.Rounded.ArrowDownward else Icons.Rounded.ArrowUpward
            MenuAction(label, direction, close) {
                model.sortTracks(next)
                list.requestScrollToItem(0)
            }
        }
        if (current != null) {
            MenuAction(desktopText("nav.resetOrder"), Icons.Rounded.RestartAlt, close) {
                model.sortTracks(null)
                list.requestScrollToItem(0)
            }
        }
    }
}

@OptIn(ExperimentalComposeUiApi::class, ExperimentalFoundationApi::class)
@Composable
private fun TrackRow(
    model: DesktopModel,
    song: Song,
    wide: Boolean,
    hasRoom: Boolean,
    selected: Boolean,
    playing: Boolean,
    play: () -> Unit,
    create: (() -> Unit)?,
) {
    val source = remember { MutableInteractionSource() }
    val hover by source.collectIsHoveredAsState()
    val shape = RoundedCornerShape(14.dp)
    var target by remember(song) { mutableStateOf<PlaybackState?>(null) }
    var atPointer by remember { mutableStateOf(false) }

    fun open(pointer: Boolean) {
        atPointer = pointer
        target = model.player.state.value
    }
    val bg =
        when {
            selected -> tile
            hover -> accent.copy(.04f)
            else -> Color.Transparent
        }
    Row(
        Modifier
            .padding(horizontal = 12.dp)
            .fillMaxWidth()
            .clip(shape)
            .background(bg)
            .focusRing(source, shape)
            .semantics { this.selected = selected }
            .onPointerEvent(PointerEventType.Press, PointerEventPass.Initial) { event ->
                if (event.buttons.isSecondaryPressed) {
                    event.changes.forEach { it.consume() }
                    open(true)
                }
            }.combinedClickable(
                interactionSource = source,
                indication = LocalIndication.current,
                onLongClickLabel = desktopText("library.more"),
                onLongClick = { open(true) },
                onClick = play,
            ).pointerHoverIcon(PointerIcon.Hand)
            .padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TrackArt(song, selected, hover, playing) { if (selected) model.player.toggle() else play() }
        Column(Modifier.weight(1f).padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(song.title, style = MaterialTheme.typography.subtitle1, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(song.artist, color = subtle, style = MaterialTheme.typography.caption, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (wide) Label(song.album, Modifier.weight(.72f).padding(end = 16.dp), subtle)
        Label(durationLabel(song.duration), Modifier.padding(horizontal = 12.dp), subtle)
        if (hasRoom) Heart(model, song)
        Box {
            if (create != null || !hasRoom) Symbol(Icons.Rounded.MoreVert, desktopText("library.more"), selected = target != null && !atPointer) { open(false) }
            val snapshot = target
            if (snapshot != null) TrackMenu(model, song, snapshot, create, atPointer) { target = null }
        }
    }
}

@Composable
private fun TrackArt(
    song: Song,
    selected: Boolean,
    hover: Boolean,
    playing: Boolean,
    click: () -> Unit,
) {
    Box(Modifier.size(48.dp).clip(RoundedCornerShape(10.dp))) {
        Artwork(song, Modifier.fillMaxSize())
        if (selected || hover) {
            val pause = selected && playing
            Icon(
                if (!hover) {
                    Icons.Rounded.GraphicEq
                } else if (pause) {
                    Icons.Rounded.Pause
                } else {
                    Icons.Rounded.PlayArrow
                },
                desktopText(if (pause) "player.pause" else "player.play"),
                Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(.52f))
                    .clickable(onClick = click)
                    .padding(12.dp),
                Color.White,
            )
        }
    }
}

@Composable
internal fun Heart(
    model: DesktopModel,
    song: Song,
) {
    val liked = model.liked(song)
    Symbol(
        if (liked) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
        desktopText(if (liked) "library.unfav" else "library.fav"),
    ) { model.favorite(song, !liked) }
}

@Composable
private fun TrackMenu(
    model: DesktopModel,
    song: Song,
    snapshot: PlaybackState,
    create: (() -> Unit)?,
    atPointer: Boolean,
    close: () -> Unit,
) {
    val liked = model.liked(song)
    ActionMenu(true, close, atPointer) {
        MenuAction(desktopText(if (liked) "library.unfav" else "library.fav"), if (liked) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder, close) {
            model.favorite(song, !liked)
        }
        if (create != null) {
            MenuAction(desktopText("queue.next"), Icons.AutoMirrored.Rounded.PlaylistPlay, close) { model.addFromMenu(song, true, snapshot) }
            MenuAction(desktopText("queue.add"), Icons.AutoMirrored.Rounded.PlaylistAdd, close) { model.addFromMenu(song, false, snapshot) }
            Divider(color = edge)
            MenuAction(desktopText("library.newAndAdd"), Icons.Rounded.Add, close, create)
            model.data.playlists.forEach { (name, ids) ->
                val exists = song.id in ids
                val label = desktopText(if (exists) "library.removeFrom" else "library.addTo").format(name)
                MenuAction(label, if (exists) Icons.Rounded.Remove else Icons.Rounded.Add, close) {
                    if (exists) {
                        model.dialog =
                            Confirmation(desktopText("library.removeTrack"), desktopText("library.confirmRemoval").format(song.title, name)) {
                                model.saveList(name, ids - song.id)
                            }
                    } else {
                        model.saveList(name, ids + song.id)
                    }
                }
            }
        }
    }
}
