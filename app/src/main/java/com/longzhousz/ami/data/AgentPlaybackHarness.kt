package com.longzhousz.ami.data

import com.longzhousz.ami.core.CloudPlaylist
import com.longzhousz.ami.core.CloudTracks
import com.longzhousz.ami.core.Song
import com.longzhousz.ami.core.digest
import com.longzhousz.ami.core.experience.hasOnlyExperienceFields
import com.longzhousz.ami.core.harness.HarnessCaller
import com.longzhousz.ami.core.harness.HarnessContext
import com.longzhousz.ami.core.harness.HarnessEffect
import com.longzhousz.ami.core.harness.HarnessFailure
import com.longzhousz.ami.core.harness.HarnessKey
import com.longzhousz.ami.core.harness.HarnessModelBinding
import com.longzhousz.ami.core.harness.HarnessModelTool
import com.longzhousz.ami.core.harness.HarnessObject
import com.longzhousz.ami.core.harness.HarnessOperation
import com.longzhousz.ami.core.harness.HarnessProvider
import com.longzhousz.ami.core.harness.HarnessReconciliation
import com.longzhousz.ami.core.harness.HarnessReferences
import com.longzhousz.ami.core.harness.HarnessResult
import com.longzhousz.ami.core.harness.HarnessWritePolicy
import com.longzhousz.ami.core.harness.MusicCandidate
import com.longzhousz.ami.core.harness.MusicOperations
import com.longzhousz.ami.core.harness.MusicSelection
import com.longzhousz.ami.playback.PlayMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

internal fun agentPlaybackHarnessProvider(
    cloud: CloudMusic,
    actions: () -> AgentActions,
): HarnessProvider = AgentPlaybackHarness(cloud, actions).provider()

private const val SOURCE = "playback"
private const val PAGE_SIZE = 10
private const val QUEUE_LIMIT = 1000
private val collectionTypes = arrayOf("created", "album", "liked")

private data class PlaybackCall(
    val action: String,
    val positionMs: Long?,
    val mode: String?,
)

private data class QueueCall(
    val action: String,
    val batchId: String,
    val number: Int?,
    val destination: Int?,
)

private data class Position(
    val batchId: String,
    val number: Int,
)

private data class FavoriteCall(
    val track: Position,
    val liked: Boolean,
)

private data class AddCall(
    val track: Position,
    val destination: Int?,
)

private data class ReplaceCall(
    val tracks: List<Position>,
)

private data class CollectionQuery(
    val kind: String,
    val query: String,
    val offset: Int,
)

private data class CollectionTracks(
    val collection: Position,
    val offset: Int,
)

private data class CollectionRow(
    val account: Long,
    val collection: CloudPlaylist,
)

private data class QueueView(
    val account: Long,
    val revision: Long,
    val ids: List<String>,
    val visible: IntRange,
    val currentNumber: Int?,
) {
    fun shown(number: Int): Boolean = number in visible || number == currentNumber
}

