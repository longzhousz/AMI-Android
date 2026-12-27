package com.longzhousz.ami

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class CommandNumberTest {
    @Test
    fun spokenOrdinalsAndFullWidthDigitsShareTheSameLimits() {
        val examples =
            mapOf(
                "零" to 0,
                "０" to 0,
                "十" to 10,
                "十二" to 12,
                "1２3" to 123,
                "两百零六" to 206,
                "二千〇二十四" to 2024,
                "一万" to 10_000,
                "一万二千" to 12_000,
                "十万零一" to 100_001,
                "九十九万零二十" to 990_020,
                "九百九十九万九千九百九十九" to 9_999_999,
                "９９９９９９９" to 9_999_999,
            )
        for ((input, number) in examples) {
            assertEquals(number, commandNumber(input), input)
            if (number > 0) assertEquals(PlaybackShortcut.Select(number, "jump"), parsePlaybackShortcut("播放队列第${input}首"), input)
        }
    }

    @Test
    fun invalidOrAmbiguousDescriptionsDoNotPickAnything() {
        for (input in listOf("", "+1", "-2", "十十", "二三", "两百三", "一万二", "一万万", "零三", "一千二十", "一百零二十", "千五", "一万零", "1百", "一千万", "10000000")) {
            assertNull(commandNumber(input), input)
            assertNull(parsePlaybackShortcut("移除队列第${input}首"), input)
        }
        for (input in listOf("移除队列第零首", "先别移除队列第一百首", "移除队列第１２首？", "播放队列第一百首然后暂停", "快退十万秒", "跳到１：６０")) {
            assertNull(parsePlaybackShortcut(input), input)
        }
    }

    @Test
    fun spokenSeekDistinguishesAnAbsolutePositionFromADistance() {
        for (request in listOf("跳到一分二十五秒", "定位到８５秒", "快进到 1 分钟 25 秒钟")) {
            assertEquals(PlaybackShortcut.Control("seek", positionMs = 85_000), parsePlaybackShortcut(request), request)
        }
        assertEquals(PlaybackShortcut.Control("seek", positionMs = 65_000), parsePlaybackShortcut("跳到一分零五秒"))
        assertEquals(PlaybackShortcut.Control("seek", positionMs = 0), parsePlaybackShortcut("定位到零秒"))
        assertEquals(PlaybackShortcut.Control("seek_relative", offsetMs = -90_000), parsePlaybackShortcut("后退一分半"))
        assertEquals(PlaybackShortcut.Control("seek_relative", offsetMs = 102_000), parsePlaybackShortcut("前进１分四十二秒"))
        for (request in listOf("跳到两分六十秒", "后退一分零十秒", "前进零秒", "跳到两分三", "跳到两分半秒", "跳到两分半？", "先别跳到两分半", "快进一分半然后播放", "跳到第3首")) {
            assertNull(parsePlaybackShortcut(request), request)
        }
    }

    @Test
    fun numericFieldsNeverRewriteTheTextBeingSearched() {
        val phrase = "一万二与１２３"
        assertEquals(PlaybackShortcut.Queue(phrase), parsePlaybackShortcut("队列找「$phrase」"))
        assertEquals(PlaybackShortcut.Lyric(phrase, 102), parsePlaybackShortcut("跳到第一百零二处歌词「$phrase」"))
        assertEquals(PlaybackShortcut.Control("seek_relative", offsetMs = 102_000), parsePlaybackShortcut("快进一百零二秒"))
        assertEquals(PlaybackShortcut.Control("seek", positionMs = 124_000), parsePlaybackShortcut("跳到２：０４"))
        val page = DisplayedQueue("queue", listOf(QueueReplyTrack(150, phrase, false)))
        assertEquals(PlaybackShortcut.Pick(page, 150), parsePlaybackShortcut("第一百五十首", page))
        assertNull(parsePlaybackShortcut("第一百五十首"))
    }
}
