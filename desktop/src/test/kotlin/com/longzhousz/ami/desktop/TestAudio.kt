package com.longzhousz.ami.desktop

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** A two-second PCM silence fixture, no files copied from the developer's music library. */
internal fun File.silence(name: String = "sample"): File {
    val buffer = ByteBuffer.allocate(32044).order(ByteOrder.LITTLE_ENDIAN)
    buffer
        .put("RIFF".toByteArray())
        .putInt(32036)
        .put("WAVEfmt ".toByteArray())
        .putInt(16)
    buffer
        .putShort(1)
        .putShort(1)
        .putInt(8000)
        .putInt(16000)
        .putShort(2)
        .putShort(16)
    buffer.put("data".toByteArray()).putInt(32000)
    return resolve("$name.wav").apply { writeBytes(buffer.array()) }
}