private class AgentPlaybackHarness(
    private val cloud: CloudMusic,
    private val getActions: () -> AgentActions,
) {
    private val actions get() = getActions()
    private val queue = HarnessReferences<QueueView>(identity = { HarnessObject(SOURCE, "queue", it.revision.toString(), it.account) }, maxItems = 1)
    private val collections = HarnessReferences<CollectionRow>(identity = { HarnessObject(NETEASE_HARNESS_SOURCE, it.collection.kind, it.collection.id, it.account) })
    private val assistantOnly: (HarnessContext) -> Boolean = { it.caller == HarnessCaller.Assistant }
    private val onlineAvailable: (HarnessContext) -> Boolean = { assistantOnly(it) && cloud.isAgentAccountCurrent(it.account) }

    fun provider(): HarnessProvider = HarnessProvider(SOURCE, "AMI 播放与曲库", playerOperations() + favoriteOperations() + onlineOperations())

    private fun playerOperations(): List<HarnessOperation<*, *>> =
        listOf(
            operation(
                key("playback_status", "读取原生播放状态与队列的 1 起始编号。用 offset 查看下一页。", schema("offset" to integer), ::offset),
                handler = ::playbackStatus,
            ),
            operation(
                key(
                    "playback_control",
                    "执行用户要求的播放控制。seek 使用毫秒，mode 使用 loop、one 或 shuffle。",
                    schema("action" to choices("pause", "resume", "toggle", "next", "previous", "seek", "mode", "stop"), "positionMs" to integer, "mode" to choices("loop", "one", "shuffle"), required = listOf("action")),
                    ::playbackCall,
                    effect = HarnessEffect.Playback,
                ),
                handler = ::controlPlayback,
            ),
            operation(
                key(
                    "queue_control",
                    "根据 playback_status 的 queueBatchId 使用队列快照。jump、remove、move 都用原队列的 1 起始 number，move 另给 1 起始 destination；clear 需要用户明确清空。",
                    schema("action" to choices("jump", "remove", "move", "clear"), "queueBatchId" to string, "number" to integer, "destination" to integer, required = listOf("action", "queueBatchId")),
                    ::queueCall,
                    effect = HarnessEffect.Playback,
                ),
                handler = ::controlQueue,
            ),
            operation(
                key(
                    "queue_add",
                    "从已展示的曲目批次加入一首歌；destination 为插入位置，从 1 开始，省略表示追加。私人 FM 队列不能编排。",
                    positionSchema("destination" to integer),
                    ::addCall,
                    effect = HarnessEffect.Playback,
                ),
                handler = ::addCandidate,
            ),
            operation(
                key(
                    "queue_replace",
                    "按用户指定的顺序将已展示的同来源候选放入新队列并从第一首起播。numbers 为候选批次中的 1 起始序号数组。私人 FM 队列不能编排。",
                    schema("batchId" to string, "numbers" to JSONObject().put("type", "array").put("items", integer), required = listOf("batchId", "numbers")),
                    ::replaceCall,
                    effect = HarnessEffect.Playback,
                ),
                handler = ::replaceQueue,
            ),
        )

    private fun favoriteOperations(): List<HarnessOperation<*, *>> =
        listOf(
            operation(
                key("favorite_read", "读取已展示歌曲在所属来源的红心状态。当前曲目使用 playback_status 的 queueBatchId 和 currentNumber。", positionSchema(), ::trackPosition),
                handler = ::favoriteStatus,
            ),
            operation(
                key(
                    "favorite_set",
                    "按用户明确要求设置一首已展示歌曲的红心状态。当前曲目使用 playback_status 的 queueBatchId 和 currentNumber。仅影响所选歌曲所属来源。",
                    positionSchema("liked" to boolean, required = listOf("batchId", "number", "liked")),
                    ::favoriteCall,
                    effect = HarnessEffect.Write,
                ),
                policy =
                    HarnessWritePolicy(
                        target = { context, request -> resolveTrack(context, request.track)?.let { it.copy(providerId = SOURCE, type = "favorite:${it.providerId}") } },
                        fingerprint = { request -> digest("${request.track.batchId}\u0000${request.track.number}\u0000${request.liked}") },
                        reconcile = { context, request ->
                            resolveTrack(context, request.track)?.let { actions.reconcileCandidateLike(it, request.liked) } ?: HarnessReconciliation.Unknown
                        },
                    ),
                handler = ::setFavorite,
            ),
        )

    private fun onlineOperations(): List<HarnessOperation<*, *>> =
        listOf(
            operation(
                key(
                    "online_collections",
                    "用 kind=created、album 或 liked 浏览当前网易云账号的自建歌单、收藏专辑或红心歌单。query 可按名称过滤，offset 可翻页。",
                    schema("kind" to choices(*collectionTypes), "query" to string, "offset" to integer, required = listOf("kind")),
                    ::collectionQuery,
                ),
                available = onlineAvailable,
                handler = ::listCollections,
            ),
            operation(
                key(
                    "online_collection_tracks",
                    "用 online_collections 的 batchId 与显示序号读取歌曲，获得可交给 online_play 的曲目批次。offset 可翻页。",
                    positionSchema("offset" to integer),
                    ::collectionTracks,
                ),
                available = onlineAvailable,
                handler = ::readCollection,
            ),
            operation(
                key("online_discovery", "读取网易云私人 FM 或每日推荐的曲目候选；保留当前播放。", schema("kind" to choices("fm", "daily"), required = listOf("kind")), ::discoveryKind),
                available = onlineAvailable,
                handler = ::readDiscovery,
            ),
            operation(
                key("online_start_discovery", "在用户明确要求现在播放私人 FM 或每日推荐时启动原生播放。", schema("kind" to choices("fm", "daily"), required = listOf("kind")), ::discoveryKind, effect = HarnessEffect.Playback),
                available = onlineAvailable,
                handler = { context, kind -> onlineResult { actions.playDiscovery(context, kind) } },
            ),
            operation(
                key(
                    "online_library_control",
                    "根据用户要求刷新网易云曲库或红心，或取消正在准备的在线播放。",
                    schema("action" to choices("refresh_library", "refresh_favorites", "cancel_preparation"), required = listOf("action")),
                    ::onlineLibraryAction,
                    effect = HarnessEffect.Playback,
                ),
                available = onlineAvailable,
                handler = ::controlOnlineLibrary,
            ),
        )

    private suspend fun playbackStatus(
        context: HarnessContext,
        offset: Int,
    ): HarnessResult<JSONObject> =
        withContext(Dispatchers.Main.immediate) {
            val state = actions.playbackSnapshot()
            val currentIndex = state.currentIndex
            val body =
                actions.playbackStatus(includeIdentifiers = false).apply {
                    put("connected", state.connected)
                    put("count", state.queue.size)
                    put("currentNumber", currentIndex?.plus(1) ?: JSONObject.NULL)
                    put("privateFm", actions.inPrivateFm())
                }
            val ticket = queue.begin(context) ?: return@withContext failed(HarnessFailure.STALE_CONTEXT)
            val from = offset.coerceAtMost(state.queue.size)
            val songs = state.queue.subList(from, (from + PAGE_SIZE).coerceAtMost(state.queue.size))
            val view =
                state.queue.takeIf(List<String>::isNotEmpty)?.let {
                    QueueView(context.account, state.queueRevision, it, offset + 1..offset + songs.size, currentIndex?.plus(1))
                }
            val published = queue.publish(context, ticket, listOfNotNull(view))
            if (published !is HarnessResult.Complete) return@withContext failed(HarnessFailure.STALE_CONTEXT)
            val rows = songs.mapIndexed { index, id -> queueRow(actions.readableSong(id), offset + index + 1) }
            body.put("queueBatchId", published.value?.id?.let { "q$it" } ?: JSONObject.NULL)
            body.put("tracks", JSONArray(rows))
            body.put("more", offset + songs.size < state.queue.size)
            body.put("nextOffset", offset + songs.size)
            val current = actions.readableSong(state.id.orEmpty())
            if (current != null && currentIndex != null) body.put("currentTrack", queueRow(current, currentIndex + 1))
            HarnessResult.Complete(body)
        }

    private suspend fun controlPlayback(
        context: HarnessContext,
        request: PlaybackCall,
    ): HarnessResult<JSONObject> =
        withContext(Dispatchers.Main.immediate) {
            ensureActive()
            if (!context.isCurrent()) return@withContext failed(HarnessFailure.STALE_CONTEXT)
            val state = actions.playbackSnapshot()
            if (!state.connected || state.id == null) return@withContext failed("playback_unavailable")
            if (request.action == "mode" && actions.inPrivateFm()) return@withContext failed("private_fm_queue_locked")
            when (request.action) {
                "pause" -> {
                    actions.pause()
                }

                "seek" -> {
                    if (!actions.seek(checkNotNull(request.positionMs))) return@withContext failed(HarnessFailure.INVALID_ARGUMENTS)
                }

                else -> {
                    val name = if (request.action == "resume") "play" else request.action
                    actions.execute("player.$name", JSONObject().put("mode", request.mode))
                }
            }
            HarnessResult.Submitted(JSONObject().put("action", request.action))
        }

    private suspend fun controlQueue(
        context: HarnessContext,
        request: QueueCall,
    ): HarnessResult<JSONObject> =
        withContext(Dispatchers.Main.immediate) {
            ensureActive()
            if (!context.isCurrent()) return@withContext failed(HarnessFailure.STALE_CONTEXT)
            if (actions.inPrivateFm()) return@withContext failed("private_fm_queue_locked")
            val view = queueView(context, request.batchId) ?: return@withContext failed(HarnessFailure.STALE_REFERENCE)
            if (!actions.liveQueueMatches(view.ids)) return@withContext failed(HarnessFailure.STALE_REFERENCE)
            if (request.number != null && !view.shown(request.number)) return@withContext failed(HarnessFailure.INVALID_NUMBER)
            if (request.destination != null && request.destination !in 1..view.ids.size) return@withContext failed(HarnessFailure.INVALID_NUMBER)
            when (request.action) {
                "jump" -> {
                    val index = checkNotNull(request.number) - 1
                    val id = view.ids.getOrNull(index) ?: return@withContext failed(HarnessFailure.INVALID_NUMBER)
                    if (actions.readableSong(id) == null) return@withContext failed(HarnessFailure.UNAVAILABLE_OBJECT)
                    if (!actions.jump(index)) return@withContext failed(HarnessFailure.STALE_REFERENCE)
                }

                "remove" -> {
                    actions.removeQueueItem(checkNotNull(request.number) - 1)
                }

                "move" -> {
                    actions.moveQueueItem(checkNotNull(request.number) - 1, checkNotNull(request.destination) - 1)
                }

                "clear" -> {
                    actions.execute("queue.clear", JSONObject())
                }
            }
            HarnessResult.Submitted(JSONObject().put("action", request.action))
        }

    private suspend fun controlOnlineLibrary(
        context: HarnessContext,
        action: String,
    ): HarnessResult<JSONObject> =
        withContext(Dispatchers.Main.immediate) {
            ensureActive()
            if (!context.isCurrent() || !cloud.isAgentAccountCurrent(context.account)) return@withContext failed(HarnessFailure.STALE_CONTEXT)
            actions.execute(action, JSONObject())
            HarnessResult.Submitted(JSONObject())
        }

    private fun queueView(
        context: HarnessContext,
        batchId: String,
    ): QueueView? {
        if (!batchId.startsWith("qb")) return null
        val visible = queue.current(context)?.takeIf { "q${it.id}" == batchId } ?: return null
        val state = actions.playbackSnapshot()
        return visible.items.single().takeIf { it.revision == state.queueRevision && it.ids == state.queue }
    }

    private suspend fun addCandidate(
        context: HarnessContext,
        request: AddCall,
    ): HarnessResult<JSONObject> =
        withContext(Dispatchers.Main.immediate) {
            val target = candidate(context, request.track) ?: return@withContext failed(HarnessFailure.STALE_REFERENCE)
            onlineResult {
                actions.submitCandidateAddition(context, target, request.destination?.minus(1)) { candidate(context, request.track)?.target == target.target }
            }
        }

    private suspend fun replaceQueue(
        context: HarnessContext,
        request: ReplaceCall,
    ): HarnessResult<JSONObject> {
        val tracks = request.tracks.map { candidate(context, it) ?: return failed(HarnessFailure.STALE_REFERENCE) }
        if (tracks.any { !it.available || it.target.providerId != tracks.first().target.providerId }) return failed(HarnessFailure.UNAVAILABLE_OBJECT)
        return when (
            val result =
                actions.playCandidates(context, MusicSelection(tracks, 0)) {
                    request.tracks.map { candidate(context, it)?.target } == tracks.map(MusicCandidate::target)
                }
        ) {
            is HarnessResult.Submitted -> HarnessResult.Submitted(JSONObject().put("count", tracks.size))
            is HarnessResult.Failed -> result
            else -> failed(HarnessFailure.UNAVAILABLE_OBJECT)
        }
    }

    private fun candidate(
        context: HarnessContext,
        reference: Position,
    ): MusicCandidate? =
        context.resolveMusic(reference.batchId, reference.number)?.takeIf {
            it.target.account == context.account && it.target.type == MusicOperations.TRACK_TYPE
        }

    private fun resolveTrack(
        context: HarnessContext,
        reference: Position,
    ): HarnessObject? {
        val result = candidate(context, reference)?.target
        if (result != null) return result.takeIf { it.providerId == LOCAL_HARNESS_SOURCE || it.providerId == NETEASE_HARNESS_SOURCE }
        val id = queueView(context, reference.batchId)?.takeIf { it.shown(reference.number) }?.ids?.getOrNull(reference.number - 1) ?: return null
        val song = actions.readableSong(id) ?: return null
        val source = if (song.id.startsWith("netease:")) NETEASE_HARNESS_SOURCE else LOCAL_HARNESS_SOURCE
        return HarnessObject(source, MusicOperations.TRACK_TYPE, song.id.removePrefix("netease:"), context.account)
    }

    private suspend fun favoriteStatus(
        context: HarnessContext,
        request: Position,
    ): HarnessResult<JSONObject> {
        val target = resolveTrack(context, request) ?: return failed(HarnessFailure.STALE_REFERENCE)
        val liked = actions.candidateLike(target) ?: return failed("like_unavailable")
        return HarnessResult.Complete(actions.likeReceipt(target, liked))
    }

    private suspend fun setFavorite(
        context: HarnessContext,
        request: FavoriteCall,
    ): HarnessResult<JSONObject> {
        val target = resolveTrack(context, request.track) ?: return failed(HarnessFailure.STALE_REFERENCE)
        return onlineResult { actions.setCandidateLike(context, target, request.liked) }
    }

    private suspend fun listCollections(
        context: HarnessContext,
        request: CollectionQuery,
    ): HarnessResult<JSONObject> =
        onlineResult {
            val ticket = collections.begin(context) ?: return@onlineResult failed(HarnessFailure.STALE_CONTEXT)
            val all = cloud.collectionsForAgent(request.kind, context.account).filter { it.title.contains(request.query, ignoreCase = true) }
            val rows = all.drop(request.offset).take(PAGE_SIZE)
            val published = collections.publish(context, ticket, rows.map { CollectionRow(context.account, it) })
            if (published !is HarnessResult.Complete) return@onlineResult failed(HarnessFailure.STALE_REFERENCE)
            val end = request.offset + rows.size
            HarnessResult.Complete(
                JSONObject()
                    .put("batchId", published.value?.id?.let { "c$it" } ?: JSONObject.NULL)
                    .put("collections", JSONArray(rows.mapIndexed(::collectionRow)))
                    .put("nextOffset", end)
                    .put("more", end < all.size),
            )
        }

    private suspend fun readCollection(
        context: HarnessContext,
        request: CollectionTracks,
    ): HarnessResult<JSONObject> =
        onlineResult {
            val visible = collections.current(context)?.takeIf { "c${it.id}" == request.collection.batchId } ?: return@onlineResult failed(HarnessFailure.STALE_REFERENCE)
            val row = visible.items.getOrNull(request.collection.number - 1) ?: return@onlineResult failed(HarnessFailure.INVALID_NUMBER)
            val page = cloud.collectionTracksForAgent(row.collection, request.offset, context.account)
            if (collections.current(context)?.id != visible.id) return@onlineResult failed(HarnessFailure.STALE_REFERENCE)
            publishTracks(context, page, request.offset)
        }

    private suspend fun readDiscovery(
        context: HarnessContext,
        kind: String,
    ): HarnessResult<JSONObject> =
        onlineResult {
            val tracks = cloud.discoveryForAgent(kind, context.account).take(PAGE_SIZE)
            publishTracks(context, CloudTracks(tracks, tracks.size, false))
        }

    private fun publishTracks(
        context: HarnessContext,
        page: CloudTracks,
        offset: Int = 0,
    ): HarnessResult<JSONObject> {
        val tracks = page.tracks.take(PAGE_SIZE)
        val references = context.publishMusic(tracks.distinctBy { it.id }.map { it.harnessCandidate(context.account) })
        if (tracks.isNotEmpty() && references == null) return failed(HarnessFailure.STALE_REFERENCE)
        val truncated = page.tracks.size > tracks.size
        val nextOffset = if (truncated) offset + tracks.size else page.nextOffset
        return HarnessResult.Complete((references ?: JSONObject()).put("nextOffset", nextOffset).put("more", page.more || truncated))
    }

    private fun <P : Any> operation(
        key: HarnessKey<P, JSONObject>,
        available: (HarnessContext) -> Boolean = assistantOnly,
        policy: HarnessWritePolicy<P, JSONObject>? = null,
        handler: suspend (HarnessContext, P) -> HarnessResult<JSONObject>,
    ) = HarnessOperation(key, available = available, write = policy, handler = handler)
}

