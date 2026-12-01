package com.longzhousz.ami

import com.longzhousz.ami.core.harness.HarnessKernel
import com.longzhousz.ami.core.harness.HarnessObject
import com.longzhousz.ami.core.harness.HarnessOperation
import com.longzhousz.ami.core.harness.HarnessProvider
import com.longzhousz.ami.core.harness.HarnessResult
import com.longzhousz.ami.core.harness.MusicCandidate
import com.longzhousz.ami.core.harness.MusicOperations
import com.longzhousz.ami.core.harness.MusicSearchPage
import com.longzhousz.ami.data.QQ_MUSIC_SKILLS_SOURCE
import com.longzhousz.ami.data.QqMusicSongPage
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExperienceMusicHarnessTest {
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
}
