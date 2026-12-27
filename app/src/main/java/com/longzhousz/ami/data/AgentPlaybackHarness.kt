package com.longzhousz.ami.data

import com.longzhousz.ami.core.AudioQuality
import com.longzhousz.ami.core.CloudPlaylist
import com.longzhousz.ami.core.CloudTracks
import com.longzhousz.ami.core.LYRIC_QUERY_LIMIT
import com.longzhousz.ami.core.QueueRows
import com.longzhousz.ami.core.Song
import com.longzhousz.ami.core.digest
import com.longzhousz.ami.core.experience.hasOnlyExperienceFields
import com.longzhousz.ami.core.findLyricPositions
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
import com.longzhousz.ami.core.isCloudSong
import com.longzhousz.ami.core.jsonInt
import com.longzhousz.ami.core.jsonLong
import com.longzhousz.ami.core.queueSourceFilter
import com.longzhousz.ami.core.timing
import com.longzhousz.ami.playback.PlayMode
import com.longzhousz.ami.playback.PlaybackState
import com.longzhousz.ami.playback.playNextDestination
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

internal fun agentPlaybackHarnessProvider(
    cloud: CloudMusic,
    hiddenSources: () -> Set<String> = { emptySet() },
    actions: () -> AgentActions,
): HarnessProvider = AgentPlaybackHarness(cloud, hiddenSources, actions).provider()

private const val SOURCE = "playback"
private const val PAGE_SIZE = 10
private const val QUEUE_LIMIT = 1000
private val collectionTypes = arrayOf("created", "album", "liked")

private data class PlaybackCall(
    val action: String,
    val positionMs: Long? = null,
    val mode: String? = null,
    val offsetMs: Long? = null,
    val lyric: LyricQuery? = null,
)

private data class LyricQuery(
    val query: String,
    val offset: Int,
)

private data class QueueQuery(
    val query: String,
    val offset: Int,
    val currentOnly: Boolean = false,
    val durationOnly: Boolean = false,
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
    val rows: QueueRows,
    val hidden: Set<String>,
    val visibleNumbers: Set<Int>,
    val currentIndex: Int?,
)