private suspend fun onlineResult(execute: suspend () -> HarnessResult<JSONObject>): HarnessResult<JSONObject> =
    try {
        execute()
    } catch (_: StaleOnlineAccount) {
        failed("online_stale_account")
    } catch (_: NeteaseLoginExpired) {
        failed("online_login_required")
    }

private fun failed(code: String) = HarnessResult.Failed(code)

private fun queueRow(
    song: Song?,
    number: Int,
): JSONObject =
    JSONObject().put("number", number).put("available", song != null).apply {
        if (song != null) {
            put("title", displayText(song.title))
            put("artist", displayText(song.artist))
            put("album", displayText(song.album))
            put("source", if (song.id.startsWith("netease:")) NETEASE_HARNESS_SOURCE else LOCAL_HARNESS_SOURCE)
        }
    }

private fun collectionRow(
    index: Int,
    row: CloudPlaylist,
): JSONObject =
    JSONObject()
        .put("number", index + 1)
        .put("kind", row.kind)
        .put("title", displayText(row.title))
        .put("artist", displayText(row.artist))
        .put("count", row.count)

private fun displayText(text: String): String =
    text
        .take(160)
        .dropLastWhile(Char::isHighSurrogate)
        .map { if (it.isISOControl() || it == '\u2028' || it == '\u2029') ' ' else it }
        .joinToString("")
        .trim()

