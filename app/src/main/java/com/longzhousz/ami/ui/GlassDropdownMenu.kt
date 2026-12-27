package com.longzhousz.ami.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import kotlin.math.abs
import kotlin.math.roundToInt

internal enum class GlassMenuKind { Action, Select, Context }

private object MenuWindowOrigin : PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: IntRect,
        windowSize: IntSize,
        layoutDirection: LayoutDirection,
        popupContentSize: IntSize,
    ) = IntOffset.Zero
}

private fun LayoutCoordinates.screenBounds(): IntRect? {
    if (!isAttached) return null
    val position = localToScreen(Offset.Zero)
    if (!position.isSpecified) return null
    return IntRect(IntOffset(position.x.roundToInt(), position.y.roundToInt()), size)
}

/** Coordinates are local to the popup's safe drawing area, including when the trigger lives in a dialog. */
internal data class GlassMenuPlacement(
    val anchor: IntRect,
    val menu: IntRect,
    val above: Boolean,
) {
    fun frame(
        fraction: Float,
        selector: Boolean,
    ): IntRect {
        val progress = fraction.coerceIn(0f, 1f)
        val front = (progress * 1.35f).coerceAtMost(1f)
        val back = if (selector) (1f - (1f - progress) * (1f - progress) * (1f - progress)) else progress * progress

        fun edge(
            from: Int,
            to: Int,
            fraction: Float,
        ) = (from + (to - from) * fraction).roundToInt()
        val top = edge(anchor.top, menu.top, if (above) front else back)
        val bottom = edge(anchor.bottom, menu.bottom, if (above) back else front)
        return IntRect(edge(anchor.left, menu.left, progress), top, edge(anchor.right, menu.right, progress), maxOf(top + 1, bottom))
    }
}

internal fun placeGlassMenu(
    source: IntRect,
    area: IntSize,
    size: IntSize,
    gap: Int,
    rtl: Boolean,
): GlassMenuPlacement {
    val x = (if (rtl) source.right - size.width else source.left).coerceIn(0, (area.width - size.width).coerceAtLeast(0))
    val below = area.height - source.bottom - gap
    val above = source.top - gap
    val flip = below < size.height && above > below
    val y = (if (flip) source.top - size.height - gap else source.bottom + gap).coerceIn(0, (area.height - size.height).coerceAtLeast(0))
    return GlassMenuPlacement(source, IntRect(IntOffset(x, y), size), flip)
}

private val LocalMenuProgress = staticCompositionLocalOf<State<Float>> { mutableFloatStateOf(0f) }

@Composable
internal fun Modifier.glassMenuChevron(): Modifier {
    val progress = LocalMenuProgress.current
    return graphicsLayer { rotationZ = 180f * progress.value.coerceIn(0f, 1f) }
}

private fun contextMenuAnchor(
    bounds: IntRect,
    touch: IntOffset?,
    diameter: Int,
): IntRect {
    val width = minOf(diameter, bounds.width)
    val height = minOf(diameter, bounds.height)
    val center = touch?.plus(bounds.topLeft) ?: bounds.center
    val x = (center.x - width / 2).coerceIn(bounds.left, bounds.right - width)
    val y = (center.y - height / 2).coerceIn(bounds.top, bounds.bottom - height)
    return IntRect(IntOffset(x, y), IntSize(width, height))
}

private fun Modifier.contextPressOrigin(
    kind: GlassMenuKind,
    onDown: (IntOffset) -> Unit,
): Modifier {
    if (kind != GlassMenuKind.Context) return this
    return pointerInput(Unit) {
        awaitEachGesture {
            val touch = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial).position
            onDown(IntOffset(touch.x.roundToInt(), touch.y.roundToInt()))
        }
    }
}

private fun Modifier.triggerFade(
    kind: GlassMenuKind,
    progress: State<Float>,
): Modifier {
    if (kind == GlassMenuKind.Context) return this
    return graphicsLayer {
        val p = progress.value.coerceIn(0f, 1f)
        alpha = if (kind == GlassMenuKind.Select) 1f - .7f * (1f - abs(2f * p - 1f)) else (1f - p * 3f).coerceAtLeast(0f)
    }
}

