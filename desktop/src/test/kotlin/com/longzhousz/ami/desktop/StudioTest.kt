package com.longzhousz.ami.desktop

import androidx.compose.foundation.layout.*
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.semantics.*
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
class StudioTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test
    fun compactLyricsAndSplitPlayerEachKeepOneTitleAndOneFavorite() =
        runBlocking(Dispatchers.Main) {
            val home = temporary.newFolder()
            val music = temporary.newFolder()
            withContext(Dispatchers.IO) {
                music.silence("Coast")
                music.resolve("Coast.lrc").writeText("[00:00.00]First line\n[00:01.00]Second line")
                Library(home).use { it.scan(music) }
            }
            val model = DesktopModel(home)
            try {
                withTimeout(20_000) {
                    while (model.busy || model.data.songs.isEmpty()) delay(10)
                    val song = model.data.songs.single()
                    model.player.restore(PlaybackSnapshot(listOf(song.id), 0), listOf(song))
                    while (model.active == null || model.lyrics.isEmpty()) delay(10)
                    model.showPlayer(true)
                    for (height in listOf(506, 557, 558, 800)) {
                        val scene = playerScene(model, height)
                        try {
                            repeat(4) {
                                delay(8)
                                scene.render(System.nanoTime()).close()
                            }
                            val nodes = scene.visibleNodes()

                            fun control(label: String) = nodes.single { it.config.getOrNull(SemanticsProperties.ContentDescription)?.contains(label) == true }.boundsInRoot

                            val title = nodes.single { it.config.getOrNull(SemanticsProperties.Text)?.any { line -> line.text == song.title } == true }
                            val heart = control("喜欢")
                            val play = control(desktopText("player.play"))
                            assertTrue(title.boundsInRoot.bottom < play.top)
                            assertTrue(heart.right < play.left)
                            assertTrue(control(desktopText("player.close")).center.y < 100)
                            assertEquals(heart.center.y, play.center.y, 2f)
                            assertTrue(control(desktopText("player.queue")).left > play.right)
                            val volume = control(desktopText("audio.volume"))
                            assertTrue(volume.top > play.bottom && volume.bottom <= height)
                            assertTrue(control(desktopText("player.position")).width >= 128f)
                        } finally {
                            scene.close()
                        }
                    }
                }
            } finally {
                model.shutdown()
            }
        }

    @OptIn(InternalComposeUiApi::class)
    @Test
    fun miniProgressSeeksOnlyTheGrabbedQueueEntryAndDoesNotOpenThePlayer() =
        runBlocking(Dispatchers.Main) {
            val model = DesktopModel(temporary.newFolder())
            val song = Song("a", "file:a", folder = "", title = "Coast", duration = 100000L)
            val scene = ImageComposeScene(600, 120) { DesktopTheme { PlayerStrip(model, Modifier.fillMaxWidth()) } }
            try {
                withTimeout(10000) {
                    while (model.busy) delay(10)
                    val player = model.player
                    player.restore(PlaybackSnapshot(listOf(song.id, song.id), 0), listOf(song))
                    while (model.active == null) delay(10)

                    suspend fun draw() {
                        delay(10)
                        scene.render(System.nanoTime()).close()
                    }
                    repeat(4) { draw() }
                    val slider =
                        scene
                            .visibleNodes()
                            .single {
                                it.config.getOrNull(SemanticsProperties.ContentDescription)?.contains(desktopText("player.position")) == true
                            }.boundsInRoot

                    suspend fun pointer(
                        type: PointerEventType,
                        at: Offset,
                    ) {
                        scene.sendPointerEvent(
                            type,
                            at,
                            type = PointerType.Mouse,
                            buttons = PointerButtons(isPrimaryPressed = type != PointerEventType.Release),
                            button = if (type == PointerEventType.Move) null else PointerButton.Primary,
                        )
                        draw()
                    }
                    assertTrue(slider.height in 12f..16f, "slider must own its track independently of song text: $slider")
                    assertEquals(song.duration, player.state.value.duration)
                    pointer(PointerEventType.Press, slider.center)
                    assertEquals(0L, player.state.value.position)
                    pointer(PointerEventType.Release, slider.center)
                    assertFalse(model.immersive)
                    val middle = player.state.first { it.position != 0L }.position
                    assertTrue(middle in 49000L..51000L, "center must seek halfway, got $middle")
                    draw()
                    scene.sendKeyEvent(KeyEvent(Key.DirectionRight, KeyEventType.KeyDown))
                    scene.sendKeyEvent(KeyEvent(Key.DirectionRight, KeyEventType.KeyUp))
                    val moved = player.state.first { it.position - middle in 4999L..5001L }
                    draw()
                    val start = slider.center.copy(x = slider.left + 6f)
                    assertTrue(slider.height in 12f..16f, "slider must own its track independently of song text: $slider")
                    assertEquals(song.duration, player.state.value.duration)
                    pointer(PointerEventType.Press, slider.center)
                    pointer(PointerEventType.Move, start)
                    player.edit(1, false, moved)
                    player.state.first { it.queueRevision != moved.queueRevision }
                    draw()
                    pointer(PointerEventType.Release, start)
                    player.mode(PlayMode.One)
                    val after = player.state.first { it.repeat != moved.repeat }
                    assertEquals(moved.position, after.position)
                    assertFalse(model.immersive)
                    assertFalse(after.playing)
                }
            } finally {
                scene.close()
                model.shutdown()
            }
        }

    private fun playerScene(
        model: DesktopModel,
        height: Int,
    ) = ImageComposeScene(if (height == 800) 1216 else 800, height, density = Density(1f)) {
        DesktopTheme(vivid = true) { Studio(model) }
    }

    private fun ImageComposeScene.visibleNodes(): List<SemanticsNode> =
        buildList {
            fun visit(node: SemanticsNode) {
                if (!node.layoutInfo.isPlaced) return
                if (!node.boundsInRoot.isEmpty) add(node)
                node.children.forEach(::visit)
            }
            semanticsOwners.forEach { visit(it.rootSemanticsNode) }
        }
}
