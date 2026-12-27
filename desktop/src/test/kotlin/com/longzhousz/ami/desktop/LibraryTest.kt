package com.longzhousz.ami.desktop

import com.longzhousz.ami.core.Song
import com.longzhousz.ami.core.digest
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.sql.DriverManager
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

class LibraryTest {
    @get:Rule
    val temporary = TemporaryFolder()

    /** A two-second PCM silence fixture, no files copied from the developer's music library. */
    private fun File.silence(name: String = "sample"): File {
        val buffer = ByteBuffer.allocate(32044).order(ByteOrder.LITTLE_ENDIAN)
        buffer
            .put("RIFF".toByteArray())
            .putInt(32036)
            .put("WAVEfmt ".toByteArray())
            .putInt(16)
        buffer
            .putShort(1)
            .putShort(1)
            .putInt(8000)
            .putInt(16000)
            .putShort(2)
            .putShort(16)
        buffer.put("data".toByteArray()).putInt(32000)
        return resolve("$name.wav").apply { writeBytes(buffer.array()) }
    }

    @Test
    fun cancellationBeforeCommitAndEmptyRescanDoNotReplaceTheSnapshot() =
        runBlocking {
            val original = temporary.newFolder()
            original.silence()
            val addition = temporary.newFolder()
            repeat(12) { addition.silence("new$it") }
            val home = temporary.newFolder()
            Library(home).use { it.scan(original) }
            withContext(Dispatchers.Main) {
                val model = DesktopModel(home)
                try {
                    withTimeout(6000) {
                        while (model.busy) delay(5)
                        val before = model.data
                        model.scan(addition)
                        assertTrue(model.busy)
                        model.cancelScan()
                        while (model.busy) delay(5)
                        assertSame(before, model.data)
                        assertEquals(desktopText("scan.cancelled"), model.notice)
                        assertEquals(null, model.scanProgress.value)
                        model.refresh()
                        while (model.busy) delay(5)
                        assertSame(before, model.data)
                        model.adjustVolume(.32f)
                        model.toggleMute()
                        assertEquals(0f, model.volume)
                    }
                } finally {
                    model.shutdown()
                }
            }
            Library(home).use { assertEquals(1, it.snapshot().roots.size) }
            val saved = DesktopOptions.read(home)
            assertTrue(saved.muted)
            assertEquals(.32f, saved.gain)
            assertEquals(saved, saved.withVolume(Float.NaN))
        }

    @Test
    fun rapidHeartsOnlyReplaceTheAffectedSongsAndPersistTheLastIntent() =
        runBlocking {
            val root = temporary.newFolder()
            repeat(5) { root.silence("song$it") }
            val home = temporary.newFolder()
            Library(home).use { it.scan(root) }
            val expected =
                withContext(Dispatchers.Main) {
                    val model = DesktopModel(home)
                    try {
                        withTimeout(6000) {
                            while (model.busy) delay(10)
                            val before = model.data
                            val first = before.songs[0]
                            val second = before.songs[1]
                            model.favorite(first, true)
                            model.favorite(first, false)
                            model.favorite(second, true)
                            model.favorite(before.songs[2], true)
                            model.favorite(before.songs[2], false)
                            model.favorite(before.songs[2], true)
                            assertFalse(model.liked(first))
                            assertTrue(model.liked(second))
                            val ids = setOf(second.id, before.songs[2].id)
                            while (model.data.favorites != ids) delay(10)
                            assertTrue(model.data.songs[1].favorite)
                            assertSame(before.songs[3], model.data.songs[3])
                            assertSame(before.positions, model.data.positions)
                            assertSame(before.playlists, model.data.playlists)
                            assertSame(before.stats, model.data.stats)
                            ids
                        }
                    } finally {
                        model.shutdown()
                    }
                }
            Library(home).use { assertEquals(expected, it.snapshot().favorites.toSet()) }
        }

