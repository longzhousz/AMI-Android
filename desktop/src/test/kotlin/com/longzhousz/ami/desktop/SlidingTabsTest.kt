package com.longzhousz.ami.desktop

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.runtime.*
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.Density
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlin.test.*

@OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
class SlidingTabsTest {
    private val labels = listOf("Library", "Likes", "Settings")
    private val icons = listOf(Icons.Rounded.LibraryMusic, Icons.Rounded.Favorite, Icons.Rounded.Tune)

    @Test
    fun draggingOnlyCommitsTheReleasedDestinationAndCancelsOutOfBounds() =
        runBlocking(Dispatchers.Main) {
            val selections = mutableListOf<Int>()
            var selected by mutableIntStateOf(0)
            val scene =
                ImageComposeScene(190, 360, density = Density(1.25f)) {
                    SlidingTabs(labels, selected, icons = icons, layout = TabLayout.Rail) {
                        selections.add(it)
                        selected = it
                    }
                }
            try {
                val input = TabInput(scene)
                val (library, likes, settings) = input.positions()
                assertEquals(library.x, settings.x)
                assertTrue(library.y < likes.y && likes.y < settings.y)
                input.press(library)
                input.move(likes)
                input.move(settings)
                assertTrue(selections.isEmpty())
                input.release(likes)
                assertEquals(listOf(1), selections)
                input.press(likes)
                input.move(settings)
                input.release(settings.copy(x = 155f))
                assertEquals(listOf(1), selections)
                input.press(settings)
                input.move(likes)
                input.move(library)
                input.release(library)
                assertEquals(listOf(1, 0), selections)
            } finally {
                scene.close()
            }
        }

    @Test
    fun secondClickRefreshesOnceWhileArrowsAndDragsStayIndependent() =
        runBlocking(Dispatchers.Main) {
            val refreshes = mutableListOf<Int>()
            var selected by mutableIntStateOf(0)
            val scene =
                ImageComposeScene(180, 300) {
                    SlidingTabs(labels, selected, icons = icons, layout = TabLayout.Rail, onRefresh = { refreshes.add(it) }) { selected = it }
                }
            try {
                val input = TabInput(scene)
                val (library, likes, settings) = input.positions()
                input.click(likes)
                assertEquals(1, selected)
                input.click(likes)
                assertEquals(listOf(1), refreshes)
                input.click(library)
                input.press(library)
                input.move(likes)
                input.release(library)
                input.click(library)
                input.click(settings)
                input.click(settings)
                assertEquals(2, selected)
                assertEquals(listOf(1), refreshes)
                val last = input.tabs().last()
                assertTrue(last.config[SemanticsActions.RequestFocus].action!!.invoke())
                input.key(Key.DirectionDown)
                assertEquals(0, selected)
                input.key(Key.DirectionUp)
                assertEquals(2, selected)
                assertEquals(listOf(1), refreshes)
            } finally {
                scene.close()
            }
        }

    @Test
    fun compactRailKeepsAccessibleNamesAndFullHeightTargetsAtLargeFontScale() =
        runBlocking(Dispatchers.Main) {
            var selected by mutableIntStateOf(0)
            val scene =
                ImageComposeScene(110, 300, density = Density(1.5f, 1.7f)) {
                    SlidingTabs(labels, selected, icons = icons, layout = TabLayout.CompactRail) { selected = it }
                }
            try {
                val input = TabInput(scene)
                val (_, likes) = input.positions()
                val tabs = input.tabs()
                assertEquals(labels, tabs.map { it.config[SemanticsProperties.ContentDescription].single() })
                assertTrue(tabs.all { it.boundsInRoot.height >= 48 * 1.5f })
                input.click(likes.copy(x = likes.x + 25f))
                assertEquals(1, selected)
                assertTrue(input.tabs()[1].config[SemanticsProperties.Selected])
            } finally {
                scene.close()
            }
        }

    @Test
    fun headerTabsStillDragHorizontallyAndUseLeftAndRight() =
        runBlocking(Dispatchers.Main) {
            var selected by mutableIntStateOf(0)
            val scene =
                ImageComposeScene(500, 100) {
                    SlidingTabs(labels, selected, icons = icons) { selected = it }
                }
            try {
                val input = TabInput(scene)
                val (first, second, last) = input.positions()
                assertEquals(first.y, last.y)
                assertTrue(first.x < second.x && second.x < last.x)
                input.press(first)
                input.move(second)
                input.release(last.copy(y = 93f))
                assertEquals(0, selected)
                input.press(first)
                input.move(second)
                input.release(last)
                assertEquals(2, selected)
                assertTrue(
                    input
                        .tabs()
                        .last()
                        .config[SemanticsActions.RequestFocus]
                        .action!!
                        .invoke(),
                )
                input.key(Key.DirectionRight)
                assertEquals(0, selected)
                input.key(Key.DirectionLeft)
                assertEquals(2, selected)
            } finally {
                scene.close()
            }
        }

    private class TabInput(
        private val scene: ImageComposeScene,
    ) {
        private var time = 1000L

        fun tabs(): List<SemanticsNode> =
            buildList {
                fun visit(node: SemanticsNode) {
                    if (node.config.getOrNull(SemanticsProperties.Role) == Role.Tab) add(node)
                    node.children.forEach(::visit)
                }
                scene.semanticsOwners.forEach { visit(it.rootSemanticsNode) }
            }

        fun positions(): List<Offset> {
            repeat(3) { draw() }
            return tabs().map { it.boundsInRoot.center }.also { assertEquals(3, it.size) }
        }

        private fun draw() {
            time += 20
            scene.render(time * 1_000_000L).close()
        }

        fun click(where: Offset) {
            press(where)
            release(where)
        }

        fun key(key: Key) {
            scene.sendKeyEvent(KeyEvent(key, KeyEventType.KeyDown))
            scene.sendKeyEvent(KeyEvent(key, KeyEventType.KeyUp))
            draw()
        }

        fun press(point: Offset) = send(PointerEventType.Press, point)

        fun move(point: Offset) = send(PointerEventType.Move, point)

        fun release(point: Offset) = send(PointerEventType.Release, point)

        private fun send(
            type: PointerEventType,
            point: Offset,
        ) {
            scene.sendPointerEvent(
                type,
                point,
                timeMillis = time,
                type = PointerType.Mouse,
                buttons = PointerButtons(isPrimaryPressed = type != PointerEventType.Release),
                button = if (type == PointerEventType.Move) null else PointerButton.Primary,
            )
            draw()
        }
    }
}
