package com.longzhousz.ami.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.core.Transition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.updateTransition
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshState
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.longzhousz.ami.R
import com.longzhousz.ami.core.Album
import com.longzhousz.ami.core.LibrarySearchResult
import com.longzhousz.ami.core.LibrarySnapshot
import com.longzhousz.ami.core.Song
import com.longzhousz.ami.core.experience.ExperienceComponent
import com.longzhousz.ami.core.experience.ExperienceLayout
import com.longzhousz.ami.core.experience.ExperiencePage
import com.longzhousz.ami.core.experience.libraryViewBeforeSources
import com.longzhousz.ami.core.experience.searchSlots
import com.longzhousz.ami.core.experience.showsSlot
import com.longzhousz.ami.core.experience.surfaceSlots
import com.longzhousz.ami.data.LocalPlaylistStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
internal fun LocalLibraryScreen(
    library: LibrarySnapshot,
    loading: Boolean,
    refreshing: Boolean,
    currentId: String?,
    bottomInset: Dp,
    selectedAlbum: Album?,
    onCloud: () -> Unit,
    onRefresh: () -> Unit,
    refreshRequest: Int = 0,
    onAlbum: (Album) -> Unit,
    onBack: () -> Unit,
    onPlay: (List<Song>, Int) -> Unit,
    onFavorite: (Song) -> Unit,
    onRemove: (Song) -> Unit,
    onReorder: (List<String>) -> Unit,
    favorites: Boolean = false,
    showSourceSwitch: Boolean = true,
    active: Boolean = true,
    onPresentation: (Boolean) -> Unit = {},
    sourceSelector: (@Composable () -> Unit)? = null,
    layout: ExperienceLayout = ExperienceLayout(),
    playlists: LocalPlaylistStore? = null,
    albumList: LazyListState? = null,
    onNetworkSearch: ((String, Boolean) -> Unit)? = null,
) {
    var visit by rememberSaveable { mutableIntStateOf(0) }
    val localVisible = layout.showsSource("local")
    val searchAvailable = layout.showsLocalControl(librarySearchControl(favorites))
    var query by rememberSaveable(searchAvailable) { mutableStateOf("") }
    var searchExpanded by rememberSaveable(searchAvailable) { mutableStateOf(false) }
    val showContent = layout.showsLocalControl(if (favorites) "favorites_content" else "library_content")
    val shareCover = layout.showsSlot(ExperiencePage.ALBUM, "collection_artwork")
    val showAlbum = selectedAlbum.takeIf { localVisible }
    val selector = localLibrarySourceSelector(showSourceSwitch, layout, sourceSelector, onCloud)
    val albumGrid = rememberLazyGridState()
    val visibleAlbums by remember {
        derivedStateOf {
            albumGrid.layoutInfo.visibleItemsInfo
                .map { it.key }
                .toSet()
        }
    }
    // Keep the shelf's measured grid and search results available for the cover's return.
    val effectiveQuery = query.takeIf { searchAvailable }.orEmpty()
    VisibleLocalSearchResults(active, showAlbum, effectiveQuery, favorites)
    val results = rememberLocalSearchResults(library, effectiveQuery, favorites)
    val pages = rememberSaveableStateHolder()
    GlassBackdropHost(Modifier.fillMaxSize(), background = {
        if (showAlbum != null && shareCover) PlayerBackdrop(showAlbum.cover) else GlassCanvas()
    }) {
        LibraryCollectionTransition(showAlbum, showAlbum?.key, visit) { album, _, currentScene, visibility ->
            val sceneActive = active && currentScene
            val sceneModifier = if (sceneActive) Modifier else Modifier.clearAndSetSemantics {}
            if (album == null) {
                pages.SaveableStateProvider("shelf") {
                    LocalLibraryHome(
                        results,
                        effectiveQuery,
                        onQuery = { query = it },
                        searchExpanded = searchExpanded && searchAvailable,
                        onSearchExpanded = { searchExpanded = it },
                        albumGrid,
                        loading,
                        refreshing,
                        currentId,
                        bottomInset,
                        onRefresh = { if (sceneActive) onRefresh() },
                        refreshRequest = refreshRequest,
                        onAlbum = {
                            if (sceneActive) {
                                visit++
                                onAlbum(it)
                            }
                        },
                        onPlay = { songs, index -> if (sceneActive) onPlay(songs, index) },
                        onFavorite = { if (sceneActive) onFavorite(it) },
                        onRemove = { if (sceneActive) onRemove(it) },
                        coverModifier = { if (shareCover && it.key in visibleAlbums) libraryCoverTransition(it.key, visibility) else Modifier },
                        modifier = sceneModifier,
                        active = sceneActive,
                        favorites = favorites,
                        sourceSelector = selector.takeIf { sceneActive },
                        showContent = showContent,
                        searchAvailable = searchAvailable,
                        onPresentation = onPresentation,
                        onNetworkSearch = onNetworkSearch,
                        layout = layout,
                        onPlaylists = rememberLocalPlaylistAction(playlists, library, layout, sceneActive, favorites, onPlay),
                    )
                }
            } else {
                LocalAlbumDetail(
                    album,
                    currentId,
                    onBack,
                    onPlay,
                    onFavorite,
                    onRemove,
                    onReorder,
                    bottomInset,
                    modifier = sceneModifier,
                    coverModifier = if (shareCover) libraryCoverTransition(album.key, visibility) else Modifier,
                    active = sceneActive,
                    layout = layout,
                    albumList = albumList,
                )
            }
        }
    }
}

