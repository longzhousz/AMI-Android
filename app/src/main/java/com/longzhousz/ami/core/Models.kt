package com.longzhousz.ami.core

import java.security.MessageDigest
import java.text.Collator
import java.util.Locale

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
    val importedAt: Long = System.currentTimeMillis(),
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

private val albumWhitespace = Regex("\\s+")
private val discFolder = Regex("(?i)/((cd|disc|disk)\\s*\\d+)$")

fun albumsOf(songs: List<Song>): List<Album> {
    fun norm(s: String) = s.trim().replace(albumWhitespace, " ").lowercase(Locale.ROOT)

    // Imports often deliver adjacent tracks from one folder. Reuse just the last raw key.
    var last: Song? = null
    var groupKey = ""
    val grouped =
        songs.groupBy { song ->
            val before = last
            if (before == null || before.album != song.album || before.albumArtist != song.albumArtist || before.folder != song.folder) {
                val artist = if (song.albumArtist.isNotBlank()) "artist:${norm(song.albumArtist)}" else "folder:${song.folder.replace(discFolder, "")}"
                groupKey = "${norm(song.album)}::$artist"
                last = song
            }
            groupKey
        }
    val collator = Collator.getInstance(Locale.CHINA)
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

fun digest(value: String): String = digest(value.toByteArray(Charsets.UTF_8))

fun digest(value: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(value).toHexString()

/** Reaching the exact end can select another Media3 item. Keep relative jumps in this one. */
internal fun relativeSeekTarget(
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
