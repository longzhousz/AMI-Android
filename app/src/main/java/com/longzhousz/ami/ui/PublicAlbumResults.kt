package com.longzhousz.ami.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import com.longzhousz.ami.R
import com.longzhousz.ami.core.CloudPlaylist
import com.longzhousz.ami.core.experience.ExperienceComponent
import com.longzhousz.ami.data.CloudMusic
import kotlinx.coroutines.CancellationException

@Composable
internal fun PublicAlbumResults(
    cloud: CloudMusic,
    session: Long,
    term: String,
    top: Dp,
    bottom: Dp,
    active: Boolean,
    layout: List<ExperienceComponent>?,
    select: (CloudPlaylist) -> Unit,
) = key(cloud, session, term) {
    val grid = rememberLazyGridState()
    var cards by remember { mutableStateOf(emptyList<CloudPlaylist>()) }
    var offset by remember { mutableIntStateOf(0) }
    var retry by remember { mutableIntStateOf(0) }
    var next by remember { mutableIntStateOf(0) }
    var loading by remember { mutableStateOf(true) }
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(offset, retry, active) {
        if (!active) return@LaunchedEffect
        loading = true
        failed = false
        try {
            val (page, more) = cloud.searchAlbums(term, offset, session)
            if (cloud.likes.value.session != session) return@LaunchedEffect
            cards = (cards + page).distinctBy { it.id }
            next = if (more && page.isNotEmpty() && offset + page.size < 1000) offset + page.size else 0
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (
            @Suppress("TooGenericExceptionCaught") error: Exception,
        ) {
            failed = true
        } finally {
            loading = false
        }
    }
    val nearEnd by remember {
        derivedStateOf {
            (
                grid.layoutInfo.visibleItemsInfo
                    .lastOrNull()
                    ?.index ?: -1
            ) >= cards.size - 5
        }
    }
    LaunchedEffect(nearEnd, next, active) { if (active && nearEnd && !failed && next > offset) offset = next }
    Column {
        if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (failed) TextButton({ retry++ }) { Text(stringResource(R.string.music_album_retry)) }
        OnlineCollectionShelf(
            cards,
            grid,
            top,
            bottom,
            active,
            select,
            Modifier.testTag("global-album-results"),
            stringResource(R.string.music_album_empty).takeIf { !loading && !failed },
            layout,
        ) { Modifier }
    }
}