/** A keyboard can arrive halfway through a touch reveal. Show its focused row immediately. */
@Composable
private fun menuProgress(
    expanded: Boolean,
    keyboard: Boolean,
    measured: Boolean,
): State<Float> {
    val motion = LocalAmiMotion.current
    val progress = remember { Animatable(0f, visibilityThreshold = .01f) }
    LaunchedEffect(expanded, keyboard, motion, measured) {
        val target = if (expanded) 1f else 0f
        val duration = if (expanded) motion.millis(360, 250) else motion.millis(280, 200)
        if (duration == 0 || (expanded && keyboard)) {
            progress.snapTo(target)
        } else if (measured && progress.value != target) {
            // A critically damped step reaches 99% at t = 6.64 / sqrt(stiffness).
            val frequency = 6640f / duration
            progress.animateTo(target, spring(dampingRatio = 1f, stiffness = frequency * frequency))
        }
    }
    return progress.asState()
}

@Composable
internal fun GlassDropdownMenu(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    kind: GlassMenuKind = GlassMenuKind.Action,
    onReopen: (() -> Unit)? = null,
    trigger: @Composable () -> Unit,
    content: @Composable () -> Unit,
) {
    val input = LocalInputModeManager.current
    val parentWindow = LocalWindowInfo.current
    var keyboardFocus by remember { mutableStateOf(false) }
    val measured = remember { mutableStateOf(false) }
    val progress = menuProgress(expanded, expanded && (keyboardFocus || input.inputMode == InputMode.Keyboard), measured.value)
    val hasSurface by remember(progress) { derivedStateOf { progress.value > 0f } }
    val visible = expanded || hasSurface
    var anchor by remember(visible) { mutableStateOf<IntRect?>(null) }
    val anchorFocus = remember { FocusRequester() }
    var contextTouch by remember { mutableStateOf<IntOffset?>(null) }
    val locate = if (visible) Modifier.onGloballyPositioned { anchor = it.screenBounds() } else Modifier
    val dismiss = { if (expanded) onDismissRequest() }
    LaunchedEffect(expanded) {
        if (expanded) keyboardFocus = input.inputMode == InputMode.Keyboard
    }
    Box(
        Modifier
            .focusRequester(anchorFocus)
            .then(locate)
            .contextPressOrigin(kind) { contextTouch = it }
            .then(if (visible) Modifier.triggerFade(kind, progress) else Modifier),
    ) { CompositionLocalProvider(LocalMenuProgress provides progress) { trigger() } }
    if (visible) {
        val bounds = anchor ?: return
        val source =
            if (kind == GlassMenuKind.Context) {
                val point = if (input.inputMode == InputMode.Keyboard) null else contextTouch
                val diameter = with(LocalDensity.current) { 44.dp.roundToPx() }
                contextMenuAnchor(bounds, point, diameter)
            } else {
                bounds
            }
        val direction = LocalLayoutDirection.current
        Popup(
            popupPositionProvider = MenuWindowOrigin,
            onDismissRequest = dismiss,
            properties = PopupProperties(focusable = true, usePlatformDefaultWidth = false),
        ) {
            CompositionLocalProvider(LocalLayoutDirection provides direction) {
                MenuWindow(source, expanded, progress, kind, dismiss, onReopen, { keyboardFocus = true }, modifier, measured, content)
            }
        }
    } else if (keyboardFocus) {
        LaunchedEffect(anchorFocus) {
            // Let Android return the window token first. A successor dialog owns its own focus.
            withFrameNanos { }
            if (parentWindow.isWindowFocused) anchorFocus.requestFocus()
            keyboardFocus = false
        }
    }
}

