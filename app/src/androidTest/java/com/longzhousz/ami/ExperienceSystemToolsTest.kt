package com.longzhousz.ami

import android.content.Context
import android.content.ContextWrapper
import android.net.Uri
import androidx.lifecycle.ViewModelStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.longzhousz.ami.core.ListeningSlice
import com.longzhousz.ami.core.Song
import com.longzhousz.ami.core.listeningTrack
import com.longzhousz.ami.data.ExperienceChatClient
import com.longzhousz.ami.data.LibraryRepository
import com.longzhousz.ami.data.TranslationClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.time.LocalDate

@RunWith(AndroidJUnit4::class)
class ExperienceSystemToolsTest {
    @Test fun cacheConfirmationDeletesOnlyTheExactEstimatedFiles() =
        fixture { model, folder ->
            val orphan = File(model.repository.coverDir, "unreferenced.png").apply { writeBytes(ByteArray(900)) }
            val used = File(model.repository.audioDir, "referenced.wav").apply { writeBytes(ByteArray(1800)) }
            val source = File(folder, "source.wav").apply { writeBytes(ByteArray(1200)) }
            model.repository.db.upsert(song(used))
            val tools = ExperienceSystemTools(model)
            val origin = model.experienceRuntime.context()

            suspend fun preview() = tools.execute(arguments("cache_preview"), origin) { true }

            suspend fun approve(receipt: ExperienceChatReceipt) = tools.execute(arguments("cache_apply").put("preview", receipt.body.getString("preview")), origin) { true }

            val first = preview()
            assertEquals("system_cache_preview", first.code)
            assertEquals(900L, first.body.getLong("reclaimableBytes"))
            assertEquals(1, first.body.getInt("reclaimableFiles"))
            val declined = checkNotNull(approve(first).confirmation)
            assertTrue(orphan.exists())
            declined.finish(false)
            assertTrue(orphan.exists())
            assertEquals("system_cache_stale", approve(first).code)

            val confirmedPreview = preview()
            val unchanged = checkNotNull(approve(confirmedPreview).confirmation)
            val later = File(model.repository.coverDir, "added-after-preview.png").apply { writeBytes(ByteArray(100)) }
            assertEquals("system_cache_stale", unchanged.finish(true).code)
            assertTrue(orphan.exists())
            assertTrue(later.exists())

            val exact = checkNotNull(approve(preview()).confirmation).finish(true)
            assertEquals("system_cache_complete", exact.code)
            assertEquals(1000L, exact.body.getLong("freedBytes"))
            assertFalse(orphan.exists())
            assertFalse(later.exists())
            assertTrue(used.exists())
            assertTrue(source.exists())
        }

    @Test fun readsNativeWeeklyStatsAndQueuesOnlyRecognizedUserInteractions() =
        fixture { model, folder ->
            val track = song(File(folder, "fixture.wav")).listeningTrack()
            model.repository.listeningStats.write(listOf(ListeningSlice(track, LocalDate.now(), 5, 1234L)))
            val tools = ExperienceSystemTools(model)
            val origin = model.experienceRuntime.context()
            val question = ListeningQuestion(ListeningSpan.WEEK, ListeningTopic.SONGS)
            val direct = tools.listeningBrief(question) { true }
            assertEquals("system_stats_ready", direct.code)
            assertEquals(1234L, direct.listening?.figures?.totalMillis)
            assertEquals(
                "System fixture",
                direct.listening
                    ?.ranking
                    ?.single()
                    ?.title,
            )
            assertEquals(0, direct.body.length())
            assertEquals("stale_page", tools.listeningBrief(question) { false }.code)
            var active = true
            assertNull(tools.listeningBrief(question) { active.also { active = false } }.listening)
            val stats = tools.execute(arguments("stats_week"), origin) { true }
            assertEquals("system_stats_ready", stats.code)
            assertEquals(1234L, stats.body.getLong("totalMillis"))
            assertEquals(
                "System fixture",
                stats.body
                    .getJSONArray("topSongs")
                    .getJSONObject(0)
                    .getString("title"),
            )
            assertEquals("system_no_authorized_folders", tools.execute(arguments("scan_library"), origin) { true }.code)
            for (destination in ExperienceSystemDestination.entries) {
                val receipt = tools.execute(arguments("open_native").put("destination", destination.id), origin) { true }
                assertEquals("system_navigation_requested", receipt.code)
                val requested = checkNotNull(tools.navigation.value)
                assertEquals(destination, requested.destination)
                assertTrue(tools.consumeNavigation(requested))
                assertFalse(tools.consumeNavigation(requested))
            }
            assertEquals("invalid_arguments", tools.execute(arguments("open_native").put("destination", "file:///private"), origin) { true }.code)
            assertNull(tools.navigation.value)
        }

    private fun arguments(operation: String) = JSONObject().put("operation", operation)

    private fun song(file: File) = Song("qa-system-track", Uri.fromFile(file).toString(), folder = "fixture", title = "System fixture", duration = 60_000)

    private fun fixture(test: suspend (AmiViewModel, File) -> Unit) =
        runBlocking {
            val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as AmiApplication
            val tag = "qa-system-${System.nanoTime()}"
            val isolatedFiles = File(app.cacheDir, tag).apply { mkdirs() }
            val context =
                object : ContextWrapper(app) {
                    override fun getFilesDir(): File = isolatedFiles

                    override fun getDatabasePath(name: String): File = app.getDatabasePath("$tag-$name")

                    override fun getSharedPreferences(
                        name: String,
                        mode: Int,
                    ) = app.getSharedPreferences("$tag-$name", Context.MODE_PRIVATE)
                }
            val repository = LibraryRepository(context)
            val owner = ViewModelStore()
            try {
                withContext(Dispatchers.Main) {
                    val model =
                        AmiViewModel(
                            app,
                            { repo, catalog -> TranslationClient(repo, catalog) },
                            experienceChatClient = ExperienceChatClient { _, _, _ -> error("Unexpected model request") },
                            repository = repository,
                        )
                    owner.put(tag, model)
                    test(model, isolatedFiles)
                }
            } finally {
                withContext(Dispatchers.Main) { owner.clear() }
                repository.scope.cancel()
                repository.db.close()
                app.deleteDatabase("$tag-ami.sqlite3")
                app.deleteSharedPreferences("$tag-ami")
                isolatedFiles.deleteRecursively()
            }
        }
}
