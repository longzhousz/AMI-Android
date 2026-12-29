package com.longzhousz.ami.data

import androidx.annotation.MainThread
import com.longzhousz.ami.LibraryStateHolder
import com.longzhousz.ami.PlaybackStateHolder
import com.longzhousz.ami.core.CloudPlaylist
import com.longzhousz.ami.core.CloudTrack
import com.longzhousz.ami.core.CloudTracks
import com.longzhousz.ami.core.LibrarySnapshot
import com.longzhousz.ami.core.ListeningPeriod
import com.longzhousz.ami.core.ListeningScale
import com.longzhousz.ami.core.QueueMatches
import com.longzhousz.ami.core.QueueRows
import com.longzhousz.ami.core.Song
import com.longzhousz.ami.core.SongLyrics
import com.longzhousz.ami.core.digest
import com.longzhousz.ami.core.harness.HarnessCaller
import com.longzhousz.ami.core.harness.HarnessContext
import com.longzhousz.ami.core.harness.HarnessFailure
import com.longzhousz.ami.core.harness.HarnessKernel
import com.longzhousz.ami.core.harness.HarnessObject
import com.longzhousz.ami.core.harness.HarnessReconciliation
import com.longzhousz.ami.core.harness.HarnessResult
import com.longzhousz.ami.core.harness.MusicCandidate
import com.longzhousz.ami.core.harness.MusicOperations
import com.longzhousz.ami.core.harness.MusicSearch
import com.longzhousz.ami.core.harness.MusicSelection
import com.longzhousz.ami.core.neteaseId
import com.longzhousz.ami.core.queueSourceFilter
import com.longzhousz.ami.core.queueWindow
import com.longzhousz.ami.core.relativeSeekTarget
import com.longzhousz.ami.core.searchDocument
import com.longzhousz.ami.core.searchQueue
import com.longzhousz.ami.playback.PlayMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.time.LocalDate
import java.time.format.DateTimeParseException