@Composable
private fun VisibleLocalSearchResults(
    active: Boolean,
    album: Album?,
    query: String,
    favorites: Boolean,
) {
    VisibleSearchResults(active && album == null && query.isNotBlank(), if (favorites) "local_favorites" else "local_library")
}

@Composable
private fun rememberLocalPlaylistAction(
    store: LocalPlaylistStore?,
    library: LibrarySnapshot,
    layout: ExperienceLayout,
    active: Boolean,
    favorites: Boolean,
    onPlay: (List<Song>, Int) -> Unit,
): (() -> Unit)? {
    if (store == null || !active || favorites || !layout.hasControl("library_playlists") || !layout.showsLocalControl("library_content")) return null
    var open by remember { mutableStateOf(false) }
    if (open) LocalPlaylistDialog(store, library, onPlay, layout) { open = false }
    return { open = true }
}

private fun localLibrarySourceSelector(
    showSourceSwitch: Boolean,
    layout: ExperienceLayout,
    sourceSelector: (@Composable () -> Unit)?,
    onCloud: () -> Unit,
): (@Composable () -> Unit)? {
    if (!showSourceSwitch || !layout.hasControl("source_switch") || !layout.showsSource("local") || !layout.showsSource("netease")) return null
    return sourceSelector ?: { LibrarySourceSwitch(true, {}, onCloud) }
}

private fun ExperienceLayout.showsLocalControl(control: String): Boolean = showsSource("local") && hasControl(control)

@Composable
private fun rememberLocalSearchResults(
    library: LibrarySnapshot,
    query: String,
    favorites: Boolean,
): LibrarySearchResult {
    val initial = remember(library, favorites) { library.search("", favorites, false) }
    val searched by produceState(initial, library, query, favorites) {
        value = if (query.isBlank()) initial else withContext(Dispatchers.Default) { library.search(query, favorites, false) }
    }
    return if (query.isBlank()) initial else searched
}

