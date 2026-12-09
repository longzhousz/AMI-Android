package com.longzhousz.ami.playback

import android.os.Bundle
import androidx.media3.common.MediaItem
import com.longzhousz.ami.core.CloudTrack
import com.longzhousz.ami.core.Song
import com.longzhousz.ami.data.CloudMusic
import com.longzhousz.ami.data.OnlineQueue
import com.longzhousz.ami.data.OnlineQueueOrigin

private const val ORIGIN = "ami.queue.origin"
private const val RADIO = "ami.queue.radio"

internal fun Song.onlineMediaItem(origin: OnlineQueueOrigin): MediaItem {
    val item = mediaItem()
    val extras =
        Bundle(item.mediaMetadata.extras).apply {
            putString(ORIGIN, origin.token)
            putString(RADIO, origin.radio)
        }
    return item
        .buildUpon()
        .setMediaMetadata(
            item.mediaMetadata
                .buildUpon()
                .setExtras(extras)
                .build(),
        ).build()
}

internal fun MediaItem.queueOriginHint(): OnlineQueueOrigin? =
    mediaMetadata.extras?.let { extras ->
        extras.getString(ORIGIN)?.let { OnlineQueueOrigin(it, extras.getString(RADIO)) }
    }

// LocalConfiguration.tag is process-local. Only the service stamps a trusted item.
internal fun MediaItem.withQueueOrigin(origin: OnlineQueueOrigin): MediaItem = buildUpon().setTag(origin).build()

internal fun MediaItem.adoptedQueueOrigin(): OnlineQueueOrigin? = localConfiguration?.tag as? OnlineQueueOrigin

internal fun List<MediaItem>.adoptOnlineQueue(cloud: CloudMusic): OnlineQueue? {
    val tagged =
        mapNotNull { item ->
            val origin = item.adoptedQueueOrigin() ?: return@mapNotNull null
            item.cloudQueueTrack()?.let { origin to it }
        }
    val origin = tagged.firstOrNull { cloud.isQueueOriginCurrent(it.first) }?.first ?: return cloud.adoptQueue(null, emptyList())
    val owned = tagged.filter { it.first.token == origin.token }
    val radio = origin.radio.takeIf { owned.all { (source, _) -> source.radio == origin.radio } }
    return cloud.adoptQueue(origin.copy(radio = radio), owned.map { it.second })
}

private fun MediaItem.cloudQueueTrack(): CloudTrack? {
    if (!mediaId.startsWith("netease:")) return null
    val metadata = mediaMetadata
    val originalId = metadata.extras?.getString("ami.stats.neteaseId") ?: return null
    return CloudTrack(
        id = mediaId.removePrefix("netease:"),
        originalId = originalId,
        title = metadata.title?.toString().orEmpty(),
        artist = metadata.artist?.toString().orEmpty(),
        album = metadata.albumTitle?.toString().orEmpty(),
        duration = metadata.durationMs ?: 0,
        cover = metadata.artworkUri?.toString(),
        available = true,
        primaryArtistId = metadata.extras?.getString("ami.stats.artistId"),
        primaryArtistName = metadata.extras?.getString("ami.stats.artistName"),
        albumId = metadata.extras?.getString("ami.stats.albumId"),
        releaseYear = metadata.releaseYear,
    )
}
