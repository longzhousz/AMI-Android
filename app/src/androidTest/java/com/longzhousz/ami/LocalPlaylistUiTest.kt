package com.longzhousz.ami

import android.net.Uri
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.longzhousz.ami.core.ErrorCode
import com.longzhousz.ami.core.Song
import com.longzhousz.ami.core.digest
import com.longzhousz.ami.core.harness.PlaylistChange
import com.longzhousz.ami.data.AppDiagnostics
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class LocalPlaylistUiTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Test fun offlinePlaylistPanelCreatesAndPlaysTheChosenVersionInNativeQueue() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val app = instrumentation.targetContext.applicationContext as AmiApplication
        val audio = File.createTempFile("qa-local-list", ".wav", app.cacheDir)
        val fixture = Uri.parse("content://com.longzhousz.ami.test.fixtures/document/album.wav")
        app.contentResolver.openInputStream(fixture)!!.use { input -> audio.outputStream().use { input.copyTo(it) } }
        val title = "离线歌单夹具"
        val album = "歌单播放测试"
        val songs =
            listOf("原录音版", "实况演出版").map {
                Song(digest(audio.name + it), Uri.fromFile(audio).toString(), folder = "qa", title = title, artist = it, album = album, duration = 6000)
            }
        val playlistName = "验收歌单 ${audio.nameWithoutExtension.takeLast(6)}"
        lateinit var model: AmiViewModel
        compose.activityRule.scenario.onActivity { model = ViewModelProvider(it)[AmiViewModel::class.java] }
        val repo = model.repository
        try {
            songs.forEach(repo.db::upsert)
            repo.load()
            repo.reload()
            compose.waitUntil(10_000) {
                model.player.state.value.connected && compose.onAllNodesWithText("歌单").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText("歌单").performClick()
            // An existing synthetic selection may be active if another dedicated test ran first.
            val browse = compose.onAllNodesWithText("所有歌单").fetchSemanticsNodes()
            if (browse.isNotEmpty()) compose.onNodeWithText("所有歌单").performClick()
            waitText("新建歌单")
            compose.onNodeWithText("新建歌单").performClick()
            compose.onNodeWithText("歌单名称").performTextInput(playlistName)
            compose.onNodeWithText("保存").performClick()
            waitText(playlistName)
            songs.forEach { song ->
                compose.onNodeWithText("添加歌曲").performClick()
                val version = "${song.artist} · ${song.album}"
                // Search so the test remains deterministic with other synthetic library contents.
                compose.onNodeWithText("搜索本地歌曲").performTextInput(title)
                waitText(version)
                compose.onNodeWithText(version).performClick()
                waitText(playlistName)
            }
            compose.onNodeWithText("实况演出版 · $album").assertIsDisplayed().performClick()
            try {
                compose.waitUntil(15_000) {
                    model.player.state.value
                        .let { it.id == songs.last().id && it.advancing }
                }
            } catch (failure: ComposeTimeoutException) {
                val state = model.player.state.value
                val codes =
                    AppDiagnostics.errors
                        .snapshot()
                        .filter { it.code == ErrorCode.PLAYER_COMMAND }
                        .map { it.type }
                val check =
                    "selectedVersion=${state.id == songs.last().id}, queued=${state.queue.size}, playRequested=${state.playing}, " +
                        "buffering=${state.buffering}, playerError=${state.error != null}, commandFailures=$codes"
                throw AssertionError(check, failure)
            }
            assertEquals(songs.map { it.id }, model.player.state.value.queue)
        } finally {
            compose.runOnIdle {
                model.player.pause()
                model.player.clear()
            }
            runBlocking {
                val store = repo.localPlaylists
                store
                    .load()
                    .playlists
                    .firstOrNull { it.name == playlistName }
                    ?.let { store.edit(PlaylistChange.Delete(it.id)) }
            }
            songs.forEach { repo.db.remove(it.id) }
            repo.reload()
            audio.delete()
        }
    }

    private fun waitText(text: String) {
        compose.waitUntil(10_000) { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
    }
}
