package com.longzhousz.ami.desktop

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.Density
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
                        val scene = ImageComposeScene(800, height, density = Density(1f)) { DesktopTheme { Workspace(model) {} } }
                        try {
                            repeat(4) {
                                delay(8)
                                scene.render(System.nanoTime()).close()
                            }
                            val nodes = scene.visibleNodes()

                            fun named(label: String) = nodes.filter { it.config.getOrNull(SemanticsProperties.ContentDescription)?.contains(label) == true }

                            val title = nodes.single { it.config.getOrNull(SemanticsProperties.Text)?.any { line -> line.text == song.title } == true }
                            val heart = named("喜欢").single()
                            assertEquals(height == 532, title.boundsInRoot.center.y < 100)
                            assertTrue(heart.boundsInRoot.bottom < height - 110)
                            assertTrue(named(desktopText("player.close")).single().boundsInRoot.center.y < 100)
                            assertEquals(400f, named("播放").single().boundsInRoot.center.x, 2f)
                            assertTrue(named(desktopText("audio.volume")).single().boundsInRoot.right < 400)
                        } finally {
                            scene.close()
                        }
                    }
                }
            } finally {
                model.shutdown()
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
