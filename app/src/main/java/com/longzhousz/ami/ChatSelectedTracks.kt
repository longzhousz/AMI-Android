package com.longzhousz.ami

import com.longzhousz.ami.core.CloudTrack
import com.longzhousz.ami.core.Song
import com.longzhousz.ami.core.harness.HarnessObject
import com.longzhousz.ami.core.harness.MusicCandidate
import com.longzhousz.ami.core.harness.MusicOperations
import com.longzhousz.ami.core.isCloudSong
import com.longzhousz.ami.data.LOCAL_HARNESS_SOURCE
import com.longzhousz.ami.data.NETEASE_HARNESS_SOURCE
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

internal const val CHAT_SELECTION_LIMIT = 50
private const val SELECTION_METADATA_WIDTH = 64

internal enum class ChatTrackAddResult { ADDED, ALREADY_ADDED, LIMIT_REACHED, UNAVAILABLE }

internal data class ChatSelectedTrack(
    val accountSession: Long,
    val songId: String,
    val title: String,
    val artist: String,
    val album: String,
    val source: String,
    private val cloudTrack: CloudTrack? = null,
) {
    fun playlistCandidate() =
        MusicCandidate(
            HarnessObject(source, MusicOperations.TRACK_TYPE, songId.removePrefix("netease:"), accountSession),
            title.metadataPrefix(),
            artist.metadataPrefix(),
            album.metadataPrefix(),
            available = true,
            native = cloudTrack,
        )

    companion object {
        fun from(
            session: Long,
            song: Song,
        ): ChatSelectedTrack? {
            val source = if (song.isCloudSong()) NETEASE_HARNESS_SOURCE else LOCAL_HARNESS_SOURCE
            if (song.id.isBlank() || (song.id.startsWith("netease:") && (!song.isCloudSong() || song.id.length == "netease:".length))) return null
            val cloudTrack =
                if (song.isCloudSong()) {
                    val id = song.id.removePrefix("netease:")
                    CloudTrack(id, song.neteaseId ?: id, song.title, song.artist, song.album, song.duration, song.cover, true, song.primaryArtistId, song.primaryArtistName, song.albumId, song.releaseYear)
                } else {
                    null
                }
            return ChatSelectedTrack(session, song.id, song.title.selectionText(), song.artist.selectionText(), song.album.selectionText(), source, cloudTrack)
        }
    }
}

/** The session keeps version identities on device. The model receives only display metadata and source. */
internal class ChatTrackSelection(
    val tracks: List<ChatSelectedTrack>,
    val id: String = UUID.randomUUID().toString(),
) {
    val sources = tracks.map(ChatSelectedTrack::source).distinct()

    fun modelRows(width: Int = SELECTION_METADATA_WIDTH): JSONArray =
        JSONArray(
            tracks.mapIndexed { index, track ->
                JSONObject()
                    .put("number", index + 1)
                    .put("source", track.source)
                    .put("title", track.title.metadataPrefix(width))
                    .put("artist", track.artist.metadataPrefix(width))
                    .put("album", track.album.metadataPrefix(width))
            },
        )

    fun displaySummary(): String {
        val titles = tracks.take(3).joinToString("、") { it.title }
        return "♫ $titles" + if (tracks.size > 3) " 等 ${tracks.size} 首" else ""
    }

    fun defaultName(tracksFromSource: List<ChatSelectedTrack>): String {
        val first = tracksFromSource.first()
        val album = first.album.takeIf { it.isNotBlank() && it != "未知专辑" && tracksFromSource.all { track -> track.album == it } }
        val name = (album ?: first.title).metadataPrefix().ifBlank { "对话" }
        return "${name}选曲"
    }
}

internal fun String.requestsSelectedPlaylist() = SIMPLE_SELECTED_PLAYLIST.matches(trim())

private val SIMPLE_SELECTED_PLAYLIST =
    Regex("""(?:请|帮我|请帮我)?(?:把|将)?(?:这些|这几首|选中的|所选的?)(?:歌曲?|曲目)(?:整理成|做成|建成|建|做)(?:一[个张份])?(?:新)?歌单[吧。！!]?""")

// A valid surrogate pair is one Unicode code point. Cs only matches orphan surrogate units.
private val INVALID_METADATA = Regex("[\\p{Cc}\\p{Cs}]")

private fun String.selectionText() = replace(INVALID_METADATA, "")

private fun String.metadataPrefix(width: Int = SELECTION_METADATA_WIDTH) = take(width.coerceAtMost(SELECTION_METADATA_WIDTH)).dropLastWhile(Char::isHighSurrogate)
