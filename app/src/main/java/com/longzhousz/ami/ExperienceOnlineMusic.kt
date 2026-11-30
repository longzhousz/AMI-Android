package com.longzhousz.ami

import com.longzhousz.ami.core.CloudTrack
import com.longzhousz.ami.core.experience.hasOnlyExperienceFields
import com.longzhousz.ami.data.CloudMusic
import com.longzhousz.ami.data.NeteaseLoginExpired
import com.longzhousz.ami.data.StaleOnlineAccount
import kotlinx.collections.immutable.toPersistentList
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.json.JSONArray
import org.json.JSONObject

internal data class ExperienceTrackRow(
    val title: String,
    val artist: String,
    val album: String,
    val available: Boolean,
)

internal data class ExperienceTrackResults(
    val id: String,
    val tracks: List<ExperienceTrackRow>,
) {
    fun toToolJson(): JSONObject =
        JSONObject()
            .put("batchId", id)
            .put(
                "tracks",
                JSONArray(
                    tracks.mapIndexed { index, row ->
                        JSONObject()
                            .put("number", index + 1)
                            .put("title", row.title)
                            .put("artist", row.artist)
                            .put("album", row.album)
                            .put("available", row.available)
                    },
                ),
            )
}

/** Holds one native result set for this assistant conversation. */
internal class ExperienceOnlineMusic(
    private val cloud: CloudMusic,
    private val submit: (List<CloudTrack>, Int, Long) -> OnlinePlaySubmission,
) {
    private data class Batch(
        val session: Long,
        val nativeTracks: List<CloudTrack>,
        val results: ExperienceTrackResults,
    )

    private var searchSequence = 0L
    private var batch: Batch? = null

    @Synchronized fun currentBatch(session: Long): ExperienceTrackResults? = candidates(session)?.results

    suspend fun search(
        arguments: JSONObject,
        session: Long,
    ): ExperienceChatReceipt {
        if (!arguments.hasOnlyExperienceFields("query", "limit")) return ExperienceChatReceipt("invalid_arguments")
        val query = (arguments.opt("query") as? String)?.trim()?.takeIf { it.length in 1..100 } ?: return ExperienceChatReceipt("invalid_arguments")
        val limit = if (arguments.has("limit")) arguments.wholeNumber("limit", 1..10) else 3
        if (limit == null) return ExperienceChatReceipt("invalid_arguments")
        return try {
            currentCoroutineContext().ensureActive()
            val sequence = beginSearch(session)
            val tracks =
                cloud
                    .searchForAgent(query, session = session)
                    .tracks
                    .distinctBy { it.id }
                    .take(limit)
                    .toPersistentList()
            currentCoroutineContext().ensureActive()
            publishSearch(session, sequence, tracks)
        } catch (_: StaleOnlineAccount) {
            ExperienceChatReceipt(ONLINE_STALE_ACCOUNT)
        } catch (_: NeteaseLoginExpired) {
            ExperienceChatReceipt("online_login_required")
        }
    }

    suspend fun preparePlay(
        arguments: JSONObject,
        session: Long,
        visibleBatchId: String?,
    ): suspend () -> ExperienceChatReceipt {
        val requestedBatch = arguments.opt("batchId") as? String
        if (!arguments.hasOnlyExperienceFields("batchId", "number") || requestedBatch.isNullOrBlank()) return receipt("invalid_arguments")
        return try {
            cloud.requireAgentAccount(session)
            val visible =
                candidates(session)?.takeIf { it.results.id == requestedBatch && it.results.id == visibleBatchId }
                    ?: return receipt(ONLINE_STALE_RESULTS)
            val number = arguments.wholeNumber("number", 1..visible.nativeTracks.size) ?: return receipt("online_invalid_number")
            val selected = visible.nativeTracks[number - 1]
            if (!selected.available || !cloud.verifyAgentTrack(selected, session)) return receipt("online_track_unavailable")
            currentCoroutineContext().ensureActive()
            val commit: suspend () -> ExperienceChatReceipt = { commitPlay(session, requestedBatch, number - 1) }
            commit
        } catch (_: StaleOnlineAccount) {
            receipt(ONLINE_STALE_ACCOUNT)
        } catch (_: NeteaseLoginExpired) {
            receipt("online_login_required")
        }
    }

    @Synchronized private fun candidates(session: Long): Batch? {
        if (batch?.session != cloud.likes.value.session) batch = null
        return batch?.takeIf { it.session == session && cloud.isAgentAccountCurrent(session) }
    }

    @Synchronized private fun beginSearch(session: Long): Long =
        cloud.withAgentAccount(session) {
            searchSequence = Math.incrementExact(searchSequence)
            searchSequence
        }

    @Synchronized private fun publishSearch(
        session: Long,
        sequence: Long,
        tracks: List<CloudTrack>,
    ): ExperienceChatReceipt =
        cloud.withAgentAccount(session) {
            when {
                sequence != searchSequence -> {
                    ExperienceChatReceipt(ONLINE_STALE_RESULTS)
                }

                tracks.isEmpty() -> {
                    batch = null
                    ExperienceChatReceipt("online_search_empty")
                }

                else -> {
                    val results =
                        ExperienceTrackResults(
                            "b${sequence.toString(36)}",
                            tracks
                                .map { ExperienceTrackRow(it.title.presentationText(), it.artist.presentationText(), it.album.presentationText(), it.available) }
                                .toPersistentList(),
                        )
                    batch = Batch(session, tracks, results)
                    ExperienceChatReceipt("online_search_results", results.toToolJson(), results)
                }
            }
        }

    @Synchronized private fun commitPlay(
        session: Long,
        batchId: String,
        index: Int,
    ): ExperienceChatReceipt =
        try {
            cloud.withAgentAccount(session) {
                val current =
                    batch?.takeIf { it.results.id == batchId && it.session == session }
                        ?: return@withAgentAccount ExperienceChatReceipt(ONLINE_STALE_RESULTS)
                ExperienceChatReceipt(submit(current.nativeTracks, index, session).code)
            }
        } catch (_: StaleOnlineAccount) {
            ExperienceChatReceipt(ONLINE_STALE_ACCOUNT)
        } catch (_: NeteaseLoginExpired) {
            ExperienceChatReceipt("online_login_required")
        }

    private fun JSONObject.wholeNumber(
        key: String,
        bounds: IntRange,
    ): Int? {
        val value = opt(key)
        val integer =
            when (value) {
                is Int -> value.toLong()
                is Long -> value
                else -> return null
            }
        return integer.takeIf { it in bounds.first.toLong()..bounds.last.toLong() }?.toInt()
    }

    private fun receipt(code: String): suspend () -> ExperienceChatReceipt = { ExperienceChatReceipt(code) }

    private fun String.presentationText(): String =
        buildString(length) {
            for (character in this@presentationText) {
                append(if (character.isISOControl() || character == '\u2028' || character == '\u2029') ' ' else character)
            }
        }.trim().take(160).trimEnd().dropLastWhile(Char::isHighSurrogate)
}