@Composable
internal fun LocalAlbumDetail(
    album: Album,
    currentId: String?,
    onBack: () -> Unit,
    onPlay: (List<Song>, Int) -> Unit,
    onFavorite: (Song) -> Unit,
    onRemove: (Song) -> Unit,
    onReorder: (List<String>) -> Unit,
    bottomInset: Dp,
    modifier: Modifier = Modifier,
    coverModifier: Modifier = Modifier,
    active: Boolean = true,
    layout: ExperienceLayout = ExperienceLayout(),
    albumList: LazyListState? = null,
) {
    if (!layout.showsSource("local")) return
    val showTracks = layout.showsSlot(ExperiencePage.ALBUM, "collection_songs")
    val hasRowSlots = LocalTrackSlots.current.isNotEmpty()
    val canReorder = album.songs.size >= 3
    var reorder by remember(album.key, canReorder, showTracks, active) { mutableStateOf(false) }
    LibraryCollectionDetail(
        album.title,
        album.cover,
        album.artist,
        album.songs.size,
        remember(album.songs) { album.duration },
        listState = remember(album.key) { albumList ?: LazyListState() },
        bottomInset,
        onBack,
        modifier = modifier,
        coverModifier = coverModifier,
        trackListModifier = Modifier.testTag("local-album-tracks"),
        active = active,
        actions =
            if (canReorder && showTracks) {
                {
                    TextButton({ reorder = true }, enabled = active) {
                        Icon(Icons.Rounded.SwapVert, null, Modifier.size(18.dp))
                        Text("曲序")
                    }
                }
            } else {
                null
            },
        layout = layout,
    ) {
        if (hasRowSlots) {
            itemsIndexed(album.songs, key = { _, song -> song.id }) { index, song ->
                SongRow(
                    song,
                    currentId == song.id,
                    { if (active) onPlay(album.songs, index) },
                    { if (active) onFavorite(song) },
                    { if (active) onRemove(song) },
                    modifier = Modifier.animateItem(),
                    enabled = active,
                )
            }
        }
    }
    if (reorder && active) {
        ReorderDialog(album, { reorder = false }, { ids ->
            onReorder(ids)
            reorder = false
        })
    }
}

private fun ExperienceLayout.customFavorites(favorites: Boolean): List<ExperienceComponent>? = if (favorites && ExperiencePage.FAVORITES in pages) surfaceSlots(ExperiencePage.FAVORITES, "local") else null

