package com.longzhousz.ami

import com.longzhousz.ami.core.MusicQuery
import com.longzhousz.ami.core.harness.HarnessCapability
import com.longzhousz.ami.core.harness.HarnessContext
import com.longzhousz.ami.core.harness.HarnessFailure
import com.longzhousz.ami.core.harness.HarnessKernel
import com.longzhousz.ami.core.harness.HarnessKey
import com.longzhousz.ami.core.harness.HarnessResult
import com.longzhousz.ami.core.harness.MusicCandidate
import com.longzhousz.ami.core.harness.MusicOperations
import com.longzhousz.ami.core.harness.MusicSearch
import com.longzhousz.ami.core.harness.MusicSearchPage
import com.longzhousz.ami.core.harness.MusicTier
import com.longzhousz.ami.data.LOCAL_HARNESS_SOURCE
import com.longzhousz.ami.data.NETEASE_HARNESS_SOURCE
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Directory sync and a public keyword lookup have separate capabilities. Only a completed empty layer falls through. */
internal suspend fun HarnessKernel.discover(
    request: MusicSearch,
    context: HarnessContext,
    catalog: List<HarnessCapability>,
    source: String?,
    publicOnly: Boolean,
): HarnessResult<MusicSearchPage> =
    withContext(Dispatchers.IO) {
        val visible = catalog.filter { source == null || it.providerId == source }
        val sources = visible.filter { it.key == MusicOperations.Search }.map { it.providerId }
        if (sources.isEmpty()) return@withContext HarnessResult.Failed(HarnessFailure.UNAVAILABLE)
        val librarySources = sources.filter { visible.includes(it, MusicOperations.LibrarySearch) }
        if (!publicOnly) {
            for (tier in listOf(MusicTier.Personal, MusicTier.Favorites)) {
                val result = readDirectoryTier(librarySources, context, request.copy(tier = tier))
                if (result !is HarnessResult.Complete || result.value.tracks.isNotEmpty()) return@withContext result
            }
        }
        val publicKey = if (request.kind == MusicOperations.ALBUM_TYPE) MusicOperations.AlbumSearch else MusicOperations.Search
        val publicSources = sources.filter { it != LOCAL_HARNESS_SOURCE && visible.includes(it, publicKey) }.sortedBy { it != NETEASE_HARNESS_SOURCE }
        for (provider in publicSources) {
            val result = readPublicDirectory(provider, publicKey, context, request)
            if (result !is HarnessResult.Complete || result.value.tracks.isNotEmpty()) return@withContext result
        }
        HarnessResult.Complete(MusicSearchPage(emptyList()))
    }

private suspend fun HarnessKernel.readDirectoryTier(
    sources: List<String>,
    context: HarnessContext,
    request: MusicSearch,
): HarnessResult<MusicSearchPage> {
    val rows = mutableListOf<MusicCandidate>()
    var more = false
    var incomplete = false
    var failure: HarnessResult.Failed? = null
    for (provider in sources) {
        val result =
            try {
                execute(provider, MusicOperations.LibrarySearch, context, request)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (
                @Suppress("TooGenericExceptionCaught") error: Exception,
            ) {
                // An unread directory must not authorize a public fallback. Other sources may already have matches.
                HarnessResult.Failed("music_library_incomplete")
            }
        when (result) {
            is HarnessResult.Complete -> {
                rows += result.value.tracks.filter { it.target.type == request.kind && request.named?.matches(it.title, it.artist) != false }
                more = more || result.value.more
                incomplete = incomplete || result.value.incomplete
            }

            is HarnessResult.Failed -> {
                failure = result
            }

            else -> {
                return HarnessResult.Failed("tool_failed")
            }
        }
    }
    if (rows.isEmpty() && (incomplete || failure != null)) return failure ?: HarnessResult.Failed("music_library_incomplete")
    val query = MusicQuery(request.query)
    val ranked = query.ranked(rows.asSequence().distinctBy(MusicCandidate::target), request.limit + 1) { query.rank(it.title, it.artist) }
    return HarnessResult.Complete(MusicSearchPage(ranked.take(request.limit), more = more || ranked.size > request.limit, incomplete = incomplete || failure != null))
}

private suspend fun HarnessKernel.readPublicDirectory(
    provider: String,
    operation: HarnessKey<MusicSearch, MusicSearchPage>,
    context: HarnessContext,
    request: MusicSearch,
): HarnessResult<MusicSearchPage> {
    val named = request.named ?: return execute(provider, operation, context, request)
    val matches = mutableListOf<MusicCandidate>()
    var offset = request.offset
    var more: Boolean
    do {
        val fetched = execute(provider, operation, context, request.copy(offset = offset))
        if (fetched !is HarnessResult.Complete) return fetched
        val page = fetched.value
        for (row in page.tracks) {
            if (named.matches(row.title, row.artist) && matches.none { it.target == row.target }) matches += row
        }
        more = page.more
        if (!more || matches.size >= request.limit || page.nextOffset <= offset) break
        offset = page.nextOffset
    } while (offset < 120)
    if (more && matches.isEmpty()) return HarnessResult.Failed("music_search_limited")
    return HarnessResult.Complete(MusicSearchPage(matches.take(request.limit), more = more || matches.size > request.limit))
}
