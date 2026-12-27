package com.longzhousz.ami.desktop

import com.longzhousz.ami.SceneController
import com.longzhousz.ami.core.Song
import com.longzhousz.ami.core.scenes.*
import com.longzhousz.ami.data.SceneCodec
import kotlinx.collections.immutable.toPersistentList
import kotlinx.collections.immutable.toPersistentSet
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.io.IOException
import kotlin.test.*

class DesktopButtonsTest {
    @get:Rule val temporary = TemporaryFolder()

    private fun fixture(): LibrarySnapshot {
        val directory = temporary.newFolder()
        val songs =
            List(4) { index ->
                val file = directory.resolve("track$index.wav").apply { writeBytes(byteArrayOf(1, 2)) }
                Song("id$index", file.absolutePath, folder = directory.path, title = "Title $index", artist = "Artist", album = "Record", duration = 60_000)
            }
        return LibrarySnapshot(
            songs = songs.toPersistentList(),
            positions = songs.indices.associateBy { songs[it].id },
            favorites = songs.take(2).map { it.id }.toPersistentSet(),
            playlists = mapOf("Morning" to listOf("id0", "id2", "pending:noSuchSong", "id3")),
            playlistIds = mapOf("Morning" to "stable"),
        )
    }

    @Test
    fun overlappingSourcesPersistExactOrderAndRulesAfterReopen() =
        runBlocking<Unit> {
            val home = temporary.newFolder()
            val source = fixture()
            var playing = emptyList<Song>()
            val gateway =
                DesktopSceneGateway({ source }) { songs, _ ->
                    playing = songs
                    true
                }
            val buttons = SceneController(this, DesktopSceneStore(home), gateway)
            val refs = gateway.sources(SceneSource.LOCAL)
            assertEquals(3, refs.size)
            assertEquals(emptyList(), gateway.sources(SceneSource.NETEASE))
            val pin = source.songs[2].sceneRef()
            val skip = source.songs[1].sceneRef()
            val spec = SceneSpec("Road", refs, 4, SceneMode.FIXED)
            assertTrue(buttons.begin(spec, setOf(pin), setOf(skip)))
            val draft = assertNotNull(buttons.state.value.draft)
            assertEquals(4, draft.candidates.size)
            assertEquals(3, draft.tracks.size)
            assertEquals(pin, draft.tracks.first().ref)
            assertFalse(draft.tracks.any { it.ref == skip })
            assertTrue(buttons.move(draft.revision, 0, 2))
            val reordered = assertNotNull(buttons.state.value.draft)
            assertFalse(buttons.save(draft.revision))
            assertTrue(buttons.save(reordered.revision))
            assertTrue(playing.isEmpty())
            val file = home.resolve("listening-scenes.json")
            assertFalse(file.readText().contains("track0.wav"))
            assertFalse(file.readText().contains("pending:noSuchSong"))
            val restored = SceneController(this, DesktopSceneStore(home), gateway)
            val saved = withTimeout(5000) { restored.state.first { it.ready } }.saved.single()
            assertEquals(reordered.saved(), saved)
            assertTrue(restored.play(saved.id))
            assertEquals(reordered.tracks.map { it.ref }, playing.map { it.sceneRef() })
            assertTrue(restored.delete(saved.id))
            assertTrue(DesktopSceneStore(home).load().isEmpty())
        }

    @Test
    fun dynamicPlaybackRechecksFavoritesAndCannotSubstituteAMissingRequiredRecording() =
        runBlocking<Unit> {
            var library = fixture()
            var playing = emptyList<Song>()
            val gateway =
                DesktopSceneGateway({ library }) { songs, _ ->
                    playing = songs
                    true
                }
            val holder = SceneController(this, DesktopSceneStore(temporary.newFolder()), gateway)
            val likes = gateway.sources(SceneSource.LOCAL).single { it.kind == SceneSourceKind.FAVORITES }
            val pin = library.songs[0].sceneRef()
            assertTrue(holder.begin(SceneSpec("Focus", listOf(likes), 10), setOf(pin), emptySet()))
            assertTrue(
                holder.save(
                    holder.state.value.draft!!
                        .revision,
                ),
            )
            val id =
                holder.state.value.saved
                    .single()
                    .id
            library = library.withFavorite("id1", false).withFavorite("id2", true)
            assertTrue(holder.play(id))
            assertEquals(listOf("id0", "id2"), playing.map(Song::id))
            val previous = playing
            library = library.copy(songs = library.songs.set(0, library.songs[0].copy(title = "Other recording")))
            assertFalse(holder.play(id))
            assertSame(previous, playing)
            assertNotNull(holder.state.value.error)
        }