private fun showsNativeFavoriteHeading(
    favorites: Boolean,
    showContent: Boolean,
    custom: List<ExperienceComponent>?,
): Boolean = favorites && showContent && custom == null

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LocalLibraryHome(
    results: LibrarySearchResult,
    query: String,
    onQuery: (String) -> Unit,
    searchExpanded: Boolean,
    onSearchExpanded: (Boolean) -> Unit,
    albumGrid: LazyGridState,
    loading: Boolean,
    refreshing: Boolean,
    currentId: String?,
    bottomInset: Dp,
    onRefresh: () -> Unit,
    refreshRequest: Int,
    onAlbum: (Album) -> Unit,
    onPlay: (List<Song>, Int) -> Unit,
    onFavorite: (Song) -> Unit,
    onRemove: (Song) -> Unit,
    coverModifier: @Composable (Album) -> Modifier,
    modifier: Modifier,
    active: Boolean,
    favorites: Boolean,
    sourceSelector: (@Composable () -> Unit)?,
    showContent: Boolean,
    searchAvailable: Boolean,
    onPresentation: (Boolean) -> Unit,
    onNetworkSearch: ((String, Boolean) -> Unit)?,
    layout: ExperienceLayout,
    onPlaylists: (() -> Unit)?,
) {
    val showMode = !favorites && layout.showsLocalControl("library_mode")
    val favoriteLayout = layout.customFavorites(favorites)
    val showModeRow = showMode || showsNativeFavoriteHeading(favorites, showContent, favoriteLayout)
    val defaultMode = if (favorites) 1 else 0
    var savedMode by rememberSaveable { mutableIntStateOf(defaultMode) }
    val mode = if (showMode) savedMode else defaultMode
    LaunchedEffect(active, mode) { if (active) onPresentation(mode == 0) }

    val focus = LocalFocusManager.current
    val closeSearch = {
        onSearchExpanded(false)
        onQuery("")
        focus.clearFocus()
    }
    val songList = rememberLazyListState()
    ResetLocalLibrarySearchScroll(query, albumGrid, songList)
    val refresh = onRefresh.takeIf { showContent }
    LibraryNavigationRefresh(refreshRequest, albumGrid, songList, active) {
        closeSearch()
        refresh?.invoke()
    }
    BackHandler(active && searchExpanded, onBack = closeSearch)
    KeepLibraryAtTop(results.songs.firstOrNull()?.id, { songList.firstVisibleItemIndex == 0 && songList.firstVisibleItemScrollOffset == 0 }) { songList.requestScrollToItem(0) }
    val pullState = rememberPullToRefreshState()
    var songMenuOpen by remember { mutableStateOf(false) }
    val searchVisibility = updateTransition(searchExpanded, label = "local-library-search")
    val showItems = showContent || query.isNotBlank()
    val toolbarScroll =
        rememberLibraryScrollToolbar(
            localLibraryScrollTarget(active, loading, showItems, mode, results, albumGrid, songList),
            refreshRequest,
            pullState,
        ) { searchVisibility.hasVisibleContent || refreshing || songMenuOpen }
    val toolbarVisibility = updateTransition(active && toolbarScroll.visible, label = "local-library-toolbar")
    LocalLibraryViewport(
        modifier,
        pullState,
        refreshing,
        refresh,
        toolbarVisibility,
        hasToolbar = sourceSelector != null || searchAvailable || showModeRow || onPlaylists != null,
        toolbar = { toolbarModifier ->
            Column(toolbarModifier) {
                LocalLibraryToolbar(
                    layout,
                    sourceSelector,
                    toolbarVisibility,
                    searchVisibility,
                    searchAvailable,
                    active,
                    query,
                    onQuery,
                    searchExpanded,
                    onSearchExpanded,
                    closeSearch,
                    showModeRow,
                    mode,
                    favorites,
                    { savedMode = it },
                    Modifier,
                    onPlaylists,
                )
                LocalSearchOnlineButton(query, mode, active && !loading, localModeEmpty(mode, results, favoriteLayout), onNetworkSearch)
            }
        },
    ) { contentTop ->
        if (showItems) {
            LocalLibraryItems(
                mode,
                loading,
                results,
                favorites,
                query,
                songList,
                albumGrid,
                currentId,
                contentTop,
                bottomInset,
                {
                    focus.clearFocus()
                    onAlbum(it)
                },
                onPlay,
                onFavorite,
                onRemove,
                coverModifier = coverModifier,
                toolbarScroll = toolbarScroll,
                onSongMenuVisibilityChange = { songMenuOpen = it },
                favoriteLayout = favoriteLayout,
                searchLayout = layout.searchSlots(query.isNotBlank()),
            )
        }
    }
}