private fun playbackCall(args: JSONObject): PlaybackCall? {
    val action = args.opt("action") as? String ?: return null
    return when (action) {
        "seek" -> args.optWhole("positionMs")?.takeIf { it >= 0 && args.hasOnlyExperienceFields("action", "positionMs") }?.let { PlaybackCall(action, it, null) }
        "mode" -> (args.opt("mode") as? String)?.takeIf { appPlayMode(it) && args.hasOnlyExperienceFields("action", "mode") }?.let { PlaybackCall(action, null, it) }
        "pause", "resume", "toggle", "next", "previous", "stop" -> PlaybackCall(action, null, null).takeIf { args.hasOnlyExperienceFields("action") }
        else -> null
    }
}

private fun appPlayMode(mode: String): Boolean = PlayMode.entries.any { it.name.lowercase() == mode }

private fun queueCall(args: JSONObject): QueueCall? {
    val action = args.opt("action") as? String ?: return null
    val batch = args.batch("queueBatchId") ?: return null
    return when (action) {
        "clear" -> {
            QueueCall(action, batch, null, null).takeIf { args.hasOnlyExperienceFields("action", "queueBatchId") }
        }

        "jump", "remove" -> {
            args.number()?.takeIf { args.hasOnlyExperienceFields("action", "queueBatchId", "number") }?.let { QueueCall(action, batch, it, null) }
        }

        "move" -> {
            if (!args.hasOnlyExperienceFields("action", "queueBatchId", "number", "destination")) return null
            QueueCall(action, batch, args.number() ?: return null, args.number("destination") ?: return null)
        }

        else -> {
            null
        }
    }
}

