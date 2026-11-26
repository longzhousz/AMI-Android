package com.longzhousz.ami.data

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException

internal fun interface ExperienceChatClient {
    suspend fun complete(
        apiKey: String,
        messages: List<JSONObject>,
        tools: List<JSONObject>,
    ): ExperienceChatReply
}

internal data class ExperienceChatCall(
    val id: String,
    val name: String,
    val arguments: String,
) {
    fun asJson(): JSONObject =
        JSONObject()
            .put("id", id)
            .put("type", "function")
            .put("function", JSONObject().put("name", name).put("arguments", arguments))
}

internal data class ExperienceChatReply(
    val content: String? = null,
    val toolCalls: List<ExperienceChatCall> = emptyList(),
) {
    fun asAssistantMessage(): JSONObject =
        JSONObject()
            .put("role", "assistant")
            .put("content", content ?: JSONObject.NULL)
            .put("tool_calls", JSONArray(toolCalls.map(ExperienceChatCall::asJson)))
}

internal object ExperienceChatCode {
    const val NO_OPERATION = "no_operation"
    const val INPUT_TOO_LONG = "input_too_long"
    const val MISSING_KEY = "missing_key"
    const val KEY_UNAVAILABLE = "key_unavailable"
    const val API_AUTH = "api_auth"
    const val API_BALANCE = "api_balance"
    const val API_RATE_LIMITED = "api_rate_limited"
    const val API_UNAVAILABLE = "api_unavailable"
    const val NETWORK_ERROR = "network_error"
    const val INVALID_RESPONSE = "invalid_response"
    const val CHAT_LIMIT = "chat_limit"
    const val CHAT_FAILED = "chat_failed"
    const val UNKNOWN_TOOL = "unknown_tool"
    const val INVALID_ARGUMENTS = "invalid_arguments"
    const val CALL_CONFLICT = "call_conflict"
    const val TOOL_FAILED = "tool_failed"
}

internal class ExperienceChatFailure(
    val code: String,
) : Exception()

internal class DeepSeekExperienceChatClient(
    private val api: DeepSeekHttpApi = DeepSeekHttpApi(),
) : ExperienceChatClient {
    override suspend fun complete(
        apiKey: String,
        messages: List<JSONObject>,
        tools: List<JSONObject>,
    ): ExperienceChatReply {
        val body =
            JSONObject()
                .put("model", "deepseek-flash")
                .put("thinking", JSONObject().put("type", "disabled"))
                .put("stream", false)
                .put("max_tokens", 1_800)
                .put("messages", JSONArray(messages))
        if (tools.isNotEmpty()) body.put("tools", JSONArray(tools))
        return try {
            parseReply(api.chatChoice(apiKey, body))
        } catch (failure: DeepSeekHttpFailure) {
            throw ExperienceChatFailure(
                when (failure.status) {
                    401, 403 -> ExperienceChatCode.API_AUTH
                    402 -> ExperienceChatCode.API_BALANCE
                    429 -> ExperienceChatCode.API_RATE_LIMITED
                    else -> ExperienceChatCode.API_UNAVAILABLE
                },
            )
        } catch (_: DeepSeekResponseTooLarge) {
            throw ExperienceChatFailure(ExperienceChatCode.CHAT_LIMIT)
        } catch (_: IOException) {
            throw ExperienceChatFailure(ExperienceChatCode.NETWORK_ERROR)
        } catch (_: JSONException) {
            throw ExperienceChatFailure(ExperienceChatCode.INVALID_RESPONSE)
        }
    }

    private fun parseReply(choice: JSONObject): ExperienceChatReply {
        val reason = choice.opt("finish_reason")
        when (reason) {
            "stop", "tool_calls" -> Unit
            "length" -> throw ExperienceChatFailure(ExperienceChatCode.CHAT_LIMIT)
            "content_filter", "insufficient_system_resource", "aborted" -> throw ExperienceChatFailure(ExperienceChatCode.API_UNAVAILABLE)
            else -> invalidResponse()
        }
        val message = choice.getJSONObject("message")
        if (message.opt("role") != "assistant") invalidResponse()
        val content = if (message.isNull("content")) null else message.opt("content") as? String ?: invalidResponse()
        val calls = if (message.isNull("tool_calls")) JSONArray() else message.getJSONArray("tool_calls")
        if ((calls.length() > 0) != (reason == "tool_calls")) invalidResponse()
        return ExperienceChatReply(content, List(calls.length()) { parseCall(calls.getJSONObject(it)) })
    }

    private fun parseCall(call: JSONObject): ExperienceChatCall {
        if (call.opt("type") != "function") invalidResponse()
        val id = call.opt("id") as? String ?: invalidResponse()
        if (id.isBlank() || id.length > 128) invalidResponse()
        val function = call.getJSONObject("function")
        val name = function.opt("name") as? String ?: invalidResponse()
        val arguments = function.opt("arguments") as? String ?: invalidResponse()
        return ExperienceChatCall(id, name, arguments)
    }

    private fun invalidResponse(): Nothing = throw ExperienceChatFailure(ExperienceChatCode.INVALID_RESPONSE)
}
