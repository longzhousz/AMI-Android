package com.longzhousz.ami.core

import kotlinx.collections.immutable.PersistentSet
import kotlinx.collections.immutable.persistentSetOf
import java.net.URI
import java.util.Locale

data class CloudConnection(
    val baseUrl: String,
    val token: String,
) {
    companion object {
        fun parse(raw: String): CloudConnection {
            val uri = URI(raw.trim())
            val host = uri.host?.lowercase(Locale.ROOT) ?: error("请粘贴电脑连接端显示的完整连接地址")
            val privateHost =
                host == "localhost" || host == "127.0.0.1" ||
                    run {
                        val parts = host.split('.')
                        val numbers = parts.mapNotNull { it.toIntOrNull() }
                        parts.size == 4 && numbers.size == 4 && parts == numbers.map { it.toString() } && numbers.all { it in 0..255 } &&
                            (numbers[0] == 10 || numbers.take(2) == listOf(192, 168) || (numbers[0] == 172 && numbers[1] in 16..31))
                    }
            require(uri.scheme == "https" || (uri.scheme == "http" && privateHost)) { "连接地址需使用 HTTPS 或可信局域网地址" }
            require(uri.userInfo == null && uri.rawQuery == null && uri.rawPath in listOf("", "/") && uri.port in -1..65535 && uri.port != 0) { "连接地址格式不正确" }
            val token = uri.rawFragment.orEmpty()
            require(token.matches(Regex("[A-Za-z0-9_-]{43}"))) { "连接地址缺少有效连接码，请完整复制" }
            return CloudConnection("${uri.scheme}://${uri.rawAuthority}", token)
        }
    }
}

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

data class CloudLibrary(
    val collections: List<CloudPlaylist> = emptyList(),
    val liked: CloudPlaylist? = null,
)

internal enum class OnlineAlbumOrder(
    val label: String,
) {
    Default("默认"),
    Random("随机"),
}

data class CloudLibraryState(
    val library: CloudLibrary = CloudLibrary(),
    val loaded: Boolean = false,
    val refreshing: Boolean = false,
    val error: String? = null,
    val albums: List<CloudPlaylist> = emptyList(),
    val createdPlaylists: List<CloudPlaylist> = emptyList(),
    val playlistsLoading: Boolean = false,
    val albumsLoading: Boolean = false,
    val playlistsLoaded: Boolean = false,
    val albumsLoaded: Boolean = false,
    val playlistsError: String? = null,
    val albumsError: String? = null,
    val session: Long? = null,
)

/** Publish the playlist page immediately; the album page may still be loading or failed. */
internal fun CloudLibraryState.withPlaylists(playlists: List<CloudPlaylist>): CloudLibraryState {
    val created = playlists.filter { it.kind == "created" }.distinctBy { it.key }
    return copy(
        library =
            library.copy(
                collections = visibleAlbums() + created,
                liked = playlists.firstOrNull { it.kind == "liked" },
            ),
        createdPlaylists = created,
        playlistsLoaded = true,
        playlistsError = null,
        loaded = albumsLoaded,
    )
}

internal fun CloudLibraryState.withAlbums(
    albums: List<CloudPlaylist>,
    order: OnlineAlbumOrder = OnlineAlbumOrder.Default,
): CloudLibraryState {
    val serverOrder = albums.distinctBy { it.key }
    val visible =
        if (order == OnlineAlbumOrder.Random) {
            val previous = visibleAlbums()
            val incoming = serverOrder.associateBy { it.key }
            // Keep the order already shown when the refresh returns the same albums.
            val retained = previous.mapNotNull { incoming[it.key] }
            if (retained.size == serverOrder.size) retained else shuffledShelf(serverOrder, previous)
        } else {
            serverOrder
        }
    return copy(
        library = library.copy(collections = visible + createdPlaylists),
        albums = serverOrder,
        albumsLoaded = true,
        albumsError = null,
        loaded = playlistsLoaded,
    )
}

internal fun CloudLibraryState.withAlbumOrder(order: OnlineAlbumOrder): CloudLibraryState {
    val visible = if (order == OnlineAlbumOrder.Random) shuffledShelf(albums, visibleAlbums()) else albums
    return copy(library = library.copy(collections = visible + createdPlaylists))
}

private fun CloudLibraryState.visibleAlbums() = library.collections.filter { it.kind == "album" }

/** Reorder the shelf only; collection tracks and the playback queue are separate. */
internal fun shuffledShelf(
    cards: List<CloudPlaylist>,
    previous: List<CloudPlaylist>,
): List<CloudPlaylist> {
    val fresh = cards.distinctBy { it.key }.shuffled().toMutableList()
    if (fresh.size > 1 && fresh.first().key == previous.firstOrNull()?.key) {
        java.util.Collections.swap(fresh, 0, kotlin.random.Random.nextInt(1, fresh.size))
    }
    return fresh
}

data class AudioQuality(
    val id: String,
    val level: String?,
    val codec: String,
    val bitrate: Int? = null,
    val cached: Boolean = false,
) {
    val label: String get() {
        val tier =
            when (level) {
                "jyeffect" -> "高清臻音"
                "hires" -> "Hi-Res"
                "lossless" -> "无损"
                "exhigh" -> "极高"
                "higher" -> "较高"
                "standard" -> "标准"
                else -> null
            }
        val format = codec.takeUnless { it.isBlank() || it == "unknown" }?.uppercase(Locale.ROOT)
        val rate = bitrate?.takeIf { it >= 1000 }?.let { "${it / 1000} kbps" }
        return listOfNotNull(tier, format, rate).joinToString(" · ").ifEmpty { "待确认" }
    }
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

data class CloudAlbumSummary(
    val count: Int,
    val duration: Long?,
)

data class CloudTracks(
    val tracks: List<CloudTrack>,
    val nextOffset: Int,
    val more: Boolean,
    val albumSummary: CloudAlbumSummary? = null,
)

data class CloudLikes(
    val ids: PersistentSet<String> = persistentSetOf(),
    val ready: Boolean = false,
    val pending: PersistentSet<String> = persistentSetOf(),
    val session: Long = 0,
)

/** Patch only the cached favorites prefix; the playback queue and other collections keep their order. */
internal fun CloudTracks.withLike(
    track: CloudTrack,
    liked: Boolean,
): CloudTracks {
    val present = tracks.any { it.originalId == track.originalId }
    val next = ((if (liked) listOf(track) else emptyList()) + tracks.filter { it.originalId != track.originalId }).take(20000)
    val offset =
        (
            nextOffset +
                if (liked && !present) {
                    1
                } else if (!liked && present) {
                    -1
                } else {
                    0
                }
        ).coerceIn(0, 20000)
    return CloudTracks(next, offset, more && next.size < 20000)
}

fun Song.isCloudSong() = id.startsWith("netease:") && uri.startsWith("ami-cloud://song/")

/** Only official NetEase CDN URLs returned by the authenticated local bridge reach media loaders. */
fun cloudMediaUrl(
    raw: String,
    artwork: Boolean = false,
): String {
    val uri = URI(raw)
    val host = uri.host?.lowercase(Locale.ROOT) ?: error("网易云音频地址无效")
    require(
        uri.scheme in setOf("https", "http") && uri.userInfo == null && uri.port in setOf(-1, 443) &&
            if (artwork) host.matches(Regex("p[0-9]+\\.music\\.126\\.net")) else host.endsWith(".music.126.net"),
    ) { "网易云媒体地址无效" }
    require(raw.length <= 8192)
    return URI("https://$host${uri.rawPath}${uri.rawQuery?.let { "?$it" }.orEmpty()}").toASCIIString()
}
