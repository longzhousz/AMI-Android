package com.longzhousz.ami.desktop

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import com.longzhousz.ami.core.CloudPlaylist
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.floor

@Composable
internal fun Online(model: DesktopModel) {
    if (model.cloudUser == null) {
        SignIn(model)
        return
    }
    val playlists = rememberLazyGridState()
    val albums = rememberLazyGridState()
    val result = model.cloudPage
    val list = model.cloudCollection
    val next: (() -> Unit)? =
        if (result?.more == true) {
            { model.online(list, model.cloudQuery, more = true) }
        } else {
            null
        }
    when {
        model.page == Page.CloudLikes -> {
            CloudFavorites(model, result, next)
        }

        model.cloudQuery.isNotBlank() -> {
            key(model.cloudQuery) {
                when {
                    result == null -> RetryCloud(model) { model.online(text = model.cloudQuery) }
                    result.songs.isEmpty() && next == null -> EmptyPage(Icons.Rounded.Search, "library.noResults", "library.retry")
                    else -> TrackList(model, result.songs, more = next)
                }
            }
        }

        model.cloudLists.isEmpty() -> {
            EmptyCatalog(model)
        }

        else -> {
            val items = remember(model.cloudLists) { model.cloudLists.map(::cloudItem) }
            Shelf(
                items,
                list?.let(::cloudItem),
                open = { entry ->
                    if (entry.cloud?.kind == "liked") model.tab(Destination.Likes) else model.online(entry.cloud)
                },
                grid = if (model.cloudAlbums) albums else playlists,
            ) { item, cover ->
                when {
                    result != null -> TrackList(model, result.songs, item, cover, more = next)
                    list != null -> RetryCloud(model) { model.online(list) }
                }
            }
        }
    }
}

@Composable
private fun RetryCloud(
    model: DesktopModel,
    reload: () -> Unit,
) {
    if (model.cloudBusy) {
        EmptyPage(Icons.Rounded.GraphicEq, "library.busy")
    } else {
        EmptyPage(Icons.Rounded.LibraryMusic, "library.cloudError") {
            Action(desktopText("library.tryAgain"), Icons.Rounded.Refresh, onClick = reload)
        }
    }
}

@Composable
private fun EmptyCatalog(model: DesktopModel) {
    val title =
        when {
            model.cloudBusy -> "library.busy"
            model.cloudAlbums -> "library.emptyCloud"
            else -> "library.noCloudList"
        }
    EmptyPage(Icons.Rounded.LibraryMusic, title) {
        if (!model.cloudBusy) Action(desktopText("nav.refresh"), Icons.Rounded.Refresh) { model.cloudHome(model.cloudAlbums) }
    }
}

@Composable
private fun CloudFavorites(
    model: DesktopModel,
    result: CloudPage?,
    next: (() -> Unit)?,
) {
    val normal = rememberLazyListState()
    val search = rememberLazyListState()
    if (result == null) {
        if (model.cloudBusy) {
            EmptyPage(Icons.Rounded.FavoriteBorder, "library.busy")
        } else {
            EmptyPage(Icons.Rounded.FavoriteBorder, "library.noLikes", "library.cloudLater") {
                Action(desktopText("nav.refresh"), Icons.Rounded.Refresh) { model.cloudHome() }
            }
        }
        return
    }
    val query = model.query
    val likes = model.cloudLikes
    val view by produceState("" to result.songs, result.songs, likes.ids, likes.ready, query) {
        value = query to
            withContext(Dispatchers.Default) {
                val kept = if (likes.ready) result.songs.filter { it.neteaseId in likes.ids } else result.songs
                selectTracks(kept, query)
            }
    }
    val (display, filtered) = view
    LaunchedEffect(display) { if (display.isNotBlank()) search.requestScrollToItem(0) }
    when {
        filtered.isNotEmpty() || next != null -> TrackList(model, filtered, likes = true, more = next, list = if (display.isBlank()) normal else search)
        query.isNotBlank() -> EmptyPage(Icons.Rounded.Search, "library.noResults", "library.retry")
        else -> EmptyPage(Icons.Rounded.FavoriteBorder, "library.noLikes", "library.likeHint")
    }
}

private fun cloudItem(item: CloudPlaylist): ShelfItem {
    val caption =
        when (item.kind) {
            "liked" -> desktopText("nav.likes")
            "album" -> item.artist.ifBlank { desktopText("nav.albums") }
            "created" -> desktopText("library.created")
            else -> desktopText("library.saved")
        }
    val subtitle = if (item.kind == "album") caption else caption + " · " + desktopText("library.count").format(item.count)
    return ShelfItem(item.key, item.title, subtitle, cloud = item)
}

@Composable
private fun SignIn(model: DesktopModel) {
    val waiting = model.browserOpen
    val checking = model.cloudBusy && !waiting
    val title =
        when {
            waiting -> "login.active"
            checking -> "login.checking"
            else -> "login.title"
        }
    val message = if (checking) null else model.loginMessage ?: if (waiting) "login.confirm" else "login.about"
    EmptyPage(Icons.Rounded.Public, title, message) {
        if (model.cloudBusy) {
            Action(desktopText(if (waiting) "login.cancel" else "nav.close"), Icons.Rounded.Close, onClick = model::cancelCloud)
        } else {
            Action(desktopText("login.open"), Icons.Rounded.Language, true, model::login)
        }
    }
}

@Composable
internal fun LocalQr(
    text: String,
    description: String,
    modifier: Modifier,
) {
    // Encode locally. Preserve the white margin and draw each module at an integer pixel size.
    val matrix = remember(text) { QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0) }
    Canvas(modifier.background(Color.White, RoundedCornerShape(14.dp)).semantics { contentDescription = description }) {
        val unit = floor(size.minDimension / matrix.width)
        val inset = floor((size.minDimension - unit * matrix.width) / 2)
        for (y in 0 until matrix.height) {
            for (x in 0 until matrix.width) {
                if (matrix[x, y]) drawRect(Color.Black, Offset(inset + x * unit, inset + y * unit), Size(unit, unit))
            }
        }
    }
}
