package com.longzhousz.ami.playback

import android.app.PendingIntent
import android.content.Intent
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.ShuffleOrder.DefaultShuffleOrder
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionError
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.SettableFuture
import com.longzhousz.ami.AmiApplication
import com.longzhousz.ami.MainActivity
import com.longzhousz.ami.core.ListeningCounter
import com.longzhousz.ami.core.ListeningTrack
import com.longzhousz.ami.core.PlaybackSnapshot
import com.longzhousz.ami.core.ShuffleTrack
import com.longzhousz.ami.core.Song
import com.longzhousz.ami.core.balancedShuffle
import com.longzhousz.ami.core.isCloudSong
import com.longzhousz.ami.core.listeningTrack
import com.longzhousz.ami.data.OnlineQueue
import com.longzhousz.ami.data.StaleOnlineAccount
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.ZoneId

fun Song.mediaItem(): MediaItem {
    val extras =
        android.os.Bundle().apply {
            neteaseId?.let { putString("ami.stats.neteaseId", it) }
            primaryArtistId?.let { putString("ami.stats.artistId", it) }
            primaryArtistName?.let { putString("ami.stats.artistName", it) }
            albumId?.let { putString("ami.stats.albumId", it) }
        }
    return MediaItem
        .Builder()
        .setMediaId(id)
        .setUri(uri)
        .setMediaMetadata(
            MediaMetadata
                .Builder()
                .setTitle(title)
                .setArtist(artist)
                .setAlbumTitle(album)
                .setReleaseYear(releaseYear)
                .setAlbumArtist(albumArtist)
                .setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC)
                .setIsPlayable(true)
                .setIsBrowsable(false)
                .setExtras(extras)
                .setDurationMs(duration.takeIf { it > 0 })
                .setArtworkUri(cover?.let { if (it.startsWith("https://")) android.net.Uri.parse(it) else android.net.Uri.fromFile(java.io.File(it)) })
                .build(),
        ).setClippingConfiguration(
            MediaItem.ClippingConfiguration
                .Builder()
                .setStartPositionMs(start)
                .apply { end?.let { setEndPositionMs(it) } }
                .build(),
        ).build()
}

private fun MediaItem.listeningIdentity(): ListeningTrack {
    val meta = mediaMetadata
    return Song(
        id = mediaId,
        uri = "",
        folder = "",
        title = meta.title?.toString().orEmpty(),
        artist = meta.artist?.toString().orEmpty(),
        album = meta.albumTitle?.toString().orEmpty(),
        albumArtist = meta.albumArtist?.toString().orEmpty(),
        cover = meta.artworkUri?.let { if (it.scheme == "file") it.path else it.toString() },
        neteaseId = meta.extras?.getString("ami.stats.neteaseId") ?: mediaId.removePrefix("netease:").takeIf { mediaId.startsWith("netease:") },
        primaryArtistId = meta.extras?.getString("ami.stats.artistId"),
        primaryArtistName = meta.extras?.getString("ami.stats.artistName"),
        albumId = meta.extras?.getString("ami.stats.albumId"),
    ).listeningTrack()
}

class PlaybackService : MediaLibraryService() {
    private val recentRoot = "ami-recent"
    private val repository get() = (application as AmiApplication).repository
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var player: ExoPlayer
    private lateinit var sessionPlayer: FadingPausePlayer
    private var session: MediaLibrarySession? = null
    private var restored = false
    private val restoration = CompletableDeferred<Unit>()
    private var queue: List<String> = emptyList()
    private var playlistTouched = false
    private var onlineQueue: OnlineQueue? = null
    private var shuffledQueue: List<String>? = null
    private var shuffleFirst = -1
    private val recentTracks = ArrayDeque<String>()
    private var positionJob: Job? = null
    private val listening = ListeningCounter()
    private var statsItem: MediaItem? = null
    private var statsTrack: ListeningTrack? = null
    private var statsFlushAt = 0L
    private var cacheRetry: Job? = null
    private var cacheRetryId: String? = null
    private lateinit var radio: RadioQueue
    private val callback =
        object : MediaLibrarySession.Callback {
            override fun onAddMediaItems(
                session: MediaSession,
                controller: MediaSession.ControllerInfo,
                mediaItems: List<MediaItem>,
            ): ListenableFuture<List<MediaItem>> {
                if (controller.uid != applicationInfo.uid) return super.onAddMediaItems(session, controller, mediaItems)
                val verified =
                    mediaItems.map { item ->
                        val origin = item.queueOriginHint() ?: return@map item
                        if (!repository.cloud.canSubmitQueue(origin)) return Futures.immediateFailedFuture(StaleOnlineAccount())
                        item.withQueueOrigin(origin)
                    }
                return super.onAddMediaItems(session, controller, verified)
            }

