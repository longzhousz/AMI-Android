package com.longzhousz.ami

import android.net.Uri
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.lifecycle.ViewModelStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.longzhousz.ami.core.Song
import com.longzhousz.ami.core.experience.ExperiencePage
import com.longzhousz.ami.data.ExperienceStore
import com.longzhousz.ami.data.TranslationClient
import com.longzhousz.ami.ui.AmiApp
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class ExperienceChromeOrderTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun rearrangedNavigationAndMiniPlayerKeepTheirNativeActions() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val app = instrumentation.targetContext.applicationContext as AmiApplication
        val repo = app.repository
        val owner = ViewModelStore()
        val audio = File.createTempFile("chrome-order-", ".wav", app.cacheDir)
        val songs =
            listOf("First", "Second").mapIndexed { index, title ->
                Song("${audio.nameWithoutExtension}-$index", Uri.fromFile(audio).toString(), folder = "chrome-order", title = title, album = "Chrome order", duration = 6_000)
            }
        var model: AmiViewModel? = null
        try {
            val fixture = Uri.parse("content://com.longzhousz.ami.test.fixtures/document/album.wav")
            app.contentResolver.openInputStream(fixture)!!.use { input -> audio.outputStream().use { input.copyTo(it) } }
            songs.forEach(repo.db::upsert)
            repo.load()
            repo.reload()
            var raw: ByteArray? = null
            instrumentation.runOnMainSync {
                model = AmiViewModel(app, { repository, catalog -> TranslationClient(repository, catalog) }, experienceStore = ExperienceStore({ raw }, { raw = it }))
                owner.put("chrome-order", checkNotNull(model))
            }
            exerciseChrome(checkNotNull(model), songs)
        } finally {
            instrumentation.runOnMainSync {
                model?.player?.let { player ->
                    player.pause()
                    songs.forEach { player.remove(it.id) }
                }
                owner.clear()
            }
            songs.forEach { repo.db.remove(it.id) }
            repo.reload()
            audio.delete()
        }
    }

    private fun exerciseChrome(
        model: AmiViewModel,
        songs: List<Song>,
    ) {
        compose.waitUntil(10_000) { model.experiences.state.value.ready && !model.repository.loading.value }
        compose.setContent { AmiApp(model, {}, {}, {}, {}, {}) }
        compose.waitUntil(10_000) { model.player.state.value.connected && model.experienceRuntime.presentedPage == ExperiencePage.LIBRARY }
        compose.runOnIdle { model.play(songs) }
        compose.waitUntil(10_000) { model.player.state.value.id == songs.first().id && model.player.state.value.playing }
        compose.runOnIdle { model.player.pause() }
        compose.waitUntil(10_000) { !model.player.state.value.playing }
        assertLeftOf(nav("曲库"), nav("设置"))
        assertLeftOf(mini("播放"), mini("下一首"))

        val revision = model.experiences.state.value.revision
        val operations =
            JSONArray(
                """[{"op":"move","id":"navigation_settings","beforeId":"navigation_library"},{"op":"move","id":"mini_next","beforeId":"mini_play"}]""",
            )
        compose.runOnIdle { model.experienceRuntime.editShellInUi(operations, revision) }
        compose.waitUntil(10_000) { model.experiences.state.value.revision > revision }
        assertLeftOf(nav("设置"), nav("曲库"))
        assertLeftOf(nav("曲库"), nav("我喜欢"))
        assertLeftOf(mini("下一首"), mini("播放"))

        nav("设置").performClick()
        compose.waitUntil(5_000) { model.experienceRuntime.presentedPage == ExperiencePage.SETTINGS }
        nav("设置").assertIsSelected()
        compose.onNodeWithTag("settings-home").assertIsDisplayed()

        mini("播放").performClick()
        compose.waitUntil(5_000) { model.player.state.value.playing && model.player.state.value.id == songs.first().id }
        mini("暂停").performClick()
        compose.waitUntil(5_000) { !model.player.state.value.playing }
        mini("下一首").performClick()
        compose.waitUntil(5_000) { model.player.state.value.id == songs.last().id }
        val playback = model.player.state.value
        assertEquals(songs.map { it.id }, playback.queue)
        assertEquals(1, playback.currentIndex)
    }

    private fun nav(label: String) = compose.onNode(hasContentDescription(label) and SemanticsMatcher.keyIsDefined(SemanticsProperties.Selected))

    private fun mini(label: String) = compose.onNode(hasContentDescription(label) and hasAnyAncestor(hasTestTag("mini-player")))

    private fun assertLeftOf(
        left: SemanticsNodeInteraction,
        right: SemanticsNodeInteraction,
    ) {
        val first = left.assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val second = right.assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        assertTrue("Expected $first to the left of $second", first.right <= second.left)
    }
}