/** JSON boundary for Agent actions. No raw exception text, URL, path, credential or lyrics leave here. */
internal class AgentActions(
    private val library: LibraryStateHolder,
    private val playback: PlaybackStateHolder,
    private val harness: HarnessKernel,
    private val agentCloud: CloudMusic = library.repository.cloud,
) {
    private val repository get() = library.repository
    private val player get() = playback.player

    private data class QueueAddition(
        val song: Song,
        val origin: OnlineQueueOrigin? = null,
    )

    internal fun playbackSnapshot() = player.state.value

    internal fun liveQueueMatches(ids: List<String>) = player.queueMatches(ids)

    internal fun inPrivateFm() = repository.cloud.radio.value != null

    /** Only the live document is searchable. Nothing is loaded from disk or requested online. */
    @MainThread
    internal fun currentLyricDocument(id: String): SongLyrics? {
        if (id != player.state.value.id) return null
        val song = readableSong(id) ?: return null
        val current = playback.lyrics.value
        return current.document.takeIf { current.songId == id && current.revision == song.lyricsVersion }
    }

    @MainThread
    internal fun seekToLine(
        id: String,
        time: Long,
    ): Boolean = player.replay(id, time)

    @MainThread
    internal fun pause() = player.pause()

    @MainThread
    internal fun seek(positionMs: Long): Boolean {
        if (positionMs !in 0..player.state.value.duration) return false
        player.seek(positionMs)
        return true
    }

    @MainThread
    internal fun seekBy(offsetMs: Long): Long? {
        val state = player.state.value
        val id = state.id ?: return null
        val position = player.positionForReplay(id) ?: return null
        val target = relativeSeekTarget(position, state.duration, offsetMs) ?: return null
        return target.takeIf { player.replay(id, it) }
    }

    @MainThread
    internal fun jump(index: Int): Boolean {
        if (index !in player.state.value.queue.indices) return false
        playback.actForAgent("player.jump") { player.jump(index) }
        return true
    }

    internal fun readableSong(id: String): Song? {
        val song = playback.findSong(id) ?: return null
        val cloud = repository.cloud
        if (song.id.startsWith("netease:")) return song.takeIf { cloud.isAgentAccountCurrent(cloud.likes.value.session) }
        return song.takeIf { LocalMediaAccess(repository.context).hasCurrentGrants(it) }
    }

    /** Only reuse grant checks within one pass. A subsequent page or mutation must recheck access. */
    internal fun queueSongReader(
        account: Long,
        library: LibrarySnapshot = repository.library.value,
    ): (String) -> Song? {
        val cloud = repository.cloud
        val catalog = cloud.catalog.value.takeIf { cloud.isAgentAccountCurrent(account) }
        val granted = LocalMediaAccess(repository.context).submissionGrantCheck()
        return { id -> if (id.startsWith("netease:")) catalog?.get(id) else library.songsById[id]?.takeIf(granted) }
    }

    internal suspend fun queuePage(
        ids: List<String>,
        hiddenSources: Set<String>,
        query: String,
        offset: Int,
        limit: Int,
        account: Long,
    ): Pair<QueueRows, QueueMatches> {
        val visible = queueSourceFilter(hiddenSources)
        if (visible == null && query.isBlank()) return QueueRows(ids, null) to queueWindow(ids.size, offset, limit)
        return withContext(Dispatchers.Default) {
            val rows = QueueRows(ids, visible)
            val library = repository.library.value
            val read = queueSongReader(account, library)
            rows to
                searchQueue(rows.size, query, offset, limit) { row ->
                    val id = ids[rows.indexAt(row)]
                    val song = read(id) ?: return@searchQueue null
                    library.songDocument(id) ?: song.searchDocument()
                }
        }
    }

    internal fun removeQueueItem(index: Int) = playback.actForAgent("queue.remove") { playback.changeQueue(index, null) }

    internal fun moveQueueItem(
        index: Int,
        destination: Int,
    ) = playback.actForAgent("queue.reorder") { playback.changeQueue(index, destination) }

    internal fun undoableQueueRevision(hidden: Set<String>) = playback.undoableQueueRevision(hidden)

    internal suspend fun undoQueueChange(
        revision: Long,
        hidden: Set<String>,
        isCurrent: () -> Boolean,
    ) = playback.undoQueueChange(revision, hidden, isCurrent)

    internal suspend fun playCandidates(
        context: HarnessContext,
        selection: MusicSelection,
        referenceCurrent: () -> Boolean,
    ): HarnessResult<Unit> {
        val provider = selection.tracks[selection.index].target.providerId
        val prepared = harness.prepareMusic(provider, context, selection)
        if (prepared is HarnessResult.Failed) return prepared
        if (prepared !is HarnessResult.Complete) return HarnessResult.Failed(HarnessFailure.INVALID_ARGUMENTS)
        return withContext(Dispatchers.Main.immediate) {
            ensureActive()
            if (!referenceCurrent()) return@withContext HarnessResult.Failed(HarnessFailure.STALE_REFERENCE)
            if (inPrivateFm()) return@withContext HarnessResult.Failed("private_fm_queue_locked")
            harness.commitMusic(provider, context, prepared.value)
        }
    }

    internal suspend fun submitCandidateAddition(
        context: HarnessContext,
        candidate: MusicCandidate,
        index: Int?,
        referenceCurrent: () -> Boolean,
    ): HarnessResult<JSONObject> {
        val snapshot = player.state.value
        val revision = snapshot.queueRevision
        val size = snapshot.queue.size
        val currentOnline = repository.cloud.activeQueue
        if (!snapshot.connected) return HarnessResult.Failed("playback_unavailable")
        if (inPrivateFm()) return HarnessResult.Failed("private_fm_queue_locked")
        if (size >= 1000 || (index != null && index !in 0..size)) return HarnessResult.Failed(HarnessFailure.INVALID_ARGUMENTS)
        val prepared = prepareCandidateAddition(context, candidate, snapshot.queue) ?: return HarnessResult.Failed(HarnessFailure.UNAVAILABLE_OBJECT)
        return withContext(Dispatchers.Main.immediate) {
            ensureActive()
            if (!context.isCurrent()) return@withContext HarnessResult.Failed(HarnessFailure.STALE_CONTEXT)
            if (!referenceCurrent() || revision != player.state.value.queueRevision || !liveQueueMatches(snapshot.queue) ||
                currentOnline !== repository.cloud.activeQueue
            ) {
                return@withContext HarnessResult.Failed(HarnessFailure.STALE_REFERENCE)
            }
            if (inPrivateFm()) return@withContext HarnessResult.Failed("private_fm_queue_locked")
            val song = if (prepared.origin == null) readableSong(prepared.song.id) else prepared.song
            if (song == null) return@withContext HarnessResult.Failed(HarnessFailure.UNAVAILABLE_OBJECT)
            val add = { addQueueSongs(listOf(song), index ?: size, prepared.origin) }
            if (prepared.origin != null) repository.cloud.withAgentAccount(context.account, add) else add()
            HarnessResult.Submitted(JSONObject())
        }
    }

    private suspend fun prepareCandidateAddition(
        context: HarnessContext,
        candidate: MusicCandidate,
        existingIds: List<String>,
    ): QueueAddition? {
        if (!candidate.available) return null
        return when (candidate.target.providerId) {
            NETEASE_HARNESS_SOURCE -> {
                val track = (candidate.native as? CloudTrack)?.takeIf { it.id == candidate.target.id } ?: return null
                val cloud = repository.cloud
                if (!cloud.verifyAgentTrack(track, context.account)) return null
                currentCoroutineContext().ensureActive()
                if (!context.isCurrent()) return null
                val cloudIds = existingIds.filter { it.startsWith("netease:") }
                val prepared = cloud.prepareAgentQueueAddition(cloudIds, track, context.account) ?: return null
                QueueAddition(prepared.songs.single(), prepared.origin)
            }

            LOCAL_HARNESS_SOURCE -> {
                val song = readableSong(candidate.target.id) ?: return null
                withContext(Dispatchers.IO) {
                    val access = LocalMediaAccess(repository.context)
                    song.takeIf { access.canRead(it.sourceUri) && access.canOpen(it.uri) }?.let { QueueAddition(it) }
                }
            }

            else -> {
                null
            }
        }
    }

    internal suspend fun playDiscovery(
        context: HarnessContext,
        kind: String,
    ): HarnessResult<JSONObject> {
        val cloud = repository.cloud
        val tracks = cloud.discoveryForAgent(kind, context.account)
        val playable =
            tracks.take(10).firstOrNull { cloud.verifyAgentTrack(it, context.account) }
                ?: return HarnessResult.Failed(HarnessFailure.UNAVAILABLE_OBJECT)
        val radio =
            if (kind == "fm") {
                java.util.UUID
                    .randomUUID()
                    .toString()
            } else {
                null
            }
        val selection = cloud.preparePlayback(tracks, tracks.indexOf(playable), radio, context.account)
        return withContext(Dispatchers.Main.immediate) {
            ensureActive()
            if (!context.isCurrent()) return@withContext HarnessResult.Failed(HarnessFailure.STALE_CONTEXT)
            val submission = library.submitAgentDiscovery(selection, context.account)
            if (submission == com.longzhousz.ami.OnlinePlaySubmission.Submitted) {
                HarnessResult.Submitted(JSONObject().put("kind", kind))
            } else {
                HarnessResult.Failed(submission.code)
            }
        }
    }

    suspend fun execute(
        action: String,
        payload: JSONObject,
    ): AgentBridge.ActionResult {
        val immediate = immediateHandlers[action]
        if (immediate != null) return library.bridge.commitPlayback(action, payload) { immediate(payload) }
        val handler = handlers[action] ?: return AgentBridge.ActionResult(AgentProtocol.STATUS_UNKNOWN_ACTION)
        return if (action.startsWith("player.") || action.startsWith("queue.") || action in PLAYER_THREAD_ACTIONS) {
            withContext(Dispatchers.Main.immediate) { handler(payload) }
        } else {
            handler(payload)
        }
    }

    internal val handledActions: Set<String> get() = immediateHandlers.keys + handlers.keys

    private val immediateHandlers: Map<String, (JSONObject) -> AgentBridge.ActionResult> =
        mapOf(
            "player.pause" to { unit(::pause) },
            "player.seek" to { payload -> checked(AgentProtocol.playbackInteger(payload, "positionMs")?.let(::seek) == true) },
            "player.jump" to { payload ->
                val index = AgentProtocol.playbackInteger(payload, "index")?.takeIf { it in 0..Int.MAX_VALUE.toLong() }
                checked(index?.let { jump(it.toInt()) } == true)
            },
        )

    private val handlers: Map<String, suspend (JSONObject) -> AgentBridge.ActionResult> =
        mapOf(
            "player.play" to { unit { player.resume() } },
            "player.toggle" to { unit { player.toggle() } },
            "player.next" to { unit { player.next() } },
            "player.previous" to { unit { player.previous() } },
            "player.mode" to { mode(it) },
            "player.stop" to { unit { player.stop() } },
            "player.get" to { playerState() },
            "queue.get" to { queueState() },
            "queue.set" to { queueSet(it) },
            "queue.add" to { queueAdd(it) },
            "queue.remove" to { queueRemove(it) },
            "queue.clear" to { unit { playback.actForAgent("queue.clear") { player.clear() } } },
            "queue.reorder" to { queueReorder(it) },
            "album.open" to { album("album.open", it) },
            "album.play" to { album("album.play", it) },
            "album.reorderTracks" to { albumReorder(it) },
            "like.read" to { likeRead(it) },
            "like.set" to { likeSet(it) },
            "online.likes.read" to { cloudLikes() },
            "online.library.read" to { onlineLibrary() },
            "online.tracks.read" to { onlineTracks(it) },
            "online.search" to { onlineSearch(it) },
            "online.discover" to { onlineDiscover(it) },
            "online.library.refresh" to { unit { library.refreshBridgeOnlineLibrary() } },
            "online.likes.refresh" to { unit { library.refreshBridgeCloudLikes() } },
            "online.play" to { onlinePlay(it) },
            "online.prepare.cancel" to { unit { library.cancelBridgeCloudPreparation() } },
            "lyrics.translateCurrent" to { translateCurrent(it) },
            "lyrics.clear" to { lyricsClear(it) },
            "lyrics.import" to { lyricsImport() },
            "lyrics.models.read" to { modelsRead() },
            "lyrics.models.refresh" to { unit { playback.refreshModels(true) } },
            "lyrics.model.set" to { modelSet(it) },
            "lyrics.style.set" to { styleSet(it) },
            "library.scan" to { libraryScan(it) },
            "library.scan.cancel" to { unit { repository.cancelScan() } },
            "library.remove" to { libraryRemove(it) },
            "library.roots.read" to { rootsRead() },
            "library.roots.remove" to { rootsRemove(it) },
            "cache.getStats" to { cacheStats() },
            "cache.cleanupDryRun" to { cacheStats() },
            "cache.cleanupApply" to { pendingCleanup() },
            "online.cache.cleanupApply" to { pendingCleanup() },
            "stats.report" to { statsReport(it) },
            "stats.clear" to { library.clearBridgePending() },
            "bridge.status" to { bridgeStatus() },
            "agent.requests" to { requests() },
        )

    private inline fun unit(block: () -> Unit): AgentBridge.ActionResult {
        block()
        return AgentBridge.ActionResult()
    }

    private fun checked(applied: Boolean) = if (applied) AgentBridge.ActionResult() else AgentBridge.ActionResult(AgentProtocol.STATUS_FAILED)

    private fun mode(payload: JSONObject): AgentBridge.ActionResult {
        val value = payload.opt("mode") as? String ?: return invalidPayload()
        val mode = PlayMode.entries.firstOrNull { it.name.equals(value, ignoreCase = true) } ?: return invalidPayload()
        playback.actForAgent("player.mode") { player.mode(mode) }
        return AgentBridge.ActionResult()
    }

    private fun playerState(): AgentBridge.ActionResult = result(playbackStatus(includeIdentifiers = true))

    @MainThread
    internal fun playbackStatus(includeIdentifiers: Boolean): JSONObject {
        val state = player.state.value
        val mod = PlayMode.from(state.shuffle, state.repeat).name.lowercase()
        return JSONObject()
            .put("playing", state.playing)
            .put("buffering", state.buffering)
            .put("positionMs", player.currentPosition(state.id))
            .put("durationMs", state.duration)
            .put("mode", mod)
            .apply {
                if (!includeIdentifiers) return@apply
                put("songId", state.id)
                put("queue", JSONArray(state.queue))
            }
    }

    private fun queueState(): AgentBridge.ActionResult {
        val state = player.state.value
        return result(JSONObject().put("songIds", JSONArray(state.queue)).put("currentIndex", state.currentIndex ?: -1))
    }

    private suspend fun queueSet(payload: JSONObject): AgentBridge.ActionResult {
        check(repository.cloud.radio.value == null) { "私人 FM 队列不可编排" }
        val ids = songIds(payload)
        val index = payload.getInt("index")
        require(index in ids.indices)
        val songs = ids.map(::resolveSong)
        playback.actForAgent("player.play") { player.play(songs, index) }
        return AgentBridge.ActionResult()
    }

    private fun queueAdd(payload: JSONObject): AgentBridge.ActionResult {
        check(repository.cloud.radio.value == null) { "私人 FM 队列不可编排" }
        val songs = songIds(payload).map(::resolveSong)
        val index = if (payload.has("index")) payload.getInt("index") else player.state.value.queue.size
        addQueueSongs(songs, index)
        return AgentBridge.ActionResult()
    }

    private fun addQueueSongs(
        songs: List<Song>,
        index: Int,
        origin: OnlineQueueOrigin? = null,
    ) = playback.actForAgent("queue.add") { player.add(songs, index, origin) }

    private fun queueRemove(payload: JSONObject): AgentBridge.ActionResult {
        check(repository.cloud.radio.value == null) { "私人 FM 队列不可编排" }
        val ids = songIds(payload).toSet()
        val queue = player.state.value.queue
        require(ids.all { it in queue })
        playback.actForAgent("queue.remove") { ids.forEach(player::remove) }
        return AgentBridge.ActionResult()
    }

    private fun queueReorder(payload: JSONObject): AgentBridge.ActionResult {
        check(repository.cloud.radio.value == null) { "私人 FM 队列不可编排" }
        val ids = songIds(payload)
        playback.actForAgent("queue.reorder") { player.reorder(ids) }
        return AgentBridge.ActionResult()
    }

    private suspend fun album(
        action: String,
        payload: JSONObject,
    ): AgentBridge.ActionResult {
        val album = repository.library.value.albumsByKey[payload.getString("albumKey")] ?: error("Album missing")
        if (action == "album.play") playback.actForAgent("player.play") { player.play(album.songs) } else library.openBridgeAlbum(album.key)
        return AgentBridge.ActionResult()
    }

    private suspend fun albumReorder(payload: JSONObject): AgentBridge.ActionResult {
        val ids = payload.getJSONArray("songIds").strings()
        val album = repository.library.value.albumsByKey[payload.getString("albumKey")] ?: error("Album missing")
        require(ids.size == album.songs.size && ids.toSet() == album.songs.map { it.id }.toSet())
        withContext(Dispatchers.IO) { repository.reorder(ids) }
        return AgentBridge.ActionResult()
    }

    private suspend fun likeRead(payload: JSONObject): AgentBridge.ActionResult {
        val id = payload.getString("songId")
        return if (payload.optString("target") == "cloud") {
            cloudLikes()
        } else {
            result(
                JSONObject()
                    .put(
                        "liked",
                        repository.library.value.songsById[id]
                            ?.favorite == true,
                    ).put("ready", true),
            )
        }
    }

    private suspend fun likeSet(payload: JSONObject): AgentBridge.ActionResult {
        val id = payload.getString("songId")
        val liked = payload.getBoolean("liked")
        setLike(id, liked, cloudTarget = payload.optString("target") == "cloud")
        return AgentBridge.ActionResult()
    }

    private suspend fun setLike(
        id: String,
        liked: Boolean,
        cloudTarget: Boolean,
        session: Long? = null,
        current: () -> Boolean = { true },
    ) {
        if (cloudTarget) {
            check(repository.cloud.direct && repository.cloud.configured.value) { "请先登录网易云音乐" }
            val likes = repository.cloud.likes.value
            val originalId =
                repository.cloud.catalog.value[id]
                    ?.neteaseId ?: id.removePrefix("netease:")
            check(likes.ready && originalId !in likes.pending) { "红心状态正在同步" }
            val expected = session ?: likes.session
            if (session != null) repository.cloud.requireAgentAccount(session)
            if (!current()) throw StaleOnlineAccount()
            repository.cloud.setLike(originalId, liked, expected)
            withContext(Dispatchers.Main.immediate) {
                if (session == null || repository.cloud.isAgentAccountCurrent(session)) library.refreshBridgeCloudLikes()
            }
        } else {
            withContext(Dispatchers.IO) {
                val song = repository.library.value.songsById[id] ?: error("Song missing")
                if (!current()) throw StaleOnlineAccount()
                ensureActive()
                repository.setFavorite(song.id, liked)
            }
        }
    }

    internal fun candidateLike(target: HarnessObject): Boolean? =
        when (target.providerId) {
            NETEASE_HARNESS_SOURCE -> {
                val cloud = repository.cloud
                val likes = cloud.likes.value
                val id = target.id.removePrefix("netease:")
                if (likes.session == target.account && cloud.isAgentAccountCurrent(target.account) && likes.ready && id !in likes.pending) {
                    id in likes.ids
                } else {
                    null
                }
            }

            LOCAL_HARNESS_SOURCE -> {
                readableSong(target.id)?.favorite
            }

            else -> {
                null
            }
        }

    internal suspend fun setCandidateLike(
        context: HarnessContext,
        target: HarnessObject,
        liked: Boolean,
    ): HarnessResult<JSONObject> {
        val old = candidateLike(target) ?: return HarnessResult.Failed("like_unavailable")
        if (old != liked) {
            val cloudTarget = target.providerId == NETEASE_HARNESS_SOURCE
            setLike(target.id, liked, cloudTarget, context.account) {
                context.isCurrent() && (cloudTarget || readableSong(target.id) != null)
            }
        }
        val confirmed = candidateLike(target)
        return if (confirmed == liked) HarnessResult.Complete(likeReceipt(target, liked)) else HarnessResult.Failed(HarnessFailure.UNKNOWN_OUTCOME)
    }

    internal suspend fun reconcileCandidateLike(
        target: HarnessObject,
        liked: Boolean,
    ): HarnessReconciliation<JSONObject> {
        if (target.providerId == NETEASE_HARNESS_SOURCE) repository.cloud.refreshLikesForAgent(target.account)
        return when (candidateLike(target)) {
            null -> HarnessReconciliation.Unknown
            liked -> HarnessReconciliation.Settled(HarnessResult.Complete(likeReceipt(target, liked)))
            else -> HarnessReconciliation.NotApplied
        }
    }

    internal fun likeReceipt(
        target: HarnessObject,
        liked: Boolean,
    ) = JSONObject().put("liked", liked).put("source", target.providerId)

    private fun cloudLikes(): AgentBridge.ActionResult {
        val likes = repository.cloud.likes.value
        return result(JSONObject().put("ready", likes.ready).put("revision", repository.cloud.likesRevision.value).put("ids", JSONArray(likes.ids)))
    }

    private suspend fun onlineLibrary(): AgentBridge.ActionResult {
        check(repository.cloud.direct && repository.cloud.configured.value) { "请先登录网易云音乐" }
        val library = repository.cloud.library()
        return result(
            JSONObject()
                .put("collections", JSONArray(library.collections.map(::collectionJson)))
                .put("liked", library.liked?.let(::collectionJson)),
        )
    }

    private fun collectionJson(collection: CloudPlaylist) =
        JSONObject()
            .put("id", collection.id)
            .put("title", collection.title)
            .put("kind", collection.kind)
            .put("count", collection.count)
            .apply { if (collection.artist.isNotBlank()) put("artist", collection.artist) }

    private suspend fun onlineTracks(payload: JSONObject): AgentBridge.ActionResult {
        val rawId = payload.optString("id")
        val id =
            try {
                neteaseId(rawId)
            } catch (_: IllegalArgumentException) {
                return invalidPayload()
            }
        val kind =
            when (val value = payload.opt("kind")) {
                null -> "playlist"
                is String -> value.ifBlank { "playlist" }
                else -> return invalidPayload()
            }
        if (kind !in setOf("album", "playlist", "created", "liked", "collected")) return invalidPayload()
        val offset = payload.offset()?.takeIf { it in 0..20_000 } ?: return invalidPayload()
        check(repository.cloud.direct && repository.cloud.configured.value) { "请先登录网易云音乐" }
        val page =
            repository.cloud.tracks(
                CloudPlaylist(id, "", null, 0, if (kind == "album") "album" else "playlist"),
                offset,
            )
        return result(tracksJson(page))
    }

    private suspend fun onlineSearch(payload: JSONObject): AgentBridge.ActionResult {
        val query = payload.opt("query") as? String ?: return invalidPayload()
        val offset = payload.offset()?.coerceIn(0, 10_000) ?: return invalidPayload()
        val key = "search:${query.trim()}:$offset"
        val context = musicContext("online.search", payload, MusicOperations.Search.name)
        val execution = harness.execute(NETEASE_HARNESS_SOURCE, MusicOperations.Search, context, MusicSearch(query, offset = offset))
        val page = (execution as? HarnessResult.Complete)?.value?.native as? CloudTracks ?: return execution.bridgeReceipt()
        return if (!agentCloud.direct) {
            agentCloud.savePage(false, key, page)
            result(tracksJson(page))
        } else {
            agentCloud.withAgentAccount(context.account) {
                agentCloud.savePage(false, key, page, context.account)
                result(tracksJson(page))
            }
        }
    }

    private suspend fun musicContext(
        bridgeAction: String,
        payload: JSONObject,
        musicAction: String,
    ): HarnessContext {
        val request = currentCoroutineContext()[AgentBridge.RequestDescriptor]
        val account = agentCloud.likes.value.session
        return HarnessContext(
            HarnessCaller.Bridge,
            sessionId = "bridge",
            account = account,
            isCurrent = { agentCloud.likes.value.session == account },
            allows = { provider, action ->
                provider == NETEASE_HARNESS_SOURCE && action == musicAction &&
                    (request == null || (request.action == bridgeAction && library.bridge.permissionsGranted(bridgeAction, payload)))
            },
            requestId = request?.requestId,
        )
    }

    private suspend fun onlineDiscover(payload: JSONObject): AgentBridge.ActionResult {
        val kind = payload.opt("kind") as? String ?: return invalidPayload()
        if (kind != "fm" && kind != "daily") return invalidPayload()
        val tracks = repository.cloud.discovery(kind)
        repository.cloud.savePage(
            false,
            "discover:$kind",
            com.longzhousz.ami.core
                .CloudTracks(tracks, 0, false),
        )
        return result(
            tracksJson(
                com.longzhousz.ami.core
                    .CloudTracks(tracks, 0, false),
            ),
        )
    }

    private fun tracksJson(page: com.longzhousz.ami.core.CloudTracks) =
        JSONObject()
            .put(
                "tracks",
                JSONArray(
                    page.tracks.map { track ->
                        JSONObject()
                            .put("id", track.id)
                            .put("originalId", track.originalId)
                            .put("title", track.title)
                            .put("artist", track.artist)
                            .put("album", track.album)
                            .put("durationMs", track.duration)
                            .put("available", track.available)
                            .apply {
                                track.primaryArtistId?.let { put("primaryArtistId", it) }
                                track.primaryArtistName?.let { put("primaryArtistName", it) }
                                track.albumId?.let { put("albumId", it) }
                            }
                    },
                ),
            ).put("nextOffset", page.nextOffset)
            .put("more", page.more)

    internal suspend fun onlinePlay(payload: JSONObject): AgentBridge.ActionResult {
        val context = musicContext("online.play", payload, MusicOperations.PreparePlay.name)
        agentCloud.requireAgentAccount(context.account)
        val rows = payload.getJSONArray("tracks")
        require(rows.length() in 1..1000)
        val tracks =
            (0 until rows.length()).map { index ->
                val row = rows.getJSONObject(index)
                val id = neteaseId(row.getString("id"))
                val originalId = neteaseId(row.getString("originalId"))
                require(id == originalId)
                CloudTrack(
                    id = id,
                    originalId = originalId,
                    title = row.getString("title"),
                    artist = row.getString("artist"),
                    album = row.getString("album"),
                    duration = row.getLong("durationMs"),
                    cover = null,
                    available = row.getBoolean("available"),
                    primaryArtistId = row.optString("primaryArtistId").takeIf { it.isNotBlank() }?.let(::neteaseId),
                    primaryArtistName = row.optString("primaryArtistName").takeIf { it.isNotBlank() },
                    albumId = row.optString("albumId").takeIf { it.isNotBlank() }?.let(::neteaseId),
                )
            }
        val index = payload.getInt("index")
        require(index in tracks.indices)
        val execution =
            harness.prepareMusic(
                NETEASE_HARNESS_SOURCE,
                context,
                MusicSelection(tracks.map { it.harnessCandidate(context.account) }, index),
            )
        val prepared = (execution as? HarnessResult.Complete)?.value ?: return execution.bridgeReceipt()
        return library.bridge.commitPlayback("online.play", payload) {
            harness.commitMusic(NETEASE_HARNESS_SOURCE, context, prepared).bridgeReceipt()
        }
    }

    private fun HarnessResult<*>.bridgeReceipt(): AgentBridge.ActionResult =
        when {
            this is HarnessResult.Submitted -> AgentBridge.ActionResult(AgentProtocol.STATUS_SUCCESS)
            this is HarnessResult.Failed && code == HarnessFailure.FORBIDDEN -> AgentBridge.ActionResult(AgentProtocol.STATUS_BLOCKED)
            else -> AgentBridge.ActionResult(AgentProtocol.STATUS_FAILED)
        }

    private suspend fun translateCurrent(payload: JSONObject): AgentBridge.ActionResult {
        val song = playback.findSong(player.state.value.id) ?: error("No song")
        val lines = playback.translateForBridge(song, payload.optBoolean("force", false))
        return result(JSONObject().put("lines", lines.size))
    }

    private suspend fun lyricsClear(payload: JSONObject): AgentBridge.ActionResult {
        val song = repository.library.value.songsById[payload.getString("songId")] ?: error("Song missing")
        withContext(Dispatchers.IO) {
            repository.db.clearLyrics(song.id)
            repository.reload()
        }
        return AgentBridge.ActionResult()
    }

    private suspend fun lyricsImport(): AgentBridge.ActionResult {
        val roots = repository.lyricRoots()
        check(roots.isNotEmpty()) { "请先设置歌词文件夹" }
        withContext(Dispatchers.IO) {
            com.longzhousz.ami.data
                .LyricImporter(library.contextForAgent, repository)
                .folders(roots)
        }
        return AgentBridge.ActionResult()
    }

    private fun modelsRead(): AgentBridge.ActionResult {
        val state = playback.translationModels.state.value
        return result(
            JSONObject()
                .put("selection", state.selection)
                .put("models", JSONArray(state.models.map { it.id }))
                .put("automaticUpdates", state.automaticUpdates),
        )
    }

    private fun modelSet(payload: JSONObject): AgentBridge.ActionResult {
        playback.selectTranslationModel(payload.getString("selection"))
        if (payload.has("automaticUpdates")) playback.setAutomaticModelUpdates(payload.getBoolean("automaticUpdates"))
        return AgentBridge.ActionResult()
    }

    private fun styleSet(payload: JSONObject): AgentBridge.ActionResult {
        val style = payload.getString("style")
        require(style.length <= 2000)
        playback.setTranslationStyle(style)
        return AgentBridge.ActionResult()
    }

    private fun libraryScan(payload: JSONObject): AgentBridge.ActionResult {
        check(repository.roots().isNotEmpty() || repository.lyricRoots().isNotEmpty()) { "请先设置音乐文件夹" }
        check(!repository.importState.value.running) { "导入正在进行" }
        repository.scan(payload.optBoolean("afterCurrent", false))
        return AgentBridge.ActionResult()
    }

    private suspend fun libraryRemove(payload: JSONObject): AgentBridge.ActionResult {
        val song = repository.library.value.songsById[payload.getString("songId")] ?: error("Song missing")
        player.remove(song.id)
        withContext(Dispatchers.IO) { repository.remove(song) }
        return AgentBridge.ActionResult()
    }

    private fun rootsRead(): AgentBridge.ActionResult {
        val music = repository.roots().map { JSONObject().put("id", digest(it)).put("scope", "music") }
        val lyrics = repository.lyricRoots().map { JSONObject().put("id", digest(it)).put("scope", "lyric") }
        return result(JSONObject().put("roots", JSONArray(music + lyrics)))
    }

    private fun rootsRemove(payload: JSONObject): AgentBridge.ActionResult {
        val scope = payload.getString("scope")
        val id = payload.getString("id")
        require(scope in setOf("music", "lyric"))
        val roots = if (scope == "music") repository.roots() else repository.lyricRoots()
        val target = roots.firstOrNull { digest(it) == id } ?: error("Root missing")
        if (scope == "music") repository.forgetRoot(target) else repository.forgetLyricRoot(target)
        return AgentBridge.ActionResult()
    }

    private suspend fun cacheStats(): AgentBridge.ActionResult =
        withContext(Dispatchers.IO) {
            val stats = repository.cacheInfo()
            result(JSONObject().put("bytes", stats.bytes).put("files", stats.files).put("reclaimableBytes", stats.reclaimable))
        }

    private suspend fun statsReport(payload: JSONObject): AgentBridge.ActionResult {
        if (payload.has("window")) {
            val question = payload.statsQuestion() ?: return invalidPayload()
            return result(repository.listeningStats.brief(question).toStatsResponse())
        }
        val value = payload.opt("scale") as? String ?: return invalidPayload()
        val scale = ListeningScale.entries.firstOrNull { it.name.equals(value, ignoreCase = true) } ?: return invalidPayload()
        val date = payload.opt("anchor") as? String ?: return invalidPayload()
        val anchor =
            try {
                LocalDate.parse(date)
            } catch (_: DateTimeParseException) {
                return invalidPayload()
            }
        val report = repository.listeningStats.report(ListeningPeriod(scale, anchor))
        val ranks = { items: List<com.longzhousz.ami.core.ListeningRank> ->
            JSONArray(items.take(10).map { item -> JSONObject().put("title", item.title).put("millis", item.millis) })
        }
        return result(
            JSONObject()
                .put("totalMillis", report.totalMillis)
                .put("songs", report.songs)
                .put("activeDays", report.activeDays)
                .put("longestStreak", report.longestStreak)
                .put("topSongs", ranks(report.topSongs))
                .put("artists", ranks(report.artists))
                .put("albums", ranks(report.albums)),
        )
    }

    private fun requests(): AgentBridge.ActionResult =
        result(
            JSONObject().put(
                "requests",
                JSONArray(
                    library.bridgeRequests().map { request ->
                        JSONObject()
                            .put("requestId", request.requestId)
                            .put("action", request.action)
                            .put("state", request.state)
                            .put(
                                "createdAt",
                                java.time.Instant
                                    .ofEpochMilli(request.createdAt)
                                    .toString(),
                            ).put("bytes", request.bytes)
                    },
                ),
            ),
        )

    private fun bridgeStatus(): AgentBridge.ActionResult {
        val permissions = JSONObject()
        AgentProtocol.permissionDefaults.keys.forEach { key -> permissions.put(key, repository.prefs.getBoolean(key, AgentProtocol.permissionDefaults.getValue(key))) }
        return result(
            JSONObject()
                .put("enabled", repository.prefs.getBoolean("bridgeEnabled", false))
                .put("tokenConfigured", library.bridgeTokenConfigured())
                .put("folderConfigured", !repository.prefs.getString("bridgeFolder", null).isNullOrBlank())
                .put("permissions", permissions),
        )
    }

    private fun resolveSong(id: String) = playback.findSong(id) ?: error("Song missing")

    private fun songIds(payload: JSONObject): List<String> {
        val array = payload.getJSONArray("songIds")
        val ids = array.strings()
        require(ids.isNotEmpty() && ids.size <= 1000 && ids.toSet().size == ids.size)
        return ids
    }

    private fun JSONArray.strings(): List<String> = (0 until length()).map { getString(it) }

    private fun JSONObject.offset(): Int? =
        if (!has("offset")) {
            0
        } else {
            try {
                getInt("offset")
            } catch (_: JSONException) {
                null
            }
        }

    private fun invalidPayload() = AgentBridge.ActionResult(AgentProtocol.STATUS_INVALID, error = AgentProtocol.ERROR_INVALID_PAYLOAD)

    private fun result(data: JSONObject) = AgentBridge.ActionResult(data = data)

    private suspend fun pendingCleanup(): AgentBridge.ActionResult = library.cleanBridgePending()

    private companion object {
        val PLAYER_THREAD_ACTIONS = setOf("album.open", "album.play", "library.remove", "online.library.refresh", "online.likes.refresh")
    }
}
