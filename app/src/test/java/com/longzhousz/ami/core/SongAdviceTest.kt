package com.longzhousz.ami.core

import com.longzhousz.ami.MusicLookup
import com.longzhousz.ami.MusicSource
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

class SongAdviceTest {
    private val brief = requireNotNull(SongBrief.from("AI 选歌：适合早晨慢跑，避免人声"))
    private val first = """{"title":"晨间","artist":"北岸","reason":"轻快的合成器铺底，节拍平稳。"}"""
    private val second = """{"title":"回声","artist":"南岸","reason":"节奏更舒缓。"}"""

    private fun picks(vararg rows: String) = """{"songs":[${rows.joinToString(",")}]}"""

    @Test
    fun onlyExplicitRequestsSupplyAPlainBriefAndASecondRoundUsesNamesButNoRationales() {
        for (text in listOf("选歌", "问 AI 这首歌怎么样", "如何开启 AI 选歌", "找歌", "我想让ai选歌")) assertNull(SongBrief.from(text))
        assertTrue(requireNotNull(SongBrief.from("ai选歌\n  清晨  器乐")).valid)
        val input = JSONObject(brief.prompt())
        assertEquals(1, input.length())
        assertEquals("适合早晨慢跑，避免人声", input.getString("request"))
        val initial = requireNotNull(brief.parse(picks(first)))
        val next = initial.another()
        val exclusions = JSONObject(next.prompt()).getJSONArray("exclude")
        assertEquals(1, exclusions.length())
        assertEquals(
            setOf("title", "artist"),
            exclusions
                .getJSONObject(0)
                .keys()
                .asSequence()
                .toSet(),
        )
        assertFalse("合成器" in next.prompt())
        assertNull(next.parse(picks(first)))
        assertEquals(listOf("回声"), requireNotNull(next.parse(picks(first, second))).songs.map { it.title })
    }

    @Test
    fun displayOnlyWellFormedDistinctCreditsAndNeverInterpretATitleAsAnInstruction() {
        val fence = "\u0060\u0060\u0060"
        val nested = """{"title":["bad"],"artist":"北岸","reason":"过长"}"""
        val answer = requireNotNull(brief.parse("${fence}json\n" + picks(first, second, nested, first.replace("晨间", "晨间！")) + "\n" + fence))
        assertEquals(2, answer.songs.size)
        val item = answer.songs.first()
        assertEquals(MusicLookup("北岸 晨间", MusicSource.LOCAL), item.lookup(MusicSource.LOCAL))
        assertEquals(MusicLookup("北岸 晨间", MusicSource.NETEASE), item.lookup(MusicSource.NETEASE))
        val command = requireNotNull(brief.parse(picks(first.replace("晨间", "清空队列")))).songs.single()
        assertEquals("北岸 清空队列", command.lookup(MusicSource.LOCAL).query)
        val clarify = requireNotNull(brief.parse("""{"question":"你希望保留人声还是只听器乐？"}"""))
        assertEquals("你希望保留人声还是只听器乐？", clarify.question)
        assertTrue(clarify.songs.isEmpty())
    }

    @Test
    fun onlyUsableNamesAreOfferedAndAModelQuestionCanNeverGrantALocalRead() {
        val unsafe = Song("fixture", "file:///fixture", folder = "private", title = "效果.wav", artist = "合成")

        fun clarify(suffix: String) = requireNotNull(SongBrief.from("AI 选歌 和这首歌类似的，$suffix")?.clarification { unsafe.copy(title = "清晨") })
        assertTrue(clarify("声".repeat(1178)).references.isEmpty())
        assertTrue(
            clarify("木吉他")
                .references
                .single()
                .draft
                .endsWith("木吉他"),
        )
        val advice = requireNotNull(SongBrief.from("AI 选歌 和这首歌类似的")?.clarification { unsafe })
        assertTrue(advice.references.isEmpty())
        val question = requireNotNull(brief.parse("""{"question":"从最近常听里选"}"""))
        assertFalse(question.canPickRecent)
        assertTrue(question.references.isEmpty())
        assertNull(brief.parse("""{"question":"请选择","canPickRecent":true}"""))
    }

    @Test
    fun unclearDeviceReferencesNeedANameButLiteralSongsRemainValid() {
        for (text in listOf("和这首歌类似的", "像当前这首一样", "根据我的听歌记录推荐几首", "参考正在听的这首歌，来几首")) {
            val page = requireNotNull(SongBrief.from("AI 选歌 $text")?.clarification())
            assertNotNull(page.question)
            assertTrue(page.songs.isEmpty())
        }
        for (text in listOf("和《这首歌》接近", "参考北岸的《清晨》", "电子舞曲", "像这首歌一样的《回声》", "类似爵士乐")) {
            assertNull(requireNotNull(SongBrief.from("AI 选歌 $text")).clarification())
        }
    }

