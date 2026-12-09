package com.longzhousz.ami.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.longzhousz.ami.R
import com.longzhousz.ami.core.experience.ExperienceComponent

internal fun LazyListScope.searchResultSlots(
    slots: List<ExperienceComponent>?,
    count: Int,
    results: LazyListScope.() -> Unit,
) {
    if (slots == null) return results()
    for (slot in slots) {
        if (slot.type == "search_matches") {
            results()
        } else {
            item(key = "search-slot:${slot.id}") { SearchResultLabel(slot, count) }
        }
    }
}

internal fun LazyGridScope.searchResultSlots(
    slots: List<ExperienceComponent>?,
    count: Int,
    results: LazyGridScope.() -> Unit,
) {
    if (slots == null) return results()
    for (slot in slots) {
        if (slot.type == "search_matches") {
            results()
        } else {
            item(key = "search-slot:${slot.id}", span = { GridItemSpan(maxLineSpan) }) { SearchResultLabel(slot, count) }
        }
    }
}

@Composable
private fun SearchResultLabel(
    slot: ExperienceComponent,
    count: Int,
) {
    val label = if (slot.type == "search_count") "当前结果 · $count" else stringResource(R.string.experience_library_component_unavailable)
    Text(label, Modifier.padding(vertical = 8.dp).testTag("search-slot:${slot.id}"), style = MaterialTheme.typography.titleMedium)
}

/** An outgoing AnimatedContent branch can dispose after the incoming branch has become active. */
internal class SearchResultVisit {
    var activeRoute: String? by mutableStateOf(null)
        private set
    private var owner: Any? = null

    fun enter(route: String): Any =
        Any().also {
            owner = it
            activeRoute = route
        }

    fun leave(token: Any) {
        if (owner === token) {
            owner = null
            activeRoute = null
        }
    }
}

internal val LocalSearchAlbumVisit = staticCompositionLocalOf<SearchResultVisit?> { null }

@Composable
internal fun VisibleSearchAlbum(route: String?) {
    val visits = LocalSearchAlbumVisit.current ?: return
    if (route != null) {
        DisposableEffect(visits, route) {
            val token = visits.enter(route)
            onDispose { visits.leave(token) }
        }
    }
}

internal val LocalSearchResultVisit = staticCompositionLocalOf<SearchResultVisit?> { null }

@Composable
internal fun VisibleSearchResults(
    active: Boolean,
    route: String,
) {
    val visits = LocalSearchResultVisit.current ?: return
    if (active) {
        DisposableEffect(visits, route) {
            val token = visits.enter(route)
            onDispose { visits.leave(token) }
        }
    }
}
