package com.longzhousz.ami.core.scenes

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlin.random.Random

internal enum class SceneSource { LOCAL, NETEASE }

internal enum class SceneSourceKind { ALBUM, PLAYLIST, FAVORITES }

internal enum class SceneMode { DYNAMIC, FIXED }

internal data class SceneSourceRef(
    val source: SceneSource,
    val kind: SceneSourceKind,
    val id: String,
    val title: String,
    val owner: String? = null,
)

internal data class SceneTrackRef(
    val source: SceneSource,
    val id: String,
    val owner: String? = null,
)

internal data class SceneTrack(
    val ref: SceneTrackRef,
    val title: String,
    val artist: String,
    val album: String,
    val durationMs: Long,
)

internal data class SceneSpec(
    val name: String,
    val sources: List<SceneSourceRef>,
    val targetMinutes: Int,
    val mode: SceneMode = SceneMode.DYNAMIC,
) {
    fun problem(): String? =
        when {
            name.isBlank() || name.length > 80 -> "请给场景起一个 1 到 80 个字的名字。"
            targetMinutes !in 1..240 -> "听歌时长可以设为 1 到 240 分钟。"
            sources.isEmpty() || sources.size > 24 -> "请选择 1 到 24 个音乐来源。"
            sources.any { it.id.isBlank() || it.title.isBlank() || (it.source == SceneSource.NETEASE && it.owner.isNullOrBlank()) } -> "请重新选择音乐来源。"
            sources.map { Triple(it.source, it.kind, it.id) }.distinct().size != sources.size -> "同一个来源只需选择一次。"
            else -> null
        }
}

internal interface SceneGateway {
    suspend fun tracks(source: SceneSourceRef): List<SceneTrack>

    suspend fun play(
        tracks: List<SceneTrackRef>,
        guard: () -> Boolean,
    ): Boolean

    suspend fun isAvailable(source: SceneSourceRef): Boolean

    suspend fun sources(source: SceneSource): List<SceneSourceRef>
}

internal data class SavedScene(
    val id: String,
    val spec: SceneSpec,
    val tracks: List<SceneTrack>,
    val pinned: Set<SceneTrackRef>,
    val excluded: Set<SceneTrackRef>,
) {
    val totalDurationMs get() = tracks.sumOf { it.durationMs }
}

internal data class SceneDraft(
    val id: String,
    val revision: Long,
    val spec: SceneSpec,
    val tracks: List<SceneTrack>,
    val pinned: Set<SceneTrackRef>,
    val excluded: Set<SceneTrackRef>,
    val candidates: Map<SceneTrackRef, SceneTrack>,
) {
    val totalDurationMs get() = tracks.sumOf { it.durationMs }

    fun saved() = SavedScene(id, spec, tracks, pinned, excluded)
}

internal data class SceneState(
    val ready: Boolean = false,
    val busy: Boolean = false,
    val saved: List<SavedScene> = emptyList(),
    val draft: SceneDraft? = null,
    val error: String? = null,
)

internal interface ScenePersistence {
    suspend fun load(): List<SavedScene>

    suspend fun save(scenes: List<SavedScene>)
}

/** Index once per source snapshot. Overlapping albums and playlists keep the first usable recording. */
internal suspend fun sceneCandidates(batches: List<List<SceneTrack>>): Map<SceneTrackRef, SceneTrack> {
    val context = currentCoroutineContext()
    return buildMap {
        for (batch in batches) {
            batch.forEachIndexed { index, track ->
                if (index % 64 == 0) context.ensureActive()
                if (track.durationMs > 0) putIfAbsent(track.ref, track)
            }
        }
    }
}

/** Try several orders against the same budget so a long early pick needn't starve the rest. */
internal fun sceneSequence(
    candidates: Map<SceneTrackRef, SceneTrack>,
    minutes: Int,
    pinned: Set<SceneTrackRef>,
    excluded: Set<SceneTrackRef>,
    random: Random = Random.Default,
): List<SceneTrack> {
    val required = pinned.mapNotNull(candidates::get)
    val remaining = minutes * 60_000L - required.sumOf { it.durationMs }
    if (remaining <= 0 || required.size >= 1000) return required
    val pool = candidates.values.filter { it.ref !in pinned && it.ref !in excluded }
    if (pool.isEmpty()) return required

    val maxAdditional = 1000 - required.size
    var best = emptyList<SceneTrack>()
    var bestTime = 0L
    val shuffled = pool.shuffled(random)
    val attempts =
        sequence {
            yield(shuffled)
            yield(shuffled.sortedBy { it.durationMs })
            yield(shuffled.sortedByDescending { it.durationMs })
            repeat(3) { yield(pool.shuffled(random)) }
        }
    for (order in attempts) {
        var used = 0L
        val choice =
            buildList {
                for (track in order) {
                    if (track.durationMs <= remaining - used) {
                        add(track)
                        used += track.durationMs
                        if (used == remaining || size == maxAdditional) break
                    }
                }
            }
        if (used > bestTime) {
            best = choice
            bestTime = used
            if (used == remaining) break
        }
    }
    if (best.isEmpty() && required.isEmpty()) return listOf(shuffled.minBy { it.durationMs })
    return required + best
}
