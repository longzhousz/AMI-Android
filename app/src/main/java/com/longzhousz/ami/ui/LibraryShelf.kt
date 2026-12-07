package com.longzhousz.ami.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridItemScope
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.longzhousz.ami.core.OnlineAlbumOrder
import com.longzhousz.ami.core.experience.ExperienceSurfaceRole
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable internal fun LibraryNavigationRefresh(
    request: Int,
    grid: LazyGridState,
    list: LazyListState? = null,
    active: Boolean = true,
    onRefresh: () -> Unit,
) {
    // A detail or another tab can dispose the shelf before the next refresh arrives.
    var appliedRequest by rememberSaveable { mutableIntStateOf(0) }
    LaunchedEffect(request, active) {
        if (active && appliedRequest != request) {
            // Either layout may still be unmeasured, so neither reset can wait for layout.
            grid.requestScrollToItem(0)
            list?.requestScrollToItem(0)
            appliedRequest = request
            onRefresh()
        }
    }
}

@Composable internal fun KeepLibraryAtTop(
    firstKey: String?,
    atTop: () -> Boolean,
    scrollToTop: () -> Unit,
) {
    var previousFirstKey by remember { mutableStateOf(firstKey) }
    if (firstKey != previousFirstKey) {
        SideEffect {
            // While at the start, show the new first card instead of following the previous card's key.
            if (atTop()) scrollToTop()
            previousFirstKey = firstKey
        }
    }
}

@Composable internal fun LibraryShelfGrid(
    state: LazyGridState,
    firstKey: String?,
    contentTop: Dp,
    bottomInset: Dp,
    modifier: Modifier = Modifier,
    columns: GridCells = GridCells.Adaptive(145.dp),
    content: LazyGridScope.() -> Unit,
) {
    KeepLibraryAtTop(firstKey, { state.firstVisibleItemIndex == 0 && state.firstVisibleItemScrollOffset == 0 }) { state.requestScrollToItem(0) }
    LazyVerticalGrid(
        columns = columns,
        state = state,
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 24.dp, end = 24.dp, top = contentTop, bottom = bottomInset),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
        content = content,
    )
}

