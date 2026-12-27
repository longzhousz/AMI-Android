package com.longzhousz.ami.desktop

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.material.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import kotlin.test.*

@OptIn(ExperimentalComposeUiApi::class)
class SearchLensTest {
    @Test
    fun clearAtTheEdgeReturnsFocusAndLeavesNoEmptyTarget() =
        runBlocking(Dispatchers.Main) {
            for (direction in LayoutDirection.entries) {
                var value by mutableStateOf("River")
                val edits = mutableListOf<String>()
                val scene =
                    ImageComposeScene(340, 100, coroutineContext = Dispatchers.Main) {
                        MaterialTheme {
                            CompositionLocalProvider(LocalLayoutDirection provides direction) {
                                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                    Search(value, {
                                        value = it
                                        edits += it
                                    }, "Find", Modifier.width(242.dp))
                                }
                            }
                        }
                    }
                try {
                    var time = System.nanoTime()

                    suspend fun frame() {
                        yield()
                        time += 32_000_000L
                        scene.render(time).close()
                    }

                    frame()
                    val clear = checkNotNull(scene.clearButton())
                    val bounds = clear.boundsInRoot
                    assertTrue(bounds.width >= 42f && bounds.height >= 42f)
                    val offset = if (direction == LayoutDirection.Ltr) 18f else -18f
                    val point = bounds.center + Offset(offset, 0f)

                    suspend fun click() {
                        for (pressed in listOf(true, false)) {
                            scene.sendPointerEvent(
                                if (pressed) PointerEventType.Press else PointerEventType.Release,
                                point,
                                type = PointerType.Mouse,
                                buttons = PointerButtons(isPrimaryPressed = pressed),
                                button = PointerButton.Primary,
                            )
                            frame()
                        }
                    }

                    click()
                    repeat(3) { frame() }
                    assertEquals(listOf(""), edits)
                    assertNull(scene.clearButton())
                    val editor = checkNotNull(scene.find { it.contains(SemanticsActions.SetText) })
                    assertTrue(editor.config[SemanticsProperties.Focused])
                    click()
                    assertEquals(listOf(""), edits)
                    assertTrue(editor.config[SemanticsActions.SetText].action!!.invoke(AnnotatedString("Blue")))
                    frame()
                    assertEquals("Blue", value)
                    assertNotNull(scene.clearButton())
                } finally {
                    scene.close()
                }
            }
        }

    private fun ImageComposeScene.clearButton() = find { it.contains(SemanticsActions.OnClick) && it.getOrNull(SemanticsProperties.ContentDescription)?.contains(desktopText("search.clear")) == true }

    private fun ImageComposeScene.find(predicate: (SemanticsConfiguration) -> Boolean): SemanticsNode? {
        fun visit(node: SemanticsNode): SemanticsNode? = if (predicate(node.config)) node else node.children.firstNotNullOfOrNull(::visit)
        return visit(semanticsOwners.single().rootSemanticsNode)
    }
}
