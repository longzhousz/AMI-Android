package com.longzhousz.ami

import androidx.annotation.MainThread
import com.longzhousz.ami.core.CloudLibraryState
import com.longzhousz.ami.core.CloudPlaylist
import com.longzhousz.ami.core.CloudTrack
import com.longzhousz.ami.core.ErrorCode
import com.longzhousz.ami.core.OnlineAlbumOrder
import com.longzhousz.ami.core.Song
import com.longzhousz.ami.core.withAlbumOrder
import com.longzhousz.ami.core.withAlbums
import com.longzhousz.ami.core.withPlaylists
import com.longzhousz.ami.data.AppDiagnostics
import com.longzhousz.ami.data.ExperienceChatCode
import com.longzhousz.ami.data.LibraryRepository
import com.longzhousz.ami.data.NeteaseLoginExpired
import com.longzhousz.ami.data.NeteasePlaylistEdit
import com.longzhousz.ami.data.OnlineQueueSelection
import com.longzhousz.ami.data.StaleOnlineAccount
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

internal enum class OnlinePlaySubmission(
    val code: String,
) {
    Submitted("online_play_submitted"),
    LoginRequired("online_login_required"),
    StaleAccount(ONLINE_STALE_ACCOUNT),
    PlayerUnavailable(ExperienceChatCode.TOOL_FAILED),
}

