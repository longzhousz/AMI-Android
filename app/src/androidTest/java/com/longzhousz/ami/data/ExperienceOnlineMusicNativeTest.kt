package com.longzhousz.ami.data

import android.content.ContextWrapper
import android.content.pm.PackageManager
import android.database.DatabaseErrorHandler
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import android.provider.DocumentsContract
import androidx.lifecycle.ViewModelStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.longzhousz.ami.AmiApplication
import com.longzhousz.ami.AmiViewModel
import com.longzhousz.ami.BridgeFixtureDocumentsProvider
import com.longzhousz.ami.ExperienceChatContext
import com.longzhousz.ami.ExperienceMusicHarness
import com.longzhousz.ami.OnlinePlaySubmission
import com.longzhousz.ami.core.CloudLibraryState
import com.longzhousz.ami.core.PlaybackSnapshot
import com.longzhousz.ami.core.Song
import com.longzhousz.ami.core.experience.ExperiencePage
import com.longzhousz.ami.core.harness.HarnessCaller
import com.longzhousz.ami.core.harness.HarnessContext
import com.longzhousz.ami.core.harness.HarnessFailure
import com.longzhousz.ami.core.harness.HarnessKernel
import com.longzhousz.ami.core.harness.HarnessResult
import com.longzhousz.ami.core.harness.HarnessScope
import com.longzhousz.ami.core.harness.MusicOperations
import com.longzhousz.ami.core.harness.MusicSearch
import com.longzhousz.ami.core.harness.MusicSelection
import com.longzhousz.ami.core.harness.PlaylistSession
import com.longzhousz.ami.core.harness.PlaylistSummary
import com.longzhousz.ami.core.scenes.SceneSource
import com.longzhousz.ami.core.scenes.SceneSourceKind
import com.longzhousz.ami.core.scenes.SceneTrackRef
import com.longzhousz.ami.playback.PlayMode
import com.longzhousz.ami.playback.PlaybackState
import com.longzhousz.ami.stopPreviousPlaybackSession
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URI
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.io.path.createTempDirectory

@RunWith(AndroidJUnit4::class)
class ExperienceOnlineMusicNativeTest {
    @Test fun interruptedSecondDirectoryPagePreservesTheFirstPageMatchAndSuppressesPublicSearch() =
        runBlocking {
            Fixture().use { fixture ->
                fixture.discoveryData = true
                fixture.failLastDirectoryPage = true
                fixture.signIn(77)
                val session = fixture.cloud.likes.value.session
                val provider = neteaseHarnessProvider(fixture.cloud, { CloudLibraryState() }) { _, _ -> error("Read started playback") }
                val harness = ExperienceMusicHarness(HarnessKernel(listOf(provider))) { fixture.cloud.isAgentAccountCurrent(it) }
                val partial = requireNotNull(harness.search(args("晴夜列车"), session).searchResults)
                assertEquals("晴夜列车", partial.tracks.single().title)
                assertTrue(partial.incomplete)
                assertEquals("music_library_incomplete", harness.search(args("查无此歌"), session).code)
                fixture.failLastDirectoryPage = false
                val complete = requireNotNull(harness.search(args("晴夜列车"), session).searchResults)
                assertFalse(complete.incomplete)
                assertEquals(partial.tracks, complete.tracks)
                assertEquals(0, fixture.searchReads.get())
            }
        }

    @Test fun personalHeartsSavedAndPublicAlbumsUseSeparateCountedDirectories() =
        runBlocking {
            Fixture().use { fixture ->
                fixture.discoveryData = true
                fixture.signIn(77)
                val cloud = fixture.cloud
                val session = cloud.likes.value.session
                val provider = neteaseHarnessProvider(cloud, { CloudLibraryState() }) { _, _ -> error("Read changed playback") }
                val harness = ExperienceMusicHarness(HarnessKernel(listOf(provider))) { cloud.isAgentAccountCurrent(it) }

                suspend fun find(
                    query: String,
                    kind: String = "track",
                ) = requireNotNull(harness.search(args(query).put("kind", kind), session).searchResults)
                assertEquals("晴夜列车", find("乐团 102 晴夜").tracks.single().title)
                assertEquals(0, fixture.searchReads.get())
                assertEquals("红心海湾", find("海湾").tracks.single().title)
                assertEquals(0, fixture.searchReads.get())
                val album = find("midnihgt", "album")
                assertEquals("album", album.tracks.single().kind)
                assertEquals("Midnight Atlas", album.tracks.single().title)
                assertEquals(0, fixture.searchReads.get())
                val origin = ExperienceChatContext(1, session, JSONObject(), searchBatchId = album.id, capabilities = harness.catalog(session))
                val details = harness.albumTracks(album.id, 1, origin) { true }
                assertEquals(
                    "收藏专辑曲目",
                    details.searchResults!!
                        .tracks
                        .single()
                        .title,
                )
                assertEquals(0, fixture.searchReads.get())
                assertEquals("晴天", find("只在网络的曲目").tracks.first().title)
                assertEquals(1, fixture.searchReads.get())
                val webAlbum = find("只在网络的专辑", "album")
                assertEquals("公共专辑", webAlbum.tracks.single().title)
                assertEquals(2, fixture.searchReads.get())
                assertEquals(listOf(1, 10), fixture.publicKinds.toList())
                android.util.Log.i("AmiDiscoveryQA", "directoryReads=${fixture.directoryReads.get()} publicKinds=${fixture.publicKinds.toList()}")
                assertTrue(fixture.directoryReads.get() > 0)
                val publicTracks = harness.albumTracks(webAlbum.id, 1, origin.copy(searchBatchId = webAlbum.id)) { true }
                assertEquals(
                    "公共专辑曲目",
                    publicTracks.searchResults!!
                        .tracks
                        .single()
                        .title,
                )
            }
        }

    @Test fun assistantCollectionsAndDiscoveryPublishTheExactAccountScopedCandidates() =
        runBlocking {
            Fixture().use { fixture ->
                fixture.signIn(42)
                val cloud = fixture.cloud
                val session = cloud.likes.value.session
                val published = mutableListOf<String>()
                val context =
                    HarnessContext(
                        HarnessCaller.Assistant,
                        "playback-fixture",
                        session,
                        isCurrent = { cloud.likes.value.session == session },
                        publishMusic = { rows ->
                            published += rows.map { it.target.id }
                            JSONObject().put("batchId", "fixture-tracks")
                        },
                    )
                val kernel = HarnessKernel(listOf(agentPlaybackHarnessProvider(cloud) { error("Read-only path must preserve the player") }))

                suspend fun call(
                    name: String,
                    args: JSONObject,
                ) = kernel.executeModel("playback", name, context, args)

                val listed = call("online_collections", JSONObject().put("kind", "created")) as HarnessResult.Complete
                val row = listed.value.getJSONArray("collections").getJSONObject(0)
                assertEquals("测试歌单", row.getString("title"))
                assertFalse(row.has("id"))
                val playlist = JSONObject().put("batchId", listed.value.getString("batchId")).put("number", 1)
                assertTrue(call("online_collection_tracks", playlist) is HarnessResult.Complete)
                assertEquals(listOf("102"), published.toList())

                assertTrue(call("online_discovery", JSONObject().put("kind", "daily")) is HarnessResult.Complete)
                assertTrue(call("online_discovery", JSONObject().put("kind", "fm")) is HarnessResult.Complete)
                assertEquals(listOf("102", "101", "102"), published.toList())
                assertFalse(fixture.queueExists())
                assertTrue(kernel.catalog(context.copy(caller = HarnessCaller.Bridge)).isEmpty())

                fixture.signIn(84)
                assertEquals(HarnessResult.Failed(HarnessFailure.STALE_CONTEXT), call("online_collection_tracks", playlist))
                assertEquals(listOf("102", "101", "102"), published.toList())
            }
        }

