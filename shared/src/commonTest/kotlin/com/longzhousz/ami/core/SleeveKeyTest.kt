package com.longzhousz.ami.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

class SleeveKeyTest {
    @Test fun localTracksUseTheSameIdentityAsTheirAlbumIncludingCompilationsAndDiscFolders() {
        val first = Song("a", "file:a", folder = "Music/CD 1", title = "One", album = "  Test   LP ", artist = "One artist")
        val second = first.copy(id = "b", folder = "Music/Disc 2", title = "Two", album = "test lp", artist = "Another artist")
        val folderAlbum = albumsOf(listOf(first, second)).single()
        assertEquals(folderAlbum.sleeveKey(), first.sleeveKey())
        assertEquals(first.sleeveKey(), second.sleeveKey())
        assertNotEquals(first.sleeveKey(), first.copy(folder = "Other").sleeveKey())

        val tagged = first.copy(albumArtist = "  Various   Artists ")
        assertEquals(tagged.sleeveKey(), second.copy(albumArtist = "various artists", folder = "Elsewhere").sleeveKey())
        assertNotEquals(tagged.sleeveKey(), tagged.copy(albumArtist = "Another artist").sleeveKey())
    }

    @Test fun neteaseTracksAndAlbumCardsKeepOneIdentityWithoutMergingUnrelatedCollections() {
        val track = CloudTrack("42", "42", "First", "A", "Test LP", 1, null, true, albumId = "17")
        val album = CloudPlaylist("17", "Another edition title", null, 2, "album")
        assertEquals(album.sleeveKey(), track.sleeveKey())
        assertEquals(track.sleeveKey(), track.song().sleeveKey())
        assertNotEquals(track.sleeveKey(), track.copy(albumId = "18").sleeveKey())
        assertNotEquals(album.sleeveKey(), album.copy(kind = "playlist").sleeveKey())

        val unknownId = track.copy(albumId = "0")
        assertEquals(unknownId.sleeveKey(), album.copy(id = "", title = " TEST  LP ").sleeveKey())
        val unknownAlbum = unknownId.copy(album = "未知专辑")
        assertEquals(unknownAlbum.sleeveKey(), unknownAlbum.song().sleeveKey())
        assertNotEquals(unknownAlbum.sleeveKey(), unknownAlbum.copy(id = "43").sleeveKey())
    }
}
