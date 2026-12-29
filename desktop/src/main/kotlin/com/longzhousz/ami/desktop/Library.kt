package com.longzhousz.ami.desktop

import com.longzhousz.ami.ListeningQuestion
import com.longzhousz.ami.core.ListeningBrief
import com.longzhousz.ami.core.ListeningBriefQuery
import com.longzhousz.ami.core.ListeningEntry
import com.longzhousz.ami.core.ListeningPeriod
import com.longzhousz.ami.core.LyricLine
import com.longzhousz.ami.core.NeteaseLyrics
import com.longzhousz.ami.core.Song
import com.longzhousz.ami.core.TranslationModels
import com.longzhousz.ami.core.digest
import com.longzhousz.ami.core.listeningTrack
import kotlinx.collections.immutable.*
import org.json.JSONArray
import java.io.File
import java.sql.Connection
import java.sql.DriverManager
import java.sql.ResultSet
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

data class LibrarySnapshot(
    val songs: PersistentList<Song> = persistentListOf(),
    val positions: Map<String, Int> = emptyMap(),
    val roots: List<String> = emptyList(),
    val favorites: PersistentSet<String> = persistentSetOf(),
    val playlists: Map<String, List<String>> = emptyMap(),
    val queue: List<String> = emptyList(),
    val currentId: String? = null,
    val positionMs: Long = 0,
    val stats: Map<String, Long> = emptyMap(),
    val currentIndex: Int = -1,
    val repeat: Int = 2,
    val shuffle: Boolean = false,
    val playlistIds: Map<String, String> = emptyMap(),
) {
    internal val sceneSources by lazy { DesktopSources(this) }

    fun withFavorite(
        id: String,
        like: Boolean,
    ): LibrarySnapshot {
        val at = positions[id] ?: return this
        if ((id in favorites) == like) return this
        return copy(
            songs = songs.set(at, songs[at].copy(favorite = like)),
            favorites = if (like) favorites.add(id) else favorites.remove(id),
        )
    }
}

internal fun Connection.update(
    sql: String,
    vararg args: Any?,
): Int =
    prepareStatement(sql).use { statement ->
        args.forEachIndexed { index, value -> statement.setObject(index + 1, value) }
        statement.executeUpdate()
    }

internal fun <T> Connection.rows(
    sql: String,
    vararg args: Any?,
    map: (ResultSet) -> T,
): List<T> =
    prepareStatement(sql).use { statement ->
        args.forEachIndexed { index, value -> statement.setObject(index + 1, value) }
        statement.executeQuery().use { result ->
            buildList { while (result.next()) add(map(result)) }
        }
    }

internal fun Connection.strings(
    sql: String,
    vararg args: Any?,
) = rows(sql, *args) { it.getString(1) }

@Suppress("TooGenericExceptionCaught") // Roll back on cancellation and every SQL or decoding failure, then rethrow.
internal inline fun <T> Connection.transaction(body: () -> T): T {
    autoCommit = false
    try {
        val result = body()
        checkActive()
        commit()
        return result
    } catch (failure: Throwable) {
        rollback()
        throw failure
    } finally {
        autoCommit = true
    }
}

private fun ResultSet.song() =
    Song(
        id = getString("id"),
        uri = getString("uri"),
        sourceUri = getString("source"),
        folder = getString("folder"),
        title = getString("title"),
        artist = getString("artist"),
        album = getString("album"),
        albumArtist = getString("album_artist"),
        track = getInt("track"),
        disc = getInt("disc"),
        duration = getLong("duration"),
        format = getString("format"),
        cover = getString("cover"),
        lyricsSource = getString("lyrics_source"),
        lyricsVersion = getString("scan_stamp"),
        start = getLong("start"),
        end = getLong("end").takeUnless { wasNull() },
        importedAt = getLong("imported_at"),
        releaseYear = getInt("release_year").takeUnless { wasNull() },
        favorite = getBoolean("favorite"),
        order = getInt("user_order").takeUnless { wasNull() },
        lyricsAvailable = getBoolean("has_lyrics"),
    )

