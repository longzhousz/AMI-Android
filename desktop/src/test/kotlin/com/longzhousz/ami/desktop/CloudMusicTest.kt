package com.longzhousz.ami.desktop

import com.longzhousz.ami.data.AccountSecret
import com.longzhousz.ami.data.NeteaseAudioUnavailable
import com.longzhousz.ami.data.NeteaseRequestRejected
import com.longzhousz.ami.data.NeteaseTransport
import com.sun.jna.Platform
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URI
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.*

class CloudMusicTest {
    @get:Rule
    val temporary = TemporaryFolder()

    private val profile = """{"code":200,"profile":{"userId":12,"nickname":"Fixture"}}"""

    private class Secrets : AccountSecret {
        var value = ""

        override fun configured() = value.isNotEmpty()

        override fun read() = value.takeIf(String::isNotEmpty)

        override fun save(value: String) {
            this.value = value
        }
    }

    private class Response(
        address: String,
        private val text: String,
    ) : HttpURLConnection(URI(address).toURL()) {
        override fun connect() = Unit

        override fun usingProxy() = false

        override fun disconnect() = Unit

        override fun getResponseCode() = 200

        override fun getContentLengthLong() = text.toByteArray().size.toLong()

        override fun getInputStream() = text.byteInputStream()

        override fun getOutputStream() = ByteArrayOutputStream()
    }

    @Test
    fun assistantKeepsCloudSearchSeparateFromBrowsingAndRevokesPicksOnLogout() =
        runBlocking(Dispatchers.Main) {
            val home = temporary.newFolder()
            val saved = Secrets().apply { save("""{"cookie":"MUSIC_U=test","uid":"12","nickname":"Fixture"}""") }
            val sent = CopyOnWriteArrayList<Pair<String, Int>>()
            val unavailable = """{"id":73,"name":"晚风","ar":[{"name":"南岸"}],"privilege":{"st":-1}}"""
            val playable = """{"id":92,"name":"晚风","ar":[{"name":"北岸"}],"al":{"name":"夜航"},"dt":12000}"""
            val transport =
                NeteaseTransport(
                    webForm = { payload ->
                        val data = JSONObject(payload)
                        if (data.has("s")) sent += data.getString("s") to data.getInt("type")
                        payload
                    },
                    open = { address ->
                        val body =
                            when (URI(address).path) {
                                "/weapi/w/nuser/account/get" -> profile
                                "/weapi/song/like/get" -> """{"code":200,"ids":[]}"""
                                "/weapi/user/playlist" -> """{"code":200,"playlist":[],"more":false}"""
                                "/weapi/cloudsearch/pc" -> """{"code":200,"result":{"songs":[$unavailable,$playable],"songCount":2,"albums":[{"name":"夜航","id":81,"size":1}],"albumCount":1}}"""
                                "/weapi/v1/album/81" -> """{"code":200,"songs":[$playable]}"""
                                else -> error("No audio request is expected before confirmation")
                            }
                        Response(address, body)
                    },
                )
            val model =
                DesktopModel(
                    home,
                    browser = LoginBrowser { fail("A search must not start the browser") },
                    cloudFactory = { CloudMusic(home.toPath(), saved, transport) },
                )
            val chat = model.assistant

            suspend fun send(input: String) {
                chat.send(input)
                while (chat.busy) delay(5)
            }
            try {
                withTimeout(15_000) {
                    while (model.busy || model.cloudBusy) delay(5)
                    model.focusSearch()
                    model.filter("浏览中的搜索")
                    model.online(text = model.cloudInput)
                    while (model.cloudBusy) delay(5)
                    val browserResults = assertNotNull(model.cloudPage)
                    assertEquals(1, browserResults.songs.size)
                    model.show(Panel.Assistant)
                    val before = model.player.state.value
                    for (local in listOf("在本地搜私密关键词", "搜私密关键词 仅限本地", "搜私密关键词，不要联网")) {
                        chat.suggest(local)
                        assertFalse(chat.searchesOnline)
                        chat.submit()
                        while (chat.busy) delay(5)
                        assertEquals(desktopText("nav.importFirst"), chat.reply)
                    }
                    for (invalid in listOf("在网易云搜私密关键词，仅限本地", "搜适合通勤的歌，不要联网", "搜晚风别联网谢谢", "搜《晚风》，不要联网，只要无损")) {
                        send(invalid)
                        assertEquals(desktopText("music.clarifySource"), chat.reply)
                    }
                    chat.suggest("搜一下《晚风》")
                    assertTrue(chat.searchesOnline)
                    chat.submit()
                    while (chat.busy) delay(5)
                    val page = assertNotNull(chat.music.page)
                    assertFalse(assertIs<MusicHit.Track>(page.item(1)).available)
                    assertEquals("北岸", page.item(2)?.artist)
                    send("播放第1首")
                    assertEquals(desktopText("music.unavailable"), chat.reply)
                    assertSame(page, chat.music.page)
                    assertNull(chat.confirmation)
                    send("第二首")
                    assertTrue("北岸" in assertNotNull(chat.confirmation))
                    chat.cancel()
                    send("在网易云找专辑《夜航》")
                    assertIs<MusicHit.OnlineAlbum>(chat.music.page?.item(1))
                    send("打开第一张")
                    assertEquals(
                        "北岸",
                        chat.music.page
                            ?.item(1)
                            ?.artist,
                    )
                    assertSame(browserResults, model.cloudPage)
                    assertEquals("浏览中的搜索", model.cloudInput)
                    assertEquals("浏览中的搜索", model.cloudQuery)
                    assertEquals(listOf("浏览中的搜索" to 1, "晚风" to 1, "夜航" to 10), sent.toList())
                    send("１")
                    assertTrue("夜航" in assertNotNull(chat.confirmation))
                    assertEquals(before, model.player.state.value)
                    model.logout()
                    while (model.cloudBusy) delay(5)
                    assertNull(chat.confirmation)
                    assertNull(chat.music.page)
                    assertFalse(page.valid(model))
                    chat.confirm()
                    assertEquals(before.queue, model.player.state.value.queue)
                    assertFalse(saved.configured())
                }
            } finally {
                model.shutdown()
            }
        }

