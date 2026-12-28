package com.longzhousz.ami.desktop

import androidx.compose.ui.graphics.Color
import kotlin.test.Test
import kotlin.test.assertEquals

class WindowsTitleBarTest {
    @Test
    fun titleFollowsTheCurrentSurfaceAndRestoresSystemColorsInHighContrast() {
        val values = mutableMapOf<Int, Int>()

        fun change(tones: DesktopTones?) =
            applyCaption(tones) { key, value ->
                values[key] = value
                0
            }
        assertEquals(true, change(night))
        assertEquals(mapOf(20 to 1, 35 to 0x101010, 36 to 0xF5F5F5), values)
        assertEquals(true, change(day))
        assertEquals(mapOf(20 to 0, 35 to 0xF8F8F8, 36 to 0x181818), values)
        assertEquals(true, change(null))
        assertEquals(mapOf(20 to 0, 35 to -1, 36 to -1), values)
        assertEquals(0x563412, Color(0xFF123456).colorRef())
    }

    @Test
    fun unavailableTextColorRestoresTheSystemCaption() {
        val calls = mutableListOf<Pair<Int, Int>>()
        val applied =
            applyCaption(night) { key, value ->
                calls.add(key to value)
                if (key == 36) -1 else 0
            }
        assertEquals(true, applied)
        assertEquals(35 to -1, calls.last())
        assertEquals(false, applyCaption(night) { _, _ -> -1 })
    }

    @Test
    fun olderWindowsCanUseLegacyDarkModeWithoutOverridingSystemText() {
        val calls = mutableListOf<Pair<Int, Int>>()
        val applied =
            applyCaption(night) { key, value ->
                calls.add(key to value)
                if (key == 19) 0 else -1
            }
        assertEquals(true, applied)
        assertEquals(listOf(20 to 1, 19 to 1, 35 to 0x101010), calls)
    }
}