@Composable internal fun LazyGridItemScope.LibraryShelfCard(
    title: String,
    subtitle: String,
    cover: String?,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    coverModifier: Modifier = Modifier,
    maxCardWidth: Dp = Dp.Unspecified,
) {
    val width =
        if (maxCardWidth == Dp.Unspecified) {
            Modifier
        } else {
            Modifier.fillMaxWidth().wrapContentWidth().widthIn(max = maxCardWidth)
        }
    Column(
        Modifier
            .animateItem(fadeInSpec = null, fadeOutSpec = null, placementSpec = spring(stiffness = 320f))
            .then(width)
            .then(modifier)
            .clickable(enabled = enabled, onClick = onClick),
    ) {
        Cover(cover, title, Modifier.fillMaxWidth().aspectRatio(1f).then(coverModifier))
        Column(
            Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surfaceContainerLow, RoundedCornerShape(bottomStart = 18.dp, bottomEnd = 18.dp))
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

private data class LibraryCollectionScene<T>(
    val collection: T?,
    val visit: Int,
    val key: String,
)

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
internal fun <T> LibraryCollectionTransition(
    collection: T?,
    collectionKey: String?,
    visit: Int,
    accountSession: Long? = null,
    content: @Composable SharedTransitionScope.(T?, Int, Boolean, AnimatedVisibilityScope) -> Unit,
) {
    val target = LibraryCollectionScene(collection, visit, collectionKey?.let { "$it:$visit" } ?: "shelf")
    key(accountSession) {
        SharedTransitionLayout(Modifier.fillMaxSize()) {
            val shelfTransition = remember { fadeIn(tween(200, 80)) togetherWith fadeOut(tween(140)) }
            val detailTransition = remember { fadeIn(tween(200, 80)) togetherWith fadeOut(tween(140)) }
            // Independent transforms keep the active scene above the outgoing scene during a reversal.
            SideEffect {
                shelfTransition.targetContentZIndex = if (collection == null) 1f else 0f
                detailTransition.targetContentZIndex = if (collection != null) 1f else 0f
            }
            AnimatedContent(
                target,
                Modifier.fillMaxSize(),
                contentKey = { it.key },
                transitionSpec = { if (targetState.collection == null) shelfTransition else detailTransition },
                label = "library-collection-transition",
            ) { scene ->
                content(scene.collection, scene.visit, scene.key == target.key, this)
            }
        }
    }
}

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
internal fun SharedTransitionScope.libraryCoverTransition(
    key: String,
    visibility: AnimatedVisibilityScope,
): Modifier =
    Modifier.sharedElement(
        rememberSharedContentState(key),
        animatedVisibilityScope = visibility,
        boundsTransform = { _, _ -> spring(dampingRatio = .9f, stiffness = 320f) },
    )

internal val LocalLibrarySortMenu = staticCompositionLocalOf<MutableState<Boolean>?> { null }

@Composable internal fun LibrarySourceSwitch(
    local: Boolean,
    onLocal: () -> Unit,
    onCloud: () -> Unit,
    showLocal: Boolean = true,
    albumOrder: OnlineAlbumOrder? = null,
    onAlbumOrder: (OnlineAlbumOrder) -> Unit = {},
) {
    val sourceIndex = if (local || !showLocal) 0 else 1
    LibrarySegmentRow(if (showLocal) 2 else 1, sourceIndex, { index -> if (showLocal && index == 0) onLocal() else onCloud() }) { keyboard ->
        if (showLocal) LibrarySegment("本地", local, "library-source-local", onLocal, Modifier.weight(1f).then(keyboard(0)))
        Box(Modifier.weight(1f)) {
            val sortMenu = LocalLibrarySortMenu.current ?: remember { mutableStateOf(false) }
            var menu by sortMenu
            val canSortAlbums = !local && albumOrder != null
            LibrarySegment(
                "网易云",
                !local,
                "library-source-cloud",
                onCloud,
                Modifier.fillMaxWidth().then(keyboard(if (showLocal) 1 else 0)),
                onLongClick = if (canSortAlbums) ({ menu = true }) else null,
            )
            if (canSortAlbums) {
                DisposableEffect(sortMenu) { onDispose { sortMenu.value = false } }
                GlassDropdownMenu(menu, { menu = false }) {
                    OnlineAlbumOrder.entries.forEach { order ->
                        DropdownMenuItem(
                            { Text(order.label) },
                            {
                                menu = false
                                onAlbumOrder(order)
                            },
                            modifier = Modifier.semantics { selected = albumOrder == order },
                            trailingIcon = { if (albumOrder == order) Icon(Icons.Rounded.Check, null, tint = MaterialTheme.colorScheme.onSurface) },
                        )
                    }
                }
            }
        }
    }
}

@Composable internal fun LibrarySegments(
    labels: List<String>,
    selected: Int,
    tags: List<String>,
    onSelect: (Int) -> Unit,
) {
    LibrarySegments(labels, selected, tags, scrollable = false, onSelect)
}

@Composable internal fun LibrarySegments(
    labels: List<String>,
    selected: Int,
    tags: List<String>,
    scrollable: Boolean,
    onSelect: (Int) -> Unit,
) {
    LibrarySegmentRow(labels.size, selected, onSelect, scrollable) { keyboard ->
        labels.forEachIndexed { index, label ->
            val active = selected == index
            val bringIntoView =
                if (scrollable) {
                    val requester = remember { BringIntoViewRequester() }
                    if (active) LaunchedEffect(requester) { requester.bringIntoView() }
                    Modifier.bringIntoViewRequester(requester)
                } else {
                    Modifier
                }
            LibrarySegment(label, active, tags[index], { onSelect(index) }, Modifier.weight(1f).then(bringIntoView).then(keyboard(index)))
        }
    }
}

@Composable private fun LibrarySegmentRow(
    count: Int,
    selected: Int,
    onSelect: (Int) -> Unit,
    scrollable: Boolean = false,
    content: @Composable RowScope.((Int) -> Modifier) -> Unit,
) {
    if (count == 0) return
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    var drag by remember(count, rtl) { mutableStateOf<Float?>(null) }
    var pressed by remember(count, rtl) { mutableStateOf<Int?>(null) }
    val select by rememberUpdatedState(onSelect)
    val position by animateFloatAsState(drag ?: (pressed ?: selected).toFloat(), if (drag == null) spring(stiffness = 480f) else snap(), label = "segment-lens")
    val held = drag != null || pressed != null
    val touching by animateFloatAsState(if (held) 1f else 0f, tween(120), label = "segment-lens-touch")
    val moving = held || touching > .001f || abs(position - selected) > .001f
    val requests = remember(count) { List(count) { FocusRequester() } }
    val labels = if (moving) rememberGlassLayer() else null
    val selectionColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = .78f)
    val scrolling = if (scrollable) Modifier.clip(CircleShape).horizontalScroll(rememberScrollState()) else Modifier
    val track =
        if (LocalInsideGlass.current) {
            Modifier.background(MaterialTheme.colorScheme.surfaceContainerHigh, CircleShape)
        } else {
            Modifier.liquidGlass(CircleShape, ExperienceSurfaceRole.Group)
        }
    val gestures =
        if (scrollable) {
            Modifier
        } else {
            Modifier.segmentGestures(count, rtl, { pressed = it }, { drag = it }) {
                drag?.roundToInt()?.let(select)
                drag = null
            }
        }
    Box(scrolling) {
        Row(
            (labels?.capture(Modifier) ?: Modifier)
                .then(track)
                .padding(horizontal = 4.dp)
                .width(IntrinsicSize.Max)
                .then(if (moving) Modifier else Modifier.segmentHighlight(count, selected, rtl, selectionColor))
                .selectableGroup()
                .then(gestures),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            content { index -> Modifier.segmentKeyboard(index, rtl, requests, select) }
        }
        // Repaint the covered pixels from the one real row, including its labels, at the lens's sample coordinates.
        if (labels != null) {
            CompositionLocalProvider(LocalInsideGlass provides false) {
                Box(
                    Modifier
                        .matchParentSize()
                        .padding(4.dp)
                        .layout { measurable, constraints ->
                            val slot = constraints.maxWidth.toFloat() / count
                            val lens = measurable.measure(Constraints.fixed(slot.roundToInt(), constraints.maxHeight))
                            layout(constraints.maxWidth, constraints.maxHeight) { lens.placeRelative((slot * position).roundToInt(), 0) }
                        }.liquidGlass(CircleShape, ExperienceSurfaceRole.Floating, backdrop = labels, material = GlassMaterial.TextLens, lensMotion = {
                            maxOf(touching, abs(position - selected) * 2f).coerceIn(0f, 1f)
                        })
                        .border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = .35f), CircleShape),
                )
            }
        }
    }
}