    @Test
    fun newRecordingAtAnOldPathDoesNotOverwriteAWaitingPlaylistEntry() {
        val root = temporary.newFolder()
        root.silence()
        val cue = root.resolve("image.cue")

        fun sheet(title: String) = cue.writeText("FILE \"sample.wav\" WAVE\nTRACK 01 AUDIO\nTITLE \"$title\"\nINDEX 01 00:00:00")
        sheet("甲")
        Library(temporary.newFolder()).use { library ->
            library.scan(root)
            val original = library.snapshot().songs.single()
            assertEquals("甲", original.title)
            library.savePlaylist("原曲", listOf(original.id))
            library.setFavorite(original.id, true)
            library.removeRoot(root.resolve("."))
            assertTrue(library.snapshot().roots.isEmpty())
            assertTrue(library.snapshot().songs.isEmpty())
            sheet("乙")
            library.scan(root)
            val replacement = library.snapshot().songs.single()
            assertEquals("乙", replacement.title)
            assertFalse(replacement.favorite)
            library.savePlaylist("新曲", listOf(replacement.id))
            val file = temporary.newFile("lists.json")
            library.exportBackup(file)
            val tables = JSONObject(file.readText()).getJSONObject("tables")
            assertEquals(2, tables.getJSONArray("backup_song_links").length())
            assertTrue(
                library
                    .snapshot()
                    .playlists
                    .getValue("原曲")
                    .single()
                    .startsWith("pending:"),
            )
            assertEquals(listOf(replacement.id), library.snapshot().playlists.getValue("新曲"))
        }
    }

    @Test
    fun unchangedFilesAndCuesNeverRewriteRowsAndSidecarChangesAreLocal() {
        val music = temporary.newFolder()
        val directory = temporary.newFolder()
        music.silence("unchanged")
        music.silence("tagged")
        music.silence("image")
        val cue = music.resolve("image.cue")
        cue.writeText("FILE \"image.wav\" WAVE\nTRACK 01 AUDIO\nTITLE \"分轨\"\nINDEX 01 00:00:00")
        val lyric = music.resolve("tagged.lrc")
        lyric.writeText("[00:00]原版")
        Library(directory).use { library ->
            assertEquals(3, library.scan(music))
            val before = library.snapshot().songs.associateBy { it.title }
            DriverManager.getConnection("jdbc:sqlite:" + directory.resolve("library.sqlite3")).use { probe ->
                probe.update("CREATE TABLE events(action TEXT, title TEXT)")
                for (action in listOf("DELETE", "UPDATE", "INSERT")) {
                    val row = if (action == "DELETE") "old" else "new"
                    probe.update("CREATE TRIGGER on_$action AFTER $action ON songs BEGIN INSERT INTO events VALUES('$action', $row.title); END")
                }
                assertEquals(3, library.rescan())
                assertEquals(emptyList(), probe.strings("SELECT action FROM events"))
                lyric.writeText("[00:00]编辑后的歌词")
                music.resolve("tagged.jpg").writeBytes(byteArrayOf(1, 2))
                library.rescan()
                assertEquals(listOf("UPDATE tagged"), probe.strings("SELECT action || ' ' || title FROM events"))
                val changed = library.snapshot().songs.single { it.title == "tagged" }
                assertEquals(before.getValue("tagged").importedAt, changed.importedAt)
                assertTrue(changed.lyricsVersion != before.getValue("tagged").lyricsVersion)
                assertEquals("编辑后的歌词", library.lyrics(changed).single().text)
                assertContentEquals(byteArrayOf(1, 2), library.cover(changed))
                assertTrue(cue.delete())
                library.rescan()
                assertEquals(
                    setOf("unchanged", "tagged", "image"),
                    library
                        .snapshot()
                        .songs
                        .map { it.title }
                        .toSet(),
                )
                assertEquals(0, probe.strings("SELECT action FROM events WHERE title='unchanged'").size)
            }
        }
    }

    @Test
    fun versionOneKeepsImportedTimeFavoritesPlaylistHistoryAndDuplicatePosition() {
        val music = temporary.newFolder()
        music.silence()
        val directory = temporary.newFolder()
        val song =
            Library(directory).use { library ->
                library.scan(music)
                val song = library.snapshot().songs.single()
                library.setFavorite(song.id, true)
                library.savePlaylist("老歌", listOf(song.id))
                library.checkpoint(listOf(song.id, song.id), song.id, 738, 1)
                library.recordListening(song.id, 301)
                song
            }
        DriverManager.getConnection("jdbc:sqlite:" + directory.resolve("library.sqlite3")).use { old ->
            // Recreate the 0.1.0 schema exactly, without the scan version.
            if ("scan_stamp" in old.strings("SELECT name FROM pragma_table_info('songs')")) old.update("ALTER TABLE songs DROP COLUMN scan_stamp")
            old.update("UPDATE songs SET imported_at=17")
            old.update("PRAGMA user_version=1")
        }
        Library(directory).use { library ->
            assertEquals(1, library.rescan())
            val state = library.snapshot()
            assertEquals(17, state.songs.single().importedAt)
            assertEquals(setOf(song.id), state.favorites)
            assertEquals(listOf(song.id), state.playlists.getValue("老歌"))
            assertEquals(301L, state.stats.getValue(song.id))
            assertEquals(1, state.currentIndex)
            assertEquals(738, state.positionMs)
        }
    }

