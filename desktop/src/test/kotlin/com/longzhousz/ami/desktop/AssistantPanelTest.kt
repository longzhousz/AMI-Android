package com.longzhousz.ami.desktop

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import kotlin.test.*

@OptIn(ExperimentalComposeUiApi::class)
class AssistantPanelTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test
    fun narrowAndWidePanelsKeepTheComposerAvailableAndOnlyAcceptChoicesFromTheVisiblePage() =
        runBlocking {
            val home = temporary.newFolder()
            val music = temporary.newFolder()
            repeat(11) { music.silence("晚风 $it") }
            Library(home).use { it.scan(music) }
            withContext(Dispatchers.Main) {
                val model = DesktopModel(home)
                try {
                    withTimeout(30_000) {
                        while (model.busy) delay(10)
                        model.show(Panel.Assistant)
                        for (width in listOf(320, 480)) {
                            model.assistant.home()
                            checkSearch(model, width)
                        }
                    }
                } finally {
                    model.shutdown()
                }
            }
        }

    private suspend fun checkSearch(
        model: DesktopModel,
        width: Int,
    ) {
        val chat = model.assistant
        val height = 620
        val scene =
            ImageComposeScene(width, height, density = Density(1f), coroutineContext = Dispatchers.Main) {
                DesktopTheme(appearance = if (width > 400) Appearance.Light else Appearance.Dark) {
                    Column(Modifier.fillMaxSize().padding(10.dp)) { AssistantPanel(model) }
                }
            }
        try {
            var nanos = System.nanoTime()

            suspend fun render(name: String) {
                while (chat.busy) delay(8)
                repeat(3) {
                    delay(10)
                    nanos += 100_000_000L
                    scene.render(nanos).close()
                }
                val field = scene.nodes().single { SemanticsActions.SetText in it.config }
                assertTrue(field.boundsInRoot.height >= 32f && field.boundsInRoot.bottom <= height, name)
            }

            render("welcome")
            val field = scene.nodes().single { SemanticsActions.SetText in it.config }
            assertTrue(field.config[SemanticsActions.SetText].action!!.invoke(AnnotatedString("搜一下 晚风")))
            render("input")
            assertTrue(scene.action(desktopText("chat.send")).invoke())
            render("results")
            val first = desktopText("chat.play").format(1)
            assertNotNull(scene.findAction(first))
            assertEquals(0, chat.music.page?.offset)
            assertTrue(scene.action(desktopText("chat.nextPage")).invoke())
            render("next")
            assertEquals(5, chat.music.page?.offset)
            assertNull(scene.findAction(first))
            assertNull(chat.confirmation)
            assertTrue(scene.action(desktopText("chat.play").format(6)).invoke())
            render("confirm")
            assertNotNull(chat.confirmation)
            assertTrue(
                model.player.state.value.queue
                    .isEmpty(),
            )
            assertTrue(scene.action(desktopText("chat.cancel")).invoke())
            render("cancelled")
            assertEquals(5, chat.music.page?.offset)
            assertNotNull(scene.findAction(desktopText("chat.play").format(6)))
            assertNull(chat.confirmation)
            assertTrue(
                model.player.state.value.queue
                    .isEmpty(),
            )
        } finally {
            scene.close()
        }
    }

    private fun ImageComposeScene.action(label: String) = checkNotNull(findAction(label)) { "Unavailable action $label" }

    private fun ImageComposeScene.findAction(label: String): (() -> Boolean)? {
        for (node in nodes()) {
            val action = node.config.getOrNull(SemanticsActions.OnClick) ?: continue
            if (action.label == label ||
                node.config.getOrNull(SemanticsProperties.ContentDescription)?.contains(label) == true ||
                node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == label } == true
            ) {
                return checkNotNull(action.action)
            }
        }
        return null
    }

    private fun ImageComposeScene.nodes(): List<SemanticsNode> =
        buildList {
            fun addNode(node: SemanticsNode) {
                add(node)
                node.children.forEach(::addNode)
            }
            semanticsOwners.forEach { addNode(it.rootSemanticsNode) }
        }
}
