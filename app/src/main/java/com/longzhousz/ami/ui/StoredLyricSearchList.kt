package com.longzhousz.ami.ui

import android.database.sqlite.SQLiteException
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.longzhousz.ami.AmiViewModel
import com.longzhousz.ami.R
import com.longzhousz.ami.core.LibrarySnapshot
import com.longzhousz.ami.core.durationLabel
import com.longzhousz.ami.data.StoredLyricCursor
import com.longzhousz.ami.data.StoredLyricHit
import kotlinx.coroutines.ensureActive

internal class StoredSearchState {
    var hits by mutableStateOf<List<StoredLyricHit>>(emptyList())
        private set
    var cursor by mutableStateOf<StoredLyricCursor?>(null)
        private set
    var next by mutableStateOf<StoredLyricCursor?>(null)
        private set
    var loading by mutableStateOf(true)
        private set
    var failed by mutableStateOf(false)
        private set
    var refresh by mutableIntStateOf(0)
        private set

    fun accept(
        page: List<StoredLyricHit>,
        following: StoredLyricCursor?,
    ) {
        hits = hits + page
        next = following
        loading = false
        failed = false
    }

    fun requestNext() {
        if (loading || (next == null && !failed)) return
        loading = true
        failed = false
        cursor = next
        refresh++
    }

    fun fail() {
        failed = true
        loading = false
    }
}

@Composable
internal fun rememberStoredSearchPage(
    model: AmiViewModel,
    query: String,
    favorites: Boolean,
    library: LibrarySnapshot,
): StoredSearchState {
    val state = remember(query, favorites, library) { StoredSearchState() }
    LaunchedEffect(state, state.refresh) {
        if (query.isEmpty()) return@LaunchedEffect
        try {
            val page = model.repository.lyrics.searchStored(query, favorites, state.cursor)
            ensureActive()
            state.accept(page.hits, page.next)
        } catch (failure: SQLiteException) {
            state.fail()
        }
    }
    return state
}

internal fun LazyListScope.lyricMatches(
    state: StoredSearchState,
    library: LibrarySnapshot,
    onSelect: (StoredLyricHit) -> Unit,
) {
    item("lyrics-heading") { SearchGroupHeading(stringResource(R.string.unified_lyrics)) }
    items(state.hits, key = { "line:${it.songId}:${it.lineIndex}" }) { hit ->
        library.songsById[hit.songId]?.let { song ->
            Column(
                Modifier
                    .fillMaxWidth()
                    .clickable { onSelect(hit) }
                    .heightIn(min = 48.dp)
                    .padding(vertical = 6.dp),
            ) {
                Text(hit.text, style = MaterialTheme.typography.bodyMedium)
                Text(listOfNotNull(song.title, song.artist, hit.timeMs?.let(::durationLabel)).joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
    item("lyrics-status") {
        when {
            state.loading -> LinearProgressIndicator()
            state.failed -> TextButton(onClick = state::requestNext) { Text(stringResource(R.string.unified_retry_lyrics)) }
            state.next != null -> TextButton(onClick = state::requestNext) { Text(stringResource(R.string.unified_more_lyrics)) }
            state.hits.isEmpty() -> SearchEmpty(stringResource(R.string.unified_empty_lyrics))
        }
    }
}
