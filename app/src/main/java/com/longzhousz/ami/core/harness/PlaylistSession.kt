package com.longzhousz.ami.core.harness

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** Keeps opaque playlist references and the last inspected track order for a single entry point. */
internal class PlaylistSession(
    private val kernel: HarnessKernel,
    private val now: () -> Long = { System.nanoTime() / 1_000_000 },
) {
    internal class Result(
        val code: String,
        val data: JSONObject = JSONObject(),
        val approval: Approval? = null,
    )

    internal class Approval(
        val label: String,
        val finish: suspend (Boolean) -> Result,
        val interrupted: (() -> Result)? = null,
    )

    internal data class DeletionTarget(
        val scope: HarnessScope,
        val source: String,
        val ref: String,
        val summary: PlaylistSummary,
    ) {
        val label get() = summary.confirmationLabel(ref)
    }

    private data class Reference(
        val scope: HarnessScope,
        val source: String,
        val summary: PlaylistSummary,
        val until: Long,
    )

    private data class TrackList(
        val reference: String,
        val batch: String,
        val details: PlaylistDetails,
    )

    private data class Search(
        val scope: HarnessScope,
        val batch: String,
        val tracks: List<MusicCandidate>,
        val until: Long,
    )

    private val references = linkedMapOf<String, Reference>()
    private val orderedEdits = Mutex()
    private var inspected: TrackList? = null
    private var search: Search? = null

    @Synchronized fun visible(context: HarnessContext): JSONArray {
        if (!context.isCurrent()) return JSONArray()
        prune(context)
        return JSONArray(references.map { (ref, value) -> value.summary.json(ref).put("source", value.source) })
    }

    @Synchronized fun deletionTarget(
        context: HarnessContext,
        args: JSONObject,
    ): DeletionTarget? {
        val source = args.opt("source") as? String ?: return null
        val ref = args.opt("ref") as? String ?: return null
        return reference(context, source, ref)?.let { DeletionTarget(it.scope, source, ref, it.summary) }
    }

    suspend fun execute(
        context: HarnessContext,
        args: JSONObject,
        submit: suspend (commit: () -> HarnessResult<Unit>) -> HarnessResult<Unit>,
    ): Result {
        val command = args.opt("operation") as? String ?: return invalid()
        val source = args.opt("source") as? String ?: return invalid()
        if (!validArguments(command, args)) return invalid()
        if (command == "add_ordered" && context.caller != HarnessCaller.Assistant) return Result(HarnessFailure.FORBIDDEN)
        if (!context.isCurrent()) return Result(HarnessFailure.STALE_CONTEXT)
        val ref = args.opt("ref") as? String
        val target = ref?.let { reference(context, source, it) }?.summary
        if (ref != null && target == null) return Result(HarnessFailure.STALE_REFERENCE)
        return when (command) {
            "list" -> list(context, source, args.optInt("offset", 0))
            "search" -> search(context, source, args.getString("query"))
            "read" -> read(context, source, checkNotNull(ref), checkNotNull(target).id)
            "play" -> play(context, source, checkNotNull(ref), args, submit)
            "add_ordered" -> orderedEdits.withLock { addOrdered(context, source, checkNotNull(ref), args) }
            else -> edit(context, source, args, command, ref, target)
        }
    }

    private suspend fun list(
        context: HarnessContext,
        source: String,
        offset: Int,
    ): Result =
        when (val result = kernel.execute(source, PlaylistOperations.ListAll, context, Unit)) {
            is HarnessResult.Complete -> {
                Result(
                    "playlist_list",
                    JSONObject()
                        .put(
                            "playlists",
                            JSONArray(
                                result.value
                                    .drop(offset)
                                    .take(25)
                                    .map { it.json(remember(context, source, it)) },
                            ),
                        ).put("total", result.value.size)
                        .put("nextOffset", minOf(result.value.size, offset + 25)),
                )
            }

            else -> {
                result.failure()
            }
        }

    private suspend fun read(
        context: HarnessContext,
        source: String,
        ref: String,
        id: String,
    ): Result {
        return when (val result = kernel.execute(source, PlaylistOperations.Read, context, id)) {
            is HarnessResult.Complete -> {
                val details = result.value
                if (details.playlist.id != id || !details.tracks.validFor(source, context)) return Result(HarnessFailure.UNAVAILABLE_OBJECT)
                remember(context, source, details.playlist)
                val batch =
                    synchronized(this) {
                        UUID.randomUUID().toString().also { inspected = TrackList(ref, it, details) }
                    }
                Result(
                    "playlist_read",
                    details.playlist
                        .json(ref)
                        .put("trackBatch", batch)
                        .put("tracks", trackRows(details.tracks))
                        .put("complete", details.playlist.count == details.tracks.size),
                )
            }

            else -> {
                result.failure()
            }
        }
    }

    private suspend fun search(
        context: HarnessContext,
        source: String,
        query: String,
    ): Result =
        when (val result = kernel.execute(source, MusicOperations.Search, context, MusicSearch(query, MAX_SEARCH_TRACKS))) {
            is HarnessResult.Complete -> {
                val tracks = result.value.tracks.take(MAX_SEARCH_TRACKS)
                val batch =
                    synchronized(this) {
                        UUID.randomUUID().toString().also { search = Search(context.scope, it, tracks, now() + TTL_MS) }
                    }
                Result("playlist_search", JSONObject().put("batchId", batch).put("tracks", trackRows(tracks)))
            }

            else -> {
                result.failure()
            }
        }

    private suspend fun addOrdered(
        context: HarnessContext,
        source: String,
        ref: String,
        args: JSONObject,
    ): Result {
        val numbers = args.getJSONArray("numbers").selectionNumbers() ?: return invalid()
        val selected = orderedSelection(context, source, args.getString("batchId"), numbers) ?: return Result(HarnessFailure.STALE_REFERENCE)
        return appendInOrder(context, source, ref, selected)
    }

    /** Native album attachments are already resolved and are independent of the ten-result search window. */
    suspend fun writeSelected(
        context: HarnessContext,
        source: String,
        selected: List<MusicCandidate>,
        name: String?,
        ref: String?,
        createRequestId: String,
    ): Result =
        orderedEdits.withLock {
            if (context.caller != HarnessCaller.Assistant) return@withLock Result(HarnessFailure.FORBIDDEN)
            if (!context.isCurrent()) return@withLock Result(HarnessFailure.STALE_CONTEXT)
            if ((ref == null) == (name == null) || selected.isEmpty() || !selected.validFor(source, context) ||
                selected.distinctBy(MusicCandidate::target).size != selected.size || !kernel.canReferenceMusic(context, selected)
            ) {
                return@withLock Result(HarnessFailure.UNAVAILABLE_OBJECT)
            }
            val target =
                ref ?: run {
                    val created = kernel.execute(source, PlaylistOperations.Edit, context.copy(requestId = createRequestId), PlaylistChange.Create(checkNotNull(name)))
                    if (created !is HarnessResult.Complete) return@withLock created.failure()
                    if (!context.isCurrent()) return@withLock Result(HarnessFailure.STALE_CONTEXT)
                    remember(context, source, created.value)
                }
            val result = appendInOrder(context, source, target, selected)
            if (result.code == "playlist_order_unverified" && !result.data.has("ref")) {
                result.data.put("ref", target)
                reference(context, source, target)?.summary?.let { result.data.put("name", it.name) }
            }
            result
        }

    private suspend fun appendInOrder(
        context: HarnessContext,
        source: String,
        ref: String,
        selected: List<MusicCandidate>,
    ): Result {
        val id = reference(context, source, ref)?.summary?.id ?: return Result(HarnessFailure.STALE_REFERENCE)
        val request = context.requestId?.takeIf(String::isNotBlank) ?: return invalid()
        val trackIds = selected.mapTo(linkedSetOf()) { it.target.id }
        val before = readOrder(context, source, id)
        if (before !is HarnessResult.Complete) return orderReceipt(context, source, selected, reason = before.failureCode())
        val remaining = before.value.trackIds.filterNot(trackIds::contains)
        val expected = remaining + trackIds
        if (expected.size > PlaylistOperations.MAX_TRACKS) {
            return orderReceipt(context, source, selected, before.value, "playlist_order_limit")
        }

        val missing = trackIds - before.value.trackIds.toSet()
        val addIssue = addMissing(context, source, id, request, missing)
        val after = readOrder(context, source, id)
        if (after !is HarnessResult.Complete) return orderReceipt(context, source, selected, reason = after.failureCode())
        val current = after.value.trackIds
        if (current == expected) return orderReceipt(context, source, selected, after.value)
        if (current.filterNot(trackIds::contains) != remaining || !current.containsAll(trackIds)) {
            return orderReceipt(context, source, selected, after.value, addIssue ?: "playlist_changed")
        }

        val change = PlaylistChange.Reorder(id, expected, expectedCurrentTrackIds = current)
        val reordered = writeOrdered(context, source, request, change)
        val verified = readOrder(context, source, id)
        if (verified !is HarnessResult.Complete) return orderReceipt(context, source, selected, reason = verified.failureCode())
        val issue = if (verified.value.trackIds == expected) null else (reordered as? HarnessResult.Failed)?.code ?: "playlist_order_mismatch"
        return orderReceipt(context, source, selected, verified.value, issue)
    }

    private suspend fun readOrder(
        context: HarnessContext,
        source: String,
        id: String,
    ): HarnessResult<PlaylistDetails> {
        val read = kernel.execute(source, PlaylistOperations.Read, context, id)
        if (read !is HarnessResult.Complete) return read
        val details = read.value
        if (details.playlist.id != id || !details.tracks.validFor(source, context)) return HarnessResult.Failed(HarnessFailure.UNAVAILABLE_OBJECT)
        val trackIds = details.trackIds
        if (trackIds.size > PlaylistOperations.MAX_TRACKS) return HarnessResult.Failed("playlist_order_limit")
        if (trackIds.size != details.playlist.count || trackIds.any(String::isBlank) || trackIds.toSet().size != trackIds.size) {
            return HarnessResult.Failed("playlist_order_incomplete")
        }
        return read
    }

    private suspend fun addMissing(
        context: HarnessContext,
        source: String,
        id: String,
        request: String,
        missing: Set<String>,
    ): String? {
        for (trackId in missing) {
            val result = writeOrdered(context, source, request, PlaylistChange.Add(id, trackId))
            if (result !is HarnessResult.Complete) return result.failureCode()
        }
        return null
    }

    private suspend fun writeOrdered(
        context: HarnessContext,
        source: String,
        request: String,
        change: PlaylistChange.Existing,
    ): HarnessResult<PlaylistSummary> {
        val identity = JSONArray(listOf("add_ordered", request, change.fingerprint())).toString()
        val requestId = UUID.nameUUIDFromBytes(identity.toByteArray(Charsets.UTF_8)).toString()
        return kernel.execute(source, PlaylistOperations.Edit, context.copy(requestId = requestId), change)
    }

    private fun orderReceipt(
        context: HarnessContext,
        source: String,
        selected: List<MusicCandidate>,
        details: PlaylistDetails? = null,
        reason: String? = null,
    ): Result {
        if (!context.isCurrent()) return Result(HarnessFailure.STALE_CONTEXT)
        val data = details?.playlist?.let { it.json(remember(context, source, it)) } ?: JSONObject()
        if (reason == null) return Result("playlist_order_verified", data.put("tracks", trackRows(selected)))
        if (details != null) {
            val presentIds = details.trackIds.toSet()
            data.put("presentCount", selected.count { it.target.id in presentIds })
        }
        return Result("playlist_order_unverified", data.put("reason", reason).put("requestedCount", selected.size))
    }

    private suspend fun edit(
        context: HarnessContext,
        source: String,
        args: JSONObject,
        command: String,
        ref: String?,
        target: PlaylistSummary?,
    ): Result {
        val change =
            if (command == "create") {
                PlaylistChange.Create(args.getString("name").trim())
            } else if (command == "delete") {
                PlaylistChange.Delete(checkNotNull(target).id, target)
            } else {
                val id = checkNotNull(target).id
                changeFor(context, source, checkNotNull(ref), id, args, command) ?: return Result(HarnessFailure.STALE_REFERENCE)
            }
        val key = if (change is PlaylistChange.Delete) PlaylistOperations.Delete else PlaylistOperations.Edit
        if (change is PlaylistChange.Delete) {
            val verified = kernel.execute(source, PlaylistOperations.Read, context, change.id)
            if (verified !is HarnessResult.Complete || verified.value.playlist != target) {
                return Result(HarnessFailure.STALE_REFERENCE)
            }
        }
        return when (val result = kernel.execute(source, key, context, change)) {
            is HarnessResult.Pending -> {
                Result(
                    "requires_confirmation",
                    approval =
                        Approval(checkNotNull(target).confirmationLabel(checkNotNull(ref)), finish = { accept ->
                            if (!accept) {
                                kernel.cancelWrite(context)
                                Result(HarnessFailure.CANCELLED)
                            } else if (reference(context, source, checkNotNull(ref))?.summary?.id != target.id) {
                                Result(HarnessFailure.STALE_REFERENCE)
                            } else {
                                val verified = kernel.execute(source, PlaylistOperations.Read, context, target.id)
                                if (verified !is HarnessResult.Complete || verified.value.playlist != target) {
                                    Result(HarnessFailure.STALE_REFERENCE)
                                } else {
                                    saved(context, source, ref, change, kernel.execute(source, key, context, change, result.confirmation))
                                }
                            }
                        }),
                )
            }

            else -> {
                saved(context, source, ref, change, result)
            }
        }
    }

    @Synchronized private fun changeFor(
        context: HarnessContext,
        source: String,
        ref: String,
        id: String,
        args: JSONObject,
        command: String,
    ): PlaylistChange? {
        return when (command) {
            "rename" -> {
                PlaylistChange.Rename(id, args.getString("name").trim())
            }

            "add" -> {
                val batch = args.getString("batchId")
                val number = args.number("number") ?: return null
                val candidate =
                    context.resolveMusic(batch, number) ?: search
                        ?.takeIf { it.scope == context.scope && it.batch == batch && now() < it.until }
                        ?.tracks
                        ?.getOrNull(number - 1)
                candidate
                    ?.takeIf { it.available && it.target.providerId == source && kernel.canReferenceMusic(context, listOf(it)) }
                    ?.let { PlaylistChange.Add(id, it.target.id) }
            }

            "remove" -> {
                selected(ref, args)?.target?.id?.let { PlaylistChange.Remove(id, it) }
            }

            "reorder" -> {
                requestedOrder(ref, args)?.let { PlaylistChange.Reorder(id, it) }
            }

            else -> {
                null
            }
        }
    }

    private fun orderedSelection(
        context: HarnessContext,
        source: String,
        batch: String,
        numbers: List<Int>,
    ): List<MusicCandidate>? {
        val selected = numbers.map { context.resolveMusic(batch, it) ?: return null }
        if (selected.any { !it.available || it.target.providerId != source || it.target.id.isBlank() }) return null
        if (selected.distinctBy(MusicCandidate::target).size != selected.size || !kernel.canReferenceMusic(context, selected)) return null
        return selected
    }

    private fun JSONArray.selectionNumbers(): List<Int>? {
        if (length() !in 1..MAX_SEARCH_TRACKS) return null
        val numbers = (0 until length()).map { index -> (opt(index) as? Int)?.takeIf { it in 1..MAX_SEARCH_TRACKS } ?: return null }
        return numbers.takeIf { it.distinct().size == it.size }
    }

    private fun requestedOrder(
        ref: String,
        args: JSONObject,
    ): List<String>? {
        val details = trackList(ref, args)?.details ?: return null
        val items = details.tracks
        val order = args.getJSONArray("order")
        if (items.size != details.playlist.count || order.length() != items.size) return null
        return (0 until order.length()).map { index ->
            val number = order.opt(index) as? Int ?: return null
            items.getOrNull(number - 1)?.target?.id ?: return null
        }
    }

    private suspend fun play(
        context: HarnessContext,
        source: String,
        ref: String,
        args: JSONObject,
        submit: suspend (commit: () -> HarnessResult<Unit>) -> HarnessResult<Unit>,
    ): Result {
        val list = synchronized(this) { trackList(ref, args) } ?: return Result(HarnessFailure.STALE_REFERENCE)
        val target = selected(ref, args)?.takeIf(MusicCandidate::available) ?: return Result(HarnessFailure.UNAVAILABLE_OBJECT)
        val loaded = kernel.execute(source, PlaylistOperations.Read, context, list.details.playlist.id)
        val latest = (loaded as? HarnessResult.Complete)?.value ?: return loaded.failure()
        val tracks = latest.tracks.filter(MusicCandidate::available)
        val index = tracks.indexOfFirst { it.target == target.target }
        if (index < 0) return Result(HarnessFailure.UNAVAILABLE_OBJECT)
        val prepared = kernel.prepareMusic(source, context, MusicSelection(tracks, index))
        return when (prepared) {
            is HarnessResult.Complete -> {
                when (
                    val committed =
                        submit {
                            synchronized(this) {
                                if (reference(context, source, ref) == null || trackList(ref, args) !== list) {
                                    HarnessResult.Failed(HarnessFailure.STALE_REFERENCE)
                                } else {
                                    kernel.commitMusic(source, context, prepared.value)
                                }
                            }
                        }
                ) {
                    is HarnessResult.Submitted -> Result("online_play_submitted")
                    else -> committed.failure()
                }
            }

            else -> {
                prepared.failure()
            }
        }
    }

    @Synchronized private fun selected(
        ref: String,
        args: JSONObject,
    ): MusicCandidate? {
        val number = args.number("number") ?: return null
        return trackList(ref, args)?.details?.tracks?.getOrNull(number - 1)
    }

    private fun trackList(
        ref: String,
        args: JSONObject,
    ) = inspected?.takeIf { it.reference == ref && it.batch == args.opt("trackBatch") }

    @Synchronized private fun saved(
        context: HarnessContext,
        source: String,
        ref: String?,
        change: PlaylistChange,
        result: HarnessResult<PlaylistSummary>,
    ): Result {
        if (result !is HarnessResult.Complete) return result.failure()
        if (!context.isCurrent()) return Result(HarnessFailure.STALE_CONTEXT)
        if (change is PlaylistChange.Delete) {
            references.remove(ref)
            if (inspected?.reference == ref) inspected = null
            return Result("playlist_deleted")
        }
        return Result("playlist_saved", result.value.json(remember(context, source, result.value)))
    }

    @Synchronized private fun remember(
        context: HarnessContext,
        source: String,
        summary: PlaylistSummary,
    ): String {
        prune(context)
        val id = references.entries.firstOrNull { it.value.source == source && it.value.summary.id == summary.id }?.key ?: UUID.randomUUID().toString()
        references.remove(id)
        if (references.size >= 50) references.remove(references.keys.first())
        references[id] = Reference(context.scope, source, summary, now() + TTL_MS)
        return id
    }

    @Synchronized private fun reference(
        context: HarnessContext,
        source: String,
        ref: String,
    ): Reference? {
        if (!context.isCurrent()) return null
        prune(context)
        return references[ref]?.takeIf { it.source == source }
    }

    private fun prune(context: HarnessContext) {
        val time = now()
        references.entries.removeAll { it.value.scope != context.scope || it.value.until <= time }
        if (inspected?.reference !in references) inspected = null
    }

    private fun validArguments(
        command: String,
        args: JSONObject,
    ): Boolean {
        if (command == "list" && args.has("offset")) {
            return args.length() == 3 && (args.opt("offset") as? Int)?.let { it in 0..20_000 } == true
        }
        val extra =
            when (command) {
                "list" -> emptyMap()
                "search" -> mapOf("query" to String::class)
                "create" -> mapOf("name" to String::class)
                "read", "delete" -> mapOf("ref" to String::class)
                "rename" -> mapOf("ref" to String::class, "name" to String::class)
                "add" -> mapOf("ref" to String::class, "batchId" to String::class, "number" to Int::class)
                "add_ordered" -> mapOf("ref" to String::class, "batchId" to String::class, "numbers" to JSONArray::class)
                "remove", "play" -> mapOf("ref" to String::class, "trackBatch" to String::class, "number" to Int::class)
                "reorder" -> mapOf("ref" to String::class, "trackBatch" to String::class, "order" to JSONArray::class)
                else -> return false
            }
        return args.length() == extra.size + 2 &&
            extra.all { (field, type) ->
                val value = args.opt(field)
                type.isInstance(value) && (value !is String || (value.isNotBlank() && value.length <= 100))
            }
    }

    private fun JSONObject.number(name: String) = (opt(name) as? Int)?.takeIf { it in 1..PlaylistOperations.MAX_TRACKS }

    private fun PlaylistSummary.json(ref: String) = JSONObject().put("ref", ref).put("name", name.display()).put("count", count)

    private fun trackRows(tracks: List<MusicCandidate>) =
        JSONArray(
            tracks.mapIndexed { index, track ->
                JSONObject()
                    .put("number", index + 1)
                    .put("title", track.title.display(64))
                    .put("artist", track.artist.display(64))
                    .put("album", track.album.display(64))
                    .put("available", track.available)
            },
        )

    private fun List<MusicCandidate>.validFor(
        source: String,
        context: HarnessContext,
    ) = size <= PlaylistOperations.MAX_TRACKS &&
        all { it.target.providerId == source && it.target.type == MusicOperations.TRACK_TYPE && it.target.account == context.account }

    private fun HarnessResult<*>.failure() = Result(failureCode())

    private fun HarnessResult<*>.failureCode() = (this as? HarnessResult.Failed)?.code ?: "tool_failed"

    private fun invalid() = Result(HarnessFailure.INVALID_ARGUMENTS)

    private companion object {
        const val TTL_MS = 15 * 60_000L
        const val MAX_SEARCH_TRACKS = 10
    }
}

private fun PlaylistSummary.confirmationLabel(ref: String) = "删除歌单「${name.display()}」 · $count 首 · ${ref.takeLast(6)}"

private fun String.display(max: Int = 120) = filterNot(Char::isISOControl).take(max).dropLastWhile(Char::isHighSurrogate)
