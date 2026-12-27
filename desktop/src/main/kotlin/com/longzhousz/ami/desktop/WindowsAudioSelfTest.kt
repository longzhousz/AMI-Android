package com.longzhousz.ami.desktop

import java.nio.file.Files
import java.util.concurrent.TimeUnit
import javax.sound.sampled.AudioFileFormat
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioInputStream
import javax.sound.sampled.AudioSystem

/** Exercise the real Media Foundation reader on Windows runners without opening a sound device. */
internal fun checkWindowsAudio() {
    val path = Files.createTempFile("AMI 音频 ", ".wav")
    try {
        val format = AudioFormat(16_000f, 16, 1, true, false)
        val silence = ByteArray(16_000 * format.frameSize)
        AudioInputStream(silence.inputStream(), format, 16_000).use {
            AudioSystem.write(it, AudioFileFormat.Type.WAVE, path.toFile())
        }
        val output = SilentOutput()
        WindowsAudio { pcm, _ ->
            check(pcm.matches(format))
            output
        }.use { audio ->
            audio.open(path.toString())
            check(audio.durationMs() == 1000L)
            audio.play()
            audio.pause()
            check(!audio.isPlaying())
            audio.seek(250)
            check(audio.positionMs() == 250L)
            audio.play()
            audio.awaitEnd()
            check(audio.positionMs() == 1000L && output.frames == 12_000L)
            audio.open(path.toString(), endMs = 750)
            audio.seek(500)
            audio.play()
            audio.awaitEnd()
            check(audio.positionMs() == 750L && output.frames == 4_000L)
            audio.unload()
            check(!audio.ended() && audio.durationMs() == 0L)
        }
    } finally {
        Files.deleteIfExists(path)
    }
}

private fun WindowsAudio.awaitEnd() {
    val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
    while (isPlaying()) {
        check(System.nanoTime() < deadline) { "Media Foundation 未在预期时间结束播放" }
        Thread.sleep(10)
    }
    check(ended())
}

private class SilentOutput : WindowsAudioOutput {
    override var frames: Long = 0L
    override val availableBytes = Int.MAX_VALUE

    override fun start() = Unit

    override fun stop() = Unit

    override fun flush() {
        frames = 0
    }

    override fun close() = flush()

    override fun write(
        data: ByteArray,
        offset: Int,
        size: Int,
    ) {
        check((offset until offset + size).all { data[it].toInt() == 0 })
        frames += size / 2
    }
}
