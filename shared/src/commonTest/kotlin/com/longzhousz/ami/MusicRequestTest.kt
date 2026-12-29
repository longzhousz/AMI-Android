package com.longzhousz.ami

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MusicRequestTest {
    @Test
    fun sourceAndCountAreIndependentOfTheLiteralQuery() {
        val examples =
            mapOf(
                "搜专辑远行" to MusicLookup("远行", album = true),
                "搜歌曲 冬日" to MusicLookup("冬日"),
                "搜晚风" to MusicLookup("晚风"),
                "帮我搜一搜北岸的《三首诗》" to MusicLookup("北岸 三首诗"),
                "请你帮我在本地曲库里搜一下《第一天》" to MusicLookup("第一天", MusicSource.LOCAL),
                "搜本地的「第３首」" to MusicLookup("第３首", MusicSource.LOCAL),
                "从网易云音乐找三首 晚风" to MusicLookup("晚风", MusicSource.NETEASE, limit = 3),
                "在网易云上找专辑 《落日》" to MusicLookup("落日", MusicSource.NETEASE, album = true),
                "搜索 QQ 音乐 专辑：夜航" to MusicLookup("夜航", MusicSource.QQ_MUSIC, album = true),
                "请在本地查找 两张 专辑 “风吹过的夏天”" to MusicLookup("风吹过的夏天", MusicSource.LOCAL, album = true, limit = 2),
                "在本地找《不要说话》，不要播放" to MusicLookup("不要说话", MusicSource.LOCAL),
                "搜一下《队列里的风》，先看看" to MusicLookup("队列里的风"),
                "搜索 １０首 第一天！" to MusicLookup("第一天", limit = 10),
                "please search for Moon １２" to MusicLookup("Moon １２"),
                "search my local library for Moon" to MusicLookup("Moon", MusicSource.LOCAL),
                "find Moon on NetEase Cloud Music" to MusicLookup("Moon", MusicSource.NETEASE),
                "find \"Don't Stop\"" to MusicLookup("Don't Stop"),
            )
        for ((input, expected) in examples) {
            assertEquals(expected, parseMusicLookup(input), input)
            assertTrue(requestsReadOnlyPreview(input), input)
            assertNull(explicitNamedTrackRequest(input), input)
            assertNull(explicitOnlineTrackNumber(input), input)
        }
    }

    @Test
    fun refuseUnclearQueriesRatherThanUploadingTheWholeInstructionAsSearchTerms() {
        for (input in listOf(
            "搜",
            "搜索",
            "查找",
            "搜索本地",
            "搜...",
            "搜歌单 通勤",
            "找歌手 北岸",
            "搜歌词 春风",
            "搜两首专辑《远行》",
            "搜一张单曲 春风",
            "搜我的本地音乐",
            "find my favorites",
            "find Moon and play track one",
            "搜《》",
            "查找《晚风」",
            "搜《晚风》《夏天》",
            "搜《歌》别播放",
            "帮我在网易云找三个《晴天》的现场版，先给我看看",
            "找一下适合写作的音乐",
            "先搜北岸再播放",
            "帮我在本地查找网易云的月亮",
            "在本地搜十一首歌",
            "找零首 月光",
            "找第３首",
            "找歌单「通勤」",
            "搜索队列里的歌",
            "歌词里搜风",
            "在队列里找下雨",
            "查找歌词 北岸",
            "找我的听歌记录",
            "找不到设置入口",
            "search for Northern Light then play the second result",
            "search for lyrics",
            "Look up the page.",
            "find my account",
            "查找页面按钮",
            "搜索本地文件夹",
            "搜" + "风".repeat(101),
        )) {
            assertNull(parseMusicLookup(input), input)
        }
    }

    @Test
    fun shortRepliesStayDistinctFromLiteralTitlesAndOtherLists() {
        for (input in listOf("第二首", "就选第二首吧", "请帮我播放第２首歌", "播放搜索结果里的第二首", "播放刚才的第二个", "play the second track", "play ２nd result")) {
            assertEquals(2, explicitOnlineTrackNumber(input), input)
            assertNull(explicitNamedTrackRequest(input), input)
            assertNull(parseMusicLookup(input), input)
        }
        for (input in listOf("播放上一批结果里的第二首", "播放上次第二首", "播放队列第二首", "播放第0首", "播放第一百二首", "第一首和第二首", "播放第二首？", "播放第二首吗", "先别播第二首", "play the second song?", "play second song in my queue")) {
            assertNull(explicitOnlineTrackNumber(input), input)
            assertNull(explicitNamedTrackRequest(input), input)
        }
        assertNull(explicitOnlineTrackNumber("２"))
        assertEquals(2, displayedTrackNumber("２"))
        assertEquals(2, displayedTrackNumber("二"))
        assertNull(displayedTrackNumber("0"))
        assertEquals("第一天", explicitNamedTrackRequest("播放第一天")?.title)
        assertEquals("第２首", explicitNamedTrackRequest("播放「第２首」")?.title)
        assertEquals("北岸", explicitNamedTrackRequest("在本地播放北岸的《晚风》")?.artist)
        assertEquals(MusicSource.LOCAL, explicitNamedTrackRequest("播放本地的《晚风》")?.source)
        assertEquals(MusicSource.NETEASE, explicitNamedTrackRequest("用网易云播放《晚风》")?.source)
        assertEquals(MusicSource.QQ_MUSIC, explicitNamedTrackRequest("从 QQ音乐 播放《晚风》")?.source)
        assertNull(explicitNamedTrackRequest("在本地播放网易云的《晚风》"))
        assertEquals(NamedTrackRequest("Moon", "North", MusicSource.LOCAL), explicitNamedTrackRequest("play Moon by North from my local library"))
    }

    @Test
    fun onlyAnExplicitSourceConstrainsTheSearchEvenWhenTheRestNeedsMoreThanAKeyword() {
        assertEquals(MusicLookup("清晨", MusicSource.LOCAL), parseMusicLookup("只在本地搜《清晨》"))
        assertEquals(MusicLookup("夜航", MusicSource.NETEASE), parseMusicLookup("仅在网易云查找《夜航》"))
        assertEquals(MusicSource.LOCAL, explicitNamedTrackRequest("只用本地播放《清晨》")?.source)
        for (request in listOf("请帮我在本地曲库找几首适合晨跑的歌", "只在本地找适合清晨的歌", "搜本地的《夜航》，然后按歌手排序", "在本地播放适合傍晚的音乐", "search only my local library for a song and then play it", "find music for studying in my local library.")) {
            assertEquals(MusicSource.LOCAL, requestedSearchSource(request), request)
        }
        assertEquals(MusicSource.QQ_MUSIC, requestedSearchSource("请在QQ音乐搜适合跑步的歌"))
        assertEquals(MusicSource.NETEASE, requestedSearchSource("从网易云找几首适合跑步的歌"))
        for (request in listOf("搜《本地音乐》", "播放《网易云》", "搜索「QQ音乐」", "看一下我有几首本地歌", "find \"somewhere on netease\"")) {
            assertNull(requestedSearchSource(request), request)
        }
    }

    @Test
    fun trailingSourceIsPartOfTheInstructionUnlessItIsInsideAQuotedTitle() {
        val local = MusicLookup("晚风", MusicSource.LOCAL)
        for (input in listOf("搜索晚风 仅限本地", "搜晚风 仅限本地.", "搜索晚风，不要联网，只查本地", "找一下 晚风，只在本地找", "搜索《晚风》，只查本地", "搜晚风只用本地", "在本地搜晚风，只在本地曲库里找", "搜晚风，不要联网", "请不要联网，搜《晚风》", "只搜本地的晚风，禁止联网")) {
            assertEquals(local, parseMusicLookup(input), input)
            assertEquals(MusicSource.LOCAL, requestedSearchSource(input), input)
        }
        assertEquals(MusicSource.LOCAL, explicitNamedTrackRequest("播放《晚风》，只用本地")?.source)
        assertEquals(MusicLookup("晚风", MusicSource.NETEASE), parseMusicLookup("找一下《晚风》 仅限网易云音乐"))
        assertEquals(MusicLookup("晚风", MusicSource.QQ_MUSIC), parseMusicLookup("搜索 晚风，只在QQ音乐上找"))
        assertEquals(MusicSource.LOCAL, requestedSearchSource("搜索适合散步的歌，只查本地。"))
        for (literal in listOf("仅限网易云", "晚风，仅限本地", "不要联网", "只在本地")) {
            val input = "搜《$literal》"
            assertEquals(MusicLookup(literal), parseMusicLookup(input))
            assertNull(requestedSearchSource(input))
            assertFalse(musicSearchNeedsClarification(input))
        }
        assertEquals(MusicLookup("晚风本地版"), parseMusicLookup("搜晚风本地版"))
    }

    @Test
    fun spacingAndRepeatedSourceHintsDoNotChangeTheQueryOrHideAConflict() {
        val padding = " ".repeat(32)
        assertEquals(MusicLookup("Moon", MusicSource.LOCAL), parseMusicLookup("find Moon${padding}in my local library"))
        assertEquals(MusicLookup("晚风", MusicSource.LOCAL), parseMusicLookup("搜晚风，只用本地，只查本地，不要联网"))
        assertEquals(MusicLookup("只用本地的歌", MusicSource.NETEASE), parseMusicLookup("搜《只用本地的歌》仅限网易云"))
        val gap = " ".repeat(3000)
        assertNull(requestedSearchSource("搜晚风${gap}完整版"))
        assertEquals(MusicSource.LOCAL, requestedSearchSource("find a song${gap}on my local library"))
        val repeat = "只查本地".repeat(800)
        assertTrue(musicSearchNeedsClarification("在网易云搜晚风$repeat"))
        assertEquals(MusicSource.LOCAL, requestedSearchSource("搜晚风$repeat"))
        assertNull(requestedSearchSource("搜《晚风$repeat》"))
    }

    @Test
    fun offlineInstructionsStillApplyInsideLongerUnquotedRequests() {
        for (input in listOf("搜晚风别联网谢谢", "播放晚风，别联网，先给我看看", "搜《晚风》，不要联网，只要无损", "先不要联网，再帮我查歌")) {
            assertNull(parseMusicLookup(input), input)
            assertNull(explicitNamedTrackRequest(input), input)
            assertTrue(musicSearchNeedsClarification(input), input)
        }
        assertEquals(MusicLookup("晚风", MusicSource.LOCAL), parseMusicLookup("请不要联网帮我搜《晚风》"))
        assertFalse(musicSearchNeedsClarification("搜索《不要联网》「别联网」的两个版本"))
    }

    @Test
    fun conflictingOrUnresolvedOfflineSearchesCannotBeDelegated() {
        for (input in listOf("在网易云搜晚风，仅限本地", "在本地播放《晚风》，只用网易云", "搜网易云的晚风，不要联网", "请不要联网，在网易云搜晚风", "搜晚风 仅限本地 只用网易云", "搜晚风，不要联网，只查网易云", "找几首适合通勤的歌，不要联网", "不要联网，搜适合散步的音乐")) {
            assertNull(parseMusicLookup(input), input)
            assertNull(explicitNamedTrackRequest(input), input)
            assertTrue(musicSearchNeedsClarification(input), input)
        }
        assertFalse(musicSearchNeedsClarification("只在本地找适合通勤的歌"))
        assertFalse(musicSearchNeedsClarification("解释什么是本地和网易云"))
    }

    @Test
    fun aQuotedTitleCanContainAControlVerbButTheRestOfTheRequestCannot() {
        assertEquals("不要播放", explicitNamedTrackRequest("播放《不要播放》")?.title)
        assertEquals(NamedTrackRequest("只看看", "北岸", MusicSource.LOCAL), explicitNamedTrackRequest("在本地播放北岸的《只看看》"))
        assertEquals(NamedTrackRequest("Don't Play", "North", null), explicitNamedTrackRequest("""play "Don't Play" by North"""))
        assertEquals(NamedTrackRequest("By and By Me", "North", null), explicitNamedTrackRequest("""play "By and By Me" by North"""))
        assertEquals("Day by Day", explicitNamedTrackRequest("play \"Day by Day\"")?.title)
        for (input in listOf("播放晚风先看看", "播放《晚风》，不要播放", "播放先看看的《回声》", "播放《只看看」", "播放《只看看》然后暂停", "play Moon without playing", "play Moon by preview only", """play "Moon" by North, don't play""")) {
            assertNull(explicitNamedTrackRequest(input), input)
        }
    }

    @Test
    fun privateTextIsNotForwardedAsAMusicQueryEvenInsideQuotes() {
        for (input in listOf(
            "在网易云搜《D:\\\\private\\\\song.wav》",
            "播放《/storage/emulated/0/Music/Song》",
            "search file:///home/me",
            "搜《/tmp/private/sound.wav》",
            "找歌《~/Library/Media/fixture》",
            "play ../Personal/audio",
            "search /private/voice",
            "搜《密钥：占位符》",
            "find https://example.invalid/me",
            "播放 sk-not-a-real-key-1234",
            "play token=fake",
            "找歌 第一行\n第二行",
        )) {
            assertTrue(containsPrivateMusicTerms(input), input)
            assertNull(parseMusicLookup(input), input)
            assertNull(explicitNamedTrackRequest(input), input)
        }
        assertFalse(containsPrivateMusicTerms("播放《夜的第七章》"))
        assertFalse(containsPrivateMusicTerms("如何打开 https://example.invalid"))
    }

    @Test
    fun pastedDeviceLocationsStayPrivateWithoutMistakingArtistNamesForPaths() {
        for (input in listOf("解释 content://fixture/12", "这个 file:///tmp/demo 是什么意思", "打开D:\\My Music\\demo", "~/Documents/private", "《/sdcard/Download/Track》", "路径 /Users/name/secret", "试听 /mnt/abc/track", "\\\\pc\\music\\track")) {
            assertTrue(containsDevicePath(input), input)
            assertFalse(safeMusicText(input), input)
        }
        for (input in listOf("解释 AC/DC 这个名字", "曲名 A/B", "4/4 拍", "音乐节 12/30", "听听 Funk / Soul")) {
            assertFalse(containsDevicePath(input), input)
            assertTrue(safeMusicText(input), input)
        }
        assertFalse(containsDevicePath("查看 https://example.invalid/guide"))
        assertFalse(safeMusicText("查看 https://example.invalid/guide"))
    }

    @Test
    fun privateValuesAreBlockedRegardlessOfWhichChatModeWillHandleThem() {
        for (text in listOf(
            "我想用这个 API Key: abc",
            "密钥：占位",
            "Authorization=abc",
            "Cookie: MUSIC_U=123",
            """{"token": "placeholder"}""",
            "Bearer abcdefghijklmnop",
            "AI 选歌 sk-not-a-real-key",
        )) {
            assertTrue(containsCredential(text), text)
            assertFalse(safeMusicText(text), text)
        }
        for (text in listOf("怎么设置 API Key？", "我想改密码", "歌曲名叫 Cookie", "token 是什么意思")) {
            assertFalse(containsCredential(text), text)
        }
    }

    @Test
    fun previewInstructionsAreReadOnlyEvenIfTheModelWouldPlaySomething() {
        for (input in listOf("在本地找《歌》", "帮我搜晚风", "给我几个版本，先别播", "别动队列", "不要自动播放", "只预览", "preview only", "don't play anything")) {
            assertTrue(requestsReadOnlyPreview(input), input)
        }
        assertFalse(requestsReadOnlyPreview("先把队列里的晚风排到下一首"))
    }
}