private const val READ_SONGS =
    "SELECT s.*,l.favorite,l.user_order,(s.lyrics_source<>'' OR COALESCE(l.original,'')<>'') AS has_lyrics " +
        "FROM songs s LEFT JOIN bindings b ON b.song_id=s.id LEFT JOIN backup_song_links l USING(reference)"

/** The desktop state holder owns one connection and serializes calls on its IO dispatcher. */
class Library(
    val directory: File,
) : AutoCloseable {
    private val db: Connection
    private var lastQueue: List<String>? = null
    private var historyKeys: Map<String, String>? = null

    init {
        require(directory.isDirectory || directory.mkdirs())
        db = DriverManager.getConnection("jdbc:sqlite:" + File(directory, "library.sqlite3").absolutePath)
        var opened = false
        try {
            db.update("PRAGMA foreign_keys=ON")
            db.transaction {
                val version = db.rows("PRAGMA user_version") { it.getInt(1) }.single()
                require(version in 0..2) { "曲库版本过高，请更新 AMI" }
                if (version == 0) createTables()
                if (version < 2) {
                    db.update("ALTER TABLE songs ADD COLUMN scan_stamp TEXT NOT NULL DEFAULT ''")
                    db.update("PRAGMA user_version=2")
                }
            }
            opened = true
        } finally {
            if (!opened) db.close()
        }
    }

    private fun createTables() {
        db.update("CREATE TABLE roots(path TEXT PRIMARY KEY)")
        db.update(
            """CREATE TABLE songs(
                id TEXT PRIMARY KEY,uri TEXT,source TEXT,folder TEXT,title TEXT,artist TEXT,album TEXT,album_artist TEXT,
                track INTEGER,disc INTEGER,duration INTEGER,format TEXT,cover TEXT,lyrics_source TEXT,start INTEGER,end INTEGER,
                imported_at INTEGER,release_year INTEGER,root TEXT REFERENCES roots(path) ON DELETE CASCADE,fingerprint TEXT NOT NULL)""",
        )
        db.update("CREATE INDEX songs_root ON songs(root)")
        db.update("CREATE INDEX songs_match ON songs(fingerprint)")
        db.update("CREATE TABLE bindings(reference TEXT PRIMARY KEY,song_id TEXT UNIQUE NOT NULL)")
        db.update("CREATE TABLE android_preferences(name TEXT PRIMARY KEY,value TEXT NOT NULL)")
        db.update("CREATE TABLE queue(position INTEGER PRIMARY KEY,song_id TEXT NOT NULL)")
        db.update("CREATE TABLE player(singleton INTEGER PRIMARY KEY,current_index INTEGER NOT NULL,position_ms INTEGER NOT NULL,repeat_mode INTEGER NOT NULL,shuffle INTEGER NOT NULL)")
        db.createPortableTables(staging = false)
        db.update("INSERT INTO listening_origins VALUES(1,?)", UUID.randomUUID().toString())
        db.update("INSERT INTO listening_status VALUES(1,0)")
        db.update("PRAGMA user_version=1")
    }

    private fun roots() = db.strings("SELECT path FROM roots ORDER BY path")

    fun snapshot(includeStats: Boolean = true): LibrarySnapshot {
        val songs = db.rows("$READ_SONGS ORDER BY s.folder,s.album,COALESCE(l.user_order,2147483647),s.disc,s.track,s.title,s.id") { it.song() }
        val positions = HashMap<String, Int>(songs.size)
        songs.forEachIndexed { index, song -> positions[song.id] = index }
        val player =
            db
                .rows("SELECT current_index,position_ms,repeat_mode,shuffle FROM player") {
                    Checkpoint(it.getInt(1), it.getLong(2), it.getInt(3), it.getBoolean(4))
                }.singleOrNull()
        val queue = db.strings("SELECT song_id FROM queue ORDER BY position")
        val current = player?.let { queue.getOrNull(it.index) }?.takeIf { it in positions }
        val lists = readPlaylists()
        return LibrarySnapshot(
            songs = songs.toPersistentList(),
            positions = positions,
            roots = roots(),
            favorites =
                songs
                    .asSequence()
                    .filter { it.favorite }
                    .map { it.id }
                    .toPersistentSet(),
            playlists = lists.songs,
            playlistIds = lists.ids,
            queue = queue.filter { it in positions },
            currentId = current,
            currentIndex = if (current != null) queue.subList(0, player.index).count { it in positions } else -1,
            positionMs = if (current != null) player.position else 0,
            repeat = player?.repeat ?: 2,
            shuffle = player?.shuffle ?: false,
            stats = if (includeStats) stats(songs) else emptyMap(),
        )
    }

    private fun stats(
        songs: List<Song>,
        period: ListeningPeriod? = null,
    ): Map<String, Long> {
        val keys = historyKeys ?: db.historyKeys(songs).also { historyKeys = it }
        return db.stats(keys, period)
    }

    internal fun listeningBrief(
        question: ListeningQuestion,
        today: LocalDate = LocalDate.now(),
    ): ListeningBrief =
        db.transaction {
            val query = ListeningBriefQuery(question, today)
            val brief = db.rows(query.totalsSql, *query.bounds) { row -> query.summary { name -> row.getLong(name) } }.single()
            val sql = query.rankingSql(brief) ?: return@transaction brief
            val rows = db.rows(sql, *query.rankBounds) { row -> ListeningEntry(row.getString(1), row.getString(2), row.getLong(3)) }
            brief.copy(ranking = rows)
        }

    internal fun listening(
        current: LibrarySnapshot,
        period: ListeningPeriod?,
    ): ListeningWindow {
        val totals = stats(current.songs, period)
        val firstDay =
            db
                .rows("SELECT MIN(day) FROM listening_song_day") {
                    val day = it.getLong(1)
                    if (it.wasNull()) null else LocalDate.ofEpochDay(day)
                }.single()
        val hours = MutableList(24) { 0L }
        db
            .rows(
                "SELECT hour,SUM(millis) FROM listening_hour WHERE day >= ? AND day < ? GROUP BY hour",
                period?.start?.toEpochDay() ?: Long.MIN_VALUE,
                period?.end?.toEpochDay() ?: Long.MAX_VALUE,
            ) { it.getInt(1) to it.getLong(2) }
            .forEach { (hour, ms) -> if (hour in hours.indices) hours[hour] = ms }
        val matches = totals.keys.mapNotNull { id -> current.positions[id]?.let { current.songs[it] } }.sortedByDescending { totals[it.id] }
        return ListeningWindow(period, firstDay, totals, hours, matches)
    }

    fun scan(root: File): Int = commitScans(prepareScan(root).map { it.read() })

    fun rescan(): Int = commitScans(prepareScan(null).map { it.read() })

    internal fun prepareScan(root: File?): List<ScanRequest> {
        val existing = roots()
        if (root == null) return existing.map { planScan(File(it)) }
        val canonical = root.toPath().toRealPath()
        require(canonical.toFile().isDirectory)
        require(existing.map { File(it).toPath() }.none { it != canonical && (it.startsWith(canonical) || canonical.startsWith(it)) }) {
            "音乐目录不能重叠"
        }
        return listOf(planScan(canonical.toFile()))
    }

    private fun planScan(root: File): ScanRequest {
        val stamps = mutableMapOf<String, String>()
        db.prepareStatement("SELECT id,scan_stamp FROM songs WHERE root=?").use { query ->
            query.setString(1, root.path)
            query.executeQuery().use { rows ->
                while (rows.next()) stamps[rows.getString(1)] = rows.getString(2)
            }
        }
        return ScanRequest(root, stamps)
    }

    internal fun commitScans(plans: List<ScanChanges>): Int =
        db.transaction {
            for (plan in plans) {
                checkActive()
                db.update("INSERT OR IGNORE INTO roots VALUES(?)", plan.root.path)
                if (plan.changed.isNotEmpty()) upsert(plan)
                db.prepareStatement("DELETE FROM songs WHERE id=? AND root=?").use { delete ->
                    for (id in plan.removed) {
                        checkActive()
                        delete.setString(1, id)
                        delete.setString(2, plan.root.path)
                        delete.executeUpdate()
                    }
                }
            }
            if (plans.any { it.changed.isNotEmpty() || it.removed.isNotEmpty() }) {
                db.applyLinks()
                historyKeys = null
            }
            plans.sumOf { it.tracks }
        }

    private fun upsert(plan: ScanChanges) {
        val columns = "id,uri,source,folder,title,artist,album,album_artist,track,disc,duration,format,cover,lyrics_source,start,end,imported_at,release_year,root,fingerprint,scan_stamp"
        val names = columns.split(',')
        val assignments =
            names.filterNot { it == "id" || it == "imported_at" }.joinToString { "$it=excluded.$it" }
        val sql = "INSERT INTO songs($columns) VALUES(${names.joinToString { "?" }}) ON CONFLICT(id) DO UPDATE SET $assignments"
        db.prepareStatement(sql).use { insert ->
            for (song in plan.changed) {
                checkActive()
                with(song) {
                    val values =
                        listOf(
                            id,
                            uri,
                            sourceUri,
                            folder,
                            title,
                            artist,
                            album,
                            albumArtist,
                            track,
                            disc,
                            duration,
                            format,
                            cover,
                            lyricsSource,
                            start,
                            end,
                            importedAt,
                            releaseYear,
                            plan.root.path,
                            fingerprint(),
                            lyricsVersion,
                        )
                    values.forEachIndexed { index, value -> insert.setObject(index + 1, value) }
                    insert.executeUpdate()
                }
            }
        }
    }

    fun removeRoot(root: File) {
        // Scans store the real path. Windows also supplies short (8.3) directory names.
        // A stored path must remain removable even when the disk is disconnected.
        val path = roots().firstOrNull { File(it) == root.absoluteFile } ?: root.toPath().toRealPath().toString()
        historyKeys = null
        db.transaction {
            require(db.update("DELETE FROM roots WHERE path=?", path) == 1)
            db.applyLinks()
        }
    }

    fun setFavorite(
        id: String,
        favorite: Boolean,
    ) {
        db.transaction {
            val reference = db.captureLink(id)
            db.update("UPDATE backup_song_links SET favorite=? WHERE reference=?", if (favorite) 1 else 0, reference)
        }
    }

    private class Playlists(
        val songs: Map<String, List<String>>,
        val ids: Map<String, String>,
    )

    internal fun updatedPlaylists(before: LibrarySnapshot): LibrarySnapshot {
        val lists = readPlaylists()
        return before.copy(playlists = lists.songs, playlistIds = lists.ids)
    }

    private fun readPlaylists(): Playlists {
        val result = linkedMapOf<String, MutableList<String>>()
        val stableIds = linkedMapOf<String, String>()
        db
            .rows(
                "SELECT p.playlist_name,p.playlist_id,COALESCE(s.id,'pending:'||i.reference) FROM local_playlists p " +
                    "LEFT JOIN local_playlist_items i USING(playlist_id) LEFT JOIN bindings b USING(reference) " +
                    "LEFT JOIN songs s ON s.id=b.song_id WHERE p.deleted=0 ORDER BY p.rowid,i.position",
            ) { Triple(it.getString(1), it.getString(2), it.getString(3)) }
            .forEach { (name, listId, song) ->
                stableIds[name] = listId
                val ids = result.getOrPut(name) { mutableListOf() }
                if (song != null) ids.add(song)
            }
        return Playlists(result, stableIds)
    }

    fun savePlaylist(
        name: String,
        ids: List<String>,
    ) {
        val clean = name.trim()
        require(clean.length in 1..80 && clean.none(Char::isISOControl))
        require(ids.size <= 1000 && ids.distinct().size == ids.size)
        db.transaction {
            val id =
                db.strings("SELECT playlist_id FROM local_playlists WHERE playlist_name=? AND deleted=0", clean).singleOrNull()
                    ?: UUID.randomUUID().toString().also { db.update("INSERT INTO local_playlists VALUES(?,?,0)", it, clean) }
            val pending = db.strings("SELECT reference FROM local_playlist_items WHERE playlist_id=?", id).toSet()
            db.update("DELETE FROM local_playlist_items WHERE playlist_id=?", id)
            ids.forEachIndexed { index, song ->
                val reference =
                    if (song.startsWith("pending:")) {
                        song.removePrefix("pending:").also { require(it in pending) }
                    } else {
                        db.captureLink(song)
                    }
                db.update("INSERT INTO local_playlist_items VALUES(?,?,?)", id, reference, index)
            }
        }
    }

    fun deletePlaylist(name: String) {
        db.transaction {
            db.update("DELETE FROM local_playlist_items WHERE playlist_id IN (SELECT playlist_id FROM local_playlists WHERE playlist_name=? AND deleted=0)", name)
            db.update("UPDATE local_playlists SET deleted=1,playlist_name='' WHERE playlist_name=? AND deleted=0", name)
        }
    }

    private data class Checkpoint(
        val index: Int,
        val position: Long,
        val repeat: Int,
        val shuffle: Boolean,
    )

    fun checkpoint(
        queue: List<String>,
        currentId: String?,
        positionMs: Long,
        currentIndex: Int = -1,
        repeat: Int = 2,
        shuffle: Boolean = false,
    ) {
        val index =
            when {
                currentId == null -> -1
                queue.getOrNull(currentIndex) == currentId -> currentIndex
                else -> queue.indexOf(currentId)
            }
        val changed = queue != lastQueue
        db.transaction {
            if (changed) {
                db.update("DELETE FROM queue")
                db.prepareStatement("INSERT INTO queue VALUES(?,?)").use { statement ->
                    queue.forEachIndexed { i, song ->
                        statement.setInt(1, i)
                        statement.setString(2, song)
                        statement.executeUpdate()
                    }
                }
            }
            db.update("INSERT OR REPLACE INTO player VALUES(1,?,?,?,?)", index, positionMs.coerceAtLeast(0), repeat, if (shuffle) 1 else 0)
        }
        if (changed) lastQueue = queue.toList()
    }

    fun recordListening(
        id: String,
        millis: Long,
    ) {
        if (millis <= 0) return
        val song = db.rows("$READ_SONGS WHERE s.id=?", id) { it.song() }.singleOrNull() ?: return
        recordListening(song, millis)
    }

    /** Online playback records only the credit fields and portable key. No URL or session is stored. */
    fun recordListening(
        song: Song,
        millis: Long,
    ) {
        if (millis > 0) db.transaction { db.record(song, millis) }
    }

    internal fun manualLyrics(id: String): String? = db.strings("SELECT original FROM backup_song_links JOIN bindings USING(reference) WHERE song_id=?", id).singleOrNull()

    fun lyrics(song: Song): List<LyricLine> = loadLyrics(song, manualLyrics(song.id))

    fun cover(song: Song) = loadCover(song)

    fun cachedTranslation(
        song: Song,
        lines: List<LyricLine>,
        model: String,
    ): List<String>? {
        if (lines.isEmpty()) return null
        val link =
            db
                .rows("SELECT aliases,translated FROM backup_song_links JOIN bindings USING(reference) WHERE song_id=?", song.id) {
                    it.getString(1) to it.getString(2)
                }.singleOrNull()
        NeteaseLyrics.translations(lines, link?.second.orEmpty())?.let { return it }
        val identities = (listOf(song.id) + link?.first?.let(::aliasList).orEmpty()).distinct()
        val compatible =
            when (model) {
                TranslationModels.FLASH_ALIAS -> listOf(model, TranslationModels.AUTO_FLASH, "deepseek-v4-flash", "deepseek-chat", "deepseek-reasoner")
                "deepseek-v4-pro" -> listOf(model, TranslationModels.AUTO_PRO)
                else -> listOf(model)
            }
        for (id in identities) {
            for (selection in compatible) {
                val key = translationKey(id, lines, selection)
                val body = db.strings("SELECT body FROM translations WHERE cache_key=?", key).singleOrNull() ?: continue
                val translated = JSONArray(body)
                if (translated.length() == lines.size) return List(lines.size) { translated.getString(it) }
            }
        }
        return null
    }

    fun saveTranslation(
        song: Song,
        lines: List<LyricLine>,
        model: String,
        translated: List<String>,
    ) {
        require(lines.size in 1..3000 && translated.size == lines.size && translated.none { it.isBlank() })
        val body = JSONArray(translated).toString()
        require(body.length <= 2_000_000)
        db.update("INSERT OR REPLACE INTO translations VALUES(?,?)", translationKey(song.id, lines, model), body)
    }

    private fun translationKey(
        id: String,
        lines: List<LyricLine>,
        model: String,
    ): String {
        val text = lines.joinToString { it.time.toString() + ":" + it.text }
        return digest("$id|$text|$model|" + DesktopAi.STYLE + "|zh-CN|android-lyrics-v1")
    }

    fun exportBackup(file: File) {
        db.exportPersonal(file)
    }

    fun importBackup(file: File) {
        db.transaction { db.importPersonal(file) }
        historyKeys = null
    }

    override fun close() = db.close()
}

