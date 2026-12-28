@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, androidx.compose.ui.InternalComposeUiApi::class)

package com.longzhousz.ami.desktop

import androidx.compose.material.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.semantics.*
import com.longzhousz.ami.playback.PlaybackState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import kotlin.test.*

class ScrubberTest {
    @Test
    fun longTrackDoesNotMoveTheRailUnderAStationaryPointer() =
        runBlocking(Dispatchers.Main) {
            val duration = 6_210_000L
            var state by mutableStateOf(PlaybackState(id = "long", duration = duration, position = 599_000))
            val commits = mutableListOf<Long>()
            val scene =
                ImageComposeScene(290, 40, coroutineContext = Dispatchers.Main) {
                    MaterialTheme { PlaybackProgress(state) { commits.add(it) } }
                }
            try {
                var time = System.nanoTime()

                suspend fun frame() {
                    yield()
                    time += 16_666_667L
                    scene.render(time).close()
                }

                fun range(node: SemanticsNode): SemanticsNode? = if (node.config.contains(SemanticsProperties.ProgressBarRangeInfo)) node else node.children.firstNotNullOfOrNull(::range)

                fun slider() = scene.semanticsOwners.firstNotNullOf { range(it.rootSemanticsNode) }

                fun pointer(
                    type: PointerEventType,
                    point: Offset,
                ) {
                    scene.sendPointerEvent(
                        type,
                        point,
                        type = PointerType.Mouse,
                        timeMillis = time / 1_000_000L,
                        buttons = PointerButtons(isPrimaryPressed = type != PointerEventType.Release),
                        button = if (type == PointerEventType.Move) null else PointerButton.Primary,
                    )
                }

                frame()
                val rail = slider().boundsInRoot
                for (position in listOf(600_000L, 5_999_000L, 6_000_000L, 599_000L)) {
                    state = state.copy(position = position)
                    repeat(2) { frame() }
                    assertEquals(rail, slider().boundsInRoot)
                }

                fun at(fraction: Float) = Offset(rail.left + 10f + (rail.width - 20f) * fraction, rail.center.y)
                pointer(PointerEventType.Press, at(state.position.toFloat() / duration))
                frame()
                for (fraction in listOf(.975f, .064f, .37f)) {
                    pointer(PointerEventType.Move, at(fraction))
                    repeat(4) { frame() }
                    assertEquals(rail, slider().boundsInRoot)
                    assertEquals(fraction, slider().config[SemanticsProperties.ProgressBarRangeInfo].current, .0001f)
                    assertTrue(commits.isEmpty())
                }
                pointer(PointerEventType.Release, at(.37f))
                frame()
                assertEquals(2_297_700.0, commits.single().toDouble(), 2.0)
            } finally {
                scene.close()
            }
        }
}
