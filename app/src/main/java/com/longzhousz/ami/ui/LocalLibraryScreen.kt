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
import androidx.compose.foundation.lazy.LazyListState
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
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.longzhousz.ami.R
import com.longzhousz.ami.core.Album
import com.longzhousz.ami.core.LibrarySearchResult
import com.longzhousz.ami.core.LibrarySnapshot
import com.longzhousz.ami.core.Song
import com.longzhousz.ami.core.experience.ExperienceLayout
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
    experienceEntrySpace: Boolean = false,
    onPresentation: (Boolean) -> Unit = {},
    sourceSelector: (@Composable () -> Unit)? = null,
    layout: ExperienceLayout = ExperienceLayout(),
    assistant: (@Composable () -> Unit)? = null,
) {
    var visit by rememberSaveable { mutableIntStateOf(0) }
    val localVisible = layout.showsSource("local")
    val searchAvailable = layout.showsLocalControl(librarySearchControl(favorites))
    var query by rememberSaveable(searchAvailable) { mutableStateOf("") }
    var searchExpanded by rememberSaveable(searchAvailable) { mutableStateOf(false) }
    val showContent = layout.showsLocalControl(if (favorites) "favorites_content" else "library_content")
    val shareCover = layout.hasControl("album_cover")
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
                        experienceEntrySpace = experienceEntrySpace,
                        onPresentation = onPresentation,
                        layout = layout,
                        assistant = assistant.takeIf { sceneActive },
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
                    experienceEntrySpace = experienceEntrySpace,
                    layout = layout,
                    assistant = assistant.takeIf { sceneActive },
                )
            }
        }
    }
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
    experienceEntrySpace: Boolean = false,
    layout: ExperienceLayout = ExperienceLayout(),
    assistant: (@Composable () -> Unit)? = null,
) {
    if (!layout.showsSource("local")) {
        ExperienceToolbar(layout, Modifier.statusBarsPadding().padding(start = 16.dp, end = 16.dp, top = 12.dp), assistant = assistant.takeIf { active })
        return
    }
    val showTracks = layout.hasControl("album_content")
    val canReorder = album.songs.size >= 3
    var reorder by remember(album.key, canReorder, showTracks, active) { mutableStateOf(false) }
    LibraryCollectionDetail(
        album.title,
        album.cover,
        album.artist,
        album.songs.size,
        remember(album.songs) { album.duration },
        listState = remember(album.key) { LazyListState() },
        bottomInset,
        onBack,
        modifier = modifier,
        coverModifier = coverModifier,
        trackListModifier = Modifier.testTag("local-album-tracks"),
        active = active,
        experienceEntrySpace = experienceEntrySpace,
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
        assistant = assistant,
    ) {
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
    if (reorder && active) {
        ReorderDialog(album, { reorder = false }, { ids ->
            onReorder(ids)
            reorder = false
        })
    }
}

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
    experienceEntrySpace: Boolean,
    onPresentation: (Boolean) -> Unit,
    layout: ExperienceLayout,
    assistant: (@Composable () -> Unit)?,
) {
    val showMode = !favorites && layout.showsLocalControl("library_mode")
    val showModeRow = showMode || (favorites && showContent)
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
        hasToolbar = sourceSelector != null || searchAvailable || assistant != null || showModeRow,
        hasAssistant = assistant != null,
        toolbar = { toolbarModifier ->
            LocalLibraryToolbar(
                layout,
                sourceSelector,
                assistant,
                toolbarVisibility,
                searchVisibility,
                searchAvailable,
                active,
                experienceEntrySpace,
                query,
                onQuery,
                searchExpanded,
                onSearchExpanded,
                closeSearch,
                showModeRow,
                mode,
                favorites,
                { savedMode = it },
                toolbarModifier,
            )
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
            )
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
    hasAssistant: Boolean,
    toolbar: @Composable (Modifier) -> Unit,
    content: @Composable (Dp) -> Unit,
) {
    val density = LocalDensity.current
    var headerHeight by rememberSaveable(density.density, density.fontScale) { mutableIntStateOf(0) }
    val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val contentTop = localLibraryContentInset(statusTop, hasToolbar, with(density) { headerHeight.toDp() })
    val shelfBackdrop = rememberLayerBackdrop()
    val shelfModifier =
        Modifier.fillMaxSize().then(
            if (toolbarVisibility.hasVisibleContent || hasAssistant) Modifier.layerBackdrop(shelfBackdrop) else Modifier,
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
    assistant: (@Composable () -> Unit)?,
    toolbarVisibility: Transition<Boolean>,
    searchVisibility: Transition<Boolean>,
    searchAvailable: Boolean,
    active: Boolean,
    experienceEntrySpace: Boolean,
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
) {
    val focus = LocalFocusManager.current
    val searchFocus = remember { FocusRequester() }
    var requestFocus by remember { mutableStateOf(false) }
    LaunchedEffect(active, searchExpanded, requestFocus) {
        if (active && searchExpanded && requestFocus) searchFocus.requestFocus()
        requestFocus = false
    }
    val assistantAtStart = assistant != null && layout.toolbarAssistantPosition == "top_start"
    val fallbackEntrySpace = if (experienceEntrySpace && assistant == null) LibraryExperienceEntryWidth else 0.dp
    val search: (@Composable () -> Unit)? =
        if (searchAvailable && active) {
            {
                ActionIcon(
                    if (searchExpanded) Icons.Rounded.Close else Icons.Rounded.Search,
                    stringResource(if (searchExpanded) R.string.library_search_collapse else R.string.experience_local_search),
                    {
                        if (searchExpanded) {
                            closeSearch()
                        } else {
                            onSearchExpanded(true)
                            requestFocus = true
                        }
                    },
                )
            }
        } else {
            null
        }

    Column(modifier.fillMaxWidth().statusBarsPadding().padding(top = 12.dp, bottom = 12.dp)) {
        ExperienceToolbar(
            layout,
            Modifier.padding(start = if (assistantAtStart) 16.dp else 24.dp, end = 16.dp + fallbackEntrySpace).testTag("local-library-toolbar"),
            sourceSelector = sourceSelector,
            search = search,
            assistant = assistant,
            visibility = toolbarVisibility,
            searchControl = librarySearchControl(favorites),
        )
        LocalLibrarySecondaryToolbar(toolbarVisibility, showModeRow, sourceSelector != null || search != null || assistant != null, mode, favorites, onMode)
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
private fun LocalLibrarySecondaryToolbar(
    visibility: Transition<Boolean>,
    showModeRow: Boolean,
    hasPrimaryRow: Boolean,
    mode: Int,
    favorites: Boolean,
    onMode: (Int) -> Unit,
) {
    if (showModeRow) {
        LibraryFloatingToolbar(visibility) {
            Box(Modifier.padding(start = 24.dp, end = 24.dp, top = if (hasPrimaryRow) 8.dp else 0.dp)) {
                LocalLibraryModeRow(mode, favorites, onMode)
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
) {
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

            (layout == 0 && results.albums.isEmpty()) || (layout == 1 && results.songs.isEmpty()) -> {
                Box(sceneModifier.fillMaxSize().padding(top = contentTop, bottom = bottomInset), contentAlignment = Alignment.Center) {
                    Text(if (favorites && query.isBlank()) "暂无本地喜欢" else "没有找到匹配的音乐", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }

            layout == 0 -> {
                LibraryShelfGrid(
                    state = albumGrid,
                    firstKey = results.albums.first().key,
                    contentTop = contentTop,
                    bottomInset = bottomInset,
                    modifier = sceneModifier.testTag("local-album-grid"),
                ) {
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

            else -> {
                LazyColumn(
                    state = songList,
                    modifier = sceneModifier.fillMaxSize().testTag("library-song-list"),
                    contentPadding = PaddingValues(start = 24.dp, end = 24.dp, top = contentTop, bottom = bottomInset),
                ) {
                    itemsIndexed(results.songs, key = { _, song -> song.id }) { index, song ->
                        SongRow(
                            song,
                            song.id == currentId,
                            { if (active) onPlay(results.songs, index) },
                            { if (active) onFavorite(song) },
                            { if (active) onRemove(song) },
                            modifier = Modifier.animateItem(placementSpec = spring(stiffness = 320f)),
                            enabled = active,
                            onMenuVisibilityChange = onSongMenuVisibilityChange,
                        )
                    }
                }
            }
        }
    }
}