private fun Connection.historyKeys(songs: List<Song>): Map<String, String> {
    val ids = songs.associate { "local:" + digest(it.id) to it.id }.toMutableMap()
    rows(
        "SELECT l.aliases,b.song_id FROM backup_song_links l JOIN bindings b USING(reference) JOIN songs s ON b.song_id=s.id",
    ) { it.getString(1) to it.getString(2) }.forEach { (aliases, id) ->
        for (alias in aliasList(aliases)) ids.putIfAbsent("local:" + digest(alias), id)
    }
    return ids
}

internal class ListeningWindow(
    val period: ListeningPeriod?,
    val firstDay: LocalDate?,
    val totals: Map<String, Long>,
    val hours: List<Long>,
    val tracks: List<Song>,
) {
    val total = totals.values.sum()
    val local = tracks.sumOf { totals.getValue(it.id) }
    val artists =
        tracks
            .groupBy { it.artist }
            .values
            .map { songs -> songs to songs.sumOf { totals.getValue(it.id) } }
            .sortedByDescending { it.second }
            .take(30)
}

private fun Connection.stats(
    ids: Map<String, String>,
    period: ListeningPeriod?,
): Map<String, Long> {
    val totals = mutableMapOf<String, Long>()
    rows(
        "SELECT t.music_key,SUM(s.millis) FROM listening_song_day s JOIN listening_tracks t ON t.id=s.track " +
            "WHERE s.day >= ? AND s.day < ? GROUP BY s.track",
        period?.start?.toEpochDay() ?: Long.MIN_VALUE,
        period?.end?.toEpochDay() ?: Long.MAX_VALUE,
    ) {
        it.getString(1) to it.getLong(2)
    }.forEach { (key, millis) ->
        val song = ids[key] ?: key
        totals[song] = totals.getOrDefault(song, 0L) + millis
    }
    return totals
}

