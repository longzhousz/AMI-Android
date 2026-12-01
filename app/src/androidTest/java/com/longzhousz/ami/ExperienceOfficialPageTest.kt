package com.longzhousz.ami

import android.app.Application
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import androidx.lifecycle.ViewModelStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.longzhousz.ami.core.harness.HarnessObject
import com.longzhousz.ami.core.harness.HarnessOperation
import com.longzhousz.ami.core.harness.HarnessProvider
import com.longzhousz.ami.core.harness.HarnessResult
import com.longzhousz.ami.core.harness.MusicCandidate
import com.longzhousz.ami.core.harness.MusicOperations
import com.longzhousz.ami.core.harness.MusicSearchPage
import com.longzhousz.ami.data.ExperienceChatCall
import com.longzhousz.ami.data.ExperienceChatClient
import com.longzhousz.ami.data.ExperienceChatReply
import com.longzhousz.ami.data.ExperienceStore
import com.longzhousz.ami.data.QqMusicSongPage
import com.longzhousz.ami.data.TranslationClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ExperienceOfficialPageTest {
    @Test fun opensTheSelectedOfficialPageAndReportsWhenNoAppCanHandleIt() =
        runBlocking {
            val target = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as AmiApplication
            withContext(Dispatchers.Main) {
                val app = PageLauncher(target)
                val owner = ViewModelStore()
                val query = JSONObject().put("query", "Same").put("source", SOURCE).toString()
                val client =
                    ExperienceChatClient { _, messages, _ ->
                        if (messages.last().optString("role") == "tool") {
                            ExperienceChatReply("找到了两个版本。")
                        } else {
                            ExperienceChatReply(toolCalls = listOf(ExperienceChatCall("search", ONLINE_SEARCH, query)))
                        }
                    }
                val model =
                    AmiViewModel(
                        app,
                        { repository, catalog -> TranslationClient(repository, catalog) },
                        experienceChatClient = client,
                        readExperienceKey = { "official-page-fixture" },
                        experienceStore = ExperienceStore({ null }, { error("No experience write expected") }),
                        harnessProviders = listOf(officialPages()),
                        repository = target.repository,
                    ).also { owner.put("official-page-fixture", it) }
                try {
                    val runtime = model.experienceRuntime
                    val origin = runtime.context()
                    val sources = origin.info.getJSONArray("musicSources")
                    val source = (0 until sources.length()).map(sources::getJSONObject).single { it.getString("id") == SOURCE }
                    assertFalse(source.getBoolean("canPlay"))
                    assertTrue(SOURCE in origin.tools.getValue(ONLINE_SEARCH).sourceChoices())
                    assertFalse(SOURCE in origin.tools.getValue(PLAYLIST_TOOL).sourceChoices())
                    assertFalse(SOURCE in origin.tools[WEEKLY_PLAYLIST_TOOL]?.sourceChoices().orEmpty())

                    model.experienceChat.send("查找 Same")
                    val message =
                        withTimeout(10_000) {
                            model.experienceChat.state
                                .first { !it.running && it.messages.any { row -> row.searchResults != null } }
                                .messages
                                .single { it.searchResults != null }
                        }
                    val batch = checkNotNull(message.searchResults)
                    assertEquals("online_search_results", message.code)
                    assertTrue(message.id > 0)
                    assertEquals(listOf("Studio", "Live"), batch.tracks.map(ExperienceTrackRow::album))
                    assertTrue(batch.tracks.all { it.canOpenInProvider && !it.available })
                    val originalQueue = model.player.state.value.queue

                    model.showMessage(null)
                    model.openResultPage(message.id + 1, batch.id, 2)
                    assertTrue(app.attempts.isEmpty())
                    assertEquals(target.getString(R.string.experience_search_stale), model.message.value)
                    model.showMessage(null)
                    model.openResultPage(message.id, batch.id, 2)
                    val intent = app.attempts.single()
                    assertEquals(Intent.ACTION_VIEW, intent.action)
                    assertEquals("https://i2.y.qq.com/a/song/Live", intent.dataString)
                    assertTrue(intent.flags and Intent.FLAG_ACTIVITY_NEW_TASK != 0)
                    assertNull(model.message.value)

                    app.canOpen = false
                    model.openResultPage(message.id, batch.id, 1)
                    assertEquals(listOf("https://i2.y.qq.com/a/song/Live", "https://i2.y.qq.com/a/song/Studio"), app.attempts.map { it.dataString })
                    assertEquals(target.getString(R.string.experience_qq_music_open_failed), model.message.value)

                    model.openResultPage(message.id, batch.id, 3)
                    assertEquals(2, app.attempts.size)
                    assertEquals(target.getString(R.string.experience_search_stale), model.message.value)
                    assertEquals(originalQueue, model.player.state.value.queue)
                } finally {
                    owner.clear()
                }
            }
        }

    private fun ExperienceChatTool.sourceChoices(): List<String> {
        val choices = parameters.getJSONObject("properties").getJSONObject("source").getJSONArray("enum")
        return (0 until choices.length()).map(choices::getString)
    }

    private class PageLauncher(
        base: Context,
    ) : Application() {
        val attempts = mutableListOf<Intent>()
        var canOpen = true

        init {
            attachBaseContext(base)
        }

        override fun startActivity(intent: Intent) {
            attempts += intent
            if (!canOpen) throw ActivityNotFoundException()
        }
    }

    private companion object {
        const val SOURCE = "official-page-fixture"

        fun officialPages() =
            HarnessProvider(
                SOURCE,
                "Official pages",
                listOf(
                    HarnessOperation(MusicOperations.Search) { context, _ ->
                        val tracks =
                            listOf("Studio", "Live").map { version ->
                                MusicCandidate(
                                    HarnessObject(SOURCE, MusicOperations.TRACK_TYPE, version, context.account),
                                    "Same",
                                    "Artist",
                                    version,
                                    available = true,
                                    native = QqMusicSongPage("https://i2.y.qq.com/a/song/$version"),
                                )
                            }
                        HarnessResult.Complete(MusicSearchPage(tracks))
                    },
                ),
            )
    }
}
