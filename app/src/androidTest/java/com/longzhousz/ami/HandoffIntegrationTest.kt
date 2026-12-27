package com.longzhousz.ami

import android.net.Uri
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.longzhousz.ami.core.Handoff
import com.longzhousz.ami.core.Song
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class HandoffIntegrationTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Test fun localPreviewWaitsForConsentThenAppendsAndSeeksTheReceivingTrack() {
        val model = ViewModelProvider(compose.activity)[AmiViewModel::class.java]
        val player = model.player
        val source = File(compose.activity.cacheDir, "qa-handoff.flac")
        val first = Song("qa-handoff-1", Uri.fromFile(source).toString(), folder = "qa", title = "First", duration = 6_000)
        val next = first.copy(id = "qa-handoff-2", title = "Local handoff", artist = "QA")
        val remote = next.copy(id = "other", title = "LOCAL  HANDOFF", uri = "D:/Music/sample.flac")
        val code = checkNotNull(Handoff.code(remote, 2_000))
        try {
            InstrumentationRegistry.getInstrumentation().context.assets.open("qa-96k-24bit.flac").use { input ->
                source.outputStream().use { input.copyTo(it) }
            }
            model.repository.db.upsert(first)
            model.repository.db.upsert(next)
            model.repository.load()
            model.repository.reload()
            compose.waitUntil(30_000) { player.state.value.connected && !model.repository.loading.value }
            compose.runOnIdle {
                player.play(listOf(first))
                player.pause()
            }
            compose.waitUntil(15_000) { player.state.value.let { it.id == first.id && !it.playing && !it.buffering } }
            compose.onNodeWithContentDescription("设置").performClick()
            compose.onNodeWithText("存储与数据").performScrollTo().performClick()
            compose.onNodeWithText(compose.activity.getString(R.string.handoff_title)).performScrollTo().performClick()
            compose.onNodeWithText(compose.activity.getString(R.string.handoff_receive)).performClick()
            compose.onNodeWithTag("handoff-input").performTextReplacement(code)
            compose.onNodeWithTag("handoff-submit").performClick()
            val confirm = compose.activity.getString(R.string.handoff_play)
            compose.waitUntil(10_000) { compose.onAllNodesWithText(confirm).fetchSemanticsNodes().isNotEmpty() }
            assertEquals(listOf(first.id), player.state.value.queue)
            assertFalse(player.state.value.playing)
            compose.onNodeWithText(confirm).performClick()
            compose.waitUntil(15_000) { player.state.value.let { it.id == next.id && it.advancing } }
            compose.runOnUiThread {
                player.pause()
                assertTrue(player.currentPosition(next.id) >= 1_900)
                assertEquals(listOf(first.id, next.id), player.state.value.queue)
                assertNull(model.handoffDialog.value)
            }
        } finally {
            compose.runOnUiThread {
                model.closeHandoff()
                if (player.state.value.connected &&
                    player.state.value.queue
                        .any { it == first.id || it == next.id }
                ) {
                    player.clear()
                }
            }
            model.repository.db.remove(first.id)
            model.repository.db.remove(next.id)
            model.repository.reload()
            source.delete()
        }
    }
}