    @Test fun assistantAndBridgeRequireFreshPrivilegeAndCompleteAudioForTheSameNativeSong() =
        runBlocking {
            Fixture().use { fixture ->
                val owner = ViewModelStore()
                val model = withContext(Dispatchers.Main) { AmiViewModel(fixture.app).also { owner.put("online-actions-fixture", it) } }
                try {
                    fixture.signIn(42)
                    val cloud = fixture.cloud
                    val submittedIds = mutableListOf<String>()
                    val provider =
                        neteaseHarnessProvider(cloud) { selection, _ ->
                            submittedIds += selection.queue.tracks[selection.index].id
                            OnlinePlaySubmission.Submitted
                        }
                    val kernel = HarnessKernel(listOf(provider))
                    val assistant = ExperienceMusicHarness(kernel) { cloud.likes.value.session == it }
                    val bridge = AgentActions(model.library, model.playback, agentCloud = cloud, harness = kernel)
                    val session = cloud.likes.value.session
                    val search = args("晴天")
                    val result = assistant.search(search, session)
                    val batch = checkNotNull(result.searchResults)
                    val bridgeResult = checkNotNull(bridge.execute("online.search", search).data)
                    val bridgeQueue = JSONObject().put("tracks", bridgeResult.getJSONArray("tracks")).put("index", 1)
                    val play = selection(batch.id, 2)

                    assertEquals("online_search_results", result.code)
                    assertEquals(batch.toToolJson().toString(), result.body.toString())
                    assertEquals(listOf("现场 101", "现场 102", "现场 103"), batch.tracks.map { it.album })
                    assertEquals(listOf(true, true, false), batch.tracks.map { it.available })
                    assertEquals(setOf("tracks", "nextOffset", "more"), bridgeResult.keys().asSequence().toSet())
                    assertTrue(cloud.catalog.value.isEmpty())
                    assertFalse(fixture.queueExists())

                    val prepared = assistant.preparePlay(play, session, batch.id)
                    assertFalse(fixture.queueExists())
                    assertEquals("online_play_submitted", prepared().code)
                    assertEquals(listOf("102"), submittedIds)
                    assertEquals(AgentProtocol.STATUS_SUCCESS, bridge.execute("online.play", bridgeQueue).status)
                    assertEquals(listOf("102", "102"), submittedIds)
                    assertEquals(listOf("102", "102"), fixture.audioReads.toList())

                    val priorTrack = cloud.searchForAgent("晴天", session = session).tracks.first()
                    val prior = cloud.adoptFixtureQueue(listOf(priorTrack), radioToken = "fixture-radio")
                    fixture.persistQueue(prior)
                    val priorQueue = checkNotNull(fixture.savedQueue())

                    suspend fun refuseSelection() {
                        assertEquals("online_track_unavailable", assistant.preparePlay(play, session, batch.id).invoke().code)
                        assertEquals(AgentProtocol.STATUS_FAILED, bridge.execute("online.play", bridgeQueue).status)
                        assertEquals(priorQueue, fixture.savedQueue())
                        assertSame(prior, cloud.activeQueue)
                        assertEquals(setOf("netease:101"), cloud.catalog.value.keys)
                        assertEquals("fixture-radio", cloud.radio.value)
                    }

                    fixture.restrictedId = "102"
                    refuseSelection()
                    fixture.restrictedId = null
                    fixture.omitPrivilegeStatus = true
                    refuseSelection()
                    fixture.omitPrivilegeStatus = false
                    assertEquals(listOf("102", "102"), fixture.audioReads.toList())

                    bridgeQueue.getJSONArray("tracks").getJSONObject(1).put("durationMs", 1L)
                    for (audio in listOf(Audio.Trial, Audio.Short, Audio.Forbidden)) {
                        val reads = fixture.audioReads.size
                        fixture.audio = audio
                        refuseSelection()
                        assertTrue(fixture.audioReads.size > reads)
                    }
                    assertNull(cloud.playbackDiagnostics("netease:102"))
                    assertEquals("online_track_unavailable", assistant.preparePlay(selection(batch.id, 3), session, batch.id).invoke().code)
                    assertEquals("online_invalid_number", assistant.preparePlay(selection(batch.id, 4), session, batch.id).invoke().code)
                    assertEquals("online_stale_results", assistant.preparePlay(play, session, null).invoke().code)
                    assertEquals(List(12) { "102" }, fixture.privilegeReads.toList())
                    assertEquals(setOf("102"), fixture.audioReads.toSet())
                    assertEquals(listOf("102", "102"), submittedIds)
                } finally {
                    withContext(Dispatchers.Main) { owner.clear() }
                }
            }
        }

    @Test fun newerSearchWinsAndCapsUniqueRowsWithoutReusingBatchIds() =
        runBlocking {
            Fixture().use { fixture ->
                fixture.signIn(42)
                val online = musicHarness(fixture.cloud) { _, _ -> error("No playback was requested") }
                val session = fixture.cloud.likes.value.session
                val gate = Gate().also { fixture.slowSearch = it }
                val first = async { online.search(args("慢"), session) }
                try {
                    withTimeout(5_000) { gate.started.await() }
                    val newest = online.search(args("长名单").put("limit", 10), session)
                    val rows = checkNotNull(newest.searchResults)
                    assertEquals((101..110).map { "现场 $it" }, rows.tracks.map { it.album })
                    assertEquals(
                        160,
                        rows.tracks
                            .first()
                            .title.length,
                    )
                    assertFalse(
                        rows.tracks
                            .first()
                            .title
                            .any { it.isISOControl() },
                    )
                    assertTrue(newest.body.toString().length < 12_000)
                    gate.release()
                    assertEquals("online_stale_results", first.await().code)
                    assertEquals(rows, online.currentBatch(session))
                    val play = online.preparePlay(selection(rows.id, 1), session, rows.id)
                    assertEquals("online_search_empty", online.search(args("空"), session).code)
                    assertNull(online.currentBatch(session))
                    assertEquals("online_stale_results", play().code)
                    assertNotEquals(rows.id, online.search(args("晴天"), session).searchResults?.id)
                } finally {
                    gate.release()
                }
            }
        }

    @Test fun oldSearchAndInFlightPrivilegeReadCannotSubmitAfterAccountChange() =
        runBlocking {
            Fixture().use { fixture ->
                fixture.signIn(42)
                val cloud = fixture.cloud
                val online = musicHarness(cloud) { _, _ -> error("Stale account submitted playback") }
                val originalSession = cloud.likes.value.session
                val batch = checkNotNull(online.search(args("晴天"), originalSession).searchResults)
                val play = selection(batch.id, 2)
                val prepared = online.preparePlay(play, originalSession, batch.id)
                val detail = Gate().also { fixture.slowPrivilege = it }
                val pending = async { online.preparePlay(play, originalSession, batch.id) }
                val search = Gate().also { fixture.slowSearch = it }
                try {
                    withTimeout(5_000) { detail.started.await() }
                    val late = async { online.search(args("慢"), originalSession) }
                    withTimeout(5_000) { search.started.await() }
                    fixture.signIn(84)
                    detail.release()
                    search.release()
                    assertEquals("online_stale_account", prepared().code)
                    assertEquals("online_stale_account", pending.await().invoke().code)
                    assertEquals("online_stale_account", late.await().code)
                    assertEquals(listOf("102"), fixture.audioReads.toList())
                    assertNull(online.currentBatch(originalSession))
                    assertNull(online.currentBatch(cloud.likes.value.session))
                    val fresh = cloud.searchForAgent("晴天", session = cloud.likes.value.session)
                    val refusal = runCatching { cloud.prepareQueue(fresh.tracks, session = originalSession) }.exceptionOrNull()
                    assertTrue(refusal is StaleOnlineAccount)
                    assertFalse(fixture.queueExists())
                    assertTrue(cloud.catalog.value.isEmpty())
                } finally {
                    detail.release()
                    search.release()
                }
            }
        }

    @Test fun cancellingANewSearchKeepsThePreviousSelectionAvailable() =
        runBlocking {
            Fixture().use { fixture ->
                fixture.signIn(42)
                val session = fixture.cloud.likes.value.session
                val selectedIds = mutableListOf<String>()
                val online =
                    musicHarness(fixture.cloud) { selection, _ ->
                        selectedIds += selection.queue.tracks[selection.index].id
                        OnlinePlaySubmission.Submitted
                    }
                val batch = checkNotNull(online.search(args("晴天"), session).searchResults)
                val gate = Gate().also { fixture.slowSearch = it }
                val pending = async { online.search(args("慢"), session) }
                try {
                    withTimeout(5_000) { gate.started.await() }
                    pending.cancel()
                    gate.release()
                    withTimeout(5_000) { pending.join() }
                    assertTrue(pending.isCancelled)
                    assertEquals(batch, online.currentBatch(session))
                    assertTrue(selectedIds.isEmpty())
                    assertEquals("online_play_submitted", online.preparePlay(selection(batch.id, 2), session, batch.id).invoke().code)
                    assertEquals(listOf("102"), selectedIds)
                } finally {
                    gate.release()
                }
            }
        }

    @Test fun cancellingTheInFlightAudioCheckPreventsQueueSubmission() =
        runBlocking {
            Fixture().use { fixture ->
                fixture.signIn(42)
                val session = fixture.cloud.likes.value.session
                val online = musicHarness(fixture.cloud) { _, _ -> error("Cancelled action submitted playback") }
                val batch = checkNotNull(online.search(args("晴天"), session).searchResults)
                val gate = Gate().also { fixture.slowAudio = it }
                val action = async { online.preparePlay(selection(batch.id, 2), session, batch.id).invoke() }
                try {
                    withTimeout(5_000) { gate.started.await() }
                    withTimeout(5_000) { action.cancelAndJoin() }
                    assertTrue(action.isCancelled)
                    assertEquals(listOf("102"), fixture.audioReads.toList())
                    assertFalse(fixture.queueExists())
                } finally {
                    gate.release()
                }
            }
        }

    @Test fun switchingAccountsDuringAnAudioCheckStopsTheOldSessionProbes() =
        runBlocking {
            Fixture().use { fixture ->
                fixture.signIn(42)
                fixture.audio = Audio.Trial
                val cloud = fixture.cloud
                val session = cloud.likes.value.session
                val online = musicHarness(cloud) { _, _ -> error("Stale audio check submitted playback") }
                val batch = checkNotNull(online.search(args("晴天"), session).searchResults)
                val gate = Gate().also { fixture.slowAudio = it }
                val action = async { online.preparePlay(selection(batch.id, 2), session, batch.id).invoke() }
                try {
                    withTimeout(5_000) { gate.started.await() }
                    fixture.signIn(84)
                    gate.release()
                    assertEquals("online_stale_account", action.await().code)
                    assertEquals(listOf("102"), fixture.audioReads.toList())
                    assertFalse(fixture.queueExists())
                } finally {
                    gate.release()
                }
            }
        }

