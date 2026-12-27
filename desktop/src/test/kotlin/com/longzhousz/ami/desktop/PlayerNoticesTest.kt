package com.longzhousz.ami.desktop

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.semantics.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import kotlin.test.*

@OptIn(ExperimentalComposeUiApi::class)
class PlayerNoticesTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test
    fun longNoticeEntersAboveStopAndBothActionsRemainIndependent() =
        runBlocking(Dispatchers.Main) {
            val item = Notice("Some files could not be read.\nCheck the music directory.\nThe scan is still running.")
            var message by mutableStateOf<Notice?>(null)
            var stops = 0
            var dismissed: Notice? = null
            val scene =
                ImageComposeScene(360, 240, coroutineContext = Dispatchers.Main) {
                    MaterialTheme {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
                            PlayerNotices(message, 42, { stops++ }, { dismissed = it })
                        }
                    }
                }
            try {
                var time = System.nanoTime()

                suspend fun frame() {
                    yield()
                    time += 16_666_667L
                    scene.render(time).close()
                }

                frame()
                val stop = desktopText("scan.stop")
                val origin = assertNotNull(scene.action(stop)).boundsInRoot
                message = item
                // A slide from below can cover Stop even when the final positions are correct.
                repeat(24) {
                    frame()
                    val button = assertNotNull(scene.action(stop)).boundsInRoot
                    assertEquals(origin.top, button.top)
                    scene.action(item.text)?.let { notice ->
                        assertTrue(notice.boundsInRoot.bottom <= button.top, "Notice overlaps Stop at frame $it")
                    }
                }
                val bubble = assertNotNull(scene.action(item.text)).boundsInRoot
                scene.click(origin.center)
                frame()
                assertEquals(1, stops)
                assertNull(dismissed)
                scene.click(bubble.center)
                frame()
                assertSame(item, dismissed)
                assertEquals(1, stops)
            } finally {
                scene.close()
            }
        }

    @Test
    fun staleDismissCannotClearARepeatedMessage() =
        runBlocking(Dispatchers.Main) {
            val model = DesktopModel(temporary.newFolder())
            try {
                model.notice = "Updated"
                val old = assertNotNull(model.currentNotice)
                model.notice = old.text
                val latest = assertNotNull(model.currentNotice)
                assertNotSame(old, latest)
                model.dismissNotice(old)
                assertSame(latest, model.currentNotice)
                model.dismissNotice(latest)
                assertNull(model.notice)
            } finally {
                model.shutdown()
            }
        }

    private fun ImageComposeScene.action(text: String): SemanticsNode? {
        fun find(node: SemanticsNode): SemanticsNode? {
            val config = node.config
            if (config.contains(SemanticsActions.OnClick) && config.getOrNull(SemanticsProperties.Text)?.any { it.text == text } == true) return node
            return node.children.firstNotNullOfOrNull(::find)
        }

        return find(semanticsOwners.single().rootSemanticsNode)
    }

    private fun ImageComposeScene.click(point: Offset) {
        for (pressed in listOf(true, false)) {
            sendPointerEvent(
                if (pressed) PointerEventType.Press else PointerEventType.Release,
                point,
                type = PointerType.Mouse,
                button = PointerButton.Primary,
                buttons = PointerButtons(isPrimaryPressed = pressed),
            )
        }
    }
}
