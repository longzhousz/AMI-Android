package com.longzhousz.ami

import com.longzhousz.ami.data.ExperienceChatCall
import com.longzhousz.ami.data.ExperienceChatReply
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

class BuiltInExperienceTurnRuntimeTest {
    private val calls =
        listOf(
            ExperienceChatCall("first", "music_search", """{ "query": "piano" }"""),
            ExperienceChatCall("second", "unknown", "{}"),
        )

    @Test fun forwardsToolCallsAndReturnsTheFinalModelResponse() {
        val exchange = ScriptedExchange(ExperienceChatReply(toolCalls = calls), ExperienceChatReply("done"))
        runBlocking { builtInExperienceTurnRuntime().run(exchange) }
        assertEquals(calls, exchange.executed)
        assertEquals(listOf("done"), exchange.finished)
    }

    @Test fun aTerminalReceiptFinishesTheBatchWithoutAnotherModelRequest() {
        val exchange = ScriptedExchange(ExperienceChatReply(toolCalls = calls), terminal = true)
        runBlocking { builtInExperienceTurnRuntime().run(exchange) }
        assertEquals(calls, exchange.executed)
        assertEquals(listOf(null), exchange.finished)
    }

    private class ScriptedExchange(
        vararg replies: ExperienceChatReply,
        private val terminal: Boolean = false,
    ) : ExperienceTurnExchange {
        override val tools = listOf(ExperienceChatTool("music_search", "Search", JSONObject()))
        val executed = mutableListOf<ExperienceChatCall>()
        val finished = mutableListOf<String?>()
        private val responses = replies.iterator()

        override suspend fun next(): ExperienceChatReply = responses.next()

        override suspend fun execute(call: ExperienceChatCall): String {
            executed += call
            return "{}"
        }

        override fun canFinishAfterTools(): Boolean = terminal && executed.isNotEmpty()

        override fun finish(content: String?) {
            finished += content
        }
    }
}