    @Test fun authenticatedSafRequestsUseTheSameSearchAndNativePlayOperations() =
        runBlocking {
            withPlaybackFixture(Fixture(checkReadGrant = { uri -> uri.authority == BridgeFixtureDocumentsProvider.AUTHORITY })) { fixture ->
                fixture.signIn(42)
                val owner = ViewModelStore()
                val model =
                    withContext(Dispatchers.Main) {
                        AmiViewModel(
                            fixture.app,
                            clientFactory = { repository, models -> TranslationClient(repository, models) },
                            repository = fixture.repository,
                        ).also { owner.put("saf-online-actions", it) }
                    }
                val folder = File(BridgeFixtureDocumentsProvider.directory(fixture.app), "fixture-${System.nanoTime()}")
                check(folder.mkdirs())
                try {
                    withTimeout(5_000) { model.player.state.first { it.connected } }
                    val tree = DocumentsContract.buildTreeDocumentUri(BridgeFixtureDocumentsProvider.AUTHORITY, folder.name)
                    withContext(Dispatchers.Main) {
                        model.library.setBridgeFolder(tree)
                        model.setBridgeEnabled(true)
                    }
                    val token = withContext(Dispatchers.IO) { model.bridge.newToken() }
                    val search = args("晴天")
                    val unauthorized = safRequest(model, folder, "unauthorized", "online.search", "wrong-token", search)
                    assertEquals(AgentProtocol.STATUS_UNAUTHORIZED, unauthorized.getString("status"))
                    assertEquals(AgentProtocol.ERROR_INVALID_TOKEN, unauthorized.getString("error"))
                    val blocked = safRequest(model, folder, "blocked", "online.search", token, search)
                    assertEquals(AgentProtocol.STATUS_BLOCKED, blocked.getString("status"))
                    assertEquals(0, fixture.searchReads.get())

                    withContext(Dispatchers.Main) { model.setBridgePermission("agentOnline", true) }
                    val result = safRequest(model, folder, "search", "online.search", token, search)
                    assertEquals(AgentProtocol.STATUS_SUCCESS, result.getString("status"))
                    assertEquals(setOf("request_id", "action", "status", "ok", "created_at", "data"), result.keys().asSequence().toSet())
                    val rows = result.getJSONObject("data").getJSONArray("tracks")
                    assertEquals("102", rows.getJSONObject(1).getString("id"))
                    assertFalse(result.toString().contains(token))
                    assertEquals(1, fixture.searchReads.get())

                    val queue = JSONObject().put("tracks", rows).put("index", 1)
                    withContext(Dispatchers.Main) { model.setBridgePermission("agentPlayback", false) }
                    val forbiddenPlay = safRequest(model, folder, "no-play", "online.play", token, queue)
                    assertEquals(AgentProtocol.STATUS_BLOCKED, forbiddenPlay.getString("status"))
                    assertTrue(fixture.audioReads.isEmpty())
                    withContext(Dispatchers.Main) { model.setBridgePermission("agentPlayback", true) }
                    val play = safRequest(model, folder, "play", "online.play", token, queue)
                    assertEquals(AgentProtocol.STATUS_SUCCESS, play.getString("status"))
                    withTimeout(5_000) { model.player.state.first { it.id == "netease:102" } }
                    withTimeout(5_000) {
                        fixture.cloud.playbackQueue.first { it?.songs?.map { song -> song.id } == listOf("netease:101", "netease:102") }
                    }
                    assertEquals(listOf("102"), fixture.audioReads.toList())

                    val duplicate = safRequest(model, folder, "play", "online.play", token, queue)
                    assertEquals(AgentProtocol.STATUS_DUPLICATE, duplicate.getString("status"))
                    assertEquals(listOf("102"), fixture.audioReads.toList())
                } finally {
                    withContext(Dispatchers.Main) {
                        model.online.cancelCloudPreparation()
                        model.player.clear()
                        owner.clear()
                    }
                    folder.deleteRecursively()
                }
            }
        }

    private suspend fun withPlaybackFixture(
        fixture: Fixture = Fixture(),
        test: suspend (Fixture) -> Unit,
    ) = fixture.use {
        stopPreviousPlaybackSession()
        val previous = fixture.app.assistantHarnessRepository
        fixture.app.assistantHarnessRepository = fixture.repository
        try {
            test(fixture)
        } finally {
            try {
                stopPreviousPlaybackSession()
            } finally {
                fixture.app.assistantHarnessRepository = previous
            }
        }
    }

    @Test fun scenePreservesMixedOrderAndRejectsAnInvalidReplacementBeforeSubmission() =
        runBlocking {
            withPlaybackFixture { fixture ->
                fixture.signIn(42)
                fixture.discoveryData = true
                val local = fixture.localPlayerSongs()
                val owner = ViewModelStore()
                val model =
                    withContext(Dispatchers.Main) {
                        AmiViewModel(fixture.app, { repo, models -> TranslationClient(repo, models) }, repository = fixture.repository)
                            .also { owner.put("scene-play", it) }
                    }
                try {
                    awaitPlayer(model, "scene player connected") { it.connected }
                    withTimeout(5_000) { model.experiences.state.first { it.ready } }
                    val gateway = model.sceneMusic
                    val source = gateway.sources(SceneSource.NETEASE).single { it.kind == SceneSourceKind.PLAYLIST }
                    val cloudRef = gateway.tracks(source).single().ref
                    assertEquals(
                        2021,
                        fixture.cloud
                            .sceneTracks(listOf(cloudRef.id), fixture.cloud.likes.value.session)
                            .single()
                            .releaseYear,
                    )
                    val order = listOf(SceneTrackRef(SceneSource.LOCAL, local[0].id), cloudRef, SceneTrackRef(SceneSource.LOCAL, local[1].id))
                    assertTrue(gateway.play(order) { true })
                    val expected = listOf(local[0].id, "netease:${cloudRef.id}", local[1].id)
                    assertEquals(expected, model.player.state.value.queue)
                    withContext(Dispatchers.Main) { model.player.pause() }
                    assertFalse(gateway.play(order + SceneTrackRef(SceneSource.LOCAL, "missing")) { true })
                    assertFalse(gateway.play(listOf(cloudRef.copy(owner = "different-account"))) { true })
                    assertEquals(expected, model.player.state.value.queue)
                    val online = requireNotNull(fixture.cloud.activeQueue)
                    val recovered = fixture.cloud.recoverQueue(expected, online.encode())!!
                    val (songs, selection) = PlaybackSnapshot(expected, 1, 800).restore(local, recovered.songs)
                    assertEquals(expected, songs.map(Song::id))
                    assertEquals(1 to 800L, selection)
                } finally {
                    withContext(Dispatchers.Main) {
                        model.player.clear()
                        owner.clear()
                    }
                }
            }
        }

    private fun withLocalPlayer(
        fixture: Fixture = Fixture(),
        test: suspend (AmiViewModel, List<Song>) -> Unit,
    ) = runBlocking {
        withPlaybackFixture(fixture) {
            val songs = fixture.localPlayerSongs()
            val owner = ViewModelStore()
            val model =
                withContext(Dispatchers.Main) {
                    AmiViewModel(fixture.app, { repo, models -> TranslationClient(repo, models) }, repository = fixture.repository)
                        .also { owner.put("local-playback", it) }
                }
            try {
                awaitPlayer(model, "player connected") { it.connected }
                test(model, songs)
            } finally {
                withContext(Dispatchers.Main) {
                    if (model.player.state.value.connected) model.player.clear()
                    owner.clear()
                }
            }
        }
    }

    @Test fun hiddenOrUnavailableTracksDoNotShiftAssistantQueueNumbers() =
        withLocalPlayer { model, local ->
            withTimeout(5_000) { model.experiences.state.first { it.ready } }
            // A queue ID can outlive a catalog entry. Use only fixture audio with an unknown online ID.
            val missing = local[0].copy(id = "netease:9001")
            withContext(Dispatchers.Main) {
                model.player.play(listOf(local[0], missing, local[1]))
                model.player.pause()
            }
            awaitPlayer(model, "mixed queue paused") { it.currentIndex == 0 && it.queue.size == 3 && !it.playing }
            assertHiddenQueueNumbers(model, local[1])
        }

    private suspend fun assertHiddenQueueNumbers(
        model: AmiViewModel,
        second: Song,
    ) {
        val original = assistantPlayer(model, "playback_status", JSONObject()).body
        assertFalse(original.getJSONArray("tracks").getJSONObject(1).getBoolean("available"))
        val shell = model.experiences.state.value
        val hide = JSONArray("""[{"op":"hide_source","id":"netease"}]""")
        assertTrue(model.experiences.edit(ExperiencePage.SHELL, shell.layout.shell, shell.revision, hide, preview = true).ok)
        try {
            val jump = JSONObject().put("action", "jump").put("number", 2).put("queueBatchId", original.getString("queueBatchId"))
            assertEquals("stale_reference", assistantPlayer(model, "queue_control", jump).code)
            val current = assistantPlayer(model, "playback_status", JSONObject().put("query", second.title)).body
            assertEquals(2, current.getInt("count"))
            assertEquals(1, current.getInt("hiddenCount"))
            assertEquals(2, current.getJSONArray("tracks").getJSONObject(0).getInt("number"))
            jump.put("queueBatchId", current.getString("queueBatchId"))
            assertEquals("native_submitted", assistantPlayer(model, "queue_control", jump).code)
            awaitPlayer(model, "second visible item plays the third media item") { it.currentIndex == 2 && it.id == second.id }
        } finally {
            model.experiences.cancelPreview(model.experiences.state.value.revision)
        }
    }

