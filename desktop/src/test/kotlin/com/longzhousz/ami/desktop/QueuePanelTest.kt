package com.longzhousz.ami.desktop

import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material.Button
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Text
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerButtons
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Density
import com.longzhousz.ami.core.PlaybackSnapshot
import com.longzhousz.ami.core.Song
import com.longzhousz.ami.playback.PlayMode
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import kotlin.test.*

@OptIn(ExperimentalComposeUiApi::class)
class QueuePanelTest {
    @get:Rule val temporary = TemporaryFolder()

    private val river = Song("river", "silent.wav", folder = "", title = "River", duration = 12_000)

    @Test
    @OptIn(InternalComposeUiApi::class)
    fun overlayFocusWrapsBothWaysAndReturnsToTheOriginalControl() =
        runBlocking(Dispatchers.Main) {
            val model = DesktopModel(temporary.newFolder())
            val origin = FocusRequester()
            val overlay = PanelFocus()
            val scene =
                ImageComposeScene(640, 430) {
                    val focus = LocalFocusManager.current
                    val panel = model.panel
                    val background = rememberPanelReturn(model, panel != null)
                    MaterialTheme {
                        Row(Modifier.onPreviewKeyEvent { overlay.tab(it, focus) }) {
                            Box(Modifier.focusRequester(background).focusGroup()) {
                                Button({}, Modifier.focusRequester(origin)) { Text("曲库") }
                            }
                            if (panel != null) PanelBody(model, panel, Modifier, overlay)
                        }
                    }
                }
            try {
                withTimeout(15_000) {
                    while (model.busy) delay(10)
                    model.player.restore(PlaybackSnapshot(listOf(river.id), 0), listOf(river))
                    model.player.state.first { it.queue.size == 1 }
                    scene.frame()
                    assertTrue(origin.requestFocus())
                    val start = scene.focused().id
                    model.show(Panel.Queue)
                    do {
                        delay(8)
                        scene.frame()
                    } while (scene.nodes().none { it.config.getOrNull(SemanticsProperties.Focused) == true && it.config.contains(SemanticsActions.SetText) })
                    val search = scene.focused().id
                    val last = scene.tab(reverse = true)
                    val beforeLast = scene.tab(reverse = true)
                    assertEquals(4, setOf(start, search, last, beforeLast).size)
                    assertEquals(last, scene.tab(reverse = false))
                    assertEquals(search, scene.tab(reverse = false))
                    assertTrue(
                        scene
                            .focused()
                            .config[SemanticsActions.SetText]
                            .action!!
                            .invoke(AnnotatedString("River")),
                    )
                    scene.expectResults(1, 1)
                    scene.sendKeyEvent(KeyEvent(Key.Escape, KeyEventType.KeyDown))
                    scene.sendKeyEvent(KeyEvent(Key.Escape, KeyEventType.KeyUp))
                    scene.frame()
                    assertEquals(Panel.Queue, model.panel)
                    assertEquals("", scene.focused().config[SemanticsProperties.EditableText].text)
                    scene.click(desktopText("nav.close"))
                    scene.frame()
                    assertEquals(start, scene.focused().id)
                }
            } finally {
                scene.close()
                model.shutdown()
            }
        }

    private fun ImageComposeScene.focused() = nodes().single { it.config.getOrNull(SemanticsProperties.Focused) == true }

    @OptIn(InternalComposeUiApi::class)
    private fun ImageComposeScene.tab(reverse: Boolean): Int {
        sendKeyEvent(KeyEvent(Key.Tab, KeyEventType.KeyDown, isShiftPressed = reverse))
        sendKeyEvent(KeyEvent(Key.Tab, KeyEventType.KeyUp, isShiftPressed = reverse))
        frame()
        return focused().id
    }

    @Test
    fun visibleQueueLengthIncludesEachOccurrenceAndAvoidsIncorrectPartialTotals() =
        runBlocking {
            assertEquals("1:00:01", queueLength(listOf(river, river, river.copy(duration = 3_577_000))))
            assertNull(queueLength(listOf(river, river.copy(duration = 0))))
            assertNull(queueLength(listOf(river, river.copy(duration = Long.MAX_VALUE))))
        }

    @Test
    fun offscreenRowsUseTheirOccurrenceIndexAfterScrollingPastTheHandle() {
        val drag = QueueDrag(10, 20f, 64)
        drag.retarget(30, -45, 80)
        assertEquals(31, drag.target)
        assertEquals(-64f, drag.shift(11))
        assertEquals(0f, drag.shift(10))
        assertEquals(0f, drag.shift(32))
        drag.retarget(0, 0, 80)
        assertEquals(0, drag.target)
        assertEquals(64f, drag.shift(0))
        assertEquals(64f, drag.shift(9))
        assertEquals(0f, drag.shift(11))
        drag.retarget(79, -60, 80)
        assertEquals(79, drag.target)
    }

