package com.longzhousz.ami

import com.longzhousz.ami.core.CurrentLyrics
import com.longzhousz.ami.core.LibrarySnapshot
import com.longzhousz.ami.core.LyricTargets
import com.longzhousz.ami.core.Lyrics
import com.longzhousz.ami.core.Song
import com.longzhousz.ami.core.isCloudSong
import com.longzhousz.ami.core.lyricTargets
import com.longzhousz.ami.core.queueSourceFilter
import com.longzhousz.ami.data.LocalMediaAccess
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONObject

internal const val REPLAY_CURRENT_LINE = "replay_current_line"
internal const val PREVIOUS_LYRIC_LINE = "previous_lyric_line"
internal const val NEXT_LYRIC_LINE = "next_lyric_line"
internal const val SHUFFLE_LOCAL_FAVORITES = "shuffle_local_favorites"

/** Resolves action references against AMI's live playback and library owners. */
internal class ExperienceMusic(
    private val model: AmiViewModel,
) {
    private val player get() = model.player

    fun targetsAtRequest(): LyricTargets? {
        val state = player.state.value
        val song = model.findSong(state.id) ?: return null
        val position = player.positionForReplay(song.id) ?: return null
        val lyrics = model.lyrics.value
        if (lyrics.songId != song.id || lyrics.revision != song.lyricsVersion) return null
        return lyricTargets(lyrics.document?.lines ?: return null, position, state.duration)
    }

    fun seekLine(
        origin: ExperienceChatContext,
        action: String,
    ): ExperienceChatReceipt {
        val id = player.state.value.id ?: return ExperienceChatReceipt("no_current_song")
        if (origin.playbackRevision != player.mediaRevision || origin.lyricRevision != model.lyrics.value.revision) return ExperienceChatReceipt("stale_song")
        if (player.positionForReplay(id) == null) return ExperienceChatReceipt("seek_unavailable")
        val targets = origin.lyricTargets ?: return ExperienceChatReceipt("no_timed_lyric_line")
        val song = readableSong(id) ?: return ExperienceChatReceipt("unavailable_object")
        val start =
            when (action) {
                PREVIOUS_LYRIC_LINE -> targets.previous ?: return ExperienceChatReceipt("lyric_no_previous")
                NEXT_LYRIC_LINE -> targets.next ?: return ExperienceChatReceipt("lyric_no_next")
                REPLAY_CURRENT_LINE -> targets.current ?: return ExperienceChatReceipt("no_timed_lyric_line")
                else -> return ExperienceChatReceipt("binding_unavailable")
            }
        if (experienceLineStart(model.lyrics.value, song, start) != start) return ExperienceChatReceipt("no_timed_lyric_line")
        val playRequested = player.state.value.playing
        if (!model.playback.tryAction("player.seek") { player.replay(song.id, start) }) return ExperienceChatReceipt("seek_unavailable")
        val code = if (action == REPLAY_CURRENT_LINE) "line_replayed" else "line_positioned"
        return ExperienceChatReceipt(code, JSONObject().put("positionMs", start).put("playRequested", playRequested))
    }

    private fun readableSong(id: String): Song? {
        if (queueSourceFilter(model.experiences.state.value.layout.hiddenSources)?.invoke(id) == false) return null
        return model.library.agentActions.readableSong(id)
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
