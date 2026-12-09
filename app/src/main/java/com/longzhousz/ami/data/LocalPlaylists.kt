package com.longzhousz.ami.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import com.longzhousz.ami.core.Song
import com.longzhousz.ami.core.digest
import com.longzhousz.ami.core.harness.HarnessCaller
import com.longzhousz.ami.core.harness.HarnessContext
import com.longzhousz.ami.core.harness.HarnessFailure
import com.longzhousz.ami.core.harness.HarnessObject
import com.longzhousz.ami.core.harness.HarnessReconciliation
import com.longzhousz.ami.core.harness.HarnessResult
import com.longzhousz.ami.core.harness.MusicCandidate
import com.longzhousz.ami.core.harness.MusicOperations
import com.longzhousz.ami.core.harness.PlaylistChange
import com.longzhousz.ami.core.harness.PlaylistDetails
import com.longzhousz.ami.core.harness.PlaylistGateway
import com.longzhousz.ami.core.harness.PlaylistOperations
import com.longzhousz.ami.core.harness.PlaylistSummary
import com.longzhousz.ami.core.harness.fingerprint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.util.UUID

internal const val LOCAL_PLAYLIST_NAME_LIMIT = 80
private const val LOCAL_PLAYLIST_REQUEST_LIMIT = 512

internal fun createLocalPlaylistTables(db: SQLiteDatabase) {
    db.execSQL("CREATE TABLE local_playlists(playlist_id TEXT PRIMARY KEY,playlist_name TEXT NOT NULL,deleted INTEGER NOT NULL CHECK(deleted IN (0,1)))")
    db.execSQL(
        "CREATE TABLE local_playlist_items(playlist_id TEXT NOT NULL REFERENCES local_playlists(playlist_id) ON DELETE CASCADE," +
            "reference TEXT NOT NULL REFERENCES backup_song_links(reference) DEFERRABLE INITIALLY DEFERRED," +
            "position INTEGER NOT NULL,PRIMARY KEY(playlist_id,reference)) WITHOUT ROWID",
    )
    db.execSQL("CREATE INDEX local_playlist_items_order ON local_playlist_items(playlist_id,position)")
    db.execSQL("CREATE INDEX local_playlist_items_reference ON local_playlist_items(reference)")
    db.execSQL("CREATE TABLE local_playlist_selection(singleton INTEGER PRIMARY KEY CHECK(singleton=1),playlist_id TEXT NOT NULL REFERENCES local_playlists(playlist_id))")
    db.execSQL(
        "CREATE TABLE local_playlist_requests(sequence INTEGER PRIMARY KEY,request_key TEXT NOT NULL UNIQUE,fingerprint TEXT NOT NULL," +
            "playlist_id TEXT NOT NULL,playlist_name TEXT NOT NULL,track_count INTEGER NOT NULL)",
    )
}

internal data class LocalPlaylistMember(
    val reference: String,
    val title: String,
    val artist: String,
    val album: String,
    val song: Song?,
)

internal data class LocalPlaylistSnapshot(
    val summary: PlaylistSummary,
    val members: List<LocalPlaylistMember>,
)

internal data class LocalPlaylistLibrary(
    val playlists: List<PlaylistSummary>,
    val selected: LocalPlaylistSnapshot?,
)

internal data class LocalPlaylistPlayback(
    val songs: List<Song>,
    val selectedId: String,
)

