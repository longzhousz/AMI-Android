package com.longzhousz.ami.core

import com.longzhousz.ami.MusicLookup
import com.longzhousz.ami.MusicSource
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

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
