package com.longzhousz.ami.desktop

import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.LineUnavailableException
import javax.sound.sampled.SourceDataLine

internal interface AudioEngine : AutoCloseable {
    fun open(
        path: String,
        endMs: Long? = null,
    )

    fun unload()

    fun play()

    fun pause()

    fun seek(positionMs: Long)

    fun setVolume(volume: Float)

    fun positionMs(): Long

    fun durationMs(): Long

    fun isPlaying(): Boolean

    fun ended(): Boolean
}

/** Blocking controls for a single caller. The decoder and device are confined to one COM apartment. */
internal class WindowsAudio(
    private val openSource: (String) -> WindowsAudioSource = { WindowsAudioDecoder.open(it) },
    private val nanoTime: () -> Long = System::nanoTime,
    private val createOutput: (AudioFormat) -> WindowsAudioOutput = ::Speaker,
) : AudioEngine {
    private val worker = Executors.newSingleThreadScheduledExecutor { Thread(it, "AMI Windows audio").apply { isDaemon = true } }
    private var decoder: WindowsAudioSource? = null
    private var output: WindowsAudioOutput? = null
    private var pending: Future<*>? = null
    private var data = byteArrayOf()
    private var offset = 0
    private var volume = 1f
    private var startMs = 0L
    private var endMs: Long? = null
    private var firstFrame = 0L
    private var written = 0L
    private var finished = false
    private var waitingSince: Long? = null

    /** endMs and seek/position use the underlying file's timeline, including for CUE tracks. */
    override fun open(
        path: String,
        endMs: Long?,
    ) = call(checkPlayback = false) {
        release()
        decoder = openSource(path)
        this.endMs = endMs?.takeIf { it > 0 }
    }

    override fun unload() = call(checkPlayback = false) { release() }

    override fun play() =
        call {
            val source = checkNotNull(decoder) { "尚未打开音频文件" }
            if (pending != null) return@call
            if (finished) moveTo(0)
            val sink = output ?: createOutput(source.format).also { output = it }
            sink.start()
            enqueue()
        }

    override fun pause() = call { stopWriting() }

    override fun seek(positionMs: Long) =
        call {
            val resume = pending != null
            stopWriting()
            moveTo(positionMs)
            if (resume) {
                output?.start()
                enqueue()
            }
        }

    override fun setVolume(volume: Float) = call { this.volume = volume.coerceIn(0f, 1f) }

    override fun positionMs(): Long =
        call {
            val rate = decoder?.format?.frameRate?.toLong() ?: return@call 0L
            val frames = ((output?.frames ?: 0L) - firstFrame).coerceIn(0L, written)
            startMs + frames * 1000 / rate
        }

    override fun durationMs(): Long = call { decoder?.durationMs ?: 0L }

    override fun isPlaying(): Boolean = call { pending != null }

    override fun ended(): Boolean = call { finished }

    override fun close() {
        if (worker.isShutdown) return
        try {
            unload()
        } finally {
            worker.shutdown()
        }
    }

    private fun moveTo(positionMs: Long) {
        val source = checkNotNull(decoder) { "尚未打开音频文件" }
        val limit = endMs ?: source.durationMs.takeIf { it > 0 } ?: Long.MAX_VALUE
        val target = positionMs.coerceIn(0, limit)
        source.seek(target)
        output?.flush()
        firstFrame = output?.frames ?: 0L
        startMs = target
        resetBuffer()
    }

    private fun resetBuffer() {
        data = byteArrayOf()
        offset = 0
        written = 0L
        finished = false
        waitingSince = null
    }

    private fun stopWriting() {
        pending?.cancel(false)
        pending = null
        waitingSince = null
        output?.stop()
    }

    private fun release() {
        pending?.cancel(false)
        pending = null
        val source = decoder
        decoder = null
        startMs = 0
        firstFrame = 0
        endMs = null
        resetBuffer()
        try {
            output?.close()
        } finally {
            output = null
            source?.close()
        }
    }

    private fun enqueue(delayMs: Long = 0) {
        pending = worker.schedule(Runnable(::writeNext), delayMs, TimeUnit.MILLISECONDS)
    }

    // Never block the command thread waiting for a full or disconnected device. SourceDataLine
    // guarantees non-blocking writes up to available(), and the device clock replaces drain().
    private fun writeNext() {
        val source = checkNotNull(decoder)
        val sink = checkNotNull(output)
        val format = source.format
        val rate = format.frameRate.toLong()
        val remaining = endMs?.let { (it - startMs) * rate / 1000 - written } ?: Long.MAX_VALUE
        if (remaining <= 0 || !haveSample(source)) {
            if (sink.frames - firstFrame < written) return waitForProgress()
            sink.stop()
            pending = null
            finished = true
            return
        }

        val capacity = minOf(sink.availableBytes, data.size - offset) / format.frameSize
        if (capacity <= 0) return waitForProgress()
        val frames = minOf(remaining, (rate / 50).coerceAtLeast(1), capacity.toLong())
        val bytes = frames.toInt() * format.frameSize
        scalePcm16(data, offset, bytes, volume)
        sink.write(data, offset, bytes)
        offset += bytes
        written += frames
        waitingSince = null
        enqueue()
    }

    private fun waitForProgress() {
        val now = nanoTime()
        val start = waitingSince ?: now
        check(now - start < TimeUnit.SECONDS.toNanos(5)) { "音频输出设备长时间无响应" }
        waitingSince = start
        enqueue(delayMs = 10)
    }

    private fun haveSample(source: WindowsAudioSource): Boolean {
        if (offset == data.size) {
            data = source.read() ?: return false
            offset = 0
        }
        return true
    }

    private fun <T> call(
        checkPlayback: Boolean = true,
        block: () -> T,
    ): T =
        worker
            .submit(
                Callable {
                    // Successful writes replace or clear pending before returning. A completed future
                    // still here means a decode/device error, delivered once to the controller.
                    val last = pending
                    if (checkPlayback && last != null && last.isDone) {
                        release()
                        last.await()
                    }
                    block()
                },
            ).await()

    companion object {
        fun selfTest() = checkWindowsAudio()
    }
}

