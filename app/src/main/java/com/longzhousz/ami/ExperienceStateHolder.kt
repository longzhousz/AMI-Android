package com.longzhousz.ami

import com.longzhousz.ami.core.experience.ExperienceCatalog
import com.longzhousz.ami.core.experience.ExperienceComponent
import com.longzhousz.ami.core.experience.ExperienceDocument
import com.longzhousz.ami.core.experience.ExperienceEdit
import com.longzhousz.ami.core.experience.ExperienceLayout
import com.longzhousz.ami.core.experience.ExperienceLayoutState
import com.longzhousz.ami.core.experience.ExperienceLimits
import com.longzhousz.ami.core.experience.ExperienceOutcome
import com.longzhousz.ami.core.experience.ExperiencePage
import com.longzhousz.ami.core.experience.NamedExperience
import com.longzhousz.ami.core.experience.editLayout
import com.longzhousz.ami.data.ExperienceStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.util.UUID

internal class ExperienceStateHolder(
    scope: CoroutineScope,
    private val catalog: ExperienceCatalog,
    private val store: ExperienceStore,
) {
    private val lock = Mutex()
    private val _state = MutableStateFlow(ExperienceLayoutState())
    val state = _state.asStateFlow()

    private var undoLayout: ExperienceLayout? = null
    private var previewBaseline: ExperienceLayout? = null

    init {
        scope.launch {
            val document = store.load()
            lock.withLock {
                _state.value =
                    ExperienceLayoutState(
                        ready = true,
                        readOnly = document == null,
                        layout = document?.saved?.firstOrNull { it.id == document.activeId }?.layout ?: ExperienceLayout(),
                        saved = document?.saved.orEmpty(),
                        activeId = document?.activeId,
                    )
            }
        }
    }

    suspend fun edit(
        page: ExperiencePage,
        baseline: List<ExperienceComponent>,
        revision: Long,
        operations: JSONArray,
        preview: Boolean,
        sourceError: (String) -> String? = { null },
        guard: () -> Boolean = { true },
    ): ExperienceOutcome =
        mutate(revision, guard) { current ->
            when (val result = catalog.editLayout(current.layout, page, baseline, operations, sourceError)) {
                is ExperienceEdit.Rejected -> ExperienceOutcome(result.code, false, result.operationIndex, result.instanceId)
                is ExperienceEdit.Applied -> applyEdit(current, result.layout, preview, guard)
            }
        }

    suspend fun save(
        name: String?,
        revision: Long,
        guard: () -> Boolean = { true },
    ): ExperienceOutcome =
        mutate(revision, guard) { current ->
            val label =
                name?.trim() ?: current.saved.firstOrNull { it.id == current.activeId }?.name
                    ?: return@mutate failure("name_required")
            if (!ExperienceLimits.acceptsText(label)) return@mutate failure("invalid_name")
            val existing = current.saved.firstOrNull { it.name.lowercase() == label.lowercase() }
            if (existing != null && existing.id != current.activeId) return@mutate failure("name_taken")
            if (existing == null && current.saved.size >= ExperienceLimits.SAVED) return@mutate failure("saved_limit")

            val experience = NamedExperience(existing?.id ?: "exp_${UUID.randomUUID()}", label, current.layout)
            val saved = if (existing == null) current.saved + experience else current.saved.map { if (it.id == existing.id) experience else it }
            if (saved == current.saved && !current.previewing) return@mutate success("unchanged")
            val next = current.copy(saved = saved, activeId = experience.id)
            commit(current, next, previewBaseline ?: undoLayout, guard, "experience_saved")
        }

    suspend fun activate(
        id: String?,
        revision: Long,
        guard: () -> Boolean = { true },
    ): ExperienceOutcome =
        mutate(revision, guard, allowReadOnly = id == null) { current ->
            val layout =
                if (id == null) {
                    ExperienceLayout()
                } else {
                    current.saved.firstOrNull { it.id == id }?.layout ?: return@mutate failure("unknown_experience")
                }
            if (current.activeId == id && current.layout == layout && !current.previewing) return@mutate success("unchanged")
            commit(current, current.copy(activeId = id, layout = layout), previousLayout = null, guard, "experience_switched")
        }

    suspend fun deleteSaved(
        id: String,
        revision: Long,
        guard: () -> Boolean = { true },
    ): ExperienceOutcome =
        mutate(revision, guard) { current ->
            val saved = current.saved.filterNot { it.id == id }
            if (saved.size == current.saved.size) return@mutate failure("unknown_experience")
            if (current.activeId == id) {
                commit(current, current.copy(saved = saved, activeId = null, layout = ExperienceLayout()), null, guard, "experience_deleted")
            } else {
                commit(current, current.copy(saved = saved), undoLayout, guard, "experience_deleted", previewBaseline)
            }
        }

    suspend fun undo(
        revision: Long,
        guard: () -> Boolean = { true },
    ): ExperienceOutcome = revert(revision, guard, previewOnly = false)

    suspend fun cancelPreview(
        revision: Long,
        guard: () -> Boolean = { true },
    ): ExperienceOutcome = revert(revision, guard, previewOnly = true)

    private suspend fun applyEdit(
        current: ExperienceLayoutState,
        next: ExperienceLayout,
        preview: Boolean,
        guard: () -> Boolean,
    ): ExperienceOutcome {
        currentCoroutineContext().ensureActive()
        if (!guard()) return failure("stale_page")
        if (next == current.layout) return success("unchanged")

        if (preview && previewBaseline == null) previewBaseline = current.layout
        if (previewBaseline == null) undoLayout = current.layout
        publish(current.copy(layout = next))
        return success(if (previewBaseline == null) "layout_updated" else "preview_applied")
    }

    private suspend fun revert(
        revision: Long,
        guard: () -> Boolean,
        previewOnly: Boolean,
    ): ExperienceOutcome =
        mutate(revision, guard) { current ->
            val beforePreview = previewBaseline
            val previous = beforePreview ?: if (previewOnly) null else undoLayout
            if (previous == null) return@mutate failure(if (previewOnly) "no_changes" else "nothing_to_undo")
            currentCoroutineContext().ensureActive()
            if (!guard()) return@mutate failure("stale_page")

            previewBaseline = null
            if (beforePreview == null) undoLayout = null
            publish(current.copy(layout = previous))
            success(if (previewOnly) "preview_cancelled" else "layout_undone")
        }

    private suspend fun mutate(
        revision: Long,
        guard: () -> Boolean,
        allowReadOnly: Boolean = false,
        block: suspend (ExperienceLayoutState) -> ExperienceOutcome,
    ): ExperienceOutcome =
        lock.withLock {
            currentCoroutineContext().ensureActive()
            val current = _state.value
            when {
                !current.ready -> failure("not_ready")
                current.readOnly && !allowReadOnly -> failure("storage_read_only")
                current.revision != revision -> failure("stale_revision")
                !guard() -> failure("stale_page")
                else -> block(current)
            }
        }

    private suspend fun commit(
        current: ExperienceLayoutState,
        next: ExperienceLayoutState,
        previousLayout: ExperienceLayout?,
        guard: () -> Boolean,
        code: String,
        nextPreviewBaseline: ExperienceLayout? = null,
    ): ExperienceOutcome {
        currentCoroutineContext().ensureActive()
        if (!guard()) return failure("stale_page")

        // Once a disk commit starts, publish its matching state even if the caller is cancelled.
        val outcome =
            withContext(NonCancellable) {
                if (code == "experience_saved" || current.saved != next.saved || current.activeId != next.activeId) {
                    if (!store.save(ExperienceDocument(next.saved, next.activeId))) return@withContext failure("storage_failed")
                }
                previewBaseline = nextPreviewBaseline
                undoLayout = previousLayout
                publish(next)
                success(code)
            }
        currentCoroutineContext().ensureActive()
        return outcome
    }

    private fun publish(next: ExperienceLayoutState) {
        val savedLayout = next.saved.firstOrNull { it.id == next.activeId }?.layout ?: ExperienceLayout()
        _state.value =
            next.copy(
                revision = next.revision + 1,
                previewing = previewBaseline != null,
                canUndo = previewBaseline != null || undoLayout != null,
                dirty = next.layout != savedLayout,
            )
    }

    private fun success(code: String) = ExperienceOutcome(code, true)

    private fun failure(code: String) = ExperienceOutcome(code, false)
}
