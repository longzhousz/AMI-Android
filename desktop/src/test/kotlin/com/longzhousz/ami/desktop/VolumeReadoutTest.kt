@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, androidx.compose.ui.InternalComposeUiApi::class)

package com.longzhousz.ami.desktop

import androidx.compose.foundation.layout.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.semantics.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import kotlin.test.*

class VolumeReadoutTest {
    @get:Rule
    val temporary = TemporaryFolder()

    @Test
    fun lastStepMutesWithoutSavingAnInaudibleRestorePoint() {
        for (steps in 1..20) {
            var options = DesktopOptions(gain = steps / 20f)
            repeat(steps) { options = options.withVolume(options.volume - .05f) }
            assertTrue(options.muted)
            assertEquals("0%", options.volumeLabel)
            assertEquals("5%", options.copy(muted = false).volumeLabel)
        }
        val home = temporary.newFolder()
        DesktopOptions(gain = 7.45e-9f, pinned = false).write(home)
        assertEquals(DesktopOptions(gain = .05f, muted = true, pinned = false), DesktopOptions.read(home))
    }

    @Test
    fun firstShortcutUsesSavedVolumeAndPreservesOtherOptions() {
        val home = temporary.newFolder()
        val saved = DesktopOptions(gain = .30f, systemMedia = false, pinned = false)
        saved.write(home)
        val initial = DesktopOptions.read(home)
        runBlocking(Dispatchers.Main) {
            val model = DesktopModel(home, initial)
            try {
                assertTrue(model.handleKey(KeyEvent(Key.DirectionDown, KeyEventType.KeyDown, isCtrlPressed = true)))
                assertEquals("25%", model.options.volumeLabel)
            } finally {
                model.shutdown()
            }
        }
        assertEquals(saved.copy(gain = .25f), DesktopOptions.read(home))
    }

    @Test
    fun precisionWheelControlsOnlyThePlayerAndUpdatesItsSpokenLevel() =
        runBlocking(Dispatchers.Main) {
            val model = DesktopModel(temporary.newFolder(), DesktopOptions(gain = .60f))
            val scene =
                ImageComposeScene(120, 110, coroutineContext = Dispatchers.Main) {
                    DesktopTheme {
                        Row(Modifier.fillMaxSize(), Arrangement.SpaceAround, Alignment.CenterVertically) {
                            MuteButton(model)
                            MuteButton(model, inlineLevel = true)
                        }
                    }
                }
            try {
                suspend fun frame() {
                    yield()
                    scene.render(System.nanoTime()).close()
                }

                fun wheel(
                    x: Float,
                    dy: Float,
                ) {
                    scene.sendPointerEvent(PointerEventType.Scroll, Offset(x, 55f), scrollDelta = Offset(0f, dy), type = PointerType.Mouse)
                }

                frame()
                wheel(90f, 1f)
                assertEquals("60%", model.options.volumeLabel)
                wheel(30f, 12f)
                assertEquals("55%", model.options.volumeLabel)
                model.toggleMute()
                repeat(20) { wheel(30f, -.05f) }
                frame()
                assertEquals(.05f, model.volume, .0001f)

                fun level(node: SemanticsNode): String? = node.config.getOrNull(SemanticsProperties.StateDescription) ?: node.children.firstNotNullOfOrNull(::level)

                assertEquals("5%", scene.semanticsOwners.firstNotNullOf { level(it.rootSemanticsNode) })
            } finally {
                scene.close()
                model.shutdown()
            }
        }
}