private fun trackPosition(args: JSONObject): Position? = position(args).takeIf { args.hasOnlyExperienceFields("batchId", "number") }

private fun favoriteCall(args: JSONObject): FavoriteCall? {
    if (!args.hasOnlyExperienceFields("batchId", "number", "liked")) return null
    return FavoriteCall(position(args) ?: return null, args.opt("liked") as? Boolean ?: return null)
}

private fun addCall(args: JSONObject): AddCall? {
    if (!args.hasOnlyExperienceFields("batchId", "number", "destination")) return null
    val destination = if (args.has("destination")) args.number("destination") ?: return null else null
    return AddCall(position(args) ?: return null, destination)
}

private fun replaceCall(args: JSONObject): ReplaceCall? {
    if (!args.hasOnlyExperienceFields("batchId", "numbers")) return null
    val batch = args.batch() ?: return null
    val values = args.optJSONArray("numbers")?.takeIf { it.length() in 1..PAGE_SIZE } ?: return null
    val numbers = List(values.length()) { index -> whole(values.opt(index))?.takeIf { it in 1L..QUEUE_LIMIT.toLong() }?.toInt() ?: return null }
    if (numbers.distinct().size != numbers.size) return null
    return ReplaceCall(numbers.map { Position(batch, it) })
}

private fun collectionQuery(args: JSONObject): CollectionQuery? {
    if (!args.hasOnlyExperienceFields("kind", "query", "offset")) return null
    val kind = (args.opt("kind") as? String)?.takeIf { it in collectionTypes } ?: return null
    val query = if (args.has("query")) (args.opt("query") as? String)?.trim()?.takeIf { it.length <= 100 } ?: return null else ""
    return CollectionQuery(kind, query, args.offset(QUEUE_LIMIT) ?: return null)
}

