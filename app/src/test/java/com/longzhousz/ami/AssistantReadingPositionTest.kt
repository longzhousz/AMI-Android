package com.longzhousz.ami

import com.longzhousz.ami.core.ListeningBrief
import com.longzhousz.ami.core.ListeningFigures
import com.longzhousz.ami.core.SongBrief
import com.longzhousz.ami.core.dates
import com.longzhousz.ami.ui.AssistantReadingPosition
import com.longzhousz.ami.ui.AssistantReadingState
import com.longzhousz.ami.ui.AssistantScrollTarget
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

class AssistantReadingPositionTest {
    private val reading = AssistantReadingPosition(messageId = 3, offset = 17, latestReadId = 5, atEnd = false)

    @Test
    fun keepsTheOffsetOfTheSurvivingAnchorAfterEarlierMessagesAreTrimmed() {
        val remaining = messages(2, 3, 4, 5, 6)
        assertEquals(AssistantScrollTarget(index = 1, offset = 17), reading.scrollTarget(remaining, restore = true, follow = false))
        assertNull(reading.scrollTarget(remaining, restore = false, follow = false))
    }

    @Test
    fun missingAnchorFallsForwardToTheNextRetainedMessageOrBackToTheNewest() {
        assertEquals(AssistantScrollTarget(1), reading.scrollTarget(messages(2, 4, 5), restore = false, follow = false))
        assertEquals(AssistantScrollTarget(1), reading.scrollTarget(messages(1, 2), restore = true, follow = false))
        assertNull(reading.scrollTarget(emptyList(), restore = true, follow = false))
    }

    @Test
    fun followingTargetsTheEndMarkerPastEvenATallLastMessage() {
        assertEquals(AssistantScrollTarget(3), reading.scrollTarget(messages(3, 4, 5), restore = false, follow = true))
    }

    @Test
    fun newChoicesOpenAtTheFirstOptionWithoutLosingTheReadingPosition() {
        val page = DisplayedQueue("q1", listOf(QueueReplyTrack(1, "A", false)), nextOffset = 1)
        val choices = ExperienceChatMessage(ExperienceChatMessageKind.RECEIPT, "", code = "queue_first_page", playbackPage = page, id = 6)
        val thread = messages(3, 4, 5) + choices
        val state = AssistantReadingState(reading)
        assertEquals(AssistantScrollTarget(4), state.position.scrollTarget(thread, restore = false, follow = true, hasHeader = true))
        assertNull(state.position.scrollTarget(thread, restore = false, follow = false))
        state.updateViewport(6, 42, endId = null)
        assertEquals(6L, state.position.latestReadId)
        assertEquals(AssistantScrollTarget(3, 42), state.position.scrollTarget(thread, restore = true, follow = false))
        state.updateViewport(6, 700, endId = 6)
        assertEquals(AssistantScrollTarget(4), state.position.scrollTarget(thread, restore = true, follow = true))
        val help = choices.copy(id = 7, code = "playback_help", playbackPage = null)
        assertEquals(AssistantScrollTarget(4), state.position.scrollTarget(thread + help, restore = false, follow = true))
    }

    @Test
    fun openingThePanelRestoresBothThePartiallyScrolledHeadingAndAnOldMessage() {
        val items = messages(2, 3, 4)
        val atHeading = AssistantReadingPosition(messageId = 0, offset = 9, latestReadId = 2, atEnd = false)
        assertEquals(AssistantScrollTarget(0, 9), atHeading.scrollTarget(items, restore = true, follow = false, hasHeader = true))
        assertEquals(AssistantScrollTarget(2, 17), reading.scrollTarget(items, restore = true, follow = false, hasHeader = true))
        assertEquals(AssistantScrollTarget(4), reading.scrollTarget(items, restore = false, follow = true, hasHeader = true))
    }

    @Test
    fun listeningAndRecommendationCardsOpenAtTheirHeading() {
        val question = requireNotNull(parseListeningQuestion("本周听了多久"))
        val report = ListeningBrief(question, question.span.dates(LocalDate.of(2026, 12, 29)), ListeningFigures(0, 0, 0, 0, 0, 0, 0, null))
        val request = requireNotNull(SongBrief.from("AI 选歌 慢跑"))
        val suggestions = requireNotNull(request.parse("""{"question":"更喜欢哪种节奏？"}"""))
        val choices = AdviceOptions(suggestions, ExperienceChatContext(0L, 1L, JSONObject()))
        val message = ExperienceChatMessage(ExperienceChatMessageKind.ASSISTANT, "", id = 6)
        for (latest in listOf(message.copy(listening = report), message.copy(advice = choices))) {
            assertEquals(AssistantScrollTarget(2), reading.scrollTarget(messages(4, 5) + latest, restore = false, follow = true))
        }
    }

    private fun messages(vararg ids: Long) = ids.map { ExperienceChatMessage(ExperienceChatMessageKind.ASSISTANT, "same", id = it) }
}
