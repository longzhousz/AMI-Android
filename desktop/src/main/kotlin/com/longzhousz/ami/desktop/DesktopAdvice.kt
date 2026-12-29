package com.longzhousz.ami.desktop

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.longzhousz.ami.core.SongAdvice
import com.longzhousz.ami.core.SongBrief
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive

/** A failed refresh keeps the last usable guide. Searches require a separate, source-labelled action. */
internal class DesktopAdvice(
    private val model: DesktopModel,
) {
    var current by mutableStateOf<SongAdvice?>(null)
        private set
    var draft by mutableStateOf<SongBrief?>(null)
        private set

    fun clear() {
        current = null
        draft = null
    }

    fun restore(page: SongAdvice) {
        current = page
        draft = null
    }

    suspend fun request(
        brief: SongBrief,
        previous: SongAdvice? = null,
    ): String {
        if (!brief.valid) return desktopText("advice.check")
        try {
            val page = brief.clarification { model.active } ?: model.recommend(brief)
            currentCoroutineContext().ensureActive()
            if (page == null) return desktopText("advice.invalid")
            restore(page)
            return ""
        } finally {
            if (current == null && currentCoroutineContext().isActive) {
                current = previous
                draft = brief
            }
        }
    }
}
