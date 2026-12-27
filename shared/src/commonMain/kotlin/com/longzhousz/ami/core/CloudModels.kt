package com.longzhousz.ami.core

import kotlinx.collections.immutable.PersistentSet
import kotlinx.collections.immutable.persistentSetOf

data class CloudPlaylist(
    val id: String,
    val title: String,
    val cover: String?,
    val count: Int,
    val kind: String = "",
    val artist: String = "",
    val playlistRevision: Long = 0,
) {
    val key get() = "$kind:$id"
}

data class CloudTrack(
    val id: String,
    val originalId: String,
    val title: String,
    val artist: String,
    val album: String,
    val duration: Long,
    val cover: String?,
    val available: Boolean,
    val primaryArtistId: String? = null,
    val primaryArtistName: String? = null,
    val albumId: String? = null,
    val releaseYear: Int? = null,
) {
    fun song() =
        Song(
            id = "netease:$id",
            uri = "ami-cloud://song/$id",
            folder = "netease-online",
            title = title,
            artist = artist,
            album = album,
            duration = duration,
            cover = cover,
            format = "网易云 · 在线",
            neteaseId = originalId,
            lyricsAvailable = true,
            lyricsVersion = "cloud:$id",
            primaryArtistId = primaryArtistId,
            primaryArtistName = primaryArtistName,
            albumId = albumId,
            releaseYear = releaseYear,
        )
}

data class CloudLikes(
    val ids: PersistentSet<String> = persistentSetOf(),
    val ready: Boolean = false,
    val pending: PersistentSet<String> = persistentSetOf(),
    val session: Long = 0,
)

fun Song.isCloudSong() = id.startsWith("netease:") && uri.startsWith("ami-cloud://song/")
