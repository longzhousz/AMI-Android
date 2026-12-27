package com.longzhousz.ami.desktop

import androidx.compose.animation.*
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.automirrored.rounded.PlaylistPlay
import androidx.compose.material.icons.rounded.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.longzhousz.ami.artwork.AlbumSleeve
import com.longzhousz.ami.core.*
import com.longzhousz.ami.playback.PlayMode
import com.longzhousz.ami.playback.PlaybackState
import kotlinx.coroutines.*

private fun groupTitle(
    page: Page,
    songs: List<Song>,
    group: String,
) = if (page == Page.Albums) songs.firstOrNull()?.album ?: group else group

private fun groupTracks(
    page: Page,
    library: LibrarySnapshot,
    all: List<Song>,
): Map<String, List<Song>> =
    when (page) {
        Page.Albums -> {
            albumsOf(all).associate { it.key to it.songs }
        }

        Page.Artists -> {
            all.groupBy { it.artist }
        }

        Page.Lists -> {
            val index = all.associateBy { it.id }
            library.playlists.mapValues { (_, ids) -> ids.mapNotNull(index::get) }
        }

        else -> {
            emptyMap()
        }
    }

@Composable
internal fun Collection(
    model: DesktopModel,
    page: Page,
) {
    val library = model.data
    var selected by remember(page, model.query) { mutableStateOf<String?>(null) }
    var naming by remember { mutableStateOf<List<String>?>(null) }
    val all by produceState(emptyList<Song>(), library.songs, model.query) {
        val query = model.query
        value = withContext(Dispatchers.Default) { selectTracks(library.songs, query) }
    }
    val groups by produceState(emptyMap<String, List<Song>>(), page, library, all) {
        if (page != Page.Library && page != Page.Likes) {
            value = withContext(Dispatchers.Default) { groupTracks(page, library, all) }
        }
    }
    val group = if (page == Page.Lists) model.playlist else selected
    val songs =
        when (page) {
            Page.Likes -> remember(all, library.favorites) { all.filter { it.id in library.favorites } }
            Page.Library -> all
            else -> groups[group]
        }
    if (naming != null) NameList(model, naming.orEmpty()) { naming = null }
    Column(Modifier.fillMaxSize()) {
        if (page == Page.Lists && group == null) {
            Action("新建歌单", Icons.Rounded.Add, true) { naming = emptyList() }
            Spacer(Modifier.height(14.dp))
        }
        when {
            library.songs.isEmpty() && page != Page.Lists -> {
                EmptyLibrary(model)
            }

            songs == null -> {
                GroupGrid(page, groups, Modifier.weight(1f)) {
                    if (page == Page.Lists) model.playlist = it else selected = it
                }
            }

            else -> {
                if (group != null) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Symbol(Icons.Rounded.ArrowBack, "返回") {
                            selected = null
                            model.playlist = null
                        }
                        Label(groupTitle(page, songs, group), Modifier.weight(1f), bold = true)
                        if (page == Page.Lists) Symbol(Icons.Rounded.DeleteOutline, "删除歌单") { model.deleteList(group) }
                    }
                    Spacer(Modifier.height(12.dp))
                }
                if (songs.isEmpty()) {
                    val text =
                        when {
                            model.query.isNotEmpty() -> "没有匹配结果，试试其他关键词。"
                            page == Page.Likes -> "点击歌曲旁的爱心，把喜欢的音乐留在这里。"
                            else -> "歌单中还没有可播放的歌曲。用歌曲右侧的更多菜单添加。"
                        }
                    Hint(text, Modifier.padding(16.dp))
                } else {
                    val rows = sortedTracks(songs, model.order)
                    CollectionTools(model, rows) { naming = rows.map { it.id } }
                    Spacer(Modifier.height(7.dp))
                    SongList(model, rows, Modifier.weight(1f), libraryPage = page)
                }
            }
        }
    }
}