@Composable
private fun MenuWindow(
    source: IntRect,
    expanded: Boolean,
    progress: State<Float>,
    kind: GlassMenuKind,
    dismiss: () -> Unit,
    reopen: (() -> Unit)?,
    onKeyboardInput: () -> Unit,
    modifier: Modifier,
    measured: MutableState<Boolean>,
    content: @Composable () -> Unit,
) {
    val safe = WindowInsets.safeDrawing.union(WindowInsets.ime)
    var origin by remember { mutableStateOf<IntOffset?>(null) }
    var menuSize by remember { mutableStateOf(IntSize.Zero) }
    val latestDismiss by rememberUpdatedState(dismiss)
    val latestReopen by rememberUpdatedState(reopen)
    Box(Modifier.fillMaxSize()) {
        Spacer(
            Modifier.matchParentSize().pointerInput(expanded) {
                detectTapGestures { if (expanded) latestDismiss() }
            },
        )
        BoxWithConstraints(
            Modifier
                .fillMaxSize()
                .windowInsetsPadding(safe)
                .padding(8.dp)
                .onGloballyPositioned { origin = it.screenBounds()?.topLeft },
            contentAlignment = AbsoluteAlignment.TopLeft,
        ) {
            val offset = origin ?: return@BoxWithConstraints
            val anchor = source.translate(-offset)
            val gap = if (kind == GlassMenuKind.Select) 12.dp else 4.dp
            val density = LocalDensity.current
            val available = IntSize(constraints.maxWidth, constraints.maxHeight)
            val gapPx = with(density) { gap.roundToPx() }
            val placement = placeGlassMenu(anchor, available, menuSize, gapPx, LocalLayoutDirection.current == LayoutDirection.Rtl)
            val room = maxOf(available.height - anchor.bottom, anchor.top) - gapPx
            val maxMenuHeight = with(density) { room.coerceIn(minOf(96.dp.roundToPx(), available.height), available.height).toDp() }
            if (menuSize != IntSize.Zero) {
                // Attaching a Popup and locating its safe area may take several Android frames.
                // Keep the trigger visible until the glass can actually draw its first frame.
                DisposableEffect(measured) {
                    measured.value = true
                    onDispose { measured.value = false }
                }
                MenuGlass(placement, progress, kind)
            }
            MenuItems(placement, progress, kind, expanded, dismiss, onKeyboardInput, modifier, maxMenuHeight, { menuSize = it }, content)
            if (!expanded) {
                // The window survives its exit. Only the original trigger can reverse that exit.
                Spacer(
                    Modifier.matchParentSize().pointerInput(anchor) {
                        detectTapGestures { if (anchor.contains(IntOffset(it.x.roundToInt(), it.y.roundToInt()))) latestReopen?.invoke() }
                    },
                )
            }
        }
    }
}

@Composable
private fun MenuGlass(
    placement: GlassMenuPlacement,
    progress: State<Float>,
    kind: GlassMenuKind,
) {
    val shape = RoundedCornerShape(24.dp)
    if (kind == GlassMenuKind.Select) {
        WindowGlassPanel(RoundedCornerShape(0.dp), Modifier.menuNeck(placement, progress)) { Box(it) }
    }
    WindowGlassPanel(
        shape,
        Modifier.layout { measurable, constraints ->
            val frame = placement.frame(progress.value, kind == GlassMenuKind.Select)
            val body = measurable.measure(Constraints.fixed(frame.width.coerceAtLeast(1), frame.height.coerceAtLeast(1)))
            layout(constraints.maxWidth, constraints.maxHeight) { body.place(frame.left, frame.top) }
        },
    ) { Box(it.testTag("glass-menu-panel")) }
}

/** A short bridge of the same sampled material narrows to a thread as the selector list separates. */
private fun Modifier.menuNeck(
    placement: GlassMenuPlacement,
    progress: State<Float>,
): Modifier =
    layout { measurable, constraints ->
        val frame = placement.frame(progress.value, true)
        val anchorEdge = if (placement.above) placement.anchor.top else placement.anchor.bottom
        val faceEdge = if (placement.above) frame.bottom else frame.top
        val h = if (placement.above) anchorEdge - faceEdge else faceEdge - anchorEdge
        val width = minOf(placement.anchor.width, frame.width, 56.dp.roundToPx()).coerceAtLeast(1)
        val center =
            placement.anchor.center.x
                .coerceIn(frame.left + width / 2, frame.right - (width - width / 2))
        val bridge = measurable.measure(Constraints.fixed(width, h.coerceAtLeast(1)))
        layout(constraints.maxWidth, constraints.maxHeight) {
            if (h > 0 && progress.value < .91f) bridge.place(center - width / 2, minOf(anchorEdge, faceEdge))
        }
    }.drawWithContent {
        val inset = size.width * .69f * progress.value
        val w = size.width
        val h = size.height
        val path =
            Path().apply {
                moveTo(0f, 0f)
                lineTo(w, 0f)
                cubicTo(w - inset, h * .35f, w - inset, h * .65f, w, h)
                lineTo(0f, h)
                cubicTo(inset, h * .65f, inset, h * .35f, 0f, 0f)
                close()
            }
        clipPath(path) { this@drawWithContent.drawContent() }
    }

private fun Modifier.revealMenuSurface(
    placement: GlassMenuPlacement,
    kind: GlassMenuKind,
    progress: State<Float>,
    rowVisibleAt: (Int) -> Boolean,
): Modifier {
    val selector = kind == GlassMenuKind.Select
    return drawWithContent {
        val body = placement.frame(progress.value, selector).translate(-placement.menu.topLeft)
        val radius = CornerRadius(24.dp.toPx())
        val path =
            Path().apply {
                addRoundRect(RoundRect(body.left.toFloat(), body.top.toFloat(), body.right.toFloat(), body.bottom.toFloat(), radius))
            }
        clipPath(path) { this@drawWithContent.drawContent() }
    }.pointerInput(placement, kind) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            val point = IntOffset(down.position.x.roundToInt(), down.position.y.roundToInt()) + placement.menu.topLeft
            // This layout occupies the final bounds. True outside taps reach the backdrop.
            if (!placement.frame(progress.value, selector).contains(point) || !rowVisibleAt(down.position.y.roundToInt())) {
                down.consume()
                do {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    event.changes.forEach { it.consume() }
                } while (event.changes.any { it.pressed })
            }
        }
    }
}

