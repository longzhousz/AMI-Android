package com.longzhousz.ami.ui

import com.longzhousz.ami.CHAT_SELECTION_LIMIT
import com.longzhousz.ami.core.CloudTrack
import org.junit.Assert.*
import org.junit.Test

class UnifiedSearchResultsTest {
    private fun track(id: Int) = CloudTrack("$id", "$id", "归途", "同一歌手", "原版", 200_000, null, true)

    @Test fun favoritesAndCollectionsShareRecordingsButKeepVersionsAndStableNumbers() {
        val original = track(1)
        val hidden = track(2).copy(available = false)
        val live = track(3).copy(album = "现场录音", releaseYear = 2008)
        val matches = mergeSearchRecordings(listOf(original, hidden), listOf(live, original))
        assertEquals(listOf(original, hidden, live), matches)
        val selection = matches.searchPicks()
        assertEquals(listOf("netease:1", "netease:3"), selection.map { it.id })
        assertEquals("同一歌手 · 现场录音 · 2008", selection[1].searchSubtitle())
        assertEquals("同一歌手 · 原版", selection[0].searchSubtitle())
    }

    @Test fun numberedSelectionKeepsOnlyTheVisibleGroupUpToTheAttachmentLimit() {
        val matches = (1..100).map(::track)
        assertEquals(listOf("netease:1", "netease:2"), matches.take(2).searchPicks().map { it.id })
        assertEquals(CHAT_SELECTION_LIMIT, matches.searchPicks().size)
        assertEquals("netease:$CHAT_SELECTION_LIMIT", matches.searchPicks().last().id)
    }
}
