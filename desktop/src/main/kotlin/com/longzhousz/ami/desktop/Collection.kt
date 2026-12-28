package com.longzhousz.ami.desktop

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.longzhousz.ami.core.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private class LocalView(
    val query: String,
    val tracks: List<Song>,
    val groups: Map<String, List<Song>>,
    val items: List<ShelfItem>,
)

@Composable
private fun LocalView.selected(id: String?): ShelfItem? = remember(items, id) { if (id == null) null else items.find { it.id == id } }

private fun buildView(
    library: LibrarySnapshot,
    page: Page,
    query: String,
): LocalView {
    val matches = selectTracks(library.songs, query)
    val songs = if (page == Page.Likes) matches.filter { it.id in library.favorites } else matches
    val groups = groupTracks(page, library, songs)
    val entries =
        groups.mapNotNull { (name, tracks) ->
            val first = tracks.firstOrNull()
            if (first == null && query.isNotBlank()) return@mapNotNull null
            val album = page == Page.Albums
            val title = if (album) first?.album.orEmpty().ifBlank { desktopText("library.albumUnknown") } else name.ifBlank { desktopText("library.artistUnknown") }
            val artist = first?.albumArtist.orEmpty().ifBlank { first?.artist.orEmpty() }
            val caption = if (album && artist.isNotBlank()) artist else desktopText("library.count").format(tracks.size)
            ShelfItem(name, title, caption, first)
        }
    return LocalView(query, songs, groups, entries)
}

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
    val query = model.query
    val grid = rememberLazyGridState()
    val filtered = rememberLazyGridState()
    val tracks = rememberLazyListState()
    val results = rememberLazyListState()
    val view by produceState<LocalView?>(null, library.songs, library.playlists, query, page) {
        value = withContext(Dispatchers.Default) { buildView(library, page, query) }
    }
    var naming by remember { mutableStateOf<List<String>?>(null) }
    if (naming != null) NameList(model, naming.orEmpty()) { naming = null }
    val data = view ?: return
    // Keep the scroll anchor with the rows it measured. Never bind a short search result
    // to the full library's grid/list while a background filter is being replaced.
    val browsing = data.query.isBlank()
    LaunchedEffect(data.query) {
        if (!browsing) {
            filtered.requestScrollToItem(0)
            results.requestScrollToItem(0)
        }
    }
    val lists = page == Page.Lists
    when {
        library.songs.isEmpty() && !lists && page != Page.Likes -> {
            val frame = LocalFrame.current
            EmptyPage(Icons.Rounded.LibraryMusic, "library.start", "library.drop") {
                Action(desktopText("nav.folder"), Icons.Rounded.FolderOpen, true) { chooseFolder(frame, model) }
            }
        }

        page == Page.Library || page == Page.Likes -> {
            LibraryRows(model, data.tracks, if (browsing) tracks else results) { naming = it }
        }

        data.items.isEmpty() && lists && browsing -> {
            EmptyPage(Icons.Rounded.LibraryMusic, "library.noLists", "library.listHint") {
                Action(desktopText("nav.newList"), Icons.Rounded.Add, true) { naming = emptyList() }
            }
        }

        data.items.isEmpty() -> {
            EmptyPage(Icons.Rounded.Search, "library.noResults", "library.retry")
        }

        else -> {
            val create: (@Composable () -> Unit)? =
                if (lists) {
                    { Action(desktopText("nav.newList"), Icons.Rounded.Add) { naming = emptyList() } }
                } else {
                    null
                }
            Shelf(
                data.items,
                data.selected(model.selection),
                open = { model.openGroup(it.id) },
                grid = if (browsing) grid else filtered,
                leading = create,
            ) { entry, cover ->
                TrackList(model, data.groups[entry.id].orEmpty(), entry, cover) { naming = it }
            }
        }
    }
}

@Composable
private fun LibraryRows(
    model: DesktopModel,
    songs: List<Song>,
    list: LazyListState,
    save: (List<String>) -> Unit,
) {
    if (songs.isNotEmpty()) {
        TrackList(model, songs, likes = model.page == Page.Likes, list = list, save = save)
    } else if (model.query.isNotBlank()) {
        EmptyPage(Icons.Rounded.Search, "library.noResults", "library.retry")
    } else {
        EmptyPage(Icons.Rounded.FavoriteBorder, "library.noLikes", "library.likeHint") {
            Action(desktopText("library.back"), Icons.Rounded.LibraryMusic) { model.tab(Destination.Library) }
        }
    }
}

@Composable
internal fun EmptyPage(
    icon: ImageVector,
    title: String,
    hint: String? = null,
    actions: (@Composable ColumnScope.() -> Unit)? = null,
) {
    Column(
        Modifier
            .fillMaxSize()
            .padding(top = LocalTopSpace.current, bottom = LocalBottomSpace.current)
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(icon, null, Modifier.size(72.dp).background(tile, RoundedCornerShape(24.dp)).padding(16.dp), tint = foreground)
        Spacer(Modifier.height(16.dp))
        Text(desktopText(title), style = MaterialTheme.typography.h6)
        if (hint != null) {
            Spacer(Modifier.height(8.dp))
            Hint(desktopText(hint))
        }
        if (actions != null) {
            Spacer(Modifier.height(24.dp))
            actions()
        }
    }
}
