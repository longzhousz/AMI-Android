package com.longzhousz.ami

import com.longzhousz.ami.core.scenes.SceneSpec
import com.longzhousz.ami.core.scenes.SceneState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** An editor may supersede its own preview, never a separate operation such as saving. */
fun SceneState.acceptsPreview(pending: SceneSpec?) = ready && (!busy || pending != null)

/** One editor on the UI thread. Only an explicit press can replace a pending preview. */
class ScenePreview(
    private val controller: SceneController,
    private val scope: CoroutineScope,
) {
    private val request = MutableStateFlow<SceneSpec?>(null)
    val pending = request.asStateFlow()

    fun clear() {
        request.value = null
    }

    fun submit(
        spec: SceneSpec,
        revision: Long?,
        matches: () -> Boolean,
        onReady: () -> Unit,
    ) {
        val state = controller.state.value
        if (!scope.isActive || !state.acceptsPreview(request.value) || request.value == spec) return
        // Two visits may submit equal specifications. Compare by identity after admission.
        val ticket = spec.copy(sources = spec.sources.toList())
        request.value = ticket
        scope.launch {
            val current = {
                val existing = controller.state.value.draft
                isActive && request.value === ticket && existing?.revision == revision && matches()
            }
            try {
                // SceneController serializes reads and checks current before publishing any draft or error.
                val success =
                    if (revision == null) {
                        controller.begin(ticket, current)
                    } else {
                        controller.revise(ticket, revision, current)
                    }
                if (success && request.value === ticket) onReady()
            } finally {
                if (request.value === ticket) clear()
            }
        }
    }
}