    @Test
    fun filteredRemovalAndUndoKeepTheSearchAndTheActiveOccurrenceInTheRenderedList() =
        runBlocking(Dispatchers.Main) {
            val home = temporary.newFolder()
            val music = temporary.newFolder()
            val recording = music.silence("River")
            music.silence("Side")
            withContext(Dispatchers.IO) { Library(home).use { it.scan(music) } }
            val model = DesktopModel(home)
            try {
                withTimeout(15_000) {
                    while (model.busy) delay(10)
                    val tracks = model.data.songs
                    val sideId = tracks.single { it.title == "Side" }.id
                    val riverId = tracks.single { it.title == "River" }.id
                    val ids = listOf(sideId, riverId, riverId, sideId)
                    model.player.restore(PlaybackSnapshot(ids, 2), tracks)
                    model.player.state.first { it.queue.size == 4 }
                    model.show(Panel.Queue)
                    val scene = ImageComposeScene(300, 430) { MaterialTheme { Column { QueuePanel(model) } } }
                    try {
                        scene.frame()
                        val edit = scene.nodes().firstNotNullOf { it.config.getOrNull(SemanticsActions.SetText)?.action }
                        assertTrue(edit(AnnotatedString("River")))
                        repeat(3) {
                            scene.expectResults(2, 4)
                            scene.removeFromMenu(rightClick = it == 0)
                            scene.expectResults(1, 3)
                            assertEquals(1, model.player.state.value.currentIndex)
                            scene.click(desktopText("queue.undo"))
                            scene.expectResults(2, 4)
                            assertEquals(2, model.player.state.value.currentIndex)
                            assertEquals(ids, model.player.state.value.queue)
                        }
                        scene.removeFromMenu()
                        scene.expectResults(1, 3)
                        assertTrue(withContext(Dispatchers.IO) { recording.delete() })
                        val removed = model.player.state.value
                        assertEquals(desktopText("queue.unavailable"), model.undoQueue(removed.queueRevision))
                        assertEquals(removed.queue, model.player.state.value.queue)
                    } finally {
                        scene.close()
                    }
                }
            } finally {
                model.shutdown()
            }
        }

    @Test
    fun enlargedQueueHeaderAndCurrentTrackStayReachableWhenFiltering() =
        runBlocking(Dispatchers.Main) {
            val model = DesktopModel(temporary.newFolder())
            try {
                withTimeout(15_000) {
                    while (model.busy) delay(10)
                    val tracks = List(12) { river.copy(id = it.toString(), title = "Track $it") }
                    model.player.restore(PlaybackSnapshot(tracks.map { it.id }, 8), tracks)
                    model.player.state.first { it.queue.size == tracks.size }
                    model.show(Panel.Queue)
                    val scene =
                        ImageComposeScene(320, 500, density = Density(1f, 2f)) {
                            DesktopTheme(appearance = Appearance.Light) { Column { QueuePanel(model) } }
                        }
                    try {
                        repeat(3) { scene.frame() }
                        val header = scene.nodes().single { it.config.getOrNull(SemanticsProperties.ContentDescription)?.contains(desktopText("nav.close")) == true }
                        val current = scene.nodes().single { it.config.getOrNull(SemanticsProperties.Selected) == true }
                        assertTrue(header.boundsInRoot.width >= 48f && header.boundsInRoot.height >= 48f)
                        assertTrue(current.boundsInRoot.top > header.boundsInRoot.bottom)
                        scene.click(desktopText("nav.search"))
                        scene.frame()
                        assertTrue(
                            scene
                                .focused()
                                .config[SemanticsActions.SetText]
                                .action!!
                                .invoke(AnnotatedString("Track 5")),
                        )
                        scene.expectResults(1, 12)
                        assertFalse(scene.nodes().any { it.config.getOrNull(SemanticsProperties.Selected) == true })
                        scene.click(desktopText("queue.locate"))
                        do {
                            delay(8)
                            scene.frame()
                        } while (scene.nodes().none { it.config.getOrNull(SemanticsProperties.Selected) == true })
                        assertEquals("", scene.focused().config[SemanticsProperties.EditableText].text)
                        assertEquals(8, model.player.state.value.currentIndex)
                    } finally {
                        scene.close()
                    }
                }
            } finally {
                model.shutdown()
            }
        }

