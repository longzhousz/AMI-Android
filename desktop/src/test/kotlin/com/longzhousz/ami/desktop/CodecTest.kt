package com.longzhousz.ami.desktop

import com.sun.jna.Platform
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

// Generated from one second of zero PCM with ffmpeg -f lavfi -i anullsrc=r=44100:cl=stereo -t 1.
class CodecTest {
    @get:Rule
    val temporary = TemporaryFolder()

    @Test
    fun mp3() = checkRecording("mp3")

    @Test
    fun flac() = checkRecording("flac")

    private fun checkRecording(format: String) {
        val root = temporary.newFolder("本地音乐")
        val audio = root.resolve("静音.$format")
        checkNotNull(javaClass.getResourceAsStream("/silence.$format")).use { input ->
            audio.outputStream().use(input::copyTo)
        }
        Library(temporary.newFolder("db")).use { library ->
            library.scan(root)
            val track = library.snapshot().songs.single()
            assertEquals("静音", track.title)
            assertTrue(track.duration in 900..1200, "duration = ${track.duration}")
        }
        if (Platform.isWindows()) {
            WindowsAudioDecoder.open(audio.absolutePath).use { decoder ->
                assertTrue(decoder.durationMs in 900..1200)
                assertEquals(44100f, decoder.format.sampleRate)
                decoder.seek(250)
                var bytes = 0
                while (true) {
                    val frame = decoder.read() ?: break
                    bytes += frame.size
                }
                val frames = bytes / decoder.format.frameSize
                assertTrue(frames in 27000..40000, "frames after seek = $frames")
            }
        }
    }
}
