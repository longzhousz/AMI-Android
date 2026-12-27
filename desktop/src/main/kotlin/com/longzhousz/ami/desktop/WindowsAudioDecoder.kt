package com.longzhousz.ami.desktop

import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Platform
import com.sun.jna.Pointer
import com.sun.jna.WString
import com.sun.jna.platform.win32.COM.Unknown
import com.sun.jna.platform.win32.Guid.GUID
import com.sun.jna.platform.win32.Ole32
import com.sun.jna.ptr.IntByReference
import com.sun.jna.ptr.LongByReference
import com.sun.jna.ptr.PointerByReference
import com.sun.jna.win32.StdCallLibrary
import java.io.File
import javax.sound.sampled.AudioFormat

// Windows SDK mfapi.h, mfidl.h and mfreadwrite.h. All MF times are in 100 ns units.
private const val MF_VERSION = 0x00020070
private const val MF_SOURCE_READER_MEDIASOURCE = -1
private const val MF_SOURCE_READER_ALL_STREAMS = -2
private const val MF_SOURCE_READER_FIRST_AUDIO_STREAM = -3
private const val MF_SOURCE_READERF_ERROR = 1
private const val MF_SOURCE_READERF_ENDOFSTREAM = 2
private const val MF_SOURCE_READERF_CURRENTMEDIATYPECHANGED = 0x20
private const val TICKS_PER_MS = 10_000L
private val MF_MT_MAJOR_TYPE = GUID("48eba18e-f8c9-4687-bf11-0a74c9f96a8f")
private val MF_MEDIA_TYPE_AUDIO = GUID("73647561-0000-0010-8000-00aa00389b71")
private val MF_MT_SUBTYPE = GUID("f7e34c9a-42e8-4714-b74b-cb29d72c35e5")
private val MF_AUDIO_FORMAT_PCM = GUID("00000001-0000-0010-8000-00aa00389b71")
private val MF_MT_AUDIO_NUM_CHANNELS = GUID("37e48bf5-645e-4c5b-89de-ada9e29b696a")
private val MF_MT_AUDIO_SAMPLES_PER_SECOND = GUID("5faeeae7-0290-4c31-9e8a-c534f68d9dba")
private val MF_MT_AUDIO_BITS_PER_SAMPLE = GUID("f2deb57f-40fa-4764-aa33-ed4f2d1ff669")
private val MF_PD_DURATION = GUID("6c990d33-bb8e-477a-8598-0d5d96fcd88a")

// JNA resolves these methods by their case-sensitive Windows export names.
@Suppress("ktlint:standard:function-naming")
private interface MfPlatform : StdCallLibrary {
    fun MFStartup(
        version: Int,
        flags: Int,
    ): Int

    fun MFShutdown(): Int

    fun MFCreateMediaType(type: PointerByReference): Int
}

// JNA resolves these methods by their case-sensitive Windows export names.
@Suppress("ktlint:standard:function-naming")
private interface MfReadWrite : StdCallLibrary {
    fun MFCreateSourceReaderFromURL(
        url: WString,
        attributes: Pointer?,
        result: PointerByReference,
    ): Int
}

private fun checkResult(hr: Int) {
    check(hr >= 0) { "Windows 无法解码此音频（0x${hr.toUInt().toString(16)}）" }
}

// Slot numbers include IUnknown. Every returned interface owns one COM reference.
private class ComRef(
    pointer: Pointer,
) : Unknown(pointer),
    AutoCloseable {
    fun call(
        slot: Int,
        vararg args: Any?,
    ) {
        checkResult(_invokeNativeInt(slot, arrayOf(pointer, *args)))
    }

    fun durationResult(value: Memory): Int = _invokeNativeInt(12, arrayOf(pointer, MF_SOURCE_READER_MEDIASOURCE, MF_PD_DURATION, value)) // GetPresentationAttribute

    fun attribute(key: GUID): Int {
        val value = IntByReference()
        call(7, key, value) // IMFAttributes::GetUINT32
        return value.value
    }

    override fun close() {
        Release()
    }
}

private fun ComRef.currentFormat(): AudioFormat {
    val type = PointerByReference()
    call(6, MF_SOURCE_READER_FIRST_AUDIO_STREAM, type) // IMFSourceReader::GetCurrentMediaType
    return ComRef(type.value).use {
        val rate = it.attribute(MF_MT_AUDIO_SAMPLES_PER_SECOND)
        val channels = it.attribute(MF_MT_AUDIO_NUM_CHANNELS)
        val bits = it.attribute(MF_MT_AUDIO_BITS_PER_SAMPLE)
        check(rate in 1..768_000 && channels in 1..8 && bits == 16) { "不支持此音频的 PCM 格式" }
        AudioFormat(rate.toFloat(), bits, channels, true, false)
    }
}

