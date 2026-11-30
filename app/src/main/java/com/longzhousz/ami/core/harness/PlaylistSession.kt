package com.longzhousz.ami.core.harness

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
    private var inspected: TrackList? = null
    private var search: Search? = null

    @Synchronized fun visible(context: HarnessContext): JSONArray {
        if (!context.isCurrent()) return JSONArray()
        prune(context)
        return JSONArray(references.map { (ref, value) -> value.summary.json(ref).put("source", value.source) })
    }

    @Synchronized fun deleteLabel(
        context: HarnessContext,
        args: JSONObject,
    ): String? {
        val source = args.opt("source") as? String ?: return null
        val ref = args.opt("ref") as? String ?: return null
        return reference(context, source, ref)?.summary?.confirmationLabel(ref)
    }

    suspend fun execute(
        context: HarnessContext,
        args: JSONObject,
        submit: suspend (commit: () -> HarnessResult<Unit>) -> HarnessResult<Unit>,
    ): Result {
        val command = args.opt("operation") as? String ?: return invalid()
        val source = args.opt("source") as? String ?: return invalid()
        if (!validArguments(command, args)) return invalid()
        if (!context.isCurrent()) return Result(HarnessFailure.STALE_CONTEXT)
        val ref = args.opt("ref") as? String
        val target = ref?.let { reference(context, source, it) }?.summary
        if (ref != null && target == null) return Result(HarnessFailure.STALE_REFERENCE)
        return when (command) {
            "list" -> list(context, source, args.optInt("offset", 0))
            "search" -> search(context, source, args.getString("query"))
            "read" -> read(context, source, checkNotNull(ref), checkNotNull(target).id)
            "play" -> play(context, source, checkNotNull(ref), args, submit)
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
        when (val result = kernel.execute(source, MusicOperations.Search, context, MusicSearch(query, 10))) {
            is HarnessResult.Complete -> {
                val tracks = result.value.tracks.take(10)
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

    private fun PlaylistSummary.confirmationLabel(ref: String) = "删除歌单「${name.display()}」 · $count 首 · ${ref.takeLast(6)}"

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

    private fun HarnessResult<*>.failure() = Result((this as? HarnessResult.Failed)?.code ?: "tool_failed")

    private fun invalid() = Result(HarnessFailure.INVALID_ARGUMENTS)

    private fun String.display(max: Int = 120) = filterNot(Char::isISOControl).take(max).dropLastWhile(Char::isHighSurrogate)

    private companion object {
        const val TTL_MS = 15 * 60_000L
    }
}
