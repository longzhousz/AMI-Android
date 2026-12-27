package com.longzhousz.ami.desktop

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import kotlin.test.*

@OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
class PreferenceSwitchTest {
    @Test
    fun trackDragCommitsOnlyOnReleaseAndKeyboardRetainsFocus() =
        runBlocking(Dispatchers.Main) {
            for (rtl in listOf(false, true)) {
                val density = if (rtl) 1.5f else 1f
                val changes = mutableListOf<Boolean>()
                var value by mutableStateOf(false)
                val scene =
                    ImageComposeScene(430, 142, density = Density(density), coroutineContext = Dispatchers.Main) {
                        MaterialTheme {
                            CompositionLocalProvider(LocalLayoutDirection provides if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr) {
                                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                    PreferenceSwitch("Pin", value, {
                                        changes.add(it)
                                        value = it
                                    })
                                }
                            }
                        }
                    }
                try {
                    var time = System.nanoTime()

                    suspend fun frames(count: Int = 2) {
                        repeat(count) {
                            yield()
                            time += 16_666_667L
                            scene.render(time).close()
                        }
                    }
                    frames()
                    val bounds = scene.toggle().boundsInRoot
                    val sign = if (rtl) -density else density
                    val off = Offset((if (rtl) bounds.left else bounds.right) - 36f * sign, bounds.center.y)
                    val on = off + Offset(20f * sign, 0f)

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
                        frames()
                        assertEquals(bounds, scene.toggle().boundsInRoot)
                    }
                    mouse(PointerEventType.Move, off, false)
                    mouse(PointerEventType.Press, off, true)
                    mouse(PointerEventType.Move, on, true)
                    assertTrue(changes.isEmpty())
                    mouse(PointerEventType.Move, off, true)
                    mouse(PointerEventType.Release, off, false)
                    assertTrue(changes.isEmpty())
                    mouse(PointerEventType.Press, off, true)
                    mouse(PointerEventType.Move, on, true)
                    assertTrue(changes.isEmpty())
                    mouse(PointerEventType.Release, on, false)
                    assertEquals(listOf(true), changes)
                    frames(42)
                    val label = Offset((if (rtl) bounds.right else bounds.left) + 9f * sign, bounds.center.y)
                    mouse(PointerEventType.Move, label, false)
                    mouse(PointerEventType.Press, label, true)
                    mouse(PointerEventType.Release, label, false)
                    assertEquals(listOf(true, false), changes)

                    suspend fun press(key: Key) {
                        scene.sendKeyEvent(KeyEvent(key, KeyEventType.KeyDown))
                        scene.sendKeyEvent(KeyEvent(key, KeyEventType.KeyUp))
                        frames()
                    }
                    press(Key.Tab)
                    assertTrue(scene.toggle().config[SemanticsProperties.Focused])
                    press(Key.Spacebar)
                    press(Key.Enter)
                    assertEquals(listOf(true, false, true, false), changes)
                    assertTrue(scene.toggle().config[SemanticsProperties.Focused])
                } finally {
                    scene.close()
                }
            }
        }

    private fun ImageComposeScene.toggle(): SemanticsNode {
        fun find(node: SemanticsNode): SemanticsNode? = if (node.config.getOrNull(SemanticsProperties.Role) == Role.Switch) node else node.children.firstNotNullOfOrNull(::find)
        return checkNotNull(find(semanticsOwners.single().rootSemanticsNode))
    }
}