private fun Modifier.segmentGestures(
    count: Int,
    rtl: Boolean,
    onPress: (Int?) -> Unit,
    onDrag: (Float?) -> Unit,
    onRelease: () -> Unit,
): Modifier =
    pointerInput(count, rtl) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            val column = (down.position.x / size.width.coerceAtLeast(1) * count).toInt().coerceIn(0, count - 1)
            onPress(if (rtl) count - 1 - column else column)
            try {
                do {
                    val change = awaitPointerEvent(PointerEventPass.Final).changes.firstOrNull { it.id == down.id }
                } while (change != null && change.pressed && !(change.position != change.previousPosition && change.isConsumed))
            } finally {
                onPress(null)
            }
        }
    }.pointerInput(count, rtl) {
        if (count < 2) return@pointerInput

        fun segmentAt(x: Float): Float {
            val fraction = x / size.width.coerceAtLeast(1)
            return ((if (rtl) 1f - fraction else fraction) * count - .5f).coerceIn(0f, (count - 1).toFloat())
        }
        detectHorizontalDragGestures(
            onDragStart = { onDrag(segmentAt(it.x)) },
            onHorizontalDrag = { change, _ ->
                change.consume()
                onDrag(segmentAt(change.position.x))
            },
            onDragCancel = { onDrag(null) },
            onDragEnd = onRelease,
        )
    }

private fun Modifier.segmentKeyboard(
    index: Int,
    rtl: Boolean,
    requests: List<FocusRequester>,
    onSelect: (Int) -> Unit,
): Modifier =
    focusRequester(requests[index]).onPreviewKeyEvent { event ->
        val count = requests.size
        if (event.type != KeyEventType.KeyDown || count < 2) return@onPreviewKeyEvent false
        val step = if (rtl) -1 else 1
        val next =
            when (event.key) {
                Key.DirectionRight -> (index + step + count) % count
                Key.DirectionLeft -> (index - step + count) % count
                Key.MoveHome -> 0
                Key.MoveEnd -> count - 1
                else -> return@onPreviewKeyEvent false
            }
        requests[next].requestFocus()
        onSelect(next)
        true
    }

private fun Modifier.segmentHighlight(
    count: Int,
    selected: Int,
    rtl: Boolean,
    color: Color,
): Modifier =
    drawBehind {
        val slot = size.width / count
        val inset = 4.dp.toPx()
        val pillHeight = (size.height - 2f * inset).coerceAtLeast(0f)
        val column = if (rtl) count - 1 - selected else selected
        drawRoundRect(color, Offset(slot * column, inset), Size(slot, pillHeight), CornerRadius(pillHeight / 2f))
    }

@Composable private fun LibrarySegment(
    label: String,
    active: Boolean,
    tag: String,
    onClick: () -> Unit,
    modifier: Modifier,
    onLongClick: (() -> Unit)? = null,
) {
    val input =
        if (onLongClick == null) {
            Modifier.selectable(selected = active, role = Role.Tab, onClick = onClick)
        } else {
            Modifier
                .combinedClickable(role = Role.Tab, onClick = onClick, onLongClick = onLongClick, onLongClickLabel = "专辑排列顺序")
                .semantics { selected = active }
        }
    Box(
        modifier
            .heightIn(min = 48.dp)
            .clip(CircleShape)
            .then(input)
            .testTag(tag)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            color = if (active) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