    @Test fun assistantAndSafPauseSeekAndJumpKeepTheirOwnPayloadAndQueueOrdinals() =
        runBlocking {
            withPlaybackFixture(Fixture(checkReadGrant = { uri -> uri.authority == BridgeFixtureDocumentsProvider.AUTHORITY })) { fixture ->
                val songs = fixture.localPlayerSongs()
                val owner = ViewModelStore()
                val model =
                    withContext(Dispatchers.Main) {
                        AmiViewModel(fixture.app, { repository, models -> TranslationClient(repository, models) }, repository = fixture.repository)
                            .also { owner.put("saf-player", it) }
                    }
                val folder = File(BridgeFixtureDocumentsProvider.directory(fixture.app), "fixture-player-${System.nanoTime()}")
                check(folder.mkdirs())
                try {
                    val tree = DocumentsContract.buildTreeDocumentUri(BridgeFixtureDocumentsProvider.AUTHORITY, folder.name)
                    withContext(Dispatchers.Main) {
                        model.library.setBridgeFolder(tree)
                        model.setBridgeEnabled(true)
                    }
                    val token = withContext(Dispatchers.IO) { model.bridge.newToken() }

                    suspend fun bridge(
                        id: String,
                        action: String,
                        payload: JSONObject,
                    ) = safRequest(model, folder, id, action, token, payload).getString("status")

                    awaitPlayer(model, "controller connected") { it.connected }
                    withContext(Dispatchers.Main) { model.player.clear() }
                    awaitPlayer(model, "queue cleared") { it.id == null && it.queue.isEmpty() }
                    assertEquals("playback_unavailable", assistantPlayer(model, "playback_control", JSONObject().put("action", "pause")).code)
                    assertEquals(AgentProtocol.STATUS_SUCCESS, bridge("idle-pause", "player.pause", JSONObject()))
                    assertEquals(AgentProtocol.STATUS_FAILED, bridge("idle-jump", "player.jump", JSONObject().put("index", 0)))
                    withContext(Dispatchers.Main) { model.play(listOf(songs[0], songs[1], songs[0])) }
                    awaitPlayer(model, "first queue entry playing") { it.playing && it.currentIndex == 0 && it.duration > 0L }
                    assertPauseAndSeek(model, ::bridge)
                    assertQueueJump(model, songs, ::bridge)
                    assertPrivateFmJump(fixture, model, ::bridge)
                } finally {
                    withContext(Dispatchers.Main) {
                        model.player.clear()
                        owner.clear()
                    }
                    folder.deleteRecursively()
                }
            }
        }

    @Test fun filteredQueueActionsKeepThePlayingOccurrenceAndRejectStaleSelections() =
        withLocalPlayer { model, (a, b) ->
            withContext(Dispatchers.Main) {
                model.play(listOf(a, a, b, a))
                model.player.mode(PlayMode.Loop)
                model.player.pause()
            }
            val original = awaitPlayer(model, "paused queue") { !it.playing && it.currentIndex == 0 && it.queue.size == 4 }
            val status = assistantPlayer(model, "playback_status", JSONObject().put("query", b.title)).body
            assertEquals(4, status.getInt("count"))
            assertEquals(1, status.getInt("matchCount"))
            assertEquals(3, status.getJSONArray("tracks").getJSONObject(0).getInt("number"))
            assertFalse(status.toString().contains(b.uri))
            val next = JSONObject().put("action", "play_next").put("queueBatchId", status.getString("queueBatchId"))
            assertEquals("invalid_number", assistantPlayer(model, "queue_control", next.put("number", 2)).code)
            assertEquals("queue_already_current", assistantPlayer(model, "queue_control", next.put("number", 1)).code)
            assertEquals("native_submitted", assistantPlayer(model, "queue_control", next.put("number", 3)).code)
            val changed =
                awaitPlayer(model, "queue reordered without resuming") {
                    it.queue == listOf(a.id, b.id, a.id, a.id) && it.currentIndex == 0 && !it.playing
                }
            assertEquals("stale_reference", assistantPlayer(model, "queue_control", next).code)
            withContext(Dispatchers.Main) {
                assertFalse(model.playback.removeFromQueue(original, 1))
                assertFalse(model.playback.removeFromQueue(changed, 0))
                assertTrue(model.playback.removeFromQueue(changed, 3))
            }
            awaitPlayer(model, "only one occurrence removed") { it.queue == listOf(a.id, b.id, a.id) }
            assertTrue(
                model.repository.library.value.songsById
                    .containsKey(a.id),
            )
            val snapshot = assistantPlayer(model, "playback_status", JSONObject().put("query", a.title)).body
            assertTrue(snapshot.getBoolean("canUndo"))
            val repeated = snapshot.getJSONArray("tracks")
            assertEquals(listOf(1, 3), List(repeated.length()) { repeated.getJSONObject(it).getInt("number") })
            next.put("queueBatchId", snapshot.getString("queueBatchId"))
            withContext(Dispatchers.Main) {
                model.player.jump(1)
                model.player.pause()
            }
            awaitPlayer(model, "current changed without a queue edit") { it.currentIndex == 1 && !it.playing }
            assertEquals("stale_reference", assistantPlayer(model, "queue_control", next).code)
            val undo = JSONObject().put("queueBatchId", snapshot.getString("queueBatchId")).put("action", "undo")
            assertEquals("queue_undo_unavailable", assistantPlayer(model, "queue_control", undo).code)
            assertEquals(listOf(a.id, b.id, a.id), model.player.state.value.queue)
        }

    @Test fun queueUndoChecksTheSessionAndRestoresOnlyTheRemovedOccurrence() =
        withLocalPlayer { model, (a, b) ->
            withContext(Dispatchers.Main) {
                model.play(listOf(a, b, a, b), 1)
                model.player.pause()
            }
            val original = awaitPlayer(model, "paused before removal") { it.currentIndex == 1 && !it.playing && it.queue.size == 4 }
            withContext(Dispatchers.Main) { assertTrue(model.playback.removeFromQueue(original, 0)) }
            val shortened = awaitPlayer(model, "only the first entry removed") { it.currentIndex == 0 && it.queue == listOf(b.id, a.id, b.id) }
            withContext(Dispatchers.Main) {
                assertNull(model.playback.undoableQueueRevision(setOf("local")))
                assertFalse(model.playback.undoQueueChange(shortened.queueRevision, emptySet()) { false })
                assertFalse(model.playback.undoQueueChange(original.queueRevision, emptySet()) { true })
            }
            assertEquals(shortened.queue, model.player.state.value.queue)
            val status = assistantPlayer(model, "playback_status", JSONObject()).body
            assertTrue(status.getBoolean("canUndo"))
            val undo = JSONObject().put("queueBatchId", status.getString("queueBatchId")).put("action", "undo")
            assertEquals("native_submitted", assistantPlayer(model, "queue_control", undo).code)
            val restored = awaitPlayer(model, "original paused occurrence restored") { it.queue == original.queue && it.currentIndex == 1 && !it.playing }
            assertEquals("stale_reference", assistantPlayer(model, "queue_control", undo).code)
            assertFalse(assistantPlayer(model, "playback_status", JSONObject()).body.getBoolean("canUndo"))
            withContext(Dispatchers.Main) {
                assertTrue(model.playback.removeFromQueue(restored, 2))
                assertTrue(model.playback.undoableQueueRevision(emptySet()) != null)
                model.setUiActive(false)
                assertNull(model.playback.undoableQueueRevision(emptySet()))
            }
        }

    @Test fun queuePagesShareTreeChecksButRevalidateBeforeRemovalAndUndo() {
        val root = DocumentsContract.buildTreeDocumentUri("com.longzhousz.ami.test.local-grants", "queue-root")
        val granted = AtomicBoolean(true)
        val checks = AtomicInteger()
        val fixture =
            Fixture { uri ->
                if (uri == root) checks.incrementAndGet()
                uri == root && granted.get()
            }
        withLocalPlayer(fixture) { model, (first, second) ->
            val track = second.copy(sourceUri = localGrantSong(root, "cue").uri)
            withContext(Dispatchers.IO) {
                fixture.repository.db.upsert(track)
                fixture.repository.reload()
            }
            withContext(Dispatchers.Main) {
                model.play(listOf(first) + List(9) { track })
                model.player.pause()
            }
            val original = awaitPlayer(model, "duplicate queue paused") { it.queue.size == 10 && it.currentIndex == 0 && !it.playing }
            checks.set(0)
            val currentOnly = JSONObject().put("currentOnly", true)
            val now = assistantPlayer(model, "playback_status", currentOnly).body
            assertEquals(first.title, now.getJSONObject("currentTrack").getString("title"))
            assertFalse(now.has("tracks"))
            assertEquals(0, checks.get())
            val invalid = JSONObject().put("queueBatchId", now.getString("queueBatchId")).put("action", "remove").put("number", 2)
            assertEquals("invalid_number", assistantPlayer(model, "queue_control", invalid).code)
            assertEquals("invalid_arguments", assistantPlayer(model, "playback_status", currentOnly.put("query", track.title)).code)
            assertEquals("invalid_arguments", assistantPlayer(model, "playback_status", JSONObject().put("currentOnly", 1)).code)
            val page = assistantPlayer(model, "playback_status", JSONObject()).body
            assertEquals(1, checks.get())
            assertEquals(track.title, page.getJSONArray("tracks").getJSONObject(9).getString("title"))
            val remove = JSONObject().put("action", "remove").put("number", 10).put("queueBatchId", page.getString("queueBatchId"))
            granted.set(false)
            assertEquals("unavailable_object", assistantPlayer(model, "queue_control", remove).code)
            assertEquals(original.queue, model.player.state.value.queue)
            val denied = assistantPlayer(model, "playback_status", JSONObject()).body
            assertFalse(denied.toString().contains(track.title))
            granted.set(true)
            remove.put("queueBatchId", denied.getString("queueBatchId"))
            assertEquals("invalid_number", assistantPlayer(model, "queue_control", remove).code)
            assertEquals(original.queue, model.player.state.value.queue)
            val latest = assistantPlayer(model, "playback_status", JSONObject()).body
            remove.put("queueBatchId", latest.getString("queueBatchId"))
            assertEquals("native_submitted", assistantPlayer(model, "queue_control", remove).code)
            val shorter = awaitPlayer(model, "one duplicate removed") { it.queue.size == 9 }
            granted.set(false)
            assertFalse(model.playback.undoQueueChange(shorter.queueRevision, emptySet()) { true })
            granted.set(true)
            withContext(Dispatchers.IO) { fixture.repository.remove(track) }
            assertFalse(model.playback.undoQueueChange(shorter.queueRevision, emptySet()) { true })
            assertEquals(shorter.queue, model.player.state.value.queue)
        }
    }

