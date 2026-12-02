package com.longzhousz.ami.data

import org.json.JSONArray
import org.json.JSONObject

/** LongCat documents client functions on Responses. Translate only the text and local tool types AMI owns. */
internal object ResponsesProtocol {
    fun request(
        model: String,
        messages: List<JSONObject>,
        tools: List<JSONObject>,
    ): JSONObject {
        val input = JSONArray()
        messages.forEach { message ->
            when (message.getString("role")) {
                "tool" -> {
                    input.put(
                        JSONObject()
                            .put("type", "function_call_output")
                            .put("call_id", message.getString("tool_call_id"))
                            .put("output", message.getString("content")),
                    )
                }

                "assistant" -> {
                    if (!message.isNull("content")) input.put(JSONObject().put("role", "assistant").put("content", message.getString("content")))
                    message.optJSONArray("tool_calls")?.let { calls ->
                        for (index in 0 until calls.length()) {
                            val call = calls.getJSONObject(index)
                            val function = call.getJSONObject("function")
                            input.put(
                                JSONObject()
                                    .put("type", "function_call")
                                    .put("call_id", call.getString("id"))
                                    .put("name", function.getString("name"))
                                    .put("arguments", function.getString("arguments")),
                            )
                        }
                    }
                }

                else -> {
                    input.put(message)
                }
            }
        }
        val request =
            JSONObject()
                .put("model", model)
                .put("input", input)
                .put("stream", false)
                .put("max_output_tokens", 1800)
                .put("reasoning", JSONObject().put("effort", "none"))
        if (tools.isNotEmpty()) {
            request.put("tools", JSONArray(tools.map { JSONObject(it.getJSONObject("function").toString()).put("type", "function") }))
        }
        return request
    }

    fun reply(response: JSONObject): ExperienceChatReply {
        if (response.getString("object") != "response") invalid()
        when (response.getString("status")) {
            "completed" -> Unit
            "incomplete" -> throw ExperienceChatFailure(ExperienceChatCode.CHAT_LIMIT)
            "failed" -> throw ExperienceChatFailure(ExperienceChatCode.API_UNAVAILABLE)
            else -> invalid()
        }
        val output = response.getJSONArray("output")
        val calls = mutableListOf<ExperienceChatCall>()
        val text = StringBuilder()
        for (index in 0 until output.length()) {
            val item = output.getJSONObject(index)
            when (item.getString("type")) {
                "message" -> {
                    if (item.getString("role") != "assistant") invalid()
                    val parts = item.getJSONArray("content")
                    for (i in 0 until parts.length()) {
                        val part = parts.getJSONObject(i)
                        if (part.getString("type") != "output_text") invalid()
                        text.append(part.opt("text") as? String ?: invalid())
                    }
                }

                "function_call" -> {
                    calls.add(functionCall(item))
                }

                "reasoning" -> {
                    Unit
                }

                else -> {
                    invalid()
                }
            }
        }
        if (calls.isEmpty() && text.isEmpty()) invalid()
        return ExperienceChatReply(text.toString().ifEmpty { null }, calls)
    }

    private fun functionCall(item: JSONObject): ExperienceChatCall {
        val id = item.opt("call_id") as? String ?: invalid()
        if (id.isBlank() || id.length > 128) invalid()
        val name = item.opt("name") as? String ?: invalid()
        val arguments = item.opt("arguments") as? String ?: invalid()
        return ExperienceChatCall(id, name, arguments)
    }

    private fun invalid(): Nothing = throw ExperienceChatFailure(ExperienceChatCode.INVALID_RESPONSE)
}
