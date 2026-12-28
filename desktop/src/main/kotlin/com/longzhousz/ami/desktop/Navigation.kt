package com.longzhousz.ami.desktop

import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.*
import androidx.compose.material.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.*
import androidx.compose.material.icons.rounded.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.unit.dp

internal val LocalBottomSpace = compositionLocalOf { 0.dp }
internal val LocalTopSpace = compositionLocalOf { 0.dp }
private val tabs = listOf("nav.library", "nav.likes", "nav.settings").map(::desktopText)
private val sources = listOf("nav.local", "nav.cloud").map(::desktopText)
private val views = listOf(Page.Albums, Page.Library, Page.Artists, Page.Lists)
private val localTitles = listOf("nav.albums", "nav.songs", "nav.artists", "nav.lists").map(::desktopText)
private val cloudTitles = listOf("nav.lists", "nav.albums").map(::desktopText)

@Composable
internal fun Dock(
    model: DesktopModel,
    modifier: Modifier = Modifier,
) {
    val icons = listOf(Icons.Rounded.LibraryMusic, Icons.Rounded.FavoriteBorder, Icons.Rounded.Tune)
    val withIcons = tabWidth(tabs, icons = true) * tabs.size + 8.dp
    val textOnly = tabWidth(tabs) * tabs.size + 8.dp
    BoxWithConstraints(modifier.fillMaxWidth().padding(12.dp), contentAlignment = Alignment.BottomCenter) {
        val playing = model.active != null
        val width = if (playing && maxWidth < withIcons + 400.dp) textOnly else withIcons
        val stacked = maxWidth < width + 400.dp
        val controls: @Composable () -> Unit = {
            SlidingTabs(tabs, model.page.destination.ordinal, Modifier.width(if (stacked) withIcons else width), icons = icons, onRefresh = { model.refreshTab(Destination.entries[it]) }) { model.tab(Destination.entries[it]) }
        }
        if (playing && stacked) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                PlayerStrip(model, Modifier.widthIn(max = 580.dp).fillMaxWidth())
                controls()
            }
        } else {
            Row(
                Modifier.widthIn(max = width + 648.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                controls()
                if (playing) PlayerStrip(model, Modifier.weight(1f))
            }
        }
    }
}

@Composable
internal fun MenuAction(
    label: String,
    icon: ImageVector,
    close: () -> Unit,
    action: () -> Unit,
) {
    DropdownMenuItem(
        onClick = {
            close()
            action()
        },
        modifier = Modifier.pointerHoverIcon(PointerIcon.Hand).heightIn(min = 48.dp),
    ) {
        Icon(icon, null, Modifier.size(20.dp), tint = foreground)
        Spacer(Modifier.width(12.dp))
        Text(label, style = MaterialTheme.typography.body2, color = foreground)
    }
}

@Composable
internal fun ActionMenu(
    shown: Boolean,
    close: () -> Unit,
    atPointer: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    val bounds = Modifier.widthIn(min = 200.dp, max = 340.dp)
    if (atPointer) {
        CursorDropdownMenu(shown, close, modifier = bounds, content = content)
    } else {
        DropdownMenu(shown, close, bounds, content = content)
    }
}

@Composable
internal fun MoreMenu(
    floating: Boolean = true,
    icon: ImageVector = Icons.Rounded.MoreHoriz,
    label: String = desktopText("nav.more"),
    actions: @Composable ColumnScope.(() -> Unit) -> Unit,
) {
    var shown by remember { mutableStateOf(false) }
    Box {
        Symbol(icon, label, selected = shown, floating = floating) { shown = true }
        ActionMenu(shown, { shown = false }) {
            actions { shown = false }
        }
    }
}

@Composable
internal fun AssistantShortcut(model: DesktopModel) {
    if (!model.options.assistantShortcut) return
    if (model.panel == Panel.Assistant) {
        Spacer(Modifier.size(48.dp))
    } else {
        Symbol(Icons.Rounded.AutoAwesome, desktopText("nav.assistant"), floating = true) { model.show(Panel.Assistant) }
    }
}

@Composable
internal fun SubpageBar(
    model: DesktopModel,
    title: String,
    back: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Symbol(Icons.AutoMirrored.Rounded.ArrowBack, desktopText("nav.back"), floating = true, action = back)
        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.h6)
        AssistantShortcut(model)
    }
}

internal val DesktopModel.inDetail: Boolean
    get() = selection != null || (page == Page.Online && cloudCollection != null)

