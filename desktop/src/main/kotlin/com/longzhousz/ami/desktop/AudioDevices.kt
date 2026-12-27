package com.longzhousz.ami.desktop

import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.LineUnavailableException
import javax.sound.sampled.Mixer
import javax.sound.sampled.SourceDataLine

// Mixer.Info instances may be replaced after a hotplug. Keep no native handles or raw device IDs on disk.
internal data class OutputDevice(
    val label: String,
    private val vendor: String = "",
    private val description: String = "",
    private val ordinal: Int = 1,
) {
    val title get() = if (ordinal == 1) label else "$label ($ordinal)"

    companion object {
        fun available(): List<OutputDevice> = outputs().keys.toList()

        fun find(device: OutputDevice): Mixer.Info = outputs()[device] ?: throw OutputUnavailable()

        private fun outputs(): Map<OutputDevice, Mixer.Info> {
            val result = linkedMapOf<OutputDevice, Mixer.Info>()
            val occurrences = mutableMapOf<OutputDevice, Int>()
            for (info in AudioSystem.getMixerInfo()) {
                val playback =
                    try {
                        AudioSystem.getMixer(info).sourceLineInfo.any { SourceDataLine::class.java.isAssignableFrom(it.lineClass) }
                    } catch (_: IllegalArgumentException) {
                        // The endpoint may have disappeared while enumerating it.
                        false
                    }
                if (playback) {
                    val key = OutputDevice(info.name, info.vendor, info.description)
                    val n = (occurrences[key] ?: 0) + 1
                    occurrences[key] = n
                    result[key.copy(ordinal = n)] = info
                }
            }
            return result
        }
    }
}

internal class OutputUnavailable : IllegalStateException()

internal class Speaker(
    format: AudioFormat,
    device: OutputDevice?,
) : WindowsAudioOutput {
    private val line: SourceDataLine =
        try {
            val selected = if (device == null) AudioSystem.getSourceDataLine(format) else AudioSystem.getSourceDataLine(format, OutputDevice.find(device))
            var opened = false
            try {
                selected.open(format, format.frameSize * (format.frameRate.toInt() / 8))
                opened = true
                selected
            } finally {
                if (!opened) selected.close()
            }
        } catch (_: LineUnavailableException) {
            throw OutputUnavailable()
        } catch (_: IllegalArgumentException) {
            throw OutputUnavailable()
        } catch (_: SecurityException) {
            throw OutputUnavailable()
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
