package com.longzhousz.ami

import com.longzhousz.ami.core.Handoff
import com.longzhousz.ami.core.ListeningRank
import com.longzhousz.ami.core.MusicTitleQuery
import com.longzhousz.ami.core.experience.hasOnlyExperienceFields
import com.longzhousz.ami.core.harness.HarnessBatch
import com.longzhousz.ami.core.harness.HarnessCaller
import com.longzhousz.ami.core.harness.HarnessCapability
import com.longzhousz.ami.core.harness.HarnessContext
import com.longzhousz.ami.core.harness.HarnessFailure
import com.longzhousz.ami.core.harness.HarnessKernel
import com.longzhousz.ami.core.harness.HarnessReferences
import com.longzhousz.ami.core.harness.HarnessResult
import com.longzhousz.ami.core.harness.MusicCandidate
import com.longzhousz.ami.core.harness.MusicOperations
import com.longzhousz.ami.core.harness.MusicSearch
import com.longzhousz.ami.core.harness.MusicSearchPage
import com.longzhousz.ami.core.harness.MusicSelection
import com.longzhousz.ami.core.harness.PlaylistSession
import com.longzhousz.ami.core.harness.WeeklyPlaylistWorkflow
import com.longzhousz.ami.core.jsonInt
import com.longzhousz.ami.data.ExperienceChatCode
import com.longzhousz.ami.data.NETEASE_HARNESS_SOURCE
import com.longzhousz.ami.data.QqMusicSongPage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

private val playbackCommands = setOf("playback_status", "playback_control", "lyric_positions", "queue_control", "favorite_read", "favorite_set")
internal const val MUSIC_SOURCE_CANNOT_PLAY = "music_source_cannot_play"

internal data class ExperienceTrackRow(
    val title: String,
    val artist: String,
    val album: String,
    val available: Boolean,
    val canOpenInProvider: Boolean = false,
    val kind: String = MusicOperations.TRACK_TYPE,
    val source: String = "",
    val providerLabel: String = "",
    // The model and play button use available. A search-only source can still resolve a selection.
    val availableAtSource: Boolean = available || canOpenInProvider,
)

internal data class ExperienceTrackResults(
    val id: String,
    val tracks: List<ExperienceTrackRow>,
    val sourceLabel: String? = null,
    val incomplete: Boolean = false,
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
                            .put("type", row.kind)
                            .put("source", row.source)
                            .put("title", row.title)
                            .put("artist", row.artist)
                            .put("album", row.album)
                            .put("available", row.available)
                            .apply { if (row.canOpenInProvider) put("canOpenInProvider", true) }
                    },
                ),
            ).apply {
                sourceLabel?.let { put("sourceLabel", it) }
                if (incomplete) put("incomplete", true)
            }
}