    @Test fun movingIdenticalCopiesAcrossThePlayingItemStillInvalidatesOldNumbers() =
        withLocalPlayer { model, songs ->
            val song = songs.first()
            withContext(Dispatchers.Main) {
                model.play(List(3) { song }, 1)
                model.player.mode(PlayMode.Loop)
                model.player.pause()
            }
            val original = awaitPlayer(model, "middle duplicate paused") { it.currentIndex == 1 && it.queue.size == 3 && !it.playing }
            val page = assistantPlayer(model, "playback_status", JSONObject()).body
            val next = JSONObject().put("action", "play_next").put("number", 1).put("queueBatchId", page.getString("queueBatchId"))
            assertEquals("native_submitted", assistantPlayer(model, "queue_control", next).code)
            val moved = awaitPlayer(model, "duplicate moved after current") { it.currentIndex == 0 && !it.playing }
            assertEquals(original.queue, moved.queue)
            assertNotEquals(original.queueRevision, moved.queueRevision)
            assertEquals("stale_reference", assistantPlayer(model, "queue_control", next).code)
            assertTrue(model.playback.undoQueueChange(moved.queueRevision, emptySet()) { true })
            awaitPlayer(model, "same duplicate playing after undo") { it.currentIndex == 1 && it.queue == original.queue && !it.playing }
        }

    @Test fun assistantRelativeSeekPreservesPauseAndRejectsAnOldTrack() =
        withLocalPlayer { model, songs ->
            withContext(Dispatchers.Main) {
                model.play(songs)
                model.player.pause()
            }
            val paused = awaitPlayer(model, "first item paused") { it.currentIndex == 0 && !it.playing && it.duration > 0 }
            assertRelativeSeek(model, paused.duration / 2)
            val page = assistantPlayer(model, "playback_status", JSONObject().put("currentOnly", true)).body
            val summary = JSONObject().put("durationOnly", true)
            val incomplete = assistantPlayer(model, "playback_status", summary).body
            assertEquals(2, incomplete.getInt("count"))
            assertFalse(incomplete.has("queueBatchId") || incomplete.has("tracks") || incomplete.has("totalMs") || incomplete.has("remainingMs"))
            assertEquals("invalid_arguments", assistantPlayer(model, "playback_status", summary.put("offset", 1)).code)
            assertEquals("invalid_arguments", assistantPlayer(model, "playback_status", JSONObject().put("durationOnly", 1)).code)
            val origin = withContext(Dispatchers.Main) { model.experienceRuntime.context() }
            withContext(Dispatchers.Main) {
                model.player.jump(1)
                model.player.pause()
            }
            awaitPlayer(model, "second item paused") { it.currentIndex == 1 && !it.playing }
            val stale =
                withContext(Dispatchers.Main) {
                    val seek = JSONObject().put("action", "seek_relative").put("offsetMs", 500)
                    model.experienceRuntime.execute("native_8_playback_playback_control", seek, origin)
                }
            assertEquals("stale_reference", stale.code)
            val like = JSONObject().put("batchId", page.getString("queueBatchId")).put("number", page.getInt("currentNumber")).put("liked", true)
            val oldHeart = withContext(Dispatchers.Main) { model.experienceRuntime.execute("native_8_playback_favorite_set", like, origin) }
            assertEquals("stale_reference", oldHeart.code)
            assertTrue(
                songs.none {
                    model.repository.library.value.songsById
                        .getValue(it.id)
                        .favorite
                },
            )
        }

    private suspend fun assertRelativeSeek(
        model: AmiViewModel,
        midpoint: Long,
    ) {
        val start = JSONObject().put("action", "seek").put("positionMs", midpoint)
        assertEquals("native_submitted", assistantPlayer(model, "playback_control", start).code)
        awaitPlayer(model, "absolute seek before relative jump") { it.position == midpoint }
        val relative = JSONObject().put("action", "seek_relative")
        assertEquals("invalid_arguments", assistantPlayer(model, "playback_control", relative.put("offsetMs", 0)).code)
        assertEquals("invalid_arguments", assistantPlayer(model, "playback_control", relative.put("offsetMs", 1.5)).code)
        val step = (midpoint / 2).coerceAtLeast(1)
        val rewind = assistantPlayer(model, "playback_control", relative.put("offsetMs", -step))
        assertEquals("native_submitted", rewind.code)
        assertEquals(midpoint - step, rewind.body.getLong("positionMs"))
        awaitPlayer(model, "rewind preserves pause") { !it.playing && it.position == midpoint - step }
        assertEquals("native_submitted", assistantPlayer(model, "playback_control", relative.put("offsetMs", step)).code)
        awaitPlayer(model, "fast forward from the new position") { !it.playing && it.position == midpoint }
    }

    private suspend fun assertPauseAndSeek(
        model: AmiViewModel,
        bridge: suspend (String, String, JSONObject) -> String,
    ) {
        assertEquals("native_submitted", assistantPlayer(model, "playback_control", JSONObject().put("action", "pause")).code)
        val duration = awaitPlayer(model, "assistant pause") { !it.playing }.duration

        suspend fun assistantSeek(position: Long) {
            val input = JSONObject().put("action", "seek").put("positionMs", position)
            assertEquals("native_submitted", assistantPlayer(model, "playback_control", input).code)
        }

        suspend fun bridgeSeek(
            id: String,
            position: Long,
        ) {
            assertEquals(AgentProtocol.STATUS_SUCCESS, bridge(id, "player.seek", JSONObject().put("positionMs", position)))
        }

        val midpoint = duration / 2
        assistantSeek(midpoint)
        awaitPlayer(model, "assistant midpoint seek") { it.position == midpoint }
        bridgeSeek("seek-first-zero", 0)
        awaitPlayer(model, "Bridge zero seek") { it.position == 0L }
        bridgeSeek("seek-midpoint", midpoint)
        awaitPlayer(model, "Bridge midpoint seek") { it.position == midpoint }
        assistantSeek(0)
        awaitPlayer(model, "assistant zero seek") { it.position == 0L }

        for ((index, position) in listOf(-1L, duration + 1L).withIndex()) {
            val input = JSONObject().put("action", "seek").put("positionMs", position)
            assertEquals("invalid_arguments", assistantPlayer(model, "playback_control", input).code)
            assertEquals(AgentProtocol.STATUS_FAILED, bridge("invalid-seek-$index", "player.seek", JSONObject().put("positionMs", position)))
        }
        assertEquals(0L, model.player.state.value.position)
        // At the exact end Media3 may move to the next item. Both entries still accept the boundary.
        assistantSeek(duration)
        bridgeSeek("seek-end", duration)
    }

    private suspend fun assertQueueJump(
        model: AmiViewModel,
        songs: List<Song>,
        bridge: suspend (String, String, JSONObject) -> String,
    ) {
        val batch = assistantPlayer(model, "playback_status", JSONObject()).body.getString("queueBatchId")

        fun jump(number: Int) = JSONObject().put("action", "jump").put("queueBatchId", batch).put("number", number)
        val start = model.playerSelection.value
        assertEquals("invalid_number", assistantPlayer(model, "queue_control", jump(4)).code)
        assertEquals(AgentProtocol.STATUS_FAILED, bridge("invalid-jump", "player.jump", JSONObject().put("index", 3)))
        if (InstrumentationRegistry.getArguments().getString("amiRoutingBaseline") != "true") {
            assertEquals(AgentProtocol.STATUS_FAILED, bridge("fraction-jump", "player.jump", JSONObject().put("index", 0.9)))
            assertEquals(AgentProtocol.STATUS_FAILED, bridge("overflow-jump", "player.jump", JSONObject().put("index", 4_294_967_296L)))
        }
        assertEquals(start, model.playerSelection.value)
        assertEquals("native_submitted", assistantPlayer(model, "queue_control", jump(3)).code)
        awaitPlayer(model, "assistant selects the third queue entry") { it.currentIndex == 2 && it.id == songs[0].id && it.playing }
        assertEquals(start + 1, model.playerSelection.value)
        assertEquals(AgentProtocol.STATUS_SUCCESS, bridge("repeat-first", "player.jump", JSONObject().put("index", "0")))
        awaitPlayer(model, "Bridge selects the first queue entry") { it.currentIndex == 0 && it.id == songs[0].id && it.playing }
        assertEquals(AgentProtocol.STATUS_SUCCESS, bridge("repeat-third", "player.jump", JSONObject().put("index", 2)))
        awaitPlayer(model, "Bridge selects the third queue entry") { it.currentIndex == 2 && it.id == songs[0].id && it.playing }
        assertEquals(start + 3, model.playerSelection.value)
        assertEquals(AgentProtocol.STATUS_DUPLICATE, bridge("repeat-third", "player.jump", JSONObject().put("index", 0)))
        assertEquals(start + 3, model.playerSelection.value)
        withContext(Dispatchers.Main) { model.setBridgePermission("agentPlayback", false) }
        assertEquals(AgentProtocol.STATUS_BLOCKED, bridge("revoked-pause", "player.pause", JSONObject()))
        assertTrue(model.player.state.value.playing)
        withContext(Dispatchers.Main) { model.setBridgePermission("agentPlayback", true) }
        assertEquals(AgentProtocol.STATUS_SUCCESS, bridge("playing-pause", "player.pause", JSONObject()))
        awaitPlayer(model, "Bridge pause") { !it.playing }
        withContext(Dispatchers.Main) { model.player.moveQueueItem(1, 0) }
        awaitPlayer(model, "queue order changed") { it.queue.firstOrNull() == songs[1].id }
        assertEquals("stale_reference", assistantPlayer(model, "queue_control", jump(3)).code)
        assertEquals(start + 3, model.playerSelection.value)
    }

