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
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class AssistantSceneDraftTest {
    @get:Rule val compose = createComposeRule()

    private var saved = emptyList<SavedScene>()
    private var plays = 0
    private var reads = 0
    private var firstRead: CompletableDeferred<Unit>? = null

    private fun withEditor(test: (SceneController) -> Unit) {
        val album = SceneSourceRef(SceneSource.LOCAL, SceneSourceKind.ALBUM, "concert", "夏日音乐会")
        val tracks = (1..3).map { SceneTrack(SceneTrackRef(SceneSource.LOCAL, "id-$it"), "终曲", "合成乐团", "现场版 $it", it * 60_000L) }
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

                override suspend fun tracks(source: SceneSourceRef): List<SceneTrack> {
                    if (++reads == 1) firstRead?.await()
                    return tracks
                }

                override suspend fun isAvailable(source: SceneSourceRef) = true

                override suspend fun play(
                    tracks: List<SceneTrackRef>,
                    guard: () -> Boolean,
                ): Boolean {
                    plays++
                    return guard()
                }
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
            test(controller)
        } finally {
            scope.cancel()
        }
    }

    @Test fun resubmittingChangedMinutesIgnoresAnOlderPreviewAndCoalescesRepeatedPresses() =
        withEditor { controller ->
            val release = CompletableDeferred<Unit>()
            firstRead = release
            val fields = compose.onNodeWithTag("scene-spec-fields")
            compose.onNodeWithTag("scene-name").performTextReplacement("练习")
            fields.performScrollToNode(hasText("夏日音乐会"))
            compose.onNodeWithText("夏日音乐会").performClick()
            val generate = compose.onNodeWithText("生成曲序")
            generate.performClick()
            generate.assertIsNotEnabled()
            fields.performScrollToNode(hasTestTag("scene-minutes"))
            compose.onNodeWithTag("scene-minutes").performTextReplacement("1")
            generate.assertIsEnabled().performClick()
            generate.assertIsNotEnabled()
            compose.runOnIdle {
                assertEquals(1, reads)
                release.complete(Unit)
            }
            compose.waitUntil(5_000) { controller.state.value.draft != null }
            val draft = checkNotNull(controller.state.value.draft)
            assertEquals(1, draft.spec.targetMinutes)
            assertEquals(2, reads)
            assertEquals(0, saved.size)
            assertEquals(0, plays)
        }

    @Test fun manualConditionsCreateAnEditableCardAndSaveItsActualSequence() =
        withEditor { controller ->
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
        }

    @Test fun excludeBeforePickingAndManageBothListsWithoutStartingPlayback() =
        withEditor { controller ->
            val fields = compose.onNodeWithTag("scene-spec-fields")
            compose.onNodeWithTag("scene-name").performTextReplacement("练习")
            compose.onNodeWithTag("scene-minutes").performTextReplacement("1")
            fields.performScrollToNode(hasTestTag("scene-source-search"))
            compose.onNodeWithTag("scene-source-search").performScrollTo().performTextReplacement("音乐会")
            fields.performScrollToNode(hasText("夏日音乐会"))
            compose.onNodeWithText("夏日音乐会").performClick()
            compose.onNodeWithText("生成曲序").performClick()
            compose.waitUntil(5_000) { controller.state.value.draft != null }
            val initial = checkNotNull(controller.state.value.draft)
            assertEquals(listOf("现场版 1"), initial.tracks.map { it.album })
            val target = SceneTrackRef(SceneSource.LOCAL, "id-3")

            fun pickThird() {
                val row = hasAnyAncestor(hasTestTag("scene-track-matches")) and hasText("现场版 3", substring = true)
                compose.waitUntil(5_000) { compose.onAllNodes(row).fetchSemanticsNodes().size == 1 }
                compose.onNode(row).performScrollTo().performClick()
            }

            fun open(label: String) = compose.onNodeWithText(label).performScrollTo().performClick()
            open("选择排除曲目")
            val query = compose.onNodeWithTag("scene-track-search")
            query.performTextReplacement("不存在")
            query.performTextReplacement("终曲 乐团 3")
            pickThird()
            compose.waitUntil(5_000) {
                controller.state.value.draft
                    ?.excluded == setOf(target)
            }
            assertEquals(
                initial.tracks,
                controller.state.value.draft
                    ?.tracks,
            )
            open("已排除 (1)")
            pickThird()
            compose.waitUntil(5_000) {
                controller.state.value.draft
                    ?.excluded
                    ?.isEmpty() == true
            }
            open("选择必听曲目")
            query.performTextReplacement("现场版 3")
            pickThird()
            compose.waitUntil(5_000) {
                controller.state.value.draft
                    ?.pinned == setOf(target)
            }
            open("必听曲目 (1)")
            compose.onNodeWithText("必听 (1)").performClick()
            pickThird()
            compose.waitUntil(5_000) {
                controller.state.value.draft
                    ?.pinned
                    ?.isEmpty() == true
            }
            assertEquals(emptyList<SavedScene>(), saved)
            assertEquals(0, plays)
        }
}