private fun ComRef.configureAudio(mf: MfPlatform): AudioFormat {
    call(4, MF_SOURCE_READER_ALL_STREAMS, 0) // IMFSourceReader::SetStreamSelection
    call(4, MF_SOURCE_READER_FIRST_AUDIO_STREAM, 1)
    val type = PointerByReference()
    checkResult(mf.MFCreateMediaType(type))
    ComRef(type.value).use {
        it.call(24, MF_MT_MAJOR_TYPE, MF_MEDIA_TYPE_AUDIO) // IMFAttributes::SetGUID
        it.call(24, MF_MT_SUBTYPE, MF_AUDIO_FORMAT_PCM)
        it.call(21, MF_MT_AUDIO_BITS_PER_SAMPLE, 16) // IMFAttributes::SetUINT32
        call(7, MF_SOURCE_READER_FIRST_AUDIO_STREAM, null, it.pointer) // IMFSourceReader::SetCurrentMediaType
    }
    return currentFormat()
}

private fun ComRef.duration(): Long =
    Memory(24).use { variant ->
        // MF_PD_DURATION is a scalar VT_UI8 PROPVARIANT and can be absent.
        variant.clear()
        val hr = durationResult(variant)
        if (hr >= 0 && variant.getShort(0).toInt() == 21) variant.getLong(8) / TICKS_PER_MS else 0L
    }

private fun ComRef.copyPcm(): ByteArray {
    val buffer = PointerByReference()
    call(41, buffer) // IMFSample::ConvertToContiguousBuffer
    return ComRef(buffer.value).use {
        val bytes = PointerByReference()
        val length = IntByReference()
        it.call(3, bytes, null, length) // IMFMediaBuffer::Lock
        try {
            check(length.value in 0..16_777_216) { "音频样本长度异常" }
            bytes.value.getByteArray(0, length.value)
        } finally {
            it.call(4) // IMFMediaBuffer::Unlock
        }
    }
}

/** Synchronous reader. All calls including COM/MF startup and shutdown stay on the audio thread. */
internal class WindowsAudioDecoder private constructor(
    private val mf: MfPlatform,
    private val source: ComRef,
    override val format: AudioFormat,
    override val durationMs: Long,
) : WindowsAudioSource {
    private var seekTicks = 0L
    private var eof = false

    override fun seek(positionMs: Long) {
        val ticks = Math.multiplyExact(positionMs, TICKS_PER_MS)
        Memory(24).use {
            it.clear()
            it.setShort(0, 20) // VT_I8
            it.setLong(8, ticks)
            source.call(8, GUID(), it) // IMFSourceReader::SetCurrentPosition, GUID_NULL
        }
        seekTicks = ticks
        eof = false
    }

    override fun read(): ByteArray? {
        if (eof) return null
        val sample = PointerByReference()
        val flags = IntByReference()
        val timestamp = LongByReference()
        source.call(9, MF_SOURCE_READER_FIRST_AUDIO_STREAM, 0, null, flags, timestamp, sample) // ReadSample
        val status = flags.value
        return sample.value?.let(::ComRef).use {
            check(status and MF_SOURCE_READERF_ERROR == 0) { "读取音频失败" }
            if (status and MF_SOURCE_READERF_CURRENTMEDIATYPECHANGED != 0) {
                check(format.matches(source.currentFormat())) { "播放中音频格式发生变化" }
            }
            eof = status and MF_SOURCE_READERF_ENDOFSTREAM != 0
            if (it == null) return if (eof) null else byteArrayOf()
            val data = it.copyPcm()
            check(data.size % format.frameSize == 0) { "音频样本不完整" }
            // A compressed source may seek to a preceding keyframe. Discard its pre-roll.
            val frames = ((seekTicks - timestamp.value) * format.sampleRate.toLong() / 10_000_000L)
            if (frames <= 0L) return data
            if (frames >= data.size / format.frameSize) return byteArrayOf()
            data.copyOfRange(frames.toInt() * format.frameSize, data.size)
        }
    }

    override fun close() {
        source.close()
        mf.MFShutdown()
        Ole32.INSTANCE.CoUninitialize()
    }

    companion object {
        fun open(path: String): WindowsAudioDecoder {
            check(Platform.isWindows()) { "播放需要 Windows 媒体组件" }
            require(File(path).isAbsolute && File(path).isFile) { "本地音频文件不存在" }
            val mf = Native.load("mfplat", MfPlatform::class.java)
            val reader = Native.load("mfreadwrite", MfReadWrite::class.java)
            checkResult(Ole32.INSTANCE.CoInitializeEx(null, Ole32.COINIT_MULTITHREADED).toInt())
            var started = false
            var source: ComRef? = null
            var opened = false
            try {
                checkResult(mf.MFStartup(MF_VERSION, 0))
                started = true
                val ref = PointerByReference()
                checkResult(reader.MFCreateSourceReaderFromURL(WString(path), null, ref))
                source = ComRef(ref.value)
                val decoder = WindowsAudioDecoder(mf, source, source.configureAudio(mf), source.duration())
                opened = true
                return decoder
            } finally {
                if (!opened) {
                    source?.close()
                    if (started) mf.MFShutdown()
                    Ole32.INSTANCE.CoUninitialize()
                }
            }
        }
    }
}
