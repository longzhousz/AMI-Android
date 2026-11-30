package com.longzhousz.ami.data

import android.database.sqlite.SQLiteDatabase
import com.longzhousz.ami.core.harness.PlaylistOperations

internal fun validatePlaylistStage(stage: SQLiteDatabase) {
    fun empty(query: String) = require(!stage.rawQuery(query, null).use { it.moveToFirst() })
    empty("SELECT 1 FROM local_playlists WHERE deleted NOT IN (0,1) OR (length(playlist_name)=0)<>(deleted=1) LIMIT 1")
    empty(
        "SELECT 1 FROM local_playlist_items i LEFT JOIN local_playlists p USING(playlist_id) LEFT JOIN backup_song_links l USING(reference) " +
            "WHERE p.playlist_id IS NULL OR p.deleted=1 OR l.reference IS NULL OR i.position NOT BETWEEN 0 AND 2147483647 LIMIT 1",
    )
    empty("SELECT 1 FROM local_playlist_items GROUP BY playlist_id HAVING COUNT(*)>${PlaylistOperations.MAX_TRACKS} LIMIT 1")
}

/** Keep the receiving device's versions, including tombstones, and import new lists in backup order. */
internal fun mergeLocalPlaylists(
    live: SQLiteDatabase,
    stage: SQLiteDatabase,
    checkActive: () -> Unit,
) {
    live.compileStatement("INSERT OR IGNORE INTO local_playlists(playlist_id,playlist_name,deleted) VALUES(?,?,?)").use { insert ->
        stage.rawQuery("SELECT playlist_id,playlist_name,deleted FROM local_playlists", null).use { lists ->
            while (lists.moveToNext()) {
                checkActive()
                val id = lists.getString(0)
                insert.bindString(1, id)
                insert.bindString(2, lists.getString(1))
                insert.bindLong(3, lists.getLong(2))
                if (insert.executeInsert() != -1L) importMembers(live, stage, id, checkActive)
            }
        }
    }
}

private fun importMembers(
    live: SQLiteDatabase,
    stage: SQLiteDatabase,
    id: String,
    checkActive: () -> Unit,
) {
    live.compileStatement("INSERT INTO local_playlist_items(playlist_id,reference,position) VALUES(?,?,?)").use { insert ->
        insert.bindString(1, id)
        stage.rawQuery("SELECT reference FROM local_playlist_items WHERE playlist_id=? ORDER BY position", arrayOf(id)).use { members ->
            while (members.moveToNext()) {
                if (members.position % 128 == 0) checkActive()
                insert.bindString(2, members.getString(0))
                insert.bindLong(3, members.position.toLong())
                insert.execute()
            }
        }
    }
}
