package com.longzhousz.ami.desktop

import org.junit.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse

class WindowsAudioTest {
    @Test
    fun gainAppliesToSignedLittleEndianPcmAndOnlyToTheWrittenSlice() {
        val data = byteArrayOf(10, 20, 0, -128, -1, 127, 30, 40)
        scalePcm16(data, 2, 4, 0.5f)
        assertContentEquals(byteArrayOf(10, 20, 0, -64, -1, 63, 30, 40), data)
        scalePcm16(data, 0, data.size, 0f)
        assertContentEquals(ByteArray(data.size), data)
    }

    @Test
    fun idleAndCloseNeedNeitherWindowsNorAudioHardware() {
        val audio = WindowsAudio()
        try {
            assertFalse(audio.isPlaying())
            assertFalse(audio.ended())
            assertEquals(0, audio.durationMs())
            assertEquals(0, audio.positionMs())
            assertFailsWith<IllegalStateException> { audio.play() }
            audio.pause()
            audio.unload()
        } finally {
            audio.close()
            audio.close()
        }
    }
}