    @Test
    fun stalePlaylistsMissingFilesAndRevokedRequestsLeavePlaybackAlone() =
        runBlocking<Unit> {
            var library = fixture()
            var starts = 0
            val gateway =
                DesktopSceneGateway({ library }) { _, _ ->
                    starts++
                    true
                }
            val holder = SceneController(this, DesktopSceneStore(temporary.newFolder()), gateway)
            val list = gateway.sources(SceneSource.LOCAL).single { it.kind == SceneSourceKind.PLAYLIST }
            assertTrue(holder.begin(SceneSpec("Morning", listOf(list), 20, SceneMode.FIXED)))
            val draft = holder.state.value.draft!!
            assertTrue(holder.save(draft.revision))
            assertFalse(holder.play(draft.id) { false })
            val before = library
            library = library.copy(playlistIds = mapOf("Morning" to "other"))
            assertFalse(holder.play(draft.id))
            assertTrue(holder.edit(draft.id))
            assertTrue(
                holder.state.value.draft!!
                    .candidates
                    .isEmpty(),
            )
            library = before
            assertTrue(java.io.File(library.songs[2].uri).delete())
            assertFalse(holder.play(draft.id))
            assertFalse(gateway.play(listOf(library.songs[2].sceneRef())) { true })
            assertEquals(0, starts)
            assertFalse(gateway.isAvailable(list.copy(owner = "foreign")))
        }

    @Test
    fun unpluggingMediaAfterPreviewDoesNotSaveAnUnplayableFixedButton() =
        runBlocking<Unit> {
            val home = temporary.newFolder()
            val data = fixture()
            val gateway = DesktopSceneGateway({ data }) { _, _ -> error("unexpected play") }
            val controller = SceneController(this, DesktopSceneStore(home), gateway, recheckBeforeSave = true)
            val album = gateway.sources(SceneSource.LOCAL).single { it.kind == SceneSourceKind.ALBUM }
            assertTrue(controller.begin(SceneSpec("Test", listOf(album), 20, SceneMode.FIXED)))
            val draft = assertNotNull(controller.state.value.draft)
            assertTrue(java.io.File(data.songs.first().uri).delete())
            assertFalse(controller.save(draft.revision))
            assertSame(draft, controller.state.value.draft)
            assertNotNull(controller.state.value.error)
            assertFalse(home.resolve("listening-scenes.json").exists())
        }

    @Test
    fun losingACallerAfterDurableSaveKeepsTheStoreAndVisibleButtonsConsistent() =
        runBlocking<Unit> {
            val data = fixture()
            var open = true
            var stored = emptyList<SavedScene>()
            val store =
                object : ScenePersistence {
                    override suspend fun load() = stored

                    override suspend fun save(scenes: List<SavedScene>) {
                        stored = scenes
                        open = false
                    }
                }
            val gateway = DesktopSceneGateway({ data }) { _, _ -> error("unexpected play") }
            val holder = SceneController(this, store, gateway)
            val sources = gateway.sources(SceneSource.LOCAL)
            assertTrue(holder.begin(SceneSpec("Focus", sources, 10)))
            val revision = assertNotNull(holder.state.value.draft).revision
            assertFalse(holder.save(revision) { open })
            assertEquals(stored, holder.state.value.saved)
            assertNull(holder.state.value.draft)
            assertEquals(1, stored.size)
            open = true
            assertFalse(holder.delete(stored.single().id) { open })
            assertTrue(stored.isEmpty())
            assertEquals(stored, holder.state.value.saved)
        }

    @Test
    fun invalidDocumentsAndExternalChangesArePreserved() =
        runBlocking<Unit> {
            val home = temporary.newFolder()
            val store = DesktopSceneStore(home)
            assertTrue(store.load().isEmpty())
            val file = home.resolve("listening-scenes.json")
            file.writeText("corrupt version")
            assertFailsWith<IOException> { store.save(emptyList()) }
            assertEquals("corrupt version", file.readText())
            val holder = SceneController(this, store, DesktopSceneGateway({ fixture() }) { _, _ -> error("unexpected play") })
            assertNotNull(withTimeout(5000) { holder.state.first { it.ready } }.error)
            assertFailsWith<IllegalStateException> { store.save(emptyList()) }
            assertEquals("corrupt version", file.readText())
            file.writeBytes(byteArrayOf(0xC2.toByte()))
            assertFailsWith<IOException> { store.load() }
            file.outputStream().channel.use {
                it.position(8L * 1024 * 1024)
                it.write(java.nio.ByteBuffer.wrap(byteArrayOf(1)))
            }
            assertFailsWith<IllegalArgumentException> { store.load() }
            assertEquals(8L * 1024 * 1024 + 1, file.length())
        }

    @Test
    fun foreignOwnerOrOnlineReferenceMakesThePrivateStoreReadOnly() =
        runBlocking<Unit> {
            val home = temporary.newFolder()
            val ref = SceneTrackRef(SceneSource.NETEASE, "a", "account")
            val list = SceneSourceRef(SceneSource.NETEASE, SceneSourceKind.PLAYLIST, "b", "List", "account")
            val track = SceneTrack(ref, "Title", "Artist", "Record", 1000)
            val scene = SavedScene("foreign", SceneSpec("Foreign", listOf(list), 1), listOf(track), setOf(ref), emptySet())
            val store = DesktopSceneStore(home)
            val file = home.resolve("listening-scenes.json")
            val raw = SceneCodec.encode(listOf(scene))
            file.writeText(raw)
            assertFailsWith<IllegalArgumentException> { store.load() }
            assertFailsWith<IllegalStateException> { store.save(emptyList()) }
            assertEquals(raw, file.readText())
        }
}