    @Test
    fun cueClipsReplaceSourceAndUseRelativeLrcPositions() {
        val root = temporary.newFolder("测试")
        val wav = root.silence()
        root.resolve("sample.lrc").writeText("[00:00.12]开始\n[00:01.33]结束")
        val artwork = byteArrayOf(1, 2, 3)
        root.resolve("folder.png").writeBytes(artwork)
        root.resolve("album.cue").writeText(
            """
            PERFORMER "演奏者"
            TITLE "测试专辑"
            FILE "sample.wav" WAVE
              TRACK 01 AUDIO
                TITLE "上"
                INDEX 01 00:00:00
              TRACK 02 AUDIO
                TITLE "下"
                INDEX 01 00:01:00
            """.trimIndent(),
        )
        Library(temporary.newFolder()).use { library ->
            assertEquals(2, library.scan(root))
            val (first, second) = library.snapshot().songs
            assertEquals(wav.canonicalFile, File(first.uri).canonicalFile)
            assertEquals("测试专辑", first.album)
            assertEquals("演奏者", second.artist)
            assertEquals(1_000L, first.end)
            assertEquals(1_000L, second.start)
            assertEquals(1_000L, second.duration)
            assertEquals("开始", library.lyrics(first).single().text)
            assertEquals(330L, library.lyrics(second).single().time)
            assertContentEquals(artwork, library.cover(first))
            assertEquals(2, library.rescan())
            assertEquals(listOf(first.id, second.id), library.snapshot().songs.map { it.id })
        }
    }

    @Test
    fun reexportRefreshesEditedCueTagsAndKeepsImportedPlaylistAndLyricLinks() {
        val source = temporary.newFolder()
        val destination = temporary.newFolder()
        val file = temporary.newFile("personal.json")
        val cue =
            """
            PERFORMER "艺人"
            TITLE "专辑"
            FILE "sample.wav" WAVE
              TRACK 01 AUDIO
                TITLE "原曲名"
                INDEX 01 00:00:00
            """.trimIndent()
        for (root in listOf(source, destination)) {
            root.silence()
            root.resolve("record.cue").writeText(cue)
        }
        Library(temporary.newFolder()).use { library ->
            library.scan(source)
            val song = library.snapshot().songs.single()
            library.setFavorite(song.id, true)
            library.savePlaylist("曲集", listOf(song.id))
            library.exportBackup(file)
        }
        val backup = JSONObject(file.readText())
        val original = backup.getJSONObject("tables").getJSONArray("backup_song_links").getJSONArray(0)
        original
            .put(11, 5)
            .put(12, "[00:00.10]示例")
            .put(13, "[00:00.10]译文")
            .put(14, "manual.lrc")
        file.writeText(backup.toString())
        Library(temporary.newFolder()).use { library ->
            library.scan(destination)
            library.importBackup(file)
            val edit = cue.replace("原曲名", "L’été — A/B").replace("00:00:00", "00:01:00")
            destination.resolve("record.cue").writeText(edit)
            library.rescan()
            val song = library.snapshot().songs.single()
            library.exportBackup(file)
            val tables = JSONObject(file.readText()).getJSONObject("tables")
            val link = tables.getJSONArray("backup_song_links").getJSONArray(0)
            assertEquals(original.getString(0), link.getString(0))
            assertEquals(link.getString(0), tables.getJSONArray("local_playlist_items").getJSONArray(0).getString(1))
            assertEquals(digest("""["l’été — a\/b","艺人","专辑",1000,1000,2000,1,1]"""), link.getString(1))
            assertEquals("L’été — A/B", link.getString(2))
            assertEquals(1000L, link.getLong(5))
            assertEquals(1000L, link.getLong(6))
            for (column in 10..14) assertEquals(original.get(column), link.get(column))
            assertEquals(listOf(original.getString(0), song.id), JSONArray(link.getString(15)).toList())
        }
        Library(temporary.newFolder()).use { library ->
            library.importBackup(file)
            library.scan(destination)
            val state = library.snapshot()
            val song = state.songs.single()
            assertTrue(song.favorite)
            assertEquals(listOf(song.id), state.playlists["曲集"])
            assertEquals("示例", library.lyrics(song).single().text)
        }
    }