@Composable
private fun MenuItems(
    placement: GlassMenuPlacement,
    progress: State<Float>,
    kind: GlassMenuKind,
    expanded: Boolean,
    dismiss: () -> Unit,
    onKeyboardInput: () -> Unit,
    modifier: Modifier,
    maxHeight: Dp,
    measured: (IntSize) -> Unit,
    content: @Composable () -> Unit,
) {
    val focus = LocalFocusManager.current
    val first = remember { FocusRequester() }
    val input = LocalInputModeManager.current
    LaunchedEffect(expanded) {
        if (expanded && input.inputMode == InputMode.Keyboard) first.requestFocus()
    }
    val scroll = rememberScrollState()
    // Store the measured rows, including variable-height / wrapped labels, in content coordinates.
    val rowsByY = remember { mutableListOf<IntRange>() }
    val padding = with(LocalDensity.current) { 8.dp.roundToPx() }
    CompositionLocalProvider(LocalInsideGlass provides true) {
        ReadableGlassContent {
            Layout(
                content = content,
                modifier =
                    Modifier
                        .absoluteOffset { placement.menu.topLeft }
                        .then(modifier)
                        .onSizeChanged(measured)
                        .width(IntrinsicSize.Max)
                        .heightIn(max = maxHeight)
                        .revealMenuSurface(placement, kind, progress) { y ->
                            val row = rowsByY.firstOrNull { (y + scroll.value - padding) in it }
                            if (row == null) {
                                false
                            } else {
                                val center = (row.first + row.last + 1) / 2 + padding - scroll.value
                                menuRowOpacity(progress.value, center, placement) >= .5f
                            }
                        }.then(if (expanded) Modifier else Modifier.clearAndSetSemantics {})
                        .onPreviewKeyEvent { event ->
                            if (!expanded) return@onPreviewKeyEvent true
                            if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                            onKeyboardInput()
                            when (event.key) {
                                Key.Escape -> {
                                    dismiss()
                                    true
                                }

                                Key.DirectionDown -> {
                                    focus.moveFocus(FocusDirection.Next)
                                }

                                Key.DirectionUp -> {
                                    focus.moveFocus(FocusDirection.Previous)
                                }

                                Key.MoveHome, Key.MoveEnd -> {
                                    focus.clearFocus()
                                    focus.moveFocus(if (event.key == Key.MoveHome) FocusDirection.Next else FocusDirection.Previous)
                                }

                                else -> {
                                    false
                                }
                            }
                        }.focusRequester(first)
                        .focusGroup()
                        .verticalScroll(scroll)
                        .padding(vertical = 8.dp),
            ) { measurables, limits ->
                val rows = measurables.map { it.measure(limits.copy(minHeight = 0)) }
                val width = limits.constrainWidth(rows.maxOfOrNull { it.width } ?: 0)
                val height = limits.constrainHeight(rows.sumOf { it.height })
                layout(width, height) {
                    var y = 0
                    rowsByY.clear()
                    for (row in rows) {
                        rowsByY.add(y until y + row.height)
                        val center = y + row.height / 2 + padding
                        row.placeRelativeWithLayer(0, y) {
                            val reveal = menuRowOpacity(progress.value, center - scroll.value, placement)
                            alpha = reveal
                            translationY = (1f - reveal) * 6.dp.toPx() * (if (placement.above) 1f else -1f)
                        }
                        y += row.height
                    }
                }
            }
        }
    }
}

private fun menuRowOpacity(
    progress: Float,
    center: Int,
    placement: GlassMenuPlacement,
): Float {
    if (progress >= 1f) return 1f
    val position = (center.toFloat() / placement.menu.height.coerceAtLeast(1)).coerceIn(0f, 1f)
    return menuRowReveal(progress, if (placement.above) 1f - position else position)
}

/** The same distance from the trigger chooses the row's phase when opening, closing or reversing. */
internal fun menuRowReveal(
    progress: Float,
    distance: Float,
): Float = ((progress - .14f - .46f * distance.coerceIn(0f, 1f)) / .40f).coerceIn(0f, 1f)
