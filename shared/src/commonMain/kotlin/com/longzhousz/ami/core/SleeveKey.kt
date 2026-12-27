package com.longzhousz.ami.core

// These keys select artwork geometry; display names, image cache keys and library IDs stay independent.
private val albumNumber = Regex("[1-9][0-9]{0,19}")

private fun neteaseAlbumSleeveKey(
    id: String?,
    title: String,
): String? {
    if (id != null && albumNumber.matches(id)) return "netease-album:$id"
    val name = normalizedAlbumText(title)
    return if (name.isEmpty() || name == "未知专辑") null else "netease-album-name:$name"
}

fun Album.sleeveKey(): String = "local-album:$key"

fun Song.sleeveKey(): String =
    if (isCloudSong()) {
        neteaseAlbumSleeveKey(albumId, album) ?: "recording:$id"
    } else {
        "local-album:${localAlbumKey()}"
    }

fun CloudTrack.sleeveKey(): String = neteaseAlbumSleeveKey(albumId, album) ?: "recording:netease:$id"

fun CloudPlaylist.sleeveKey(): String =
    if (kind == "album") {
        neteaseAlbumSleeveKey(id, title) ?: "netease-collection:$key"
    } else {
        "netease-collection:$key"
    }
