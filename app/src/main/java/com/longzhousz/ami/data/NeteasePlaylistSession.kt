package com.longzhousz.ami.data

import com.longzhousz.ami.core.harness.MusicCandidate
import com.longzhousz.ami.core.harness.PlaylistChange
import com.longzhousz.ami.core.harness.PlaylistDetails
import com.longzhousz.ami.core.harness.PlaylistSummary
import com.longzhousz.ami.core.neteaseId
import org.json.JSONArray
import org.json.JSONObject

internal data class NeteasePlaylistSnapshot(
    val summary: PlaylistSummary,
    val trackIds: List<String>,
)

/** A single authenticated account and first-party transport for one playlist operation. */
internal class NeteasePlaylistSession(
    private val owner: String,
    val accountKey: String,
    private val request: suspend (String, JSONObject) -> JSONObject,
    private val list: suspend () -> JSONObject,
    private val tracks: suspend (List<String>) -> List<MusicCandidate>,
    private val authorize: () -> Unit,
) {
    suspend fun summaries(requireComplete: Boolean = false): List<PlaylistSummary> {
        val rows = listedPlaylists(requireComplete)
        return (0 until rows.length()).mapNotNull { index ->
            rows.getJSONObject(index).takeIf { it.getBoolean("writable") }?.let {
                PlaylistSummary(neteaseId(it.getString("id")), it.getString("title"), it.getInt("count"))
            }
        }
    }

    suspend fun confirmsAbsent(id: String): Boolean {
        val requestedId = neteaseId(id)
        val rows = listedPlaylists(requireComplete = true)
        return (0 until rows.length()).none { rows.getJSONObject(it).getString("id") == requestedId }
    }

    private suspend fun listedPlaylists(requireComplete: Boolean): JSONArray {
        val response = checked { list() }
        if (requireComplete) check(!response.getBoolean("more"))
        return response.getJSONArray("playlists")
    }

    suspend fun snapshot(id: String): NeteasePlaylistSnapshot? {
        val requestedId = neteaseId(id)
        val row =
            try {
                post("v6/playlist/detail", JSONObject().put("id", requestedId).put("n", 0).put("s", 0)).getJSONObject("playlist")
            } catch (failure: NeteaseRequestRejected) {
                if (failure.code == 404) return null
                throw failure
            }
        if (!owned(row, requestedId)) return null
        val trackRows = row.getJSONArray("trackIds")
        require(trackRows.length() <= MAX_PLAYLIST_SIZE)
        val trackIds = (0 until trackRows.length()).map { neteaseId(trackRows.getJSONObject(it).optString("id")) }
        val count = row.getInt("trackCount")
        check(count == trackIds.size)
        return NeteasePlaylistSnapshot(PlaylistSummary(requestedId, row.getString("name").take(200), count), trackIds)
    }

    private fun owned(
        row: JSONObject,
        requestedId: String,
    ): Boolean =
        row.optString("id") == requestedId && row.optJSONObject("creator")?.optString("userId") == owner &&
            (!row.has("userId") || row.optString("userId") == owner) && row.optInt("specialType", -1) == 0 && !row.optBoolean("subscribed")

    suspend fun details(snapshot: NeteasePlaylistSnapshot): PlaylistDetails = PlaylistDetails(snapshot.summary, checked { tracks(snapshot.trackIds.take(VISIBLE_TRACKS)) }, snapshot.trackIds)

    suspend fun createStaging(marker: String): String? {
        val response = post("playlist/create", JSONObject().put("name", marker).put("type", "NORMAL").put("privacy", "10"))
        val id = response.optJSONObject("playlist")?.optString("id") ?: response.optString("id")
        return id.takeIf(NETEASE_ID::matches)
    }

    suspend fun submit(change: PlaylistChange.Existing) {
        val id = neteaseId(change.id)
        when (change) {
            is PlaylistChange.Rename -> post("playlist/update/name", JSONObject().put("id", id).put("name", change.name))
            is PlaylistChange.Add -> submitTrackMutation(id, "add", listOf(change.trackId))
            is PlaylistChange.Remove -> submitTrackMutation(id, "del", listOf(change.trackId))
            is PlaylistChange.Reorder -> submitTrackMutation(id, "update", change.trackIds)
            is PlaylistChange.Delete -> post("playlist/remove", JSONObject().put("ids", "[$id]"))
        }
    }

    private suspend fun submitTrackMutation(
        id: String,
        operation: String,
        ids: List<String>,
    ) {
        val payload = JSONObject().put("pid", id).put("op", operation).put("trackIds", JSONArray(ids.map(::neteaseId)).toString())
        if (operation != "update") payload.put("imme", "true")
        post("playlist/manipulate/tracks", payload)
    }

    private suspend fun post(
        path: String,
        data: JSONObject,
    ): JSONObject = checked { request(path, data) }

    private suspend fun <T> checked(block: suspend () -> T): T {
        authorize()
        return block().also { authorize() }
    }

    private companion object {
        const val VISIBLE_TRACKS = 50
        const val MAX_PLAYLIST_SIZE = 20000
    }
}

internal val NETEASE_ID = Regex("[1-9][0-9]{0,19}")
