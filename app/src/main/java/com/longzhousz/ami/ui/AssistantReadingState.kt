package com.longzhousz.ami.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.longzhousz.ami.ExperienceChatMessage

internal data class AssistantReadingPosition(
    val messageId: Long = 0L,
    val offset: Int = 0,
    val latestReadId: Long = 0L,
    val atEnd: Boolean = true,
) {
    fun scrollTarget(
        messages: List<ExperienceChatMessage>,
        restore: Boolean,
        follow: Boolean,
    ): AssistantScrollTarget? {
        if (messages.isEmpty()) return null
        if (follow) return AssistantScrollTarget(messages.size)
        if (messageId == 0L) return null
        val anchor = messages.indexOfFirst { it.id == messageId }
        if (anchor >= 0) return if (restore) AssistantScrollTarget(anchor, offset) else null

        val next = messages.indexOfFirst { it.id > messageId }
        return AssistantScrollTarget(if (next >= 0) next else messages.lastIndex)
    }
}

internal data class AssistantScrollTarget(
    val index: Int,
    val offset: Int = 0,
)

/** Viewport metadata for the live conversation, shared across panel openings. */
@Stable
internal class AssistantReadingState(
    initialPosition: AssistantReadingPosition = AssistantReadingPosition(),
    initialTitleHidden: Boolean = false,
) {
    var position by mutableStateOf(initialPosition)
        private set
    var titleHidden by mutableStateOf(initialTitleHidden)
        private set
    var followRequest by mutableIntStateOf(0)
        private set
    private var consumedFollowRequest = 0
    private var followingTurnId: Long? = null

    fun showTitle(show: Boolean) {
        titleHidden = !show
    }

    fun followSentTurn(userMessageId: Long) {
        followingTurnId = userMessageId
        followLatest()
    }

    fun stopFollowingTurn() {
        followingTurnId = null
    }

    fun followsTurnUpdate(
        latestId: Long,
        running: Boolean,
    ): Boolean {
        val sent = followingTurnId ?: return false
        if (latestId < sent) return false
        if (!running) stopFollowingTurn()
        return true
    }

    fun followLatest() {
        followRequest++
    }

    fun consumeFollowRequest(request: Int): Boolean {
        if (request == consumedFollowRequest) return false
        consumedFollowRequest = request
        return true
    }

    fun updateViewport(
        messageId: Long,
        offset: Int,
        endId: Long?,
    ) {
        position = AssistantReadingPosition(messageId, offset, maxOf(position.latestReadId, endId ?: 0L), atEnd = endId != null)
    }
}

@Composable
internal fun rememberAssistantReadingState(sessionId: String): AssistantReadingState {
    val saver =
        remember(sessionId) {
            listSaver<AssistantReadingState, Any>(
                save = {
                    val position = it.position
                    listOf(sessionId, position.messageId, position.offset, position.latestReadId, position.atEnd, it.titleHidden)
                },
                restore = {
                    if (it[0] == sessionId) {
                        AssistantReadingState(
                            AssistantReadingPosition(it[1] as Long, it[2] as Int, it[3] as Long, it[4] as Boolean),
                            it.getOrNull(5) as? Boolean ?: false,
                        )
                    } else {
                        null
                    }
                },
            )
        }
    return rememberSaveable(sessionId, saver = saver) { AssistantReadingState() }
}
