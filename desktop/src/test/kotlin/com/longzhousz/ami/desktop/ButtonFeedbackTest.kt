package com.longzhousz.ami.desktop

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.MaterialTheme
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.unit.Density
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalComposeUiApi::class)
class ButtonFeedbackTest {
    @Test
    fun pressingNearTheOriginalEdgeKeepsTheTargetAndDraggingOutsideCancels() =
        runBlocking(Dispatchers.Main) {
            for (density in listOf(1f, 1.5f)) {
                var clicks = 0
                val scene =
                    ImageComposeScene(620, 142, density = Density(density), coroutineContext = Dispatchers.Main) {
                        MaterialTheme {
                            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                Action("Play the selected album", Icons.Rounded.PlayArrow) { clicks++ }
                            }
                        }
                    }
                try {
                    var time = System.nanoTime()
                    scene.render(time).close()
                    val initial = scene.action()
                    val bounds = initial.boundsInRoot
                    val hit = initial.touchBoundsInRoot

                    suspend fun mouse(
                        type: PointerEventType,
                        point: Offset,
                        down: Boolean,
                    ) {
                        scene.sendPointerEvent(
                            type,
                            point,
                            type = PointerType.Mouse,
                            timeMillis = time / 1_000_000,
                            buttons = PointerButtons(isPrimaryPressed = down),
                            button = if (type == PointerEventType.Move) null else PointerButton.Primary,
                        )
                        repeat(12) {
                            yield()
                            time += 16_666_667L
                            scene.render(time).close()
                            val button = scene.action()
                            assertEquals(initial.id, button.id)
                            assertEquals(bounds, button.boundsInRoot)
                            assertEquals(hit, button.touchBoundsInRoot)
                        }
                    }

                    val edge = Offset(bounds.right - 1.5f * density, bounds.center.y)
                    val nearEdge = edge + Offset(.5f * density, 0f)
                    mouse(PointerEventType.Move, edge, false)
                    mouse(PointerEventType.Press, edge, true)
                    mouse(PointerEventType.Move, nearEdge, true)
                    mouse(PointerEventType.Release, nearEdge, false)
                    assertEquals(1, clicks)
                    val outside = Offset(bounds.right + 36 * density, bounds.center.y)
                    mouse(PointerEventType.Press, bounds.center, true)
                    mouse(PointerEventType.Move, outside, true)
                    mouse(PointerEventType.Release, outside, false)
                    assertEquals(1, clicks)
                } finally {
                    scene.close()
                }
            }
        }

    private fun ImageComposeScene.action(): SemanticsNode {
        fun button(node: SemanticsNode): SemanticsNode? = if (node.config.contains(SemanticsActions.OnClick)) node else node.children.firstNotNullOfOrNull(::button)

        return checkNotNull(button(semanticsOwners.single().rootSemanticsNode))
    }
}
