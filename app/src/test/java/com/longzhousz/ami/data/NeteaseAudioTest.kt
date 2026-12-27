package com.longzhousz.ami.data

import com.longzhousz.ami.core.AudioQuality
import com.longzhousz.ami.core.Song
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class NeteaseAudioTest {
    @Test fun currentTrackOnlySharesAudioLabelsAndNeverTheLocationOrAnUnrelatedSource() {
        val local = Song("fixture", "file:///private/song.flac", folder = "local", title = "test", format = "CUE · FLAC")
        val online = local.copy(id = "netease:7", uri = "ami-cloud://song/7", format = "网易云 · 在线")
        val measured = AudioQuality(online.id, "lossless", "flac", 986000, cached = true)

        fun info(
            song: Song,
            quality: AudioQuality?,
        ) = JSONObject().apply { putSourceQuality(song, quality) }
        val file = info(local, measured)
        assertEquals(1, file.length())
        assertEquals("CUE · FLAC", file.getString("sourceQuality"))
        assertEquals(0, info(local.copy(format = local.uri), null).length())
        assertEquals(0, info(online, null).length())
        assertEquals(0, info(online, measured.copy(id = "netease:8")).length())
        assertEquals(0, info(online, measured.copy(codec = local.uri)).length())
        val cached = info(online, measured)
        assertEquals(2, cached.length())
        assertEquals("无损 · FLAC · 986 kbps", cached.getString("sourceQuality"))
        assertTrue(cached.getBoolean("cached"))
    }

    private fun response(
        level: String,
        codec: String = "flac",
        trial: Boolean = false,
    ): JSONObject =
        JSONObject()
            .put("code", 200)
            .put(
                "data",
                org.json.JSONArray().put(
                    JSONObject()
                        .put("id", 1234)
                        .put("code", 200)
                        .put("time", 180000)
                        .put("url", "https://m7.music.126.net/audio.$codec")
                        .put("level", level)
                        .put("type", codec)
                        .put("br", 1200000)
                        .apply { if (trial) put("freeTrialInfo", JSONObject().put("end", 30)) },
                ),
            )

    @Test fun highestAuthorizedSourceStopsWithoutRedundantRequests() {
        val requested = mutableListOf<String>()
        val audio =
            bestNeteaseAudio("1234", 180000) {
                requested += it
                response("jyeffect")
            }
        assertEquals(listOf("jyeffect"), requested)
        assertEquals("jyeffect", audio.level)
        assertEquals("flac", audio.codec)
        requested.clear()
        assertEquals(
            "hires",
            bestNeteaseAudio("1234", 180000) {
                requested += it
                response("hires")
            }.level,
        )
        assertEquals(1, requested.size)
    }

    @Test fun lowerResponsesAreMeasuredAndTheBestSourceIsRetained() {
        val requested = mutableListOf<String>()
        val audio =
            bestNeteaseAudio("1234", 180000) {
                requested += it
                response(
                    if (it ==
                        "jyeffect"
                    ) {
                        "exhigh"
                    } else {
                        "lossless"
                    },
                    if (it == "jyeffect") "mp3" else "flac",
                )
            }
        assertEquals(listOf("jyeffect", "hires"), requested)
        assertEquals("lossless", audio.level)
    }

    @Test fun lossyFilesCannotClaimLosslessQualityAndTrialsAreNeverPlayed() {
        val fake = neteaseAudio(response("hires", "aac"), "1234", 180000)
        assertNull(fake.level)
        val requested = mutableListOf<String>()
        val audio =
            bestNeteaseAudio("1234", 180000) { level ->
                requested += level
                response(if (level == "exhigh") "exhigh" else level, if (level == "exhigh") "mp3" else "flac", trial = level != "exhigh")
            }
        assertEquals(neteaseAudioLevels, requested)
        assertEquals("exhigh", audio.level)
        try {
            bestNeteaseAudio("1234", 180000) { response(it, trial = true) }
            fail("Trial accepted")
        } catch (_: IllegalStateException) {
        }
    }

    @Test fun expiredLoginWrongSongAndForeignCdnStopResolution() {
        var count = 0
        try {
            bestNeteaseAudio("1234", 180000) {
                count++
                throw NeteaseLoginExpired()
            }
            fail("Expired login accepted")
        } catch (_: NeteaseLoginExpired) {
        }
        assertEquals(1, count)
        for (wrongSong in listOf(true, false)) {
            count = 0
            try {
                bestNeteaseAudio("1234", 180000) {
                    count++
                    response(it).apply {
                        getJSONArray("data").getJSONObject(0).put(if (wrongSong) "id" else "url", if (wrongSong) "9999" else "https://foreign.test/audio.flac")
                    }
                }
                fail("Invalid source accepted")
            } catch (_: IllegalArgumentException) {
            }
            assertEquals(1, count)
        }
    }

    @Test fun aLaterQualityFailureKeepsTheUsableSourceAlreadyReturned() {
        for (failure in listOf(NeteaseRequestRejected(403), NeteaseRequestRejected(503), java.io.IOException("private CDN URL"))) {
            var calls = 0
            val audio =
                bestNeteaseAudio("1234", 180000) {
                    if (++calls == 1) response("exhigh", "mp3") else throw failure
                }
            assertEquals("exhigh", audio.level)
            assertTrue(calls <= 4)
        }
        val requested = mutableListOf<String>()
        assertEquals(
            "hires",
            bestNeteaseAudio("1234", 180000) {
                requested += it
                if (it == "jyeffect") throw NeteaseRequestRejected(400)
                response("hires")
            }.level,
        )
        assertEquals(listOf("jyeffect", "hires"), requested)
    }

    @Test fun aRejectedOrIncompleteClientRouteUsesTheSameWebSessionBeforeReducingQuality() {
        for (kind in listOf("login", "forbidden", "empty", "trial", "network")) {
            var clientCalls = 0
            val webCalls = mutableListOf<String>()
            val audio =
                authorizedNeteaseAudio("1234", 180000, {
                    clientCalls++
                    when (kind) {
                        "login" -> throw NeteaseLoginExpired()
                        "forbidden" -> throw NeteaseRequestRejected(403)
                        "network" -> throw java.io.IOException("client endpoint down")
                        "trial" -> response("jyeffect", trial = true)
                        else -> response("jyeffect").apply { getJSONArray("data").getJSONObject(0).put("url", JSONObject.NULL) }
                    }
                }, { path, data ->
                    webCalls += path
                    assertEquals("jyeffect", data.getString("level"))
                    response("hires")
                })
            assertEquals(1, clientCalls)
            assertEquals(listOf("song/enhance/player/url/v1"), webCalls)
            assertEquals("hires", audio.level)
        }
    }

    @Test fun realWebLoginExpiryAndInvalidSourcesStopWithoutAnotherRoute() {
        var webCalls = 0
        try {
            authorizedNeteaseAudio("1234", 180000, { throw NeteaseLoginExpired() }, { _, _ ->
                webCalls++
                throw NeteaseLoginExpired()
            })
            fail("Expired session accepted")
        } catch (_: NeteaseLoginExpired) {
        }
        assertEquals(1, webCalls)
        for (field in listOf("id", "url")) {
            webCalls = 0
            try {
                authorizedNeteaseAudio("1234", 180000, {
                    response("jyeffect").apply {
                        getJSONArray("data").getJSONObject(0).put(
                            field,
                            if (field == "id") "9999" else "https://foreign.test/private",
                        )
                    }
                }, { _, _ ->
                    webCalls++
                    response("hires")
                })
                fail("Invalid source hidden by fallback")
            } catch (_: IllegalArgumentException) {
            }
            assertEquals(0, webCalls)
        }
    }

    @Test fun qualityRefusalsReachTheAuthorizedLegacySourceWithinSixRequests() {
        var clientCalls = 0
        val webCalls = mutableListOf<String>()
        val audio =
            authorizedNeteaseAudio("1234", 180000, {
                clientCalls++
                throw NeteaseRequestRejected(403)
            }, { path, data ->
                webCalls += path
                if (path.endsWith("/v1")) throw NeteaseRequestRejected(403)
                assertEquals(320000, data.getInt("br"))
                response("exhigh", "mp3")
            })
        assertEquals("exhigh", audio.level)
        assertEquals(1, clientCalls)
        assertEquals(5, webCalls.size)
        assertEquals("song/enhance/player/url", webCalls.last())
        // A busy/limited endpoint must not be hammered once per quality or by legacy requests.
        webCalls.clear()
        try {
            authorizedNeteaseAudio("1234", 180000, { throw NeteaseRequestRejected(429) }, { path, _ ->
                webCalls += path
                throw NeteaseRequestRejected(429)
            })
            fail("Rate limiting hidden")
        } catch (failure: NeteaseRequestRejected) {
            assertEquals(429, failure.code)
        }
        assertEquals(1, webCalls.size)
    }

    @Test fun fallbackNeverAcceptsATrialAndRememberedLoginFailureStillWinsOverAUsableCandidate() {
        var calls = 0
        try {
            authorizedNeteaseAudio("1234", 180000, { response("jyeffect", trial = true) }, { _, data ->
                calls++
                response(data.optString("level", "exhigh"), trial = true)
            })
            fail("Trial played")
        } catch (failure: NeteaseAudioUnavailable) {
            assertTrue(failure.trial)
        }
        assertEquals(5, calls)
        calls = 0
        try {
            bestNeteaseAudio("1234", 180000) {
                if (++calls == 1) response("exhigh", "mp3") else throw NeteaseLoginExpired()
            }
            fail("Expired login hidden by an earlier source")
        } catch (_: NeteaseLoginExpired) {
        }
        assertEquals(2, calls)
    }

    @Test fun desktopContextRecoversAuthorizedSourcesBeforeUsingWebFallbackAndIsTriedOnlyOnceWhenRefused() {
        var calls = 0
        var desktopCalls = 0
        var webCalls = 0
        val audio =
            authorizedNeteaseAudio(
                "1234",
                180000,
                {
                    calls++
                    throw NeteaseRequestRejected(403)
                },
                { _, _ ->
                    webCalls++
                    throw NeteaseAudioUnavailable()
                },
                desktop = {
                    desktopCalls++
                    response("jyeffect")
                },
            )
        assertEquals("jyeffect", audio.level)
        assertEquals(1, calls)
        assertEquals(1, desktopCalls)
        assertEquals(0, webCalls)
        calls = 0
        desktopCalls = 0
        webCalls = 0
        try {
            authorizedNeteaseAudio(
                "1234",
                180000,
                {
                    calls++
                    throw NeteaseAudioUnavailable()
                },
                { _, _ ->
                    webCalls++
                    response("jyeffect", trial = true)
                },
                desktop = {
                    desktopCalls++
                    throw NeteaseLoginExpired()
                },
            )
            fail("Trial accepted")
        } catch (failure: NeteaseAudioUnavailable) {
            assertTrue(failure.trial)
        }
        assertEquals(1, calls)
        assertEquals(1, desktopCalls)
        assertEquals(5, webCalls)
    }

    @Test fun objectResponsesAndMissingRowCodesAreAcceptedOnlyWithValidatedIdentityUrlAndFullLength() {
        val root = response("jyeffect")
        val row = root.getJSONArray("data").getJSONObject(0)
        row.remove("code")
        root.put("data", row)
        assertEquals("jyeffect", neteaseAudio(root, "1234", 180000).level)
        for (change in listOf("identity", "url", "trial", "code", "duration", "root-code")) {
            val bad = JSONObject(root.toString())
            val data = bad.getJSONObject("data")
            when (change) {
                "identity" -> data.put("id", 9999)
                "url" -> data.put("url", "https://foreign.test/PRIVATE")
                "trial" -> data.put("freeTrialInfo", JSONObject())
                "code" -> data.put("code", 404)
                "root-code" -> bad.put("code", 403)
                else -> data.put("time", 30000)
            }
            assertTrue(change, runCatching { neteaseAudio(bad, "1234", 180000) }.isFailure)
        }
    }

    @Test fun copiedAttemptDetailsContainOnlyAllowlistedStatusFields() {
        val root = response("jyeffect").put("message", "MUSIC_U=PRIVATE; __csrf=PRIVATE")
        root
            .getJSONArray("data")
            .getJSONObject(0)
            .put("url", "https://m7.music.126.net/a?token=PRIVATE")
            .put("uid", "PRIVATE")
        val report = audioAttempt("android", "jyeffect", root)
        assertEquals("android/jyeffect: api=200 source=200 url=present trial=false fee=-1 reason=-1", report)
        assertFalse(report.contains("PRIVATE"))
        assertFalse(report.contains("https://"))
        assertFalse(report.contains("uid"))
    }
}