    private suspend fun assertPrivateFmJump(
        fixture: Fixture,
        model: AmiViewModel,
        bridge: suspend (String, String, JSONObject) -> String,
    ) {
        fixture.signIn(42)
        val tracks =
            fixture.cloud
                .search("晴天")
                .tracks
                .filter { it.available }
        val token = UUID.randomUUID().toString()
        val queue = fixture.cloud.prepareQueue(tracks, token)
        withContext(Dispatchers.Main) { model.player.play(OnlineQueueSelection(queue, 1)) }
        withTimeout(10_000) { fixture.cloud.radio.first { it == token } }
        awaitPlayer(model, "private FM queue adopted") { it.queue == queue.songs.map(Song::id) && it.currentIndex == 1 }
        val batch = assistantPlayer(model, "playback_status", JSONObject()).body.getString("queueBatchId")
        val jump = JSONObject().put("action", "jump").put("queueBatchId", batch).put("number", 1)
        val start = model.playerSelection.value
        assertEquals("private_fm_queue_locked", assistantPlayer(model, "queue_control", jump).code)
        assertEquals("private_fm_queue_locked", assistantPlayer(model, "queue_control", jump.put("action", "play_next")).code)
        assertEquals(start, model.playerSelection.value)
        assertEquals(AgentProtocol.STATUS_SUCCESS, bridge("fm-jump", "player.jump", JSONObject().put("index", 0)))
        awaitPlayer(model, "Bridge jump in private FM") { it.currentIndex == 0 }
        assertEquals(start + 1, model.playerSelection.value)
    }

    private suspend fun assistantPlayer(
        model: AmiViewModel,
        name: String,
        payload: JSONObject,
    ) = withContext(Dispatchers.Main) { model.experienceRuntime.run { execute("native_8_playback_$name", payload, context()) } }

    private suspend fun awaitPlayer(
        model: AmiViewModel,
        expected: String,
        predicate: (PlaybackState) -> Boolean,
    ): PlaybackState =
        withTimeoutOrNull(10_000) { model.player.state.first(predicate) } ?: model.player.state.value.let { state ->
            error("Waiting for $expected. Connected=${state.connected}, playing=${state.playing}, position=${state.position}, duration=${state.duration}, index=${state.currentIndex}, queue size=${state.queue.size}")
        }

    @Test fun theSafRegistrySendsOnlyNativeActionsToTheNativeExecutor() =
        runBlocking {
            Fixture(checkReadGrant = { uri -> uri.authority == BridgeFixtureDocumentsProvider.AUTHORITY }).use { fixture ->
                val owner = ViewModelStore()
                val model =
                    withContext(Dispatchers.Main) {
                        AmiViewModel(fixture.app, { repository, models -> TranslationClient(repository, models) }, repository = fixture.repository)
                            .also { owner.put("saf-registry", it) }
                    }
                val folder = File(BridgeFixtureDocumentsProvider.directory(fixture.app), "fixture-route-${System.nanoTime()}")
                check(folder.mkdirs())
                try {
                    val tree = DocumentsContract.buildTreeDocumentUri(BridgeFixtureDocumentsProvider.AUTHORITY, folder.name)
                    withContext(Dispatchers.Main) {
                        model.library.setBridgeFolder(tree)
                        model.setBridgeEnabled(true)
                        AgentProtocol.permissionDefaults.keys.forEach { model.setBridgePermission(it, true) }
                    }
                    model.bridge.playlistDeletionTarget = {
                        PlaylistSession.DeletionTarget(HarnessScope(HarnessCaller.Bridge, "registry", 0), "local", "fixture", PlaylistSummary("id", "Synthetic playlist", 0))
                    }
                    val token = withContext(Dispatchers.IO) { model.bridge.newToken() }
                    assertSafRoutes(model, folder, token)
                    val invalid =
                        listOf(
                            "player.mode" to JSONObject().put("mode", 1),
                            "online.discover" to JSONObject().put("kind", 1),
                            "online.search" to JSONObject().put("query", JSONObject.NULL),
                            "stats.report" to JSONObject().put("scale", "bogus").put("anchor", "2026-01-01"),
                            "stats.report" to JSONObject().put("scale", "month").put("anchor", "2026-02-30"),
                        )
                    for ((index, request) in invalid.withIndex()) {
                        val result = safRequest(model, folder, "invalid-$index", request.first, token, request.second)
                        assertEquals(AgentProtocol.STATUS_INVALID, result.getString("status"))
                        assertEquals(AgentProtocol.ERROR_INVALID_PAYLOAD, result.getString("error"))
                    }
                } finally {
                    withContext(Dispatchers.Main) { owner.clear() }
                    folder.deleteRecursively()
                }
            }
        }

    private suspend fun assertSafRoutes(
        model: AmiViewModel,
        folder: File,
        token: String,
    ) {
        val native = model.library.agentActions
        val seen = CopyOnWriteArrayList<String>()
        val known = AgentProtocol.permissions.keys + AgentProtocol.uiOnlyActions
        val missing = "fixture.absent"

        suspend fun receive(
            action: String,
            payload: JSONObject,
        ): AgentBridge.ActionResult {
            seen += action
            return if (AgentProtocol.isPlaylist(action) || action in native.handledActions) {
                AgentBridge.ActionResult()
            } else {
                native.execute(action, payload)
            }
        }

        for (action in known + missing) {
            val id = "route-${action.replace('.', '-')}"
            val payload = JSONObject().put("source", "local").put("target_request_id", "absent")
            val result =
                safRequest(model, folder, id, action, token, payload) {
                    model.bridge.process(::receive)
                    if (model.bridge.requestInfo().any { it.requestId == id && it.state == AgentProtocol.STATUS_REQUIRES_CONFIRMATION }) {
                        model.bridge.confirm(id, true, ::receive)
                    }
                }
            val expected =
                when {
                    AgentProtocol.requiresUi(action) -> AgentProtocol.STATUS_REQUIRES_UI
                    action == "agent.cancel" -> AgentProtocol.STATUS_CONFLICT
                    action == missing -> AgentProtocol.STATUS_UNKNOWN_ACTION
                    else -> AgentProtocol.STATUS_SUCCESS
                }
            assertEquals(action, expected, result.getString("status"))
            check(File(folder, "$id.result.json").delete())
        }

        val delegated = AgentProtocol.permissions.keys - "agent.cancel"
        assertEquals(delegated, seen.toSet())
        assertEquals(delegated.size, seen.size)
        assertEquals(delegated.filterNot(AgentProtocol::isPlaylist).toSet(), native.handledActions)
        assertEquals(AgentProtocol.STATUS_UNKNOWN_ACTION, native.execute("agent.cancel", JSONObject()).status)
    }