            @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
            override fun onPlaybackResumption(
                session: MediaSession,
                controller: MediaSession.ControllerInfo,
                isForPlayback: Boolean,
            ): com.google.common.util.concurrent.ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
                val future = SettableFuture.create<MediaSession.MediaItemsWithStartPosition>()
                scope.launch {
                    try {
                        restoration.await()
                        check(player.mediaItemCount > 0) { "没有可恢复的播放队列" }
                        future.set(
                            MediaSession.MediaItemsWithStartPosition(
                                (0 until player.mediaItemCount).map {
                                    player.getMediaItemAt(it)
                                },
                                player.currentMediaItemIndex,
                                player.currentPosition,
                            ),
                        )
                    } catch (e: Exception) {
                        future.setException(e)
                    }
                }
                return future
            }

            override fun onGetLibraryRoot(
                session: MediaLibrarySession,
                browser: MediaSession.ControllerInfo,
                params: LibraryParams?,
            ) = Futures.immediateFuture(
                LibraryResult.ofItem(
                    MediaItem
                        .Builder()
                        .setMediaId(if (params?.isRecent == true) recentRoot else "ami-root")
                        .setMediaMetadata(
                            MediaMetadata
                                .Builder()
                                .setTitle(
                                    "AMI",
                                ).setIsBrowsable(true)
                                .setIsPlayable(false)
                                .setMediaType(MediaMetadata.MEDIA_TYPE_FOLDER_MIXED)
                                .build(),
                        ).build(),
                    params,
                ),
            )

            // The standard recent root exposes one resumable item, not the private collection.
            override fun onGetChildren(
                session: MediaLibrarySession,
                browser: MediaSession.ControllerInfo,
                parentId: String,
                page: Int,
                pageSize: Int,
                params: LibraryParams?,
            ): com.google.common.util.concurrent.ListenableFuture<LibraryResult<com.google.common.collect.ImmutableList<MediaItem>>> {
                if (parentId != recentRoot || page != 0) return Futures.immediateFuture(LibraryResult.ofItemList(emptyList(), params))
                val future = SettableFuture.create<LibraryResult<com.google.common.collect.ImmutableList<MediaItem>>>()
                scope.launch {
                    try {
                        restoration.await()
                        future.set(LibraryResult.ofItemList(listOfNotNull(player.currentMediaItem), params))
                    } catch (e: Exception) {
                        future.setException(e)
                    }
                }
                return future
            }

            override fun onGetItem(
                session: MediaLibrarySession,
                browser: MediaSession.ControllerInfo,
                mediaId: String,
            ) = Futures.immediateFuture(
                player.currentMediaItem?.takeIf { it.mediaId == mediaId }?.let { LibraryResult.ofItem(it, null) }
                    ?: LibraryResult.ofError<MediaItem>(SessionError.ERROR_BAD_VALUE),
            )

