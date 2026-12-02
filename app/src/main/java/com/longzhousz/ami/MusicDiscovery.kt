package com.longzhousz.ami

import com.longzhousz.ami.core.MusicQuery
import com.longzhousz.ami.core.harness.HarnessCapability
import com.longzhousz.ami.core.harness.HarnessContext
import com.longzhousz.ami.core.harness.HarnessFailure
import com.longzhousz.ami.core.harness.HarnessKernel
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
        val query = MusicQuery(request.query)
        if (!publicOnly) {
            for (tier in listOf(MusicTier.Personal, MusicTier.Favorites)) {
                val rows = mutableListOf<MusicCandidate>()
                var more = false
                var failure: HarnessResult.Failed? = null
                for (provider in librarySources) {
                    val result =
                        try {
                            execute(provider, MusicOperations.LibrarySearch, context, request.copy(tier = tier))
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (
                            @Suppress("TooGenericExceptionCaught") error: Exception,
                        ) {
                            HarnessResult.Failed("music_library_incomplete")
                        }
                    when (result) {
                        is HarnessResult.Complete -> {
                            rows += result.value.tracks.filter { it.target.type == request.kind && request.named?.matches(it.title, it.artist) != false }
                            more = more || result.value.more
                        }

                        is HarnessResult.Failed -> {
                            failure = result
                        }

                        else -> {
                            return@withContext HarnessResult.Failed("tool_failed")
                        }
                    }
                }
                if (rows.isNotEmpty()) {
                    val ranked = query.ranked(rows.asSequence().distinctBy(MusicCandidate::target), request.limit + 1) { query.rank(it.title, it.artist) }
                    return@withContext HarnessResult.Complete(MusicSearchPage(ranked.take(request.limit), more = more || ranked.size > request.limit || failure != null))
                }
                if (failure != null) return@withContext failure
            }
        }
        val publicKey = if (request.kind == MusicOperations.ALBUM_TYPE) MusicOperations.AlbumSearch else MusicOperations.Search
        val publicSources = sources.filter { it != LOCAL_HARNESS_SOURCE && visible.includes(it, publicKey) }.sortedBy { it != NETEASE_HARNESS_SOURCE }
        for (provider in publicSources) {
            var offset = request.offset
            do {
                val result = execute(provider, publicKey, context, request.copy(offset = offset))
                if (result !is HarnessResult.Complete) return@withContext result
                if (request.named == null && result.value.tracks.isNotEmpty()) return@withContext result
                val matches = result.value.tracks.filter { request.named?.matches(it.title, it.artist) != false }
                if (matches.isNotEmpty()) return@withContext HarnessResult.Complete(result.value.copy(tracks = matches))
                if (request.named == null || !result.value.more || result.value.nextOffset <= offset) break
                offset = result.value.nextOffset
            } while (offset < 120)
        }
        HarnessResult.Complete(MusicSearchPage(emptyList()))
    }