private class AgentPlaybackHarness(
    private val cloud: CloudMusic,
    private val hiddenSources: () -> Set<String>,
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
                key(
                    "playback_status",
                    "读取播放状态与队列。单独传 currentOnly=true 查当前歌曲、音质、红心或撤销状态。currentTrack.sourceQuality 是实际音源或本地格式，cached 表示来自缓存。单独传 durationOnly=true 查可见歌曲总时长 totalMs，只有到队尾的顺序明确时才有 remainingMs。缺少信息时不要推测。用 query 按歌曲、艺人、专辑查找。number 是当前布局下未搜索时的队列编号，从 1 开始。保留 query 并用 nextOffset 翻页。同名多条时先请用户选编号。",
                    schema("query" to string, "offset" to integer, "currentOnly" to boolean, "durationOnly" to boolean),
                    ::queueQuery,
                ),
                handler = ::playbackStatus,
            ),
            operation(
                key(
                    "lyric_positions",
                    "查找当前歌曲已载入的原文歌词，query 传用户给出的片段。只返回匹配次数与时间点，不改变播放。用 nextOffset 翻页。",
                    schema("query" to string, "offset" to integer, required = listOf("query")),
                    ::lyricQuery,
                ),
                handler = { context, query -> locateLyric(context, query, seek = false) },
            ),
            operation(
                key(
                    "playback_control",
                    "执行用户要求的播放控制。seek 用绝对位置 positionMs，seek_relative 用有符号的 offsetMs（快进为正，后退为负），单位毫秒。seek_lyric 按用户指定的原文片段 query 跳转，occurrence 从 1 开始，默认第 1 处。跳转保持播放或暂停状态。mode 使用 loop、one 或 shuffle。",
                    schema(
                        "action" to choices("pause", "resume", "toggle", "next", "previous", "seek", "seek_relative", "seek_lyric", "mode", "stop"),
                        "positionMs" to integer,
                        "offsetMs" to integer,
                        "query" to string,
                        "occurrence" to integer,
                        "mode" to choices("loop", "one", "shuffle"),
                        required = listOf("action"),
                    ),
                    ::playbackCall,
                    effect = HarnessEffect.Playback,
                ),
                handler = ::controlPlayback,
            ),
            operation(
                key(
                    "queue_control",
                    "使用最新 playback_status 的 queueBatchId 和已展示的原队列 number。jump 立即播放，play_next 在列表循环中排到下一首，remove 仅从队列移除，move 另给从 1 开始的 destination。仅当用户明确要求撤销队列操作且 canUndo 为 true 时使用 undo，不传序号。clear 需要用户明确清空。",
                    schema("action" to choices("jump", "play_next", "remove", "move", "undo", "clear"), "queueBatchId" to string, "number" to integer, "destination" to integer, required = listOf("action", "queueBatchId")),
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
        request: QueueQuery,
    ): HarnessResult<JSONObject> =
        withContext(Dispatchers.Main.immediate) {
            if (request.durationOnly) queueTiming(context) else queueStatus(context, request)
        }

    private suspend fun queueStatus(
        context: HarnessContext,
        request: QueueQuery,
    ): HarnessResult<JSONObject> {
        val ticket = queue.begin(context) ?: return failed(HarnessFailure.STALE_CONTEXT)
        val original = actions.playbackSnapshot()
        val hidden = hiddenSources()
        val (entries, page) = actions.queuePage(original.queue, hidden, request.query, request.offset, PAGE_SIZE, context.account)
        if (!context.isCurrent()) return failed(HarnessFailure.STALE_CONTEXT)
        val state = actions.playbackSnapshot()
        if (state.queueRevision != original.queueRevision || hidden != hiddenSources()) return failed(HarnessFailure.STALE_REFERENCE)
        // An unavailable placeholder keeps its position but grants no permission to act
        // on the song if access returns before the next request.
        val read = actions.queueSongReader(context.account)
        val visibleNumbers = mutableSetOf<Int>()

        fun readable(row: Int) = read(state.queue[entries.indexAt(row)])?.also { visibleNumbers += row + 1 }

        val rows = if (request.currentOnly) emptyList() else page.indices.map { row -> queueRow(readable(row), row + 1) }
        val current = entries.rowOf(state.currentIndex)
        val now = current?.let { row -> readable(row)?.let { currentTrack(it, row + 1, state, request.currentOnly) } }
        val view = QueueView(context.account, state.queueRevision, entries, hidden, visibleNumbers, state.currentIndex)
        val body =
            actions.playbackStatus(includeIdentifiers = false).apply {
                put("connected", state.connected)
                put("count", entries.size)
                put("hiddenCount", state.queue.size - entries.size)
                put("matchCount", page.count)
                put("currentNumber", current?.plus(1) ?: JSONObject.NULL)
                if (now != null) put("currentTrack", now)
                put("privateFm", actions.inPrivateFm())
                put("canUndo", actions.undoableQueueRevision(hidden) == state.queueRevision)
            }
        val published = queue.publish(context, ticket, listOfNotNull(view.takeIf { entries.size > 0 }))
        if (published !is HarnessResult.Complete) return failed(HarnessFailure.STALE_CONTEXT)
        body.put("queueBatchId", published.value?.id?.let { "q$it" } ?: JSONObject.NULL)
        if (!request.currentOnly) {
            body.put("tracks", JSONArray(rows))
            body.putPageOffsets(request.offset, page.nextOffset, page.count)
        }
        return HarnessResult.Complete(body)
    }

    /** This summary grants no track references and never replaces a page of numbered results. */
    private suspend fun queueTiming(context: HarnessContext): HarnessResult<JSONObject> {
        if (!context.isCurrent()) return failed(HarnessFailure.STALE_CONTEXT)
        val source = actions
        val original = source.playbackSnapshot()
        val hidden = hiddenSources()
        val radio = source.inPrivateFm()
        val (rows, timing) =
            withContext(Dispatchers.Default) {
                val rows = QueueRows(original.queue, queueSourceFilter(hidden))
                val timing = if (radio || !original.connected) null else rows.timing(original.currentIndex, source.queueSongReader(context.account))
                rows to timing
            }
        if (!context.isCurrent()) return failed(HarnessFailure.STALE_CONTEXT)
        val state = source.playbackSnapshot()
        if (state.queueRevision != original.queueRevision || state.currentIndex != original.currentIndex ||
            hidden != hiddenSources() || radio != source.inPrivateFm()
        ) {
            return failed(HarnessFailure.STALE_REFERENCE)
        }
        val hiddenCount = state.queue.size - rows.size
        val body =
            JSONObject()
                .put("connected", state.connected)
                .put("count", rows.size)
                .put("hiddenCount", hiddenCount)
                .put("privateFm", radio)
        if (timing != null && state.connected) {
            body.put("totalMs", timing.totalMs)
            val playback = source.playbackStatus(includeIdentifiers = false)
            val mode = playback.getString("mode")
            body.put("mode", mode)
            if (hiddenCount == 0 && mode == "loop" && state.error == null) {
                body.put("remainingMs", timing.remainingMs(playback.getLong("positionMs")))
            }
        }
        return HarnessResult.Complete(body)
    }

    private fun currentTrack(
        song: Song,
        number: Int,
        state: PlaybackState,
        includeQuality: Boolean,
    ): JSONObject {
        val track = queueRow(song, number)
        if (includeQuality && song.id == state.id && state.connected && state.error == null) {
            track.putSourceQuality(song, cloud.audioQuality.value[song.id])
        }
        return track
    }

    private suspend fun locateLyric(
        context: HarnessContext,
        request: LyricQuery,
        seek: Boolean,
    ): HarnessResult<JSONObject> =
        withContext(Dispatchers.Main.immediate) {
            if (!context.isCurrent()) return@withContext failed(HarnessFailure.STALE_CONTEXT)
            val state = actions.playbackSnapshot()
            val id = state.id ?: return@withContext failed("no_current_song")
            if (!state.connected || state.duration <= 0) return@withContext failed("seek_unavailable")
            val hidden = hiddenSources()
            if (queueSourceFilter(hidden)?.invoke(id) == false) return@withContext failed(HarnessFailure.UNAVAILABLE_OBJECT)
            val document = actions.currentLyricDocument(id) ?: return@withContext failed("lyrics_unavailable")
            val matches =
                withContext(Dispatchers.Default) {
                    val lines = document.lines
                    if (lines.firstOrNull()?.time == null) null else findLyricPositions(lines, request.query, state.duration, request.offset, if (seek) 1 else PAGE_SIZE)
                }
            ensureActive()
            if (!context.isCurrent() || hidden != hiddenSources() || actions.currentLyricDocument(id) !== document) return@withContext failed(HarnessFailure.STALE_REFERENCE)
            if (matches == null) return@withContext failed("lyrics_unavailable")
            val body = JSONObject().put("matchCount", matches.count)
            if (!seek) {
                val next = minOf(request.offset, matches.count) + matches.hits.size
                body.put("positionsMs", JSONArray(matches.hits.map { it.timeMs }))
                body.putPageOffsets(request.offset, next, matches.count)
                return@withContext HarnessResult.Complete(body)
            }
            val hit = matches.hits.firstOrNull() ?: return@withContext failed(if (matches.count == 0) "lyric_no_matches" else "lyric_occurrence_missing")
            if (!actions.seekToLine(id, hit.timeMs)) return@withContext failed("seek_unavailable")
            HarnessResult.Submitted(body.put("action", "seek_lyric").put("positionMs", hit.timeMs).put("occurrence", request.offset + 1))
        }

    private fun JSONObject.putPageOffsets(
        offset: Int,
        next: Int,
        count: Int,
    ) {
        put("nextOffset", next).put("more", next < count)
        if (offset > 0) put("previousOffset", (offset - PAGE_SIZE).coerceAtLeast(0))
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
            request.lyric?.let { return@withContext locateLyric(context, it, seek = true) }
            if (request.action == "mode" && actions.inPrivateFm()) return@withContext failed("private_fm_queue_locked")
            val body = JSONObject().put("action", request.action)
            when (request.action) {
                "pause" -> {
                    actions.pause()
                }

                "seek" -> {
                    if (!actions.seek(checkNotNull(request.positionMs))) return@withContext failed(HarnessFailure.INVALID_ARGUMENTS)
                    body.put("positionMs", request.positionMs)
                }

                "seek_relative" -> {
                    val target = actions.seekBy(checkNotNull(request.offsetMs)) ?: return@withContext failed("seek_unavailable")
                    body.put("positionMs", target)
                }

                else -> {
                    val name = if (request.action == "resume") "play" else request.action
                    actions.execute("player.$name", JSONObject().put("mode", request.mode))
                }
            }
            HarnessResult.Submitted(body)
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
            if (!actions.liveQueueMatches(view.rows.ids)) return@withContext failed(HarnessFailure.STALE_REFERENCE)
            if (request.number != null && request.number !in view.visibleNumbers) return@withContext failed(HarnessFailure.INVALID_NUMBER)
            if (request.destination != null && request.destination !in 1..view.rows.size) return@withContext failed(HarnessFailure.INVALID_NUMBER)
            when (request.action) {
                "jump", "play_next", "remove", "move" -> {
                    return@withContext selectQueueTrack(view, request)
                }

                "undo" -> {
                    val restored =
                        actions.undoQueueChange(view.revision, view.hidden) {
                            context.isCurrent() && queueView(context, request.batchId) === view
                        }
                    if (!restored) return@withContext failed("queue_undo_unavailable")
                }

                "clear" -> {
                    actions.execute("queue.clear", JSONObject())
                }
            }
            HarnessResult.Submitted(JSONObject().put("action", request.action))
        }

    private fun selectQueueTrack(
        view: QueueView,
        request: QueueCall,
    ): HarnessResult<JSONObject> {
        val index = view.rows.indexForNumber(checkNotNull(request.number))
        val id = view.rows.ids[index]
        if (actions.readableSong(id) == null) return failed(HarnessFailure.UNAVAILABLE_OBJECT)
        val body = JSONObject().put("action", request.action).put("number", request.number)
        if (request.action == "jump") {
            return if (actions.jump(index)) HarnessResult.Submitted(body) else failed(HarnessFailure.STALE_REFERENCE)
        }
        if (request.action == "move") {
            actions.moveQueueItem(index, view.rows.indexForNumber(checkNotNull(request.destination)))
            return HarnessResult.Submitted(body)
        }
        val state = actions.playbackSnapshot()
        if (state.currentIndex != view.currentIndex) return failed(HarnessFailure.STALE_REFERENCE)
        if (state.currentIndex == index) return failed("queue_already_current")
        if (request.action == "remove") {
            actions.removeQueueItem(index)
            return HarnessResult.Submitted(body)
        }
        val destination = state.playNextDestination(index) ?: return failed("queue_next_unavailable")
        if (index == destination) return HarnessResult.Complete(body.put("alreadyNext", true))
        actions.moveQueueItem(index, destination)
        return HarnessResult.Submitted(body)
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
        return visible.items.single().takeIf { it.revision == state.queueRevision && it.rows.ids == state.queue && it.hidden == hiddenSources() }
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
        val view = queueView(context, reference.batchId)?.takeIf { reference.number in it.visibleNumbers } ?: return null
        val id = view.rows.ids[view.rows.indexForNumber(reference.number)]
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

private val localAudioFormat = Regex("""(?:(?:CUE|NCM) · ){0,2}[A-Za-z0-9+_-]{1,12}""")

/** Only the selected song's measured source may leave the player. Never send a file path or stream URL. */
internal fun JSONObject.putSourceQuality(
    song: Song,
    quality: AudioQuality?,
) {
    if (song.isCloudSong()) {
        if (quality?.id != song.id || quality.codec.length > 12 || !quality.codec.all(Char::isLetterOrDigit)) return
        put("sourceQuality", quality.label)
        put("cached", quality.cached)
    } else if (!song.id.startsWith("netease:") && localAudioFormat.matches(song.format)) {
        put("sourceQuality", song.format)
    }
}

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

private fun JSONObject.lyricText() = (opt("query") as? String)?.trim()?.takeIf { it.length in 1..LYRIC_QUERY_LIMIT }

private fun lyricQuery(args: JSONObject): LyricQuery? {
    if (!args.hasOnlyExperienceFields("query", "offset")) return null
    return LyricQuery(args.lyricText() ?: return null, args.offset(Int.MAX_VALUE) ?: return null)
}

private fun lyricSeek(args: JSONObject): PlaybackCall? {
    if (!args.hasOnlyExperienceFields("action", "query", "occurrence")) return null
    val text = args.lyricText() ?: return null
    val occurrence = if (args.has("occurrence")) jsonInt(args.opt("occurrence"), 1..Int.MAX_VALUE) ?: return null else 1
    return PlaybackCall("seek_lyric", lyric = LyricQuery(text, occurrence - 1))
}

private fun playbackCall(args: JSONObject): PlaybackCall? {
    val action = args.opt("action") as? String ?: return null
    return when (action) {
        "seek" -> jsonLong(args.opt("positionMs"))?.takeIf { it >= 0 && args.hasOnlyExperienceFields("action", "positionMs") }?.let { PlaybackCall(action, positionMs = it) }
        "seek_relative" -> jsonLong(args.opt("offsetMs"))?.takeIf { it != 0L && args.hasOnlyExperienceFields("action", "offsetMs") }?.let { PlaybackCall(action, offsetMs = it) }
        "seek_lyric" -> lyricSeek(args)
        "mode" -> (args.opt("mode") as? String)?.takeIf { appPlayMode(it) && args.hasOnlyExperienceFields("action", "mode") }?.let { PlaybackCall(action, mode = it) }
        "pause", "resume", "toggle", "next", "previous", "stop" -> PlaybackCall(action).takeIf { args.hasOnlyExperienceFields("action") }
        else -> null
    }
}

private fun appPlayMode(mode: String): Boolean = PlayMode.entries.any { it.name.lowercase() == mode }

private fun queueCall(args: JSONObject): QueueCall? {
    val action = args.opt("action") as? String ?: return null
    val batch = args.batch("queueBatchId") ?: return null
    return when (action) {
        "clear", "undo" -> {
            QueueCall(action, batch, null, null).takeIf { args.hasOnlyExperienceFields("action", "queueBatchId") }
        }

        "jump", "play_next", "remove" -> {
            args.queueNumber()?.takeIf { args.hasOnlyExperienceFields("action", "queueBatchId", "number") }?.let { QueueCall(action, batch, it, null) }
        }

        "move" -> {
            if (!args.hasOnlyExperienceFields("action", "queueBatchId", "number", "destination")) return null
            QueueCall(action, batch, args.queueNumber() ?: return null, args.queueNumber("destination") ?: return null)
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
    val numbers = List(values.length()) { index -> jsonInt(values.opt(index), 1..QUEUE_LIMIT) ?: return null }
    if (numbers.distinct().size != numbers.size) return null
    return ReplaceCall(numbers.map { Position(batch, it) })
}

private fun collectionQuery(args: JSONObject): CollectionQuery? {
    if (!args.hasOnlyExperienceFields("kind", "query", "offset")) return null
    val kind = (args.opt("kind") as? String)?.takeIf { it in collectionTypes } ?: return null
    return CollectionQuery(kind, args.queryText() ?: return null, args.offset(QUEUE_LIMIT) ?: return null)
}

private fun collectionTracks(args: JSONObject): CollectionTracks? {
    if (!args.hasOnlyExperienceFields("batchId", "number", "offset")) return null
    return CollectionTracks(position(args) ?: return null, args.offset(20_000) ?: return null)
}

private fun queueQuery(args: JSONObject): QueueQuery? {
    if (args.has("durationOnly")) {
        return QueueQuery("", 0, durationOnly = true).takeIf { args.length() == 1 && args.opt("durationOnly") == true }
    }
    if (!args.hasOnlyExperienceFields("query", "offset", "currentOnly")) return null
    val currentOnly = if (args.has("currentOnly")) args.opt("currentOnly") as? Boolean ?: return null else false
    if (currentOnly) return QueueQuery("", 0, currentOnly = true).takeIf { args.length() == 1 }
    return QueueQuery(args.queryText() ?: return null, args.offset(Int.MAX_VALUE) ?: return null)
}

private fun JSONObject.queryText(): String? = if (has("query")) (opt("query") as? String)?.trim()?.takeIf { it.length <= 100 } else ""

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
    val number = if (batch.startsWith("qb")) args.queueNumber() else args.number()
    return Position(batch, number ?: return null)
}

private fun JSONObject.batch(key: String = "batchId") = (opt(key) as? String)?.takeIf { it.length in 1..80 }

private fun JSONObject.number(field: String = "number") = jsonInt(opt(field), 1..QUEUE_LIMIT)

private fun JSONObject.queueNumber(field: String = "number") = jsonInt(opt(field), 1..Int.MAX_VALUE)

private fun JSONObject.offset(maximum: Int): Int? = if (has("offset")) jsonInt(opt("offset"), 0..maximum) else 0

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
