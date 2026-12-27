package com.longzhousz.ami.desktop

import com.google.gson.Strictness
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import com.google.gson.stream.JsonWriter
import com.longzhousz.ami.core.ModelProvider
import com.longzhousz.ami.core.Song
import com.longzhousz.ami.core.TranslationModels
import com.longzhousz.ami.core.digest
import org.json.JSONArray
import java.io.File
import java.io.FilterInputStream
import java.io.InputStream
import java.io.InputStreamReader
import java.io.StringWriter
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.sql.Connection

private const val MAX_BYTES = 64L * 1024 * 1024

/** This list is the wire format of Android PersonalDataBackup. Local paths and playback state never enter it. */
private class Table(
    val name: String,
    val definition: String,
    val constraint: String = "",
    val limit: Int = 50_000,
) {
    val fields = definition.split(',')
    val columns = fields.map { it.substringBefore(' ') }
}

private val tables =
    listOf(
        Table("listening_origins", "id INTEGER PRIMARY KEY,source TEXT NOT NULL UNIQUE"),
        Table("listening_tracks", "id INTEGER PRIMARY KEY,music_key TEXT NOT NULL UNIQUE,title TEXT NOT NULL,artist_key TEXT NOT NULL,artist TEXT NOT NULL,album_key TEXT NOT NULL,album TEXT NOT NULL,cover TEXT,first_day INTEGER NOT NULL"),
        Table("listening_song_day", "day INTEGER NOT NULL,track INTEGER NOT NULL,origin INTEGER NOT NULL,millis INTEGER NOT NULL", ",PRIMARY KEY(day,track,origin)", 400_000),
        Table("listening_hour", "day INTEGER NOT NULL,hour INTEGER NOT NULL,origin INTEGER NOT NULL,millis INTEGER NOT NULL", ",PRIMARY KEY(day,hour,origin)", 400_000),
        Table("listening_status", "singleton INTEGER PRIMARY KEY,incomplete INTEGER NOT NULL", limit = 1),
        Table("backup_song_links", "reference TEXT PRIMARY KEY,fingerprint TEXT NOT NULL,title TEXT NOT NULL,artist TEXT NOT NULL,album TEXT NOT NULL,duration INTEGER NOT NULL,start INTEGER NOT NULL,end INTEGER,track INTEGER NOT NULL,disc INTEGER NOT NULL,favorite INTEGER NOT NULL,user_order INTEGER,original TEXT NOT NULL,translated TEXT NOT NULL,name TEXT NOT NULL,aliases TEXT NOT NULL"),
        Table("translations", "cache_key TEXT PRIMARY KEY,body TEXT NOT NULL"),
        Table("netease_lyrics", "music_id TEXT PRIMARY KEY,original TEXT NOT NULL,translated TEXT NOT NULL,name TEXT NOT NULL"),
        Table("local_playlists", "playlist_id TEXT PRIMARY KEY,playlist_name TEXT NOT NULL,deleted INTEGER NOT NULL"),
        Table("local_playlist_items", "playlist_id TEXT NOT NULL,reference TEXT NOT NULL,position INTEGER NOT NULL", ",PRIMARY KEY(playlist_id,position),UNIQUE(playlist_id,reference)"),
    ).associateBy { it.name }

internal fun Connection.createPortableTables(staging: Boolean) {
    val prefix = if (staging) "CREATE TEMP TABLE incoming_" else "CREATE TABLE "
    tables.values.forEach { update(prefix + it.name + "(" + it.definition + it.constraint + ")") }
}

internal fun Song.fingerprint(): String {
    // Android JSONStringer escapes slashes but keeps typographic punctuation such as ’ and —.
    // Desktop org.json would instead emit Unicode escape sequences for these characters.
    val metadata = StringWriter()
    JsonWriter(metadata).use { json ->
        json.beginArray()
        for (value in listOf(title, artist, album)) json.value(value.trim().lowercase())
        json
            .value(duration)
            .value(start)
            .value(end)
            .value(track.toLong())
            .value(disc.toLong())
        json.endArray()
    }
    return digest(metadata.toString().replace("/", "\\/"))
}

internal fun Connection.captureLink(id: String): String {
    val linked = strings("SELECT reference FROM bindings b JOIN songs s ON s.id=b.song_id WHERE s.id=?", id).singleOrNull()
    if (linked != null) return linked
    // A removed file may have been replaced by a different recording at the exact same path.
    // Keep its pending playlist reference intact. Do not adopt its annotations for the new song.
    val reference =
        if (strings("SELECT 1 FROM backup_song_links WHERE reference=?", id).isEmpty()) {
            id
        } else {
            digest(
                java.util.UUID
                    .randomUUID()
                    .toString(),
            )
        }
    require(update("INSERT INTO backup_song_links SELECT ?, $LINK_FIELDS FROM songs WHERE id=?", reference, id) == 1)
    update("INSERT INTO bindings VALUES(?,?)", reference, id)
    return reference
}

