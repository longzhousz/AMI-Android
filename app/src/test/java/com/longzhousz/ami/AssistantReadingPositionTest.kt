package com.longzhousz.ami

import com.longzhousz.ami.ui.AssistantReadingPosition
import com.longzhousz.ami.ui.AssistantScrollTarget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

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
    fun openingThePanelRestoresBothThePartiallyScrolledHeadingAndAnOldMessage() {
        val items = messages(2, 3, 4)
        val atHeading = AssistantReadingPosition(messageId = 0, offset = 9, latestReadId = 2, atEnd = false)
        assertEquals(AssistantScrollTarget(0, 9), atHeading.scrollTarget(items, restore = true, follow = false, hasHeader = true))
        assertEquals(AssistantScrollTarget(2, 17), reading.scrollTarget(items, restore = true, follow = false, hasHeader = true))
        assertEquals(AssistantScrollTarget(4), reading.scrollTarget(items, restore = false, follow = true, hasHeader = true))
    }

    private fun messages(vararg ids: Long) = ids.map { ExperienceChatMessage(ExperienceChatMessageKind.ASSISTANT, "same", id = it) }
}
