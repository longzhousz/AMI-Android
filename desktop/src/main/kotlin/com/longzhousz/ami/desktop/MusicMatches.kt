package com.longzhousz.ami.desktop

import com.longzhousz.ami.MusicLookup
import com.longzhousz.ami.core.Album
import com.longzhousz.ami.core.CloudPlaylist
import com.longzhousz.ami.core.MusicQuery
import com.longzhousz.ami.core.MusicTitleQuery
import com.longzhousz.ami.core.Song
import com.longzhousz.ami.core.searchDocument
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

internal sealed interface MusicHit {
    val title: String
    val artist: String

    class Track(
        val song: Song,
        val available: Boolean = true,
    ) : MusicHit {
        override val title get() = song.title
        override val artist get() = song.artist
    }

    class LocalAlbum(
        val album: Album,
    ) : MusicHit {
        override val title get() = album.title
        override val artist get() = album.artist
    }

    class OnlineAlbum(
        val album: CloudPlaylist,
    ) : MusicHit {
        override val title get() = album.title
        override val artist get() = album.artist
    }
}

private const val MAX_RESULTS = 60

/** A limited result can be reviewed but cannot establish a unique recording. */
internal class MusicMatches(
    val items: List<MusicHit>,
    val limited: Boolean,
) {
    fun uniqueTrack(target: MusicTitleQuery): MusicHit.Track? {
        if (limited) return null
        val hit = items.singleOrNull { it is MusicHit.Track && target.matches(it.title, it.artist) } as? MusicHit.Track ?: return null
        return hit.takeIf { it.available && target.matches(it.title, it.artist, exact = true) }
    }

    companion object {
        fun album(songs: List<Song>) = MusicMatches(songs.take(MAX_RESULTS).map { MusicHit.Track(it) }, songs.size > MAX_RESULTS)
    }
}

/** Scan the immutable source on a worker and keep only a bounded prefix of each relevance rank. */
internal suspend fun LibrarySnapshot.lookup(request: MusicLookup): MusicMatches =
    withContext(Dispatchers.Default) {
        val query = MusicQuery(request.query)
        val rows =
            if (request.album) {
                val matches =
                    sceneSources.albums().asSequence().filter {
                        ensureActive()
                        query.matches(MusicQuery.normalize("${it.title} ${it.artist}"))
                    }
                query.ranked(matches, MAX_RESULTS + 1) { query.rank(it.title, it.artist) }.map { MusicHit.LocalAlbum(it) }
            } else {
                val matches =
                    songs.asSequence().filter {
                        ensureActive()
                        query.matches(it.searchDocument())
                    }
                query.ranked(matches, MAX_RESULTS + 1) { query.rank(it.title, it.artist) }.map { MusicHit.Track(it) }
            }
        MusicMatches(rows.take(MAX_RESULTS), rows.size > MAX_RESULTS)
    }
