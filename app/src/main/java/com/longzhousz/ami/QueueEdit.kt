package com.longzhousz.ami

import android.content.Context
import com.longzhousz.ami.core.ErrorCode
import com.longzhousz.ami.core.Song
import com.longzhousz.ami.core.isCloudSong
import com.longzhousz.ami.core.queueSourceFilter
import com.longzhousz.ami.data.AppDiagnostics
import com.longzhousz.ami.data.LibraryRepository
import com.longzhousz.ami.data.LocalMediaAccess
import com.longzhousz.ami.data.OnlineQueueOrigin
import com.longzhousz.ami.playback.PlayerConnection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException

/** One inverse operation. Moving a repeated song back must use its actual occurrence. */
internal class QueueEdit(
    val revision: Long,
    private val selection: Long,
    private val session: Long,
    private val song: Song,
    private val origin: OnlineQueueOrigin?,
    private val from: Int,
    private val to: Int?,
) {
    fun isCurrent(
        player: PlayerConnection,
        repository: LibraryRepository,
        hidden: Set<String>,
    ): Boolean {
        val cloud = repository.cloud
        val state = player.state.value
        if (!state.connected || state.queueRevision != revision || player.mediaSelectionRevision != selection) return false
        if (cloud.radio.value != null || cloud.likes.value.session != session || queueSourceFilter(hidden)?.invoke(song.id) == false) return false
        if (to != null && (state.queue.getOrNull(to) != song.id || state.currentIndex == to)) return false
        if (song.isCloudSong()) return origin != null && cloud.canSubmitQueue(origin)
        val live = repository.library.value.songsById[song.id] ?: return false
        return live.uri == song.uri && live.sourceUri == song.sourceUri && live.start == song.start && live.end == song.end
    }

    suspend fun canRestore(context: Context): Boolean {
        if (to != null || song.isCloudSong()) return true
        return withContext(Dispatchers.IO) {
            try {
                val access = LocalMediaAccess(context)
                access.canRead(song) && access.canOpen(song.uri)
            } catch (_: SecurityException) {
                false
            } catch (_: IllegalArgumentException) {
                false
            } catch (failure: IOException) {
                AppDiagnostics.errors.record(ErrorCode.PLAYER_COMMAND, failure)
                false
            }
        }
    }

    fun restore(
        player: PlayerConnection,
        context: Context,
    ): Boolean {
        if (!song.isCloudSong() && !LocalMediaAccess(context).hasCurrentGrants(song)) return false
        if (to != null) {
            player.moveQueueItem(to, from)
        } else {
            player.add(listOf(song), from, origin)
        }
        return true
    }
}
