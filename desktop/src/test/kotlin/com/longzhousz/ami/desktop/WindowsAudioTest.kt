package com.longzhousz.ami.desktop

import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import javax.sound.sampled.AudioFormat
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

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

    @Test(timeout = 5_000)
    fun fullDeviceStillAllowsPauseSeekAndUnload() {
        val source = PcmSource()
        val sink = Device(available = 1)
        WindowsAudio(openSource = { source }) { _, _ -> sink }.use { audio ->
            audio.open("sample")
            audio.play()
            assertTrue(sink.probed.await(2, TimeUnit.SECONDS))
            audio.pause()
            assertFalse(audio.isPlaying())
            audio.seek(1)
            assertEquals(1, audio.positionMs())
            audio.play()
            audio.unload()
            assertEquals(0, sink.bytesWritten)
            assertTrue(source.closed && sink.closed)
        }
    }

    @Test(timeout = 5_000)
    fun writesWholeFramesWithinCapacityAndWaitsForTheDeviceClock() {
        val sink = Device(available = 3)
        WindowsAudio(openSource = { PcmSource() }) { _, _ -> sink }.use { audio ->
            audio.open("sample")
            audio.play()
            assertTrue(sink.checkingTail.await(2, TimeUnit.SECONDS))
            assertEquals(8, sink.bytesWritten)
            assertTrue(audio.isPlaying())
            assertFalse(audio.ended())
            sink.played = 4
            assertTrue(sink.stopped.await(2, TimeUnit.SECONDS))
            assertTrue(audio.ended())
            assertEquals(4, audio.positionMs())
        }
    }

    @Test(timeout = 5_000)
    fun deviceHandoverUsesTheAudibleCursorAndPreservesPausedState() {
        val source = PcmSource()
        val speakers = Device(8)
        val headphones = Device(0)
        val third = Device(0)
        val headset = OutputDevice("耳机")
        val usb = OutputDevice("USB")
        WindowsAudio(openSource = { source }) { _, selected ->
            when (selected) {
                null -> speakers
                headset -> headphones
                usb -> third
                else -> throw OutputUnavailable()
            }
        }.use { audio ->
            audio.open("sample")
            audio.play()
            assertTrue(speakers.checkingTail.await(2, TimeUnit.SECONDS))
            speakers.played = 2
            assertFailsWith<OutputUnavailable> { audio.output(OutputDevice("removed")) }
            assertTrue(audio.isPlaying())
            assertFalse(speakers.closed)
            audio.output(headset)
            assertTrue(speakers.closed)
            assertTrue(headphones.probed.await(2, TimeUnit.SECONDS))
            assertTrue(audio.isPlaying())
            assertEquals(2, source.lastSeek)
            assertEquals(2, audio.positionMs())
            audio.pause()
            audio.output(usb)
            assertTrue(headphones.closed)
            assertFalse(audio.isPlaying())
            assertEquals(2, audio.positionMs())
            audio.play()
            assertTrue(third.probed.await(2, TimeUnit.SECONDS))
        }
        assertTrue(source.closed && third.closed)
    }

    @Test(timeout = 5_000)
    fun stalledWritesAndStalledFinalFramesTimeOutAndReleaseTheDevice() {
        for (capacity in listOf(0, 8)) {
            val source = PcmSource()
            val sink = Device(capacity)
            val checks = CountDownLatch(2)
            val clock = {
                checks.countDown()
                if (checks.count == 0L) TimeUnit.SECONDS.toNanos(6) else 0L
            }
            WindowsAudio({ source }, clock) { _, _ -> sink }.use { audio ->
                audio.open("sample")
                audio.play()
                assertTrue(checks.await(2, TimeUnit.SECONDS))
                assertFailsWith<IllegalStateException> { audio.positionMs() }
                assertTrue(source.closed && sink.closed)
                assertFalse(audio.isPlaying())
                assertEquals(capacity, sink.bytesWritten)
            }
        }
    }

    private class PcmSource : WindowsAudioSource {
        override val format = AudioFormat(1_000f, 16, 1, true, false)
        override val durationMs = 4L
        private var sent = false
        var lastSeek = -1L
        var closed = false

        override fun seek(positionMs: Long) {
            lastSeek = positionMs
            sent = false
        }

        override fun read(): ByteArray? {
            if (sent) return null
            sent = true
            return ByteArray(8)
        }

        override fun close() {
            closed = true
        }
    }

    private class Device(
        private val available: Int,
    ) : WindowsAudioOutput {
        val probed = CountDownLatch(1)
        val checkingTail = CountDownLatch(1)
        val stopped = CountDownLatch(1)
        var bytesWritten = 0
        var closed = false

        @Volatile
        var played = 0L

        override val availableBytes: Int get() {
            probed.countDown()
            return available
        }

        override val frames: Long get() {
            checkingTail.countDown()
            return played
        }

        override fun start() = Unit

        override fun stop() = stopped.countDown()

        override fun flush() = Unit

        override fun write(
            data: ByteArray,
            offset: Int,
            size: Int,
        ) {
            check(size in 1..available && size % 2 == 0)
            check(offset == bytesWritten)
            bytesWritten += size
        }

        override fun close() {
            closed = true
        }
    }
}
