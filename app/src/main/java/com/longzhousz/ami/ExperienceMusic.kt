package com.longzhousz.ami

import com.longzhousz.ami.core.CurrentLyrics
import com.longzhousz.ami.core.LibrarySnapshot
import com.longzhousz.ami.core.Lyrics
import com.longzhousz.ami.core.Song
import com.longzhousz.ami.core.isCloudSong
import com.longzhousz.ami.data.LocalMediaAccess
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONObject

internal const val REPLAY_CURRENT_LINE = "replay_current_line"
internal const val SHUFFLE_LOCAL_FAVORITES = "shuffle_local_favorites"

/** Resolves action references against AMI's live playback and library owners. */
internal class ExperienceMusic(
    private val model: AmiViewModel,
) {
    private val player get() = model.player

    fun lineAtRequest(): Long? {
        val song = model.findSong(player.state.value.id) ?: return null
        val position = player.positionForReplay(song.id) ?: return null
        return experienceLineStart(model.lyrics.value, song, position)
    }

    fun replay(
        expectedRevision: Long,
        expectedLine: Long?,
    ): ExperienceChatReceipt {
        val song = model.findSong(player.state.value.id) ?: return ExperienceChatReceipt("no_current_song")
        if (expectedRevision != player.mediaRevision) return ExperienceChatReceipt("stale_song")
        if (player.positionForReplay(song.id) == null) return ExperienceChatReceipt("seek_unavailable")
        val start = expectedLine ?: return ExperienceChatReceipt("no_timed_lyric_line")
        if (experienceLineStart(model.lyrics.value, song, start) != start) return ExperienceChatReceipt("no_timed_lyric_line")
        val playRequested = player.state.value.playing
        if (!model.playback.tryAction("player.seek") { player.replay(song.id, start) }) return ExperienceChatReceipt("seek_unavailable")
        return ExperienceChatReceipt("line_replayed", JSONObject().put("positionMs", start).put("playRequested", playRequested))
    }

    suspend fun prepareShuffle(guard: () -> Boolean): () -> ExperienceChatReceipt {
        val repository = model.repository
        if (repository.loading.value) {
            repository.load()
            return { ExperienceChatReceipt("local_library_loading") }
        }
        val library = repository.library.value
        val favorites = library.search("", onlyFavorites = true, recent = false).songs
        if (favorites.isEmpty()) return { ExperienceChatReceipt("local_favorites_empty") }
        if (!player.canStartShuffle()) return { ExperienceChatReceipt("playback_unavailable") }
        val app = model.getApplication<AmiApplication>()
        val available =
            withContext(Dispatchers.IO) {
                val media = LocalMediaAccess(app)
                favorites.filter { song ->
                    ensureActive()
                    !song.isCloudSong() && media.canRead(song.uri)
                }
            }
        return { startShuffle(library, available, guard) }
    }

    private fun startShuffle(
        library: LibrarySnapshot,
        available: List<Song>,
        guard: () -> Boolean,
    ): ExperienceChatReceipt {
        if (!guard()) return ExperienceChatReceipt("stale_page")
        if (model.repository.library.value !== library) return ExperienceChatReceipt("local_favorites_changed")
        if (available.isEmpty()) return ExperienceChatReceipt("local_access_unavailable")
        if (!model.shuffleLocalFavorites(available, available.indices.random())) return ExperienceChatReceipt("playback_unavailable")
        return ExperienceChatReceipt("local_shuffle_started", JSONObject().put("count", available.size))
    }
}

internal fun experienceLineStart(
    lyrics: CurrentLyrics,
    song: Song,
    position: Long,
): Long? {
    if (lyrics.songId != song.id || lyrics.revision != song.lyricsVersion) return null
    val lines = lyrics.document?.lines ?: return null
    return lines.getOrNull(Lyrics.active(lines, position))?.time
}