    @Test
    fun assistantCancellationCannotReplaceANewerReplyWithLateSearchResults() =
        runBlocking(Dispatchers.Main) {
            val home = temporary.newFolder()
            val saved = Secrets().apply { save("""{"cookie":"MUSIC_U=test","uid":"12","nickname":"Fixture"}""") }
            val request = CompletableDeferred<Unit>()
            val release = CountDownLatch(1)
            val returned = CompletableDeferred<Unit>()
            val transport =
                NeteaseTransport(webForm = { it }, open = { address ->
                    val body =
                        when (URI(address).path) {
                            "/weapi/w/nuser/account/get" -> {
                                profile
                            }

                            "/weapi/song/like/get" -> {
                                """{"code":200,"ids":[]}"""
                            }

                            "/weapi/user/playlist" -> {
                                """{"code":200,"playlist":[],"more":false}"""
                            }

                            "/weapi/cloudsearch/pc" -> {
                                request.complete(Unit)
                                check(release.await(12, TimeUnit.SECONDS))
                                returned.complete(Unit)
                                """{"code":200,"result":{"songs":[{"id":2,"name":"迟到的搜索"}],"songCount":1}}"""
                            }

                            else -> {
                                error("Unexpected request")
                            }
                        }
                    Response(address, body)
                })
            val model = DesktopModel(home, cloudFactory = { CloudMusic(home.toPath(), saved, transport) })
            val chat = model.assistant
            try {
                withTimeout(15_000) {
                    while (model.busy || model.cloudBusy) delay(5)
                    model.show(Panel.Assistant)
                    chat.send("播放《迟到的搜索》")
                    request.await()
                    model.show(null)
                    model.show(Panel.Assistant)
                    chat.send("当前音量")
                    while (chat.busy) delay(5)
                    val newer = chat.reply
                    assertTrue("音量" in newer)
                    release.countDown()
                    returned.await()
                    delay(100)
                    assertEquals(newer, chat.reply)
                    assertNull(chat.confirmation)
                    assertNull(chat.music.page)
                }
            } finally {
                release.countDown()
                model.shutdown()
            }
        }

