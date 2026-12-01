package com.longzhousz.ami

import com.longzhousz.ami.core.harness.HarnessEffect
import com.longzhousz.ami.core.harness.HarnessKernel
import com.longzhousz.ami.core.harness.HarnessKey
import com.longzhousz.ami.core.harness.HarnessModelBinding
import com.longzhousz.ami.core.harness.HarnessModelTool
import com.longzhousz.ami.core.harness.HarnessObject
import com.longzhousz.ami.core.harness.HarnessOperation
import com.longzhousz.ami.core.harness.HarnessProvider
import com.longzhousz.ami.core.harness.HarnessResult
import com.longzhousz.ami.core.harness.MusicCandidate
import com.longzhousz.ami.core.harness.MusicOperations
import com.longzhousz.ami.core.harness.MusicSearchPage
import com.longzhousz.ami.data.QQ_MUSIC_SKILLS_SOURCE
import com.longzhousz.ami.data.QqMusicSongPage
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExperienceMusicHarnessTest {
    @Test
    fun nativeNamesAreLimitedToTheCapturedTurnAndAccessIsCheckedAgain() =
        runBlocking {
            var showNewProvider = false
            var granted = true
            var executions = 0
            var fullCatalogs = 0
            val operation =
                HarnessOperation(nativeKey(), available = { granted }) { _, _ ->
                    executions++
                    HarnessResult.Submitted(Unit)
                }
            val late =
                HarnessOperation(nativeKey(), available = { showNewProvider }) { _, _ ->
                    executions++
                    HarnessResult.Submitted(Unit)
                }
            val sentinel =
                HarnessOperation(HarnessKey<Unit, Unit>("count", HarnessEffect.Read), available = {
                    fullCatalogs++
                    true
                }) { _, _ ->
                    error("Sentinel must remain internal")
                }
            val harness =
                ExperienceMusicHarness(
                    HarnessKernel(
                        listOf(
                            HarnessProvider("first", "First", listOf(operation, sentinel)),
                            HarnessProvider("late", "Late", listOf(late)),
                            HarnessProvider("a".repeat(64), "Hidden long name", listOf(operation)),
                            HarnessProvider("bad.source", "Hidden invalid name", listOf(operation)),
                        ),
                    ),
                ) { it == 21L }
            val firstTurn = capture(harness)
            assertEquals(listOf("native_5_first_fixture"), firstTurn.tools.keys.toList())
            showNewProvider = true
            assertEquals("unknown_tool", harness.executeNative("native_4_late_fixture", JSONObject(), firstTurn) { true }.code)
            assertEquals("native_submitted", harness.executeNative("native_5_first_fixture", JSONObject(), firstTurn) { true }.code)
            granted = false
            assertEquals("unknown_tool", harness.executeNative("native_5_first_fixture", JSONObject(), firstTurn) { true }.code)
            assertEquals(1, executions)
            assertEquals(1, fullCatalogs)

            val nextTurn = capture(harness)
            assertEquals(listOf("native_4_late_fixture"), nextTurn.tools.keys.toList())
            assertEquals("unknown_tool", harness.executeNative("native_4_late_fixture", JSONObject(), nextTurn) { false }.code)
            assertEquals("native_submitted", harness.executeNative("native_4_late_fixture", JSONObject(), nextTurn) { true }.code)
            assertEquals(2, executions)
            assertEquals(2, fullCatalogs)
        }

    @Test
    fun groupedSearchRequiresTheSourceToBeShownAndStillAvailable() =
        runBlocking {
            var available = false
            var searches = 0
            val operation =
                HarnessOperation(MusicOperations.Search, available = { available }) { _, _ ->
                    searches++
                    HarnessResult.Complete(MusicSearchPage(emptyList()))
                }
            val harness = ExperienceMusicHarness(HarnessKernel(listOf(HarnessProvider("late", "Late", listOf(operation))))) { it == 21L }
            val first = harness.catalog(21L)
            val args = JSONObject().put("query", "song").put("source", "late")
            available = true
            assertEquals("music_source_unavailable", harness.search(args, 21L, first).code)
            val second = harness.catalog(21L)
            assertEquals("online_search_empty", harness.search(args, 21L, second).code)
            available = false
            assertEquals("music_source_unavailable", harness.search(args, 21L, second).code)
            assertEquals(1, searches)
        }

    @Test
    fun cancelledNativeReadCannotPublishALateBatch() =
        runBlocking {
            val entered = CompletableDeferred<Unit>()
            val released = CompletableDeferred<Unit>()
            val published = CompletableDeferred<JSONObject?>()
            val native =
                HarnessOperation(nativeKey()) { context, _ ->
                    withContext(NonCancellable) {
                        entered.complete(Unit)
                        released.await()
                        val target = HarnessObject("source", MusicOperations.TRACK_TYPE, "fixture", context.account)
                        published.complete(context.publishMusic(listOf(MusicCandidate(target, "Song", "Artist", "Album", true))))
                    }
                    HarnessResult.Complete(Unit)
                }
            val search = HarnessOperation(MusicOperations.Search) { _, _ -> HarnessResult.Complete(MusicSearchPage(emptyList())) }
            val provider = HarnessProvider("source", "Source", listOf(search, native))
            val harness = ExperienceMusicHarness(HarnessKernel(listOf(provider))) { it == 21L }
            val origin = capture(harness)
            val request = launch { harness.executeNative("native_6_source_fixture", JSONObject(), origin) { true } }
            entered.await()
            request.cancel()
            released.complete(Unit)
            request.cancelAndJoin()
            assertNull(published.await())
            assertNull(harness.currentBatch(21L, origin.capabilities))
        }

    @Test
    fun officialPageOpensOnlyForTheCurrentSelectionAndStaysOutOfModelData() =
        runBlocking {
            val trackVersions = listOf("1234a", "1234b")
            var authorized = true
            val search =
                HarnessOperation(MusicOperations.Search) { context, _ ->
                    val tracks =
                        trackVersions.map { id ->
                            MusicCandidate(
                                HarnessObject(QQ_MUSIC_SKILLS_SOURCE, MusicOperations.TRACK_TYPE, id, context.account),
                                "同名歌曲",
                                "合成歌手",
                                "",
                                available = true,
                                native = QqMusicSongPage("https://i2.y.qq.com/a/song/$id"),
                            )
                        }
                    HarnessResult.Complete(MusicSearchPage(tracks))
                }
            val provider = HarnessProvider(QQ_MUSIC_SKILLS_SOURCE, "QQ 音乐", listOf(search), canReference = { _, _ -> authorized })
            val harness = ExperienceMusicHarness(HarnessKernel(listOf(provider)), accountCurrent = { it == 21L })
            val receipt = harness.search(JSONObject().put("query", "同名歌曲").put("source", QQ_MUSIC_SKILLS_SOURCE), 21L)
            val results = requireNotNull(receipt.searchResults)
            val row = receipt.body.getJSONArray("tracks").getJSONObject(1)

            assertFalse(row.getBoolean("available"))
            assertTrue(row.getBoolean("canOpenInProvider"))
            assertFalse(receipt.body.toString().contains("https://"))
            assertFalse(receipt.body.toString().contains(trackVersions[1]))
            assertEquals("https://i2.y.qq.com/a/song/1234b", harness.resultPage(21L, results.id, 2)?.url)
            assertNull(harness.resultPage(21L, results.id, 0))
            assertNull(harness.resultPage(22L, results.id, 2))

            authorized = false
            assertNull(harness.currentBatch(21L))
            assertNull(harness.resultPage(21L, results.id, 2))
        }

    private fun nativeKey() = HarnessKey("fixture", HarnessEffect.Playback, HarnessModelTool("fixture", "Fixture", JSONObject()), HarnessModelBinding({ Unit }, { _: Unit -> JSONObject() }))

    private fun capture(harness: ExperienceMusicHarness): ExperienceChatContext {
        val capabilities = harness.catalog(21L)
        val tools = capabilities.mapNotNull { it.nativeTool() }.associateBy { it.name }
        return ExperienceChatContext(1L, 21L, JSONObject(), capabilities = capabilities, tools = tools)
    }
}