    @Test
    fun draggingCommitsOnReleaseAndCancelsWhenTheSourceQueueChanges() =
        runBlocking(Dispatchers.Main) {
            val model = DesktopModel(temporary.newFolder())
            try {
                withTimeout(15_000) {
                    while (model.busy) delay(10)
                    val tracks = List(4) { river.copy(id = it.toString(), title = "Track $it") }
                    val ids = tracks.map { it.id }
                    val player = model.player
                    player.restore(PlaybackSnapshot(ids, 1), tracks)
                    val initial = player.state.first { it.queue.size == 4 }
                    model.show(Panel.Queue)
                    val scene = ImageComposeScene(300, 430) { MaterialTheme { Column { QueuePanel(model) } } }
                    try {
                        // The first layout measures the floating bar; the second reserves its true height.
                        scene.frame()
                        scene.frame()
                        val handles = scene.nodes().filter { it.config.getOrNull(SemanticsProperties.ContentDescription)?.contains(desktopText("queue.drag")) == true }
                        assertEquals(3, handles.size)
                        val from = handles.first().boundsInRoot.center
                        val to = handles.last().boundsInRoot.center
                        scene.pressAndDrag(from, to)
                        assertEquals(initial.queue, player.state.value.queue)
                        scene.pointer(PointerEventType.Release, to)
                        val sorted = player.state.first { it.queueRevision != initial.queueRevision }
                        assertEquals(listOf("1", "2", "3", "0"), sorted.queue)
                        assertEquals(0, sorted.currentIndex)
                        scene.frame()
                        scene.pressAndDrag(to, from)
                        player.edit(1, false, sorted)
                        val shorter = player.state.first { it.queueRevision != sorted.queueRevision }
                        scene.frame()
                        scene.pointer(PointerEventType.Release, from)
                        player.mode(PlayMode.One)
                        val stable = player.state.first { it.repeat != shorter.repeat }
                        assertEquals(listOf("1", "3", "0"), stable.queue)
                        assertEquals(shorter.queueRevision, stable.queueRevision)
                    } finally {
                        scene.close()
                    }
                }
            } finally {
                model.shutdown()
            }
        }

    private fun ImageComposeScene.pressAndDrag(
        from: Offset,
        to: Offset,
    ) {
        pointer(PointerEventType.Press, from)
        pointer(PointerEventType.Move, to)
    }

    private fun ImageComposeScene.pointer(
        type: PointerEventType,
        where: Offset,
    ) {
        sendPointerEvent(type, where, type = PointerType.Mouse)
        frame()
    }

    private fun ImageComposeScene.frame() {
        render(System.nanoTime()).close()
    }

    private fun ImageComposeScene.nodes(): List<SemanticsNode> =
        semanticsOwners.flatMap { owner ->
            val nodes = mutableListOf<SemanticsNode>()

            fun collect(node: SemanticsNode) {
                nodes.add(node)
                node.children.forEach(::collect)
            }
            collect(owner.rootSemanticsNode)
            nodes
        }

    private suspend fun ImageComposeScene.removeFromMenu(rightClick: Boolean = false) {
        val label = desktopText("chat.remove")
        val editable = nodes().single { it.config.getOrNull(SemanticsActions.CustomActions)?.any { action -> action.label == label } == true }
        assertEquals(false, editable.config[SemanticsProperties.Selected])
        assertEquals(1, nodes().count { it.config.getOrNull(SemanticsProperties.Selected) == true })
        if (rightClick) {
            val point = editable.boundsInRoot.center
            for (pressed in listOf(true, false)) {
                sendPointerEvent(
                    if (pressed) PointerEventType.Press else PointerEventType.Release,
                    point,
                    type = PointerType.Mouse,
                    buttons = PointerButtons(isSecondaryPressed = pressed),
                    button = PointerButton.Secondary,
                )
                frame()
            }
        } else {
            click(desktopText("library.more"))
        }
        while (true) {
            delay(8)
            frame()
            val item =
                nodes().firstOrNull {
                    it.config.contains(SemanticsActions.OnClick) &&
                        it.config.getOrNull(SemanticsProperties.Text)?.any { text -> text.text == label } == true
                } ?: continue
            assertTrue(item.config[SemanticsActions.OnClick].action!!.invoke())
            return
        }
    }

    private fun ImageComposeScene.click(label: String) {
        val action = nodes().first { it.config.getOrNull(SemanticsProperties.ContentDescription)?.contains(label) == true }
        assertTrue(action.config[SemanticsActions.OnClick].action!!.invoke())
    }

    private suspend fun ImageComposeScene.expectResults(
        count: Int,
        total: Int,
    ) {
        val label = desktopText("queue.results").format(count, total)
        do {
            delay(8)
            frame()
        } while (nodes().none { it.config.getOrNull(SemanticsProperties.Text)?.any { value -> value.text == label } == true })
    }
}