private fun collectionTracks(args: JSONObject): CollectionTracks? {
    if (!args.hasOnlyExperienceFields("batchId", "number", "offset")) return null
    return CollectionTracks(position(args) ?: return null, args.offset(20_000) ?: return null)
}

private fun offset(args: JSONObject): Int? = args.offset(QUEUE_LIMIT).takeIf { args.hasOnlyExperienceFields("offset") }

private fun discoveryKind(args: JSONObject): String? = (args.opt("kind") as? String)?.takeIf { it in setOf("fm", "daily") && args.hasOnlyExperienceFields("kind") }

private fun onlineLibraryAction(args: JSONObject): String? {
    if (!args.hasOnlyExperienceFields("action")) return null
    return when (args.opt("action")) {
        "refresh_library" -> "online.library.refresh"
        "refresh_favorites" -> "online.likes.refresh"
        "cancel_preparation" -> "online.prepare.cancel"
        else -> null
    }
}

private fun position(args: JSONObject): Position? {
    val batch = args.batch() ?: return null
    return Position(batch, args.number() ?: return null)
}

private fun JSONObject.batch(key: String = "batchId") = (opt(key) as? String)?.takeIf { it.length in 1..80 }

private fun JSONObject.number(field: String = "number") = optWhole(field)?.takeIf { it in 1L..QUEUE_LIMIT.toLong() }?.toInt()

