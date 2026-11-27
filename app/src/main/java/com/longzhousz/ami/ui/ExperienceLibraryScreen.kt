package com.longzhousz.ami.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridItemScope
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.longzhousz.ami.AmiViewModel
import com.longzhousz.ami.R
import com.longzhousz.ami.core.Album
import com.longzhousz.ami.core.CloudLibraryState
import com.longzhousz.ami.core.CloudPlaylist
import com.longzhousz.ami.core.experience.ExperienceComponent
import com.longzhousz.ami.core.experience.ExperienceLayout
import com.longzhousz.ami.data.CloudMusic

@Composable
internal fun ExperienceLibraryScreen(
    model: AmiViewModel,
    components: List<ExperienceComponent>,
    bottomInset: Dp,
    active: Boolean,
    refreshRequest: Int,
    onLocalAlbum: (Album) -> Unit,
    onNeteaseAlbum: (CloudPlaylist) -> Unit,
    onAction: (ExperienceComponent) -> Unit,
    onDefaultLibrary: () -> Unit,
    onImport: () -> Unit,
    onRefreshLocal: () -> Unit = { if (model.repository.roots().isNotEmpty()) model.repository.scan() },
    onSelectComponent: ((ExperienceComponent) -> Unit)? = null,
    layout: ExperienceLayout = ExperienceLayout(),
    assistant: (@Composable () -> Unit)? = null,
) {
    val visibleComponents = rememberVisibleLibraryComponents(layout, components)
    val localShelf = visibleComponents.any { it.shelfSource == "local" }
    val cloud = model.cloud
    val neteaseShelf = cloud.direct && visibleComponents.any { it.shelfSource == "netease" }
    val localAlbums =
        if (localShelf) {
            model.repository.library
                .collectAsStateWithLifecycle()
                .value.albums
        } else {
            emptyList()
        }
    val localLoading =
        localShelf &&
            model.repository.loading
                .collectAsStateWithLifecycle()
                .value
    val onlineState = if (neteaseShelf) model.onlineLibrary.collectAsStateWithLifecycle().value else CloudLibraryState()
    val configured = neteaseShelf && cloud.configured.collectAsStateWithLifecycle().value
    val session =
        if (neteaseShelf) {
            cloud.likes
                .collectAsStateWithLifecycle()
                .value.session
        } else {
            null
        }
    val signIn = rememberNeteaseLogin(model)
    val refreshAlbums: () -> Unit = { if (active && cloud.isExperienceSession(session)) model.refreshOnlineAlbums() }

    LaunchedEffect(model, active, localShelf) {
        if (active && localShelf) model.repository.load()
    }
    LaunchedEffect(model, active, configured, session) {
        if (configured && model.onlineLibrary.value.needsInitialAlbumLoad(session)) refreshAlbums()
    }
    ExperienceLibraryContent(
        components = components,
        localAlbums = localAlbums,
        localLoading = localLoading,
        onlineState = onlineState,
        neteaseSupported = cloud.direct,
        configured = configured,
        session = session.takeIf(cloud::isExperienceSession),
        bottomInset = bottomInset,
        active = active,
        refreshRequest = refreshRequest,
        onLocalAlbum = { album ->
            model.repository.library.value.albumsByKey[album.key]
                ?.let(onLocalAlbum)
        },
        onNeteaseAlbum = { album ->
            if (session != null && cloud.isExperienceSession(session)) {
                model.onlineLibrary.value
                    .experienceNeteaseAlbums(session)
                    .firstOrNull { it.key == album.key }
                    ?.let(onNeteaseAlbum)
            }
        },
        onAction = onAction,
        onDefaultLibrary = onDefaultLibrary,
        onImport = onImport,
        onLogin = signIn,
        onRetryAlbums = refreshAlbums,
        onRefresh = {
            if (localShelf) onRefreshLocal()
            refreshAlbums()
        },
        onSelectComponent = onSelectComponent,
        layout = layout,
        assistant = assistant,
    )
}

internal fun CloudLibraryState.experienceNeteaseAlbums(session: Long): Sequence<CloudPlaylist> = if (this.session == session) library.collections.asSequence().filter { it.kind == "album" } else emptySequence()

private fun CloudMusic.isExperienceSession(session: Long?): Boolean = session != null && configured.value && likes.value.session == session

private fun CloudLibraryState.needsInitialAlbumLoad(session: Long?): Boolean = this.session != session || (!albumsLoaded && !albumsLoading && albumsError == null)

