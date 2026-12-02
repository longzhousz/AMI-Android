package com.longzhousz.ami.data

import com.longzhousz.ami.OnlinePlaySubmission
import com.longzhousz.ami.core.CloudLibraryState
import com.longzhousz.ami.core.CloudPlaylist
import com.longzhousz.ami.core.CloudTrack
import com.longzhousz.ami.core.MusicQuery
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
import com.longzhousz.ami.core.harness.MusicTier
import kotlinx.coroutines.flow.last

internal const val NETEASE_HARNESS_SOURCE = "netease"

internal fun neteaseHarnessProvider(
    cloud: CloudMusic,
    library: (() -> CloudLibraryState)? = null,
    submit: (OnlineQueueSelection, Long) -> OnlinePlaySubmission,
): HarnessProvider {
    val provider = NeteaseMusicOperations(cloud, submit)
    return HarnessProvider(
        NETEASE_HARNESS_SOURCE,
        "网易云",
        listOf(
            HarnessOperation(
                MusicOperations.Search,
                available = { cloud.isAgentAccountCurrent(it.account) || (it.caller == HarnessCaller.Bridge && !cloud.direct) },
                handler = provider::search,
            ),
            HarnessOperation(
                MusicOperations.PreparePlay,
                available = { cloud.isAgentAccountCurrent(it.account) },
                handler = provider::preparePlay,
            ),
        ) +
            buildList {
                val available: (HarnessContext) -> Boolean = { cloud.isAgentAccountCurrent(it.account) }
                add(
                    HarnessOperation(MusicOperations.AlbumSearch, available = available) { context, request ->
                        val (albums, more) = cloud.searchAlbums(request.query, request.offset, context.account)
                        HarnessResult.Complete(MusicSearchPage(albums.take(request.limit).map { it.candidate(context.account) }, more = more || albums.size > request.limit))
                    },
                )
                add(
                    HarnessOperation(MusicOperations.AlbumTracks, available = available) { context, candidate ->
                        val album = candidate.native as? CloudPlaylist
                        if (album == null || album.kind != "album" || album.id != candidate.target.id) {
                            HarnessResult.Failed("online_stale_results")
                        } else {
                            val page = cloud.collectionTracksForAgent(album, 0, context.account)
                            HarnessResult.Complete(MusicSearchPage(page.tracks.take(10).map { it.harnessCandidate(context.account) }, more = page.more || page.tracks.size > 10))
                        }
                    },
                )
                if (library != null) {
                    add(
                        HarnessOperation(MusicOperations.LibrarySearch, available = available) { context, request ->
                            cloud.searchDirectory(request, context.account, library())
                        },
                    )
                }
            },
    )
}

private fun CloudPlaylist.candidate(account: Long) =
    MusicCandidate(
        HarnessObject(NETEASE_HARNESS_SOURCE, MusicOperations.ALBUM_TYPE, id, account),
        title,
        artist,
        "",
        available = false,
        native = this,
    )

private suspend fun CloudMusic.searchDirectory(
    request: MusicSearch,
    session: Long,
    shelf: CloudLibraryState,
): HarnessResult<MusicSearchPage> {
    requireAgentAccount(session)
    val state = shelf.takeIf { it.session == session }
    val favorites = request.tier == MusicTier.Favorites
    val albumQuery = request.kind == MusicOperations.ALBUM_TYPE
    val query = MusicQuery(request.query)
    if (!favorites && albumQuery) return HarnessResult.Complete(MusicSearchPage(emptyList()))
    val albums = if (!favorites) emptyList() else state?.takeIf { it.albumsLoaded && it.albumsError == null }?.albums ?: albums(session)
    val matches =
        if (albumQuery) {
            albums.asSequence().filter { query.matches(MusicQuery.normalize("${it.title} ${it.artist}")) }.map { it.candidate(session) }
        } else {
            val saved = state?.takeIf { it.playlistsLoaded && it.playlistsError == null }
            val lists = if (saved != null) saved.createdPlaylists + listOfNotNull(saved.library.liked) else playlists(session)
            val collections = if (favorites) lists.filter { it.kind == "liked" } else lists.filter { it.kind == "created" }

            suspend fun searchRows(
                sources: List<CloudPlaylist>,
                hearts: Boolean,
            ): CloudLibrarySearchResult = searchPersonalLibrary(sources, request.query, session, favorites = hearts).last()
            val pages =
                buildList {
                    if (collections.isNotEmpty()) add(searchRows(collections, favorites))
                    if (favorites && albums.isNotEmpty()) add(searchRows(albums, false))
                }
            if (pages.any { it.failedOffsets.isNotEmpty() || it.tracksLimited }) return HarnessResult.Failed("music_library_incomplete")
            pages
                .asSequence()
                .flatMap { it.tracks.asSequence() }
                .distinctBy { it.id }
                .map { it.harnessCandidate(session) }
        }
    val ranked = query.ranked(matches.filter { request.named?.matches(it.title, it.artist) != false }, request.limit + 1) { query.rank(it.title, it.artist) }
    requireAgentAccount(session)
    return HarnessResult.Complete(MusicSearchPage(ranked.take(request.limit), more = ranked.size > request.limit))
}

