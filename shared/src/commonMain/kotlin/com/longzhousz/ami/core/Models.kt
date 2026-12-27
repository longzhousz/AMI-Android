package com.longzhousz.ami.core

import kotlin.time.Clock

data class Song(
    val id: String,
    val uri: String,
    val sourceUri: String = uri,
    val folder: String,
    val title: String,
    val artist: String = "未知艺人",
    val album: String = "未知专辑",
    val albumArtist: String = "",
    val track: Int = 0,
    val disc: Int = 1,
    val duration: Long = 0,
    val format: String = "",
    val cover: String? = null,
    val lyrics: String = "",
    val start: Long = 0,
    val end: Long? = null,
    val order: Int? = null,
    val favorite: Boolean = false,
    val importedAt: Long = Clock.System.now().toEpochMilliseconds(),
    val neteaseId: String? = null,
    val lyricTranslation: String = "",
    val lyricsSource: String = "",
    val manualLyrics: Boolean = false,
    val lyricsAvailable: Boolean? = null,
    val lyricsVersion: String = "",
    val primaryArtistId: String? = null,
    val primaryArtistName: String? = null,
    val albumId: String? = null,
    val releaseYear: Int? = null,
) {
    val hasLyrics: Boolean get() = lyricsAvailable ?: lyrics.isNotBlank()
}

data class Album(
    val key: String,
    val title: String,
    val artist: String,
    val songs: List<Song>,
) {
    val cover get() = songs.firstNotNullOfOrNull { it.cover }
    val duration get() = songs.sumOf { it.duration }
}

internal expect fun albumTitleComparator(): Comparator<String>

private val albumWhitespace = Regex("\\s+")
private val discFolder = Regex("(?i)/((cd|disc|disk)\\s*\\d+)$")

internal fun normalizedAlbumText(value: String): String = value.trim().replace(albumWhitespace, " ").lowercase()

internal fun Song.localAlbumKey(): String {
    val artist = if (albumArtist.isNotBlank()) "artist:${normalizedAlbumText(albumArtist)}" else "folder:${folder.replace(discFolder, "")}"
    return "${normalizedAlbumText(album)}::$artist"
}

fun albumsOf(songs: List<Song>): List<Album> {
    // Imports often deliver adjacent tracks from one folder. Reuse just the last raw key.
    var last: Song? = null
    var groupKey = ""
    val grouped =
        songs.groupBy { song ->
            val before = last
            if (before == null || before.album != song.album || before.albumArtist != song.albumArtist || before.folder != song.folder) {
                groupKey = song.localAlbumKey()
                last = song
            }
            groupKey
        }
    val collator = albumTitleComparator()
    return grouped
        .map { (key, tracks) ->
            val artists = tracks.map { it.albumArtist.ifBlank { it.artist } }.distinct()
            Album(
                key,
                tracks.first().album,
                if (artists.size > 3) "群星" else artists.joinToString("、"),
                tracks.sortedWith(
                    compareBy<Song> { it.order ?: (it.disc * 10000 + if (it.track > 0) it.track else 9999) }
                        .thenBy { it.importedAt }
                        .thenBy { it.id },
                ),
            )
        }.sortedWith { a, b -> collator.compare(a.title, b.title) }
}

/** Reaching the exact end can select another Media3 item. Keep relative jumps in this one. */
fun relativeSeekTarget(
    position: Long,
    duration: Long,
    offset: Long,
): Long? {
    if (duration <= 0 || offset == 0L) return null
    val last = duration - 1
    val current = position.coerceIn(0L, last)
    return current + offset.coerceIn(-current, last - current)
}

fun durationLabel(ms: Long): String {
    val seconds = ms.coerceAtLeast(0) / 1000
    val remainder = seconds % 60
    return if (remainder < 10) "${seconds / 60}:0$remainder" else "${seconds / 60}:$remainder"
}