internal class LocalPlaylistStore(
    private val db: LibraryDatabase,
    private val context: Context,
) : PlaylistGateway {
    private val revision = MutableStateFlow(0L)
    val changes = revision.asStateFlow()

    fun invalidate() {
        revision.update { it + 1 }
    }

    override suspend fun list(context: HarnessContext): HarnessResult<List<PlaylistSummary>> =
        withContext(Dispatchers.IO) {
            if (!context.isCurrent()) return@withContext stale()
            val rows = db.readableDatabase.playlists()
            if (context.isCurrent()) HarnessResult.Complete(rows) else stale()
        }

    override suspend fun read(
        context: HarnessContext,
        id: String,
    ): HarnessResult<PlaylistDetails> =
        withContext(Dispatchers.IO) {
            if (!context.isCurrent()) return@withContext stale()
            val snapshot = snapshot(id) ?: return@withContext missing()
            val tracks =
                snapshot.members.map { member ->
                    val song = member.song
                    MusicCandidate(
                        HarnessObject(LOCAL_HARNESS_SOURCE, MusicOperations.TRACK_TYPE, song?.id ?: member.reference, context.account),
                        song?.title ?: member.title,
                        song?.artist ?: member.artist,
                        song?.album ?: member.album,
                        available = song != null,
                    )
                }
            if (context.isCurrent()) HarnessResult.Complete(PlaylistDetails(snapshot.summary, tracks)) else stale()
        }

    override suspend fun mutate(
        context: HarnessContext,
        change: PlaylistChange,
    ): HarnessResult<PlaylistSummary> =
        withContext(Dispatchers.IO) {
            val request = requestKey(context) ?: return@withContext invalid()
            val fingerprint = digest(change.fingerprint())
            val addId = (change as? PlaylistChange.Add)?.trackId
            // Provider access checks can perform I/O and must finish before the write transaction.
            val authorized = addId == null || mediaAccess(addId)
            ensureActive()
            val result =
                db.transaction {
                    if (!context.isCurrent()) return@transaction stale()
                    val sql = db.writableDatabase
                    sql.receipt(request, fingerprint)?.let { return@transaction it }
                    val update = if (authorized) applyChange(sql, request, change) else HarnessResult.Failed("local_access_unavailable")
                    if (update is HarnessResult.Complete) sql.saveReceipt(request, fingerprint, update.value)
                    update
                }
            if (result is HarnessResult.Complete) invalidate()
            result
        }

    override suspend fun reconcile(
        context: HarnessContext,
        change: PlaylistChange,
    ): HarnessReconciliation<PlaylistSummary> =
        withContext(Dispatchers.IO) {
            val request = requestKey(context)
            if (request == null || !context.isCurrent()) return@withContext HarnessReconciliation.Unknown
            db.readableDatabase
                .receipt(request, digest(change.fingerprint()))
                ?.let { HarnessReconciliation.Settled(it) } ?: HarnessReconciliation.NotApplied
        }

    suspend fun summaries(): List<PlaylistSummary> = withContext(Dispatchers.IO) { db.readableDatabase.playlists() }

    suspend fun songs(id: String): List<Song>? = withContext(Dispatchers.IO) { snapshot(id)?.members?.mapNotNull(LocalPlaylistMember::song) }

    suspend fun load(): LocalPlaylistLibrary =
        withContext(Dispatchers.IO) {
            val sql = db.readableDatabase
            val selectedId = sql.rawQuery("SELECT playlist_id FROM local_playlist_selection WHERE singleton=1", null).use { if (it.moveToFirst()) it.getString(0) else null }
            LocalPlaylistLibrary(sql.playlists(), selectedId?.let(::snapshot))
        }

    suspend fun select(id: String) =
        withContext(Dispatchers.IO) {
            db.transaction {
                val sql = db.writableDatabase
                if (sql.summary(id) != null) sql.execSQL("INSERT OR REPLACE INTO local_playlist_selection VALUES(1,?)", arrayOf(id))
            }
            invalidate()
        }

    suspend fun preparePlayback(
        id: String,
        reference: String,
    ): LocalPlaylistPlayback? =
        withContext(Dispatchers.IO) {
            val members = snapshot(id)?.members ?: return@withContext null
            val song = members.firstOrNull { it.reference == reference }?.song ?: return@withContext null
            if (!LocalMediaAccess(context).canOpen(song.uri)) return@withContext null
            LocalPlaylistPlayback(members.mapNotNull(LocalPlaylistMember::song), song.id)
        }

    suspend fun submitPlayback(
        playback: LocalPlaylistPlayback,
        submit: (List<Song>, Int) -> Unit,
    ): Boolean =
        withContext(Dispatchers.Main.immediate) {
            val songs = playback.songs.filter(LocalMediaAccess(context).submissionGrantCheck())
            val index = songs.indexOfFirst { it.id == playback.selectedId }
            if (index < 0) return@withContext false
            submit(songs, index)
            true
        }

    suspend fun edit(change: PlaylistChange): Boolean {
        val context = HarnessContext(HarnessCaller.Assistant, "local-playlist-ui", 0, isCurrent = { true }, requestId = UUID.randomUUID().toString())
        return mutate(context, change) is HarnessResult.Complete
    }

    private fun mediaAccess(id: String): Boolean {
        val song = db.playbackSongs(listOf(id)).singleOrNull() ?: return false
        val access = LocalMediaAccess(context)
        return access.canRead(song.sourceUri) && access.canRead(song.uri)
    }

    private fun snapshot(id: String): LocalPlaylistSnapshot? {
        val sql = db.readableDatabase
        val summary = sql.summary(id) ?: return null
        val rows =
            sql
                .rawQuery(
                    "SELECT i.reference,l.title,l.artist,l.album,COALESCE(exact.id,mapped.id) FROM local_playlist_items i " +
                        "JOIN backup_song_links l ON l.reference=i.reference LEFT JOIN songs exact ON exact.id=i.reference " +
                        "LEFT JOIN songs mapped ON mapped.id=l.applied_to WHERE i.playlist_id=? ORDER BY i.position",
                    arrayOf(id),
                ).use { cursor ->
                    buildList {
                        while (cursor.moveToNext()) {
                            add(PlaylistEntry(cursor.getString(0), cursor.getString(1), cursor.getString(2), cursor.getString(3), cursor.getString(4)))
                        }
                    }
                }
        val currentSongs = db.playbackSongs(rows.mapNotNull(PlaylistEntry::songId)).associateBy(Song::id)
        val access = LocalMediaAccess(context)
        val references = rows.mapTo(mutableSetOf(), PlaylistEntry::reference)
        val seen = mutableSetOf<String>()
        return LocalPlaylistSnapshot(
            summary,
            rows.map {
                val song =
                    currentSongs[it.songId]?.takeIf { song ->
                        (song.id == it.reference || song.id !in references) &&
                            access.canRead(song.sourceUri) && access.canRead(song.uri) && seen.add(song.id)
                    }
                LocalPlaylistMember(it.reference, it.title, it.artist, it.album, song)
            },
        )
    }

    private fun applyChange(
        sql: SQLiteDatabase,
        request: String,
        change: PlaylistChange,
    ): HarnessResult<PlaylistSummary> =
        when (change) {
            is PlaylistChange.Create -> create(sql, request, change.name)
            is PlaylistChange.Existing -> update(sql, change)
        }

    private fun update(
        sql: SQLiteDatabase,
        change: PlaylistChange.Existing,
    ): HarnessResult<PlaylistSummary> {
        val id = change.id
        val prior = sql.summary(id) ?: return missing()
        when (change) {
            is PlaylistChange.Rename -> {
                val name = cleanName(change.name) ?: return invalid()
                sql.execSQL("UPDATE local_playlists SET playlist_name=? WHERE playlist_id=?", arrayOf(name, id))
            }

            is PlaylistChange.Add -> {
                if (!addTrack(sql, id, change.trackId, prior.count)) return HarnessResult.Failed("playlist_track_unavailable")
            }

            is PlaylistChange.Remove -> {
                val reference = sql.members(id).resolve(change.trackId) ?: return missing()
                sql.delete("local_playlist_items", "playlist_id=? AND reference=?", arrayOf(id, reference))
            }

            is PlaylistChange.Reorder -> {
                reorder(sql, change)?.let { return HarnessResult.Failed(it) }
            }

            is PlaylistChange.Delete -> {
                if (change.expected != null && change.expected != prior) return HarnessResult.Failed(HarnessFailure.STALE_REFERENCE)
                sql.delete("local_playlist_items", "playlist_id=?", arrayOf(id))
                sql.delete("local_playlist_selection", "playlist_id=?", arrayOf(id))
                sql.execSQL("UPDATE local_playlists SET deleted=1,playlist_name='' WHERE playlist_id=?", arrayOf(id))
                return HarnessResult.Complete(prior.copy(count = 0))
            }
        }
        return HarnessResult.Complete(checkNotNull(sql.summary(id)))
    }

    private fun create(
        sql: SQLiteDatabase,
        request: String,
        rawName: String,
    ): HarnessResult<PlaylistSummary> {
        val name = cleanName(rawName) ?: return invalid()
        val id = UUID.nameUUIDFromBytes(request.toByteArray(Charsets.UTF_8)).toString()
        val existing = sql.summary(id)
        if (existing != null) {
            return if (existing.name == name) HarnessResult.Complete(existing) else conflict()
        }
        if (sql.rawQuery("SELECT 1 FROM local_playlists WHERE playlist_id=?", arrayOf(id)).use { it.moveToFirst() }) return conflict()
        sql.execSQL("INSERT INTO local_playlists VALUES(?,?,0)", arrayOf(id, name))
        sql.execSQL("INSERT OR REPLACE INTO local_playlist_selection VALUES(1,?)", arrayOf(id))
        return HarnessResult.Complete(PlaylistSummary(id, name, 0))
    }

    private fun addTrack(
        sql: SQLiteDatabase,
        id: String,
        trackId: String,
        count: Int,
    ): Boolean {
        if (sql.members(id).resolve(trackId) != null) return true
        if (count >= PlaylistOperations.MAX_TRACKS) return false
        val reference = db.capturePlaylistLink(trackId) ?: return false
        sql.execSQL(
            "INSERT INTO local_playlist_items VALUES(?,?,(SELECT COALESCE(MAX(position),-1)+1 FROM local_playlist_items WHERE playlist_id=?))",
            arrayOf(id, reference, id),
        )
        return true
    }

    private fun reorder(
        sql: SQLiteDatabase,
        change: PlaylistChange.Reorder,
    ): String? {
        val members = sql.members(change.id)
        val references = change.trackIds.map { members.resolve(it) ?: return HarnessFailure.INVALID_ARGUMENTS }
        if (references.size != members.size || references.toSet().size != members.size) return HarnessFailure.INVALID_ARGUMENTS
        change.expectedCurrentTrackIds?.let { expected ->
            val current = members.keys.toList()
            if (references == current) return null
            if (expected.map { members.resolve(it) } != current) return "playlist_changed"
        }
        sql.compileStatement("UPDATE local_playlist_items SET position=? WHERE playlist_id=? AND reference=?").use { update ->
            references.forEachIndexed { index, reference ->
                update.bindLong(1, index.toLong())
                update.bindString(2, change.id)
                update.bindString(3, reference)
                update.executeUpdateDelete()
            }
        }
        return null
    }

    private fun SQLiteDatabase.playlists(): List<PlaylistSummary> =
        rawQuery(
            "SELECT p.playlist_id,p.playlist_name,COUNT(i.reference) FROM local_playlists p " +
                "LEFT JOIN local_playlist_items i USING(playlist_id) WHERE p.deleted=0 GROUP BY p.playlist_id ORDER BY p.playlist_name COLLATE NOCASE,p.playlist_id",
            null,
        ).use { rows -> buildList { while (rows.moveToNext()) add(PlaylistSummary(rows.getString(0), rows.getString(1), rows.getInt(2))) } }

    private fun SQLiteDatabase.summary(id: String): PlaylistSummary? =
        rawQuery(
            "SELECT p.playlist_name,(SELECT COUNT(*) FROM local_playlist_items i WHERE i.playlist_id=p.playlist_id) " +
                "FROM local_playlists p WHERE p.playlist_id=? AND p.deleted=0",
            arrayOf(id),
        ).use { if (it.moveToFirst()) PlaylistSummary(id, it.getString(0), it.getInt(1)) else null }

    private fun SQLiteDatabase.members(id: String): Map<String, String> =
        rawQuery(
            "SELECT i.reference, COALESCE(exact.id,mapped.id,i.reference) FROM local_playlist_items i JOIN backup_song_links l ON l.reference=i.reference " +
                "LEFT JOIN songs exact ON exact.id=i.reference LEFT JOIN songs mapped ON mapped.id=l.applied_to WHERE i.playlist_id=? ORDER BY i.position",
            arrayOf(id),
        ).use { rows -> buildMap { while (rows.moveToNext()) put(rows.getString(0), rows.getString(1)) } }

    private fun Map<String, String>.resolve(id: String): String? = id.takeIf(::containsKey) ?: entries.firstOrNull { it.value == id }?.key

    private fun SQLiteDatabase.receipt(
        request: String,
        fingerprint: String,
    ): HarnessResult<PlaylistSummary>? =
        rawQuery(
            "SELECT fingerprint,playlist_id,playlist_name,track_count FROM local_playlist_requests WHERE request_key=?",
            arrayOf(request),
        ).use {
            when {
                !it.moveToFirst() -> null
                it.getString(0) != fingerprint -> conflict()
                else -> HarnessResult.Complete(PlaylistSummary(it.getString(1), it.getString(2), it.getInt(3)))
            }
        }

    private fun SQLiteDatabase.saveReceipt(
        request: String,
        fingerprint: String,
        summary: PlaylistSummary,
    ) {
        execSQL(
            "INSERT INTO local_playlist_requests(request_key,fingerprint,playlist_id,playlist_name,track_count) VALUES(?,?,?,?,?)",
            arrayOf<Any>(request, fingerprint, summary.id, summary.name, summary.count),
        )
        execSQL("DELETE FROM local_playlist_requests WHERE sequence<=(SELECT MAX(sequence)-$LOCAL_PLAYLIST_REQUEST_LIMIT FROM local_playlist_requests)")
    }

    private fun cleanName(name: String): String? = name.trim().takeIf { it.length in 1..LOCAL_PLAYLIST_NAME_LIMIT && it.none(Char::isISOControl) }

    private fun requestKey(context: HarnessContext): String? =
        context.requestId?.takeIf { it.isNotBlank() }?.let {
            // Bridge session identities rotate with authorization, while request IDs identify file retries.
            val session = context.sessionId.takeIf { context.caller == HarnessCaller.Assistant }.orEmpty()
            digest(JSONArray(listOf(context.caller.name, session, it)).toString())
        }

    private data class PlaylistEntry(
        val reference: String,
        val title: String,
        val artist: String,
        val album: String,
        val songId: String?,
    )
}

private fun stale() = HarnessResult.Failed(HarnessFailure.STALE_CONTEXT)

private fun invalid() = HarnessResult.Failed(HarnessFailure.INVALID_ARGUMENTS)

private fun missing() = HarnessResult.Failed("playlist_target_unavailable")

private fun conflict() = HarnessResult.Failed(HarnessFailure.REQUEST_CONFLICT)