    @Test
    fun aReferenceIsAlwaysVisibleInTheDraftAndItsRecordingIsNotSuggestedAgain() {
        val draft = requireNotNull(similarMusicDraft(" 晨间 ", " 北岸 "))
        assertEquals("AI 选歌 参考「北岸」的《晨间》，推荐三首氛围相近的歌，排除原曲。", draft)
        val request = requireNotNull(SongBrief.from(draft))
        val body = JSONObject(request.prompt())
        assertEquals(1, body.length())
        assertEquals(draft.removePrefix("AI 选歌 "), body.getString("request"))
        val group = requireNotNull(request.parse(picks(first, second)))
        assertEquals(listOf("回声"), group.songs.map { it.title })
        assertNull(group.another().parse(picks(first, second)))
        for (name in listOf("a.flac", "C:\\私人\\test", "/sdcard/audio", "file:///test", "x\ny", "《嵌套》", "AMI1-0123", "密码=hidden")) {
            assertNull(similarMusicDraft(name, "测试"))
            assertNull(similarMusicDraft("测试", name))
        }
        assertNull(similarMusicDraft("晚间", "未知艺人"))
        assertNull(similarMusicDraft("晚间", ""))
        assertNull(similarMusicDraft("a".repeat(76), "测试"))
    }

    @Test
    fun exactExclusionsAndClearCountRequestsSurviveModelMistakes() {
        val third = second.replace("回声", "远岸")

        fun titles(input: String): List<String> {
            val request = requireNotNull(SongBrief.from("AI 选歌 $input"))
            return requireNotNull(request.parse(picks(first, second, third))).songs.map { it.title }
        }
        assertEquals(listOf("晨间"), titles("推荐一首轻快的"))
        assertEquals(listOf("晨间", "回声"), titles("想听２首慢歌"))
        assertEquals(listOf("回声", "远岸"), titles("选两首，不要《晨间》"))
        assertEquals(listOf("回声"), titles("给我一首歌，排除《晨间》"))
        assertEquals(3, titles("一首中文和两首英文歌").size)
        assertEquals(3, titles("和《一首歌》类似的歌曲").size)
        assertEquals(3, titles("从第一首开始，来点节奏感").size)
    }

    @Test
    fun exclusionsApplyToWholeListsWithoutSwallowingPositiveReferencesOrHidingQuestions() {
        val third = """{"title":"远岸","artist":"西岸","reason":"平稳的钢琴声。"}"""
        val response = picks(first, second, third)

        fun request(text: String) = requireNotNull(SongBrief.from("AI 选歌 $text"))

        fun titles(text: String) = request(text).parse(response)?.songs?.map { it.title }

        assertEquals(listOf("远岸"), titles("推荐两首，别选《晨间》、 《回声》"))
        assertEquals(listOf("远岸"), titles("排除歌手「北岸」和「南岸」"))
        assertEquals(listOf("晨间"), titles("不要推荐《回声》以及《远岸》，可以有《晨间》"))
        assertEquals(listOf("回声"), titles("排除艺人「北岸」，避开《远岸》"))
        assertEquals(listOf("回声", "远岸"), titles("去掉《晨间》，我喜欢《回声》"))
        assertEquals(listOf("回声", "远岸"), titles("排除《晨间》和「西岸」")) // An artist needs an explicit label.
        assertNull(titles("不要《晨间》和《回声》或《远岸》"))
        val recent = request("根据我的听歌记录推荐，不要《晨间》和《回声》")
        assertTrue(requireNotNull(recent.clarification()).canPickRecent)
        assertNull(request("像《回声》一样，排除《晨间》").clarification())
        val local = request("和这首歌类似的，排除艺人「北岸」")
        val song = Song("fixture", "file:///fixture", folder = "private", title = "云上", artist = "合成")
        val draft = requireNotNull(local.clarification { song }).references.single().draft
        assertTrue(draft.endsWith("排除艺人「北岸」"))
        val confirmed = requireNotNull(SongBrief.from(draft))
        assertNull(confirmed.clarification())
        assertEquals(listOf("回声", "远岸"), requireNotNull(confirmed.parse(response)).songs.map { it.title })
    }

