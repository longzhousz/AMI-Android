package com.longzhousz.ami

import com.longzhousz.ami.core.durationLabel
import com.longzhousz.ami.core.scenes.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONException
import java.io.IOException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/** Shared JVM scene editor. The platform gateway owns media access and the final playback check. */
class SceneController(
    private val scope: CoroutineScope,
    private val store: ScenePersistence,
    private val gateway: SceneGateway,
    private val recheckBeforeSave: Boolean = false,
) {
    private val mutableState = MutableStateFlow(SceneState())
    val state = mutableState.asStateFlow()
    private val lock = Mutex()
    private val loaded = CompletableDeferred<Unit>()
    private val access = AtomicLong()
    private val submissions = ConcurrentHashMap<Pair<Long, String>, CompletableDeferred<Boolean>>()
    private var snapshot: List<SavedScene> = emptyList()
    private var storeReadable = false
    private var serial = 0L
    private var lastSave: Pair<Long, String>? = null

    init {
        scope.launch {
            try {
                sceneIO({
                    mutableState.value = SceneState(ready = true, error = "场景读取失败，请重新打开 AMI。")
                }) {
                    snapshot = store.load()
                    storeReadable = true
                }
            } finally {
                loaded.complete(Unit)
            }
            if (storeReadable) showAccessible(access.get())
        }
    }

    /** Hide account-specific names before starting asynchronous account/scope checks. */
    @Synchronized fun refreshAccess() {
        val token = access.incrementAndGet()
        mutableState.value = SceneState()
        scope.launch {
            loaded.await()
            showAccessible(token)
        }
    }

    private suspend fun showAccessible(token: Long) =
        lock.withLock {
            val visible = sceneIO({ null }) { snapshot.filter { allowed(it.spec) } }
            if (visible == null) {
                publish(token) { SceneState(ready = true, error = "暂时无法读取音乐来源。") }
                return@withLock
            }
            publish(token) { it.copy(ready = true, saved = visible, error = if (storeReadable) null else "场景读取失败，请重新打开 AMI。") }
        }

    private suspend fun allowed(spec: SceneSpec) = spec.sources.all { gateway.isAvailable(it) }

    @Synchronized private fun publish(
        token: Long,
        update: (SceneState) -> SceneState,
    ) {
        if (access.get() == token) mutableState.value = update(state.value)
    }

    suspend fun sources(source: SceneSource): List<SceneSourceRef> {
        val token = access.get()
        return sceneIO({
            publish(token) { it.copy(error = "来源读取失败，可以重试。") }
            emptyList()
        }) { gateway.sources(source).takeIf { access.get() == token }.orEmpty() }
    }

    private inner class Attempt(
        val token: Long,
        private val guard: () -> Boolean,
    ) {
        fun valid() = token == access.get() && guard()

        fun reject(message: String): Boolean {
            if (valid()) publish(token) { it.copy(error = message) }
            return false
        }

        fun draft(
            next: SceneDraft,
            notice: String? = null,
        ): Boolean {
            if (!valid()) return false
            val feedback = notice ?: missingTracks(next.tracks, next.candidates) ?: warning(next.tracks, next.spec, next.pinned)
            publish(token) { it.copy(draft = next.copy(revision = ++serial), error = feedback) }
            return true
        }

        fun existing(revision: Long): SceneDraft? =
            state.value.draft?.takeIf { it.revision == revision } ?: run {
                reject("曲序已更新，请查看最新草稿。")
                null
            }

        suspend fun pool(
            spec: SceneSpec,
            knownTracks: List<SceneTrack> = emptyList(),
        ): Map<SceneTrackRef, SceneTrack>? {
            spec.problem()?.let {
                reject(it)
                return null
            }
            if (!allowed(spec)) {
                reject("来源暂不可用，请检查当前账号、曲库来源或文件夹授权。")
                return null
            }
            val batches =
                buildList {
                    for (source in spec.sources) {
                        if (!valid()) return null
                        val rows = sceneIO({ null }) { gateway.tracks(source) }
                        if (rows == null) {
                            if (valid() && allowed(spec)) {
                                val pending = knownTracks.filter { it.ref.source == source.source }
                                val detail = if (pending.isEmpty()) "" else "仍待核对的曲目有${describe(pending)}。"
                                reject("暂时读不到「${source.title}」。${detail}请检查来源后重试。")
                            }
                            return null
                        }
                        add(rows)
                    }
                }
            val candidates = withContext(Dispatchers.Default) { sceneCandidates(batches) }
            if (valid()) return candidates
            return null
        }
    }

    private suspend fun act(
        guard: () -> Boolean,
        submission: String? = null,
        operation: suspend Attempt.() -> Boolean,
    ): Boolean {
        val token = access.get()
        if (submission == null) return runAction(Attempt(token, guard), operation)
        if (!guard()) return false
        val key = token to submission
        val completion = CompletableDeferred<Boolean>()
        val current = submissions.putIfAbsent(key, completion)
        if (current != null) return current.await() && token == access.get() && guard()
        try {
            val success = runAction(Attempt(token, guard), operation)
            completion.complete(success)
            return success
        } finally {
            completion.complete(false)
            submissions.remove(key, completion)
        }
    }

    private suspend fun runAction(
        attempt: Attempt,
        operation: suspend Attempt.() -> Boolean,
    ): Boolean {
        loaded.await()
        return lock.withLock {
            if (!attempt.valid() || !storeReadable) return@withLock false
            publish(attempt.token) { it.copy(busy = true, error = null) }
            try {
                sceneIO({ attempt.reject("操作未完成，请检查来源连接或存储后重试。") }) { attempt.operation() }
            } finally {
                publish(attempt.token) { it.copy(busy = false) }
            }
        }
    }

    suspend fun begin(
        spec: SceneSpec,
        guard: () -> Boolean = { true },
    ): Boolean = begin(spec, emptySet(), emptySet(), guard)

    suspend fun begin(
        spec: SceneSpec,
        pinned: Set<SceneTrackRef>,
        excluded: Set<SceneTrackRef>,
        guard: () -> Boolean = { true },
    ): Boolean =
        act(guard) {
            val candidates = pool(spec) ?: return@act false
            if (pinned.size > 1000 || pinned.any { it in excluded }) return@act reject("请检查必听曲目数量和排除条件。")
            if ((pinned + excluded).any { it !in candidates }) return@act reject("指定的歌曲已不在当前来源中，请重新选择。")
            val sequence = chooseTracks(candidates, spec, pinned, excluded)
            draft(SceneDraft(UUID.randomUUID().toString(), 0, spec, sequence, pinned.toSet(), excluded.toSet(), candidates))
        }

    suspend fun revise(
        spec: SceneSpec,
        revision: Long,
        guard: () -> Boolean = { true },
    ): Boolean =
        act(guard) {
            val old = existing(revision) ?: return@act false
            if (spec.sources == old.spec.sources && spec.targetMinutes == old.spec.targetMinutes) {
                spec.problem()?.let { return@act reject(it) }
                return@act draft(old.copy(spec = spec))
            }
            val candidates = pool(spec) ?: return@act false
            regenerate(old.copy(spec = spec, candidates = candidates))
        }

    suspend fun edit(
        id: String,
        guard: () -> Boolean = { true },
    ): Boolean =
        act(guard) {
            val saved = state.value.saved.find { it.id == id } ?: return@act reject("找不到这个场景。")
            if (!allowed(saved.spec)) return@act reject("音乐来源已改变，请重新选择。")
            val loaded = pool(saved.spec, saved.tracks)
            if (!valid() || !allowed(saved.spec)) return@act false
            val old = SceneDraft(saved.id, 0, saved.spec, saved.tracks, saved.pinned, saved.excluded, loaded.orEmpty())
            draft(old, state.value.error.takeIf { loaded == null })
        }

    suspend fun save(
        revision: Long,
        guard: () -> Boolean = { true },
    ): Boolean = save(revision, null, guard)

    suspend fun save(
        revision: Long,
        mode: SceneMode?,
        guard: () -> Boolean = { true },
    ): Boolean =
        act(guard, "save:$revision:$mode") {
            if (lastSave?.first == revision && state.value.draft == null) {
                val previous = state.value.saved.find { it.id == lastSave?.second }
                return@act previous != null && (mode == null || previous.spec.mode == mode)
            }
            val old = existing(revision) ?: return@act false
            if (old.tracks.isEmpty()) return@act reject("请先选择可播放的歌曲。")
            if (!allowed(old.spec)) return@act reject("音乐来源已改变，请重新选择。")
            if (old.pinned.any { key -> old.tracks.none { it.ref == key } }) return@act reject("请取消缺少的必选曲，或重新选择来源。")
            val saved = old.copy(spec = old.spec.copy(mode = mode ?: old.spec.mode)).saved()
            if (!canSave(saved, old) || !persist(snapshot.withScene(saved))) return@act false
            lastSave = revision to saved.id
            publish(token) { it.copy(saved = it.saved.withScene(saved), draft = null) }
            valid()
        }

    private fun List<SavedScene>.withScene(next: SavedScene): List<SavedScene> = if (any { it.id == next.id }) map { if (it.id == next.id) next else it } else this + next

    private fun SavedScene.requiredTracks() = if (spec.mode == SceneMode.FIXED) tracks else tracks.filter { it.ref in pinned }

    private suspend fun Attempt.canSave(
        saved: SavedScene,
        draft: SceneDraft,
    ): Boolean {
        val required = saved.requiredTracks()
        val available = if (recheckBeforeSave) pool(saved.spec, required) ?: return false else draft.candidates
        if (recheckBeforeSave && available.keys.all { it in saved.excluded }) return reject("来源中已没有可播放的歌曲，请调整条件。")
        return missingTracks(required, available)?.let(::reject) ?: true
    }

    suspend fun delete(
        id: String,
        guard: () -> Boolean = { true },
    ): Boolean =
        act(guard) {
            val old = state.value.saved.find { it.id == id } ?: return@act false
            if (!allowed(old.spec) || !persist(snapshot.filterNot { it.id == id })) return@act false
            publish(token) { it.copy(saved = it.saved.filterNot { scene -> scene.id == id }, draft = it.draft?.takeUnless { draft -> draft.id == id }) }
            valid()
        }

    private suspend fun Attempt.persist(next: List<SavedScene>): Boolean {
        if (!valid()) return false
        withContext(NonCancellable) {
            store.save(next)
            snapshot = next
        }
        // A closed view can suppress its receipt, but cannot undo an already committed file.
        return token == access.get()
    }

    suspend fun cancel(guard: () -> Boolean = { true }): Boolean =
        act(guard) {
            publish(token) { it.copy(draft = null) }
            true
        }

    suspend fun play(
        id: String,
        guard: () -> Boolean = { true },
    ): Boolean =
        act(guard, "play:$id") {
            val saved = state.value.saved.find { it.id == id } ?: return@act reject("这个账号中没有此场景。")
            val required = saved.requiredTracks()
            val candidates = pool(saved.spec, required) ?: return@act false
            missingTracks(required, candidates)?.let { return@act reject(it) }
            val sequence = if (saved.spec.mode == SceneMode.FIXED) saved.tracks else chooseTracks(candidates, saved.spec, saved.pinned, saved.excluded)
            start(sequence)
        }

    suspend fun playDraft(
        revision: Long,
        guard: () -> Boolean = { true },
    ): Boolean =
        act(guard, "playDraft:$revision") {
            val old = existing(revision) ?: return@act false
            val candidates = pool(old.spec, old.tracks) ?: return@act false
            missingTracks(old.tracks, candidates)?.let { return@act reject(it) }
            start(old.tracks)
        }

    private suspend fun Attempt.start(tracks: List<SceneTrack>): Boolean {
        if (tracks.isEmpty()) return reject("没有可播放的歌曲，请调整来源或排除条件。")
        return (valid() && gateway.play(tracks.map { it.ref }, ::valid)) || reject("播放请求未完成，请检查来源与播放服务。")
    }

    private suspend fun change(
        revision: Long,
        guard: () -> Boolean,
        operation: suspend Attempt.(SceneDraft) -> Boolean,
    ): Boolean =
        act(guard) {
            val old = existing(revision) ?: return@act false
            operation(old)
        }

    suspend fun move(
        revision: Long,
        from: Int,
        to: Int,
        guard: () -> Boolean = { true },
    ): Boolean =
        change(revision, guard) { old ->
            if (from !in old.tracks.indices || to !in old.tracks.indices) return@change reject("请选择草稿中的歌曲。")
            val tracks = old.tracks.toMutableList().apply { add(to, removeAt(from)) }
            draft(old.copy(tracks = tracks, pinned = tracks.map { it.ref }.filter { it in old.pinned }.toSet()))
        }

    suspend fun pin(
        revision: Long,
        track: SceneTrackRef,
        guard: () -> Boolean = { true },
    ): Boolean =
        change(revision, guard) { old ->
            val candidate = old.candidates[track]
            if (candidate == null && track !in old.pinned) return@change reject("这首歌暂不可用。")
            val tracks = if (candidate != null && old.tracks.none { it.ref == track }) old.tracks + candidate else old.tracks
            if (tracks.size > 1000) return@change reject("最多可保留 1000 首歌曲，请先排除一首再试。")
            val pinned = if (track in old.pinned) old.pinned - track else old.pinned + track
            draft(old.copy(tracks = tracks, pinned = tracks.map { it.ref }.filter { it in pinned }.toSet(), excluded = old.excluded - track))
        }

    suspend fun replace(
        revision: Long,
        track: SceneTrackRef,
        replacement: SceneTrackRef? = null,
        guard: () -> Boolean = { true },
    ): Boolean =
        change(revision, guard) { old ->
            val index = old.tracks.indexOfFirst { it.ref == track }
            if (index < 0) return@change reject("请选择草稿中的歌曲。")
            if (track in old.pinned) return@change reject("这首是每次必听，请先取消必听再替换。")
            val row = old.replacementFor(index, replacement)
            if (row == null) return@change reject("当前来源没有符合条件的替换歌曲。")
            val tracks = old.tracks.toMutableList().apply { this[index] = row }
            draft(old.copy(tracks = tracks))
        }

    suspend fun exclude(
        revision: Long,
        track: SceneTrackRef,
        guard: () -> Boolean = { true },
    ): Boolean =
        change(revision, guard) { old ->
            if (track !in old.candidates && old.tracks.none { it.ref == track }) return@change reject("找不到这首歌。")
            val tracks = old.tracks.filterNot { it.ref == track }
            draft(old.copy(tracks = tracks, pinned = old.pinned - track, excluded = old.excluded + track))
        }

    suspend fun include(
        revision: Long,
        track: SceneTrackRef,
        guard: () -> Boolean = { true },
    ): Boolean =
        change(revision, guard) { old ->
            if (track !in old.excluded) return@change reject("这首歌当前可以参与选曲。")
            draft(old.copy(excluded = old.excluded - track))
        }

    suspend fun reroll(
        revision: Long,
        guard: () -> Boolean = { true },
    ): Boolean =
        change(revision, guard) { old ->
            // An empty local draft may now have files or favorites. Never refetch a remote playlist on reroll.
            if (old.tracks.isNotEmpty() || old.spec.sources.any { it.source != SceneSource.LOCAL }) return@change regenerate(old)
            val refreshed = pool(old.spec) ?: return@change false
            regenerate(old.copy(candidates = refreshed))
        }

    private suspend fun Attempt.regenerate(old: SceneDraft): Boolean {
        missingTracks(old.tracks.filter { it.ref in old.pinned }, old.candidates)?.let { return reject(it) }
        val sequence = chooseTracks(old.candidates, old.spec, old.pinned, old.excluded)
        return draft(old.copy(tracks = sequence))
    }

    private suspend fun SceneDraft.replacementFor(
        index: Int,
        choice: SceneTrackRef?,
    ): SceneTrack? {
        if (choice != null) return candidates[choice]?.takeIf { choice !in excluded && tracks.none { row -> row.ref == choice } }
        return withContext(Dispatchers.Default) {
            val used = tracks.mapTo(HashSet()) { it.ref }
            val duration = tracks[index].durationMs
            candidates.values
                .asSequence()
                .filter { it.ref !in used && it.ref !in excluded }
                .minByOrNull { kotlin.math.abs(it.durationMs - duration) }
        }
    }

    private suspend fun chooseTracks(
        candidates: Map<SceneTrackRef, SceneTrack>,
        spec: SceneSpec,
        pinned: Set<SceneTrackRef>,
        excluded: Set<SceneTrackRef>,
    ) = withContext(Dispatchers.Default) { sceneSequence(candidates, spec.targetMinutes, pinned, excluded) }

    private fun missingTracks(
        required: List<SceneTrack>,
        available: Map<SceneTrackRef, SceneTrack>,
    ): String? {
        val missing = required.filter { it.ref !in available }
        return if (missing.isEmpty()) null else "${describe(missing)}暂不可用，请更换歌曲或调整来源。"
    }

    private fun describe(tracks: List<SceneTrack>): String {
        val labels =
            tracks.take(3).joinToString("、") {
                val credits = listOf(it.artist, it.album).filter(String::isNotBlank).joinToString(" · ")
                if (credits.isEmpty()) "《${it.title}》" else "《${it.title}》（$credits）"
            }
        return if (tracks.size <= 3) labels else "$labels，另有 ${tracks.size - 3} 首"
    }

    private fun warning(
        tracks: List<SceneTrack>,
        spec: SceneSpec,
        pinned: Set<SceneTrackRef>,
    ): String? {
        if (tracks.isEmpty()) return "当前条件下没有可播放的歌曲。"
        val total = tracks.sumOf { it.durationMs }
        val budget = spec.targetMinutes * 60_000L
        if (total <= budget) return null
        val required = tracks.filter { it.ref in pinned }
        val requiredTime = required.sumOf { it.durationMs }
        return if (requiredTime > budget) {
            "必听曲${describe(required)}共 ${durationLabel(requiredTime)}，超过目标 ${spec.targetMinutes} 分钟。可取消必听或延长时长。"
        } else {
            "本次曲序共 ${durationLabel(total)}，超过目标 ${spec.targetMinutes} 分钟。可调整选曲或延长时长。"
        }
    }
}

private suspend fun <T> sceneIO(
    onFailure: () -> T,
    operation: suspend () -> T,
): T =
    try {
        operation()
    } catch (cancel: CancellationException) {
        throw cancel
    } catch (_: IOException) {
        onFailure()
    } catch (_: SecurityException) {
        onFailure()
    } catch (_: JSONException) {
        onFailure()
    } catch (_: IllegalArgumentException) {
        onFailure()
    } catch (_: IllegalStateException) {
        onFailure()
    }
