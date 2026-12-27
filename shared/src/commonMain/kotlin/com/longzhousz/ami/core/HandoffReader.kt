package com.longzhousz.ami.core

import com.longzhousz.ami.playback.PlaybackState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class HandoffInput(
    val text: String = "",
    val searching: Boolean = false,
    val match: HandoffMatch? = null,
    val stale: Boolean = false,
)

/** A dialog owns this reader. Codes never enter persistent settings or assistant history. */
class HandoffReader(
    private val scope: CoroutineScope,
    request: HandoffRequest = HandoffRequest(),
) {
    private val _input = MutableStateFlow(HandoffInput(request.code.take(Handoff.MAX_INPUT + 1)))
    val input = _input.asStateFlow()
    private var task: Job? = null
    private var catalog: List<Song>? = null

    fun edit(value: String) {
        task?.cancel()
        catalog = null
        _input.value = HandoffInput(value.take(Handoff.MAX_INPUT + 1))
    }

    fun preview(
        songs: List<Song>,
        state: PlaybackState,
    ) {
        task?.cancel()
        val text = input.value.text
        catalog = songs
        _input.value = HandoffInput(text, searching = true)
        task =
            scope.launch {
                val result = Handoff.match(text, songs, state)
                _input.value = HandoffInput(text, match = result)
            }
    }

    fun confirm(
        songs: List<Song>,
        apply: (HandoffPlan) -> Boolean,
    ): Boolean {
        val current = input.value
        val plan = current.match as? HandoffPlan ?: return false
        val accepted = catalog === songs && apply(plan)
        catalog = null
        _input.value = if (accepted) HandoffInput() else HandoffInput(current.text, stale = true)
        return accepted
    }
}