private const val LINK_FIELDS = "fingerprint,title,artist,album,duration,start,end,track,disc,0,NULL,'','','',json_array(id)"

// A rescan can keep the same file ID after a tag edit. Keep references, aliases, overrides and missing tracks intact.
private fun Connection.captureLinks() {
    val fields = listOf("fingerprint", "title", "artist", "album", "duration", "start", "end", "track", "disc")
    val current = fields.joinToString { "s.$it" }
    val previous = fields.joinToString { "l.$it" }
    update(
        "UPDATE backup_song_links AS l SET (" + fields.joinToString() + ") = ($current) " +
            "FROM bindings b JOIN songs s ON s.id=b.song_id WHERE l.reference=b.reference AND ($previous) IS NOT ($current)",
    )
    val unbound = "NOT EXISTS(SELECT 1 FROM bindings WHERE song_id=songs.id)"
    val collisions = strings("SELECT id FROM songs WHERE $unbound AND id IN (SELECT reference FROM backup_song_links)")
    for (id in collisions) {
        checkActive()
        captureLink(id)
    }
    update("INSERT INTO backup_song_links SELECT id,$LINK_FIELDS FROM songs WHERE $unbound")
    update("INSERT INTO bindings SELECT id,id FROM songs WHERE $unbound")
}

internal fun Connection.applyLinks() {
    update("DELETE FROM bindings WHERE NOT EXISTS(SELECT 1 FROM songs WHERE id=bindings.song_id)")
    val pending =
        rows(
            "SELECT l.reference,l.fingerprint,l.aliases FROM backup_song_links l LEFT JOIN bindings b USING(reference) WHERE b.reference IS NULL",
        ) { Triple(it.getString(1), it.getString(2), it.getString(3)) }
    if (pending.isEmpty()) return
    val counts = rows("SELECT fingerprint,COUNT(*) FROM backup_song_links GROUP BY fingerprint") { it.getString(1) to it.getInt(2) }.toMap()
    val candidates = rows("SELECT fingerprint,id FROM songs") { it.getString(1) to it.getString(2) }.groupBy({ it.first }, { it.second })
    val taken = strings("SELECT song_id FROM bindings").toMutableSet()
    for ((reference, fingerprint, encoded) in pending) {
        checkActive()
        val aliases = aliasList(encoded)
        val matches = candidates[fingerprint].orEmpty()
        val selected = aliases.singleOrNull { it in matches } ?: matches.singleOrNull()?.takeIf { counts[fingerprint] == 1 } ?: continue
        if (!taken.add(selected)) continue
        update("INSERT INTO bindings VALUES(?,?)", reference, selected)
        val updated = (aliases + selected).distinct().takeLast(32)
        update("UPDATE backup_song_links SET aliases=? WHERE reference=?", JSONArray(updated).toString(), reference)
    }
}