    @Test
    fun emptyLibraryRestoresTheCloudSessionWithoutRequestingANewLogin() =
        runBlocking(Dispatchers.Main) {
            val home = temporary.newFolder()
            val saved = Secrets().apply { save("""{"cookie":"MUSIC_U=test","uid":"12","nickname":"Fixture"}""") }
            val transport =
                NeteaseTransport(webForm = { it }, open = { address ->
                    val body =
                        when (URI(address).path) {
                            "/weapi/w/nuser/account/get" -> profile
                            "/weapi/song/like/get" -> """{"code":200,"ids":[]}"""
                            "/weapi/user/playlist" -> """{"code":200,"playlist":[],"more":false}"""
                            "/weapi/album/sublist" -> """{"code":200,"data":[{"id":111,"name":"Record","size":1}],"hasMore":false}"""
                            else -> error("Unexpected fixture request")
                        }
                    Response(address, body)
                })
            val model =
                DesktopModel(
                    home,
                    browser = LoginBrowser { fail("Should reuse the saved session") },
                    cloudFactory = { CloudMusic(home.toPath(), saved, transport) },
                )
            try {
                withTimeout(6000) {
                    while (model.busy || model.cloudBusy) delay(5)
                    assertEquals("Fixture", model.cloudUser)
                    assertFalse(model.hasLocalMusic)
                    assertEquals(Page.Online, model.page)
                    model.navigate(Page.Albums)
                    while (model.cloudBusy) delay(5)
                    assertEquals("Record", model.cloudLists.single().title)
                    model.navigate(Page.Lists)
                    assertTrue(model.cloudLists.isEmpty())
                    model.focusSearch()
                    assertTrue(model.searchRequested)
                    assertEquals(Page.Online, model.page)
                }
            } finally {
                model.shutdown()
            }
        }

