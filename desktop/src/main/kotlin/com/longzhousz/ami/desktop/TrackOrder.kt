package com.longzhousz.ami.desktop

import androidx.compose.runtime.*
import com.longzhousz.ami.core.Song
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.Collator
import java.util.Locale

internal enum class TrackField(
    val label: String,
) {
    Title("table.title"),
    Artist("table.artist"),
    Album("table.album"),
    Duration("table.time"),
}

internal data class TrackOrder(
    val field: TrackField,
    val descending: Boolean = false,
) {
    fun apply(songs: List<Song>): List<Song> {
        // Stable ties retain the source order, including multiple occurrences in a playlist.
        val collation = Collator.getInstance(Locale.SIMPLIFIED_CHINESE).apply { strength = Collator.SECONDARY }
        val compare: Comparator<Song> =
            when (field) {
                TrackField.Title -> compareBy(collation) { it.title }
                TrackField.Artist -> compareBy(collation) { it.artist }
                TrackField.Album -> compareBy(collation) { it.album }
                TrackField.Duration -> compareBy { it.duration }
            }
        return songs.sortedWith(if (descending) compare.reversed() else compare)
    }
}

internal fun TrackOrder?.cycle(field: TrackField): TrackOrder? =
    when {
        this?.field != field -> TrackOrder(field)
        !descending -> copy(descending = true)
        else -> null
    }

@Composable
internal fun sortedTracks(
    songs: List<Song>,
    order: TrackOrder?,
): List<Song> {
    if (order == null) return songs
    var view by remember(songs) { mutableStateOf(songs) }
    LaunchedEffect(songs, order) {
        view = withContext(Dispatchers.Default) { order.apply(songs) }
    }
    return view
}
