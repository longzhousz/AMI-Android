package com.longzhousz.ami

import com.longzhousz.ami.data.ExperienceChatCall
import com.longzhousz.ami.data.ExperienceChatReply

/** Both runtimes use the same model requests and the same native tool commit boundary. */
internal interface ExperienceTurnExchange {
    val tools: List<ExperienceChatTool>

    suspend fun next(): ExperienceChatReply

    suspend fun execute(call: ExperienceChatCall): String

    fun canFinishAfterTools(): Boolean = false

    fun finish(content: String?)
}

internal fun interface ExperienceTurnRuntime {
    suspend fun run(exchange: ExperienceTurnExchange)
}

internal object KotlinExperienceTurnRuntime : ExperienceTurnRuntime {
    override suspend fun run(exchange: ExperienceTurnExchange) {
        while (true) {
            val reply = exchange.next()
            if (reply.toolCalls.isEmpty()) {
                exchange.finish(reply.content)
                return
            }
            for (call in reply.toolCalls) exchange.execute(call)
            if (exchange.canFinishAfterTools()) {
                exchange.finish(null)
                return
            }
        }
    }
}
