package com.longzhousz.ami.data

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Process
import android.provider.DocumentsContract
import com.longzhousz.ami.core.Song
import com.longzhousz.ami.core.harness.HarnessCaller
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
import com.longzhousz.ami.core.isCloudSong
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileNotFoundException

private const val LOCAL_HARNESS_SOURCE = "local"

internal fun localHarnessProvider(
    repository: LibraryRepository,
    submit: (List<Song>, Int) -> Boolean,
): HarnessProvider {
    val provider = LocalMusicOperations(repository, submit)
    val available: (HarnessContext) -> Boolean = { it.caller == HarnessCaller.Assistant && provider.available() }
    return HarnessProvider(
        LOCAL_HARNESS_SOURCE,
        "本地曲库",
        listOf(
            HarnessOperation(MusicOperations.Search, available = available, handler = provider::search),
            HarnessOperation(MusicOperations.PreparePlay, available = available) { _, selection -> provider.preparePlay(selection) },
        ),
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
        val songs = repository.library.value.songsById
        val access = LocalMediaAccess(repository.context)
        return targets.all { songs[it.id]?.let(access::hasCurrentGrants) == true }
    }

    suspend fun search(
        context: HarnessContext,
        request: MusicSearch,
    ): HarnessResult<MusicSearchPage> =
        withContext(Dispatchers.IO) {
            repository.load()
            repository.loading.first { !it }
            val readable = LocalMediaAccess(repository.context)
            val tracks =
                repository.library.value
                    .matchingSongs(request.query)
                    .filter { song ->
                        ensureActive()
                        !song.isCloudSong() && readable.canRead(song.sourceUri) && readable.canRead(song.uri)
                    }.drop(request.offset)
                    .take(request.limit)
                    .filter(readable::hasCurrentGrants)
                    .map {
                        MusicCandidate(
                            HarnessObject(LOCAL_HARNESS_SOURCE, MusicOperations.TRACK_TYPE, it.id, context.account),
                            it.title,
                            it.artist,
                            it.album,
                            available = true,
                        )
                    }.toList()
            HarnessResult.Complete(MusicSearchPage(tracks))
        }

    suspend fun preparePlay(selection: MusicSelection): HarnessResult<MusicCommit> =
        withContext(Dispatchers.IO) {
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
                        !song.isCloudSong() && readable.canRead(song.sourceUri) && readable.canRead(song.uri)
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
        val access = LocalMediaAccess(repository.context)
        val authorized =
            queue.filter { song ->
                val current = songs[song.id]
                current != null && current.uri == song.uri && current.sourceUri == song.sourceUri && access.hasCurrentGrants(current)
            }
        val index = authorized.indexOfFirst { it.id == selected.id }
        if (index == -1) return HarnessResult.Failed("local_access_unavailable")
        return if (submit(authorized, index)) HarnessResult.Submitted(Unit) else HarnessResult.Failed("playback_unavailable")
    }
}

internal class LocalMediaAccess(
    private val context: Context,
) {
    private val readableTrees = mutableMapOf<String, Boolean>()

    fun canRead(rawUri: String): Boolean {
        val uri = Uri.parse(rawUri)
        return when (uri.scheme) {
            ContentResolver.SCHEME_FILE -> uri.path?.let { File(it).canRead() } == true
            ContentResolver.SCHEME_CONTENT -> readableTrees.getOrPut(tree(rawUri, uri)) { hasCurrentGrant(rawUri) }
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

    fun hasCurrentGrants(song: Song): Boolean = !song.isCloudSong() && hasCurrentGrant(song.sourceUri) && (song.uri == song.sourceUri || hasCurrentGrant(song.uri))

    fun hasCurrentGrant(rawUri: String): Boolean {
        val uri = Uri.parse(rawUri)
        return when (uri.scheme) {
            ContentResolver.SCHEME_FILE -> {
                true
            }

            // File readability was checked off Main during preparation.
            ContentResolver.SCHEME_CONTENT -> {
                context.checkUriPermission(Uri.parse(tree(rawUri, uri)), Process.myPid(), Process.myUid(), Intent.FLAG_GRANT_READ_URI_PERMISSION) ==
                    PackageManager.PERMISSION_GRANTED
            }

            else -> {
                false
            }
        }
    }

    private fun tree(
        rawUri: String,
        uri: Uri,
    ): String = if (DocumentsContract.isTreeUri(uri)) rawUri.substringBefore("/document/") else rawUri
}
