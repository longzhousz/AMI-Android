package com.longzhousz.ami

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.longzhousz.ami.core.scenes.*
import com.longzhousz.ami.ui.AmiTheme
import com.longzhousz.ami.ui.SceneDraftCard
import com.longzhousz.ami.ui.SceneSpecDialog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class AssistantSceneDraftTest {
    @get:Rule val compose = createComposeRule()

    @Test fun manualConditionsCreateAnEditableCardAndSaveItsActualSequence() {
        val album = SceneSourceRef(SceneSource.LOCAL, SceneSourceKind.ALBUM, "concert", "夏日音乐会")
        val tracks = (1..3).map { SceneTrack(SceneTrackRef(SceneSource.LOCAL, "id-$it"), "终曲", "合成乐团", "现场版 $it", it * 60_000L) }
        var saved = emptyList<SavedScene>()
        val storage =
            object : ScenePersistence {
                override suspend fun load() = saved

                override suspend fun save(scenes: List<SavedScene>) {
                    saved = scenes
                }
            }
        val music =
            object : SceneGateway {
                override suspend fun sources(source: SceneSource) = listOf(album)

                override suspend fun tracks(source: SceneSourceRef) = tracks

                override suspend fun isAvailable(source: SceneSourceRef) = true

                override suspend fun play(
                    tracks: List<SceneTrackRef>,
                    guard: () -> Boolean,
                ) = guard()
            }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        val controller = SceneController(scope, storage, music)
        try {
            compose.setContent {
                var creating by remember { mutableStateOf(true) }
                AmiTheme("light") {
                    Column(Modifier.verticalScroll(rememberScrollState())) { SceneDraftCard(controller) }
                    if (creating) SceneSpecDialog(controller, null) { creating = false }
                }
            }
            compose.onNodeWithTag("scene-name").performTextReplacement("返程")
            compose.onNodeWithTag("scene-spec-fields").performScrollToNode(hasText("固定曲序"))
            compose.onNodeWithText("固定曲序").performClick()
            compose.onNodeWithTag("scene-spec-fields").performScrollToNode(hasText("夏日音乐会"))
            compose.onNodeWithText("夏日音乐会").performClick()
            compose.onNodeWithText("生成曲序").performClick()
            compose.waitUntil(5_000) { controller.state.value.draft != null }
            val before = checkNotNull(controller.state.value.draft)
            compose.onNodeWithText("返程").assertIsDisplayed()
            compose.onNodeWithContentDescription("调整第 1 首 终曲").performScrollTo().performClick()
            compose.onNodeWithText("下移").performClick()
            compose.waitUntil(5_000) {
                controller.state.value.draft
                    ?.let { it.revision != before.revision } == true
            }
            val ordered = checkNotNull(controller.state.value.draft)
            assertEquals(before.tracks.first(), ordered.tracks[1])
            compose.onNodeWithText("保存到首页").performScrollTo().performClick()
            compose.waitUntil(5_000) {
                controller.state.value.saved
                    .isNotEmpty()
            }
            assertEquals(SceneMode.FIXED, saved.single().spec.mode)
            assertEquals(ordered.tracks, saved.single().tracks)
        } finally {
            scope.cancel()
        }
    }
}
