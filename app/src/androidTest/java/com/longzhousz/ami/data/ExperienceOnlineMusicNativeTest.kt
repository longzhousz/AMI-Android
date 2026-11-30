package com.longzhousz.ami.data

import android.content.ContextWrapper
import androidx.lifecycle.ViewModelStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.longzhousz.ami.AmiApplication
import com.longzhousz.ami.AmiViewModel
import com.longzhousz.ami.ExperienceOnlineMusic
import com.longzhousz.ami.OnlinePlaySubmission
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URI
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.io.path.createTempDirectory

@RunWith(AndroidJUnit4::class)
class ExperienceOnlineMusicNativeTest {
    @Test fun assistantAndBridgeRequireFreshPrivilegeAndCompleteAudioForTheSameNativeSong() =
        runBlocking {
            Fixture().use { fixture ->
                val owner = ViewModelStore()
                val model = withContext(Dispatchers.Main) { AmiViewModel(fixture.app).also { owner.put("online-actions-fixture", it) } }
                try {
                    fixture.signIn(42)
                    val cloud = fixture.cloud
                    val assistantSelections = mutableListOf<String>()
                    val bridgeSelections = mutableListOf<String>()
                    val assistant =
                        ExperienceOnlineMusic(cloud) { tracks, index, _ ->
                            assistantSelections += tracks[index].id
                            OnlinePlaySubmission.Submitted
                        }
                    val bridge =
                        AgentActions(model.library, model.playback, agentCloud = cloud) { tracks, index, _ ->
                            bridgeSelections += tracks[index].id
                            true
                        }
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
                    assertEquals(AgentProtocol.STATUS_SUCCESS, bridge.execute("online.play", bridgeQueue).status)
                    assertEquals(listOf("102"), assistantSelections)
                    assertEquals(assistantSelections, bridgeSelections)
                    assertEquals(listOf("102", "102"), fixture.audioReads.toList())

                    val priorTrack = cloud.searchForAgent("晴天", session = session).tracks.first()
                    cloud.rememberQueue(listOf(priorTrack), radioToken = "fixture-radio")
                    val priorQueue = fixture.savedQueue()

                    suspend fun refuseSelection() {
                        assertEquals("online_track_unavailable", assistant.preparePlay(play, session, batch.id).invoke().code)
                        assertEquals(AgentProtocol.STATUS_FAILED, bridge.execute("online.play", bridgeQueue).status)
                        assertEquals(priorQueue, fixture.savedQueue())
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
                    assertEquals(listOf("102"), assistantSelections)
                    assertEquals(assistantSelections, bridgeSelections)
                } finally {
                    withContext(Dispatchers.Main) { owner.clear() }
                }
            }
        }

    @Test fun newerSearchWinsAndCapsUniqueRowsWithoutReusingBatchIds() =
        runBlocking {
            Fixture().use { fixture ->
                fixture.signIn(42)
                val online = ExperienceOnlineMusic(fixture.cloud) { _, _, _ -> error("No playback was requested") }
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
                val online = ExperienceOnlineMusic(cloud) { _, _, _ -> error("Stale account submitted playback") }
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
                    val refusal = runCatching { cloud.rememberAgentQueue(fresh.tracks, originalSession) }.exceptionOrNull()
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
                    ExperienceOnlineMusic(fixture.cloud) { tracks, index, _ ->
                        selectedIds += tracks[index].id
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
                val online = ExperienceOnlineMusic(fixture.cloud) { _, _, _ -> error("Cancelled action submitted playback") }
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
                val online = ExperienceOnlineMusic(cloud) { _, _, _ -> error("Stale audio check submitted playback") }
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

    private fun args(query: String) = JSONObject().put("query", query)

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

    private class Fixture : AutoCloseable {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as AmiApplication
        private val root = createTempDirectory(app.cacheDir.toPath(), "qa-native-online-").toFile()
        private val context =
            object : ContextWrapper(app) {
                override fun getNoBackupFilesDir() = root

                override fun getCacheDir() = root
            }
        private val cache = OnlineAudioCache(context)
        private val web = NeteaseTransport(webForm = { it }, open = { FixtureConnection(it) })
        val cloud = CloudMusic(context, direct = true, web, cache)
        val privilegeReads = CopyOnWriteArrayList<String>()
        val audioReads = CopyOnWriteArrayList<String>()

        @Volatile var restrictedId: String? = null

        @Volatile var omitPrivilegeStatus = false

        @Volatile var audio = Audio.Full

        @Volatile var slowSearch: Gate? = null

        @Volatile var slowPrivilege: Gate? = null

        @Volatile var slowAudio: Gate? = null

        suspend fun signIn(uid: Int) = cloud.login("MUSIC_U=synthetic-$uid; __csrf=synthetic")

        fun queueExists() = context.noBackupFilesDir.resolve("netease-queue.json").exists()

        fun savedQueue() = context.noBackupFilesDir.resolve("netease-queue.json").readText()

        override fun close() {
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
            .put("al", JSONObject().put("name", "现场 $id"))
            .put("privilege", JSONObject().put("st", if (id == 103) -200 else 0))

        private fun search(query: String): JSONObject {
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
            val id = JSONArray(request.getString("c")).getJSONObject(0).getString("id")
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
                        search(JSONObject(request.toString("UTF-8")).getString("s"))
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
