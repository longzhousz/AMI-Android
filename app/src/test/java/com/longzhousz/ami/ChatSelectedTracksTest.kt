package com.longzhousz.ami

import com.longzhousz.ami.core.Song
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatSelectedTracksTest {
    @Test fun reviewRetainsBothVersionSuffixesWhileAttachmentsAndReceiptsKeepTheirBudget() {
        val head = "乐".repeat(63)
        val prefix = head + "🎻" + "章".repeat(43)
        val localSong = Song("local-recording", "file:///fixture", folder = "fixture", title = "\n${prefix}现场版", artist = "\t艺人", album = "专辑")
        val cloudSong = localSong.copy(id = "netease:723", uri = "ami-cloud://song/723", title = "${prefix}录音室版\uD800")
        val cloud = checkNotNull(ChatSelectedTrack.from(4, cloudSong))
        val local = checkNotNull(ChatSelectedTrack.from(4, localSong))
        val selection = ChatTrackSelection(listOf(cloud, local))

        assertEquals(listOf("${prefix}录音室版", "${prefix}现场版"), selection.tracks.map { it.title })
        assertEquals("♫ ${prefix}录音室版、${prefix}现场版", selection.displaySummary())
        assertEquals(listOf("netease:723", "local-recording"), selection.tracks.map { it.songId })
        listOf(8, 24, 64, 128).forEach { width ->
            val rows = selection.modelRows(width)
            assertEquals(2, rows.length())
            selection.tracks.forEachIndexed { index, track ->
                val row = rows.getJSONObject(index)
                assertEquals(index + 1, row.getInt("number"))
                assertEquals(track.source, row.getString("source"))
                assertEquals(head.take(width), row.getString("title"))
                assertEquals("艺人", row.getString("artist"))
            }
        }
        val candidates = selection.tracks.map(ChatSelectedTrack::playlistCandidate)
        assertEquals(listOf("723", "local-recording"), candidates.map { it.target.id })
        assertEquals(listOf("netease", "local"), candidates.map { it.target.providerId })
        assertTrue(candidates.all { it.title == head && it.target.account == 4L })
    }

    @Test fun generatedPlaylistNamesUseTheSharedAlbumOrFirstTitleWithinTheOriginalBudget() {
        val head = "曲".repeat(63)
        val title = "$head🎵标题"
        val album = "唱片".repeat(50)
        val song = Song("recording", "file:///fixture", folder = "fixture", title = title, album = album)
        val first = checkNotNull(ChatSelectedTrack.from(9, song))
        val second = first.copy(songId = "second", title = "另一首")
        val selection = ChatTrackSelection(listOf(first, second))

        assertEquals("${album.take(64)}选曲", selection.defaultName(selection.tracks))
        assertEquals("${head}选曲", selection.defaultName(listOf(first, second.copy(album = "另一张"))))
        assertEquals("对话选曲", selection.defaultName(listOf(first.copy(title = "", album = "未知专辑"))))
    }
}