    @Test fun safPlaylistDeleteRequiresTheAuthorizedTargetAndNativeApproval() =
        runBlocking {
            val writeGranted = AtomicBoolean(true)
            Fixture(writeGranted::get) { uri -> uri.authority == BridgeFixtureDocumentsProvider.AUTHORITY }.use { fixture ->
                val owner = ViewModelStore()
                val model =
                    withContext(Dispatchers.Main) {
                        AmiViewModel(
                            fixture.app,
                            clientFactory = { repository, models -> TranslationClient(repository, models) },
                            repository = fixture.repository,
                        ).also { owner.put("saf-playlists", it) }
                    }
                val folder = File(BridgeFixtureDocumentsProvider.directory(fixture.app), "fixture-playlist-${System.nanoTime()}")
                check(folder.mkdirs())
                try {
                    val tree = DocumentsContract.buildTreeDocumentUri(BridgeFixtureDocumentsProvider.AUTHORITY, folder.name)
                    withContext(Dispatchers.Main) {
                        model.library.setBridgeFolder(tree)
                        model.setBridgeEnabled(true)
                        model.setBridgePermission("agentLibrary", true)
                    }
                    var token = withContext(Dispatchers.IO) { model.bridge.newToken() }
                    val payload = JSONObject().put("source", "local").put("operation", "create").put("name", "同名测试歌单")

                    suspend fun create(id: String) = safRequest(model, folder, id, "playlist.manage", token, payload)
                    assertEquals(AgentProtocol.STATUS_BLOCKED, create("blocked-create").getString("status"))
                    withContext(Dispatchers.Main) { model.setBridgePermission("agentPlaylists", true) }
                    val first = create("create-first").getJSONObject("data").getString("ref")
                    val second = create("create-second").getJSONObject("data").getString("ref")
                    assertTrue(first != second)
                    assertEquals(AgentProtocol.STATUS_DUPLICATE, create("create-second").getString("status"))
                    assertEquals(
                        2,
                        model.repository.localPlaylists
                            .load()
                            .playlists.size,
                    )

                    suspend fun requestDelete(
                        id: String,
                        ref: String,
                    ) {
                        File(folder, "$id.request.json").writeText(
                            JSONObject()
                                .put("request_id", id)
                                .put("token", token)
                                .put("action", "playlist.delete")
                                .put("payload", JSONObject().put("source", "local").put("ref", ref))
                                .toString(),
                        )
                        withTimeout(5_000) {
                            while (model.library.bridgePending.value
                                    .none { it.requestId == id }
                            ) {
                                model.processBridge()
                                val early = File(folder, "$id.result.json")
                                if (early.length() > 0) {
                                    val response = JSONObject(early.readText())
                                    error("No native confirmation for $id (${response.optString("status")}/${response.optString("error")})")
                                }
                                delay(20)
                            }
                        }
                        assertEquals(
                            "删除歌单「同名测试歌单」 · 0 首 · ${ref.takeLast(6)}",
                            model.library.bridgePending
                                .value
                                .first { it.requestId == id }
                                .label,
                        )
                        assertEquals(
                            2,
                            model.repository.localPlaylists
                                .load()
                                .playlists.size,
                        )
                    }

                    requestDelete("delete-old-token", second)
                    token = withContext(Dispatchers.IO) { model.bridge.newToken() }
                    model.confirmBridgePending("delete-old-token", true)
                    val rejected = JSONObject(File(folder, "delete-old-token.result.json").readText())
                    assertEquals(AgentProtocol.STATUS_BLOCKED, rejected.getString("status"))
                    val list = safRequest(model, folder, "read-current-lists", "playlist.manage", token, JSONObject().put("source", "local").put("operation", "list"))
                    val ref =
                        list
                            .getJSONObject("data")
                            .getJSONArray("playlists")
                            .getJSONObject(1)
                            .getString("ref")
                    requestDelete("delete-no-write", ref)
                    writeGranted.set(false)
                    model.confirmBridgePending("delete-no-write", true)
                    assertEquals(
                        2,
                        model.repository.localPlaylists
                            .load()
                            .playlists.size,
                    )
                    assertEquals(
                        AgentProtocol.STATUS_BLOCKED,
                        JSONObject(File(folder, "delete-no-write.result.json").readText()).getString("status"),
                    )
                    writeGranted.set(true)
                    requestDelete("delete-approved", ref)
                    model.confirmBridgePending("delete-approved", true)
                    assertEquals(
                        1,
                        model.repository.localPlaylists
                            .load()
                            .playlists.size,
                    )
                    assertEquals(
                        AgentProtocol.STATUS_SUCCESS,
                        JSONObject(File(folder, "delete-approved.result.json").readText()).getString("status"),
                    )
                } finally {
                    withContext(Dispatchers.Main) { owner.clear() }
                    folder.deleteRecursively()
                }
            }
        }

    @Test fun revokingOneLocalRootInvalidatesTheMixedBatchAndFiltersTheNextSearch() =
        runBlocking {
            val rootA = DocumentsContract.buildTreeDocumentUri("com.longzhousz.ami.test.local-grants", "root-a")
            val rootB = DocumentsContract.buildTreeDocumentUri("com.longzhousz.ami.test.local-grants", "root-b")
            val grants = ConcurrentHashMap.newKeySet<Uri>().apply { addAll(listOf(rootA, rootB)) }
            val revokeOnRootBRead = AtomicBoolean()
            val trackA = localGrantSong(rootA, "a")
            val trackB = localGrantSong(rootB, "b")
            Fixture { uri ->
                val granted = uri in grants
                if (uri == rootB && revokeOnRootBRead.compareAndSet(true, false)) grants.remove(rootB)
                granted
            }.use { fixture ->
                val repository = fixture.repository
                // Root B's persisted grant survives removing its folder from future scans.
                repository.prefs
                    .edit()
                    .putStringSet("roots", setOf(rootA.toString()))
                    .commit()
                repository.db.upsert(trackA)
                repository.db.upsert(trackB)
                val kernel = HarnessKernel(listOf(localHarnessProvider(repository) { _, _ -> error("Revoked track reached the player") }))
                val caller = HarnessContext(HarnessCaller.Assistant, "local-grants", 0, isCurrent = { true })
                val assistant = ExperienceMusicHarness(kernel) { it == caller.account }
                val arguments = args("本地授权样本").put("source", "local")

                suspend fun search() = (kernel.execute("local", MusicOperations.Search, caller, MusicSearch("本地授权样本")) as HarnessResult.Complete).value.tracks

                val mixed = search()
                assertEquals(setOf(trackA.id, trackB.id), mixed.map { it.target.id }.toSet())
                assertTrue(kernel.canReferenceMusic(caller, mixed))
                val initial = checkNotNull(assistant.search(arguments, caller.account).searchResults)
                assertEquals(setOf(trackA.title, trackB.title), initial.tracks.map { it.title }.toSet())
                grants.remove(rootB)
                assertFalse(kernel.canReferenceMusic(caller, mixed))
                assertNull(assistant.currentBatch(caller.account))
                val selection = MusicSelection(mixed, mixed.indexOfFirst { it.target.id == trackB.id })
                assertTrue(kernel.prepareMusic("local", caller, selection) is HarnessResult.Failed)
                assertEquals(listOf(trackA.id), search().map { it.target.id })

                grants.add(rootB)
                revokeOnRootBRead.set(true)
                val published = assistant.search(arguments, caller.account)
                assertFalse(revokeOnRootBRead.get())
                assertEquals(listOf(trackA.title), checkNotNull(published.searchResults).tracks.map { it.title })
            }
        }

    private fun localGrantSong(
        root: Uri,
        id: String,
    ) = Song(
        id = "local-grant-$id",
        uri = DocumentsContract.buildDocumentUriUsingTree(root, "$id.flac").toString(),
        folder = "授权夹具",
        title = "本地授权样本 $id",
    )

    @Suppress("LongParameterList")
    private suspend fun safRequest(
        model: AmiViewModel,
        folder: File,
        id: String,
        action: String,
        token: String,
        payload: JSONObject,
        process: suspend () -> Unit = model::processBridge,
    ): JSONObject =
        withContext(Dispatchers.IO) {
            val request = File(folder, "$id.request.json")
            val result = File(folder, "$id.result.json")
            result.delete()
            request.writeText(
                JSONObject()
                    .put("request_id", id)
                    .put("action", action)
                    .put("token", token)
                    .put("payload", payload)
                    .toString(),
            )
            withTimeout(5_000) {
                while (request.exists() || result.length() == 0L) {
                    process()
                    delay(20)
                }
            }
            JSONObject(result.readText())
        }

    private fun args(query: String) = JSONObject().put("query", query)

    private fun musicHarness(
        cloud: CloudMusic,
        submit: (OnlineQueueSelection, Long) -> OnlinePlaySubmission,
    ) = ExperienceMusicHarness(HarnessKernel(listOf(neteaseHarnessProvider(cloud, submit = submit)))) { cloud.likes.value.session == it }

    private fun selection(
        batchId: String,
        number: Int,
    ) = JSONObject().put("batchId", batchId).put("number", number)

    private class Gate {
        val started = CompletableDeferred<Unit>()
        private val finish = CountDownLatch(1)

        fun waitForRelease() {
            started.complete(Unit)
            check(finish.await(8, TimeUnit.SECONDS))
        }

        fun release() = finish.countDown()
    }

    private enum class Audio { Full, Trial, Short, Forbidden }