    @Test
    fun invalidCueFallsBackToAudioAndInvalidStoredCountersCannotOverwriteGoodBackup() {
        val root = temporary.newFolder()
        root.silence()
        root.resolve("broken.cue").writeText("FILE \"sample.wav\" WAVE\nTRACK 100001 AUDIO\nINDEX 01 00:00:00")
        val db = temporary.newFolder()
        val backup = temporary.newFile("safe.json")
        Library(db).use { library ->
            library.scan(root)
            val song = library.snapshot().songs.single()
            assertEquals(0, song.track)
            assertEquals("sample", song.title)
            library.recordListening(song, 1000)
            library.exportBackup(backup)
        }
        val good = backup.readBytes()
        // Simulate an older installation containing rows outside Android's accepted ranges.
        val url = "jdbc:sqlite:" + db.resolve("library.sqlite3").absolutePath
        DriverManager.getConnection(url).use { it.update("UPDATE songs SET track=100001") }
        Library(db).use { assertFails { it.exportBackup(backup) } }
        assertContentEquals(good, backup.readBytes())
        DriverManager.getConnection(url).use {
            it.update("UPDATE songs SET track=0")
            it.update("UPDATE listening_hour SET millis=millis+1")
        }
        Library(db).use { assertFails { it.exportBackup(backup) } }
        assertContentEquals(good, backup.readBytes())
        Library(temporary.newFolder()).use {
            it.importBackup(backup)
            assertEquals(
                1000L,
                it
                    .snapshot()
                    .stats.values
                    .sum(),
            )
        }
    }

    @Test
    fun missingRootRollsBackRescanAndRemovalLeavesMediaIntact() {
        val db = temporary.newFolder()
        val music = temporary.newFolder()
        val second = temporary.newFolder()
        val file = music.silence()
        Library(db).use { library ->
            library.scan(music)
            library.scan(second)
            assertFails { library.scan(music.resolve("sub").apply { mkdir() }) }
            val id =
                library
                    .snapshot()
                    .songs
                    .single()
                    .id
            library.setFavorite(id, true)
            library.savePlaylist("常听", listOf(id))
            assertFails { library.savePlaylist("常听", listOf(id, "missing")) }
            library.checkpoint(listOf(id, id), id, 5, 1)
            library.checkpoint(listOf(id, id), id, 123, 1, repeat = 1, shuffle = true)
            library.recordListening(id, 121)
            library.recordListening(id, 800)
            second.delete()
            music.silence("new")
            assertFails { library.rescan() }
        }
        Library(db).use { library ->
            val snapshot = library.snapshot()
            val id = snapshot.songs.single().id
            assertTrue(snapshot.songs.single().favorite)
            assertEquals(listOf(id), snapshot.playlists.getValue("常听"))
            assertEquals(id, snapshot.currentId)
            assertEquals(1, snapshot.currentIndex)
            assertEquals(123L, snapshot.positionMs)
            assertEquals(1, snapshot.repeat)
            assertTrue(snapshot.shuffle)
            assertEquals(921L, snapshot.stats[id])
            val disconnected = snapshot.roots.map(::File).single { !it.exists() }
            library.removeRoot(disconnected)
            assertEquals(listOf(music.toPath().toRealPath().toString()), library.snapshot().roots)
            library.removeRoot(music.canonicalFile)
            assertTrue(file.isFile)
            assertTrue(library.snapshot().songs.isEmpty())
            assertTrue(
                library
                    .snapshot()
                    .playlists
                    .getValue("常听")
                    .single()
                    .startsWith("pending:"),
            )
            library.scan(music)
            assertEquals(setOf(id), library.snapshot().favorites)
        }
    }

