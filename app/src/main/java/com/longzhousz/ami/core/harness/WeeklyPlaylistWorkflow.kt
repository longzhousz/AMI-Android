package com.longzhousz.ami.core.harness

import com.longzhousz.ami.core.ListeningRank
import com.longzhousz.ami.core.digest
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** A draft only becomes writable through its native confirmation. Each operation has its own request ID. */
internal class WeeklyPlaylistWorkflow(
    private val kernel: HarnessKernel,
    private val weeklyTracks: suspend () -> List<ListeningRank>,
    private val now: () -> Long = { System.nanoTime() / 1_000_000 },
) {
    private data class Choice(
        val track: MusicCandidate,
        val reason: String,
    )

    private class Row(
        val history: ListeningRank,
        val options: List<Choice>,
        var pick: Int?,
    ) {
        val selected: MusicCandidate? get() = pick?.let { options.getOrNull(it - 1)?.track }
        var settled = false
        var partition = 0
        var failure: String? = null
        var outcome = "not_started"
    }

    private class Draft(
        val scope: HarnessScope,
        val source: String,
        val name: String,
        val rows: List<Row>,
        val until: Long,
    ) {
        val id = UUID.randomUUID().toString()
        var playlist: PlaylistSummary? = null
        var revision = 0
        var createAttempt = 0
        var orderAttempt = 0
    }

    private val access = Mutex()
    private var current: Draft? = null

    suspend fun execute(
        context: HarnessContext,
        args: JSONObject,
    ): PlaylistSession.Result =
        access.withLock {
            if (!context.isCurrent()) return failed(HarnessFailure.STALE_CONTEXT)
            val operation = args.opt("operation") as? String
            when (operation) {
                "preview" -> preview(context, args)
                "choose" -> choose(context, args, draft(context, args))
                "apply" -> confirm(context, args, draft(context, args))
                else -> failed(HarnessFailure.INVALID_ARGUMENTS)
            }
        }

    private suspend fun preview(
        context: HarnessContext,
        args: JSONObject,
    ): PlaylistSession.Result {
        val source = args.opt("source") as? String ?: return failed(HarnessFailure.INVALID_ARGUMENTS)
        val name =
            (args.opt("name") as? String)?.trim()?.takeIf { it.length in 1..80 && it.none(Char::isISOControl) }
                ?: return failed(HarnessFailure.INVALID_ARGUMENTS)
        if (args.length() != 3) return failed(HarnessFailure.INVALID_ARGUMENTS)
        val capabilities = kernel.catalog(context)
        if (capabilities.none { it.providerId == source && it.key == PlaylistOperations.Edit } ||
            capabilities.none { it.providerId == source && it.key == MusicOperations.Search }
        ) {
            return failed(HarnessFailure.UNAVAILABLE)
        }
        val history = weeklyTracks().distinctBy(ListeningRank::key).take(10)
        val rows = mutableListOf<Row>()
        for (entry in history) {
            currentCoroutineContext().ensureActive()
            val result = kernel.execute(source, MusicOperations.Search, context, MusicSearch(entry.title.take(100), limit = 10))
            val tracks = (result as? HarnessResult.Complete)?.value?.tracks ?: return failed(HarnessFailure.UNAVAILABLE)
            rows += match(source, entry, tracks.distinctBy(MusicCandidate::target))
        }
        if (!context.isCurrent()) return failed(HarnessFailure.STALE_CONTEXT)
        val draft = Draft(context.scope, source, name, rows, now() + 15 * 60_000L)
        current = draft
        return show(draft)
    }

    private fun match(
        source: String,
        history: ListeningRank,
        tracks: List<MusicCandidate>,
    ): Row {
        val exact =
            tracks.firstOrNull { candidate ->
                val key =
                    when (source) {
                        "local" -> "local:${digest(candidate.target.id)}"
                        "netease" -> "netease:${candidate.target.id}"
                        else -> null
                    }
                key == history.key
            }
        if (exact?.available == true) return Row(history, listOf(Choice(exact, "same_recording")), 1)
        val plausible =
            tracks
                .filter {
                    it.available && it.title.equals(history.title, ignoreCase = true) &&
                        (
                            history.subtitle.isBlank() || it.artist.equals(history.subtitle, ignoreCase = true) ||
                                it.artist.split('/', '、', ',').any { credit -> credit.trim().equals(history.subtitle, ignoreCase = true) }
                        )
                }.take(4)
        return Row(history, plausible.map { Choice(it, "title_and_artist") }, if (plausible.isEmpty()) 0 else null)
    }

    private fun choose(
        context: HarnessContext,
        args: JSONObject,
        draft: Draft?,
    ): PlaylistSession.Result {
        if (draft == null) return failed(HarnessFailure.STALE_REFERENCE)
        if (args.length() != 4 || draft.playlist != null || !context.isCurrent()) return failed(HarnessFailure.INVALID_ARGUMENTS)
        val number = args.opt("number") as? Int ?: return failed(HarnessFailure.INVALID_NUMBER)
        val row = draft.rows.getOrNull(number - 1) ?: return failed(HarnessFailure.INVALID_NUMBER)
        val choice = args.opt("choice") as? Int ?: return failed(HarnessFailure.INVALID_NUMBER)
        if (choice !in 0..row.options.size) return failed(HarnessFailure.INVALID_NUMBER)
        row.pick = choice
        draft.revision++
        return show(draft)
    }

    private fun confirm(
        context: HarnessContext,
        args: JSONObject,
        draft: Draft?,
    ): PlaylistSession.Result {
        if (draft == null) return failed(HarnessFailure.STALE_REFERENCE)
        if (args.length() != 2 || draft.rows.any { it.pick == null } || draft.rows.none { it.selected != null }) {
            return failed("playlist_choices_required")
        }
        val revision = draft.revision
        val order = draft.rows.mapNotNull(Row::selected).distinctBy(MusicCandidate::target)
        val label =
            buildString {
                append("写入歌单「").append(draft.name).append("」")
                for ((index, track) in order.withIndex()) {
                    append('\n').append(index + 1).append(". ").append(track.title.clean())
                    if (track.artist.isNotBlank()) append(" · ").append(track.artist.clean())
                }
            }
        return PlaylistSession.Result(
            "requires_confirmation",
            approval =
                PlaylistSession.Approval(label, finish = { accept ->
                    if (!accept) {
                        failed(HarnessFailure.CANCELLED)
                    } else {
                        access.withLock {
                            if (draft(context, args) !== draft || draft.revision != revision) {
                                failed(HarnessFailure.STALE_REFERENCE)
                            } else {
                                apply(context, draft)
                            }
                        }
                    }
                }, interrupted = { progress(draft, "playlist_workflow_cancelled") }),
        )
    }

    private suspend fun apply(
        context: HarnessContext,
        draft: Draft,
    ): PlaylistSession.Result {
        val playlist =
            draft.playlist ?: when (val result = write(context, draft, "create-${draft.createAttempt}", PlaylistChange.Create(draft.name))) {
                is HarnessResult.Complete -> {
                    result.value.also { draft.playlist = it }
                }

                is HarnessResult.Failed -> {
                    if (!result.code.needsSameRequest()) draft.createAttempt++
                    return failed(result.code)
                }

                else -> {
                    return failed(HarnessFailure.UNKNOWN_OUTCOME)
                }
            }
        val seen = mutableSetOf<HarnessObject>()
        for ((index, row) in draft.rows.withIndex()) {
            currentCoroutineContext().ensureActive()
            if (!context.isCurrent()) return failed(HarnessFailure.STALE_CONTEXT)
            val candidate = row.selected
            val outcome =
                when {
                    candidate == null -> if (row.options.isEmpty()) "skipped_unavailable" else "skipped_declined"
                    !seen.add(candidate.target) -> "skipped_duplicate"
                    row.settled -> "already_added"
                    !kernel.canReferenceMusic(context, listOf(candidate)) -> HarnessFailure.UNAVAILABLE_OBJECT.also { row.failure = it }
                    else -> add(context, draft, playlist.id, candidate, index, row)
                }
            row.outcome = outcome
        }
        if (draft.rows.any { it.failure != null }) return progress(draft, "playlist_workflow_partial")
        val verification = verifyOrder(context, draft, playlist.id)
        val code = if (verification == null) "playlist_workflow_complete" else "playlist_workflow_partial"
        return progress(draft, code, verification)
    }

    private suspend fun verifyOrder(
        context: HarnessContext,
        draft: Draft,
        id: String,
    ): String? {
        val expected = draft.rows.mapNotNull { it.selected?.target?.id }.distinct()
        val read = kernel.execute(draft.source, PlaylistOperations.Read, context, id)
        val list = (read as? HarnessResult.Complete)?.value ?: return (read as? HarnessResult.Failed)?.code ?: HarnessFailure.UNKNOWN_OUTCOME
        val actual = list.tracks.map { it.target.id }
        if (actual == expected) return null
        if (actual.size != expected.size || actual.size != list.playlist.count || actual.toSet() != expected.toSet()) return "playlist_changed"
        return when (val result = write(context, draft, "order-${draft.orderAttempt}", PlaylistChange.Reorder(id, expected))) {
            is HarnessResult.Complete -> {
                null
            }

            is HarnessResult.Failed -> {
                if (!result.code.needsSameRequest()) draft.orderAttempt++
                result.code
            }

            else -> {
                HarnessFailure.UNKNOWN_OUTCOME
            }
        }
    }

    private suspend fun add(
        context: HarnessContext,
        draft: Draft,
        playlistId: String,
        candidate: MusicCandidate,
        index: Int,
        row: Row,
    ): String {
        row.outcome = HarnessFailure.UNKNOWN_OUTCOME
        return when (val result = write(context, draft, "add-$index-${row.partition}", PlaylistChange.Add(playlistId, candidate.target.id))) {
            is HarnessResult.Complete -> {
                row.settled = true
                row.failure = null
                "added"
            }

            is HarnessResult.Failed -> {
                row.failure = result.code
                if (!result.code.needsSameRequest()) row.partition++
                result.code
            }

            else -> {
                HarnessFailure.UNKNOWN_OUTCOME.also { row.failure = it }
            }
        }
    }

    private fun progress(
        draft: Draft,
        code: String,
        orderIssue: String? = null,
    ) = PlaylistSession.Result(
        code,
        JSONObject()
            .put("draft", draft.id)
            .put("name", draft.name.clean())
            .put("orderIssue", orderIssue ?: JSONObject.NULL)
            .put(
                "items",
                JSONArray(
                    draft.rows.mapIndexed { index, row ->
                        JSONObject().put("number", index + 1).put("title", row.history.title.clean()).put("result", row.outcome)
                    },
                ),
            ),
    )

    private suspend fun write(
        context: HarnessContext,
        draft: Draft,
        suffix: String,
        change: PlaylistChange,
    ) = kernel.execute(draft.source, PlaylistOperations.Edit, context.copy(requestId = "${draft.id}-$suffix"), change)

    private fun draft(
        context: HarnessContext,
        args: JSONObject,
    ) = current?.takeIf { context.isCurrent() && it.scope == context.scope && it.until > now() && args.opt("draft") == it.id }

    private fun show(draft: Draft): PlaylistSession.Result =
        PlaylistSession.Result(
            "playlist_workflow_preview",
            JSONObject()
                .put("draft", draft.id)
                .put("name", draft.name)
                .put("source", draft.source)
                .put(
                    "items",
                    JSONArray(
                        draft.rows.mapIndexed { index, row ->
                            JSONObject()
                                .put("number", index + 1)
                                .put("title", row.history.title.clean())
                                .put("listenedMs", row.history.millis)
                                .put("choice", row.pick ?: JSONObject.NULL)
                                .put(
                                    "options",
                                    JSONArray(
                                        row.options.mapIndexed { choice, option ->
                                            JSONObject()
                                                .put("choice", choice + 1)
                                                .put("reason", option.reason)
                                                .put("title", option.track.title.clean())
                                                .put("artist", option.track.artist.clean())
                                                .put("album", option.track.album.clean())
                                        },
                                    ),
                                )
                        },
                    ),
                ),
        )

    private fun String.clean() = filterNot(Char::isISOControl).take(64).dropLastWhile(Char::isHighSurrogate)

    private fun String.needsSameRequest() = this == HarnessFailure.UNKNOWN_OUTCOME || this == HarnessFailure.IN_FLIGHT || this == HarnessFailure.NOT_APPLIED

    private fun failed(code: String) = PlaylistSession.Result(code)
}
