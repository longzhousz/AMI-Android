package com.longzhousz.ami.playback

import android.content.ComponentName
import android.content.Context
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.longzhousz.ami.AmiApplication
import com.longzhousz.ami.core.Song
import com.longzhousz.ami.core.isCloudSong
import com.longzhousz.ami.data.ONLINE_QUEUE_TRACK_LIMIT
import com.longzhousz.ami.data.OnlineQueueOrigin
import com.longzhousz.ami.data.OnlineQueueSelection
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class PlayMode(
    val label: String,
    val repeat: Int,
    val shuffle: Boolean = false,
) {
    Loop("列表循环", Player.REPEAT_MODE_ALL),
    One("单曲循环", Player.REPEAT_MODE_ONE),
    Shuffle("随机播放", Player.REPEAT_MODE_ALL, true),
    ;

    companion object {
        fun from(
            shuffle: Boolean,
            repeat: Int,
        ): PlayMode =
            when {
                repeat == Player.REPEAT_MODE_ONE -> One
                shuffle -> Shuffle
                repeat == Player.REPEAT_MODE_ALL -> Loop
                else -> Loop
            }
    }
}

data class PlaybackState(
    val connected: Boolean = false,
    val id: String? = null,
    val playing: Boolean = false,
    val position: Long = 0,
    val duration: Long = 0,
    val buffering: Boolean = false,
    val shuffle: Boolean = false,
    val repeat: Int = Player.REPEAT_MODE_ALL,
    val queue: List<String> = emptyList(),
    val error: String? = null,
    val advancing: Boolean = false,
    val nextId: String? = null,
    val currentIndex: Int? = null,
    val queueRevision: Long = 0L,
)

/** Media3 destinations are final indices. Removing an earlier row shifts the current item left. */
internal fun PlaybackState.playNextDestination(index: Int): Int? {
    val current = currentIndex ?: return null
    if (!connected || shuffle || repeat != Player.REPEAT_MODE_ALL || current !in queue.indices || index !in queue.indices || index == current) return null
    if (current == queue.lastIndex && index == 0) return index
    return if (index < current) current else current + 1
}

