package com.longzhousz.ami.desktop

import com.longzhousz.ami.core.*
import com.longzhousz.ami.core.scenes.*
import kotlinx.coroutines.*
import java.io.File

/** Names may be reused after deletion. Resolve albums and playlists by their stable local keys. */
internal class DesktopSources(
    private val data: LibrarySnapshot,
) {
    private val titles by lazy { data.playlistIds.entries.associate { (title, id) -> id to title } }
    private val albums by lazy { albumsOf(data.songs).associateBy { digest(it.key) } }

    fun albums(): Collection<Album> = albums.values

    fun description(source: SceneSourceRef): String = if (source.kind == SceneSourceKind.ALBUM) source.title + " " + albums[source.id]?.artist.orEmpty() else source.title

    fun list(): List<SceneSourceRef> =
        buildList {
            add(SceneSourceRef(SceneSource.LOCAL, SceneSourceKind.FAVORITES, "favorites", desktopText("buttons.favorites")))
            for ((id, name) in titles) add(SceneSourceRef(SceneSource.LOCAL, SceneSourceKind.PLAYLIST, id, name))
            val counts = albums.values.groupingBy { it.title }.eachCount()
            for ((id, album) in albums) {
                val name = if (counts.getValue(album.title) > 1) "${album.title} · ${album.artist}" else album.title
                add(SceneSourceRef(SceneSource.LOCAL, SceneSourceKind.ALBUM, id, name))
            }
        }

    fun songs(source: SceneSourceRef): List<Song> =
        when (source.kind) {
            SceneSourceKind.FAVORITES -> {
                require(source.id == "favorites")
                data.songs.filter { it.id in data.favorites }
            }

            SceneSourceKind.ALBUM -> {
                checkNotNull(albums[source.id]).songs
            }

            SceneSourceKind.PLAYLIST -> {
                val title = checkNotNull(titles[source.id])
                checkNotNull(data.playlists[title]).mapNotNull { id -> data.positions[id]?.let(data.songs::getOrNull) }
            }
        }
}

// Desktop song IDs identify paths or CUE track numbers. Also bind fixed picks to their recording metadata.
internal fun Song.sceneRef(): SceneTrackRef {
    val recording = listOf(title, artist, album, start.toString(), duration.toString()).joinToString("") { "${it.length}:$it" }
    return SceneTrackRef(SceneSource.LOCAL, id + "." + digest(recording))
}

internal fun Song.readable(): Boolean {
    if (neteaseId != null || id.startsWith("netease:")) return false
    val file = File(uri)
    return file.isAbsolute && file.isFile && file.canRead()
}

internal fun LibrarySnapshot.sameSources(other: LibrarySnapshot): Boolean =
    songs === other.songs && positions === other.positions && playlists === other.playlists &&
        playlistIds === other.playlistIds && favorites === other.favorites

internal fun LibrarySnapshot.recording(ref: SceneTrackRef): Song? = positions[ref.id.substringBefore('.')]?.let(songs::getOrNull)?.takeIf { it.sceneRef() == ref }

internal class DesktopSceneGateway(
    private val library: () -> LibrarySnapshot,
    private val start: (List<Song>, () -> Boolean) -> Boolean,
) : SceneGateway {
    override suspend fun isAvailable(source: SceneSourceRef): Boolean = source.source == SceneSource.LOCAL && source.owner == null

    override suspend fun sources(source: SceneSource): List<SceneSourceRef> {
        if (source != SceneSource.LOCAL) return emptyList()
        val snapshot = library()
        return withContext(Dispatchers.Default) { snapshot.sceneSources.list() }
    }

    override suspend fun tracks(source: SceneSourceRef): List<SceneTrack> {
        require(isAvailable(source))
        val snapshot = library()
        val rows =
            withContext(Dispatchers.IO) {
                val context = currentCoroutineContext()
                snapshot.sceneSources.songs(source).mapNotNull { song ->
                    context.ensureActive()
                    if (song.duration <= 0 || !song.readable()) null else SceneTrack(song.sceneRef(), song.title, song.artist, song.album, song.duration)
                }
            }
        check(snapshot.sameSources(library()))
        return rows
    }

    override suspend fun play(
        tracks: List<SceneTrackRef>,
        guard: () -> Boolean,
    ): Boolean {
        if (tracks.isEmpty() || !guard()) return false
        val snapshot = library()
        val songs =
            withContext(Dispatchers.IO) {
                tracks.map { ref ->
                    ensureActive()
                    snapshot.recording(ref)?.takeIf { it.readable() } ?: return@withContext null
                }
            } ?: return false
        if (!guard() || !snapshot.sameSources(library())) return false
        return start(songs, guard)
    }
}
