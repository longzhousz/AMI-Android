package com.longzhousz.ami.data

import com.longzhousz.ami.core.CloudTrack
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

internal const val ONLINE_QUEUE_TRACK_LIMIT = 1000

/** The public media item carries a process-local token. The account key stays inside AMI. */
internal data class OnlineQueueOrigin(
    val token: String,
    val radio: String?,
)

internal class OnlineQueueOwner(
    val account: String?,
    val session: Long = 0L,
) {
    val token = UUID.randomUUID().toString()

    @Volatile var active: Boolean = true
        private set

    fun revoke() {
        active = false
    }
}

/** The service shares this immutable metadata among position-only checkpoints. */
internal class OnlineQueue(
    val owner: OnlineQueueOwner,
    val radio: String?,
    val tracks: List<CloudTrack>,
) {
    val origin = OnlineQueueOrigin(owner.token, radio)
    val songs = tracks.map { it.song() }

    fun encode(): ByteArray {
        require(tracks.size in 1..ONLINE_QUEUE_TRACK_LIMIT)
        val rows = JSONArray()
        tracks.forEach { track ->
            rows.put(
                JSONObject()
                    .put("id", track.id)
                    .put("originalId", track.originalId)
                    .put("title", track.title)
                    .put("artist", track.artist)
                    .put("album", track.album)
                    .put("duration", track.duration)
                    .put("cover", track.cover)
                    .put("available", track.available)
                    .put("primaryArtistId", track.primaryArtistId)
                    .put("primaryArtistName", track.primaryArtistName)
                    .put("albumId", track.albumId)
                    .put("releaseYear", track.releaseYear),
            )
        }
        val saved =
            JSONObject()
                .put("tracks", rows)
                .put("radio", radio)
                .put("account", owner.account)
                .put("radioAccount", owner.account.takeIf { radio != null })
        return saved.toString().toByteArray(Charsets.UTF_8).also {
            require(it.size <= ONLINE_QUEUE_BYTE_LIMIT) { "播放队列过大，请减少载入的曲目" }
        }
    }
}

internal data class OnlineQueueSelection(
    val queue: OnlineQueue,
    val index: Int,
)