internal fun CloudTrack.harnessCandidate(account: Long) =
    MusicCandidate(
        HarnessObject(NETEASE_HARNESS_SOURCE, MusicOperations.TRACK_TYPE, id, account),
        title,
        artist,
        album,
        available,
        native = this,
    )

private class NeteaseMusicOperations(
    private val cloud: CloudMusic,
    private val submit: (OnlineQueueSelection, Long) -> OnlinePlaySubmission,
) {
    suspend fun search(
        context: HarnessContext,
        request: MusicSearch,
    ): HarnessResult<MusicSearchPage> =
        try {
            val page =
                if (cloud.direct) {
                    cloud.searchForAgent(request.query, request.offset, context.account)
                } else {
                    cloud.search(request.query, request.offset)
                }
            val bridge = context.caller == HarnessCaller.Bridge
            val tracks =
                if (bridge) {
                    page.tracks
                } else {
                    page.tracks
                        .asSequence()
                        .distinctBy { it.id }
                        .filter { request.named?.matches(it.title, it.artist) != false }
                        .take(request.limit + 1)
                        .toList()
                }
            HarnessResult.Complete(
                MusicSearchPage((if (bridge) tracks else tracks.take(request.limit)).map { it.harnessCandidate(context.account) }, page.nextOffset, page.more || (!bridge && tracks.size > request.limit), native = page.takeIf { bridge }),
            )
        } catch (_: StaleOnlineAccount) {
            HarnessResult.Failed("online_stale_account")
        } catch (_: NeteaseLoginExpired) {
            HarnessResult.Failed("online_login_required")
        }

    suspend fun preparePlay(
        context: HarnessContext,
        selection: MusicSelection,
    ): HarnessResult<MusicCommit> {
        return try {
            cloud.requireAgentAccount(context.account)
            if (selection.tracks.getOrNull(selection.index)?.available != true) return HarnessResult.Failed("online_track_unavailable")
            val tracks =
                selection.tracks.map { candidate ->
                    (candidate.native as? CloudTrack)?.takeIf { it.id == candidate.target.id }
                        ?: return HarnessResult.Failed("online_track_unavailable")
                }
            val track = tracks.getOrNull(selection.index) ?: return HarnessResult.Failed("online_invalid_number")
            if (!cloud.verifyAgentTrack(track, context.account)) return HarnessResult.Failed("online_track_unavailable")
            val queue = cloud.preparePlayback(tracks, selection.index, session = context.account)
            HarnessResult.Complete(MusicCommit { submitPlay(queue, context.account) })
        } catch (_: StaleOnlineAccount) {
            HarnessResult.Failed("online_stale_account")
        } catch (_: NeteaseLoginExpired) {
            HarnessResult.Failed("online_login_required")
        } catch (_: IllegalArgumentException) {
            HarnessResult.Failed("online_track_unavailable")
        }
    }

    private fun submitPlay(
        selection: OnlineQueueSelection,
        session: Long,
    ): HarnessResult<Unit> =
        try {
            cloud.withAgentAccount(session) {
                val submission = submit(selection, session)
                if (submission == OnlinePlaySubmission.Submitted) HarnessResult.Submitted(Unit) else HarnessResult.Failed(submission.code)
            }
        } catch (_: StaleOnlineAccount) {
            HarnessResult.Failed("online_stale_account")
        } catch (_: NeteaseLoginExpired) {
            HarnessResult.Failed("online_login_required")
        }
}
