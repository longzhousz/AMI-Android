package com.longzhousz.ami.data

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Process
import android.provider.DocumentsContract
import com.longzhousz.ami.core.MusicQuery
import com.longzhousz.ami.core.Song
import com.longzhousz.ami.core.harness.HarnessContext
import com.longzhousz.ami.core.harness.HarnessObject
import com.longzhousz.ami.core.harness.HarnessOperation
import com.longzhousz.ami.core.harness.HarnessProvider
import com.longzhousz.ami.core.harness.HarnessResult
import com.longzhousz.ami.core.harness.MusicCandidate
import com.longzhousz.ami.core.harness.MusicCommit
import com.longzhousz.ami.core.harness.MusicOperations
import com.longzhousz.ami.core.harness.MusicSearch
import com.longzhousz.ami.core.harness.MusicSearchPage
import com.longzhousz.ami.core.harness.MusicSelection
import com.longzhousz.ami.core.harness.MusicTier
import com.longzhousz.ami.core.isCloudSong
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileNotFoundException

internal const val LOCAL_HARNESS_SOURCE = com.longzhousz.ami.MusicSource.LOCAL

internal fun localHarnessProvider(
    repository: LibraryRepository,
    submit: (List<Song>, Int) -> Boolean,
): HarnessProvider {
    val provider = LocalMusicOperations(repository, submit)
    val available: (HarnessContext) -> Boolean = { provider.available() }
    return HarnessProvider(
        LOCAL_HARNESS_SOURCE,
        "本地曲库",
        listOf(
            HarnessOperation(MusicOperations.Search, available = available, handler = provider::search),
            HarnessOperation(MusicOperations.LibrarySearch, available = available, handler = provider::search),
            HarnessOperation(MusicOperations.AlbumTracks, available = available, handler = provider::albumTracks),
            HarnessOperation(MusicOperations.PreparePlay, available = available) { _, selection -> provider.preparePlay(selection) },
        ),
        recheckMusicAvailabilityOnCommit = false,
        canReference = { _, targets -> provider.canReference(targets) },
    )
}

private class LocalMusicOperations(
    private val repository: LibraryRepository,
    private val submit: (List<Song>, Int) -> Boolean,
) {
    fun available(): Boolean {
        val library = repository.library.value
        if (library.hasFileBackedLocalTracks) return true
        val access = LocalMediaAccess(repository.context)
        return repository.roots().any(access::hasCurrentGrant) || library.localGrantRoots.any(access::hasCurrentGrant)
    }

    fun canReference(targets: List<HarnessObject>): Boolean {
        val library = repository.library.value
        val access = LocalMediaAccess(repository.context)
        return targets.all { target ->
            if (target.type == MusicOperations.ALBUM_TYPE) {
                library.albumsByKey[target.id]?.songs?.any(access::hasCurrentGrants) == true
            } else {
                library.songsById[target.id]?.let(access::hasCurrentGrants) == true
            }
        }
    }

    suspend fun search(
        context: HarnessContext,
        request: MusicSearch,
    ): HarnessResult<MusicSearchPage> =
        withContext(Dispatchers.IO) {
            repository.load()
            repository.loading.first { !it }
            val access = LocalMediaAccess(repository.context)
            val library = repository.library.value
            val query = MusicQuery(request.query)

            // A folder grant can disappear while searching. Exclude its rows before they share a batch with other folders.
            val stillGranted = access.submissionGrantCheck()

            fun readable(song: Song) = !song.isCloudSong() && access.canRead(song) && stillGranted(song)
            val matches =
                if (request.kind == MusicOperations.ALBUM_TYPE) {
                    library
                        .matchingAlbums(request.query)
                        .filter { album ->
                            ensureActive()
                            album.songs.any(::readable)
                        }.map {
                            MusicCandidate(
                                HarnessObject(LOCAL_HARNESS_SOURCE, MusicOperations.ALBUM_TYPE, it.key, context.account),
                                it.title,
                                it.artist,
                                "",
                                available = false,
                            )
                        }
                } else {
                    library
                        .matchingSongs(request.query)
                        .filter { song ->
                            ensureActive()
                            (request.tier != MusicTier.Favorites || song.favorite) && request.named?.matches(song.title, song.artist) != false && readable(song)
                        }.map { it.candidate(context.account) }
                }
            val ranked = query.ranked(matches, request.offset + request.limit + 1) { query.rank(it.title, it.artist) }
            HarnessResult.Complete(MusicSearchPage(ranked.drop(request.offset).take(request.limit), more = ranked.size > request.offset + request.limit))
        }

    suspend fun albumTracks(
        context: HarnessContext,
        candidate: MusicCandidate,
    ): HarnessResult<MusicSearchPage> =
        withContext(Dispatchers.IO) {
            val album = repository.library.value.albumsByKey[candidate.target.id] ?: return@withContext HarnessResult.Failed("local_access_unavailable")
            val access = LocalMediaAccess(repository.context)
            val rows =
                album.songs
                    .asSequence()
                    .filter {
                        !it.isCloudSong() && access.canRead(it)
                    }.take(11)
                    .map { it.candidate(context.account) }
                    .toList()
            HarnessResult.Complete(MusicSearchPage(rows.take(10), more = rows.size > 10))
        }

    private fun Song.candidate(account: Long) =
        MusicCandidate(
            HarnessObject(LOCAL_HARNESS_SOURCE, MusicOperations.TRACK_TYPE, id, account),
            title,
            artist,
            album,
            available = true,
        )

    suspend fun preparePlay(selection: MusicSelection): HarnessResult<MusicCommit> =
        withContext(Dispatchers.IO) {
            repository.load()
            repository.loading.first { !it }
            val library = repository.library.value
            val selectedId =
                selection.tracks[selection.index]
                    .takeIf { it.available }
                    ?.target
                    ?.id
            val selected = library.songsById[selectedId] ?: return@withContext HarnessResult.Failed("local_access_unavailable")
            val readable = LocalMediaAccess(repository.context)
            if (!readable.canRead(selected.sourceUri) || !readable.canOpen(selected.uri)) {
                return@withContext HarnessResult.Failed("local_access_unavailable")
            }
            val queue =
                selection.tracks.mapNotNull {
                    ensureActive()
                    library.songsById[it.target.id]?.takeIf { song ->
                        !song.isCloudSong() && readable.canRead(song)
                    }
                }
            if (queue.none { it.id == selectedId }) return@withContext HarnessResult.Failed("local_access_unavailable")
            HarnessResult.Complete(MusicCommit { submitPlay(queue, selected) })
        }

    private fun submitPlay(
        queue: List<Song>,
        selected: Song,
    ): HarnessResult<Unit> {
        val songs = repository.library.value.songsById
        val hasGrant = LocalMediaAccess(repository.context).submissionGrantCheck()
        val authorized =
            queue.filter { song ->
                val current = songs[song.id]
                current != null && current.uri == song.uri && current.sourceUri == song.sourceUri && hasGrant(current)
            }
        val index = authorized.indexOfFirst { it.id == selected.id }
        if (index == -1) return HarnessResult.Failed("local_access_unavailable")
        return if (submit(authorized, index)) HarnessResult.Submitted(Unit) else HarnessResult.Failed("playback_unavailable")
    }
}