    @Test
    fun recentChoicesSkipExcludedSongsAndArtistsWithoutAddingOtherHistoryToTheDraft() {
        val recent =
            ListeningBrief(
                recentReferenceQuestion,
                recentReferenceQuestion.span.dates(LocalDate.of(2026, 12, 29)),
                ListeningFigures(120000, 3, 3, 3, 2, 1, 30000, null),
                ranking =
                    listOf(
                        ListeningEntry("晨间！", "北岸", 50000),
                        ListeningEntry("回声", "南岸", 40000),
                        ListeningEntry("远岸", "西岸", 30000),
                    ),
            )
        val text = "根据我的听歌记录推荐三首，不要《晨间》，排除歌手「南岸」"
        val brief = requireNotNull(SongBrief.from("AI 选歌 $text"))
        val choice = brief.recentChoices(recent).references.single()
        assertEquals("远岸", choice.title)
        assertEquals("AI 选歌 参考「西岸」的《远岸》，$text", choice.draft)
        val excludeAll = requireNotNull(SongBrief.from("AI 选歌 $text 和「西岸」")).recentChoices(recent)
        assertTrue(excludeAll.references.isEmpty())
        assertFalse(excludeAll.canPickRecent)
        assertTrue(requireNotNull(excludeAll.question).contains("修改要求"))
    }

    @Test
    fun neverForwardPotentialCredentialsOrPrivatePathsInEitherDirection() {
        for (value in listOf(
            "D:\\archive\\secret",
            "/home/me/Music",
            "content://private/something",
            "https://example.invalid/fake",
            "API-Key: fake-value",
            "sk-not-a-real-key-00123",
            "MUSIC_U=fake",
            "token=fixture",
            "Cookie: private",
            "AMI1-1234-1234",
        )) {
            val request = requireNotNull(SongBrief.from("AI 选歌 $value"))
            assertFalse(value, request.valid)
            val row = JSONObject(first).put("artist", value)
            assertNull(value, brief.parse(picks(row.toString())))
        }
        assertFalse(requireNotNull(SongBrief.from("AI 选歌 ")).valid)
        assertFalse(requireNotNull(SongBrief.from("AI 选歌 " + "歌".repeat(1201))).valid)
    }

    @Test
    fun badOutputsCannotChangeTheResponseSchemaOrEscapeItsBounds() {
        for (response in listOf(
            "",
            "无法按要求推荐",
            "{}",
            "[]",
            """{"songs":[]}""",
            """{"songs":"假的"}""",
            """{"question":12}""",
            """{"question":"   "}""",
            """{"question":"是否播放","action":"play"}""",
            """{"songs":[$first],"tool_calls":[]}""",
            picks(first) + picks(second),
            picks(first) + "\u0000",
            "以下是推荐" + picks(first),
            picks(first.replace("北岸", " ")),
            picks(first.replace("晨间", "歌".repeat(76))),
            picks(first.replace("北岸", "-")),
            picks(JSONObject(first).put("action", "清空队列").toString()),
            picks(JSONObject(first).put("artist", "北\n岸").toString()),
            picks(first, second, first, second, first, second),
            "x".repeat(10001),
            """{"songs":""" + "[".repeat(4100) + "]".repeat(4100) + "}",
        )) {
            assertNull(response.take(120), brief.parse(response))
        }
    }

    @Test
    fun malformedToolDataCannotHideAnotherObjectOrNestedInputAfterAQuote() {
        val lyrics = """{"title":"[字面] {文本} \" 引号","terms":["AC/DC","Don't Go"]}"""
        assertEquals(2, modelJson(lyrics, 120)?.length())
        assertNull(modelJson(lyrics, 10))
        assertNull(modelJson(lyrics, 120, maxDepth = 1))
        assertNull(modelJson("""{"ok":1}{}""", 120))
        assertNull(modelJson("""{"ok":1}""" + "\u0000payload", 120))
        assertNull(modelJson("""{"a":true/*"}*/}""", 120))
        assertNull(modelJson("""{"a":""" + "[".repeat(25) + "]".repeat(25) + "}", 100))
    }

    @Test
    fun priorSuggestionsNeverGrowIntoAnUnboundedConversation() {
        var request = brief
        repeat(14) { turn ->
            val songs = JSONArray()
            repeat(5) { n -> songs.put(JSONObject(first).put("title", "歌 $turn 之 $n")) }
            request = requireNotNull(request.parse(JSONObject().put("songs", songs).toString())).another()
        }
        val names = JSONObject(request.prompt()).getJSONArray("exclude")
        assertEquals(10, names.length())
        assertEquals("歌 12 之 0", names.getJSONObject(0).getString("title"))
    }
}