            override fun onSubscribe(
                session: MediaLibrarySession,
                browser: MediaSession.ControllerInfo,
                parentId: String,
                params: LibraryParams?,
            ) = Futures.immediateFuture(
                if (parentId == recentRoot || parentId == "ami-root") {
                    LibraryResult.ofVoid(params)
                } else {
                    LibraryResult.ofError<Void>(SessionError.ERROR_BAD_VALUE)
                },
            )
        }

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    override fun onCreate() {
        super.onCreate()
        if (OriginOsMediaHints.isVivo()) setMediaNotificationProvider(OriginOsMediaNotification(this))
        val data = DefaultDataSource.Factory(this)
        val source =
            androidx.media3.datasource.DataSource.Factory {
                var local: android.net.Uri? = null
                var opened = false
                ResolvingDataSource
                    .Factory(data) { spec ->
                        if (spec.uri.scheme != "ami-cloud") {
                            spec
                        } else {
                            // A seek must not splice a newly cached rendition into an existing online source.
                            // A local source keeps its complete file; if it disappears, recovery prepares anew.
                            val uri = local ?: android.net.Uri.parse(repository.cloud.resolve(spec.uri.toString(), allowCache = !opened))
                            if (uri.scheme == "file") local = uri
                            opened = true
                            spec.withUri(uri)
                        }
                    }.createDataSource()
            }
        player =
            ExoPlayer
                .Builder(
                    this,
                    androidx.media3.exoplayer
                        .DefaultRenderersFactory(this)
                        .setEnableAudioFloatOutput(true),
                ).setMediaSourceFactory(DefaultMediaSourceFactory(this).setDataSourceFactory(source))
                .build()
                .apply {
                    setAudioAttributes(
                        AudioAttributes
                            .Builder()
                            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                            .setUsage(C.USAGE_MEDIA)
                            .build(),
                        true,
                    )
                    setHandleAudioBecomingNoisy(true)
                    setWakeMode(C.WAKE_MODE_LOCAL)
                    val mode = PlayMode.from(repository.prefs.getBoolean("shuffle", false), repository.prefs.getInt("repeat", Player.REPEAT_MODE_ALL))
                    repeatMode = mode.repeat
                    shuffleModeEnabled = mode.shuffle
                }
        radio = RadioQueue(repository.cloud, player, scope)
        sessionPlayer = FadingPausePlayer(player, onPlaylistSet = { playlistTouched = true }, onPauseRequested = { checkpoint() })
        val sessionCommands =
            object : ForwardingPlayer(sessionPlayer) {
                override fun clearMediaItems() {
                    // An explicit clear still supersedes recovery when the underlying timeline is empty.
                    playlistTouched = true
                    super.clearMediaItems()
                }
            }
        session =
            MediaLibrarySession
                .Builder(this, sessionCommands, callback)
                .setSessionActivity(
                    PendingIntent.getActivity(
                        this,
                        0,
                        Intent(this, MainActivity::class.java),
                        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                    ),
                ).build()
        player.addAnalyticsListener(
            object : androidx.media3.exoplayer.analytics.AnalyticsListener {
                override fun onAudioInputFormatChanged(
                    eventTime: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime,
                    format: androidx.media3.common.Format,
                    decoderReuseEvaluation: androidx.media3.exoplayer.DecoderReuseEvaluation?,
                ) {
                    android.util.Log.i(
                        "AmiAudio",
                        "input codec=${format.sampleMimeType} sampleRate=${format.sampleRate} channels=${format.channelCount} pcm=${format.pcmEncoding}",
                    )
                }
            },
        )
        player.addListener(
            object : Player.Listener {
                override fun onMediaItemTransition(
                    mediaItem: MediaItem?,
                    reason: Int,
                ) {
                    mediaItem?.mediaId?.let { id ->
                        if (recentTracks.lastOrNull() != id) recentTracks.addLast(id)
                        while (recentTracks.size > 20) recentTracks.removeFirst()
                    }
                    if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO && player.shuffleModeEnabled && player.currentMediaItemIndex == shuffleFirst) {
                        shuffledQueue = null
                    }
                    cacheRetry?.cancel()
                    cacheRetryId = null
                    repository.cloud.recoveringAudio = null
                    repository.cloud.playbackFailure = null
                    updateListening(restart = true)
                    repository.cloud.protectAudio(mediaItem?.mediaId)
                    player.setWakeMode(if (mediaItem?.mediaId?.startsWith("netease:") == true) C.WAKE_MODE_NETWORK else C.WAKE_MODE_LOCAL)
                }

                override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                    val id = player.currentMediaItem?.mediaId ?: return
                    repository.cloud.forgetStream(id)
                    if (repository.cloud.audioQuality.value[id]
                            ?.cached != true || cacheRetryId == id
                    ) {
                        if (id.startsWith("netease:")) {
                            repository.cloud.playbackFailure = id to neteasePlaybackError(error)
                            android.util.Log.w(
                                "AmiAudio",
                                "playback_failed code=${error.errorCode} causes=" +
                                    generateSequence(error as Throwable) { it.cause }.take(12).joinToString(",") { it.javaClass.simpleName },
                            )
                        }
                        repository.cloud.recoveringAudio = null
                        return
                    }
                    cacheRetryId = id
                    repository.cloud.recoveringAudio = id
                    val index = player.currentMediaItemIndex
                    val position = player.currentPosition
                    cacheRetry =
                        scope.launch {
                            repository.cloud.discardCachedAudio(id)
                            if (player.currentMediaItem?.mediaId == id && player.currentMediaItemIndex == index && player.playerError != null) {
                                player.seekTo(index, position)
                                player.prepare()
                            }
                            repository.cloud.recoveringAudio = null
                        }
                }

                override fun onTimelineChanged(
                    timeline: Timeline,
                    reason: Int,
                ) {
                    if (reason == Player.TIMELINE_CHANGE_REASON_PLAYLIST_CHANGED) {
                        playlistTouched = true
                        readTimeline()
                    }
                }

                override fun onEvents(
                    player: Player,
                    events: Player.Events,
                ) {
                    if (player.playerError == null) repository.cloud.playbackFailure = null
                    updateShuffleOrder()
                    updatePreloading()
                    if (restored) radio.update()
                    repository.setPlaybackBusy(player.playbackState == Player.STATE_BUFFERING, player.isLoading)
                    updateListening()
                    if (restored && events.contains(Player.EVENT_MEDIA_ITEM_TRANSITION)) {
                        session?.notifyChildrenChanged(recentRoot, if (player.currentMediaItem == null) 0 else 1, null)
                    }
                    if (events.containsAny(
                            Player.EVENT_TIMELINE_CHANGED,
                            Player.EVENT_POSITION_DISCONTINUITY,
                            Player.EVENT_PLAY_WHEN_READY_CHANGED,
                            Player.EVENT_PLAYBACK_STATE_CHANGED,
                            Player.EVENT_IS_PLAYING_CHANGED,
                            Player.EVENT_REPEAT_MODE_CHANGED,
                            Player.EVENT_SHUFFLE_MODE_ENABLED_CHANGED,
                        )
                    ) {
                        checkpoint()
                    }
                    updatePositionJob()
                }
            },
        )
        repository.prefs
            .edit()
            .remove("sleepAt")
            .apply()
        scope.launch { restoreQueue() }
    }

    private fun readTimeline() {
        val items = (0 until player.mediaItemCount).map(player::getMediaItemAt)
        val ids = items.map { it.mediaId }
        if (ids != queue) queue = ids
        val previousRadio = onlineQueue?.radio
        onlineQueue = items.adoptOnlineQueue(repository.cloud)
        if (onlineQueue?.radio != null && onlineQueue?.radio != previousRadio) {
            player.repeatMode = Player.REPEAT_MODE_OFF
            player.shuffleModeEnabled = false
        }
    }

    private suspend fun restoreQueue() {
        val cloud = repository.cloud
        val checkpointRevision = cloud.queueRecoveryRevision()
        val checkpoint = repository.playback.loadCheckpoint()
        val snapshot = checkpoint.snapshot
        val (local, online) =
            withContext(Dispatchers.IO) {
                repository.db.playbackSongs(snapshot.queue) to cloud.recoverQueue(snapshot.queue, checkpoint.onlinePayload, checkpointRevision)
            }
        // A playlist command applied during disk IO takes precedence, even an explicit clear.
        if (!playlistTouched) {
            val currentOnline = online?.takeIf { cloud.isQueueOriginCurrent(it.origin) }
            val onlineSongs = currentOnline?.songs.orEmpty()
            val (items, location) =
                if (checkpoint.onlinePayload == null) {
                    snapshot.restore(local + onlineSongs)
                } else {
                    snapshot.restore(local, onlineSongs)
                }
            if (items.isNotEmpty()) {
                val media =
                    items.map { song ->
                        if (song.isCloudSong() && currentOnline != null) {
                            song.onlineMediaItem(currentOnline.origin).withQueueOrigin(currentOnline.origin)
                        } else {
                            song.mediaItem()
                        }
                    }
                player.setMediaItems(media, location.first, location.second)
                if (!items[location.first].isCloudSong() && !repository.prefs.getBoolean("phoneFollowing", false)) player.prepare()
            }
            player.repeatMode = snapshot.repeat.coerceIn(Player.REPEAT_MODE_OFF, Player.REPEAT_MODE_ALL)
            player.shuffleModeEnabled = snapshot.shuffle
        }
        if (player.mediaItemCount == 0) readTimeline()
        restored = true
        repository.scope.launch { repository.cloud.maintainAudioCache() }
        checkpoint()
        updatePositionJob()
        restoration.complete(Unit)
        session?.notifyChildrenChanged(recentRoot, if (player.currentMediaItem == null) 0 else 1, null)
    }

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    private fun updateShuffleOrder() {
        if (!player.shuffleModeEnabled) {
            shuffledQueue = null
            return
        }
        if (queue.isEmpty() || shuffledQueue == queue) return
        val tracks =
            (0 until player.mediaItemCount).map { index ->
                val item = player.getMediaItemAt(index)
                val meta = item.mediaMetadata

                fun normalized(value: String) = value.trim().lowercase(java.util.Locale.ROOT)
                val artist =
                    meta.extras?.getString("ami.stats.artistId")?.let { "id:$it" }
                        ?: normalized(meta.extras?.getString("ami.stats.artistName") ?: meta.artist?.toString().orEmpty())
                val album =
                    meta.extras?.getString("ami.stats.albumId")?.let { "id:$it" }
                        ?: normalized(meta.albumTitle?.toString().orEmpty()).takeIf { it.isNotEmpty() }?.let { "$artist:$it" }.orEmpty()
                ShuffleTrack(item.mediaId, artist, album)
            }
        val order = balancedShuffle(tracks, player.currentMediaItemIndex, recentTracks.toList())
        shuffledQueue = queue
        shuffleFirst = order.first()
        player.setShuffleOrder(DefaultShuffleOrder(order, kotlin.random.Random.nextLong()))
    }

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    private fun updatePreloading() {
        // Native preloading gives the current song priority. Grow just the one next item's
        // memory buffer near the end; reuse the existing ten-second checkpoint, no new timer.
        val remaining = player.duration.takeIf { it > 0 }?.minus(player.currentPosition)
        val target =
            if (player.isPlaying && player.hasNextMediaItem() && player.repeatMode != Player.REPEAT_MODE_ONE) {
                if (remaining != null && remaining <= 40_000) 5_000_000L else 2_000_000L
            } else {
                C.TIME_UNSET
            }
        if (player.preloadConfiguration.targetPreloadDurationUs != target) {
            player.preloadConfiguration = ExoPlayer.PreloadConfiguration(target)
        }
    }

    private fun updatePositionJob() {
        if (!restored || !player.isPlaying) {
            positionJob?.cancel()
            positionJob = null
            return
        }
        if (positionJob?.isActive == true) return
        positionJob =
            scope.launch {
                while (player.isPlaying) {
                    delay(10_000)
                    if (player.isPlaying) {
                        updateListening()
                        updatePreloading()
                        checkpoint()
                    }
                }
            }
    }

    private fun checkpoint() {
        if (!restored) return
        val position = if (queue.isEmpty() || player.playbackState == Player.STATE_ENDED) 0 else player.currentPosition.coerceAtLeast(0)
        repository.playback.publish(
            PlaybackSnapshot(queue, player.currentMediaItemIndex.coerceAtLeast(0), position, player.repeatMode, player.shuffleModeEnabled),
            onlineQueue,
        )
    }

    private fun updateListening(restart: Boolean = false) {
        val item = player.currentMediaItem
        if (statsItem !== item) {
            statsItem = item
            statsTrack = item?.listeningIdentity()
        }
        val elapsed = android.os.SystemClock.elapsedRealtime()
        repository.listeningStats.sample(statsTrack, player.isPlaying, elapsed, System.currentTimeMillis(), ZoneId.systemDefault())
        if (restart || !player.isPlaying || elapsed - statsFlushAt >= 10_000) {
            statsFlushAt = elapsed
            repository.listeningStats.flushAsync()
        }
        val id = player.currentMediaItem?.mediaId
        val duration = player.duration.takeIf { it > 0 } ?: player.currentMediaItem?.mediaMetadata?.durationMs ?: 0
        listening.update(id, duration, player.isPlaying, android.os.SystemClock.elapsedRealtime(), restart)?.let { qualified ->
            repository.scope.launch { repository.cloud.recordListen(qualified) }
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession? = session

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    override fun onDestroy() {
        repository.listeningStats.sample(null, false, android.os.SystemClock.elapsedRealtime(), System.currentTimeMillis(), ZoneId.systemDefault())
        repository.listeningStats.flushAsync()
        listening.update(null, 0, false, android.os.SystemClock.elapsedRealtime())?.let { id -> repository.scope.launch { repository.cloud.recordListen(id) } }
        repository.cloud.protectAudio(null)
        repository.cloud.recoveringAudio = null
        repository.setPlaybackBusy(false)
        checkpoint()
        restored = false
        restoration.cancel()
        scope.cancel()
        session?.release()
        sessionPlayer.release()
        super.onDestroy()
    }
}
