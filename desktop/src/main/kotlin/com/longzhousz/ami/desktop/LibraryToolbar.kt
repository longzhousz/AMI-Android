package com.longzhousz.ami.desktop

import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.nestedscroll.*
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.*
import kotlin.math.abs

// Follow Android LibraryScrollToolbarState. Only distance actually consumed by the library counts.
@Stable
internal class HeaderScroll(
    density: Density,
) : NestedScrollConnection {
    private val hide = with(density) { 40.dp.toPx() }
    private val reveal = with(density) { 16.dp.toPx() }
    private val fling = with(density) { 1000.dp.toPx() }
    private var distance = 0f
    var visible by mutableStateOf(true)
        private set

    fun show() {
        visible = true
        distance = 0f
    }

    override fun onPostScroll(
        consumed: Offset,
        available: Offset,
        source: NestedScrollSource,
    ): Offset {
        val dy = consumed.y
        if (dy == 0f || source != NestedScrollSource.UserInput) return Offset.Zero
        distance = if ((dy < 0f) == visible) distance + abs(dy) else 0f
        if (distance >= if (visible) hide else reveal) {
            visible = !visible
            distance = 0f
        }
        return Offset.Zero
    }

    override suspend fun onPreFling(available: Velocity): Velocity {
        if (visible && available.y < -fling && distance >= reveal / 2) {
            visible = false
            distance = 0f
        }
        return Velocity.Zero
    }
}

internal val LocalHeader = compositionLocalOf<HeaderScroll?> { null }

@Composable
internal fun ObserveTop(scroll: ScrollableState) {
    val header = LocalHeader.current ?: return
    LaunchedEffect(header, scroll) {
        snapshotFlow { scroll.canScrollBackward }.collect { if (!it) header.show() }
    }
}

@Composable
internal fun rememberHeader(model: DesktopModel): HeaderScroll? {
    val density = LocalDensity.current
    val pinned =
        model.page.destination == Destination.Settings || model.inDetail ||
            model.searching || model.query.isNotBlank() || model.busy || model.cloudBusy
    if (pinned) return null
    return remember(model.page, model.pageRevision, density) { HeaderScroll(density) }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun Modifier.trackHeader(header: HeaderScroll?): Modifier {
    if (header == null) return this
    val band = with(LocalDensity.current) { 18.dp.toPx() }
    val reveal: AwaitPointerEventScope.(PointerEvent) -> Unit = { event ->
        if (event.changes.any { it.position.y <= band }) header.show()
    }
    return nestedScroll(header)
        .onPointerEvent(PointerEventType.Enter, onEvent = reveal)
        .onPointerEvent(PointerEventType.Move, onEvent = reveal)
        .onPreviewKeyEvent {
            if (it.key == Key.Tab) header.show()
            false
        }
}

@Composable
internal fun BoxScope.FloatingHeader(
    model: DesktopModel,
    header: HeaderScroll?,
    measured: (Int) -> Unit,
) {
    val shift = with(LocalDensity.current) { -8.dp.roundToPx() }
    // The bar keeps its measured inset when hidden, so the rows underneath stay still.
    AnimatedVisibility(
        visible = header?.visible != false,
        enter = fadeIn(tween(170)) + slideInVertically(tween(170)) { shift },
        exit = fadeOut(tween(150)) + slideOutVertically(tween(150)) { shift },
    ) {
        LibraryHeader(model, Modifier.onSizeChanged { measured(it.height) })
    }
    Box(Modifier.align(Alignment.TopEnd).padding(end = 16.dp, top = 12.dp)) {
        AssistantShortcut(model)
    }
}