@Composable
internal fun LibraryHeader(
    model: DesktopModel,
    modifier: Modifier = Modifier,
) {
    val page = model.page
    val ready = !page.cloud || model.cloudUser != null
    val likes = page.destination == Destination.Likes
    val detail = model.inDetail
    val canSearch = !detail && ready
    val categories = canSearch && !likes
    val modes = if (page.cloud) cloudTitles else localTitles
    val sourceWidth = tabWidth(sources) * sources.size + 8.dp
    val viewWidth = tabWidth(modes) * modes.size + 8.dp
    val actions = if (model.options.assistantShortcut) 160.dp else 104.dp
    BoxWithConstraints(modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 12.dp)) {
        val stacked = categories && maxWidth < sourceWidth + viewWidth + actions + 32.dp
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (detail) {
                    Symbol(Icons.AutoMirrored.Rounded.ArrowBack, desktopText("nav.back"), floating = true) { model.back() }
                } else {
                    SlidingTabs(sources, if (page.cloud) 1 else 0) { model.switchSource(it == 1) }
                    if (categories && !stacked) LibraryModes(model, modes)
                }
                Spacer(Modifier.weight(1f))
                if (canSearch) SearchToggle(model)
                LibraryMenu(model)
                if (model.options.assistantShortcut) Spacer(Modifier.size(48.dp))
            }
            if (stacked) LibraryModes(model, modes, Modifier.padding(start = 8.dp))
            AnimatedVisibility(
                canSearch && (model.searching || model.query.isNotEmpty()),
                enter = expandVertically(tween(190)) + fadeIn(tween(150)),
                exit = shrinkVertically(tween(160)) + fadeOut(tween(95)),
            ) {
                LibrarySearch(model)
            }
        }
    }
}

@Composable
private fun SearchToggle(model: DesktopModel) {
    val search = model.searching || model.query.isNotEmpty()
    Symbol(
        if (search) Icons.Rounded.Close else Icons.Rounded.Search,
        desktopText(if (search) "nav.cancelSearch" else "nav.search"),
        floating = true,
    ) {
        if (search) model.closeSearch() else model.focusSearch()
    }
}

@Composable
private fun LibrarySearch(model: DesktopModel) {
    val network = model.page == Page.Online
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val submit: () -> Unit = {
            if (network && model.cloudInput.isNotBlank()) model.online(text = model.cloudInput.trim())
        }
        Search(
            if (network) model.cloudInput else model.query,
            model::filter,
            desktopText(if (network) "nav.searchCloud" else "nav.searchLocal"),
            Modifier.weight(1f),
            model,
            submit,
        )
        if (network) Symbol(Icons.AutoMirrored.Rounded.ArrowForward, desktopText("nav.search"), floating = true, action = submit)
    }
}

@Composable
private fun LibraryModes(
    model: DesktopModel,
    modes: List<String>,
    modifier: Modifier = Modifier,
) {
    val page = model.page
    val selected =
        if (page.cloud) {
            if (model.cloudAlbums) 1 else 0
        } else {
            views.indexOf(page)
        }
    SlidingTabs(modes, selected, modifier) { index ->
        if (index != selected) {
            if (page.cloud) {
                model.closeSearch()
                model.cloudHome(index == 1)
            } else {
                model.selectView(views[index])
            }
        }
    }
}

@Composable
private fun LibraryMenu(model: DesktopModel) {
    val frame = LocalFrame.current
    val cloud = model.page.cloud
    key(model.page, model.selection) {
        MoreMenu { close ->
            if (!cloud) {
                MenuAction(desktopText("nav.folder"), Icons.Rounded.CreateNewFolder, close) { chooseFolder(frame, model) }
                if (model.data.roots.isNotEmpty()) {
                    MenuAction(desktopText("nav.refresh"), Icons.Rounded.Refresh, close, model::refresh)
                }
            } else if (model.cloudUser != null) {
                MenuAction(desktopText("nav.refresh"), Icons.Rounded.Refresh, close) {
                    if (model.cloudPage != null && model.page == Page.Online) {
                        model.online(model.cloudCollection, model.cloudQuery)
                    } else {
                        model.cloudHome(model.cloudAlbums)
                    }
                }
                MenuAction(desktopText("nav.cloudAccount"), Icons.Rounded.PersonOutline, close) { model.openSetting(Setting.Account) }
            }
            if (model.active != null) MenuAction(desktopText("table.locate"), Icons.Rounded.MyLocation, close, model::locateSong)
            MenuAction(desktopText("buttons.title"), Icons.Rounded.Widgets, close) { model.navigate(Page.Buttons) }
            MenuAction(desktopText("handoff.title"), Icons.Rounded.Devices, close, model::openHandoff)
            if (!model.options.assistantShortcut) MenuAction(Panel.Assistant.title, Icons.Rounded.AutoAwesome, close) { model.show(Panel.Assistant) }
        }
    }
}