class PlayerConnection(
    private val context: Context,
) {
    private val _state = MutableStateFlow(PlaybackState())
    val state = _state.asStateFlow()
    private val future = MediaController.Builder(context, SessionToken(context, ComponentName(context, PlaybackService::class.java))).buildAsync()
    private var controller: MediaController? = null
    private val cloud get() = (context.applicationContext as AmiApplication).repository.cloud
    private var queue: List<String> = emptyList()
    private var queueItems: List<MediaItem> = emptyList()
    internal var mediaRevision = 0L
        private set
    internal var mediaSelectionRevision = 0L
        private set
    private var queueRevision = 0L
    private val listener =
        object : Player.Listener {
            override fun onMediaItemTransition(
                mediaItem: MediaItem?,
                reason: Int,
            ) {
                // Media3 may report an auto transition when the service confirms an edit before
                // the playing item. The controller already published its new index in that case.
                val sameOccurrence =
                    reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO &&
                        mediaItem?.mediaId == state.value.id && controller?.currentMediaItemIndex == state.value.currentIndex
                if (reason != Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT && !sameOccurrence) mediaSelectionRevision++
            }

            override fun onEvents(
                player: Player,
                events: Player.Events,
            ) {
                if (events.contains(Player.EVENT_MEDIA_ITEM_TRANSITION)) mediaRevision++
                update(events.contains(Player.EVENT_TIMELINE_CHANGED))
            }
        }

    init {
        future.addListener({
            runCatching {
                controller = future.get().also { it.addListener(listener) }
                update(true)
            }.onFailure { _state.value = state.value.copy(error = "无法连接播放服务，请重启应用") }
        }, ContextCompat.getMainExecutor(context))
    }

    private fun refreshQueue(controller: MediaController) {
        val size = controller.mediaItemCount
        // Source updates (duration, buffering) also invalidate the timeline. Retain both lists
        // when the playlist is unchanged, but keep checking metadata for same-ID replacements.
        if (size == queueItems.size && queueItems.indices.all { controller.getMediaItemAt(it).matchesQueueItem(queueItems[it]) }) return
        val items = List(size) { controller.getMediaItemAt(it) }
        if (size != queue.size || queue.indices.any { items[it].mediaId != queue[it] }) queue = items.map { it.mediaId }
        queueItems = items
        queueRevision++
    }

    private fun update(updateQueue: Boolean = false) {
        val c = controller ?: return
        if (updateQueue) refreshQueue(c)
        val recovering = c.currentMediaItem?.mediaId?.let { cloud.recoveringAudio == it } == true
        val playRequested = c.playWhenReady && c.playbackState != Player.STATE_ENDED && (c.playerError == null || recovering)
        _state.value =
            PlaybackState(
                true,
                c.currentMediaItem?.mediaId,
                playRequested,
                c.currentPosition.coerceAtLeast(0),
                c.duration.coerceAtLeast(0),
                c.playbackState == Player.STATE_BUFFERING || recovering,
                c.shuffleModeEnabled,
                c.repeatMode,
                queue,
                c.playerError?.takeUnless { recovering }?.let {
                    if (c.currentMediaItem?.mediaId?.startsWith("netease:") == true) {
                        cloud.playbackFailure?.takeIf { it.first == c.currentMediaItem?.mediaId }?.second ?: "网易云播放失败（${it.errorCode}），请重试"
                    } else {
                        "无法播放此音频（${it.errorCodeName}），请检查文件授权或格式"
                    }
                },
                advancing = c.isPlaying,
                nextId = c.nextMediaItemIndex.takeIf { it >= 0 }?.let { c.getMediaItemAt(it).mediaId },
                currentIndex = c.currentMediaItemIndex.takeIf { it in queue.indices },
                queueRevision = queueRevision,
            )
    }

    fun play(
        songs: List<Song>,
        index: Int = 0,
    ) = playQueue(songs, index, null)

    internal fun playFromLyric(
        song: Song,
        positionMs: Long,
    ) {
        // Media3 positions for clipped CUE items are relative to the track, as are their lyrics.
        playQueue(listOf(song), 0, null, initialPositionMs = positionMs)
    }

    internal fun play(selection: OnlineQueueSelection) = playQueue(selection.queue.songs, selection.index, null, selection.queue.origin)

    internal fun playScene(
        songs: List<Song>,
        origin: OnlineQueueOrigin?,
    ) {
        check(canStartShuffle())
        playQueue(songs, 0, PlayMode.Loop, origin)
    }

    internal fun canStartPlayback(): Boolean =
        controller?.let {
            it.isConnected && it.isCommandAvailable(Player.COMMAND_CHANGE_MEDIA_ITEMS) &&
                it.isCommandAvailable(Player.COMMAND_PREPARE) &&
                it.isCommandAvailable(Player.COMMAND_PLAY_PAUSE)
        } == true

    internal fun canStartShuffle(): Boolean =
        controller?.let {
            canStartPlayback() &&
                it.isCommandAvailable(Player.COMMAND_SET_SHUFFLE_MODE) &&
                it.isCommandAvailable(Player.COMMAND_SET_REPEAT_MODE)
        } == true

    internal fun shuffle(
        songs: List<Song>,
        index: Int,
    ) = playQueue(songs, index, requestedMode = PlayMode.Shuffle)

    private fun playQueue(
        songs: List<Song>,
        index: Int,
        requestedMode: PlayMode?,
        preparedOrigin: OnlineQueueOrigin? = null,
        initialPositionMs: Long = 0L,
    ) {
        val c = controller ?: error("播放服务正在连接，请稍后再试")
        check(canStartPlayback())
        require(songs.isNotEmpty() && index in songs.indices)
        require(songs.count(Song::isCloudSong) <= ONLINE_QUEUE_TRACK_LIMIT)
        val origin = preparedOrigin ?: cloud.activeQueue?.origin
        val items = songs.map { playerItem(it, origin) }
        val sameQueue =
            preparedOrigin?.radio == null && c.playbackState != Player.STATE_IDLE && c.playerError == null &&
                c.isCommandAvailable(Player.COMMAND_GET_TIMELINE) &&
                c.isCommandAvailable(Player.COMMAND_SEEK_TO_MEDIA_ITEM) &&
                c.mediaItemCount == items.size &&
                items.indices.all { c.getMediaItemAt(it).matchesQueueItem(items[it]) }
        if (sameQueue) {
            // Preserve the native queue and its prepared media when choosing another track after auto-advance.
            c.seekTo(index, initialPositionMs)
        } else {
            c.setMediaItems(items, index, initialPositionMs)
            c.prepare()
        }
        if (requestedMode != null) mode(requestedMode)
        c.play()
    }

    private fun playerItem(
        song: Song,
        origin: OnlineQueueOrigin?,
    ): MediaItem =
        if (song.isCloudSong()) {
            check(origin != null && cloud.canSubmitQueue(origin))
            song.onlineMediaItem(origin)
        } else {
            song.mediaItem()
        }

    fun toggle() {
        controller?.let {
            if (it.playWhenReady && it.playbackState != Player.STATE_ENDED && it.playerError == null) it.pause() else resume()
        }
    }

    fun pause() {
        controller?.pause()
    }

    fun resume() {
        controller?.let {
            if (it.playbackState == Player.STATE_ENDED) it.seekToDefaultPosition()
            if (it.playbackState == Player.STATE_IDLE) it.prepare()
            it.play()
        }
    }

    fun next() {
        controller?.seekToNextMediaItem()
    }

    fun previous() {
        controller?.let { if (it.currentPosition > 3000) it.seekTo(0) else it.seekToPreviousMediaItem() }
    }

    fun seek(ms: Long) {
        controller?.seekTo(ms.coerceAtLeast(0))
    }

    internal fun positionForReplay(id: String): Long? = seekableController(id)?.currentPosition

    internal fun replay(
        id: String,
        position: Long,
    ): Boolean {
        val c = seekableController(id) ?: return false
        if (position < 0 || position >= c.duration) return false
        c.seekTo(position)
        return true
    }

    private fun seekableController(id: String): MediaController? =
        controller?.takeIf {
            it.currentMediaItem?.mediaId == id && it.playerError == null && it.isCurrentMediaItemSeekable &&
                it.duration > 0 && it.isCommandAvailable(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM)
        }

    // Only player events publish structural state. Visible progress/lyrics read the controller's
    // locally interpolated clock; advancing time must not rebuild the queue or the library UI.
    fun currentPosition(expectedId: String? = state.value.id): Long =
        controller?.let {
            if (it.currentMediaItem?.mediaId == expectedId) it.currentPosition.coerceAtLeast(0) else 0L
        } ?: state.value.position.takeIf { state.value.id == expectedId } ?: 0L

    fun mode(mode: PlayMode) {
        controller?.let {
            it.repeatMode = mode.repeat
            it.shuffleModeEnabled = mode.shuffle
        }
    }

    fun jump(index: Int) {
        controller?.let {
            it.seekTo(index, 0)
            it.play()
        }
    }

    fun remove(id: String) {
        controller?.let { c -> (c.mediaItemCount - 1 downTo 0).filter { c.getMediaItemAt(it).mediaId == id }.forEach { c.removeMediaItem(it) } }
    }

    internal fun removeQueueItem(index: Int) {
        val current = editableQueue(index)
        current.removeMediaItem(index)
        // The controller updates its timeline synchronously, but onEvents is dispatched later.
        // Publish the edit before the caller records an undo against the new revision.
        update(updateQueue = true)
    }

    internal fun moveQueueItem(
        index: Int,
        destination: Int,
    ) {
        val current = editableQueue(index)
        require(destination in 0 until current.mediaItemCount)
        if (index == destination) return
        val before = queueRevision
        current.moveMediaItem(index, destination)
        refreshQueue(current)
        // Moving one copy of the same media item past another changes their occurrences
        // even when all the media IDs and metadata in the resulting list are identical.
        if (queueRevision == before) queueRevision++
        update()
    }

    private fun editableQueue(index: Int): MediaController {
        val current = checkNotNull(controller)
        check(current.isCommandAvailable(Player.COMMAND_CHANGE_MEDIA_ITEMS))
        require(index in 0 until current.mediaItemCount)
        return current
    }

    internal fun queueMatches(ids: List<String>): Boolean {
        val current = controller ?: return false
        return current.isCommandAvailable(Player.COMMAND_GET_TIMELINE) && current.mediaItemCount == ids.size &&
            ids.indices.all { current.getMediaItemAt(it).mediaId == ids[it] }
    }

    /** Signing out must not leave an old account's stream in the session queue. */
    fun removeCloudSongs() {
        controller?.let { c ->
            if (c.currentMediaItem?.mediaId?.startsWith("netease:") == true) c.pause()
            (c.mediaItemCount - 1 downTo 0)
                .filter { c.getMediaItemAt(it).mediaId.startsWith("netease:") }
                .forEach { c.removeMediaItem(it) }
        }
    }

    fun stop() {
        controller?.let {
            it.pause()
            it.seekTo(0)
        }
    }

    internal fun add(
        songs: List<Song>,
        index: Int,
        preparedOrigin: OnlineQueueOrigin? = null,
    ) {
        val c = controller ?: error("播放服务正在连接，请稍后再试")
        check(c.isCommandAvailable(Player.COMMAND_CHANGE_MEDIA_ITEMS))
        require(songs.isNotEmpty() && index in 0..c.mediaItemCount)
        val added = songs.count(Song::isCloudSong)
        if (added > 0) {
            val present = (0 until c.mediaItemCount).count { c.getMediaItemAt(it).mediaId.startsWith("netease:") }
            require(present + added <= ONLINE_QUEUE_TRACK_LIMIT)
        }
        val origin = preparedOrigin ?: cloud.activeQueue?.origin
        c.addMediaItems(index, songs.map { playerItem(it, origin) })
        update(updateQueue = true)
    }

    fun clear() {
        val c = controller ?: error("播放服务正在连接，请稍后再试")
        check(c.isCommandAvailable(Player.COMMAND_CHANGE_MEDIA_ITEMS))
        c.clearMediaItems()
    }

    fun reorder(ids: List<String>) {
        val c = controller ?: error("播放服务正在连接，请稍后再试")
        check(c.isCommandAvailable(Player.COMMAND_CHANGE_MEDIA_ITEMS))
        val items = (0 until c.mediaItemCount).map { c.getMediaItemAt(it) }
        require(ids.size == items.size)
        val occurrences = items.withIndex().groupBy { it.value.mediaId }.mapValues { (_, matches) -> ArrayDeque(matches) }
        val reordered = ids.map { requireNotNull(occurrences[it]?.removeFirstOrNull()) }
        val playing = c.playWhenReady
        val index = reordered.indexOfFirst { it.index == c.currentMediaItemIndex }.coerceAtLeast(0)
        val position = c.currentPosition
        c.setMediaItems(reordered.map { it.value }, index, position)
        c.prepare()
        if (playing) c.play()
    }

    fun release() {
        controller?.removeListener(listener)
        MediaController.releaseFuture(future)
    }
}

private fun MediaItem.matchesQueueItem(other: MediaItem): Boolean {
    if (this === other) return true
    val item = if (adoptedQueueOrigin() != null) buildUpon().setTag(null).build() else this
    val comparison = if (other.adoptedQueueOrigin() != null) other.buildUpon().setTag(null).build() else other
    if (item != comparison) return false
    // Compare the listening identifiers separately from MediaItem equality.
    val extras = mediaMetadata.extras ?: return other.mediaMetadata.extras == null
    val otherExtras = other.mediaMetadata.extras ?: return false
    val keys = extras.keySet()
    return keys == otherExtras.keySet() && keys.all { extras.getString(it) == otherExtras.getString(it) }
}
