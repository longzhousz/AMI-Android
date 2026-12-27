package com.longzhousz.ami.desktop

import androidx.compose.foundation.layout.*
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.longzhousz.ami.core.PlaybackSnapshot
import kotlinx.coroutines.*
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
                    for (height in listOf(532, 533)) {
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
                            assertEquals(height == 532, title.boundsInRoot.center.y < 100)
                            assertTrue(heart.bottom < height - 110)
                            assertTrue(control(desktopText("player.close")).center.y < 100)
                            assertEquals(400f, control("播放").center.x, 2f)
                            assertTrue(control(desktopText("audio.volume")).right < 400)
                        } finally {
                            scene.close()
                        }
                    }
                }
            } finally {
                model.shutdown()
            }
        }

    // Reproduce the workspace insets without constructing a native window for file pickers.
    private fun playerScene(
        model: DesktopModel,
        height: Int,
    ) = ImageComposeScene(800, height, density = Density(1f)) {
        DesktopTheme {
            Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Box(Modifier.fillMaxWidth().weight(1f)) { Studio(model) }
                PlayerStrip(model, {}, narrow = true)
            }
        }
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