@Composable
private fun GroupGrid(
    page: Page,
    groups: Map<String, List<Song>>,
    modifier: Modifier,
    open: (String) -> Unit,
) {
    if (groups.isEmpty()) {
        Hint(if (page == Page.Lists) "尚未创建歌单" else "没有匹配的音乐")
        return
    }
    LazyVerticalGrid(GridCells.Adaptive(150.dp), modifier, verticalArrangement = Arrangement.spacedBy(18.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        items(groups.keys.toList(), key = { it }) { key ->
            val songs = groups.getValue(key)
            val first = songs.firstOrNull()
            Column(Modifier.clip(RoundedCornerShape(16.dp)).clickable { open(key) }) {
                Artwork(first, Modifier.fillMaxWidth().aspectRatio(1f), 14.dp)
                Spacer(Modifier.height(8.dp))
                Label(if (page == Page.Albums) first?.album.orEmpty() else key, bold = true)
                Label(if (page == Page.Albums) first?.artist.orEmpty() else "${songs.size} 首", color = subtle)
            }
        }
    }
}

@Composable
private fun EmptyLibrary(model: DesktopModel) {
    val frame = LocalFrame.current
    BoxWithConstraints(Modifier.fillMaxSize().glass(RoundedCornerShape(28.dp))) {
        val width = maxWidth
        Box(Modifier.fillMaxSize().background(Brush.linearGradient(listOf(raisedPanel, ink, gray(77))))) {
            Canvas(Modifier.fillMaxSize()) {
                drawRect(
                    Brush.radialGradient(
                        listOf(accent.copy(.32f), Color.Transparent),
                        Offset(size.width * .85f, size.height * .4f),
                        size.width * .55f,
                    ),
                )
            }
            Box(Modifier.align(Alignment.CenterEnd).offset(x = width * .13f).size(width * .62f)) {
                Record(Modifier.fillMaxSize())
            }
        }
        Column(
            Modifier
                .align(Alignment.CenterStart)
                .padding(start = if (width > 760.dp) 52.dp else 28.dp)
                .fillMaxWidth(.53f)
                .verticalScroll(rememberScrollState()),
        ) {
            Text("AMI   /   MUSIC", color = accent, letterSpacing = 3.sp, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(20.dp))
            Text("从喜欢的\n音乐开始", fontSize = if (width > 780.dp) 48.sp else 36.sp, fontWeight = FontWeight.Bold, lineHeight = 57.sp)
            Spacer(Modifier.height(14.dp))
            Text("选择一个音乐目录，或把文件夹拖到窗口里。", color = subtle, fontSize = 15.sp, lineHeight = 24.sp)
            Spacer(Modifier.height(28.dp))
            Action("添加音乐目录", Icons.Rounded.FolderOpen, true) { chooseFolder(frame, model) }
            TextButton(onClick = { model.navigate(Page.Online) }) { Text("从网易云音乐收听  →", color = Color.White) }
        }
    }
}

@Composable
private fun Record(modifier: Modifier) {
    Canvas(modifier) {
        val r = size.minDimension / 2
        drawCircle(Color.Black.copy(.27f), r, center + Offset(0f, 20.dp.toPx()))
        val colors = listOf(ink, panel, gray(76), gray(27), ink)
        drawCircle(Brush.sweepGradient(colors + colors.drop(1), center), r)
        repeat(74) { i ->
            drawCircle(Color.White.copy(if (i % 11 == 0) .14f else .058f), r * (.34f + i * .0086f), style = Stroke(r * .003f))
        }
        drawCircle(Brush.linearGradient(listOf(accent, gray(133))), r * .32f)
        drawCircle(Color.White.copy(.65f), r * .287f, style = Stroke(r * .003f))
        drawCircle(panel, r * .035f)
    }
}

@Composable
internal fun Artwork(
    song: Song?,
    modifier: Modifier,
    radius: Dp = 10.dp,
) {
    val bitmap = coverFor(song, thumbnail = radius < 12.dp)?.image
    val shape = RoundedCornerShape(radius)
    Box(modifier.clip(shape).border(1.dp, edge, shape)) {
        if (bitmap == null) {
            AlbumSleeve(remember(song) { song?.sleeveKey()?.hashCode() ?: 0 }, Modifier.fillMaxSize())
        } else {
            Image(bitmap, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        }
    }
}

@Composable
private fun CollectionTools(
    model: DesktopModel,
    songs: List<Song>,
    save: () -> Unit,
) {
    var scene by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        Action("播放全部", Icons.Rounded.PlayArrow, true) { model.player.play(songs) }
        Action("按时长排歌", Icons.Rounded.Schedule) { scene = true }
        Symbol(Icons.AutoMirrored.Rounded.PlaylistAdd, "保存为歌单", action = save)
        if (model.active != null) Symbol(Icons.Rounded.MyLocation, desktopText("table.locate"), action = model::locateSong)
        Spacer(Modifier.weight(1f))
        Hint("${songs.size} 首  ·  " + durationLabel(remember(songs) { songs.sumOf { it.duration } }))
    }
    if (scene) MixPicker(model, songs) { scene = false }
}

@Composable
private fun MixPicker(
    model: DesktopModel,
    songs: List<Song>,
    close: () -> Unit,
) {
    var minutes by remember { mutableStateOf("30") }
    val pinned = remember { mutableStateMapOf<String, Boolean>() }
    AlertDialog(onDismissRequest = close, title = { Text("按时长排歌") }, text = {
        Column(Modifier.width(440.dp)) {
            OutlinedTextField(minutes, { minutes = it.filter(Char::isDigit).take(3) }, label = { Text("目标时长（1–240 分钟）") }, singleLine = true)
            Hint("点按歌曲可在必选、排除和自动选择之间切换。必选曲会完整保留。", Modifier.padding(vertical = 14.dp))
            LazyColumn(Modifier.heightIn(max = 260.dp)) {
                items(songs) { song ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable {
                                when (pinned[song.id]) {
                                    null -> pinned[song.id] = true
                                    true -> pinned[song.id] = false
                                    else -> pinned.remove(song.id)
                                }
                            }.padding(vertical = 8.dp),
                    ) {
                        Label(song.title + " · " + song.artist, Modifier.weight(1f))
                        Label(
                            when (pinned[song.id]) {
                                true -> "必选"
                                false -> "排除"
                                else -> "自动"
                            },
                            color = if (song.id in pinned) accent else subtle,
                        )
                    }
                }
            }
        }
    }, confirmButton = {
        TextButton(enabled = (minutes.toIntOrNull() ?: 0) in 1..240, onClick = {
            model.scene(songs, minutes.toInt(), pinned.filterValues { it }.keys, pinned.filterValues { !it }.keys)
            close()
        }) { Text("排歌并播放") }
    }, dismissButton = { TextButton(onClick = close) { Text("取消") } })
}