    @Test
    fun backupMergesDifferentInstallsAndPreservesLocalChangesOnReplay() {
        val music = temporary.newFolder()
        music.silence()
        val backup = temporary.newFile("ami.json")
        val merged = temporary.newFile("merged.json")
        val original = temporary.newFolder()
        Library(original).use { library ->
            library.scan(music)
            val id =
                library
                    .snapshot()
                    .songs
                    .single()
                    .id
            library.savePlaylist("通勤", listOf(id))
            library.setFavorite(id, true)
            library.recordListening(id, 700)
            library.checkpoint(listOf(id), id, 211)
            library.exportBackup(backup)
        }
        val raw = backup.readText()
        assertFalse(raw.contains(music.name))
        assertFalse(raw.contains("queue"))
        assertFalse(raw.contains("sample.wav"))
        val doc = JSONObject(raw)
        assertEquals("ami.personal", doc.getString("format"))
        assertEquals(2, doc.getInt("version"))
        assertEquals(10, doc.getJSONObject("tables").length())
        val destination = temporary.newFolder()
        destination.silence()
        Library(temporary.newFolder()).use { library ->
            library.importBackup(backup)
            assertTrue(library.snapshot().songs.isEmpty())
            assertTrue(library.snapshot().queue.isEmpty())
            library.scan(destination)
            val id =
                library
                    .snapshot()
                    .songs
                    .single()
                    .id
            assertEquals(setOf(id), library.snapshot().favorites)
            assertEquals(listOf(id), library.snapshot().playlists["通勤"])
            library.setFavorite(id, false)
            library.deletePlaylist("通勤")
            library.recordListening(id, 300)
            library.importBackup(backup)
            val state = library.snapshot()
            assertEquals(1_000L, state.stats[id])
            assertTrue(state.playlists.isEmpty())
            assertTrue(state.favorites.isEmpty())
            library.exportBackup(merged)
        }
        Library(original).use { library ->
            library.importBackup(merged)
            library.importBackup(merged)
            assertEquals(
                1_000L,
                library
                    .snapshot()
                    .stats.values
                    .sum(),
            )
            assertTrue(library.snapshot().favorites.isNotEmpty())
        }
    }

    @Test
    fun rejectsUnsafeFieldsAndMismatchedCountersWithoutPartialRecovery() {
        val file = temporary.newFile("data.json")
        val music = temporary.newFolder()
        music.silence()
        Library(temporary.newFolder()).use { origin ->
            origin.scan(music)
            origin.recordListening(
                origin
                    .snapshot()
                    .songs
                    .single()
                    .id,
                4_000L,
            )
            origin.exportBackup(file)
        }
        val raw = file.readText()
        Library(temporary.newFolder()).use { library ->
            for (bad in listOf(
                raw.replace("\"settings\":{}", "\"settings\":{\"apiKey\":\"invalid\"}"),
                raw.replace("\"settings\":{}", "\"settings\":{\"style\":\"Authorization: Bearer invalid\"}"),
                raw.replaceFirst("\"sample\"", "\"C:/Users/test/private.wav\""),
                raw.replaceFirst("\"sample\"", "\"content://external/document/private\""),
                raw.replace("\"tables\":{", "\"tables\":{\"roots\":[[\"C:/private\"]],"),
                raw.replace("\"version\":2", "\"version\":2,\"version\":4"),
                raw.replace("\"version\":2", "\"version\":5"),
                raw.replaceFirst(",4000]", ",9000]"),
                raw.dropLast(2),
            )) {
                file.writeText(bad)
                assertFails { library.importBackup(file) }
                assertTrue(library.snapshot().stats.isEmpty())
            }
            val android = JSONObject(raw)
            android.put("version", 4).getJSONObject("settings").put("motionTempo", "quick")
            file.writeText(android.toString())
            library.importBackup(file)
            android.put("version", 1).put("settings", JSONObject())
            android.getJSONObject("tables").apply {
                remove("local_playlists")
                remove("local_playlist_items")
            }
            file.writeText(android.toString())
            library.importBackup(file)
            assertEquals(
                4_000L,
                library
                    .snapshot()
                    .stats.values
                    .sum(),
            )
        }
    }

