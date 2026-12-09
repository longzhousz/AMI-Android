package com.longzhousz.ami.data

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.longzhousz.ami.ChatTrackAddResult
import com.longzhousz.ami.ExperienceChatContext
import com.longzhousz.ami.ExperienceChatHolder
import com.longzhousz.ami.ExperienceChatHost
import com.longzhousz.ami.ExperienceMusicHarness
import com.longzhousz.ami.PLAYLIST_TOOL
import com.longzhousz.ami.core.Song
import com.longzhousz.ami.core.digest
import com.longzhousz.ami.core.harness.HarnessCaller
import com.longzhousz.ami.core.harness.HarnessContext
import com.longzhousz.ami.core.harness.HarnessFailure
import com.longzhousz.ami.core.harness.HarnessKernel
import com.longzhousz.ami.core.harness.HarnessOperation
import com.longzhousz.ami.core.harness.HarnessProvider
import com.longzhousz.ami.core.harness.HarnessResult
import com.longzhousz.ami.core.harness.MusicOperations
import com.longzhousz.ami.core.harness.PlaylistChange
import com.longzhousz.ami.core.harness.PlaylistOperations
import com.longzhousz.ami.core.harness.PlaylistSummary
import com.longzhousz.ami.playlistTool
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class LocalPlaylistStoreTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val names = mutableListOf<String>()
    private val files = mutableListOf<File>()

    @After fun cleanup() {
        files.forEach(File::delete)
        names.forEach { context.deleteDatabase(it) }
    }

    @Test fun selectingTwoAlbumVersionsAndSendingASingleSentenceWritesTheirExactOrderToSqlite() =
        runBlocking {
            val songs = listOf(song("album-b"), song("album-a"))
            LibraryDatabase(context, databaseName()).use { db ->
                songs.forEach { db.upsert(it) }
                val store = LocalPlaylistStore(db, context)
                val search = HarnessOperation(MusicOperations.Search) { _, _ -> error("Attached songs do not need a search") }
                val provider = PlaylistOperations.register(HarnessProvider("local", "本地", listOf(search)), store)
                val harness = ExperienceMusicHarness(HarnessKernel(listOf(provider))) { it == 1L }
                val host =
                    object : ExperienceChatHost {
                        override fun context() = ExperienceChatContext(1, 1L, JSONObject(), tools = mapOf(PLAYLIST_TOOL to playlistTool(listOf("local"))))

                        override suspend fun execute(
                            name: String,
                            arguments: JSONObject,
                            origin: ExperienceChatContext,
                        ) = harness.executePlaylist(arguments, origin)
                    }
                val holder = ExperienceChatHolder(this, { _, _, _ -> error("Unexpected model request") }, { null }, host)
                songs.forEach { assertEquals(ChatTrackAddResult.ADDED, holder.addTrack(1L, it)) }
                holder.send("把这些歌整理成歌单")
                holder.state.first { !it.running }
                assertEquals(
                    "playlist_order_verified",
                    holder.state.value.messages
                        .last()
                        .code,
                )
                val playlist = store.load().playlists.single()
                assertEquals("专辑选曲", playlist.name)
                val readback = store.read(call(), playlist.id) as HarnessResult.Complete
                assertEquals(songs.map(Song::id), readback.value.trackIds)
            }
        }

    @Test fun oldLibraryKeepsTracksAndOrderedPlaylistsSurviveAnExactRetryAndRestart() =
        runBlocking {
            val name = databaseName()
            val raw = song("old", true)
            legacyLibrary(context, name, 6) { sql ->
                createListeningTables(sql)
                createBackupLinks(sql)
                sql.execSQL("INSERT INTO listening_hour(day,hour,origin,millis) VALUES(20000,12,1,1234)")
                sql.execSQL(
                    "INSERT INTO songs(id,uri,source,folder,title,artist,album,album_artist,track,disc,duration,format,lyrics,start,favorite,imported_at)" +
                        " VALUES(?,?,?,?,?,?,?,?,1,1,6000,'wav','',0,1,1)",
                    arrayOf(raw.id, raw.uri, raw.sourceUri, raw.folder, raw.title, raw.artist, raw.album, raw.albumArtist),
                )
            }
            val version = song("version")
            val create = PlaylistChange.Create("同名歌单")
            val createRequest = call("create")
            val id =
                LibraryDatabase(context, name).use { db ->
                    assertEquals(9, db.readableDatabase.version)
                    assertTrue(db.songSummaries().single().favorite)
                    assertEquals(1234L, db.readableDatabase.compileStatement("SELECT millis FROM listening_hour").use { it.simpleQueryForLong() })
                    db.upsert(version)
                    val store = LocalPlaylistStore(db, context)
                    val playlist = store.apply(create, createRequest)
                    assertEquals(playlist, store.apply(create, createRequest))
                    assertNotEquals(playlist.id, store.apply(create).id)
                    store.apply(PlaylistChange.Rename(playlist.id, "夜间歌单"))
                    store.apply(PlaylistChange.Add(playlist.id, raw.id))
                    val add = PlaylistChange.Add(playlist.id, version.id)
                    val addRequest = call("add-version")
                    assertEquals(2, store.apply(add, addRequest).count)
                    assertEquals(2, store.apply(add, addRequest).count)
                    assertEquals(2, store.apply(add).count)
                    assertEquals(
                        HarnessResult.Failed(HarnessFailure.REQUEST_CONFLICT),
                        store.mutate(addRequest, PlaylistChange.Remove(playlist.id, version.id)),
                    )
                    store.apply(PlaylistChange.Reorder(playlist.id, listOf(version.id, raw.id)))
                    store.select(playlist.id)
                    playlist.id
                }
            LibraryDatabase(context, name).use { db ->
                val store = LocalPlaylistStore(db, context)
                val selected = requireNotNull(store.load().selected)
                assertEquals(id, selected.summary.id)
                assertEquals("夜间歌单", selected.summary.name)
                assertEquals(listOf(version.id, raw.id), selected.members.map { it.song?.id })
                assertEquals(id, store.apply(create, createRequest.copy(sessionId = "bridge-after-restart")).id)
                val playback = requireNotNull(store.preparePlayback(id, raw.id))
                assertTrue(
                    store.submitPlayback(playback) { queue, index ->
                        assertEquals(listOf(version.id, raw.id), queue.map { it.id })
                        assertEquals(raw.id, queue[index].id)
                    },
                )

                db.upsert(raw.copy(title = "更新封面后仍是原版本", favorite = false))
                assertEquals(
                    listOf(version.id, raw.id),
                    store
                        .load()
                        .selected!!
                        .members
                        .map { it.song?.id },
                )
                db.remove(version.id)
                assertEquals(
                    listOf(null, raw.id),
                    store
                        .load()
                        .selected!!
                        .members
                        .map { it.song?.id },
                )
                assertNull(store.preparePlayback(id, version.id))
                val remaining = requireNotNull(store.preparePlayback(id, raw.id))
                assertTrue(
                    store.submitPlayback(remaining) { queue, index ->
                        assertEquals(listOf(raw.id), queue.map { it.id })
                        assertEquals(0, index)
                    },
                )
                store.apply(PlaylistChange.Remove(id, version.id))
                val deleted = store.apply(PlaylistChange.Delete(id))
                assertEquals(0, deleted.count)
                assertNull(store.load().selected)
                assertTrue(db.songSummaries().single().favorite)
                assertEquals(1234L, db.readableDatabase.compileStatement("SELECT millis FROM listening_hour").use { it.simpleQueryForLong() })
                assertTrue(File(Uri.parse(raw.uri).path!!).isFile)
            }
        }

    @Test fun backupRemapsUniqueVersionsAndKeepsTheReceiversOrderAndTombstone() =
        runBlocking {
            val source = song("device-a")
            val other = song("second", title = "第二首")
            val bytes: ByteArray
            val id: String
            LibraryDatabase(context, databaseName()).use { old ->
                old.upsert(source)
                old.upsert(other)
                val store = LocalPlaylistStore(old, context)
                id = store.apply(PlaylistChange.Create("旅行")).id
                store.apply(PlaylistChange.Add(id, source.id))
                store.apply(PlaylistChange.Add(id, other.id))
                bytes = export(old)
            }
            val moved = song("device-b")
            LibraryDatabase(context, databaseName()).use { current ->
                val store = LocalPlaylistStore(current, context)
                restore(current, bytes)
                store.select(id)
                assertEquals(
                    listOf(null, null),
                    store
                        .load()
                        .selected!!
                        .members
                        .map { it.song?.id },
                )
                current.upsert(moved)
                current.upsert(other)
                current.applyBackupLinks()
                assertEquals(
                    listOf(moved.id, other.id),
                    store
                        .load()
                        .selected!!
                        .members
                        .map { it.song?.id },
                )
                store.apply(PlaylistChange.Reorder(id, listOf(other.id, moved.id)))
                restore(current, bytes)
                assertEquals(
                    listOf(other.id, moved.id),
                    store
                        .load()
                        .selected!!
                        .members
                        .map { it.song?.id },
                )
                store.apply(PlaylistChange.Delete(id))
                restore(current, bytes)
                assertTrue(store.load().playlists.isEmpty())
                assertEquals(setOf(moved.id, other.id), current.songIds())
            }
            LibraryDatabase(context, databaseName()).use { legacyTarget ->
                val legacy = JSONObject(bytes.toString(Charsets.UTF_8)).put("version", 1)
                legacy.getJSONObject("tables").apply {
                    remove("local_playlists")
                    remove("local_playlist_items")
                }
                restore(legacyTarget, legacy.toString().toByteArray())
                assertTrue(LocalPlaylistStore(legacyTarget, context).load().playlists.isEmpty())
            }
        }

    private suspend fun LocalPlaylistStore.apply(
        change: PlaylistChange,
        context: HarnessContext = call(),
    ): PlaylistSummary =
        when (val result = mutate(context, change)) {
            is HarnessResult.Complete -> result.value
            else -> throw AssertionError(result)
        }

    private fun call(id: String = UUID.randomUUID().toString()): HarnessContext = HarnessContext(HarnessCaller.Bridge, "playlist-test", 0, isCurrent = { true }, requestId = id)

    private fun song(
        key: String,
        favorite: Boolean = false,
        title: String = "同名歌曲",
    ): Song {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val file = File.createTempFile("qa-local-playlist", ".flac", context.cacheDir).also { files.add(it) }
        instrumentation.context.assets
            .open("qa-96k-24bit.flac")
            .use { input -> file.outputStream().use { input.copyTo(it) } }
        return Song(digest(key), Uri.fromFile(file).toString(), folder = "qa", title = title, album = "专辑", artist = "艺人", duration = 6000, favorite = favorite)
    }

    private fun databaseName() = "qa-local-playlist-${UUID.randomUUID()}.db".also { names.add(it) }

    private fun export(db: LibraryDatabase): ByteArray = ByteArrayOutputStream().also { PersonalDataBackup(db, context.cacheDir).write(it, emptyMap()) }.toByteArray()

    private fun restore(
        db: LibraryDatabase,
        bytes: ByteArray,
    ) = PersonalDataBackup(db, context.cacheDir).read(ByteArrayInputStream(bytes)).use { it.merge() }
}