private fun Connection.record(
    song: Song,
    millis: Long,
) {
    require(millis <= 100_000_000)
    val track = song.listeningTrack()
    val zone = ZoneId.systemDefault()
    val end = Instant.now()
    var cursor = end.minusMillis(millis)
    val first = cursor.atZone(zone).toLocalDate().toEpochDay()
    update(
        "INSERT OR IGNORE INTO listening_tracks(music_key,title,artist_key,artist,album_key,album,first_day) VALUES(?,?,?,?,?,?,?)",
        track.key,
        track.title,
        track.artistKey,
        track.artist,
        track.albumKey,
        track.album,
        first,
    )
    val id = rows("SELECT id FROM listening_tracks WHERE music_key=?", track.key) { it.getLong(1) }.single()
    while (cursor < end) {
        val local = cursor.atZone(zone)
        val until =
            minOf(
                end,
                local
                    .withMinute(0)
                    .withSecond(0)
                    .withNano(0)
                    .plusHours(1)
                    .toInstant(),
            )
        val elapsed = until.toEpochMilli() - cursor.toEpochMilli()
        val day = local.toLocalDate().toEpochDay()
        update("INSERT INTO listening_song_day VALUES(?,?,1,?) ON CONFLICT DO UPDATE SET millis=millis+excluded.millis", day, id, elapsed)
        update("INSERT INTO listening_hour VALUES(?,?,1,?) ON CONFLICT DO UPDATE SET millis=millis+excluded.millis", day, local.hour, elapsed)
        cursor = until
    }
}