/** Adapts the assistant's visible ordinals to the typed music operations shared with Bridge. */
internal class ExperienceMusicHarness(
    private val kernel: HarnessKernel,
    weeklyTracks: suspend () -> List<ListeningRank> = { emptyList() },
    private val modelGeneration: () -> Long = { 0L },
    private val accountCurrent: (Long) -> Boolean,
) {
    private val sessionId = UUID.randomUUID().toString()
    private val references = HarnessReferences(MusicCandidate::target)
    private val playlists = PlaylistSession(kernel)
    private val weeklyPlaylist = WeeklyPlaylistWorkflow(kernel, weeklyTracks)

    fun catalog(session: Long): List<HarnessCapability> = kernel.catalog(caller(session))

    fun playbackCatalog(session: Long): List<HarnessCapability> = kernel.catalog(caller(session).copy(allows = { provider, action -> provider == "playback" && action in playbackCommands }))

    fun currentBatch(
        session: Long,
        catalog: List<HarnessCapability> = catalog(session),
    ): ExperienceTrackResults? {
        val context = caller(session)
        val batch = references.current(context) ?: return null
        return batch.takeIf { it.items.all { item -> catalog.includes(item.target.providerId, MusicOperations.Search) } && kernel.canReferenceMusic(context, it.items) }?.results(catalog, context)
    }

    @Synchronized fun resultPage(
        session: Long,
        batchId: String,
        number: Int,
    ): QqMusicSongPage? {
        val context = caller(session)
        val selection = (references.resolve(context, batchId, number) as? HarnessResult.Complete)?.value ?: return null
        val tracks = selection.batch.items
        if (!kernel.canReferenceMusic(context, tracks)) return null
        return tracks[selection.index].native as? QqMusicSongPage
    }

    suspend fun search(
        arguments: JSONObject,
        session: Long,
        visibleCapabilities: List<HarnessCapability>? = null,
        named: MusicTitleQuery? = null,
        current: () -> Boolean = { true },
    ): ExperienceChatReceipt {
        val request = arguments.musicSearch(named) ?: return ExperienceChatReceipt("invalid_arguments")
        val context = caller(session, current)
        val ticket = references.begin(context) ?: return ExperienceChatReceipt(ONLINE_STALE_ACCOUNT)
        val catalog = visibleCapabilities ?: kernel.catalog(context)
        val source = if (arguments.has("source")) (arguments.opt("source") as? String)?.takeIf(String::isNotBlank) ?: return ExperienceChatReceipt("invalid_arguments") else null
        val scope = arguments.optString("scope", "auto")
        if (scope !in setOf("auto", "public")) return ExperienceChatReceipt("invalid_arguments")
        val unavailable = if (source == NETEASE_HARNESS_SOURCE || (source == null && catalog.none { it.key == MusicOperations.Search })) "online_login_required" else "music_source_unavailable"
        return when (val queryResult = kernel.discover(request, context, catalog, source, scope == "public")) {
            is HarnessResult.Complete -> {
                currentCoroutineContext().ensureActive()
                publishSearchPage(context, ticket, catalog, queryResult.value, request.limit)
            }

            is HarnessResult.Failed -> {
                ExperienceChatReceipt(assistantFailure(queryResult.code, unavailable))
            }

            else -> {
                ExperienceChatReceipt(ExperienceChatCode.TOOL_FAILED)
            }
        }
    }

    private fun JSONObject.musicSearch(named: MusicTitleQuery?): MusicSearch? {
        if (!hasOnlyExperienceFields("query", "limit", "source", "scope", "kind")) return null
        val query = (opt("query") as? String)?.trim()?.takeIf { it.length in 1..100 } ?: return null
        if (!safeMusicText(query) || !Handoff.request(query)?.code.isNullOrEmpty()) return null
        val limit = if (has("limit")) jsonInt(opt("limit"), 1..10) ?: return null else 3
        val kind = optString("kind", MusicOperations.TRACK_TYPE)
        if (kind !in setOf(MusicOperations.TRACK_TYPE, MusicOperations.ALBUM_TYPE)) return null
        return MusicSearch(query, limit, kind = kind, named = named)
    }

    private fun publishSearchPage(
        context: HarnessContext,
        ticket: Long,
        catalog: List<HarnessCapability>,
        page: MusicSearchPage,
        limit: Int,
    ): ExperienceChatReceipt {
        val tracks = page.tracks.distinctBy(MusicCandidate::target).take(limit)
        if (tracks.isNotEmpty() && !kernel.canReferenceMusic(context, tracks)) {
            return ExperienceChatReceipt(if (context.isCurrent()) "music_source_unavailable" else ONLINE_STALE_ACCOUNT)
        }
        val receipt = publish(context, ticket, tracks, catalog, page.incomplete)
        if (page.more || page.incomplete || page.tracks.size > limit) receipt.body.put("more", true)
        return receipt
    }

    suspend fun albumTracks(
        batchId: String,
        number: Int,
        origin: ExperienceChatContext,
        current: () -> Boolean,
    ): ExperienceChatReceipt {
        val context = caller(origin.accountSession, current)
        val selected = (references.resolve(context, batchId, number) as? HarnessResult.Complete)?.value ?: return ExperienceChatReceipt(ONLINE_STALE_RESULTS)
        val album = selected.batch.items[selected.index]
        val provider = album.target.providerId
        if (album.target.type != MusicOperations.ALBUM_TYPE || !origin.capabilities.includes(provider, MusicOperations.AlbumTracks) ||
            !kernel.canReferenceMusic(context, listOf(album))
        ) {
            return ExperienceChatReceipt(ONLINE_STALE_RESULTS)
        }
        val ticket = references.begin(context) ?: return ExperienceChatReceipt(ONLINE_STALE_ACCOUNT)
        return when (val page = kernel.execute(provider, MusicOperations.AlbumTracks, context, album)) {
            is HarnessResult.Complete -> publish(context, ticket, page.value.tracks, origin.capabilities)
            is HarnessResult.Failed -> ExperienceChatReceipt(assistantFailure(page.code))
            else -> ExperienceChatReceipt(ExperienceChatCode.TOOL_FAILED)
        }
    }

    @Synchronized private fun publish(
        context: HarnessContext,
        ticket: Long,
        tracks: List<MusicCandidate>,
        catalog: List<HarnessCapability>,
        incomplete: Boolean = false,
    ): ExperienceChatReceipt {
        if (tracks.isNotEmpty() && !kernel.canReferenceMusic(context, tracks)) return ExperienceChatReceipt(ONLINE_STALE_RESULTS)
        return when (val published = references.publish(context, ticket, tracks, incomplete)) {
            is HarnessResult.Complete -> {
                val results = published.value?.results(catalog, context)
                if (results == null) {
                    ExperienceChatReceipt("online_search_empty")
                } else {
                    ExperienceChatReceipt("online_search_results", results.toToolJson(), results)
                }
            }

            is HarnessResult.Failed -> {
                ExperienceChatReceipt(assistantFailure(published.code))
            }

            else -> {
                ExperienceChatReceipt(ExperienceChatCode.TOOL_FAILED)
            }
        }
    }

    suspend fun prepareAttachment(
        track: ChatSelectedTrack,
        origin: ExperienceChatContext,
        guard: () -> Boolean,
    ): suspend () -> ExperienceChatReceipt {
        val context = caller(origin.accountSession, guard)
        if (track.accountSession != origin.accountSession || !context.isCurrent() ||
            origin.capabilities.none { it.providerId == track.source && it.key == MusicOperations.PreparePlay }
        ) {
            return receipt(ONLINE_STALE_RESULTS)
        }
        val selection = MusicSelection(listOf(track.playlistCandidate()), 0)
        return when (val prepared = kernel.prepareMusic(track.source, context, selection)) {
            is HarnessResult.Complete -> {
                { if (context.isCurrent()) commitPlay(context, track.source, prepared.value) else ExperienceChatReceipt(ONLINE_STALE_RESULTS) }
            }

            is HarnessResult.Failed -> {
                receipt(assistantFailure(prepared.code))
            }

            else -> {
                receipt(ExperienceChatCode.TOOL_FAILED)
            }
        }
    }

    suspend fun preparePlay(
        arguments: JSONObject,
        session: Long,
        visibleBatchId: String?,
        current: () -> Boolean = { true },
    ): suspend () -> ExperienceChatReceipt {
        val batchId = arguments.opt("batchId") as? String
        if (!arguments.hasOnlyExperienceFields("batchId", "number") || batchId.isNullOrBlank()) return receipt("invalid_arguments")
        val context = caller(session, current)
        if (!context.isCurrent()) return receipt(ONLINE_STALE_ACCOUNT)
        if (visibleBatchId != batchId) return receipt(ONLINE_STALE_RESULTS)
        val number = jsonInt(arguments.opt("number"), 1..Int.MAX_VALUE) ?: return receipt("online_invalid_number")
        val selection =
            when (val resolved = references.resolve(context, batchId, number)) {
                is HarnessResult.Complete -> resolved.value
                is HarnessResult.Failed -> return receipt(assistantFailure(resolved.code))
                else -> return receipt(ExperienceChatCode.TOOL_FAILED)
            }
        val tracks = selection.batch.items
        if (!kernel.canReferenceMusic(context, tracks)) return receipt(ONLINE_STALE_RESULTS)
        val selected = tracks[selection.index]
        val providerId = selected.target.providerId
        if (selected.target.type != MusicOperations.TRACK_TYPE || !selected.available) return receipt("online_track_unavailable")
        val queue = tracks.filter { it.target.providerId == providerId && it.target.type == MusicOperations.TRACK_TYPE }
        val prepared = kernel.prepareMusic(providerId, context, MusicSelection(queue, queue.indexOf(selected)))
        currentCoroutineContext().ensureActive()
        return when (prepared) {
            is HarnessResult.Complete -> {
                { withVisibleSelection(context, batchId, number) { commitPlay(context, providerId, prepared.value) } }
            }

            is HarnessResult.Failed -> {
                if (prepared.code == HarnessFailure.UNKNOWN_CAPABILITY) {
                    { withVisibleSelection(context, batchId, number) { readOnlySelection(selected, number) } }
                } else {
                    receipt(assistantFailure(prepared.code))
                }
            }

            else -> {
                receipt(ExperienceChatCode.TOOL_FAILED)
            }
        }
    }

    @Synchronized private fun withVisibleSelection(
        context: HarnessContext,
        batchId: String,
        number: Int,
        useSelection: () -> ExperienceChatReceipt,
    ): ExperienceChatReceipt =
        when (val current = references.resolve(context, batchId, number)) {
            is HarnessResult.Complete -> {
                if (kernel.canReferenceMusic(context, current.value.batch.items)) useSelection() else ExperienceChatReceipt(ONLINE_STALE_RESULTS)
            }

            is HarnessResult.Failed -> {
                ExperienceChatReceipt(assistantFailure(current.code))
            }

            else -> {
                ExperienceChatReceipt(ExperienceChatCode.TOOL_FAILED)
            }
        }

    private fun readOnlySelection(
        selected: MusicCandidate,
        number: Int,
    ): ExperienceChatReceipt =
        ExperienceChatReceipt(
            MUSIC_SOURCE_CANNOT_PLAY,
            JSONObject()
                .put("number", number)
                .put("title", selected.title.presentationText())
                .put("artist", selected.artist.presentationText())
                .put("album", selected.album.presentationText()),
        )

    private fun commitPlay(
        context: HarnessContext,
        providerId: String,
        prepared: HarnessKernel.PreparedMusic,
    ): ExperienceChatReceipt =
        when (val result = kernel.commitMusic(providerId, context, prepared)) {
            is HarnessResult.Submitted -> ExperienceChatReceipt("online_play_submitted")
            is HarnessResult.Failed -> ExperienceChatReceipt(assistantFailure(result.code))
            else -> ExperienceChatReceipt(ExperienceChatCode.TOOL_FAILED)
        }

    fun visiblePlaylists(session: Long): JSONArray = playlists.visible(caller(session))

    suspend fun executePlaylist(
        arguments: JSONObject,
        origin: ExperienceChatContext,
        current: () -> Boolean = { true },
    ): ExperienceChatReceipt {
        val operation = arguments.optString("operation")
        if (operation == "create_selected" || operation == "add_selected") {
            return writeChatSelection(origin, current, arguments, operation == "create_selected")
        }
        val result = playlists.execute(toolCaller(origin, current), arguments) { commit -> withContext(Dispatchers.Main.immediate) { commit() } }
        return result.receipt()
    }

    private suspend fun writeChatSelection(
        origin: ExperienceChatContext,
        current: () -> Boolean,
        arguments: JSONObject,
        create: Boolean,
    ): ExperienceChatReceipt {
        val field = if (create) "name" else "ref"
        if (!arguments.hasOnlyExperienceFields("operation", "source", field)) return ExperienceChatReceipt(ExperienceChatCode.INVALID_ARGUMENTS)
        val source = arguments.opt("source") as? String ?: return ExperienceChatReceipt(ExperienceChatCode.INVALID_ARGUMENTS)
        val value = (arguments.opt(field) as? String)?.trim()?.takeIf { it.isNotBlank() && it.length <= 80 && it.none(Char::isISOControl) }
        if ((arguments.has(field) || !create) && value == null) return ExperienceChatReceipt(ExperienceChatCode.INVALID_ARGUMENTS)
        val selection = origin.trackSelection ?: return ExperienceChatReceipt(HarnessFailure.STALE_REFERENCE)
        val tracks = selection.tracks.filter { it.source == source }
        if (tracks.isEmpty() || tracks.any { it.accountSession != origin.accountSession }) return ExperienceChatReceipt(HarnessFailure.STALE_REFERENCE)
        val name = if (create) value ?: selection.defaultName(tracks) else null
        val ref = value.takeUnless { create }
        val identity = JSONArray(listOf(selection.id, source, arguments.getString("operation"), name ?: ref)).toString()
        val createRequestId = UUID.nameUUIDFromBytes(identity.toByteArray(Charsets.UTF_8)).toString()
        val context = caller(origin.accountSession, current).copy(requestId = UUID.randomUUID().toString())
        return withContext(Dispatchers.IO) {
            playlists.writeSelected(context, source, tracks.map(ChatSelectedTrack::playlistCandidate), name, ref, createRequestId).receipt()
        }
    }

    suspend fun executeWeeklyPlaylist(
        arguments: JSONObject,
        origin: ExperienceChatContext,
        current: () -> Boolean = { true },
    ): ExperienceChatReceipt = weeklyPlaylist.execute(toolCaller(origin, current), arguments).receipt()

    private fun PlaylistSession.Result.receipt(): ExperienceChatReceipt =
        ExperienceChatReceipt(
            code,
            data,
            confirmation =
                approval?.let { pending ->
                    ExperienceApproval(
                        pending.label,
                        finish = { accept -> pending.finish(accept).receipt() },
                        interrupted =
                            pending.interrupted?.let { result ->
                                { result().receipt() }
                            },
                    )
                },
            detail = detail(),
        )

    private fun PlaylistSession.Result.detail(): String =
        when (code) {
            "playlist_list" -> {
                data.optJSONArray("playlists").rows { item, index ->
                    "$index. ${item.optString("name")} · ${item.optInt("count")} 首"
                }
            }

            "playlist_read", "playlist_order_verified" -> {
                val tracks =
                    data.optJSONArray("tracks").rows { item, index ->
                        "$index. ${item.optString("title")} · ${item.optString("artist")} · ${item.optString("album")}"
                    }
                if (code == "playlist_read") tracks else "${playlistLabel()}\n$tracks"
            }

            "playlist_saved" -> {
                playlistLabel()
            }

            "playlist_order_unverified" -> {
                val label =
                    data
                        .optString("name")
                        .takeIf(String::isNotBlank)
                        ?.let { "「$it」" }
                        .orEmpty()
                val progress = if (data.has("presentCount")) "已核对收录 ${data.optInt("presentCount")}/${data.optInt("requestedCount")} 首" else ""
                listOf(label, progress).filter(String::isNotBlank).joinToString(" · ")
            }

            "playlist_workflow_preview" -> {
                data.optJSONArray("items").rows { item, index ->
                    val options = item.optJSONArray("options")
                    val choice = item.opt("choice") as? Int
                    val state =
                        when (choice) {
                            null -> "待选择"
                            0 -> "跳过"
                            else -> "选择 $choice"
                        }
                    "$index. ${item.optString("title")} · $state" +
                        options.rows { option, number ->
                            val reason = if (option.optString("reason") == "same_recording") "同一录音" else "曲名和艺人匹配"
                            "\n  $number. ${option.optString("title")} · ${option.optString("artist")} · ${option.optString("album")} · $reason"
                        }
                }
            }

            "playlist_workflow_complete", "playlist_workflow_partial", "playlist_workflow_cancelled" -> {
                playlistProgressDetail()
            }

            else -> {
                ""
            }
        }

    private fun PlaylistSession.Result.playlistProgressDetail(): String {
        var complete = 0
        var remaining = 0
        val items =
            data.optJSONArray("items").rows { item, index ->
                val result = item.optString("result")
                if (result == "added" || result == "already_added") complete++
                if (result.isNotBlank() && result != "added" && result != "already_added" && !result.startsWith("skipped_")) remaining++
                val state =
                    when (result) {
                        "added" -> "已加入"
                        "already_added" -> "已在歌单"
                        "skipped_declined" -> "按选择跳过"
                        "skipped_unavailable" -> "无可用版本，已跳过"
                        "skipped_duplicate" -> "重复，已跳过"
                        "unavailable_object" -> "曲目不可用"
                        HarnessFailure.UNKNOWN_OUTCOME -> "提交结果待核对"
                        "not_started" -> "尚未执行"
                        else -> "待重试"
                    }
                "$index. ${item.optString("title")} · $state"
            }
        val summary = if (code == "playlist_workflow_partial" && items.isNotEmpty()) "已完成 $complete 首，待处理 $remaining 首\n" else ""
        val order =
            when (data.optString("orderIssue")) {
                "playlist_changed" -> "\n歌单已有其他改动，需要重新核对顺序。"
                "", "null" -> ""
                else -> "\n歌单曲序待核对。"
            }
        return summary + items + order
    }

    private fun PlaylistSession.Result.playlistLabel(): String =
        data
            .optString("name")
            .takeIf(String::isNotBlank)
            ?.let { "「$it」 · ${data.optInt("count")} 首" }
            .orEmpty()

    private fun JSONArray?.rows(format: (JSONObject, Int) -> String): String = if (this == null) "" else (0 until length()).mapNotNull { index -> optJSONObject(index)?.let { format(it, index + 1) } }.joinToString("\n")

    suspend fun executeNative(
        name: String,
        arguments: JSONObject,
        origin: ExperienceChatContext,
        current: () -> Boolean,
    ): ExperienceChatReceipt {
        val found = origin.tools[name]?.nativeCapability ?: return ExperienceChatReceipt("unknown_tool")
        val execution = currentCoroutineContext()
        var published: ExperienceTrackResults? = null
        val context = toolCaller(origin, current, canPublish = { execution.isActive }) { published = it }
        if (!kernel.isAvailable(found.providerId, found.key, context)) return ExperienceChatReceipt("unknown_tool")
        val toolName = checkNotNull(found.key.modelTool).name

        suspend fun run(confirmation: String? = null): HarnessResult<JSONObject> = kernel.executeModel(found.providerId, toolName, context, arguments, confirmation)
        return when (val result = run()) {
            is HarnessResult.Complete -> {
                ExperienceChatReceipt("native_result", result.value, published)
            }

            is HarnessResult.Submitted -> {
                ExperienceChatReceipt("native_submitted", result.value, published)
            }

            is HarnessResult.Failed -> {
                ExperienceChatReceipt(result.code)
            }

            is HarnessResult.Pending -> {
                ExperienceChatReceipt(
                    "requires_confirmation",
                    confirmation =
                        ExperienceApproval(found.key.modelTool.description, finish = { accept ->
                            if (!accept) {
                                kernel.cancelWrite(context)
                                ExperienceChatReceipt(HarnessFailure.CANCELLED)
                            } else {
                                when (val settled = run(result.confirmation)) {
                                    is HarnessResult.Complete -> ExperienceChatReceipt("native_result", settled.value, published)
                                    is HarnessResult.Submitted -> ExperienceChatReceipt("native_submitted", settled.value, published)
                                    is HarnessResult.Failed -> ExperienceChatReceipt(settled.code)
                                    else -> ExperienceChatReceipt(ExperienceChatCode.TOOL_FAILED)
                                }
                            }
                        }),
                )
            }
        }
    }

    private fun toolCaller(
        origin: ExperienceChatContext,
        current: () -> Boolean = { true },
        canPublish: () -> Boolean = { true },
        publishResult: (ExperienceTrackResults) -> Unit = {},
    ): HarnessContext {
        val context = caller(origin.accountSession, current)
        return context.copy(
            requestId = UUID.randomUUID().toString(),
            resolveMusic = { batchId, number ->
                if (batchId != origin.searchBatchId) {
                    null
                } else {
                    (references.resolve(context, batchId, number) as? HarnessResult.Complete)?.value?.let { selection ->
                        selection.batch.items[selection.index].takeIf { it.target.type == MusicOperations.TRACK_TYPE && kernel.canReferenceMusic(context, selection.batch.items) }
                    }
                }
            },
            publishMusic = publishResults@{ candidates ->
                if (!canPublish()) return@publishResults null
                val tracks = candidates.distinctBy(MusicCandidate::target).take(10)
                val ticket = references.begin(context) ?: return@publishResults null
                if (tracks.isNotEmpty() && !kernel.canReferenceMusic(context, tracks)) return@publishResults null
                if (!canPublish()) return@publishResults null
                val receipt = publish(context, ticket, tracks, origin.capabilities)
                receipt.searchResults?.also(publishResult)?.toToolJson()
            },
        )
    }

    private fun HarnessBatch<MusicCandidate>.results(
        catalog: List<HarnessCapability>,
        context: HarnessContext,
    ): ExperienceTrackResults {
        val rows =
            items.map { item ->
                val source = item.target.providerId
                val label =
                    catalog
                        .firstOrNull { it.providerId == source }
                        ?.providerLabel
                        ?.presentationText()
                        .orEmpty()
                val canPlay = catalog.includes(source, MusicOperations.PreparePlay) && kernel.isAvailable(source, MusicOperations.PreparePlay, context)
                ExperienceTrackRow(
                    item.title.presentationText(),
                    item.artist.presentationText(),
                    item.album.presentationText(),
                    available = item.target.type == MusicOperations.TRACK_TYPE && canPlay && item.available,
                    canOpenInProvider = item.native is QqMusicSongPage,
                    kind = item.target.type,
                    source = source,
                    providerLabel = label,
                    availableAtSource = item.available,
                )
            }
        return ExperienceTrackResults(
            id,
            rows,
            rows
                .map { it.providerLabel }
                .distinct()
                .singleOrNull()
                ?.takeIf(String::isNotBlank),
            incomplete = incomplete,
        )
    }

    private fun caller(
        session: Long,
        current: () -> Boolean = { true },
    ): HarnessContext {
        val generation = modelGeneration()
        return HarnessContext(HarnessCaller.Assistant, "$sessionId:$generation", session, isCurrent = { generation == modelGeneration() && accountCurrent(session) && current() })
    }

    private fun assistantFailure(
        code: String,
        unavailable: String = "music_source_unavailable",
    ): String =
        when (code) {
            HarnessFailure.STALE_CONTEXT -> ONLINE_STALE_ACCOUNT
            HarnessFailure.STALE_REFERENCE -> ONLINE_STALE_RESULTS
            HarnessFailure.INVALID_NUMBER -> "online_invalid_number"
            HarnessFailure.UNAVAILABLE_OBJECT -> "online_track_unavailable"
            HarnessFailure.UNKNOWN_CAPABILITY, HarnessFailure.UNAVAILABLE, HarnessFailure.FORBIDDEN -> unavailable
            else -> code
        }

    private fun receipt(code: String): suspend () -> ExperienceChatReceipt = { ExperienceChatReceipt(code) }
}

private fun String.presentationText(): String =
    buildString(length) {
        for (character in this@presentationText) {
            append(if (character.isISOControl() || character == '\u2028' || character == '\u2029') ' ' else character)
        }
    }.trim().take(160).trimEnd().dropLastWhile(Char::isHighSurrogate)
