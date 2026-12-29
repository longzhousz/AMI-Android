package com.longzhousz.ami.data

import com.longzhousz.ami.core.ModelProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URI
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

interface DeepSeekApi {
    suspend fun models(apiKey: String): String

    suspend fun complete(
        apiKey: String,
        body: JSONObject,
    ): String

    /** Single-turn chat keeps HTTP status codes for recovery without exposing the response body. */
    suspend fun assistantReply(
        apiKey: String,
        body: JSONObject,
    ): String = complete(apiKey, body)
}

/** Credentials only travel to the official origin; redirects are never followed. */
class DeepSeekHttpApi(
    val provider: ModelProvider = ModelProvider.DEEPSEEK,
    private val openConnection: (String) -> HttpURLConnection = { path ->
        URI(provider.baseUrl + path).toURL().openConnection() as HttpURLConnection
    },
) : DeepSeekApi {
    private val closer = Dispatchers.IO.limitedParallelism(1)

    override suspend fun models(apiKey: String): String {
        check(provider.supportsModelList) { "此服务使用手动选择的模型" }
        val path = if (provider == ModelProvider.SILICONFLOW) "/models?sub_type=chat" else "/models"
        return translationRequest(apiKey, path, null)
    }

    override suspend fun complete(
        apiKey: String,
        body: JSONObject,
    ): String =
        completionChoice(translationRequest(apiKey, "/chat/completions", body))
            .getJSONObject("message")
            .getString("content")

    override suspend fun assistantReply(
        apiKey: String,
        body: JSONObject,
    ): String {
        val choice = chatChoice(apiKey, body)
        val reply = choice.getJSONObject("message")
        val finish = choice.optString("finish_reason")
        if (finish == "length") throw DeepSeekResponseTooLarge()
        val role = reply.opt("role")
        val calls = reply.opt("tool_calls")
        if (finish !in setOf("", "stop") || (role != null && role != "assistant") || !reply.isNull("function_call")) {
            throw org.json.JSONException("Unexpected message type")
        }
        if (!reply.isNull("tool_calls") && (calls !is org.json.JSONArray || calls.length() != 0)) {
            throw org.json.JSONException("Unexpected tool calls")
        }
        return reply.opt("content") as? String ?: throw org.json.JSONException("Missing text")
    }

    suspend fun chatChoice(
        apiKey: String,
        body: JSONObject,
    ): JSONObject = completionChoice(request(apiKey, "/chat/completions", body, responseLimit = 64_000))

    suspend fun responses(
        apiKey: String,
        body: JSONObject,
    ): JSONObject = JSONObject(request(apiKey, "/responses", body, responseLimit = 64_000))

    private fun completionChoice(raw: String): JSONObject {
        val result = JSONObject(raw)
        if (provider == ModelProvider.SPARK && result.optInt("code", 0) != 0) throw DeepSeekHttpFailure(502)
        return result.getJSONArray("choices").getJSONObject(0)
    }

    private suspend fun translationRequest(
        apiKey: String,
        path: String,
        body: JSONObject?,
    ): String =
        try {
            request(apiKey, path, body, responseLimit = 2_000_000)
        } catch (failure: DeepSeekHttpFailure) {
            error(
                when (val code = failure.status) {
                    401, 403 -> "API Key 无效或没有权限，请检查后重新保存"
                    402 -> "${provider.displayName} 余额不足"
                    429 -> "请求过于频繁，请稍后再试"
                    else -> "${provider.displayName} 请求失败（HTTP $code）"
                },
            )
        } catch (_: DeepSeekResponseTooLarge) {
            error("${provider.displayName} 响应过大")
        }

    private suspend fun request(
        apiKey: String,
        path: String,
        body: JSONObject?,
        responseLimit: Int,
    ): String =
        withContext(Dispatchers.IO) {
            if (body != null) require(provider.acceptsModel(body.optString("model"))) { "请先填写有效的模型或推理接入点 ID" }
            val connection = openConnection(path)
            suspendCancellableCoroutine { response ->
                val worker =
                    launch {
                        try {
                            response.resume(read(connection, apiKey, body, responseLimit))
                        } catch (
                            error: Exception,
                        ) {
                            response.resumeWithException(error)
                        } finally {
                            connection.disconnect()
                        }
                    }
                response.invokeOnCancellation {
                    worker.cancel()
                    // Closing a blocked socket must never wait on the main/UI thread.
                    closer.dispatch(EmptyCoroutineContext) { runCatching { connection.disconnect() } }
                }
            }
        }

    /** Callers own the logical request. Only send options supported by the selected service. */
    private fun wireBody(body: JSONObject): JSONObject {
        if (provider == ModelProvider.DEEPSEEK) return body
        val request = JSONObject()
        body.keys().forEach { key -> request.put(key, body.get(key)) }
        request.remove("temperature")
        request.remove("thinking")
        when (provider) {
            ModelProvider.ALIBABA -> {
                request.put("enable_thinking", false)
            }

            ModelProvider.ZHIPU, ModelProvider.XIAOMI, ModelProvider.ANT -> {
                request.put("thinking", JSONObject().put("type", "disabled"))
            }

            ModelProvider.MINIMAX -> {
                request.put("reasoning_split", true)
                if (request.optString("model") == "MiniMax-M3.1-Flash") request.put("reasoning_effort", "low")
            }

            ModelProvider.MOONSHOT -> {
                if (provider.preservesThinking(request.optString("model"))) {
                    request.remove("max_tokens")
                    request.put("max_completion_tokens", 16_000)
                    request.put("reasoning_effort", "low")
                }
            }

            ModelProvider.SPARK -> {
                if (request.has("tools")) request.put("tool_calls_switch", true)
            }

            else -> {
                Unit
            }
        }
        if (provider in setOf(ModelProvider.XIAOMI, ModelProvider.MINIMAX, ModelProvider.KUAISHOU) && request.has("max_tokens")) {
            request.put("max_completion_tokens", request.remove("max_tokens"))
        }
        return request
    }

    private fun read(
        connection: HttpURLConnection,
        apiKey: String,
        body: JSONObject?,
        responseLimit: Int,
    ): String {
        connection.connectTimeout = if (body == null) 5000 else 20000
        connection.readTimeout = if (body == null) 5000 else 90000
        connection.instanceFollowRedirects = false
        connection.requestMethod = if (body == null) "GET" else "POST"
        connection.setRequestProperty("Authorization", "Bearer $apiKey")
        connection.setRequestProperty("Accept", "application/json")
        if (body != null) {
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            connection.outputStream.use { it.write(wireBody(body).toString().toByteArray(Charsets.UTF_8)) }
        }
        val code = connection.responseCode
        if (code !in 200..299) throw DeepSeekHttpFailure(code)
        return connection.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
            val buffer = CharArray(4096)
            val result = StringBuilder()
            while (true) {
                val n = reader.read(buffer)
                if (n < 0) break
                if (result.length + n > responseLimit) throw DeepSeekResponseTooLarge()
                result.append(buffer, 0, n)
            }
            result.toString()
        }
    }
}

class DeepSeekHttpFailure(
    val status: Int,
) : IllegalStateException()

class DeepSeekResponseTooLarge : IllegalStateException()