    private class Fixture(
        private val writeGranted: () -> Boolean = { true },
        private val checkReadGrant: ((Uri) -> Boolean)? = null,
    ) : AutoCloseable {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as AmiApplication
        private val root = createTempDirectory(app.cacheDir.toPath(), "qa-native-online-").toFile()
        private val context =
            object : ContextWrapper(app) {
                override fun getNoBackupFilesDir() = root

                override fun getCacheDir() = root

                override fun getFilesDir() = root

                override fun getDatabasePath(name: String) = File(root, name)

                override fun openOrCreateDatabase(
                    name: String,
                    mode: Int,
                    factory: SQLiteDatabase.CursorFactory?,
                    errorHandler: DatabaseErrorHandler?,
                ) = app.openOrCreateDatabase(getDatabasePath(name).path, mode, factory, errorHandler)

                override fun getSharedPreferences(
                    name: String,
                    mode: Int,
                ) = app.getSharedPreferences("${root.name}-$name", mode)

                override fun checkUriPermission(
                    uri: Uri,
                    pid: Int,
                    uid: Int,
                    modeFlags: Int,
                ): Int =
                    when (checkReadGrant?.invoke(uri)) {
                        true -> {
                            if (modeFlags and android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION == 0 || writeGranted()) {
                                PackageManager.PERMISSION_GRANTED
                            } else {
                                PackageManager.PERMISSION_DENIED
                            }
                        }

                        false -> {
                            PackageManager.PERMISSION_DENIED
                        }

                        null -> {
                            super.checkUriPermission(uri, pid, uid, modeFlags)
                        }
                    }
            }
        private val cache = OnlineAudioCache(context)
        private val web = NeteaseTransport(webForm = { it }, open = { FixtureConnection(it) })
        val cloud = CloudMusic(context, direct = true, web, cache)
        private val repositoryHolder = lazy { LibraryRepository(context) { cloud } }
        val repository by repositoryHolder
        var discoveryData = false

        @Volatile var failLastDirectoryPage: Boolean? = null
        val publicKinds = CopyOnWriteArrayList<Int>()
        val directoryReads = AtomicInteger()
        val searchReads = AtomicInteger()
        val privilegeReads = CopyOnWriteArrayList<String>()
        val audioReads = CopyOnWriteArrayList<String>()

        @Volatile var restrictedId: String? = null

        @Volatile var omitPrivilegeStatus = false

        @Volatile var audio = Audio.Full

        @Volatile var slowSearch: Gate? = null

        @Volatile var slowPrivilege: Gate? = null

        @Volatile var slowAudio: Gate? = null

        suspend fun signIn(uid: Int) = cloud.login("MUSIC_U=synthetic-$uid; __csrf=synthetic")

        suspend fun persistQueue(queue: OnlineQueue) =
            withContext(Dispatchers.IO) {
                repository.db.savePlayback(PlaybackSnapshot(queue.songs.map(Song::id)), queueChanged = true, onlinePayload = queue.encode())
            }

        suspend fun queueExists() = savedQueue() != null || context.noBackupFilesDir.resolve("netease-queue.json").exists()

        suspend fun savedQueue() =
            withContext(Dispatchers.IO) {
                val payload = repository.db.playbackCheckpoint()?.onlinePayload
                payload?.takeIf { it.isNotEmpty() }?.decodeToString()
            }

        suspend fun localPlayerSongs(): List<Song> =
            withContext(Dispatchers.IO) {
                val audio = root.resolve("routing.wav")
                val source = Uri.parse("content://com.longzhousz.ami.test.fixtures/document/album.wav")
                checkNotNull(app.contentResolver.openInputStream(source)).use { input -> audio.outputStream().use { input.copyTo(it) } }
                val songs = (1..2).map { Song("routing-$it", Uri.fromFile(audio).toString(), folder = "routing", title = "Routing $it") }
                songs.forEach(repository.db::upsert)
                repository.load()
                withTimeout(10_000) { repository.library.first { it.songsById.keys.containsAll(songs.map(Song::id)) } }
                songs
            }

        override fun close() {
            if (repositoryHolder.isInitialized()) {
                repository.scope.cancel()
                repository.db.close()
                app.deleteSharedPreferences("${root.name}-ami")
            }
            cache.close()
            root.deleteRecursively()
        }

        private fun track(
            id: Int,
            title: String = "晴天",
        ) = JSONObject()
            .put("id", id)
            .put("name", title)
            .put("dt", 180_000)
            .put("ar", JSONArray().put(JSONObject().put("name", "乐团 $id")))
            .put("al", JSONObject().put("name", "现场 $id").put("publishTime", 1_609_459_200_000L))
            .put("privilege", JSONObject().put("st", if (id == 103) -200 else 0))

        private fun album(
            id: Int,
            title: String,
        ) = JSONObject()
            .put("id", id)
            .put("name", title)
            .put("size", 1)
            .put("artists", JSONArray().put(JSONObject().put("name", "北岸")))

        private fun publicSearch(request: JSONObject): JSONObject {
            val kind = request.getInt("type")
            publicKinds += kind
            if (kind == 1) return search(request.getString("s"))
            check(kind == 10)
            searchReads.incrementAndGet()
            return JSONObject().put("result", JSONObject().put("albums", JSONArray().put(album(44, "公共专辑"))).put("albumCount", 1))
        }

        private fun search(query: String): JSONObject {
            searchReads.incrementAndGet()
            if (query == "慢") slowSearch?.waitForRelease()
            val tracks =
                when (query) {
                    "空" -> emptyList()
                    "长名单" -> listOf(track(101, "  \u0001${"长".repeat(190)}"), track(101, "第二份资料")) + (102..112).map { track(it) }
                    else -> (101..103).map { track(it) }
                }
            return JSONObject().put("result", JSONObject().put("songs", JSONArray(tracks)).put("songCount", tracks.size))
        }

        private fun detail(request: JSONObject): JSONObject {
            val requested = JSONArray(request.getString("c"))
            if (discoveryData) {
                val tracks = JSONArray()
                val rights = JSONArray()
                for (i in 0 until requested.length()) {
                    val id = requested.getJSONObject(i).getInt("id")
                    if (id == 489 && failLastDirectoryPage == true) throw java.io.IOException("synthetic unread page")
                    tracks.put(track(id, if (id == 102) "晴夜列车" else "红心海湾"))
                    rights.put(JSONObject().put("id", id).put("st", 0).put("pl", 320000))
                }
                return JSONObject().put("songs", tracks).put("privileges", rights)
            }
            val id = requested.getJSONObject(0).getString("id")
            privilegeReads += id
            slowPrivilege?.waitForRelease()
            val status = if (id == restrictedId || id == "103") -200 else 0
            val privilege = JSONObject().put("id", id).put("pl", 320000)
            if (!omitPrivilegeStatus) privilege.put("st", status)
            return JSONObject()
                .put("songs", JSONArray().put(track(id.toInt())))
                .put("privileges", JSONArray().put(privilege))
        }

        private fun source(request: JSONObject): JSONObject {
            val id = JSONArray(request.getString("ids")).getString(0)
            audioReads += id
            slowAudio?.waitForRelease()
            val mode = audio
            val row =
                JSONObject()
                    .put("id", id)
                    .put("code", if (mode == Audio.Forbidden) 403 else 200)
                    .put("url", if (mode == Audio.Forbidden) JSONObject.NULL else "https://m7.music.126.net/qa-audio.flac")
                    .put("time", if (mode == Audio.Short) 30_000 else 180_000)
                    .put("type", "flac")
                    .put("level", "jyeffect")
                    .put("expi", 600)
            if (mode == Audio.Trial) row.put("freeTrialInfo", JSONObject().put("start", 0).put("end", 30))
            return JSONObject().put("data", JSONArray().put(row))
        }

        private inner class FixtureConnection(
            address: String,
        ) : HttpURLConnection(URI(address).toURL()) {
            private val request = ByteArrayOutputStream()

            override fun connect() = Unit

            override fun disconnect() = Unit

            override fun usingProxy() = false

            override fun getOutputStream() = request

            override fun getResponseCode() = if (url.path == "/eapi/song/enhance/player/url/v1") 403 else 200

            override fun getInputStream() =
                when (url.path) {
                    "/weapi/w/nuser/account/get" -> {
                        val uid = getRequestProperty("Cookie").substringAfter("MUSIC_U=synthetic-").substringBefore(';').toInt()
                        JSONObject().put("profile", JSONObject().put("userId", uid).put("nickname", "测试账号"))
                    }

                    "/weapi/cloudsearch/pc" -> {
                        publicSearch(JSONObject(request.toString("UTF-8")))
                    }

                    "/weapi/user/playlist" -> {
                        val owner = JSONObject(request.toString("UTF-8")).getString("uid")
                        val row =
                            JSONObject()
                                .put("id", 41)
                                .put("name", "测试歌单")
                                .put("trackCount", 1)
                                .put("creator", JSONObject().put("userId", owner))
                        directoryReads.incrementAndGet()
                        val lists = JSONArray().put(row)
                        if (discoveryData) lists.put(JSONObject().put("id", 42).put("name", "红心").put("specialType", 5))
                        JSONObject().put("playlist", lists).put("more", false)
                    }

                    "/weapi/v6/playlist/detail" -> {
                        val id = JSONObject(request.toString("UTF-8")).getString("id")
                        check(id == "41" || (discoveryData && id == "42"))
                        val tracks = JSONArray().put(JSONObject().put("id", 102))
                        if (id == "41" && failLastDirectoryPage != null) (400..489).forEach { tracks.put(JSONObject().put("id", it)) }
                        if (id == "42") tracks.put(JSONObject().put("id", 101))
                        JSONObject().put("playlist", JSONObject().put("trackIds", tracks))
                    }

                    "/weapi/album/sublist" -> {
                        directoryReads.incrementAndGet()
                        JSONObject().put("data", if (discoveryData) JSONArray().put(album(43, "Midnight Atlas")) else JSONArray())
                    }

                    "/weapi/v1/album/43", "/weapi/v1/album/44" -> {
                        val privateAlbum = url.path.endsWith("/43")
                        JSONObject().put("songs", JSONArray().put(track(if (privateAlbum) 107 else 108, if (privateAlbum) "收藏专辑曲目" else "公共专辑曲目")))
                    }

                    "/weapi/v3/discovery/recommend/songs" -> {
                        JSONObject().put("data", JSONObject().put("dailySongs", JSONArray().put(track(101)).put(track(103))))
                    }

                    "/weapi/v1/radio/get" -> {
                        JSONObject().put("data", JSONArray().put(track(102)).put(track(103)))
                    }

                    "/weapi/v3/song/detail" -> {
                        detail(JSONObject(request.toString("UTF-8")))
                    }

                    "/weapi/song/enhance/player/url/v1", "/weapi/song/enhance/player/url" -> {
                        check("MUSIC_U=synthetic-" in getRequestProperty("Cookie"))
                        source(JSONObject(request.toString("UTF-8")))
                    }

                    else -> {
                        error("Unexpected fixture request: ${url.path}")
                    }
                }.put("code", 200).toString().byteInputStream()
        }
    }
}
