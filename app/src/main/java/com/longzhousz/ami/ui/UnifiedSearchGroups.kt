package com.longzhousz.ami.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.longzhousz.ami.CHAT_SELECTION_LIMIT
import com.longzhousz.ami.R
import com.longzhousz.ami.core.*
import com.longzhousz.ami.data.CloudLibrarySearchResult

private const val PREVIEW_COLLECTIONS = 2
private const val PREVIEW_SONGS = 5

internal fun LazyListScope.localMatches(
    loading: Boolean,
    favorites: Boolean,
    albums: List<Album>,
    songs: List<Song>,
    currentId: String?,
    onCollection: ((Album) -> Unit)?,
    onPlay: (Int) -> Unit,
    onFavorite: (Song) -> Unit,
    onRemove: (Song) -> Unit,
    onChooseGroup: ((List<Song>) -> Unit)?,
    expanded: Boolean,
    onExpand: () -> Unit,
) {
    item("local-heading") { SearchGroupHeading(stringResource(if (favorites) R.string.unified_local_favorites else R.string.unified_local_library)) }
    val count = if (expanded) songs.size else minOf(PREVIEW_SONGS, songs.size)
    if (onChooseGroup != null && count > 0) item("local-chat") { SearchGroupAction(songs.take(minOf(count, CHAT_SELECTION_LIMIT)), onChooseGroup) }
    if (loading) item { LinearProgressIndicator() }
    items(count, key = { "song:${songs[it].id}" }) { index ->
        val song = songs[index]
        SongRow(
            song,
            song.id == currentId,
            { onPlay(index) },
            { onFavorite(song) },
            { onRemove(song) },
            number = (index + 1).takeIf { onChooseGroup != null && it <= CHAT_SELECTION_LIMIT },
            searchDetails = song.searchSubtitle(),
        )
    }
    if (onCollection != null) {
        items(if (expanded) albums else albums.take(PREVIEW_COLLECTIONS), key = { "local-album:${it.key}" }) { album ->
            SearchCollectionRow(album.title, album.artist, album.cover, album.sleeveKey()) { onCollection(album) }
        }
    }
    if (!expanded && (songs.size > count || (onCollection != null && albums.size > PREVIEW_COLLECTIONS))) item { TextButton(onClick = onExpand) { Text(stringResource(R.string.unified_more_local)) } }
    if (!loading && songs.isEmpty() && (albums.isEmpty() || onCollection == null)) item { SearchEmpty(stringResource(R.string.unified_empty_local)) }
}

internal fun LazyListScope.cloudMatches(
    favorites: Boolean,
    collections: List<CloudPlaylist>,
    tracks: List<CloudTrack>,
    likes: CloudLikes,
    currentId: String?,
    status: @Composable () -> Unit,
    onCollection: ((CloudPlaylist) -> Unit)?,
    onPlay: (Int) -> Unit,
    onFavorite: (CloudTrack) -> Unit,
    onChooseGroup: ((List<Song>) -> Unit)?,
    expanded: Boolean,
    onExpand: () -> Unit,
) {
    item("cloud-heading") { SearchGroupHeading(stringResource(if (favorites) R.string.unified_cloud_favorites else R.string.unified_cloud_library)) }
    item("cloud-status") { status() }
    val count = if (expanded) tracks.size else minOf(PREVIEW_SONGS, tracks.size)
    val picks = if (onChooseGroup != null) tracks.subList(0, count).searchPicks() else emptyList()
    val numbers = picks.mapIndexed { index, song -> song.id to index + 1 }.toMap()
    if (onChooseGroup != null && picks.isNotEmpty()) item("cloud-chat") { SearchGroupAction(picks, onChooseGroup) }
    items(count, key = { "cloud:${tracks[it].id}" }) { index ->
        val track = tracks[index]
        val song = track.song().copy(favorite = track.originalId in likes.ids)
        SongRow(
            song,
            song.id == currentId,
            { onPlay(index) },
            { onFavorite(track) },
            number = numbers[song.id],
            favoriteEnabled = likes.ready && track.originalId !in likes.pending,
            searchDetails = song.searchSubtitle(),
        )
    }
    if (onCollection != null) {
        items(if (expanded) collections else collections.take(PREVIEW_COLLECTIONS), key = { "collection:${it.key}" }) { collection ->
            SearchCollectionRow(collection.title, collection.artist, collection.cover, collection.sleeveKey()) { onCollection(collection) }
        }
    }
    if (!expanded && (count < tracks.size || (onCollection != null && collections.size > PREVIEW_COLLECTIONS))) item { TextButton(onClick = onExpand) { Text(stringResource(R.string.unified_more_cloud)) } }
}

/** A catalog ID identifies a recording across collections. Matching titles alone do not. */
internal fun mergeSearchRecordings(
    collections: List<CloudTrack>,
    favorites: List<CloudTrack>,
): List<CloudTrack> = (collections.asSequence() + favorites.asSequence()).distinctBy { it.id }.toList()

internal fun List<CloudTrack>.searchPicks() =
    asSequence()
        .filter { it.available }
        .take(CHAT_SELECTION_LIMIT)
        .map { it.song() }
        .toList()

@Composable
internal fun CloudSearchStatus(
    state: CloudLibraryState,
    favorites: Boolean,
    status: CloudLibrarySearchResult,
    empty: Boolean,
    retry: () -> Unit,
    reload: () -> Unit,
) {
    val waiting = state.playlistsLoading || (!favorites && state.albumsLoading)
    PersonalSearchStatus(status, waiting, retry)
    if (state.playlistsError != null || (!favorites && state.albumsError != null)) {
        OnlineLibraryNotice(stringResource(R.string.unified_partial_cloud)) { TextButton(onClick = reload) { Text(stringResource(R.string.online_search_retry)) } }
    } else if (!waiting && !status.loading && empty) {
        SearchEmpty(stringResource(R.string.unified_empty_cloud))
    }
}

internal fun combinedSearchStatus(
    first: CloudLibrarySearchResult?,
    second: CloudLibrarySearchResult?,
): CloudLibrarySearchResult {
    val status = second ?: first ?: return CloudLibrarySearchResult(loading = false)
    return status.copy(
        loading = first?.loading == true || second?.loading == true,
        failedOffsets = status.failedOffsets.putAll(first?.failedOffsets.orEmpty()),
        tracksLimited = first?.tracksLimited == true || second?.tracksLimited == true,
    )
}

internal fun Song.searchSubtitle(includeArtist: Boolean = true) = listOfNotNull(artist.takeIf { includeArtist && it.isNotBlank() }, album.takeIf(String::isNotBlank), releaseYear?.toString()).joinToString(" · ")

@Composable
internal fun SearchGroupHeading(title: String) {
    Text(title, Modifier.fillMaxWidth().padding(vertical = 12.dp).semantics { heading() }, style = MaterialTheme.typography.titleMedium)
}

@Composable
internal fun SearchEmpty(title: String) {
    Text(title, Modifier.padding(vertical = 8.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun SearchCollectionRow(
    title: String,
    artist: String,
    cover: String?,
    sleeveKey: String,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clickable(onClick = onClick)
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Cover(cover, title, Modifier.size(44.dp), sleeveKey = sleeveKey)
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(artist, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