@Composable
internal fun ExperienceLibraryContent(
    components: List<ExperienceComponent>,
    localAlbums: List<Album>,
    localLoading: Boolean,
    onlineState: CloudLibraryState,
    neteaseSupported: Boolean,
    configured: Boolean,
    session: Long?,
    bottomInset: Dp,
    active: Boolean,
    refreshRequest: Int,
    onLocalAlbum: (Album) -> Unit,
    onNeteaseAlbum: (CloudPlaylist) -> Unit,
    onAction: (ExperienceComponent) -> Unit,
    onDefaultLibrary: () -> Unit,
    onImport: () -> Unit,
    onLogin: () -> Unit,
    onRetryAlbums: () -> Unit,
    onRefresh: () -> Unit,
    onSelectComponent: ((ExperienceComponent) -> Unit)? = null,
    layout: ExperienceLayout = ExperienceLayout(),
    assistant: (@Composable () -> Unit)? = null,
) {
    val visibleComponents = rememberVisibleLibraryComponents(layout, components)
    val currentOnline = onlineState.takeIf { neteaseSupported && configured && it.session == session && visibleComponents.any { item -> item.shelfSource == "netease" } }
    val onlineAlbums =
        remember(currentOnline?.library?.collections, session) {
            currentOnline?.session?.let { currentOnline.experienceNeteaseAlbums(it).toList() }.orEmpty()
        }
    val largeCover = (LocalConfiguration.current.screenHeightDp * .65f).dp.coerceIn(144.dp, 320.dp)
    val grid = rememberLazyGridState()
    LibraryNavigationRefresh(refreshRequest, grid, active = active, onRefresh = onRefresh)
    val modifier = if (active) Modifier.testTag("experience-library-grid") else Modifier.clearAndSetSemantics {}
    val showDefaultLibrary = layout.opensOrdinaryLibrary(neteaseSupported)
    val importMusic = onImport.takeIf { layout.hasControl("library_import") }
    val login = onLogin.takeIf { layout.hasControl("netease_login") }
    GlassBackdropHost(Modifier.fillMaxSize(), background = { GlassCanvas() }) {
        Column {
            ExperienceToolbar(layout, Modifier.statusBarsPadding().padding(start = 16.dp, end = 16.dp, top = 12.dp), assistant = assistant.takeIf { active })
            LibraryShelfGrid(
                grid,
                if (showDefaultLibrary) "ordinary-library" else visibleComponents.firstOrNull()?.let { "experience-component:${it.id}" },
                if (assistant != null && active) 12.dp else WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 12.dp,
                bottomInset,
                modifier,
                columns = GridCells.Adaptive(120.dp),
            ) {
                if (showDefaultLibrary) {
                    item(key = "ordinary-library", span = { GridItemSpan(maxLineSpan) }) {
                        Box {
                            TextButton(onDefaultLibrary, enabled = active, modifier = Modifier.heightIn(min = 48.dp)) {
                                Text(stringResource(R.string.experience_library_default))
                            }
                        }
                    }
                }
                visibleComponents.forEach { component ->
                    val instance = "experience-component:${component.id}"
                    val coverWidth = if (component.properties["cover"] == "large") largeCover else Dp.Unspecified
                    val onSelect = onSelectComponent?.takeIf { active }?.let { select -> { select(component) } }
                    when (component.shelfSource) {
                        "local" -> {
                            experienceShelfHeading(instance, R.string.experience_library_local_albums, onSelect)
                            localExperienceShelf(instance, localAlbums, coverWidth, localLoading, active, onLocalAlbum, importMusic)
                        }

                        "netease" -> {
                            experienceShelfHeading(instance, R.string.experience_library_netease_albums, onSelect)
                            neteaseExperienceShelf(
                                instance,
                                onlineAlbums,
                                coverWidth,
                                neteaseSupported,
                                configured,
                                currentOnline,
                                active,
                                onNeteaseAlbum,
                                login,
                                onRetryAlbums,
                            )
                        }

                        else -> {
                            experienceLibraryItem(instance, component, active, onAction, onSelect)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun rememberVisibleLibraryComponents(
    layout: ExperienceLayout,
    components: List<ExperienceComponent>,
): List<ExperienceComponent> {
    if (!layout.hasControl("library_content")) return emptyList()
    return remember(components, layout.hiddenSources) { components.filter { it.librarySource?.let(layout::showsSource) != false } }
}

private fun ExperienceLayout.opensOrdinaryLibrary(neteaseSupported: Boolean): Boolean = hasControl("open_native_library") && (showsSource("local") || (neteaseSupported && showsSource("netease")))

private val ExperienceComponent.shelfSource: String?
    get() = if (type == "album_shelf") properties["source"] ?: "local" else null

private val ExperienceComponent.librarySource: String?
    get() = shelfSource ?: properties["source"] ?: "local".takeIf { binding == "shuffle_local_favorites" }

private fun LazyGridScope.localExperienceShelf(
    instance: String,
    albums: List<Album>,
    coverWidth: Dp,
    loading: Boolean,
    active: Boolean,
    onAlbum: (Album) -> Unit,
    onImport: (() -> Unit)?,
) {
    if (albums.isEmpty()) {
        item(key = "$instance:status", span = { GridItemSpan(maxLineSpan) }) {
            if (loading) {
                ExperienceShelfMessage(R.string.experience_library_loading)
            } else {
                ExperienceShelfMessage(R.string.experience_library_local_empty, R.string.experience_library_import, active, onImport)
            }
        }
    }
    experienceAlbumCards(instance, albums, coverWidth, Album::key) { album ->
        LibraryShelfCard(
            album.title,
            album.artist.ifBlank { stringResource(R.string.online_collection_album) },
            album.cover,
            enabled = active,
            onClick = { onAlbum(album) },
            modifier = Modifier.testTag("$instance:album:${album.key}"),
            maxCardWidth = coverWidth,
        )
    }
}

private fun LazyGridScope.neteaseExperienceShelf(
    instance: String,
    albums: List<CloudPlaylist>,
    coverWidth: Dp,
    supported: Boolean,
    configured: Boolean,
    onlineState: CloudLibraryState?,
    active: Boolean,
    onAlbum: (CloudPlaylist) -> Unit,
    onLogin: (() -> Unit)?,
    onRetry: () -> Unit,
) {
    if (albums.isEmpty() || onlineState?.albumsError != null) {
        item(key = "$instance:status", span = { GridItemSpan(maxLineSpan) }) {
            when {
                !supported -> ExperienceShelfMessage(R.string.experience_library_source_unavailable)
                !configured -> ExperienceShelfMessage(R.string.experience_library_netease_signed_out, R.string.experience_library_netease_login, active, onLogin)
                onlineState?.albumsError != null -> ExperienceShelfMessage(R.string.experience_library_netease_error, R.string.online_search_retry, active, onRetry)
                onlineState?.albumsLoaded == true -> ExperienceShelfMessage(R.string.experience_library_netease_empty)
                else -> ExperienceShelfMessage(R.string.experience_library_loading)
            }
        }
    }
    experienceAlbumCards("$instance:netease:${onlineState?.session}", albums, coverWidth, CloudPlaylist::key) { album ->
        LibraryShelfCard(
            album.title,
            album.artist.ifBlank { stringResource(R.string.online_collection_album) },
            album.cover,
            enabled = active,
            onClick = { onAlbum(album) },
            modifier = Modifier.testTag("$instance:album:${album.key}"),
            maxCardWidth = coverWidth,
        )
    }
}

private fun LazyGridScope.experienceShelfHeading(
    instance: String,
    @StringRes label: Int,
    onSelect: (() -> Unit)?,
) {
    item(key = instance, span = { GridItemSpan(maxLineSpan) }) {
        Box(
            Modifier.testTag(instance).selectExperienceComponent(R.string.experience_library_select_component, onSelect).semantics { heading() },
            contentAlignment = Alignment.CenterStart,
        ) {
            Text(stringResource(label), style = MaterialTheme.typography.titleMedium)
        }
    }
}

private fun <T> LazyGridScope.experienceAlbumCards(
    instance: String,
    albums: List<T>,
    coverWidth: Dp,
    albumKey: (T) -> String,
    card: @Composable LazyGridItemScope.(T) -> Unit,
) {
    items(
        albums,
        key = { "$instance:album:${albumKey(it)}" },
        span = { GridItemSpan(if (coverWidth == Dp.Unspecified) 1 else maxLineSpan) },
        itemContent = card,
    )
}

private fun LazyGridScope.experienceLibraryItem(
    instance: String,
    component: ExperienceComponent,
    active: Boolean,
    onAction: (ExperienceComponent) -> Unit,
    onSelect: (() -> Unit)?,
) {
    item(key = instance, span = { GridItemSpan(maxLineSpan) }) {
        val target = Modifier.testTag(instance)
        if (component.type == "action_button") {
            ExperienceActionButton(
                component,
                { onAction(component) },
                target.fillMaxWidth().selectExperienceComponent(R.string.experience_library_select_component, onSelect),
                enabled = active,
            )
        } else {
            Text(
                stringResource(if (component.type == "album_shelf") R.string.experience_library_source_unavailable else R.string.experience_library_component_unavailable),
                target,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun ExperienceShelfMessage(
    @StringRes message: Int,
    @StringRes action: Int? = null,
    enabled: Boolean = true,
    onAction: (() -> Unit)? = null,
) {
    Column {
        Text(stringResource(message), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (action != null && onAction != null) {
            TextButton(onAction, enabled = enabled, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(action)) }
        }
    }
}