    @Test
    fun androidV4FixtureRestoresAllTenTablesAndReexportsTheSameWireValues() {
        // Hand-authored against PersonalDataBackup's column order. Deliberately not a desktop export.
        val source = temporary.newFile("android.json")
        val destination = temporary.newFile("back.json")
        val reference = "a53fa4b7f862d0539561283767d6b96c480248ec11fd2c953575b56ae2cc7dc7"
        val fingerprint = "8110ed4269a17c5e908c57f2733b7aa6a9c835beaf0857047b6355b301534814"
        val list = "12cf52cd-0e0a-4dd9-95b6-4a435d79fd96"
        source.writeText(
            """
            {"format":"ami.personal","version":4,"settings":{"motionTempo":"quick","theme":"dark","modelProvider":"deepseek"},
            "tables":{
              "listening_origins":[[20,"6ee071df-5433-4362-ba10-5af6c901d67e"]],
              "listening_tracks":[[33,"local:227b6ac625c9fdb222326d7c17ddbcdf3768f80a2a481b118fe6a575d7fa38a3","sample","artist:example","未知艺人","album:unknown","未知专辑",null,20460]],
              "listening_song_day":[[20460,33,20,14000]],
              "listening_hour":[[20460,21,20,14000]],
              "listening_status":[[1,0]],
              "backup_song_links":[["$reference","$fingerprint","sample","未知艺人","未知专辑",2000,0,null,0,1,1,2,"[00:00.10]测试","示例译文","sample.lrc","[\"$reference\"]"]],
              "translations":[["$reference","[\"示例翻译\"]"]],
              "netease_lyrics":[["101","[00:01]测试","","示例"]],
              "local_playlists":[["$list","曲集",0]],
              "local_playlist_items":[["$list","$reference",0]]
            }}
            """.trimIndent(),
        )
        val music = temporary.newFolder()
        music.silence()
        Library(temporary.newFolder()).use { library ->
            library.importBackup(source)
            library.scan(music)
            val state = library.snapshot()
            val song = state.songs.single()
            assertTrue(song.favorite)
            assertEquals(2, song.order)
            assertEquals(14_000L, state.stats[song.id])
            assertEquals(listOf(song.id), state.playlists["曲集"])
            assertEquals("测试", library.lyrics(song).single().text)
            library.exportBackup(destination)
        }
        val before = JSONObject(source.readText())
        val after = JSONObject(destination.readText())
        assertEquals(4, after.getInt("version"))
        assertTrue(before.getJSONObject("settings").similar(after.getJSONObject("settings")))
        val wire = after.getJSONObject("tables")
        val original = before.getJSONObject("tables")
        assertEquals(original.keySet(), wire.keySet())
        for (name in listOf("local_playlists", "local_playlist_items", "netease_lyrics", "translations", "listening_status")) {
            assertTrue(original.getJSONArray(name).similar(wire.getJSONArray(name)))
        }
        val link = wire.getJSONArray("backup_song_links").getJSONArray(0)
        for (i in 0..14) assertEquals(original.getJSONArray("backup_song_links").getJSONArray(0).get(i), link.get(i))
        assertEquals(16, link.length())
        val daily = wire.getJSONArray("listening_song_day").getJSONArray(0)
        val hourly = wire.getJSONArray("listening_hour").getJSONArray(0)
        assertEquals(14_000L, daily.getLong(3))
        assertEquals(hourly.getLong(2), daily.getLong(2))
        assertEquals(hourly.getLong(3), daily.getLong(3))
        assertEquals(wire.getJSONArray("listening_tracks").getJSONArray(0).getLong(0), daily.getLong(1))
        assertTrue(daily.getLong(2) != 1L)
    }

    @Test
    fun onlineHistoryRecordsNoAccountOrAudioUrlAndCacheFollowsLyrics() {
        val song = Song(id = "netease:104", neteaseId = "104", uri = "https://invalid.example/secret", folder = "private", title = "示例")
        val file = temporary.newFile("online.json")
        val lines =
            listOf(
                com.longzhousz.ami.core
                    .LyricLine(0, "示例"),
            )
        Library(temporary.newFolder()).use { library ->
            library.recordListening(song, 321L)
            assertEquals(321L, library.snapshot().stats[song.id])
            library.saveTranslation(song, lines, "deepseek-flash", listOf("译文"))
            assertEquals(listOf("译文"), library.cachedTranslation(song, lines, "deepseek-flash"))
            assertEquals(null, library.cachedTranslation(song, lines, "deepseek-v4-pro"))
            assertEquals(null, library.cachedTranslation(song, listOf(lines.single().copy(text = "更新")), "deepseek-flash"))
            library.exportBackup(file)
        }
        val text = file.readText()
        assertTrue(text.contains(song.id))
        assertFalse(text.contains("private"))
        assertFalse(text.contains("invalid.example"))
        assertFalse(text.contains("secret"))
    }

    @Test
    fun cueCannotReferenceAnUnselectedDirectoryOrSymbolicLink() {
        val outside = temporary.newFolder().silence()
        val root = temporary.newFolder()
        root.resolve("external.cue").writeText("FILE \"" + outside.path + "\" WAVE\nTRACK 01 AUDIO\nINDEX 01 00:00:00")
        // Windows machines without Developer Mode can restrict symlink creation.
        if (!System.getProperty("os.name").startsWith("Windows")) {
            Files.createSymbolicLink(root.resolve("outside.wav").toPath(), outside.toPath())
        }
        Library(temporary.newFolder()).use { library ->
            assertEquals(0, library.scan(root))
            assertTrue(library.snapshot().songs.isEmpty())
        }
    }
}