@Composable
private fun LocalSearchOnlineButton(
    query: String,
    mode: Int,
    ready: Boolean,
    empty: Boolean,
    onNetworkSearch: ((String, Boolean) -> Unit)?,
) {
    if (ready && empty && query.isNotBlank() && onNetworkSearch != null) {
        TextButton({ onNetworkSearch(query.trim(), mode == 0) }, Modifier.testTag("local-search-online")) {
            Text(stringResource(R.string.music_search_online))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LocalLibraryViewport(
    modifier: Modifier,
    pullState: PullToRefreshState,
    refreshing: Boolean,
    onRefresh: (() -> Unit)?,
    toolbarVisibility: Transition<Boolean>,
    hasToolbar: Boolean,
    toolbar: @Composable (Modifier) -> Unit,
    content: @Composable (Dp) -> Unit,
) {
    val density = LocalDensity.current
    var headerHeight by rememberSaveable(density.density, density.fontScale) { mutableIntStateOf(0) }
    val clearance = LocalAssistantClearance.current
    val statusTop = WindowInsets.safeDrawing.asPaddingValues().calculateTopPadding()
    val contentTop =
        localLibraryContentInset(statusTop, hasToolbar, with(density) { headerHeight.toDp() })
            .coerceAtLeast(statusTop + clearance.topInset)
    val shelfBackdrop = rememberLayerBackdrop()
    val shelfModifier =
        Modifier.fillMaxSize().then(
            if (hasToolbar && toolbarVisibility.hasVisibleContent) Modifier.layerBackdrop(shelfBackdrop) else Modifier,
        )
    Box(modifier.fillMaxSize().testTag("local-library")) {
        PullToRefreshBox(
            isRefreshing = refreshing,
            onRefresh = { onRefresh?.invoke() },
            state = pullState,
            indicator = {
                PullToRefreshDefaults.Indicator(
                    modifier = Modifier.align(Alignment.TopCenter).padding(top = contentTop),
                    isRefreshing = refreshing,
                    state = pullState,
                )
            },
            modifier = shelfModifier,
        ) {
            content(contentTop)
        }
        if (hasToolbar) {
            CompositionLocalProvider(LocalGlassBackdrop provides shelfBackdrop) {
                toolbar(Modifier.align(Alignment.TopCenter).onSizeChanged { if (toolbarVisibility.targetState) headerHeight = it.height })
            }
        }
    }
}

private fun localLibraryContentInset(
    statusTop: Dp,
    hasToolbar: Boolean,
    measuredHeight: Dp,
): Dp =
    when {
        !hasToolbar -> statusTop + 12.dp
        measuredHeight > 0.dp -> measuredHeight
        else -> statusTop + 128.dp
    }

private fun localLibraryScrollTarget(
    active: Boolean,
    loading: Boolean,
    showItems: Boolean,
    mode: Int,
    results: LibrarySearchResult,
    albumGrid: LazyGridState,
    songList: LazyListState,
): ScrollableState? =
    when {
        !active || loading || !showItems -> null
        mode == 0 -> albumGrid.takeIf { results.albums.isNotEmpty() }
        else -> songList.takeIf { results.songs.isNotEmpty() }
    }

@Composable
private fun ResetLocalLibrarySearchScroll(
    query: String,
    albumGrid: LazyGridState,
    songList: LazyListState,
) {
    var previousQuery by rememberSaveable { mutableStateOf(query) }
    LaunchedEffect(query) {
        if (query != previousQuery) {
            previousQuery = query
            songList.requestScrollToItem(0)
            albumGrid.requestScrollToItem(0)
        }
    }
}

@Composable
private fun LocalLibraryToolbar(
    layout: ExperienceLayout,
    sourceSelector: (@Composable () -> Unit)?,
    toolbarVisibility: Transition<Boolean>,
    searchVisibility: Transition<Boolean>,
    searchAvailable: Boolean,
    active: Boolean,
    query: String,
    onQuery: (String) -> Unit,
    searchExpanded: Boolean,
    onSearchExpanded: (Boolean) -> Unit,
    closeSearch: () -> Unit,
    showModeRow: Boolean,
    mode: Int,
    favorites: Boolean,
    onMode: (Int) -> Unit,
    modifier: Modifier,
    onPlaylists: (() -> Unit)?,
) {
    if (active && !favorites) ReportNativeLibraryHeader(toolbarVisibility.targetState)
    val focus = LocalFocusManager.current
    val searchFocus = remember { FocusRequester() }
    val search = localLibrarySearchAction(active, searchAvailable, searchExpanded, searchFocus, { onSearchExpanded(true) }, closeSearch)
    val clearance = LocalAssistantClearance.current
    val view: (@Composable () -> Unit)? = if (showModeRow) ({ LocalLibraryModeRow(mode, favorites, onMode) }) else null
    val viewFirst = !favorites && view != null && sourceSelector != null && layout.libraryViewBeforeSources()
    val firstControl = if (viewFirst) view else sourceSelector
    val secondControl = if (viewFirst) sourceSelector else view
    val hasPrimaryRow = firstControl != null || search != null
    Column(
        modifier
            .fillMaxWidth()
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
            .padding(top = 12.dp, bottom = 12.dp),
    ) {
        ExperienceToolbar(
            layout,
            Modifier.testTag("local-library-toolbar").semantics { isTraversalGroup = true },
            leadingControl = firstControl,
            search = search,
            visibility = toolbarVisibility,
            searchControl = librarySearchControl(favorites),
        )
        if (!hasPrimaryRow && (secondControl != null || onPlaylists != null)) Spacer(Modifier.height(clearance.libraryRowOffsetBelowEntry))
        LocalLibrarySecondaryToolbar(toolbarVisibility, secondControl, hasPrimaryRow, onPlaylists)
        if (search != null) {
            searchVisibility.LibrarySearchExpansion {
                LibrarySearchField(query, onQuery, searchFocus, stringResource(R.string.local_library_search_hint), "library-search", Modifier.padding(start = 24.dp, end = 24.dp, top = 8.dp)) {
                    focus.clearFocus()
                }
            }
        }
    }
}

@Composable
private fun localLibrarySearchAction(
    active: Boolean,
    available: Boolean,
    expanded: Boolean,
    focus: FocusRequester,
    open: () -> Unit,
    close: () -> Unit,
): (@Composable () -> Unit)? {
    var requestFocus by remember { mutableStateOf(false) }
    LaunchedEffect(active, expanded, requestFocus) {
        if (active && expanded && requestFocus) focus.requestFocus()
        requestFocus = false
    }
    if (!active || !available) return null
    return {
        ActionIcon(
            if (expanded) Icons.Rounded.Close else Icons.Rounded.Search,
            stringResource(if (expanded) R.string.library_search_collapse else R.string.experience_local_search),
            {
                if (expanded) {
                    close()
                } else {
                    open()
                    requestFocus = true
                }
            },
        )
    }
}

@Composable
private fun LocalLibrarySecondaryToolbar(
    visibility: Transition<Boolean>,
    leadingControl: (@Composable () -> Unit)?,
    hasPrimaryRow: Boolean,
    onPlaylists: (() -> Unit)?,
) {
    if (leadingControl != null || onPlaylists != null) {
        LibraryFloatingToolbar(visibility) {
            FlowRow(
                Modifier.padding(start = 24.dp, end = 24.dp, top = if (hasPrimaryRow) 8.dp else 0.dp).semantics { isTraversalGroup = true },
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                leadingControl?.invoke()
                if (onPlaylists != null) GlassButton(onPlaylists, Modifier.heightIn(min = 48.dp)) { Text("歌单") }
            }
        }
    }
}

@Composable private fun LocalLibraryModeRow(
    mode: Int,
    favorites: Boolean,
    onMode: (Int) -> Unit,
) {
    if (favorites) {
        Text("本地喜欢", style = MaterialTheme.typography.labelMedium, color = FavoriteRed)
    } else {
        LibrarySegments(listOf("专辑", "歌曲"), mode, listOf("library-mode-albums", "library-mode-songs"), onMode)
    }
}

@Composable private fun LocalLibraryItems(
    mode: Int,
    loading: Boolean,
    results: LibrarySearchResult,
    favorites: Boolean,
    query: String,
    songList: LazyListState,
    albumGrid: LazyGridState,
    currentId: String?,
    contentTop: Dp,
    bottomInset: Dp,
    onAlbum: (Album) -> Unit,
    onPlay: (List<Song>, Int) -> Unit,
    onFavorite: (Song) -> Unit,
    onRemove: (Song) -> Unit,
    coverModifier: @Composable (Album) -> Modifier,
    toolbarScroll: LibraryScrollToolbarState,
    onSongMenuVisibilityChange: (Boolean) -> Unit,
    favoriteLayout: List<ExperienceComponent>?,
    searchLayout: List<ExperienceComponent>?,
) {
    val hasRowSlots = LocalTrackSlots.current.isNotEmpty()
    val albumsTransition = remember { AmiMotion.page(false) }
    val songsTransition = remember { AmiMotion.page(true) }
    SideEffect {
        albumsTransition.targetContentZIndex = if (mode == 0) 1f else 0f
        songsTransition.targetContentZIndex = if (mode == 1) 1f else 0f
    }
    AnimatedContent(mode, Modifier.fillMaxSize(), transitionSpec = { if (targetState == 0) albumsTransition else songsTransition }, label = "local-library-layout") { layout ->
        val active = layout == mode
        val sceneModifier = if (active) Modifier.observeLibraryScroll(toolbarScroll) else Modifier.clearAndSetSemantics {}
        when {
            loading -> {
                Box(sceneModifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            }

            searchLayout == null && localModeEmpty(layout, results, favoriteLayout) -> {
                Box(sceneModifier.fillMaxSize().padding(top = contentTop, bottom = bottomInset), contentAlignment = Alignment.Center) {
                    Text(if (favorites && query.isBlank()) "暂无本地喜欢" else "没有找到匹配的音乐", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }

            layout == 0 -> {
                LibraryShelfGrid(
                    state = albumGrid,
                    firstKey = results.albums.firstOrNull()?.key,
                    contentTop = contentTop,
                    bottomInset = bottomInset,
                    modifier = sceneModifier.testTag("local-album-grid"),
                ) {
                    searchResultSlots(searchLayout, results.albums.size) {
                        if (results.albums.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }) { Text("没有找到匹配的音乐") }
                        items(results.albums, key = { it.key }) { album ->
                            LibraryShelfCard(
                                album.title,
                                album.artist.ifBlank { "专辑" },
                                album.cover,
                                enabled = active,
                                onClick = { onAlbum(album) },
                                modifier = Modifier.testTag("local-album:${album.key}"),
                                coverModifier = coverModifier(album),
                            )
                        }
                    }
                }
            }

            else -> {
                LazyColumn(
                    state = songList,
                    modifier = sceneModifier.fillMaxSize().testTag("library-song-list"),
                    contentPadding = PaddingValues(start = 24.dp, end = 24.dp, top = contentTop, bottom = bottomInset),
                ) {
                    searchResultSlots(searchLayout, results.songs.size) {
                        localSongRows(results.songs, currentId, active, hasRowSlots, favoriteLayout.takeIf { query.isBlank() }, onPlay, onFavorite, onRemove, onSongMenuVisibilityChange)
                    }
                }
            }
        }
    }
}

private fun localModeEmpty(
    mode: Int,
    results: LibrarySearchResult,
    favoriteLayout: List<ExperienceComponent>?,
): Boolean = if (mode == 0) results.albums.isEmpty() else results.songs.isEmpty() && favoriteLayout == null

private fun LazyListScope.localSongRows(
    songs: List<Song>,
    currentId: String?,
    active: Boolean,
    hasRowSlots: Boolean,
    favoriteLayout: List<ExperienceComponent>?,
    onPlay: (List<Song>, Int) -> Unit,
    onFavorite: (Song) -> Unit,
    onRemove: (Song) -> Unit,
    onSongMenuVisibilityChange: (Boolean) -> Unit,
) {
    val tracks: LazyListScope.() -> Unit = {
        if (songs.isEmpty()) item { Text(if (favoriteLayout == null) "没有找到匹配的音乐" else "暂无本地喜欢") }
        if (hasRowSlots) {
            itemsIndexed(songs, key = { _, song -> song.id }) { index, song ->
                SongRow(
                    song,
                    song.id == currentId,
                    { if (active) onPlay(songs, index) },
                    { if (active) onFavorite(song) },
                    { if (active) onRemove(song) },
                    modifier = Modifier.animateItem(placementSpec = spring(stiffness = 320f)),
                    enabled = active,
                    onMenuVisibilityChange = onSongMenuVisibilityChange,
                )
            }
        }
    }
    if (favoriteLayout == null) {
        tracks()
    } else {
        favoriteSlots(favoriteLayout, "本地喜欢", { LocalFavoriteArtwork(songs) }, tracks)
    }
}