@Composable
internal fun SongList(
    model: DesktopModel,
    songs: List<Song>,
    modifier: Modifier = Modifier,
    libraryPage: Page? = null,
) {
    val current = model.active?.id
    val playing = controlState(model.player.state.collectAsState()).playing
    var naming by remember { mutableStateOf<String?>(null) }
    val list = rememberLazyListState()
    val locate = model.locateId?.takeIf { libraryPage == Page.Library }
    val order = model.order
    LaunchedEffect(songs.firstOrNull()?.id, order, locate, if (locate != null) songs.size else 0) {
        if (locate != null) {
            val index = model.data.positions[locate] ?: return@LaunchedEffect
            if (songs.size == model.data.songs.size && songs.getOrNull(index)?.id == locate) {
                list.scrollToItem((index - 1).coerceAtLeast(0))
                model.located(locate)
            }
        }
    }
    LaunchedEffect(order, model.query) {
        if (locate == null) list.scrollToItem(0)
    }
    if (naming != null) NameList(model, listOfNotNull(naming)) { naming = null }
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val wide = maxWidth >= 572.dp
        Column {
            if (libraryPage != null) TableHead(model, wide)
            Box(Modifier.weight(1f).fillMaxWidth()) {
                LazyColumn(Modifier.fillMaxSize().padding(end = 10.dp), state = list, verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    itemsIndexed(songs) { index, song ->
                        val selected = current == song.id
                        val source = remember { MutableInteractionSource() }
                        val hover by source.collectIsHoveredAsState()
                        val shape = RoundedCornerShape(12.dp)
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(shape)
                                .background(if (selected) tile else Color.Transparent)
                                .focusRing(source, shape)
                                .semantics { this.selected = selected }
                                .clickable(interactionSource = source, indication = LocalIndication.current) { model.player.play(songs, index) }
                                .padding(10.dp, 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            TrackNumber(index, hover, selected, playing) {
                                if (selected) model.player.toggle() else model.player.play(songs, index)
                            }
                            Artwork(song, Modifier.size(44.dp), 8.dp)
                            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                                Label(song.title, bold = true)
                                Label(song.artist, color = subtle)
                            }
                            if (wide) Label(song.album, Modifier.weight(.68f).padding(horizontal = 7.dp), subtle)
                            Label(durationLabel(song.duration), Modifier.width(70.dp).padding(start = 7.dp), subtle)
                            Heart(model, song)
                            if (song.neteaseId == null) SongMenu(model, song) { naming = song.id }
                        }
                    }
                }
                VerticalScrollbar(rememberScrollbarAdapter(list), Modifier.align(Alignment.CenterEnd).fillMaxHeight())
            }
        }
    }
}

