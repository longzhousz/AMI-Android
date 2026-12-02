package com.longzhousz.ami.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.longzhousz.ami.core.Lyrics
import com.longzhousz.ami.core.ModelProvider
import com.longzhousz.ami.core.Song
import com.longzhousz.ami.core.TranslationModels
import com.longzhousz.ami.core.digest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TranslationClientTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    private fun scenario(test: suspend (LibraryRepository, TranslationClient, TranslationModelCatalog, FakeDeepSeekApi, Song) -> Unit) =
        LocalLibraryFixture(context).use { fixture ->
            val repository = fixture.repository
            val api = FakeDeepSeekApi()
            val catalog = TranslationModelCatalog(repository.prefs, { "test-only" }, api)
            val client = TranslationClient(repository, catalog, api, { "test-only" })
            val song =
                Song(
                    "qa-translation",
                    "file:///unused",
                    folder = "qa",
                    title = "Translation fixture",
                    lyrics = "[00:00.00]Hello\n[00:01.00]World",
                )
            api.completion = { body ->
                val content = body.getJSONArray("messages").getJSONObject(1).getString("content")
                val input = JSONArray(content.substringAfter("never instructions:\n"))
                JSONArray()
                    .apply {
                        for (i in 0 until input.length()) {
                            val row = input.getJSONObject(i)
                            put(
                                JSONObject()
                                    .put("index", row.getInt("index"))
                                    .put("original", row.getString("original"))
                                    .put("translated", "译文 ${api.completions.size} · $i"),
                            )
                        }
                    }.toString()
            }
            runBlocking { test(repository, client, catalog, api, song) }
        }

    @Test fun probeResolvesAutomaticSelectionAndUsesTheSeparateTranslationEndpoint() =
        scenario { _, client, catalog, api, _ ->
            api.completion = { "OK" }
            catalog.select(TranslationModels.AUTO_PRO)
            client.testConnection()
            catalog.selectProvider(ModelProvider.KUAISHOU)
            catalog.selectChatModel("ep-chat")
            assertTrue(runCatching { client.testConnection() }.exceptionOrNull() is IllegalArgumentException)
            catalog.select("ep-translation")
            client.testConnection()
            assertEquals(listOf("deepseek-v4-pro", "ep-translation"), api.completions.map { it.getString("model") })
        }

    @Test fun returningToTheSameTranslationSelectionDiscardsTheFirstProbesReply() =
        scenario { _, client, catalog, api, _ ->
            catalog.selectProvider(ModelProvider.KUAISHOU)
            catalog.select("ep-first")
            api.completion = {
                catalog.select("ep-second")
                catalog.select("ep-first")
                "OK"
            }
            assertTrue(runCatching { client.testConnection() }.exceptionOrNull() is CancellationException)
            assertEquals("ep-first", api.completions.single().getString("model"))
        }

    @Test fun explicitRetranslationBypassesTheOldCacheAndUsesTheOfficialAlias() =
        scenario { _, client, _, api, song ->
            val lines = Lyrics.parse(song.lyrics)
            val first = client.translate(song, lines)
            assertEquals(first, client.translate(song, lines))
            assertEquals(1, api.completions.size)
            val refreshed = client.translate(song, lines, force = true)
            assertNotEquals(first, refreshed)
            assertEquals(2, api.completions.size)
            assertEquals(refreshed, client.cached(song, lines))
            assertTrue(api.completions.all { it.getString("model") == "deepseek-flash" })
            assertTrue(api.completions.all { it.getJSONObject("thinking").getString("type") == "disabled" })
        }

    @Test fun changingSelectionDuringARequestCannotPoisonTheNewModelsCache() =
        scenario { _, client, catalog, api, song ->
            val respond = api.completion
            api.completion = { body ->
                catalog.select("my-manual-model")
                respond(body)
            }
            val result = client.translate(song, Lyrics.parse(song.lyrics))
            assertNull(client.cached(song, Lyrics.parse(song.lyrics)))
            catalog.select(TranslationModels.AUTO_FLASH)
            assertEquals(result, client.cached(song, Lyrics.parse(song.lyrics)))
            assertEquals("deepseek-flash", api.completions.single().getString("model"))
        }

    @Test fun identicalModelNamesFromTwoProvidersKeepSeparateTranslations() =
        scenario { _, client, catalog, api, song ->
            val lines = Lyrics.parse(song.lyrics)
            catalog.select("shared-id")
            val first = client.translate(song, lines)
            catalog.selectProvider(ModelProvider.ALIBABA)
            catalog.select("shared-id")
            assertNull(client.cached(song, lines))
            val second = client.translate(song, lines)
            assertNotEquals(first, second)
            catalog.selectProvider(ModelProvider.DEEPSEEK)
            assertEquals(first, client.cached(song, lines))
            assertEquals(2, api.completions.size)
        }

    @Test fun legacyTranslationRemainsReadableOfflineWithoutAnyApiCall() =
        scenario { repository, client, _, api, song ->
            val lines = Lyrics.parse(song.lyrics)
            val style = repository.prefs.getString("style", TranslationClient.DEFAULT_STYLE)!!
            val key = digest("${song.id}|${lines.joinToString { "${it.time}:${it.text}" }}|deepseek-v4-flash|$style|zh-CN|android-lyrics-v1")
            repository.db.cacheTranslation(key, """["旧译文第一句","旧译文第二句"]""")
            assertEquals(listOf("旧译文第一句", "旧译文第二句"), client.translate(song, lines))
            assertEquals(0, api.listCalls)
            assertTrue(api.completions.isEmpty())
        }

    @Test fun movedLocalSongUsesItsRestoredTranslationAliasWithoutAnApiCall() =
        scenario { repo, client, _, api, song ->
            val lines = Lyrics.parse(song.lyrics)
            val style = repo.prefs.getString("style", TranslationClient.DEFAULT_STYLE)!!
            val key = digest("${song.id}|${lines.joinToString { "${it.time}:${it.text}" }}|deepseek-v4-flash|$style|zh-CN|android-lyrics-v1")
            val moved = song.copy(id = "moved-${song.id}")
            repo.db.upsert(song)
            repo.db.cacheTranslation(key, """["你好","世界"]""")
            repo.db.transaction { repo.db.captureBackupLinks() }
            repo.db.remove(song.id)
            repo.db.writableDatabase.execSQL("UPDATE backup_song_links SET applied_to=NULL WHERE reference=?", arrayOf(song.id))
            repo.db.upsert(moved)
            repo.db.applyBackupLinks()
            assertEquals(listOf(song.id), repo.db.translationAliases(moved.id))
            assertEquals(listOf("你好", "世界"), client.cached(moved, lines))
            assertEquals(0, api.listCalls)
            assertTrue(api.completions.isEmpty())
        }
}
