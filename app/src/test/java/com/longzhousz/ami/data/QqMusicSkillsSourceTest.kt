package com.longzhousz.ami.data

import com.longzhousz.ami.ExperienceMusicHarness
import com.longzhousz.ami.MUSIC_SOURCE_CANNOT_PLAY
import com.longzhousz.ami.core.harness.HarnessCaller
import com.longzhousz.ami.core.harness.HarnessContext
import com.longzhousz.ami.core.harness.HarnessFailure
import com.longzhousz.ami.core.harness.HarnessKernel
import com.longzhousz.ami.core.harness.HarnessObject
import com.longzhousz.ami.core.harness.HarnessOperation
import com.longzhousz.ami.core.harness.HarnessProvider
import com.longzhousz.ami.core.harness.HarnessResult
import com.longzhousz.ami.core.harness.MusicCandidate
import com.longzhousz.ami.core.harness.MusicCommit
import com.longzhousz.ami.core.harness.MusicOperations
import com.longzhousz.ami.core.harness.MusicSearch
import com.longzhousz.ami.core.harness.MusicSearchPage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URI
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class QqMusicSkillsSourceTest {
    @Test fun searchesWithTheDocumentedRequestAndRegistersSearchForTheAssistantOnly() =
        runBlocking {
            val response = Response(songs(song("Original", "晴天"), more = true))
            val fixture = Fixture { response }
            assertTrue(fixture.kernel.catalog(assistant).isEmpty())
            fixture.source.load()
            assertEquals(listOf(MusicOperations.Search), fixture.kernel.catalog(assistant).map { it.key })
            assertTrue(fixture.kernel.catalog(bridge).isEmpty())
            assertEquals(HarnessResult.Failed(HarnessFailure.UNAVAILABLE), fixture.search(bridge))
            val page = (fixture.search(page = 1) as HarnessResult.Complete).value
            val track = page.tracks.single()
            assertEquals("晴天", track.title)
            assertEquals("测试歌手", track.artist)
            assertEquals("", track.album)
            assertTrue(page.more)
            assertEquals(2, page.nextOffset)
            assertEquals(listOf("https://a.y.qq.com/discover/search"), fixture.addresses)
            assertEquals("POST", response.requestMethod)
            assertEquals("Bearer $KEY", response.getRequestProperty("Authorization"))
            assertEquals("application/json", response.getRequestProperty("Content-Type"))
            assertNull(response.getRequestProperty("Cookie"))
            assertFalse(response.instanceFollowRedirects)
            assertTrue(response.closed)
            val request = JSONObject(response.body.toString("UTF-8"))
            assertEquals("0.0.3", request.getJSONObject("comm").getString("skill_version"))
            val params = request.getJSONObject("params")
            assertEquals("测试 查询", params.getString("keyword"))
            assertEquals("0", params.getString("type"))
            assertEquals(1, params.getInt("page"))
        }

    @Test fun keepsSameTitleVersionsDistinctAndOnlyOpensTheSelectedOfficialSongPage() =
        runBlocking {
            val response =
                Response(
                    songs(
                        song("Original", "同名", "https://y.qq.com/n/ryqq/songDetail/Original?from=test#test"),
                        song("Live", "同名", "https://example.invalid/song/Live"),
                        song("Live", "重复"),
                        song("../other", "无效标识"),
                        song("Cover", "同名", "https://y.qq.com/n/ryqq/songDetail/Original"),
                    ),
                )
            val fixture = Fixture { response }
            fixture.source.load()
            val candidates = fixture.tracks()
            assertEquals(listOf("同名", "同名", "同名"), candidates.map { it.title })
            assertEquals(3, candidates.map { it.target }.distinct().size)
            assertEquals(
                listOf(
                    "https://y.qq.com/n/ryqq/songDetail/Original",
                    "https://i2.y.qq.com/a/song/Live",
                    "https://i2.y.qq.com/a/song/Cover",
                ),
                candidates.map { (it.native as QqMusicSongPage).url },
            )
            assertTrue(fixture.kernel.canReferenceMusic(assistant, candidates))
            assertFalse(fixture.kernel.canReferenceMusic(bridge, candidates))
        }

    @Test fun officialPageSelectionAndNativePlaybackProduceTheirOwnReceipts() =
        runBlocking {
            val fixture = Fixture { Response(songs(song("Studio", "同名"), song("Live", "同名"))) }
            fixture.source.load()
            val submissions = mutableListOf<HarnessObject>()
            val playbackSource = "playback-fixture"
            val playable =
                HarnessProvider(
                    playbackSource,
                    "Playback fixture",
                    listOf(
                        HarnessOperation(MusicOperations.Search) { context, _ ->
                            val track = MusicCandidate(HarnessObject(playbackSource, MusicOperations.TRACK_TYPE, "Live", context.account), "同名", "合成歌手", "现场", true)
                            HarnessResult.Complete(MusicSearchPage(listOf(track)))
                        },
                        HarnessOperation(MusicOperations.PreparePlay) { _, selection ->
                            HarnessResult.Complete(
                                MusicCommit {
                                    submissions += selection.tracks[selection.index].target
                                    HarnessResult.Submitted(Unit)
                                },
                            )
                        },
                    ),
                )
            val account = assistant.account
            val harness = ExperienceMusicHarness(HarnessKernel(listOf(fixture.source.provider, playable))) { it == account }

            fun query(source: String) = JSONObject().put("query", "同名").put("source", source)

            fun select(
                batchId: String,
                number: Int,
            ) = JSONObject().put("batchId", batchId).put("number", number)

            val officialResult = harness.search(query(QQ_MUSIC_SKILLS_SOURCE), account)
            assertEquals("online_search_results", officialResult.code)
            val official = checkNotNull(officialResult.searchResults)
            assertTrue(official.tracks.all { it.canOpenInProvider && !it.available })
            assertEquals("https://i2.y.qq.com/a/song/Live", harness.resultPage(account, official.id, 2)?.url)
            val readOnly = harness.preparePlay(select(official.id, 2), account, official.id).invoke()
            assertEquals(MUSIC_SOURCE_CANNOT_PLAY, readOnly.code)
            assertEquals(2, readOnly.body.getInt("number"))
            assertTrue(submissions.isEmpty())

            val native = checkNotNull(harness.search(query(playbackSource), account).searchResults)
            assertTrue(native.tracks.single().available)
            assertFalse(native.tracks.single().canOpenInProvider)
            assertNull(harness.resultPage(account, native.id, 1))
            assertNull(harness.resultPage(account, official.id, 2))
            val submit = harness.preparePlay(select(native.id, 1), account, native.id)
            assertTrue(submissions.isEmpty())
            assertEquals("online_play_submitted", submit().code)
            assertEquals(HarnessFailure.ALREADY_COMMITTED, submit().code)
            assertEquals(listOf(HarnessObject(playbackSource, MusicOperations.TRACK_TYPE, "Live", account)), submissions)
        }

    @Test fun replacingAndClearingTheKeyInvalidatesOnlyThePreviousReferences() =
        runBlocking {
            val fixture = Fixture { Response(songs(song("Original", "晴天"))) }
            fixture.source.load()
            val before = fixture.tracks()
            assertTrue(fixture.kernel.canReferenceMusic(assistant, before))
            assertFalse(fixture.source.saveKey("qmk-key\r\nInvalid"))
            assertTrue(fixture.kernel.canReferenceMusic(assistant, before))
            assertTrue(fixture.source.saveKey(" qmk-other-fixture-key "))
            assertTrue(fixture.source.configured.value)
            assertFalse(fixture.kernel.canReferenceMusic(assistant, before))
            val after = fixture.tracks()
            assertTrue(fixture.kernel.canReferenceMusic(assistant, after))
            assertTrue(fixture.source.saveKey(" "))
            assertFalse(fixture.source.configured.value)
            assertFalse(fixture.kernel.canReferenceMusic(assistant, after))
            assertTrue(fixture.kernel.catalog(assistant).isEmpty())
        }

    @Test fun confirmedKeyRejectionInvalidatesReferencesAndLeavesTheKeyRemovable() =
        runBlocking {
            val rejections = listOf(401 to "", 200 to """{"ret":11534343,"sub_ret":0}""")
            for ((status, body) in rejections) {
                var rejected = false
                val fixture = Fixture { if (rejected) Response(body, status) else Response(songs(song("Original", "晴天"))) }
                fixture.source.load()
                val before = fixture.tracks()
                rejected = true
                assertEquals(HarnessResult.Failed(QQ_MUSIC_KEY_REJECTED), fixture.search())
                assertTrue(fixture.source.configured.value)
                assertFalse(fixture.kernel.canReferenceMusic(assistant, before))
                fixture.source.load()
                assertTrue(fixture.kernel.catalog(assistant).isEmpty())
                assertEquals(HarnessResult.Failed(HarnessFailure.UNAVAILABLE), fixture.search())
                assertEquals(2, fixture.addresses.size)
                assertTrue(fixture.source.saveKey("qmk-replacement"))
                rejected = false
                assertTrue(fixture.kernel.canReferenceMusic(assistant, fixture.tracks()))
            }
        }

    @Test fun lateResponseCannotRevokeOrPublishUnderTheNewKey() =
        runBlocking {
            val entered = CountDownLatch(1)
            val release = CountDownLatch(1)
            var first = true
            val fixture =
                Fixture {
                    if (first) {
                        first = false
                        object : Response("", 401) {
                            override fun getResponseCode(): Int {
                                entered.countDown()
                                check(release.await(5, TimeUnit.SECONDS))
                                return super.getResponseCode()
                            }
                        }
                    } else {
                        Response(songs(song("Fresh", "新结果")))
                    }
                }
            fixture.source.load()
            val pending = async { fixture.search() }
            try {
                assertTrue(withContext(Dispatchers.IO) { entered.await(5, TimeUnit.SECONDS) })
                assertTrue(fixture.source.saveKey("qmk-other-fixture-key"))
            } finally {
                release.countDown()
            }
            assertEquals(HarnessResult.Failed(HarnessFailure.STALE_REFERENCE), pending.await())
            assertEquals("新结果", fixture.tracks().single().title)
        }

    @Test fun gatewayErrorsRedirectsAndOversizedResponsesCannotBeUsedAsResults() =
        runBlocking {
            val scenarios =
                listOf(
                    Response("""{"ret":1,"sub_ret":0,"songs":[]}""") to QQ_MUSIC_SEARCH_FAILED,
                    Response("""{"sub_ret":10,"songs":[]}""") to QQ_MUSIC_SEARCH_FAILED,
                    Response("""{"ret":"invalid","songs":[]}""") to QQ_MUSIC_SEARCH_FAILED,
                    Response("""{"ret":0,"sub_ret":false,"songs":[]}""") to QQ_MUSIC_SEARCH_FAILED,
                    Response("""{"songs":[]}""", 302) to QQ_MUSIC_SEARCH_FAILED,
                    Response("""{"songs":[]}""", 429) to QQ_MUSIC_RATE_LIMITED,
                    Response("x".repeat(256 * 1024 + 1)) to QQ_MUSIC_SEARCH_FAILED,
                    Response("{}") to QQ_MUSIC_SEARCH_FAILED,
                )
            for ((response, error) in scenarios) {
                val fixture = Fixture { response }
                fixture.source.load()
                assertEquals(HarnessResult.Failed(error), fixture.search())
                assertTrue(fixture.source.configured.value)
                assertFalse(response.instanceFollowRedirects)
                assertTrue(response.closed)
            }
        }

    private class Fixture(
        response: () -> HttpURLConnection,
    ) {
        private var stored = KEY
        val addresses = mutableListOf<String>()
        val source =
            QqMusicSkillsSource(
                isKeyStored = { stored.isNotEmpty() },
                readKey = { stored.takeIf(String::isNotEmpty) },
                writeKey = { stored = it },
                client = QqMusicSkillsClient { address -> addresses.add(address).let { response() } },
            )
        val kernel = HarnessKernel(listOf(source.provider))

        suspend fun search(
            context: HarnessContext = assistant,
            page: Int = 0,
        ) = kernel.execute(QQ_MUSIC_SKILLS_SOURCE, MusicOperations.Search, context, MusicSearch(" 测试 查询 ", limit = 10, offset = page))

        suspend fun tracks(): List<MusicCandidate> = (search() as HarnessResult.Complete).value.tracks
    }

    private open class Response(
        private val json: String,
        private val status: Int = 200,
    ) : HttpURLConnection(URI("https://a.y.qq.com/discover/search").toURL()) {
        val body = ByteArrayOutputStream()
        var closed = false
            private set

        override fun connect() = Unit

        override fun disconnect() {
            closed = true
        }

        override fun usingProxy() = false

        override fun getResponseCode() = status

        override fun getInputStream() = ByteArrayInputStream(json.toByteArray(Charsets.UTF_8))

        override fun getOutputStream() = body
    }

    private companion object {
        const val KEY = "qmk-local-test-key"
        val assistant = HarnessContext(HarnessCaller.Assistant, "assistant", 7L, isCurrent = { true })
        val bridge = assistant.copy(caller = HarnessCaller.Bridge, sessionId = "bridge")

        fun song(
            id: String,
            title: String,
            link: String? = null,
        ): JSONObject =
            JSONObject()
                .put("songMid", id)
                .put("songName", title)
                .put("singerName", "测试歌手")
                .put("songH5Url", link)

        fun songs(
            vararg rows: JSONObject,
            more: Boolean = false,
        ) = JSONObject().put("songs", JSONArray(rows.toList())).put("hasMore", more).toString()
    }
}