class OnlineStateHolder internal constructor(
    private val repository: LibraryRepository,
    private val scope: CoroutineScope,
    private val playback: PlaybackStateHolder,
    private val message: (String?) -> Unit,
) {
    val cloud = repository.cloud
    private val player get() = playback.player
    private var cloudPlayJob: kotlinx.coroutines.Job? = null
    private var playlistsJob: kotlinx.coroutines.Job? = null
    private var albumsJob: kotlinx.coroutines.Job? = null
    private var likesJob: kotlinx.coroutines.Job? = null
    private var likesSession = -1L
    private val _onlineLibrary = MutableStateFlow(CloudLibraryState(session = cloud.likes.value.session))
    val onlineLibrary = _onlineLibrary.asStateFlow()
    private val mutableAlbumOrder =
        MutableStateFlow(if (repository.prefs.getBoolean("onlineAlbumsRandom", false)) OnlineAlbumOrder.Random else OnlineAlbumOrder.Default)
    internal val albumOrder = mutableAlbumOrder.asStateFlow()
    private val _discovering = MutableStateFlow(false)
    val discovering = _discovering.asStateFlow()

    init {
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            cloud.playlistChanges.collect(::applyPlaylistEdit)
        }
    }

    private fun applyPlaylistEdit(edit: NeteasePlaylistEdit) {
        if (!cloud.isAgentAccountCurrent(edit.session) || _onlineLibrary.value.session != edit.session) return
        if (!_onlineLibrary.value.playlistsLoaded) {
            if (playlistsJob?.isActive == true) {
                playlistsJob?.cancel()
                playlistsJob = null
                refreshOnlinePlaylists()
            }
            return
        }
        playlistsJob?.cancel()
        playlistsJob = null
        _onlineLibrary.update { state ->
            val rows = state.createdPlaylists
            val existing = rows.firstOrNull { it.id == edit.playlist.id }
            val edited =
                if (edit.deleted) {
                    rows.filterNot { it.id == edit.playlist.id }
                } else {
                    val result =
                        (existing ?: CloudPlaylist(edit.playlist.id, "", null, 0, "created")).let {
                            it.copy(title = edit.playlist.name, count = edit.playlist.count, playlistRevision = it.playlistRevision + 1)
                        }
                    if (existing == null) listOf(result) + rows else rows.map { if (it.id == result.id) result else it }
                }
            state.copy(
                createdPlaylists = edited,
                library = state.library.copy(collections = state.library.collections.filterNot { it.kind == "created" } + edited),
                refreshing = state.albumsLoading,
                playlistsLoading = false,
            )
        }
    }

    fun cancelCloudPreparation() {
        cloudPlayJob?.cancel()
        _discovering.value = false
    }

    fun resetOnlineLibrary() {
        playlistsJob?.cancel()
        albumsJob?.cancel()
        cloud.clearPages()
        _onlineLibrary.value = CloudLibraryState(session = cloud.likes.value.session)
    }

    fun refreshOnlineLibrary() {
        if (!cloud.configured.value) return
        refreshCloudLikes(force = true)
        refreshOnlinePlaylists()
        refreshOnlineAlbums()
    }

    @MainThread
    internal fun onNeteaseLogin() {
        cancelCloudPreparation()
        player.removeCloudSongs()
        resetOnlineLibrary()
        refreshOnlineLibrary()
    }

    /** The liked playlist arrives with this page, so a failed album request must not block it. */
    fun refreshOnlinePlaylists() {
        val session = cloud.likes.value.session
        if (_onlineLibrary.value.session != session) resetOnlineLibrary()
        if (!cloud.configured.value || playlistsJob?.isActive == true) return
        playlistsJob =
            scope.launch {
                _onlineLibrary.update {
                    it.copy(
                        refreshing = true,
                        playlistsLoading = true,
                        playlistsError = null,
                        error = if (it.albumsError != null) "曲库暂时无法刷新" else null,
                    )
                }
                try {
                    cloud.refreshCatalog()
                    val playlists = cloud.playlists()
                    ensureActive()
                    if (cloud.likes.value.session != session) return@launch
                    _onlineLibrary.update { current ->
                        current.withPlaylists(playlists).copy(
                            refreshing = current.albumsLoading,
                            playlistsLoading = false,
                            error = if (current.albumsError != null) "曲库暂时无法刷新" else null,
                        )
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    if (cloud.likes.value.session != session) return@launch
                    AppDiagnostics.errors.record(ErrorCode.ONLINE_LIBRARY, failure)
                    _onlineLibrary.update { current ->
                        current.copy(
                            refreshing = current.albumsLoading,
                            playlistsLoading = false,
                            playlistsError = "歌单暂时无法刷新",
                            error = "曲库暂时无法刷新",
                        )
                    }
                }
            }
    }

    /** Signing out also stops account-owned playback and drops its queue metadata. */
    fun disconnectCloud() {
        cancelCloudPreparation()
        resetOnlineLibrary()
        player.removeCloudSongs()
        scope.launch {
            try {
                cloud.disconnect()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                AppDiagnostics.errors.record(ErrorCode.ONLINE_LIBRARY, failure)
                message("退出登录未完成，请重试")
            }
        }
    }

    internal fun selectAlbumOrder(order: OnlineAlbumOrder) {
        if (albumOrder.value != order) {
            repository.prefs
                .edit()
                .putBoolean("onlineAlbumsRandom", order == OnlineAlbumOrder.Random)
                .apply()
            mutableAlbumOrder.value = order
        }
        _onlineLibrary.update { it.withAlbumOrder(order) }
        if (order == OnlineAlbumOrder.Random) loadOnlineAlbums(reshuffle = false)
    }

    fun refreshOnlineAlbums() = loadOnlineAlbums(reshuffle = true)

    private fun loadOnlineAlbums(reshuffle: Boolean) {
        val session = cloud.likes.value.session
        if (_onlineLibrary.value.session != session) resetOnlineLibrary()
        if (!cloud.configured.value || albumsJob?.isActive == true) return
        if (reshuffle && albumOrder.value == OnlineAlbumOrder.Random) {
            _onlineLibrary.update { it.withAlbumOrder(OnlineAlbumOrder.Random) }
        }
        albumsJob =
            scope.launch {
                _onlineLibrary.update {
                    it.copy(
                        refreshing = true,
                        albumsLoading = true,
                        albumsError = null,
                        error = if (it.playlistsError != null) "曲库暂时无法刷新" else null,
                    )
                }
                try {
                    cloud.refreshCatalog()
                    val albums = cloud.albums()
                    ensureActive()
                    if (cloud.likes.value.session != session) return@launch
                    _onlineLibrary.update { current ->
                        current.withAlbums(albums, albumOrder.value).copy(
                            refreshing = current.playlistsLoading,
                            albumsLoading = false,
                            error = if (current.playlistsError != null) "曲库暂时无法刷新" else null,
                        )
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    if (cloud.likes.value.session != session) return@launch
                    AppDiagnostics.errors.record(ErrorCode.ONLINE_LIBRARY, failure)
                    _onlineLibrary.update { current ->
                        current.copy(
                            refreshing = current.playlistsLoading,
                            albumsLoading = false,
                            albumsError = "专辑暂时无法刷新",
                            error = "曲库暂时无法刷新",
                        )
                    }
                }
            }
    }

    fun playCloud(
        tracks: List<CloudTrack>,
        index: Int,
    ) {
        if (tracks.getOrNull(index)?.available != true) {
            message("当前账号暂时无法播放这首歌，请检查歌曲权限")
            return
        }
        launchCloudPlayback(tracks, index)
    }

    /** Submit a prepared selection to the controller while its authorization still holds. */
    @MainThread
    internal fun submitCloud(
        selection: OnlineQueueSelection,
        session: Long,
    ): OnlinePlaySubmission =
        try {
            cloud.withAgentAccount(session) {
                if (!scope.isActive || !player.canStartPlayback()) {
                    OnlinePlaySubmission.PlayerUnavailable
                } else {
                    cancelCloudPreparation()
                    if (playPrepared(selection)) OnlinePlaySubmission.Submitted else OnlinePlaySubmission.PlayerUnavailable
                }
            }
        } catch (_: StaleOnlineAccount) {
            OnlinePlaySubmission.StaleAccount
        } catch (_: NeteaseLoginExpired) {
            OnlinePlaySubmission.LoginRequired
        }

    private fun launchCloudPlayback(
        tracks: List<CloudTrack>,
        index: Int,
    ) {
        val session =
            cloud.likes.value.session
                .takeIf { cloud.direct }
        cancelCloudPreparation()
        cloudPlayJob =
            scope.launch {
                try {
                    val selection = cloud.preparePlayback(tracks, index, session = session)
                    ensureActive()
                    playPrepared(selection)
                } catch (
                    cancelled: CancellationException,
                ) {
                    throw cancelled
                } catch (_: StaleOnlineAccount) {
                    // The account transition invalidated this queue before it reached the player.
                } catch (failure: Exception) {
                    AppDiagnostics.errors.record(ErrorCode.ONLINE_QUEUE, failure)
                    message("在线队列暂时无法保存，请稍后重试")
                }
            }
    }

    fun discover(
        kind: String,
        onReady: () -> Unit,
    ) {
        if (kind !in setOf("fm", "daily") || !cloud.configured.value) return
        val session =
            cloud.likes.value.session
                .takeIf { cloud.direct }
        cancelCloudPreparation()
        _discovering.value = true
        cloudPlayJob =
            scope.launch {
                try {
                    val tracks = cloud.discovery(kind)
                    check(tracks.isNotEmpty()) { "暂时没有可播放的推荐歌曲" }
                    ensureActive()
                    val selection =
                        cloud.preparePlayback(
                            tracks,
                            0,
                            if (kind == "fm") {
                                java.util.UUID
                                    .randomUUID()
                                    .toString()
                            } else {
                                null
                            },
                            session = session,
                        )
                    ensureActive()
                    if (!playPrepared(selection)) return@launch
                    check(withTimeoutOrNull(5000) { observeDiscovery(selection) } != null)
                    ensureActive()
                    onReady()
                } catch (
                    cancelled: CancellationException,
                ) {
                    throw cancelled
                } catch (_: StaleOnlineAccount) {
                    // An account change invalidated the recommendation before submission.
                } catch (
                    failure: Exception,
                ) {
                    AppDiagnostics.errors.record(ErrorCode.ONLINE_DISCOVERY, failure)
                    message("推荐暂时无法播放，请稍后重试")
                } finally {
                    if (currentCoroutineContext().isActive) _discovering.value = false
                }
            }
    }

    private fun playPrepared(selection: OnlineQueueSelection): Boolean =
        playback.tryAction("player.play") {
            player.play(selection)
            repository.prefs
                .edit()
                .putBoolean("phoneFollowing", false)
                .apply()
            true
        }

    private suspend fun observeDiscovery(selection: OnlineQueueSelection): Boolean =
        combine(player.state, cloud.playbackQueue) { playback, adopted ->
            playback.id == selection.queue.songs[selection.index].id && playback.currentIndex == selection.index &&
                adopted != null && adopted.origin == selection.queue.origin && adopted.tracks == selection.queue.tracks
        }.first { it }

    fun refreshCloudLikes(force: Boolean = false) {
        if (!cloud.direct || !cloud.configured.value || (cloud.likes.value.ready && !force)) return
        val session = cloud.likes.value.session
        if (likesJob?.isActive == true && likesSession == session) return
        likesJob?.cancel()
        likesSession = session
        likesJob =
            scope.launch {
                try {
                    cloud.refreshLikes(force)
                } catch (
                    cancelled: CancellationException,
                ) {
                    throw cancelled
                } catch (
                    expired: com.longzhousz.ami.data.NeteaseLoginExpired,
                ) {
                    if (cloud.likes.value.session == session) message(expired.message)
                } catch (
                    failure: Exception,
                ) {
                    AppDiagnostics.errors.record(ErrorCode.ONLINE_FAVORITES, failure)
                    if (cloud.likes.value.session == session) message("红心状态暂时无法同步，请下拉刷新后重试")
                }
            }
    }

    private fun changeCloudLike(block: suspend () -> Unit) {
        val session = cloud.likes.value.session
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                block()
                if (_onlineLibrary.value.loaded && _onlineLibrary.value.library.liked == null &&
                    cloud.likes.value.ids
                        .isNotEmpty() &&
                    cloud.likes.value.pending
                        .isEmpty()
                ) {
                    refreshOnlineLibrary()
                }
            } catch (
                cancelled: CancellationException,
            ) {
                throw cancelled
            } catch (
                expired: com.longzhousz.ami.data.NeteaseLoginExpired,
            ) {
                if (cloud.likes.value.session == session) message(expired.message)
            } catch (
                failure: Exception,
            ) {
                AppDiagnostics.errors.record(ErrorCode.ONLINE_FAVORITES, failure)
                if (cloud.likes.value.session == session) message("红心未能确认同步，请刷新后重试")
            }
        }
    }

    fun favorite(song: Song) = changeCloudLike { cloud.toggleLike(song) }

    fun favoriteCloud(track: CloudTrack) = changeCloudLike { cloud.toggleLike(track) }
}
