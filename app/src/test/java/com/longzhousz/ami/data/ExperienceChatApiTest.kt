package com.longzhousz.ami.data

import com.longzhousz.ami.ChatModelConnection
import com.longzhousz.ami.ExperienceChatContext
import com.longzhousz.ami.ExperienceChatHolder
import com.longzhousz.ami.ExperienceChatHost
import com.longzhousz.ami.ExperienceChatReceipt
import com.longzhousz.ami.ExperienceChatTool
import com.longzhousz.ami.core.ModelProvider
import com.longzhousz.ami.core.Song
import com.longzhousz.ami.core.similarMusicDraft
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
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
    fun singleTurnRepliesKeepStatusAndRejectTruncatedOrToolResponses() =
        runBlocking {
            val queue =
                ArrayDeque(
                    listOf(
                        Response("""{"choices":[{"finish_reason":"stop","message":{"content":"sample"}}]}"""),
                        Response("never display this", 429),
                        Response("""{"choices":[{"finish_reason":"length","message":{"content":"partial"}}]}"""),
                        Response("""{"choices":[{"finish_reason":"stop","message":{"content":"answer","tool_calls":[{}]}}]}"""),
                        Response("x".repeat(64_001)),
                    ),
                )
            val api = DeepSeekHttpApi { queue.removeFirst() }
            val body = JSONObject().put("model", "single-turn")

            suspend fun next() = api.assistantReply("fixture-key", body)
            assertEquals("sample", next())
            val limit = runCatching { next() }.exceptionOrNull() as DeepSeekHttpFailure
            assertEquals(429, limit.status)
            assertNull(limit.message)
            assertTrue(runCatching { next() }.exceptionOrNull() is DeepSeekResponseTooLarge)
            assertTrue(runCatching { next() }.exceptionOrNull() is org.json.JSONException)
            assertTrue(runCatching { next() }.exceptionOrNull() is DeepSeekResponseTooLarge)
        }

    @Test
    fun aSingleAnswerMustBeTextFromTheAssistantAndCannotContainMalformedTools() =
        runBlocking {
            suspend fun read(message: String): String {
                val response = Response("""{"choices":[{"finish_reason":"stop","message":$message}]}""")
                val api = DeepSeekHttpApi { response }
                return api.assistantReply("fixture-key", JSONObject().put("model", "single-turn"))
            }
            assertEquals("valid", read("""{"content":"valid","role":"assistant","function_call":null,"tool_calls":[]}"""))
            for (malformed in listOf(
                """{"content":"fake","role":"user"}""",
                """{"content":"fake","tool_calls":"invalid"}""",
                """{"content":"fake","tool_calls":{"command":"play"}}""",
                """{"content":{"command":"play"}}""",
                """{"content":["first","second"]}""",
                """{"content":null}""",
            )) {
                assertTrue(runCatching { read(malformed) }.exceptionOrNull() is org.json.JSONException)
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

    private fun inspectingHost(page: String): ExperienceChatHost {
        val inspect = ExperienceChatTool("inspect_page", "Read the page", JSONObject().put("type", "object"))
        return object : ExperienceChatHost {
            override fun context() = ExperienceChatContext(1, 2, JSONObject().put("page", page), tools = mapOf(inspect.name to inspect))

            override suspend fun execute(
                name: String,
                arguments: JSONObject,
                origin: ExperienceChatContext,
            ): ExperienceChatReceipt = error("Unexpected tool execution")
        }
    }

    private fun envelope(
        provider: ModelProvider,
        text: String,
    ): String {
        val value = JSONObject.quote(text)
        return when (provider) {
            ModelProvider.LONGCAT -> """{"object":"response","status":"completed","output":[{"type":"message","role":"assistant","content":[{"type":"output_text","text":$value}]}]}"""
            ModelProvider.SPARK -> """{"code":0,"choices":[{"index":0,"message":{"role":"assistant","content":$value}}]}"""
            ModelProvider.ZHINAO -> """{"choices":[{"index":0,"finish_reason":"","message":{"role":"assistant","content":$value}}]}"""
            else -> """{"choices":[{"finish_reason":"stop","message":{"role":"assistant","content":$value}}]}"""
        }
    }

    @Test
    fun everyProviderReceivesOnlyTheVisibleAdviceRequestEvenIfATrackIsAttachedAndToolsAreAvailable() =
        runBlocking {
            val host = inspectingHost("private-fixture")
            val draft = requireNotNull(similarMusicDraft("清晨", "合成乐队"))
            val attached = Song("fixture", "file:///fixture", folder = "private-fixture", title = "未发送附件", artist = "另一组署名")
            val output = """{"songs":[{"title":"清晨","artist":"合成乐队","reason":"原曲。"},{"title":"暮色","artist":"北岸","reason":"相近的节拍。"}]}"""
            for (provider in ModelProvider.entries) {
                val response = Response(envelope(provider, output))
                val api = DeepSeekHttpApi(provider) { response }
                val key = "fixture-" + provider.id
                val client = DeepSeekExperienceChatClient(api, provider.defaultModel.ifEmpty { "ep-fixture-123" })
                val holder = ExperienceChatHolder(this, host, { ChatModelConnection(client, { key }, supportsTools = provider.supportsTools) }, { 0L })
                holder.addTrack(2, attached)
                holder.send(draft)
                val result = withTimeout(10_000) { holder.state.first { !it.running } }
                assertEquals(
                    provider.id,
                    "暮色",
                    result.messages
                        .last()
                        .advice
                        ?.guide
                        ?.songs
                        ?.single()
                        ?.title,
                )
                assertEquals(1, result.selectedTracks.size)
                val sent = response.upload.toString(Charsets.UTF_8.name())
                assertFalse("未发送附件" in sent || "private-fixture" in sent || key in sent)
                val body = JSONObject(sent)
                assertFalse(body.has("tools") || body.has("tool_choice"))
                val messages = body.getJSONArray(if (provider == ModelProvider.LONGCAT) "input" else "messages")
                assertEquals(2, messages.length())
                assertEquals("system", messages.getJSONObject(0).getString("role"))
                assertEquals("user", messages.getJSONObject(1).getString("role"))
                val brief = JSONObject(messages.getJSONObject(1).getString("content"))
                assertEquals(1, brief.length())
                assertEquals(draft.removePrefix("AI 选歌 "), brief.getString("request"))
            }
        }

    @Test
    fun everyConfiguredOriginSendsOnlyItsOwnKeyAndSupportsPlainText() =
        runBlocking {
            assertEquals(
                ModelProvider.entries.size,
                ModelProvider.entries
                    .map { it.id }
                    .distinct()
                    .size,
            )
            val input = JSONObject().put("role", "user").put("content", "hello")
            for (provider in ModelProvider.entries) {
                val base = URI(provider.baseUrl)
                assertEquals("https", base.scheme)
                assertNull(base.userInfo)
                assertNull(base.query)
                assertNull(base.fragment)
                val raw = envelope(provider, "hello")
                val response = Response(raw)
                val api =
                    DeepSeekHttpApi(provider) { path ->
                        assertEquals(if (provider == ModelProvider.LONGCAT) "/responses" else "/chat/completions", path)
                        response
                    }
                val key = "fixture-" + provider.id
                val model = provider.defaultModel.ifEmpty { "ep-fixture-123" }
                val reply = DeepSeekExperienceChatClient(api, model).complete(key, listOf(input), emptyList())
                assertEquals(provider.id, "hello", reply.content)
                assertEquals("Bearer $key", response.getRequestProperty("Authorization"))
                assertFalse(response.instanceFollowRedirects)
                val body = JSONObject(response.upload.toString(Charsets.UTF_8.name()))
                assertEquals(model, body.getString("model"))
                assertFalse(body.has("tools"))
                assertFalse(body.has("tool_choice"))
                assertEquals(provider == ModelProvider.ALIBABA, body.has("enable_thinking"))
                assertEquals(provider in setOf(ModelProvider.ZHIPU, ModelProvider.XIAOMI, ModelProvider.ANT, ModelProvider.DEEPSEEK), body.has("thinking"))
            }
        }

    @Test
    fun responsesToolsUseFlatDefinitionsAndTheOriginalCallId() =
        runBlocking {
            val toolReply = """{"status":"completed","object":"response","output":[{"type":"function_call","id":"output-item","call_id":"client-call-9","name":"inspect_page","arguments":"{}"}]}"""
            val finalReply = """{"status":"completed","object":"response","output":[{"type":"reasoning","content":[{"type":"reasoning_text","text":"private"}]},{"type":"message","role":"assistant","content":[{"type":"output_text","text":"done"}]}]}"""
            val first = Response(toolReply)
            val second = Response(finalReply)
            val connections = ArrayDeque(listOf(first, second))
            val client = DeepSeekExperienceChatClient(DeepSeekHttpApi(ModelProvider.LONGCAT) { connections.removeFirst() })
            val tools = listOf(JSONObject("""{"type":"function","function":{"name":"inspect_page","description":"page","parameters":{"type":"object"}}}"""))
            val input = JSONObject().put("role", "user").put("content", "go")
            val reply = client.complete("fixture", listOf(input), tools)
            assertEquals("client-call-9", reply.toolCalls.single().id)
            val result = JSONObject().put("role", "tool").put("tool_call_id", reply.toolCalls.single().id).put("content", "ok")
            assertEquals("done", client.complete("fixture", listOf(input, reply.asAssistantMessage(), result), tools).content)
            val request = JSONObject(second.upload.toString(Charsets.UTF_8.name()))
            val definition = request.getJSONArray("tools").getJSONObject(0)
            assertEquals("inspect_page", definition.getString("name"))
            assertFalse(definition.has("function"))
            val items = request.getJSONArray("input")
            assertEquals("function_call", items.getJSONObject(1).getString("type"))
            assertEquals("client-call-9", items.getJSONObject(1).getString("call_id"))
            assertEquals("function_call_output", items.getJSONObject(2).getString("type"))
            assertEquals("client-call-9", items.getJSONObject(2).getString("call_id"))
            assertEquals("ok", items.getJSONObject(2).getString("output"))
        }

    @Test
    fun toolEnabledChatProvidersRoundTripCallsAndProviderReasoning() =
        runBlocking {
            val call = """{"id":"call-1","type":"function","function":{"name":"inspect_page","arguments":"{}"}}"""
            val tools = listOf(JSONObject("""{"type":"function","function":{"name":"inspect_page","parameters":{"type":"object"}}}"""))
            val input = JSONObject().put("role", "user").put("content", "go")
            for (provider in ModelProvider.entries.filter { it.supportsTools && it != ModelProvider.LONGCAT }) {
                val reason = if (provider == ModelProvider.SPARK) "" else """"finish_reason":"tool_calls","""
                val first = Response("""{"choices":[{$reason"message":{"role":"assistant","content":null,"reasoning_content":"opaque","tool_calls":[$call]}}]}""")
                val second = Response("""{"choices":[{"finish_reason":"stop","message":{"role":"assistant","content":"done"}}]}""")
                val connections = ArrayDeque(listOf(first, second))
                val client = DeepSeekExperienceChatClient(DeepSeekHttpApi(provider) { connections.removeFirst() }, provider.defaultModel.ifEmpty { "ep-fixture-123" })
                val key = "fixture-" + provider.id
                val reply = client.complete(key, listOf(input), tools)
                assertNull(reply.content)
                assertEquals("call-1", reply.toolCalls.single().id)
                val result = JSONObject().put("role", "tool").put("tool_call_id", "call-1").put("content", "ok")
                assertEquals("done", client.complete(key, listOf(input, reply.asAssistantMessage(), result), tools).content)
                val request = JSONObject(second.upload.toString(Charsets.UTF_8.name()))
                assertTrue(request.has("tools"))
                assertEquals(provider == ModelProvider.SPARK, request.has("tool_calls_switch"))
                val messages = request.getJSONArray("messages")
                assertEquals("opaque", messages.getJSONObject(1).getString("reasoning_content"))
                assertEquals("call-1", messages.getJSONObject(2).getString("tool_call_id"))
            }
        }

    @Test
    fun textOnlyChatAndResponsesKeepThePageAndAttachmentsWithoutActionInstructions() =
        runBlocking {
            val host = inspectingHost("library")
            val question = "我选了哪首歌？"
            val song = Song("demo", "file:///fixture", folder = "fixture", title = "北岸")
            for (provider in listOf(ModelProvider.MOONSHOT, ModelProvider.LONGCAT)) {
                val usesResponses = provider == ModelProvider.LONGCAT
                val raw =
                    if (usesResponses) {
                        """{"object":"response","status":"completed","output":[{"type":"message","role":"assistant","content":[{"type":"output_text","text":"你选了《北岸》。"}]}]}"""
                    } else {
                        """{"choices":[{"finish_reason":"stop","message":{"role":"assistant","content":"你选了《北岸》。"}}]}"""
                    }
                val response = Response(raw)
                val client = DeepSeekExperienceChatClient(DeepSeekHttpApi(provider) { response })
                val holder = ExperienceChatHolder(this, host, { ChatModelConnection(client, { "fixture" }, supportsTools = false) }, { 0L })
                holder.addTrack(2, song)
                holder.send(question)
                val state = withTimeout(5_000) { holder.state.first { !it.running } }
                assertEquals("你选了《北岸》。", state.messages.last().text)
                val body = JSONObject(response.upload.toString(Charsets.UTF_8.name()))
                assertFalse(body.has("tools") || body.has("tool_choice"))
                val messages = body.getJSONArray(if (usesResponses) "input" else "messages")
                val prompt = messages.getJSONObject(0).getString("content")
                assertTrue(prompt.length < 512 && "text only" in prompt && "user's language" in prompt)
                assertTrue("native results" in prompt && "Never claim" in prompt)
                assertFalse("edit_layout" in prompt || "manage_playlist" in prompt || "online_play" in prompt)
                assertFalse("library" in prompt || song.title in prompt)
                assertEquals(listOf("system", "user", "user", "user"), List(messages.length()) { messages.getJSONObject(it).getString("role") })
                val snapshot = JSONObject(messages.getJSONObject(1).getString("content"))
                assertEquals("library", snapshot.getJSONObject("pageData").getString("page"))
                val attachment = JSONObject(messages.getJSONObject(2).getString("content"))
                assertEquals("北岸", attachment.getJSONArray("selectedTracks").getJSONObject(0).getString("title"))
                assertEquals(question, messages.getJSONObject(3).getString("content"))
            }
        }

    @Test
    fun chatAndResponsesRejectUnsolicitedFunctionCallsOnTextOnlyRequests() =
        runBlocking {
            val raw =
                mapOf(
                    ModelProvider.MOONSHOT to """{"choices":[{"finish_reason":"tool_calls","message":{"role":"assistant","tool_calls":[{"id":"unoffered","type":"function","function":{"name":"inspect_page","arguments":"{}"}}]}}]}""",
                    ModelProvider.LONGCAT to """{"object":"response","status":"completed","output":[{"type":"function_call","call_id":"unoffered","name":"inspect_page","arguments":"{}"}]}""",
                )
            for ((provider, body) in raw) {
                val http = Response(body)
                val client = DeepSeekExperienceChatClient(DeepSeekHttpApi(provider) { http })
                try {
                    client.complete("fixture", listOf(JSONObject().put("role", "user").put("content", "hello")), emptyList())
                    fail("Expected unsolicited tools to be rejected for ${provider.id}")
                } catch (failure: ExperienceChatFailure) {
                    assertEquals(ExperienceChatCode.INVALID_RESPONSE, failure.code)
                }
                val sent = JSONObject(http.upload.toString(Charsets.UTF_8.name()))
                assertFalse(sent.has("tools"))
                assertFalse(sent.has("tool_choice"))
            }
        }

    @Test
    fun configuredKuaishouEndpointCompletesAnAssistantTurnWithItsOriginalToolCallId() =
        runBlocking {
            val provider = ModelProvider.KUAISHOU
            val endpoint = "ep-studio-live-20261203"
            val config = TranslationModelState(emptyList(), selection = "", provider = provider, chatModel = endpoint)
            assertTrue(endpoint !in provider.models && provider.acceptsModel(endpoint))
            val first = Response("""{"choices":[{"finish_reason":"tool_calls","message":{"role":"assistant","tool_calls":[{"id":"wanqing-read-7","type":"function","function":{"name":"inspect_page","arguments":"{}"}}]}}]}""")
            val second = Response("""{"choices":[{"finish_reason":"stop","message":{"role":"assistant","content":"当前页面是曲库。"}}]}""")
            val connections = ArrayDeque(listOf(first, second))
            val api =
                DeepSeekHttpApi(provider) { path ->
                    assertEquals("/chat/completions", path)
                    connections.removeFirst()
                }
            val inspect = ExperienceChatTool("inspect_page", "Read the current page", JSONObject().put("type", "object"))
            val executed = mutableListOf<String>()
            val host =
                object : ExperienceChatHost {
                    override fun context() = ExperienceChatContext(1, 2, JSONObject(), tools = mapOf(inspect.name to inspect))

                    override suspend fun execute(
                        name: String,
                        arguments: JSONObject,
                        origin: ExperienceChatContext,
                    ): ExperienceChatReceipt {
                        executed += name
                        return ExperienceChatReceipt("page", JSONObject().put("page", "library"))
                    }
                }
            val holder =
                ExperienceChatHolder(this, host, {
                    ChatModelConnection(DeepSeekExperienceChatClient(api, config.chatModel), { "fixture-key" }, config.allowsChatTools())
                }, { config.generation })
            holder.send("介绍当前页面")
            val state = withTimeout(5_000) { holder.state.first { !it.running } }
            assertEquals("当前页面是曲库。", state.messages.last().text)
            assertEquals(listOf("inspect_page"), executed)
            val bodies = listOf(first, second).map { JSONObject(it.upload.toString(Charsets.UTF_8.name())) }
            bodies.forEach { request ->
                assertEquals(endpoint, request.getString("model"))
                assertEquals(
                    "inspect_page",
                    request
                        .getJSONArray("tools")
                        .getJSONObject(0)
                        .getJSONObject("function")
                        .getString("name"),
                )
            }
            val messages = bodies.last().getJSONArray("messages")
            val assistant = messages.getJSONObject(messages.length() - 2)
            val receipt = messages.getJSONObject(messages.length() - 1)
            assertEquals("assistant", assistant.getString("role"))
            assertEquals("wanqing-read-7", assistant.getJSONArray("tool_calls").getJSONObject(0).getString("id"))
            assertEquals("tool", receipt.getString("role"))
            assertEquals("wanqing-read-7", receipt.getString("tool_call_id"))
            assertEquals("page", JSONObject(receipt.getString("content")).getString("code"))
        }

    @Test
    fun kimiKeepsTheOriginalFinalAssistantMessageAndBoundsReasoningOutput() =
        runBlocking {
            val message = """{"role":"assistant","content":"  saved  ","reasoning_content":"opaque","refusal":null}"""
            val first = Response("""{"choices":[{"finish_reason":"stop","message":$message}]}""")
            val second = Response("""{"choices":[{"finish_reason":"stop","message":{"role":"assistant","content":"done"}}]}""")
            val queue = ArrayDeque(listOf(first, second))
            val client = DeepSeekExperienceChatClient(DeepSeekHttpApi(ModelProvider.MOONSHOT) { queue.removeFirst() })
            val user = JSONObject().put("role", "user").put("content", "first question")
            val reply = client.complete("fixture", listOf(user), emptyList())
            val followup = JSONObject().put("role", "user").put("content", "next question")
            client.complete("fixture", listOf(user, requireNotNull(reply.nativeHistoryMessage), followup), emptyList())
            val request = JSONObject(second.upload.toString(Charsets.UTF_8.name()))
            assertEquals(JSONObject(message).toString(), request.getJSONArray("messages").getJSONObject(1).toString())
            assertEquals(16_000, request.getInt("max_completion_tokens"))
            assertFalse(request.has("max_tokens"))
        }

    @Test
    fun missingProjectEndpointFailsBeforeOpeningTheNetwork() =
        runBlocking {
            val api = DeepSeekHttpApi(ModelProvider.KUAISHOU) { error("Network invoked before endpoint configuration") }
            for (model in listOf("", "ep-", "https://example.com/ep-fixture", "another-model")) {
                try {
                    DeepSeekExperienceChatClient(api, model).complete("fixture", emptyList(), emptyList())
                    fail("Expected endpoint requirement")
                } catch (failure: ExperienceChatFailure) {
                    assertEquals(ExperienceChatCode.MODEL_REQUIRED, failure.code)
                }
                try {
                    api.complete("fixture", JSONObject().put("model", model))
                    fail("Expected endpoint requirement for translation")
                } catch (expected: IllegalArgumentException) {
                    assertFalse(expected.message.orEmpty().contains("fixture"))
                }
            }
        }

    @Test
    fun everyTranslationEndpointUsesChatAndItsOwnOptions() =
        runBlocking {
            for (provider in ModelProvider.entries) {
                val response = Response("""{"choices":[{"message":{"content":"translated"}}]}""")
                val api =
                    DeepSeekHttpApi(provider) { path ->
                        assertEquals("/chat/completions", path)
                        response
                    }
                val model = provider.defaultModel.ifEmpty { "ep-fixture-321" }
                val body =
                    JSONObject()
                        .put("model", model)
                        .put("temperature", 0.3)
                        .put("thinking", JSONObject().put("type", "disabled"))
                        .put("messages", org.json.JSONArray().put(JSONObject().put("role", "user").put("content", "translate")))
                val key = "fixture-" + provider.id
                assertEquals("translated", api.complete(key, body))
                val sent = JSONObject(response.upload.toString(Charsets.UTF_8.name()))
                assertEquals("Bearer $key", response.getRequestProperty("Authorization"))
                assertEquals(model, sent.getString("model"))
                assertEquals(provider == ModelProvider.DEEPSEEK, sent.has("temperature"))
                assertEquals(provider == ModelProvider.MINIMAX, sent.has("reasoning_split"))
                assertEquals(provider == ModelProvider.MINIMAX || provider == ModelProvider.MOONSHOT, sent.has("reasoning_effort"))
            }
        }

    @Test
    fun textOnlyProviderDoesNotOfferOrExecuteFunctions() =
        runBlocking {
            for (provider in ModelProvider.entries.filterNot { it.supportsTools }) {
                val response = Response("""{"choices":[{"finish_reason":"tool_calls","message":{"role":"assistant","content":null,"tool_calls":[{"id":"bad","type":"function","function":{"name":"edit_layout","arguments":"{}"}}]}}]}""")
                val call = DeepSeekExperienceChatClient(DeepSeekHttpApi(provider) { response })
                try {
                    call.complete("fixture", emptyList(), listOf(JSONObject("""{"type":"function","function":{"name":"edit_layout"}}""")))
                    fail("Unexpected function for text-only provider")
                } catch (failure: ExperienceChatFailure) {
                    assertEquals(ExperienceChatCode.INVALID_RESPONSE, failure.code)
                }
                assertFalse(JSONObject(response.upload.toString(Charsets.UTF_8.name())).has("tools"))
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
