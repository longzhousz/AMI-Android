package com.longzhousz.ami

/** Relative windows are resolved once against the local date at the start of each request. */
enum class ListeningSpan(
    val label: String,
    vararg val names: String,
) {
    TODAY("今天", "今日"),
    YESTERDAY("昨天", "昨日"),
    WEEK("本周", "这周", "这个星期", "本星期", "这个礼拜", "这星期"),
    LAST_WEEK("上周", "上个星期", "上星期", "上个礼拜"),
    MONTH("本月", "这月", "这个月"),
    LAST_MONTH("上月", "上个月"),
    YEAR("今年", "本年"),
    LAST_YEAR("去年", "上年"),
    DAYS_7("近七天", "近7天", "最近7天", "最近七天", "过去七天", "过去7天", "最近一周", "近一周", "过去一周", "最近"),
    DAYS_30("近三十天", "近30天", "最近30天", "最近三十天", "过去三十天", "过去30天", "最近一个月", "近一个月", "过去一个月"),
}

enum class ListeningTopic(
    val label: String,
) {
    SUMMARY("聆听小结"),
    SONGS("常听歌曲"),
    ARTISTS("常听艺人"),
    ALBUMS("常听专辑"),
    DISCOVERIES("初听歌曲"),
    HABITS("听歌习惯"),
    COMPARISON("与上期比较"),
    COUNTS("播放次数"),
}

data class ListeningQuestion(
    val span: ListeningSpan,
    val topic: ListeningTopic,
    val limit: Int = 3,
) {
    init {
        require(limit in 1..5)
    }
}

private val spanNames =
    ListeningSpan.entries
        .flatMap { span -> (span.names.toList() + span.label).map { it to span } }
        .sortedByDescending { it.first.length }

private val questionPrefix = Regex("""^(?:那么|那)?(?:请[你问]?|麻烦你?)?(?:帮我|给我)?(?:看一下|看看|查一下|查查|总结一下|总结|统计一下|统计|告诉我)?(?:我(?:的)?)?""")
private val questionEnd = Regex("""(?:呢|吧|吗|如何|怎么样)?[?？。！!]*$""")
private val listeningDuration =
    Regex(
        """(?:(?:一共|共|总共|累计)?(?:听歌|听音乐|听)(?:了|过)?(?:多少(?:时间|小时|分钟|首|天|位|个|张)|几(?:个?小时|分钟|首|天|位|个|张)|多长时间|多久)(?:(?:不同|不重复)?的)?(?:歌曲?|音乐|艺人|歌手|专辑)?)""" +
            """|(?:听歌|聆听)(?:记录|统计|报告|小结|总结|总?时长|时间|概况|情况|数据)|(?:总|累计)听歌时长""",
    )
private val listeningRanking =
    Regex(
        """(?:(?:最常听|最爱听|听[得的]?最(?:多|久|频繁)|常听)(?:的)?""" +
            """(?:是)?(?:哪(?:些|一?[首位张个])|什么)?(歌手|艺人|音乐人|歌(?:曲)?|专辑|谁)(?:是(?:哪(?:一?[首位个张]|些)|谁|什么)|都?有(?:哪些|谁))?""" +
            """|(哪(?:些|一?[首位张个])(?:歌手|艺人|音乐人|歌(?:曲)?|专辑)|谁)(?:的歌)?(?:我)?(?:听得?最(?:多|久)|最常听))""",
    )
private val recentSongs = Regex("""都?(?:在听|听过|听了)(?:什么|哪些|哪几首)歌曲?""")
private val rankingLimit = Regex("""(?:前|的)([1-5１-５一二两三四五])(首|位|张|个)""")
private val recentDiscovery = Regex("""(?:新听(?:了|到|过)?|新发现(?:了)?|(?:第一次|首次)听(?:了|到|过)?)(?:的|哪些|几首|多少首|哪几首)?(?:新)?歌曲?|(?:听了|听过)(?:多少|几)首新歌|新歌有(?:多少|几)首|初听歌曲""")
private val habits =
    Regex(
        """(?:一般|通常)?(?:几点|什么时候|哪个时段|哪个小时)(?:听歌|听音乐|听)(?:听?[得的])?(?:最多|最久)?|哪(?:天|一天)(?:我)?听(?:歌)?(?:得|的)?(?:最多|最久)""" +
            """|听歌最(?:多|久)的是哪一?天|(?:听歌|聆听)(?:习惯|高峰|时段|高峰时段|规律)|(?:最长)?连续听(?:了)?(?:多少|几)天(?:歌)?|听歌最长连续天数""",
    )
private val playbackCounts = Regex("""(?:播放|听)(?:了|过)?(?:多少|几)次(?:歌|音乐)?|(?:歌曲?|音乐)?播放次数""")
private val compare = Regex("""(?:和|跟|比|与)(?:昨天|上周|上个月|上月|去年|上期|上一期)(?:相比|比|比较|对比)?(?:听(?:歌)?(?:得|的)?(?:多|少)了?|多听了多久|少听了多久|听了多久)?""")
private val followUpTopics =
    mapOf(
        "按歌曲看" to ListeningTopic.SONGS,
        "歌曲" to ListeningTopic.SONGS,
        "歌曲榜" to ListeningTopic.SONGS,
        "按艺人看" to ListeningTopic.ARTISTS,
        "按歌手看" to ListeningTopic.ARTISTS,
        "歌手" to ListeningTopic.ARTISTS,
        "艺人" to ListeningTopic.ARTISTS,
        "艺人榜" to ListeningTopic.ARTISTS,
        "按专辑看" to ListeningTopic.ALBUMS,
        "专辑" to ListeningTopic.ALBUMS,
        "专辑榜" to ListeningTopic.ALBUMS,
        "看初听" to ListeningTopic.DISCOVERIES,
        "初听" to ListeningTopic.DISCOVERIES,
        "新歌" to ListeningTopic.DISCOVERIES,
        "看时段" to ListeningTopic.HABITS,
        "高峰时段" to ListeningTopic.HABITS,
        "看概览" to ListeningTopic.SUMMARY,
        "总时长" to ListeningTopic.SUMMARY,
        "概览" to ListeningTopic.SUMMARY,
        "和上期比" to ListeningTopic.COMPARISON,
        "比上期" to ListeningTopic.COMPARISON,
    )

