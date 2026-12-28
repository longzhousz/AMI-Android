package com.longzhousz.ami.desktop

import com.sun.jna.Platform
import kotlinx.coroutines.*
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import kotlin.test.*

class MediaTrayTest {
    @get:Rule
    val temporary = TemporaryFolder()

    @Test
    fun menuKeepsChineseTextAndBindsEachCommandToTheVisibleAction() =
        runBlocking(Dispatchers.Main) {
            val model = DesktopModel(temporary.newFolder())
            try {
                var opened = false
                var finished = false

                fun menu() =
                    model.trayActions({ opened = true }, { finished = true }).also {
                        if (Platform.isWindows()) checkTrayLabels(it)
                    }

                val initial = menu()
                val expected = listOf("floating.main", "floating.mini", "floating.playback", "player.upcoming", null, "floating.open", "floating.reset", null, "floating.quit")
                assertEquals(expected.map { it?.let(::desktopText) }, initial.map { it?.label })
                assertEquals("退出 AMI", initial.last()?.label)
                initial[0]!!.run()
                assertTrue(opened)
                initial[1]!!.run()
                assertTrue(model.mini)
                initial[5]!!.run()
                assertTrue(model.desktopLyrics)
                assertEquals(desktopText("floating.close"), menu()[5]?.label)
                if (canLockLyrics()) {
                    assertEquals(desktopText("floating.lock"), menu()[6]?.label)
                    menu()[6]!!.run()
                    assertEquals(desktopText("floating.unlock"), menu()[6]?.label)
                }
                menu()[5]!!.run()
                assertFalse(model.desktopLyrics)
                assertFalse(finished)
                menu().last()!!.run()
                assertTrue(finished)
            } finally {
                model.shutdown()
            }
        }
}
