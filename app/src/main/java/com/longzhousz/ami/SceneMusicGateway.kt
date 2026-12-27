package com.longzhousz.ami

import com.longzhousz.ami.core.CloudPlaylist
import com.longzhousz.ami.core.CloudTrack
import com.longzhousz.ami.core.LibrarySnapshot
import com.longzhousz.ami.core.Song
import com.longzhousz.ami.core.digest
import com.longzhousz.ami.core.scenes.SceneGateway
import com.longzhousz.ami.core.scenes.SceneSource
import com.longzhousz.ami.core.scenes.SceneSourceKind
import com.longzhousz.ami.core.scenes.SceneSourceRef
import com.longzhousz.ami.core.scenes.SceneTrack
import com.longzhousz.ami.core.scenes.SceneTrackRef
import com.longzhousz.ami.data.LOCAL_HARNESS_SOURCE
import com.longzhousz.ami.data.LocalMediaAccess
import com.longzhousz.ami.data.NETEASE_HARNESS_SOURCE
import com.longzhousz.ami.data.ONLINE_QUEUE_TRACK_LIMIT
import com.longzhousz.ami.data.OnlineQueue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal class SceneMusicGateway(
    private val model: AmiViewModel,
) : SceneGateway {
    private val repository get() = model.repository
    private val cloud get() = model.cloud

    private fun visible(source: SceneSource): Boolean {
        val layout = model.experiences.state.value
        if (!layout.ready) return false
        return when (source) {
            SceneSource.LOCAL -> layout.layout.showsSource("local")
            SceneSource.NETEASE -> layout.layout.showsSource("netease") && cloud.direct && cloud.configured.value
        }
    }

    private suspend fun library(): LibrarySnapshot {
        repository.load()
        repository.loading.first { !it }
        return repository.library.value
    }

    override suspend fun sources(source: SceneSource): List<SceneSourceRef> =
        withContext(Dispatchers.IO) {
            if (!visible(source)) return@withContext emptyList()
            val session = cloud.likes.value.session
            val sources =
                when (source) {
                    SceneSource.LOCAL -> localSources()
                    SceneSource.NETEASE -> onlineSources(session)
                }
            sources.takeIf { visible(source) && (source == SceneSource.LOCAL || cloud.isAgentAccountCurrent(session)) }.orEmpty()
        }

    private suspend fun localSources(): List<SceneSourceRef> {
        val local = library()
        val access = LocalMediaAccess(repository.context)
        val albumNames = local.albums.groupingBy { it.title }.eachCount()
        val context = currentCoroutineContext()
        return buildList {
            add(SceneSourceRef(SceneSource.LOCAL, SceneSourceKind.FAVORITES, "favorites", "本地收藏"))
            for (album in local.albums) {
                context.ensureActive()
                if (album.songs.any(access::canRead)) {
                    val title = if (albumNames.getValue(album.title) > 1) "${album.title} · ${album.artist}" else album.title
                    add(SceneSourceRef(SceneSource.LOCAL, SceneSourceKind.ALBUM, digest(album.key), title))
                }
            }
            repository.localPlaylists.summaries().forEach { add(SceneSourceRef(SceneSource.LOCAL, SceneSourceKind.PLAYLIST, it.id, it.name)) }
        }
    }

    private suspend fun onlineSources(session: Long): List<SceneSourceRef> {
        val owner = cloud.sceneOwner(session)
        val playlists = cloud.playlists(session, fullCatalog = true)
        val albums = cloud.albums(session, fullCatalog = true)
        val albumNames = albums.groupingBy { it.title }.eachCount()
        return buildList {
            playlists.forEach {
                val kind = if (it.kind == "liked") SceneSourceKind.FAVORITES else SceneSourceKind.PLAYLIST
                add(SceneSourceRef(SceneSource.NETEASE, kind, it.id, it.title, owner))
            }
            albums.forEach {
                val title = if (albumNames.getValue(it.title) > 1 && it.artist.isNotBlank()) "${it.title} · ${it.artist}" else it.title
                add(SceneSourceRef(SceneSource.NETEASE, SceneSourceKind.ALBUM, it.id, title, owner))
            }
        }
    }

    override suspend fun isAvailable(source: SceneSourceRef): Boolean {
        if (!visible(source.source)) return false
        return when (source.source) {
            SceneSource.LOCAL -> source.owner == null
            SceneSource.NETEASE -> source.owner != null && source.owner == cloud.sceneOwner(cloud.likes.value.session)
        }
    }

    suspend fun selectedRef(track: ChatSelectedTrack): SceneTrackRef? =
        when (track.source) {
            LOCAL_HARNESS_SOURCE -> {
                SceneTrackRef(SceneSource.LOCAL, track.songId).takeIf { visible(it.source) && cloud.likes.value.session == track.accountSession }
            }

            NETEASE_HARNESS_SOURCE -> {
                if (visible(SceneSource.NETEASE) && cloud.isAgentAccountCurrent(track.accountSession)) {
                    SceneTrackRef(SceneSource.NETEASE, track.songId.removePrefix("netease:"), cloud.sceneOwner(track.accountSession))
                } else {
                    null
                }
            }

            else -> {
                null
            }
        }

    override suspend fun tracks(source: SceneSourceRef): List<SceneTrack> =
        withContext(Dispatchers.IO) {
            check(isAvailable(source)) { "音乐来源已变化" }
            val tracks =
                when (source.source) {
                    SceneSource.LOCAL -> localTracks(source)
                    SceneSource.NETEASE -> onlineTracks(source)
                }
            check(isAvailable(source)) { "音乐来源已变化" }
            tracks
        }

    private suspend fun localTracks(source: SceneSourceRef): List<SceneTrack> {
        val songs =
            when (source.kind) {
                SceneSourceKind.FAVORITES -> {
                    require(source.id == "favorites")
                    library().songs.filter(Song::favorite)
                }

                SceneSourceKind.ALBUM -> {
                    checkNotNull(library().albums.firstOrNull { digest(it.key) == source.id }) { "专辑已移除" }.songs
                }

                SceneSourceKind.PLAYLIST -> {
                    checkNotNull(repository.localPlaylists.songs(source.id)) { "歌单已移除" }
                }
            }
        val access = LocalMediaAccess(repository.context)
        val context = currentCoroutineContext()
        return songs.mapNotNull {
            context.ensureActive()
            if (!access.canRead(it)) return@mapNotNull null
            SceneTrack(SceneTrackRef(SceneSource.LOCAL, it.id), it.title, it.artist, it.album, it.duration)
        }
    }

    private suspend fun onlineTracks(source: SceneSourceRef): List<SceneTrack> {
        val session = cloud.likes.value.session
        check(source.owner == cloud.sceneOwner(session))
        val kind = if (source.kind == SceneSourceKind.ALBUM) "album" else "playlist"
        val collection = CloudPlaylist(source.id, source.title, null, 0, kind)
        return buildList {
            cloud.scanCollectionTracks(collection, source.kind == SceneSourceKind.FAVORITES, 0, session) { page ->
                check(visible(source.source)) { "音乐来源已隐藏" }
                page.tracks.filter { it.available }.forEach {
                    add(SceneTrack(SceneTrackRef(SceneSource.NETEASE, it.id, source.owner), it.title, it.artist, it.album, it.duration))
                }
                true
            }
            cloud.requireAgentAccount(session)
        }
    }

    override suspend fun play(
        tracks: List<SceneTrackRef>,
        guard: () -> Boolean,
    ): Boolean =
        withContext(Dispatchers.IO) {
            if (tracks.size !in 1..ONLINE_QUEUE_TRACK_LIMIT || tracks.any { !visible(it.source) } || !guard()) return@withContext false
            val local = tracks.filter { it.source == SceneSource.LOCAL }
            val netease = tracks.filter { it.source == SceneSource.NETEASE }
            val locals = prepareLocal(local) ?: return@withContext false
            val session = cloud.likes.value.session
            val online = if (netease.isEmpty()) null else prepareOnline(netease, session) ?: return@withContext false
            val cloudSongs = online?.songs.orEmpty().associateBy(Song::id)
            val songs =
                tracks.map { ref ->
                    when (ref.source) {
                        SceneSource.LOCAL -> locals.getValue(ref)
                        SceneSource.NETEASE -> cloudSongs.getValue("netease:${ref.id}")
                    }
                }
            currentCoroutineContext().ensureActive()
            val submitted =
                withContext(Dispatchers.Main.immediate) {
                    val submit = { commit(songs, locals.values, online, tracks, guard) }
                    if (online == null) submit() else cloud.withAgentAccount(session, submit)
                }
            submitted && awaitQueue(songs.map(Song::id), online)
        }

    private suspend fun awaitQueue(
        ids: List<String>,
        online: OnlineQueue?,
    ): Boolean =
        withTimeoutOrNull(5_000) {
            val onlineIds = online?.tracks?.map(CloudTrack::id)
            combine(model.player.state, cloud.playbackQueue) { state, adopted ->
                state.queue == ids && state.currentIndex == 0 && state.playing &&
                    adopted?.owner === online?.owner && adopted?.origin == online?.origin &&
                    adopted?.tracks?.map(CloudTrack::id) == onlineIds
            }.first { it }
        } == true

    private fun prepareLocal(refs: List<SceneTrackRef>): Map<SceneTrackRef, Song>? {
        val songs = repository.db.playbackSongs(refs.map(SceneTrackRef::id))
        val access = LocalMediaAccess(repository.context)
        if (songs.any { !access.canRead(it) } ||
            songs
                .asSequence()
                .map(Song::uri)
                .distinct()
                .any { !access.canOpen(it) }
        ) {
            return null
        }
        return songs.associateBy { SceneTrackRef(SceneSource.LOCAL, it.id) }.takeIf { it.keys.containsAll(refs) }
    }

    private suspend fun prepareOnline(
        refs: List<SceneTrackRef>,
        session: Long,
    ): OnlineQueue? {
        val owner = cloud.sceneOwner(session)
        if (refs.any { it.owner != owner }) return null
        val rows = cloud.sceneTracks(refs.map(SceneTrackRef::id).distinct(), session).associateBy { it.id }
        val ordered = refs.map { rows[it.id]?.takeIf { row -> row.available } ?: return null }
        if (!cloud.verifyAgentTrack(ordered.first(), session)) return null
        return cloud.prepareQueue(ordered, session = session)
    }

    private fun commit(
        songs: List<Song>,
        locals: Collection<Song>,
        online: OnlineQueue?,
        refs: List<SceneTrackRef>,
        guard: () -> Boolean,
    ): Boolean {
        val grants = LocalMediaAccess(repository.context).submissionGrantCheck()
        if (!guard() || !model.player.canStartShuffle() || refs.any { !visible(it.source) } || !locals.all(grants)) return false
        return model.playback.tryAction("player.play") {
            model.online.cancelCloudPreparation()
            model.player.playScene(songs, online?.origin)
            repository.prefs
                .edit()
                .putBoolean("phoneFollowing", false)
                .apply()
            true
        }
    }
}
