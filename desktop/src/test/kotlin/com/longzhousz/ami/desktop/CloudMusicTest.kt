package com.longzhousz.ami.desktop

import com.longzhousz.ami.data.AccountSecret
import com.longzhousz.ami.data.NeteaseAudioUnavailable
import com.longzhousz.ami.data.NeteaseTransport
import com.sun.jna.Platform
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URI
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.*

class CloudMusicTest {
    @get:Rule
    val temporary = TemporaryFolder()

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
        private val headers: Map<String, List<String>> = emptyMap(),
    ) : HttpURLConnection(URI(address).toURL()) {
        override fun connect() = Unit

        override fun usingProxy() = false

        override fun disconnect() = Unit

        override fun getHeaderFields() = headers

        override fun getResponseCode() = 200

        override fun getContentLengthLong() = text.toByteArray().size.toLong()

        override fun getInputStream() = text.byteInputStream()

        override fun getOutputStream() = ByteArrayOutputStream()
    }

    @Test
    fun qrLoginUsesOnlyConfirmedCookiesAndNeverSendsThemToAudioHosts() =
        runTest {
            val path = temporary.newFolder().toPath()
            val secret = Secrets()
            var scanned = false
            var poll = 0
            var access = 320_000
            var downloads = 0
            val song = """{"id":42,"name":"fixture","dt":12000,"ar":[{"name":"test"}]}"""
            val transport =
                NeteaseTransport(webForm = { it }, open = { address ->
                    val route = URI(address).path
                    if (route.startsWith("/eapi/")) assertEquals("interfacepc.music.163.com", URI(address).host)
                    val body =
                        when (route) {
                            "/weapi/login/qrcode/unikey" -> """{"code":200,"unikey":"fixture_key"}"""
                            "/weapi/login/qrcode/client/login" -> """{"code":${if (poll++ == 0) 802 else 803}}"""
                            "/weapi/w/nuser/account/get" -> """{"code":200,"profile":{"userId":12,"nickname":"Fixture"}}"""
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
                    Response(address, body, mapOf("Set-Cookie" to listOf("MUSIC_U=test; Secure", "__csrf=fixture; Secure", "unrelated=discard")))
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
                    cloud.login({ assertEquals("https://music.163.com/login?code=fixture_key", it) }) {
                        assertFalse(secret.configured())
                        scanned = true
                    }
                assertTrue(scanned)
                assertEquals("Fixture", username)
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
    fun expiredQrDoesNotAdoptPendingCookies() =
        runTest {
            val secrets = Secrets()
            val transport =
                NeteaseTransport(webForm = { it }, open = { url ->
                    val result = if ("unikey" in url) """{"code":200,"unikey":"key"}""" else """{"code":800}"""
                    Response(url, result, mapOf("Set-Cookie" to listOf("MUSIC_U=discard")))
                })
            CloudMusic(temporary.newFolder().toPath(), secrets, transport).use { cloud ->
                assertFailsWith<IllegalStateException> { cloud.login({}) }
                assertFalse(secrets.configured())
            }
        }

    @Test
    fun logoutInvalidatesAnInFlightQrSignIn() =
        runTest {
            val secrets = Secrets()
            var scans = 0
            val signedOut = CountDownLatch(1)
            val transport =
                NeteaseTransport(webForm = { it }, open = { url ->
                    val result =
                        when {
                            "unikey" in url -> {
                                """{"code":200,"unikey":"key"}"""
                            }

                            "client/login" in url -> {
                                if (scans++ == 0) {
                                    """{"code":802}"""
                                } else {
                                    check(signedOut.await(5, TimeUnit.SECONDS))
                                    """{"code":803}"""
                                }
                            }

                            else -> {
                                """{"code":200,"profile":{"userId":123,"nickname":"Fixture"}}"""
                            }
                        }
                    Response(url, result, mapOf("Set-Cookie" to listOf("MUSIC_U=discard")))
                })
            CloudMusic(temporary.newFolder().toPath(), secrets, transport).use { cloud ->
                val scanned = CompletableDeferred<Unit>()
                val login = async { cloud.login({}) { scanned.complete(Unit) } }
                scanned.await()
                cloud.logout()
                signedOut.countDown()
                assertFailsWith<CancellationException> { login.await() }
                assertFalse(secrets.configured())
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