@Composable
private fun TrackNumber(
    index: Int,
    hover: Boolean,
    selected: Boolean,
    playing: Boolean,
    action: () -> Unit,
) {
    Box(Modifier.width(42.dp)) {
        if (hover || selected) {
            val pause = selected && playing
            Icon(
                when {
                    !hover -> Icons.Rounded.GraphicEq
                    pause -> Icons.Rounded.Pause
                    else -> Icons.Rounded.PlayArrow
                },
                desktopText(if (pause) "player.pause" else "player.play"),
                Modifier
                    .size(26.dp)
                    .clip(CircleShape)
                    .clickable(onClick = action)
                    .pointerHoverIcon(PointerIcon.Hand)
                    .padding(2.dp),
                Color.White,
            )
        } else {
            Label((index + 1).toString(), Modifier.padding(start = 5.dp), color = subtle)
        }
    }
}

@Composable
internal fun Heart(
    model: DesktopModel,
    song: Song,
) {
    val liked = model.liked(song)
    Symbol(if (liked) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder, if (liked) "取消喜欢" else "喜欢", liked) { model.favorite(song, !liked) }
}

@Composable
private fun SongMenu(
    model: DesktopModel,
    song: Song,
    create: () -> Unit,
) {
    var target by remember(song) { mutableStateOf<PlaybackState?>(null) }

    fun queue(next: Boolean) {
        target?.let { model.addFromMenu(song, next, it) }
        target = null
    }
    Box {
        Symbol(Icons.Rounded.MoreHoriz, "更多") { target = model.player.state.value }
        DropdownMenu(target != null, { target = null }) {
            DropdownMenuItem(onClick = { queue(true) }) {
                Icon(Icons.AutoMirrored.Rounded.PlaylistPlay, null, tint = accent)
                Text(desktopText("queue.next"), Modifier.padding(start = 8.dp))
            }
            DropdownMenuItem(onClick = { queue(false) }) {
                Icon(Icons.AutoMirrored.Rounded.PlaylistAdd, null, tint = accent)
                Text(desktopText("queue.add"), Modifier.padding(start = 8.dp))
            }
            Divider(color = edge)
            DropdownMenuItem(onClick = {
                target = null
                create()
            }) { Text("新建歌单并添加") }
            model.data.playlists.forEach { (name, ids) ->
                val exists = song.id in ids
                DropdownMenuItem(onClick = {
                    target = null
                    val update = if (exists) ids - song.id else ids + song.id
                    if (exists) {
                        model.dialog = Confirmation("移出歌单", "将「${song.title}」从「$name」移除？") { model.saveList(name, update) }
                    } else {
                        model.saveList(name, update)
                    }
                }) { Label(if (exists) "从「$name」移除" else "添加到「$name」") }
            }
        }
    }
}

@Composable
private fun NameList(
    model: DesktopModel,
    ids: List<String>,
    close: () -> Unit,
) {
    var name by remember { mutableStateOf("") }
    val duplicate = name.trim() in model.data.playlists
    AlertDialog(onDismissRequest = close, title = { Text("新建歌单") }, text = {
        OutlinedTextField(name, { name = it.take(80) }, isError = duplicate, singleLine = true, label = { Text(if (duplicate) "歌单名称已存在" else "歌单名称") })
    }, confirmButton = {
        TextButton(enabled = name.isNotBlank() && !duplicate, onClick = {
            model.saveList(name, ids)
            close()
        }) { Text("保存") }
    }, dismissButton = { TextButton(onClick = close) { Text("取消") } })
}