private fun <T> Future<T>.await(): T =
    try {
        get()
    } catch (failure: ExecutionException) {
        throw failure.cause ?: failure
    }

internal fun scalePcm16(
    data: ByteArray,
    offset: Int,
    length: Int,
    volume: Float,
) {
    if (volume == 1f) return
    for (index in offset until offset + length step 2) {
        val sample = (data[index + 1].toInt() shl 8) or (data[index].toInt() and 0xff)
        val adjusted = (sample * volume).toInt()
        data[index] = adjusted.toByte()
        data[index + 1] = (adjusted shr 8).toByte()
    }
}

internal interface WindowsAudioSource : AutoCloseable {
    val format: AudioFormat
    val durationMs: Long

    fun seek(positionMs: Long)

    fun read(): ByteArray?
}

internal interface WindowsAudioOutput : AutoCloseable {
    val frames: Long
    val availableBytes: Int

    fun start()

    fun stop()

    fun flush()

    fun write(
        data: ByteArray,
        offset: Int,
        size: Int,
    )
}

private class Speaker(
    format: AudioFormat,
) : WindowsAudioOutput {
    private val line: SourceDataLine =
        try {
            AudioSystem.getSourceDataLine(format).apply {
                open(format, format.frameSize * (format.frameRate.toInt() / 8))
            }
        } catch (error: LineUnavailableException) {
            throw IllegalStateException("无法打开 Windows 音频输出设备", error)
        } catch (error: IllegalArgumentException) {
            throw IllegalStateException("没有可用的音频输出设备，或设备不支持此音频格式", error)
        }

    override val frames: Long get() = line.longFramePosition
    override val availableBytes: Int get() = line.available()

    override fun start() = line.start()

    override fun stop() = line.stop()

    override fun flush() = line.flush()

    override fun write(
        data: ByteArray,
        offset: Int,
        size: Int,
    ) {
        check(line.write(data, offset, size) == size) { "音频输出中断" }
    }

    override fun close() = line.close()
}
