package com.longzhousz.ami.desktop

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.*
import com.longzhousz.ami.SceneController
import com.longzhousz.ami.ScenePreview
import com.longzhousz.ami.core.scenes.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.io.File

internal fun LibrarySnapshot.noSceneTracks(favoritesOnly: Boolean): String =
    when {
        songs.isEmpty() -> desktopText("buttons.noMusic")
        favoritesOnly && favorites.isEmpty() -> desktopText("buttons.noLikes")
        else -> desktopText("buttons.noTracks")
    }

internal fun SceneDraft.emptyHint(library: LibrarySnapshot): String =
    when {
        candidates.isEmpty() -> library.noSceneTracks(spec.sources.all { it.kind == SceneSourceKind.FAVORITES })
        excluded.isNotEmpty() -> desktopText("buttons.filteredOut")
        else -> desktopText("buttons.empty")
    }

internal class ButtonForm(
    draft: SceneDraft?,
) {
    val revision = draft?.revision
    val name = TextFieldState(draft?.spec?.name.orEmpty())
    val minutes = TextFieldState((draft?.spec?.targetMinutes ?: 30).toString())
    var mode by mutableStateOf(draft?.spec?.mode ?: SceneMode.DYNAMIC)
    val sources = (draft?.spec?.sources ?: emptyList()).toMutableStateList()

    fun spec() = SceneSpec(name.text.toString().trim(), sources.toList(), minutes.text.toString().toIntOrNull() ?: 0, mode)
}

internal typealias ButtonAction = suspend SceneController.(guard: () -> Boolean) -> Boolean

/** Form input and generated previews outlive layout changes, but a departed page cannot start playback. */
internal class DesktopButtons(
    private val model: DesktopModel,
    private val scope: CoroutineScope,
    directory: File,
) {
    private val gateway =
        DesktopSceneGateway({ model.data }) { songs, current ->
            val expected = model.player.state.value
            if (current()) {
                model.player.replaceQueue(songs, 0, expected)
                true
            } else {
                false
            }
        }
    val controller = SceneController(scope, DesktopSceneStore(directory), gateway, recheckBeforeSave = true)
    val state get() = controller.state
    private val preview = ScenePreview(controller, scope)
    val pending get() = preview.pending
    var form by mutableStateOf<ButtonForm?>(null)
        private set
    private var visit = 0L
    val editing get() = form != null || state.value.draft != null

    fun leave() {
        visit++
        preview.clear()
    }

    fun openForm() {
        if (state.value.busy || form != null) return
        form = ButtonForm(state.value.draft)
    }

    fun closeForm() {
        preview.clear()
        form = null
    }

    fun unique(name: String): Boolean {
        val draft = state.value.draft
        return state.value.saved.none { it.id != draft?.id && it.spec.name.equals(name, ignoreCase = true) }
    }

    fun preview(input: ButtonForm) {
        if (form !== input || model.page != Page.Buttons) return
        val spec = input.spec()
        if (!unique(spec.name)) {
            model.notice = desktopText("buttons.duplicate")
            return
        }
        spec.problem()?.let {
            model.notice = it
            return
        }
        val snapshot = model.data
        preview.submit(
            spec,
            input.revision,
            matches = {
                form === input && input.spec() == spec && model.sourcesReady && snapshot.sameSources(model.data)
            },
        ) { form = null }
    }

    fun edit(saved: SavedScene) {
        if (editing || state.value.saved.none { it === saved }) return
        act { edit(saved.id, it) }
    }

    fun delete(saved: SavedScene) {
        model.dialog =
            Confirmation(desktopText("buttons.delete"), desktopText("buttons.deletePrompt").format(saved.spec.name)) {
                if (!editing && state.value.saved.any { it === saved }) {
                    act { delete(saved.id, it) }
                }
            }
    }

    fun discard(draft: SceneDraft) {
        model.dialog =
            Confirmation(desktopText("buttons.discard"), desktopText("buttons.discardPrompt")) {
                if (state.value.draft === draft && form == null) act { cancel(it) }
            }
    }

    fun act(
        playback: Boolean = false,
        operation: ButtonAction,
    ) {
        if (state.value.busy || model.page != Page.Buttons) return
        val ticket = visit
        scope.launch {
            val success = perform(playback, { ticket == visit }, operation)
            if (!success && ticket == visit && state.value.error == null) model.notice = desktopText("buttons.changed")
        }
    }

    suspend fun perform(
        playback: Boolean,
        valid: () -> Boolean,
        operation: ButtonAction,
    ): Boolean {
        val snapshot = model.data
        val expected = model.player.state.value
        state.first { it.ready }

        fun current() =
            valid() && model.sourcesReady && snapshot.sameSources(model.data) &&
                (!playback || expected.sameSelection(model.player.state.value))
        if (state.value.busy || !current()) return false
        return controller.operation(::current)
    }
}