private fun JSONObject.offset(maximum: Int): Int? = if (has("offset")) optWhole("offset")?.takeIf { it in 0L..maximum.toLong() }?.toInt() else 0

private fun JSONObject.optWhole(key: String): Long? = whole(opt(key))

private fun whole(value: Any?): Long? =
    when (value) {
        is Int -> value.toLong()
        is Long -> value
        else -> null
    }

private fun <P : Any> key(
    name: String,
    description: String,
    parameters: JSONObject,
    decode: (JSONObject) -> P?,
    effect: HarnessEffect = HarnessEffect.Read,
) = HarnessKey(name, effect, HarnessModelTool(name, description, parameters), HarnessModelBinding(decode) { it: JSONObject -> it })

private val string get() = JSONObject().put("type", "string")
private val integer get() = JSONObject().put("type", "integer")
private val boolean get() = JSONObject().put("type", "boolean")

private fun choices(vararg values: String) = string.put("enum", JSONArray(values.toList()))

private fun positionSchema(
    vararg extra: Pair<String, JSONObject>,
    required: List<String> = listOf("batchId", "number"),
) = schema("batchId" to string, "number" to integer, *extra, required = required)

private fun schema(
    vararg properties: Pair<String, JSONObject>,
    required: List<String> = emptyList(),
) = JSONObject()
    .put("type", "object")
    .put("properties", JSONObject(properties.toMap()))
    .put("required", JSONArray(required))
    .put("additionalProperties", false)
