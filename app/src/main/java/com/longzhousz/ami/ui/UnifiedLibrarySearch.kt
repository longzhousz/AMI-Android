package com.longzhousz.ami.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.longzhousz.ami.AmiViewModel
import com.longzhousz.ami.R
import com.longzhousz.ami.core.*
import com.longzhousz.ami.core.experience.*
import com.longzhousz.ami.data.StoredLyricHit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Stock search buttons share this visit. Standalone or embedded shelf hosts can keep their own search. */
internal val LocalOpenLibrarySearch = staticCompositionLocalOf<(() -> Unit)?> { null }

@Suppress("CyclomaticComplexMethod") // This route owns conditional sources, search visits, and returning to their saved positions.
@Composable
internal fun UnifiedLibrarySearch(
    model: AmiViewModel,
    layout: ExperienceLayout,
    library: LibrarySnapshot,
    favorites: Boolean,
    bottomInset: Dp,
    onClose: () -> Unit,
    onLogin: () -> Unit,
    onRemove: (Song) -> Unit,
) {
    val configured by model.cloud.configured.collectAsStateWithLifecycle()
    val likes by model.cloud.likes.collectAsStateWithLifecycle()
    val revision by model.cloud.likesRevision.collectAsStateWithLifecycle()
    val state by model.onlineLibrary.collectAsStateWithLifecycle()
    val playback by model.player.state.collectAsStateWithLifecycle()
    val session = likes.session
    val local = layout.showsSource("local")
    val cloud = configured && layout.showsSource("netease")
    val catalog = cloud && layout.hasControl("discover") && layout.hasControl("discover_search")
    val details = layout.showsAlbumDetail()
    var query by rememberSaveable { mutableStateOf("") }
    val term = query.trim()
    var network by rememberSaveable { mutableStateOf(false) }
    var networkAlbums by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(catalog) { if (!catalog) network = false }
    var localAlbumKey by rememberSaveable { mutableStateOf<String?>(null) }
    var cloudCollectionKey by rememberSaveable { mutableStateOf<String?>(null) }
    val personal = state.library.takeIf { cloud && state.session == session } ?: CloudLibrary()
    val collection = if (details && cloud) personal.collections.firstOrNull { it.key == cloudCollectionKey } else null
    val localAlbum = if (details && local) library.albumsByKey[localAlbumKey] else null
    VisibleSearchAlbum(localAlbum?.key?.let { "local:$it" })
    val browsing = localAlbum == null && collection == null && !(catalog && network)
    val unavailable = stringResource(R.string.unified_unavailable)
    val focus = LocalFocusManager.current
    val requester = remember { FocusRequester() }
    var focusOnEntry by rememberSaveable { mutableStateOf(true) }
    LaunchedEffect(browsing) {
        if (browsing && focusOnEntry) {
            requester.requestFocus()
            focusOnEntry = false
        }
    }
    LaunchedEffect(cloud, session) {
        if (cloud) {
            if (state.session != session || !state.loaded) model.refreshOnlineLibrary() else model.refreshCloudLikes()
        }
    }

    val localResults = if (local && term.isNotEmpty()) rememberLocalSearchResults(library, term, favorites) else null
    var retry by remember(term) { mutableIntStateOf(0) }
    val libraryMatches =
        if (cloud && !favorites && term.isNotEmpty()) {
            rememberPersonalLibraryMatches(model.cloud, personal, false, term, likes, revision, retry)
        } else {
            null
        }
    val liked =
        if (cloud && term.isNotEmpty()) {
            rememberPersonalLibraryMatches(model.cloud, personal, true, term, likes, revision, retry)
        } else {
            null
        }
    val cloudTracks =
        key(term, cloud, session, favorites) {
            val matches by produceState<List<CloudTrack>>(emptyList(), libraryMatches?.tracks, liked?.tracks) {
                value = withContext(Dispatchers.Default) { mergeSearchRecordings(libraryMatches?.tracks.orEmpty(), liked?.tracks.orEmpty()) }
            }
            matches
        }
    val chooseGroup = LocalSendSearchGroup.current
    var localExpanded by rememberSaveable(term) { mutableStateOf(false) }
    var cloudExpanded by rememberSaveable(term) { mutableStateOf(false) }
    val list = key(term) { rememberLazyListState() }
    var lyricQuery by rememberSaveable { mutableStateOf("") }
    var selectedLine by remember(term, local) { mutableStateOf<StoredLyricHit?>(null) }
    val lyrics = rememberStoredSearchPage(model, lyricQuery.takeIf { local && it == term }.orEmpty(), favorites, library)
    val closeDetail: () -> Unit = {
        localAlbumKey = null
        cloudCollectionKey = null
        network = false
    }
    BackHandler { if (browsing) onClose() else closeDetail() }
    VisibleSearchResults(browsing, if (favorites) "personal_favorites" else "personal_library")
    if (!browsing) {
        if (localAlbum != null) {
            GlassBackdropHost(Modifier.fillMaxSize(), background = { PlayerBackdrop(localAlbum.cover) }) {
                LocalAlbumDetail(localAlbum, playback.id, closeDetail, model::play, model::favorite, onRemove, model::reorder, bottomInset, layout = layout)
            }
        } else {
            CompositionLocalProvider(LocalOpenLibrarySearch provides null) {
                OnlineLibraryScreen(
                    model,
                    favorites = false,
                    onLogin = onLogin,
                    bottomInset = bottomInset,
                    layout = layout,
                    openedAlbum = collection,
                    openedAlbumSession = session,
                    onCloseOpenedAlbum = closeDetail,
                    fromLocal = if (network && catalog) LibraryNetworkQuery(term, networkAlbums) else null,
                    onReturnLocal = closeDetail,
                )
            }
        }
        return
    }
    val submitLyrics: () -> Unit = {
        focus.clearFocus()
        lyricQuery = term
    }
    Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))) {
        Row(
            Modifier.fillMaxWidth().padding(start = 12.dp + LocalAssistantClearance.current.start, end = 12.dp + LocalAssistantClearance.current.end, top = 8.dp + LocalAssistantClearance.current.rowOffset),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ActionIcon(Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.library_search_collapse), onClose)
            LibrarySearchField(
                query,
                {
                    query = it
                    lyricQuery = ""
                },
                requester,
                stringResource(if (favorites) R.string.unified_hint_favorites else R.string.unified_hint_library),
                if (favorites) "favorites-search" else "library-search",
                Modifier.weight(1f),
                onSubmit = submitLyrics,
            )
        }
        if (term.isNotEmpty()) {
            FlowRow(Modifier.padding(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (local) {
                    TextButton(onClick = submitLyrics) { Text(stringResource(R.string.unified_action_lyrics)) }
                }
                if (catalog) {
                    TextButton(onClick = {
                        focus.clearFocus()
                        networkAlbums = false
                        network = true
                    }, modifier = Modifier.testTag("unified-online-songs")) { Text(stringResource(R.string.unified_action_global_tracks)) }
                    if (layout.hasControl("library_mode")) {
                        TextButton(onClick = {
                            focus.clearFocus()
                            networkAlbums = true
                            network = true
                        }, modifier = Modifier.testTag("local-search-online")) { Text(stringResource(R.string.unified_action_global_albums)) }
                    }
                }
            }
            val cloudLibrary = libraryMatches?.collections.orEmpty()
            val localAlbums = if (favorites) emptyList() else localResults?.albums.orEmpty()
            val localSongs = localResults?.songs.orEmpty()
            val current: () -> Boolean = { model.cloud.likes.value.session == session && model.cloud.configured.value }
            LazyColumn(
                state = list,
                contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = bottomInset + 12.dp),
                modifier = Modifier.fillMaxSize().testTag("unified-search-results"),
            ) {
                searchResultSlots(layout.searchSlots(), localAlbums.size + cloudLibrary.size + localSongs.size + cloudTracks.size + lyrics.hits.size) {
                    if (lyricQuery == term && local) lyricMatches(lyrics, library, onSelect = { selectedLine = it })
                    if (local) {
                        localMatches(
                            localResults == null,
                            favorites,
                            localAlbums,
                            localSongs,
                            playback.id,
                            onCollection =
                                if (details) {
                                    (
                                        {
                                            focus.clearFocus()
                                            localAlbumKey = it.key
                                        }
                                    )
                                } else {
                                    null
                                },
                            onPlay = {
                                focus.clearFocus()
                                model.play(localSongs, it)
                            },
                            onFavorite = model::favorite,
                            onRemove = onRemove,
                            onChooseGroup = chooseGroup,
                            expanded = localExpanded,
                            onExpand = { localExpanded = true },
                        )
                    }
                    if (cloud) {
                        cloudMatches(
                            favorites,
                            cloudLibrary,
                            cloudTracks,
                            likes,
                            playback.id,
                            status = {
                                CloudSearchStatus(
                                    state,
                                    favorites,
                                    combinedSearchStatus(libraryMatches, liked),
                                    cloudTracks.isEmpty() && cloudLibrary.isEmpty(),
                                    { retry++ },
                                    model::refreshOnlineLibrary,
                                )
                            },
                            onCollection =
                                if (details) {
                                    (
                                        {
                                            if (current()) {
                                                focus.clearFocus()
                                                cloudCollectionKey = it.key
                                            }
                                        }
                                    )
                                } else {
                                    null
                                },
                            onPlay = { index ->
                                focus.clearFocus()
                                if (current()) {
                                    if (cloudTracks[index].available) model.playCloud(cloudTracks, index) else model.showMessage(unavailable)
                                }
                            },
                            onFavorite = { if (current()) model.favoriteCloud(it) },
                            onChooseGroup = chooseGroup,
                            expanded = cloudExpanded,
                            onExpand = { cloudExpanded = true },
                        )
                    }
                }
            }
        }
    }
    StoredLyricResultHost(model, selectedLine, onDismiss = { selectedLine = null })
}
