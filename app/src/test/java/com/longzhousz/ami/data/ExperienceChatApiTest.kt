package com.longzhousz.ami.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

class ExperienceChatApiTest {
    @Test
    fun sendsTheOfficialNonThinkingContractAndPreservesAssistantToolCalls() =
        runBlocking {
            val first =
                Response(
                    """{"choices":[{"finish_reason":"tool_calls","message":{"role":"assistant","content":null,"tool_calls":[
                        {"id":"call_1","type":"function","function":{"name":"inspect_page","arguments":"{}"}},
                        {"id":"call_2","type":"function","function":{"name":"edit_layout","arguments":"{\"id\":\"button\"}"}}
                    ]}}]}""",
                )
            val second = Response("""{"choices":[{"finish_reason":"stop","message":{"role":"assistant","content":"The layout is ready to inspect."}}]}""")
            val connections = ArrayDeque(listOf(first, second))
            val api =
                DeepSeekHttpApi { path ->
                    assertEquals("/chat/completions", path)
                    connections.removeFirst()
                }
            val client = DeepSeekExperienceChatClient(api)
            val user = JSONObject().put("role", "user").put("content", "Please add a button.")
            val schema = JSONObject("""{"type":"function","function":{"name":"inspect_page","parameters":{"type":"object"}}}""")
            val reply = client.complete("fixture-key", listOf(user), listOf(schema))

            assertNull(reply.content)
            assertEquals(listOf("call_1", "call_2"), reply.toolCalls.map { it.id })
            assertEquals("""{"id":"button"}""", reply.toolCalls[1].arguments)
            val assistant = reply.asAssistantMessage()
            val results =
                listOf(
                    JSONObject().put("role", "tool").put("tool_call_id", "call_1").put("content", """{"code":"page"}"""),
                    JSONObject().put("role", "tool").put("tool_call_id", "call_2").put("content", """{"code":"layout_applied"}"""),
                )
            assertEquals("The layout is ready to inspect.", client.complete("fixture-key", listOf(user, assistant) + results, listOf(schema)).content)

            for (connection in listOf(first, second)) {
                val request = JSONObject(connection.upload.toString(Charsets.UTF_8.name()))
                assertEquals("POST", connection.requestMethod)
                assertEquals("Bearer fixture-key", connection.getRequestProperty("Authorization"))
                assertFalse(connection.instanceFollowRedirects)
                assertEquals("deepseek-flash", request.getString("model"))
                assertEquals("disabled", request.getJSONObject("thinking").getString("type"))
                assertEquals(
                    "inspect_page",
                    request
                        .getJSONArray("tools")
                        .getJSONObject(0)
                        .getJSONObject("function")
                        .getString("name"),
                )
                assertFalse(request.getBoolean("stream"))
            }
            val secondMessages = JSONObject(second.upload.toString(Charsets.UTF_8.name())).getJSONArray("messages")
            assertTrue(secondMessages.getJSONObject(1).isNull("content"))
            assertEquals(2, secondMessages.getJSONObject(1).getJSONArray("tool_calls").length())
            assertEquals("call_1", secondMessages.getJSONObject(2).getString("tool_call_id"))
            assertEquals("call_2", secondMessages.getJSONObject(3).getString("tool_call_id"))
        }

    @Test
    fun rejectedTruncatedAndMalformedRepliesExposeOnlyFixedCodes() =
        runBlocking {
            val cases =
                listOf(
                    Response("private server detail", 401) to ExperienceChatCode.API_AUTH,
                    Response("private server detail", 402) to ExperienceChatCode.API_BALANCE,
                    Response("private server detail", 429) to ExperienceChatCode.API_RATE_LIMITED,
                    Response("private server detail", 302) to ExperienceChatCode.API_UNAVAILABLE,
                    Response("private server detail") to ExperienceChatCode.INVALID_RESPONSE,
                    Response("x".repeat(64_001)) to ExperienceChatCode.CHAT_LIMIT,
                    Response("""{"choices":[{"finish_reason":"length","message":{"role":"assistant"}}]}""") to ExperienceChatCode.CHAT_LIMIT,
                )
            for ((connection, code) in cases) {
                try {
                    DeepSeekExperienceChatClient(DeepSeekHttpApi { connection }).complete("fixture-key", emptyList(), emptyList())
                    fail("Expected a fixed failure code")
                } catch (failure: ExperienceChatFailure) {
                    assertEquals(code, failure.code)
                    assertNull(failure.message)
                }
            }
        }

    @Test
    fun translationStillReadsContentAndPreservesTheOriginalFailureMessage() =
        runBlocking {
            val first = Response("""{"choices":[{"message":{"content":"translation"}}]}""")
            val second = Response("private server detail", 401)
            val connections = ArrayDeque(listOf(first, second))
            val api = DeepSeekHttpApi { connections.removeFirst() }
            val translation = JSONObject().put("model", "selected-translation-model")
            assertEquals("translation", api.complete("fixture-key", translation))
            assertEquals(translation.toString(), first.upload.toString(Charsets.UTF_8.name()))
            try {
                api.models("fixture-key")
                fail("Expected the original exception")
            } catch (failure: IllegalStateException) {
                assertEquals(IllegalStateException::class.java, failure.javaClass)
                assertEquals("API Key 无效或没有权限，请检查后重新保存", failure.message)
            }
        }

    @Test
    fun cancellingAChatRequestDisconnectsTheSharedSocketOffTheCallingThread() =
        runBlocking {
            val entered = CountDownLatch(1)
            val closed = CountDownLatch(1)
            val caller = Thread.currentThread()
            val closedOnCaller = AtomicBoolean(false)
            val connection =
                object : Response("") {
                    override fun getResponseCode(): Int {
                        entered.countDown()
                        check(closed.await(5, TimeUnit.SECONDS))
                        throw IOException()
                    }

                    override fun disconnect() {
                        if (Thread.currentThread() == caller) closedOnCaller.set(true)
                        closed.countDown()
                    }
                }
            val client = DeepSeekExperienceChatClient(DeepSeekHttpApi { connection })
            val request = launch { client.complete("fixture-key", emptyList(), emptyList()) }
            try {
                assertTrue(withContext(Dispatchers.IO) { entered.await(5, TimeUnit.SECONDS) })
                withTimeout(5_000) { request.cancelAndJoin() }
                assertEquals(0L, closed.count)
                assertFalse(closedOnCaller.get())
                assertTrue(request.isCancelled)
            } finally {
                closed.countDown()
                request.cancel()
            }
        }

    private open class Response(
        private val raw: String,
        private val status: Int = 200,
    ) : HttpURLConnection(URI("https://api.deepseek.com/chat/completions").toURL()) {
        val upload = ByteArrayOutputStream()

        override fun connect() = Unit

        override fun disconnect() = Unit

        override fun usingProxy() = false

        override fun getResponseCode() = status

        override fun getInputStream() = raw.byteInputStream()

        override fun getOutputStream() = upload
    }
}