    @Test
    fun closingCloudSearchAndLeavingLikesCannotReplaceTheSelectedAlbumShelf() =
        runBlocking(Dispatchers.Main) {
            val search = CountDownLatch(1)
            val release = CountDownLatch(1)
            val likes = CountDownLatch(1)
            val finish = CountDownLatch(1)
            val heart = CountDownLatch(1)
            val save = CountDownLatch(1)
            val transport =
                NeteaseTransport(webForm = { it }, open = { address ->
                    val body =
                        when (URI(address).path) {
                            "/weapi/w/nuser/account/get" -> {
                                profile
                            }

                            "/weapi/song/like/get" -> {
                                """{"code":200,"ids":[42]}"""
                            }

                            "/weapi/user/playlist" -> {
                                """{"code":200,"playlist":[{"id":321,"name":"Hearts","specialType":5,"trackCount":1}],"more":false}"""
                            }

                            "/weapi/album/sublist" -> {
                                """{"code":200,"data":[{"id":111,"name":"Record","size":1}],"hasMore":false}"""
                            }

                            "/weapi/cloudsearch/pc" -> {
                                search.countDown()
                                check(release.await(6, TimeUnit.SECONDS))
                                """{"code":200,"result":{"songs":[{"id":42,"name":"Fixture","dt":12000}],"songCount":1}}"""
                            }

                            "/weapi/v6/playlist/detail" -> {
                                likes.countDown()
                                check(finish.await(6, TimeUnit.SECONDS))
                                """{"code":200,"playlist":{"trackIds":[]}}"""
                            }

                            "/eapi/song/like" -> {
                                heart.countDown()
                                check(save.await(6, TimeUnit.SECONDS))
                                """{"code":200,"playlistId":321}"""
                            }

                            else -> {
                                error("Unexpected fixture request")
                            }
                        }
                    Response(address, body)
                })
            val home = temporary.newFolder()
            val local = temporary.newFolder()
            local.silence()
            Library(home).use { it.scan(local) }
            val model =
                DesktopModel(
                    home,
                    browser = LoginBrowser { confirm -> confirm("MUSIC_U=test") },
                    cloudFactory = { CloudMusic(home.toPath(), Secrets(), transport) },
                )

            suspend fun settled() {
                withTimeout(6000) { while (model.cloudBusy) delay(5) }
            }

            suspend fun awaitCall(gate: CountDownLatch) {
                assertTrue(withContext(Dispatchers.IO) { gate.await(6, TimeUnit.SECONDS) })
            }
            try {
                withTimeout(6000) { while (model.busy) delay(5) }
                assertEquals(Page.Albums, model.page)
                model.switchSource(true)
                settled()
                assertEquals("Fixture", model.cloudUser)
                model.cloudHome(true)
                settled()
                val record = model.cloudLists.single()
                assertEquals("album", record.kind)
                model.focusSearch()
                model.filter("Fixture")
                model.online(text = model.cloudInput)
                awaitCall(search)
                model.closeSearch()
                assertFalse(model.cloudBusy)
                release.countDown()
                model.tab(Destination.Likes)
                awaitCall(likes)
                assertEquals(Page.CloudLikes, model.page)
                model.tab(Destination.Library)
                finish.countDown()
                settled()
                assertTrue(model.cloudAlbums)
                assertEquals(record, model.cloudLists.single())
                assertNull(model.cloudCollection)
                assertEquals("", model.cloudQuery)
                assertNull(model.cloudPage)

                model.focusSearch()
                model.filter("Fixture")
                model.online(text = model.cloudInput)
                settled()
                val song = assertNotNull(model.cloudPage).songs.single()
                assertTrue(model.liked(song))
                model.filter("")
                assertTrue(model.searching)
                assertNull(model.cloudPage)
                assertEquals("", model.cloudQuery)
                model.favorite(song, false)
                awaitCall(heart)
                model.switchSource(false)
                save.countDown()
                withTimeout(6000) { while (model.cloudLikes.pending.isNotEmpty() || model.liked(song)) delay(5) }
                assertEquals(Page.Albums, model.page)
                assertNull(model.cloudPage)
                assertEquals(record, model.cloudLists.single())
                model.logout()
                settled()
                assertFalse(model.cloudLikes.ready)
                assertTrue(model.cloudLists.isEmpty())
            } finally {
                release.countDown()
                finish.countDown()
                save.countDown()
                model.shutdown()
            }
        }

