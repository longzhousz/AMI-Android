package com.longzhousz.ami

import com.google.adk.kt.agents.LlmAgent
import com.google.adk.kt.agents.RunConfig
import com.google.adk.kt.agents.ToolExecutionMode
import com.google.adk.kt.models.LlmRequest
import com.google.adk.kt.models.LlmResponse
import com.google.adk.kt.models.Model
import com.google.adk.kt.runners.InMemoryRunner
import com.google.adk.kt.tools.BaseTool
import com.google.adk.kt.tools.ToolContext
import com.google.adk.kt.types.Content
import com.google.adk.kt.types.FunctionCall
import com.google.adk.kt.types.FunctionDeclaration
import com.google.adk.kt.types.Part
import com.google.adk.kt.types.Role
import com.google.adk.kt.types.Schema
import com.google.adk.kt.types.Type
import com.longzhousz.ami.data.ExperienceChatCall
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.last

internal fun builtInExperienceTurnRuntime(): ExperienceTurnRuntime = AdkExperienceTurnRuntime

private object AdkExperienceTurnRuntime : ExperienceTurnRuntime {
    override suspend fun run(exchange: ExperienceTurnExchange) {
        val agent =
            LlmAgent(
                name = "ami_assistant",
                model = AmiAdkModel(exchange),
                tools = exchange.tools.map { AmiAdkTool(exchange, it) } + AmiAdkTool(exchange),
            )
        val finalEvent =
            InMemoryRunner(agent = agent, artifactService = null, memoryService = null).use { runner ->
                runner
                    .runAsync(
                        userId = "ami",
                        sessionId = "turn",
                        // AMI owns the real user message and model transcript.
                        newMessage = Content(role = Role.USER),
                        runConfig = RunConfig(toolExecutionMode = ToolExecutionMode.SEQUENTIAL),
                    ).filter { it.author == agent.name && it.isFinalResponse }
                    .last()
            }
        currentCoroutineContext().ensureActive()
        val parts = finalEvent.content?.parts.orEmpty()
        exchange.finish(parts.singleOrNull()?.text)
    }
}

private class AmiAdkModel(
    private val exchange: ExperienceTurnExchange,
) : Model {
    override val name = "ami_deepseek"
    private val toolNames = exchange.tools.mapTo(mutableSetOf()) { it.name }

    override fun generateContent(
        request: LlmRequest,
        stream: Boolean,
    ) = flow {
        // The exchange sends AMI's original prompt, history and tool definitions to DeepSeek.
        val reply = exchange.next()
        val parts =
            buildList {
                reply.content?.let { add(Part(text = it)) }
                reply.toolCalls.forEach { add(Part(functionCall = adkCall(it))) }
            }
        emit(LlmResponse(content = Content(role = Role.MODEL, parts = parts)))
    }

    private fun adkCall(call: ExperienceChatCall): FunctionCall {
        val known = call.name in toolNames
        return FunctionCall(
            name = if (known) adkToolName(call.name) else UNKNOWN_TOOL,
            id = call.id,
            args =
                buildMap {
                    put(RAW_ARGUMENTS, call.arguments)
                    if (!known) put(ORIGINAL_NAME, call.name)
                },
        )
    }
}

private class AmiAdkTool(
    private val exchange: ExperienceTurnExchange,
    private val tool: ExperienceChatTool? = null,
) : BaseTool(tool?.name?.let(::adkToolName) ?: UNKNOWN_TOOL, tool?.description.orEmpty()) {
    override fun declaration(): FunctionDeclaration? =
        tool?.let {
            FunctionDeclaration(
                name = name,
                description = description,
                parameters =
                    Schema(
                        type = Type.OBJECT,
                        properties = mapOf(RAW_ARGUMENTS to Schema(type = Type.STRING)),
                        required = listOf(RAW_ARGUMENTS),
                    ),
            )
        }

    override suspend fun run(
        context: ToolContext,
        args: Map<String, Any?>,
    ): String {
        val call =
            ExperienceChatCall(
                id = checkNotNull(context.functionCallId),
                name = tool?.name ?: args.getValue(ORIGINAL_NAME) as String,
                arguments = args.getValue(RAW_ARGUMENTS) as String,
            )
        val result = exchange.execute(call)
        if (exchange.canFinishAfterTools()) context.actions.skipSummarization = true
        return result
    }
}

// ADK uses structured argument maps. Carry the raw JSON so AMI owns validation and deduplication.
private const val RAW_ARGUMENTS = "arguments"
private const val ORIGINAL_NAME = "name"
private const val UNKNOWN_TOOL = "ami_unknown_tool"

private fun adkToolName(name: String) = "ami_tool_$name"