private fun rankTopic(value: String): ListeningTopic {
    val who = value.removePrefix("哪")
    return when {
        "专辑" in who -> ListeningTopic.ALBUMS
        who.endsWith("歌") || who.endsWith("歌曲") -> ListeningTopic.SONGS
        else -> ListeningTopic.ARTISTS
    }
}

private fun topic(value: String): ListeningTopic? =
    when {
        listeningDuration.matches(value) -> ListeningTopic.SUMMARY
        recentDiscovery.matches(value) -> ListeningTopic.DISCOVERIES
        habits.matches(value) -> ListeningTopic.HABITS
        playbackCounts.matches(value) -> ListeningTopic.COUNTS
        else -> listeningRanking.matchEntire(value)?.let { rankTopic(it.groupValues[1] + it.groupValues[2]) }
    }

private fun ListeningSpan.matchesComparison(value: String): Boolean {
    if (!compare.matches(value)) return false
    return when {
        "昨天" in value -> this == ListeningSpan.TODAY
        "上周" in value -> this == ListeningSpan.WEEK
        "上月" in value || "上个月" in value -> this == ListeningSpan.MONTH
        "去年" in value -> this == ListeningSpan.YEAR
        else -> true
    }
}

private fun ListeningTopic.supportsRank(unit: String): Boolean =
    when (this) {
        ListeningTopic.SONGS, ListeningTopic.DISCOVERIES -> unit == "首"
        ListeningTopic.ARTISTS -> unit == "位" || unit == "个"
        ListeningTopic.ALBUMS -> unit == "张"
        else -> false
    }

/** Match the complete question. Do not swallow navigation, playlist creation or a named song request. */
fun parseListeningQuestion(
    text: String,
    previous: ListeningQuestion? = null,
): ListeningQuestion? {
    if (text.length !in 1..96) return null
    val input = text.filterNot(Char::isWhitespace).replaceFirst(questionPrefix, "").replaceFirst(questionEnd, "")
    val name = spanNames.firstOrNull { input.startsWith(it.first) }
    val value = input.removePrefix(name?.first.orEmpty()).removePrefix("我").removePrefix("的")
    if (value.isEmpty()) return name?.let { previous?.copy(span = it.second) }
    val span = name?.second ?: previous?.span ?: ListeningSpan.DAYS_7
    if (name != null || previous != null) {
        if (span.matchesComparison(value)) return ListeningQuestion(span, ListeningTopic.COMPARISON)
        if (recentSongs.matches(value)) return ListeningQuestion(span, ListeningTopic.SONGS)
    }
    val count = rankingLimit.find(value)
    val requested = count?.let { value.removeRange(it.range) } ?: value
    val topic = topic(requested) ?: followUpTopics[requested]?.takeIf { previous != null } ?: return null
    if (count != null && !topic.supportsRank(count.groupValues[2])) return null
    val limit = count?.groupValues?.get(1)?.let(::commandNumber) ?: 3
    return ListeningQuestion(span, topic, limit)
}

val ListeningQuestion.followUps: List<String>
    get() =
        buildList {
            add(
                when (span) {
                    ListeningSpan.TODAY -> "昨天呢"
                    ListeningSpan.YESTERDAY -> "今天呢"
                    ListeningSpan.WEEK -> "上周呢"
                    ListeningSpan.LAST_WEEK -> "这周呢"
                    ListeningSpan.MONTH -> "上个月呢"
                    ListeningSpan.LAST_MONTH -> "这个月呢"
                    ListeningSpan.YEAR -> "去年呢"
                    ListeningSpan.LAST_YEAR -> "今年呢"
                    ListeningSpan.DAYS_7 -> "近三十天呢"
                    ListeningSpan.DAYS_30 -> "近七天呢"
                },
            )
            addAll(
                when (topic) {
                    ListeningTopic.SUMMARY -> listOf("按歌曲看", "按艺人看", "看时段", "和上期比")
                    ListeningTopic.SONGS -> listOf("按艺人看", "按专辑看", "看初听", "看概览")
                    ListeningTopic.ARTISTS -> listOf("按歌曲看", "按专辑看", "看概览")
                    ListeningTopic.ALBUMS -> listOf("按歌曲看", "按艺人看", "看概览")
                    ListeningTopic.DISCOVERIES -> listOf("按歌曲看", "看时段", "看概览")
                    ListeningTopic.HABITS -> listOf("按歌曲看", "和上期比", "看概览")
                    ListeningTopic.COMPARISON, ListeningTopic.COUNTS -> listOf("按歌曲看", "看时段", "看概览")
                },
            )
        }
