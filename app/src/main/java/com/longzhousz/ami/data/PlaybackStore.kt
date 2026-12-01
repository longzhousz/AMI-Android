package com.longzhousz.ami.data

import android.content.SharedPreferences
import android.database.sqlite.SQLiteException
import com.longzhousz.ami.core.PlaybackSnapshot
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray

/** A null payload marks old storage. Empty bytes explicitly clear online metadata. */
internal data class StoredPlayback(
    val snapshot: PlaybackSnapshot,
    val onlinePayload: ByteArray? = null,
)

/** One writer per app process; position updates never rewrite the stored queue or settings. */
class PlaybackStore(
    private val db: LibraryDatabase,
    private val legacy: SharedPreferences,
    scope: CoroutineScope,
) {
    // Distinct event identity lets the next real checkpoint retry even an equal failed snapshot.
    private class Update(
        val snapshot: PlaybackSnapshot,
        val online: OnlineQueue?,
    )

    private val updates = MutableStateFlow<Update?>(null)
    private val lock = Mutex()
    private var loaded = false
    private var saved: StoredPlayback? = null
    private var savedOnline: OnlineQueue? = null

    init {
        scope.launch(Dispatchers.IO) {
            updates.filterNotNull().collect { update ->
                lock.withLock {
                    try {
                        persist(update)
                    } catch (_: SQLiteException) {
                        // The transaction left the last complete checkpoint in place.
                    }
                }
            }
        }
    }

    fun publish(snapshot: PlaybackSnapshot) = publish(snapshot, null)

    internal fun publish(
        snapshot: PlaybackSnapshot,
        online: OnlineQueue?,
    ) {
        updates.value = Update(snapshot, online)
    }

    private fun persist(update: Update) {
        val online = update.online
        if (online?.owner?.active == false) return
        if (!loaded) {
            saved = db.playbackCheckpoint()
            loaded = true
        }
        val previous = saved
        val previousPayload = previous?.onlinePayload
        val candidate =
            when {
                online != null && online !== savedOnline -> {
                    try {
                        online.encode()
                    } catch (_: IllegalArgumentException) {
                        // An invalid online candidate cannot replace a complete checkpoint.
                        return
                    }
                }

                online == null && previousPayload?.isEmpty() != true -> {
                    byteArrayOf()
                }

                else -> {
                    null
                }
            }
        val changedPayload = candidate?.takeUnless { previousPayload?.contentEquals(it) == true }

        // Account changes revoke their owner before acquiring this writer lock to clear the row.
        if (online?.owner?.active == false) return
        val snapshot = update.snapshot
        val previousSnapshot = previous?.snapshot
        if (previousSnapshot != snapshot || changedPayload != null) {
            db.savePlayback(snapshot, queueChanged = previousSnapshot?.queue != snapshot.queue, onlinePayload = changedPayload)
            saved = StoredPlayback(snapshot, changedPayload ?: previousPayload)
            if (previousSnapshot == null || previousSnapshot.repeat != snapshot.repeat || previousSnapshot.shuffle != snapshot.shuffle) {
                legacy
                    .edit()
                    .putInt("repeat", snapshot.repeat)
                    .putBoolean("shuffle", snapshot.shuffle)
                    .apply()
            }
        }
        savedOnline = online
    }

    internal suspend fun clearOnlineQueue() =
        withContext(Dispatchers.IO) {
            lock.withLock {
                db.clearPlaybackOnlinePayload()
                saved = saved?.copy(onlinePayload = byteArrayOf())
                savedOnline = null
            }
        }

    internal suspend fun loadCheckpoint(): StoredPlayback =
        withContext(Dispatchers.IO) {
            lock.withLock {
                val persisted = db.playbackCheckpoint()
                if (persisted == null) {
                    StoredPlayback(legacySnapshot(), if (db.hasPlaybackOnlineRow()) byteArrayOf() else null)
                } else {
                    if (persisted.onlinePayload != null && legacy.contains("queue")) {
                        legacy
                            .edit()
                            .remove("queue")
                            .remove("queueIndex")
                            .remove("position")
                            .apply()
                    }
                    persisted
                }
            }
        }

    private fun legacySnapshot(): PlaybackSnapshot {
        val queue =
            runCatching {
                val text = legacy.getString("queue", "[]")!!
                require(text.length <= 8_000_000)
                JSONArray(text).let { array ->
                    require(array.length() <= 100_000)
                    (0 until array.length()).map { array.getString(it) }
                }
            }.getOrDefault(emptyList())
        return PlaybackSnapshot(
            queue,
            legacy.getInt("queueIndex", 0),
            legacy.getLong("position", 0),
            legacy.getInt("repeat", 2),
            legacy.getBoolean("shuffle", false),
        )
    }
}