    @Test
    fun webLoginUsesOnlyConfirmedCookiesAndNeverSendsThemToAudioHosts() =
        runTest {
            val path = temporary.newFolder().toPath()
            val secret = Secrets()
            var access = 320_000
            var downloads = 0
            val song = """{"id":42,"name":"fixture","dt":12000,"ar":[{"name":"test"}]}"""
            val transport =
                NeteaseTransport(webForm = { it }, open = { address ->
                    val route = URI(address).path
                    if (route.startsWith("/eapi/")) assertEquals("interfacepc.music.163.com", URI(address).host)
                    val body =
                        when (route) {
                            "/weapi/w/nuser/account/get" -> profile
                            "/weapi/song/like/get" -> """{"code":200,"ids":[42]}"""
                            "/eapi/song/like" -> """{"code":200,"playlistId":321}"""
                            "/weapi/user/playlist" -> """{"code":200,"playlist":[{"id":321,"name":"Hearts","specialType":5,"trackCount":1}],"more":false}"""
                            "/weapi/album/sublist" -> """{"code":200,"data":[{"id":111,"name":"Album","size":1}],"hasMore":false}"""
                            "/weapi/cloudsearch/pc" -> """{"code":200,"result":{"songs":[$song],"songCount":1}}"""
                            "/weapi/song/lyric/v1" -> """{"code":200,"lrc":{"lyric":"[00:01]fixture"}}"""
                            "/weapi/v6/playlist/detail" -> """{"code":200,"playlist":{"trackIds":[{"id":42}]}}"""
                            "/weapi/v3/song/detail" -> """{"code":200,"songs":[$song],"privileges":[{"id":42,"pl":$access,"st":0}]}"""
                            "/eapi/song/enhance/player/url/v1" -> """{"code":200,"data":[{"id":42,"url":"https://m7.music.126.net/test","type":"flac","level":"jyeffect","size":4,"md5":"098f6bcd4621d373cade4e832627b4f6"}]}"""
                            else -> error("Unexpected route")
                        }
                    Response(address, body)
                })
            lateinit var media: Response
            val cache =
                CloudAudioCache(path.resolve("cache")) { address ->
                    downloads++
                    Response(address, "test").also { media = it }
                }
            CloudMusic(path, secret, transport, cache).use { cloud ->
                assertNull(cloud.status())
                val username =
                    cloud.loginWeb { confirm ->
                        assertFalse(secret.configured())
                        confirm("MUSIC_U=test; __csrf=fixture; unrelated=discard")
                    }
                assertEquals("Fixture", username)
                cloud.prepareLibrary()
                assertEquals(username, cloud.status())
                assertEquals("MUSIC_U=test; __csrf=fixture", JSONObject(secret.value).getString("cookie"))
                val list = cloud.playlists().single()
                assertEquals("liked", list.kind)
                assertEquals("album", cloud.albums().single().kind)
                val track = cloud.search("fixture").songs.single()
                assertEquals(
                    track.id,
                    cloud
                        .tracks(list)
                        .songs
                        .single()
                        .id,
                )
                assertEquals(
                    1_000L,
                    cloud
                        .lyrics(track)
                        .lines
                        .single()
                        .time,
                )
                assertTrue(cloud.isFavorite(track))
                cloud.setFavorite(track, false)
                assertFalse(cloud.isFavorite(track))
                val file = cloud.audioFile(track)
                assertNull(media.getRequestProperty("Cookie"))
                assertFalse(media.instanceFollowRedirects)
                assertEquals(file, cloud.audioFile(track))
                assertEquals(1, downloads)
                access = 0
                assertFailsWith<NeteaseAudioUnavailable> { cloud.audioFile(track) }
                assertFalse(file.exists())
                access = 320_000
                val second = cloud.audioFile(track)
                cloud.logout()
                assertFalse(secret.configured())
                assertFalse(second.exists())
            }
        }

    @Test
    fun closedBrowserOrMissingCookieNeverStartsAnAccountRequest() =
        runTest {
            val secret = Secrets()
            val transport = NeteaseTransport(open = { fail("No credentials to verify") })
            CloudMusic(temporary.newFolder().toPath(), secret, transport).use { cloud ->
                assertNull(cloud.loginWeb { null })
                val result =
                    cloud.loginWeb { confirm ->
                        assertFailsWith<IllegalArgumentException> { confirm("") }
                        assertFailsWith<IllegalArgumentException> { confirm("__csrf=discard; MUSIC_U=") }
                        assertFailsWith<IllegalArgumentException> { confirm("MUSIC_U=test\r\nInjected: value") }
                        null
                    }
                assertNull(result)
                assertFalse(secret.configured())
            }
        }

    @Test
    fun browserCanRetryWithoutSavingRejectedOrUnverifiedCredentials() =
        runTest {
            val secret = Secrets()
            val replies = ArrayDeque(listOf("""{"code":503}""", """{"code":200}""", profile))
            val transport =
                NeteaseTransport(webForm = { it }, open = { address ->
                    assertEquals("/weapi/w/nuser/account/get", URI(address).path)
                    Response(address, replies.removeFirst())
                })
            CloudMusic(temporary.newFolder().toPath(), secret, transport).use { cloud ->
                val name =
                    cloud.loginWeb { confirm ->
                        assertFailsWith<NeteaseRequestRejected> { confirm("MUSIC_U=rejected") }
                        assertFalse(secret.configured())
                        assertFailsWith<IllegalStateException> { confirm("MUSIC_U=unverified") }
                        assertFalse(secret.configured())
                        confirm("MUSIC_U=accepted")
                    }
                assertEquals("Fixture", name)
                assertEquals("MUSIC_U=accepted", JSONObject(secret.value).getString("cookie"))
            }
        }