internal class LocalMediaAccess(
    private val context: Context,
) {
    private val preparationGrants = mutableMapOf<String, Boolean>()

    // CUE recordings need both grants. Ordinary tracks have just one URI to check.
    fun canRead(song: Song): Boolean = canRead(song.sourceUri) && (song.sourceUri == song.uri || canRead(song.uri))

    fun canRead(rawUri: String): Boolean {
        val uri = Uri.parse(rawUri)
        return when (uri.scheme) {
            ContentResolver.SCHEME_FILE -> uri.path?.let { File(it).canRead() } == true
            ContentResolver.SCHEME_CONTENT -> checkContentGrant(rawUri, uri, preparationGrants)
            else -> false
        }
    }

    fun canOpen(rawUri: String): Boolean =
        try {
            context.contentResolver.openAssetFileDescriptor(Uri.parse(rawUri), "r")?.use { true } == true
        } catch (_: FileNotFoundException) {
            false
        } catch (_: SecurityException) {
            false
        }

    fun hasCurrentGrants(song: Song): Boolean = hasGrants(song, grants = null)

    fun hasCurrentGrant(rawUri: String): Boolean = hasGrant(rawUri, grants = null)

    /** Create one fresh check for the prepared queue, including denied targets. */
    fun submissionGrantCheck(): (Song) -> Boolean {
        val grants = mutableMapOf<String, Boolean>()
        return { song -> hasGrants(song, grants) }
    }

    private fun hasGrants(
        song: Song,
        grants: MutableMap<String, Boolean>?,
    ): Boolean =
        !song.isCloudSong() &&
            hasGrant(song.sourceUri, grants) &&
            (song.uri == song.sourceUri || hasGrant(song.uri, grants))

    private fun hasGrant(
        rawUri: String,
        grants: MutableMap<String, Boolean>?,
    ): Boolean {
        val uri = Uri.parse(rawUri)
        return when (uri.scheme) {
            // File readability was checked off Main during preparation.
            ContentResolver.SCHEME_FILE -> true

            ContentResolver.SCHEME_CONTENT -> checkContentGrant(rawUri, uri, grants)

            else -> false
        }
    }

    private fun checkContentGrant(
        rawUri: String,
        uri: Uri,
        grants: MutableMap<String, Boolean>?,
    ): Boolean {
        val target = if (DocumentsContract.isTreeUri(uri)) rawUri.substringBefore("/document/") else rawUri
        return grants?.getOrPut(target) { hasReadPermission(target) } ?: hasReadPermission(target)
    }

    private fun hasReadPermission(target: String): Boolean = context.checkUriPermission(Uri.parse(target), Process.myPid(), Process.myUid(), Intent.FLAG_GRANT_READ_URI_PERMISSION) == PackageManager.PERMISSION_GRANTED
}