internal fun Connection.exportPersonal(file: File) {
    require(file.extension.equals("json", true))
    val path = file.toPath().toAbsolutePath()
    val temp = Files.createTempFile(path.parent, ".ami-", ".tmp")
    try {
        transaction {
            captureLinks()
            validateTables(staging = false)
            writeDocument(temp)
            require(Files.size(temp) <= MAX_BYTES)
        }
        // A cancelled or failed transaction must never replace the user's previous backup.
        checkActive()
        Files.move(temp, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    } finally {
        Files.deleteIfExists(temp)
    }
}

private fun Connection.writeDocument(temp: Path) {
    JsonWriter(temp.toFile().bufferedWriter()).use { writer ->
        val settings = rows("SELECT name,value FROM android_preferences") { it.getString(1) to it.getString(2) }
        val version = maxOf(2L, settings.maxOfOrNull { validateSetting(it.first, it.second) } ?: 1L)
        writer
            .beginObject()
            .name("format")
            .value("ami.personal")
            .name("version")
            .value(version)
        writer.name("settings").beginObject()
        for ((name, value) in settings) writer.name(name).value(value)
        writer.endObject().name("tables").beginObject()
        for (table in tables.values) {
            writer.name(table.name).beginArray()
            var count = 0
            createStatement().use { statement ->
                statement.executeQuery("SELECT " + table.columns.joinToString() + " FROM " + table.name).use { rows ->
                    while (rows.next()) {
                        checkActive()
                        require(++count <= table.limit)
                        writer.beginArray()
                        for (i in table.fields.indices) {
                            when {
                                rows.getObject(i + 1) == null -> {
                                    writer.nullValue()
                                }

                                table.fields[i].contains("INTEGER") -> {
                                    val number = rows.getLong(i + 1)
                                    require(number in 0..999_999_999_999_999_999L)
                                    writer.value(number)
                                }

                                else -> {
                                    val text = rows.getString(i + 1)
                                    validateText(table.columns[i], text)
                                    writer.value(text)
                                }
                            }
                        }
                        writer.endArray()
                        if (count % 128 == 0) require(Files.size(temp) <= MAX_BYTES)
                    }
                }
            }
            writer.endArray()
        }
        writer.endObject().endObject()
    }
}

// A file on removable storage can grow between the initial size check and the last read.
private class BackupInput(
    input: InputStream,
) : FilterInputStream(input) {
    private var count = 0L

    override fun read(): Int = super.read().also { if (it != -1) require(++count <= MAX_BYTES) }

    override fun read(
        bytes: ByteArray,
        offset: Int,
        length: Int,
    ): Int =
        super.read(bytes, offset, length).also {
            if (it > 0) count += it
            require(count <= MAX_BYTES)
        }
}

internal fun Connection.importPersonal(file: File) {
    require(file.isFile && file.length() in 1..MAX_BYTES)
    createPortableTables(staging = true)
    val decoder = Charsets.UTF_8.newDecoder()
    JsonReader(InputStreamReader(BackupInput(file.inputStream().buffered()), decoder)).use { reader ->
        reader.strictness = Strictness.STRICT
        var version = 0L
        var minimum = 1L
        var imported = emptySet<String>()
        val fields =
            reader.obj { key ->
                when (key) {
                    "format" -> {
                        require(reader.nextString() == "ami.personal")
                    }

                    "version" -> {
                        version = reader.integer()
                    }

                    "settings" -> {
                        reader.obj { setting ->
                            require(reader.peek() == JsonToken.STRING)
                            val value = reader.nextString()
                            minimum = maxOf(minimum, validateSetting(setting, value))
                            update("INSERT OR IGNORE INTO android_preferences VALUES(?,?)", setting, value)
                        }
                    }

                    "tables" -> {
                        imported = reader.obj { name -> readTable(reader, tables.getValue(name)) }
                    }

                    else -> {
                        error("未知备份字段")
                    }
                }
            }
        require(reader.peek() == JsonToken.END_DOCUMENT && fields.size == 4 && version in minimum..4)
        val expected = if (version == 1L) tables.keys - setOf("local_playlists", "local_playlist_items") else tables.keys
        require(imported == expected)
    }
    validateTables(staging = true)
    mergeStage()
    for (table in tables.keys) update("DROP TABLE incoming_$table")
    applyLinks()
}

private fun JsonReader.obj(onKey: (String) -> Unit): Set<String> {
    val seen = mutableSetOf<String>()
    beginObject()
    while (hasNext()) {
        val key = nextName()
        require(seen.add(key))
        onKey(key)
    }
    endObject()
    return seen
}

private val integer = Regex("-?(0|[1-9][0-9]{0,17})")

private fun JsonReader.integer(): Long {
    require(peek() == JsonToken.NUMBER)
    return nextString().also { require(integer.matches(it)) }.toLong()
}

private fun Connection.readTable(
    reader: JsonReader,
    table: Table,
) {
    reader.beginArray()
    var row = 0
    val sql = "INSERT INTO incoming_" + table.name + " VALUES(" + table.fields.joinToString { "?" } + ")"
    prepareStatement(sql).use { insert ->
        while (reader.hasNext()) {
            checkActive()
            require(++row <= table.limit)
            reader.beginArray()
            for ((i, field) in table.fields.withIndex()) {
                when {
                    reader.peek() == JsonToken.NULL -> {
                        require(!field.contains("NOT NULL") && !field.contains("PRIMARY KEY"))
                        reader.nextNull()
                        insert.setObject(i + 1, null)
                    }

                    field.contains("INTEGER") -> {
                        insert.setLong(i + 1, reader.integer())
                    }

                    else -> {
                        require(reader.peek() == JsonToken.STRING)
                        val text = reader.nextString()
                        validateText(table.columns[i], text)
                        insert.setString(i + 1, text)
                    }
                }
            }
            reader.endArray()
            insert.executeUpdate()
        }
    }
    reader.endArray()
}

private val identifier = Regex("[A-Za-z0-9_:-]{1,160}")
private val hash = Regex("[a-f0-9]{64}")
private val uuid = Regex("[a-f0-9]{8}(-[a-f0-9]{4}){3}-[a-f0-9]{12}")
private val picture = Regex("https://p[1-4]\\.music\\.126\\.net/[^?#\\s]{1,1900}")
internal val privateText = Regex("""(?i)(?:\b[a-z]:[\\/]|file:/|content://|\\\\[^\\\s]+\\|(?:^|\s)/(?:Users|home|mnt|workspace|storage|sdcard)/|sk-[a-z0-9_-]{16,}|(?:authorization|cookie|api[-_]?key|music_u)\s*[:=])""")

private fun stringArray(
    value: String,
    limit: Int,
): List<String> =
    JsonReader(value.reader()).use { reader ->
        reader.strictness = Strictness.STRICT
        reader.beginArray()
        val result = mutableListOf<String>()
        while (reader.hasNext()) {
            require(result.size < limit && reader.peek() == JsonToken.STRING)
            result.add(reader.nextString())
        }
        reader.endArray()
        require(reader.peek() == JsonToken.END_DOCUMENT)
        result
    }

internal fun aliasList(value: String) = stringArray(value, 32)

private fun validateText(
    column: String,
    value: String,
) {
    require(value.length <= 2_000_000)
    if (column != "cover" && column != "body") require(!privateText.containsMatchIn(value))
    when (column) {
        "reference", "music_key", "artist_key", "album_key" -> require(identifier.matches(value))
        "fingerprint", "cache_key" -> require(hash.matches(value))
        "source", "playlist_id" -> require(uuid.matches(value))
        "playlist_name" -> require(value.length <= 80 && value == value.trim() && value.none(Char::isISOControl))
        "cover" -> require(picture.matches(value))
        "music_id" -> require(Regex("[0-9]{1,20}").matches(value))
        "title", "artist", "album", "name" -> require(value.length <= 2048)
        "aliases" -> require(aliasList(value).let { it.isNotEmpty() && it.all(identifier::matches) })
        "body" -> require(stringArray(value, 3000).none(privateText::containsMatchIn))
    }
}

private fun Connection.validateTables(staging: Boolean) {
    val prefix = if (staging) "incoming_" else ""

    fun empty(sql: String) = require(strings("$sql LIMIT 1").isEmpty())
    empty("SELECT 1 FROM ${prefix}listening_origins WHERE id<1")
    empty("SELECT 1 FROM ${prefix}listening_tracks WHERE id<1 OR first_day NOT BETWEEN 0 AND 85000")
    empty("SELECT 1 FROM ${prefix}listening_status WHERE singleton<>1 OR incomplete NOT IN (0,1)")
    empty(
        "SELECT 1 FROM ${prefix}listening_song_day s LEFT JOIN ${prefix}listening_tracks t ON t.id=s.track LEFT JOIN ${prefix}listening_origins o ON o.id=s.origin " +
            "WHERE t.id IS NULL OR o.id IS NULL OR s.day NOT BETWEEN 0 AND 85000 OR s.millis NOT BETWEEN 1 AND 100000000",
    )
    empty(
        "SELECT 1 FROM ${prefix}listening_hour h LEFT JOIN ${prefix}listening_origins o ON o.id=h.origin " +
            "WHERE o.id IS NULL OR h.day NOT BETWEEN 0 AND 85000 OR h.hour NOT BETWEEN 0 AND 23 OR h.millis NOT BETWEEN 1 AND 100000000",
    )
    empty(
        "SELECT 1 FROM ${prefix}backup_song_links WHERE duration NOT BETWEEN 0 AND 604800000 OR start NOT BETWEEN 0 AND 604800000 " +
            "OR end<start OR end>604800000 OR track NOT BETWEEN 0 AND 100000 OR disc NOT BETWEEN 0 AND 100000 OR favorite NOT IN (0,1) OR user_order<0",
    )
    empty("SELECT 1 FROM ${prefix}local_playlists WHERE deleted NOT IN (0,1) OR (length(playlist_name)=0)<>(deleted=1)")
    empty(
        "SELECT 1 FROM ${prefix}local_playlist_items i LEFT JOIN ${prefix}local_playlists p USING(playlist_id) LEFT JOIN ${prefix}backup_song_links l USING(reference) " +
            "WHERE p.playlist_id IS NULL OR p.deleted=1 OR l.reference IS NULL OR i.position NOT BETWEEN 0 AND 2147483647",
    )
    empty("SELECT 1 FROM ${prefix}local_playlist_items GROUP BY playlist_id HAVING COUNT(*)>1000")
    val daily = "SELECT day,origin,SUM(millis) FROM ${prefix}listening_song_day GROUP BY day,origin"
    val hourly = "SELECT day,origin,SUM(millis) FROM ${prefix}listening_hour GROUP BY day,origin"
    empty("$daily EXCEPT $hourly")
    empty("$hourly EXCEPT $daily")
}

private fun Connection.mergeStage() {
    update("INSERT OR IGNORE INTO listening_origins(source) SELECT source FROM incoming_listening_origins")
    val fields = "music_key,title,artist_key,artist,album_key,album,cover,first_day"
    update(
        "INSERT INTO listening_tracks($fields) SELECT $fields FROM incoming_listening_tracks WHERE true " +
            "ON CONFLICT(music_key) DO UPDATE SET first_day=MIN(first_day,excluded.first_day)",
    )
    update(
        "INSERT INTO listening_song_day SELECT s.day,t.id,o.id,s.millis FROM incoming_listening_song_day s " +
            "JOIN incoming_listening_tracks a ON s.track=a.id JOIN listening_tracks t USING(music_key) " +
            "JOIN incoming_listening_origins b ON s.origin=b.id JOIN listening_origins o USING(source) WHERE true " +
            "ON CONFLICT DO UPDATE SET millis=MAX(millis,excluded.millis)",
    )
    update(
        "INSERT INTO listening_hour SELECT h.day,h.hour,o.id,h.millis FROM incoming_listening_hour h " +
            "JOIN incoming_listening_origins b ON h.origin=b.id JOIN listening_origins o USING(source) WHERE true " +
            "ON CONFLICT DO UPDATE SET millis=MAX(millis,excluded.millis)",
    )
    update("UPDATE listening_status SET incomplete=1 WHERE EXISTS(SELECT 1 FROM incoming_listening_status WHERE incomplete=1)")
    for (table in listOf("backup_song_links", "translations", "netease_lyrics")) update("INSERT OR IGNORE INTO $table SELECT * FROM incoming_$table")
    val names = strings("SELECT playlist_name FROM local_playlists WHERE deleted=0").toMutableSet()
    val newLists =
        rows(
            "SELECT playlist_id,playlist_name,deleted FROM incoming_local_playlists WHERE playlist_id NOT IN(SELECT playlist_id FROM local_playlists)",
        ) { Triple(it.getString(1), it.getString(2), it.getInt(3)) }
    for ((id, originalName, deleted) in newLists) {
        checkActive()
        var name = originalName
        var serial = 2
        while (deleted == 0 && !names.add(name)) {
            val suffix = " (" + serial++ + ")"
            name = originalName.take(80 - suffix.length) + suffix
        }
        update("INSERT INTO local_playlists VALUES(?,?,?)", id, name, deleted)
        update("INSERT INTO local_playlist_items SELECT * FROM incoming_local_playlist_items WHERE playlist_id=?", id)
    }
}

// Android-only preferences are checked but never grant capabilities or change desktop credentials.
private fun validateSetting(
    key: String,
    value: String,
): Long {
    require(!privateText.containsMatchIn(value))
    val providers = ModelProvider.entries.map { it.id }
    val provider = key.substringBefore('.').takeIf { it in providers && it != "deepseek" }
    val field = if (provider == null) key else key.substringAfter('.')
    if (provider != null) require(field in setOf("translationModels.autoUpdate", "translationModels.selection", "chatModel"))
    require(
        when (field) {
            "style" -> value.length <= 10_000
            "theme" -> value in setOf("system", "light", "dark")
            "listeningScale" -> value in setOf("WEEK", "MONTH", "YEAR")
            "motionTempo" -> value in setOf("default", "quick")
            "onlineCacheLimit" -> value.toLongOrNull() in listOf(256, 512, 1024, 2048, 4096, 8192).map { it * 1024L * 1024 }
            "translationModels.autoUpdate" -> value in setOf("true", "false")
            "modelProvider" -> value in providers
            "translationModels.selection" -> if (provider == null) TranslationModels.validSelection(value) else ModelProvider.fromId(provider).acceptsModel(value)
            "chatModel" -> ModelProvider.fromId(provider).acceptsModel(value)
            else -> false
        },
    )
    return when {
        key == "motionTempo" -> 4L
        provider != null || field == "chatModel" || field == "modelProvider" -> 3L
        else -> 1L
    }
}