    @Test
    fun webLoginPersistsOnlyTheVerifiedSessionAndRestoresFavorites() =
        runTest {
            val path = temporary.newFolder().toPath()
            val secret = Secrets()
            val requests = mutableMapOf<String, Response>()
            val transport =
                NeteaseTransport(webForm = { it }, open = { address ->
                    val uri = URI(address)
                    assertEquals("https", uri.scheme)
                    assertEquals("music.163.com", uri.rawAuthority)
                    assertFalse("web_session" in address)
                    val body =
                        when (uri.path) {
                            "/weapi/w/nuser/account/get" -> profile
                            "/weapi/song/like/get" -> """{"code":200,"ids":[42]}"""
                            else -> error("Unexpected route")
                        }
                    Response(address, body).also { requests[uri.path] = it }
                })
            CloudMusic(path, secret, transport).use { cloud ->
                val cookie = "MUSIC_U=web_session; __csrf=fixture; NMTID=fixture_id"
                assertEquals("Fixture", cloud.loginWeb { confirm -> confirm("unrelated=ignore; $cookie") })
                assertFalse(requests.containsKey("/weapi/song/like/get"))
                assertEquals(cookie, requests.getValue("/weapi/w/nuser/account/get").getRequestProperty("Cookie"))
                assertEquals(mapOf("cookie" to cookie, "uid" to "12", "nickname" to "Fixture"), JSONObject(secret.value).toMap())
                cloud.prepareLibrary()
                assertTrue(requests.values.none { it.instanceFollowRedirects })
                assertEquals(setOf("42"), cloud.favoriteIds)
            }
            CloudMusic(path, secret, transport).use { restored ->
                assertEquals("Fixture", restored.status())
                assertEquals(setOf("42"), restored.favoriteIds)
            }
        }

    @Test
    fun logoutInvalidatesAnOpenBrowserBeforeConfirmation() =
        runTest {
            val secret = Secrets()
            val transport = NeteaseTransport(open = { fail("The browser belongs to a previous session") })
            CloudMusic(temporary.newFolder().toPath(), secret, transport).use { cloud ->
                val opened = CompletableDeferred<Unit>()
                val proceed = CompletableDeferred<Unit>()
                val login =
                    async {
                        cloud.loginWeb { confirm ->
                            opened.complete(Unit)
                            proceed.await()
                            confirm("MUSIC_U=stale")
                        }
                    }
                opened.await()
                cloud.logout()
                proceed.complete(Unit)
                assertFailsWith<CancellationException> { login.await() }
                assertFalse(secret.configured())
            }
        }

    @Test
    fun cancellationDuringProfileVerificationDoesNotSaveCredentials() =
        runTest {
            val secret = Secrets()
            val requested = CompletableDeferred<Unit>()
            val release = CountDownLatch(1)
            val transport =
                NeteaseTransport(webForm = { it }, open = { url ->
                    requested.complete(Unit)
                    check(release.await(5, TimeUnit.SECONDS))
                    Response(url, profile)
                })
            CloudMusic(temporary.newFolder().toPath(), secret, transport).use { cloud ->
                val login = async { cloud.loginWeb { confirm -> confirm("MUSIC_U=cancelled") } }
                requested.await()
                login.cancel()
                release.countDown()
                assertFailsWith<CancellationException> { login.await() }
                assertFalse(secret.configured())
            }
        }

    @Test
    fun nativeCredentialsNeverFallBackToPlaintext() {
        val file = temporary.newFolder().resolve("test.dpapi")
        val secret = WindowsSecret(file.toPath())
        if (Platform.isWindows()) {
            secret.save("fixture-value")
            secret.save("second-fixture")
            assertEquals("second-fixture", secret.read())
            assertFalse(file.readText().contains("second-fixture"))
            secret.save("")
        } else {
            assertFailsWith<IllegalStateException> { secret.save("fixture-value") }
        }
        assertFalse(file.exists())
    }
}
