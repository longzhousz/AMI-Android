package com.longzhousz.ami

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ListeningQuestionTest {
    @Test
    fun recogniseActualQuestionsAndNeverTurnPlaybackCountsIntoSongs() {
        val examples =
            mapOf(
                "这周听了多久？" to ListeningQuestion(ListeningSpan.WEEK, ListeningTopic.SUMMARY),
                "我这个月一共听了多少首歌" to ListeningQuestion(ListeningSpan.MONTH, ListeningTopic.SUMMARY),
                "今年听了多长时间" to ListeningQuestion(ListeningSpan.YEAR, ListeningTopic.SUMMARY),
                "帮我看看上周的聆听统计" to ListeningQuestion(ListeningSpan.LAST_WEEK, ListeningTopic.SUMMARY),
                "请问昨天我听了几首歌？" to ListeningQuestion(ListeningSpan.YESTERDAY, ListeningTopic.SUMMARY),
                "今天听了几次" to ListeningQuestion(ListeningSpan.TODAY, ListeningTopic.COUNTS),
                "最近七天播放次数" to ListeningQuestion(ListeningSpan.DAYS_7, ListeningTopic.COUNTS),
                "听歌高峰时段" to ListeningQuestion(ListeningSpan.DAYS_7, ListeningTopic.HABITS),
                "这周哪天听得最多" to ListeningQuestion(ListeningSpan.WEEK, ListeningTopic.HABITS),
                "过去30天几点听歌最多" to ListeningQuestion(ListeningSpan.DAYS_30, ListeningTopic.HABITS),
                "本月新听了哪些歌" to ListeningQuestion(ListeningSpan.MONTH, ListeningTopic.DISCOVERIES),
                "上个月听了多少首新歌" to ListeningQuestion(ListeningSpan.LAST_MONTH, ListeningTopic.DISCOVERIES),
                "本周比上周听得多吗？" to ListeningQuestion(ListeningSpan.WEEK, ListeningTopic.COMPARISON),
                "今天和昨天相比" to ListeningQuestion(ListeningSpan.TODAY, ListeningTopic.COMPARISON),
                "最近最常听谁" to ListeningQuestion(ListeningSpan.DAYS_7, ListeningTopic.ARTISTS),
                "我去年听得最多的艺人是谁" to ListeningQuestion(ListeningSpan.LAST_YEAR, ListeningTopic.ARTISTS),
                "最近一个月我最常听的专辑" to ListeningQuestion(ListeningSpan.DAYS_30, ListeningTopic.ALBUMS),
                "本月听得最久的前５首歌" to ListeningQuestion(ListeningSpan.MONTH, ListeningTopic.SONGS, 5),
                "上周我最常听的前两位歌手" to ListeningQuestion(ListeningSpan.LAST_WEEK, ListeningTopic.ARTISTS, 2),
                "这周哪一首歌听得最多" to ListeningQuestion(ListeningSpan.WEEK, ListeningTopic.SONGS),
            )
        assertEquals(examples, examples.keys.associateWith { parseListeningQuestion(it) })
    }

    @Test
    fun conversationalListsAndDistinctCountsPreserveTheRequestedUnit() {
        val examples =
            mapOf(
                "本周听了多少首不同的歌" to ListeningQuestion(ListeningSpan.WEEK, ListeningTopic.SUMMARY),
                "过去30天听过多少张不重复的专辑" to ListeningQuestion(ListeningSpan.DAYS_30, ListeningTopic.SUMMARY),
                "最近一周我最常听的歌曲有哪些" to ListeningQuestion(ListeningSpan.DAYS_7, ListeningTopic.SONGS),
                "这周最常听的歌手都有谁" to ListeningQuestion(ListeningSpan.WEEK, ListeningTopic.ARTISTS),
                "听得最多的五首歌" to ListeningQuestion(ListeningSpan.DAYS_7, ListeningTopic.SONGS, 5),
                "我这个月听得最多的三个歌手" to ListeningQuestion(ListeningSpan.MONTH, ListeningTopic.ARTISTS),
                "我听歌最多的是哪一天" to ListeningQuestion(ListeningSpan.DAYS_7, ListeningTopic.HABITS),
                "上周的新歌有几首" to ListeningQuestion(ListeningSpan.LAST_WEEK, ListeningTopic.DISCOVERIES),
                "我最近一周都在听什么歌" to ListeningQuestion(ListeningSpan.DAYS_7, ListeningTopic.SONGS),
                "今年听得最多的艺人有哪些" to ListeningQuestion(ListeningSpan.YEAR, ListeningTopic.ARTISTS),
                "我最近常听的前5首歌有哪些" to ListeningQuestion(ListeningSpan.DAYS_7, ListeningTopic.SONGS, 5),
            )
        for ((text, expected) in examples) assertEquals(expected, parseListeningQuestion(text), text)
        for (text in listOf("现在在听什么歌", "在听什么歌", "都在听什么歌", "我最常听的三首专辑", "最近听的五首歌", "播放这周最常听的三首歌", "这周最常听的六首歌")) {
            assertNull(parseListeningQuestion(text), text)
        }
    }

    @Test
    fun inheritOnlyThePeriodOrMetricThatWasLeftOut() {
        val previous = ListeningQuestion(ListeningSpan.MONTH, ListeningTopic.ALBUMS, 4)
        assertEquals(previous.copy(span = ListeningSpan.LAST_MONTH), parseListeningQuestion("那上个月呢？", previous))
        assertEquals(ListeningQuestion(ListeningSpan.MONTH, ListeningTopic.ARTISTS), parseListeningQuestion("按歌手看", previous))
        assertEquals(ListeningQuestion(ListeningSpan.MONTH, ListeningTopic.SONGS), parseListeningQuestion("我听得最多的是哪首歌？", previous))
        assertEquals(ListeningQuestion(ListeningSpan.MONTH, ListeningTopic.COMPARISON), parseListeningQuestion("和上期比", previous))
        assertEquals(ListeningQuestion(ListeningSpan.WEEK, ListeningTopic.HABITS), parseListeningQuestion("本周的听歌习惯", previous))
        for (question in listOf("上个月呢", "按歌手看", "和上期比", "专辑", "总时长")) {
            assertNull(parseListeningQuestion(question), question)
        }
    }

    @Test
    fun everyOfferedFollowUpHasAValidTargetWithoutOverwritingTheSpan() {
        for (span in ListeningSpan.entries) {
            for (topic in ListeningTopic.entries) {
                val previous = ListeningQuestion(span, topic)
                val commands = previous.followUps
                val responses = commands.map { checkNotNull(parseListeningQuestion(it, previous)) { "$previous $it" } }
                assertEquals(commands.size, responses.distinct().size)
                assertEquals(topic, responses.first().topic)
                for (followUp in responses.drop(1)) assertEquals(previous.span, followUp.span)
            }
        }
    }

    @Test
    fun keepNavigationEditingAndCompoundQuestionsInTheirOwnFlows() {
        val previous = ListeningQuestion(ListeningSpan.MONTH, ListeningTopic.ALBUMS)
        for (input in listOf(
            "打开我的聆听",
            "查看本周聆听",
            "隐藏听歌记录",
            "删除本周听歌记录",
            "清空聆听数据",
            "听歌报告放在首页",
            "播放今天听得最多的歌",
            "把我最近最常听的歌做成歌单",
            "最近七天给我推荐三首歌",
            "今天比上个月听得久吗",
            "播放《今天》",
            "本月听歌时长和去年比",
            "本周最常听的前80首歌",
            "最近最常听的前三位专辑",
            "我听晚风听了多久",
            "上个月和上上个月的所有歌",
            "来一首歌",
            "我还要多久到家",
            "我最近有点累",
            "前两首",
        )) {
            assertNull(parseListeningQuestion(input, previous), input)
        }
    }
}
