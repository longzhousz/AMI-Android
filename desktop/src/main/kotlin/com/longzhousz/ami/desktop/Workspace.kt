package com.longzhousz.ami.desktop

import androidx.compose.animation.*
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex

@Composable
internal fun Modifier.panelSurface(shape: Shape = MaterialTheme.shapes.medium) = clip(shape).background(panel).border(1.dp, edge, shape)

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun Tip(
    label: String,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    TooltipArea(
        tooltip = {
            Surface(shape = RoundedCornerShape(9.dp), elevation = 5.dp, color = raisedPanel) {
                Text(label, Modifier.padding(horizontal = 10.dp, vertical = 6.dp), fontSize = 12.sp, color = foreground)
            }
        },
        delayMillis = 600,
        modifier = modifier,
        content = content,
    )
}

@Composable
internal fun Symbol(
    icon: ImageVector,
    label: String,
    selected: Boolean = false,
    modifier: Modifier = Modifier,
    floating: Boolean = false,
    action: () -> Unit,
) {
    val source = remember { MutableInteractionSource() }
    Tip(label) {
        IconButton(
            onClick = action,
            modifier =
                modifier
                    .size(48.dp)
                    .pointerHoverIcon(PointerIcon.Hand)
                    .buttonFeedback(source, symbol = true)
                    .then(if (floating) Modifier.floatingGlass(finish = GlassFinish.Floating) else Modifier)
                    .focusRing(source),
            interactionSource = source,
        ) {
            Box(
                Modifier.size(36.dp).background(if (selected) accent else Color.Transparent, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(icon, label, Modifier.size(24.dp), tint = if (selected) ink else foreground)
            }
        }
    }
}

@Composable
internal fun Label(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = foreground,
    bold: Boolean = false,
) {
    Text(text, modifier, color, style = if (bold) MaterialTheme.typography.subtitle2 else MaterialTheme.typography.body2, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

@Composable
internal fun Hint(
    text: String,
    modifier: Modifier = Modifier,
) {
    Text(text, modifier, color = subtle, style = MaterialTheme.typography.caption)
}

@Composable
internal fun Action(
    text: String,
    icon: ImageVector,
    primary: Boolean = false,
    onClick: () -> Unit,
) {
    val source = remember { MutableInteractionSource() }
    val fill = if (primary) accent else Color.Transparent
    val color = if (primary) LocalTones.current.inverse else foreground
    Row(
        Modifier
            .heightIn(min = 48.dp)
            .pointerHoverIcon(PointerIcon.Hand)
            .buttonFeedback(source)
            .then(if (primary) Modifier.background(fill, CircleShape) else Modifier.floatingGlass(finish = GlassFinish.Floating))
            .clip(CircleShape)
            .focusRing(source, inverse = primary)
            .clickable(source, LocalIndication.current, role = androidx.compose.ui.semantics.Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, Modifier.size(20.dp), tint = color)
        Text(text, color = color, style = MaterialTheme.typography.button)
    }
}

@Composable
internal fun Workspace(
    model: DesktopModel,
) {
    val currentPanel = model.panel
    val focus = LocalFocusManager.current
    val panelFocus = remember(currentPanel) { currentPanel?.let { PanelFocus() } }
    BoxWithConstraints(
        Modifier.fillMaxSize().onPreviewKeyEvent { panelFocus?.tab(it, focus) == true },
    ) {
        val sideBySide = maxWidth >= 1120.dp
        val covered = !sideBySide && currentPanel != null
        val content = rememberPanelReturn(model, covered)
        val overlay = panelFocus.takeIf { covered && model.handoff == null && model.dialog == null }
        val density = LocalDensity.current
        var dockPixels by remember { mutableIntStateOf(0) }
        val dock = if (model.active == null) 0.dp else with(density) { dockPixels.toDp() }
        LaunchedEffect(model.immersive, model.handoff, model.dialog) {
            if (overlay == null && !model.searchRequested) focus.clearFocus()
        }
        Row(Modifier.fillMaxSize().focusRequester(content).focusGroup()) {
            Box(Modifier.weight(1f).fillMaxHeight()) {
                CompositionLocalProvider(LocalBottomSpace provides dock) {
                    Browser(model) { dockPixels = it }
                }
                androidx.compose.animation.AnimatedVisibility(
                    model.immersive,
                    enter = fadeIn(tween(200)) + slideInVertically(tween(330)) { it / 7 },
                    exit = fadeOut(tween(140)) + slideOutVertically(tween(210)) { it / 8 },
                ) {
                    Studio(model)
                }
            }
            if (sideBySide) PanelSlot(model, currentPanel, Modifier.padding(end = 12.dp, top = 12.dp, bottom = 12.dp))
        }
        if (!sideBySide) {
            AnimatedVisibility(currentPanel != null, enter = fadeIn(tween(155)), exit = fadeOut(tween(130))) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(.38f))
                        .pointerInput(model) { detectTapGestures { model.show(null) } },
                )
            }
            Box(Modifier.align(Alignment.CenterEnd).padding(12.dp)) {
                PanelSlot(model, currentPanel, Modifier, floating = true, overlay = overlay)
            }
        }
        if (model.busy || model.cloudBusy) LinearProgressIndicator(Modifier.align(Alignment.TopCenter).fillMaxWidth(.42f).height(2.dp))
        val progress by model.scanProgress.collectAsState()
        PlayerNotices(
            model.currentNotice,
            progress,
            model::cancelScan,
            model::dismissNotice,
            Modifier.align(Alignment.BottomCenter).padding(bottom = if (covered || model.immersive) 16.dp else dock + 8.dp),
        )
        model.handoff?.let { HandoffDialog(model, it) }
        model.dialog?.let { request ->
            LibraryDialog(
                request.title,
                desktopText("dialog.confirm"),
                accept = {
                    model.dialog = null
                    request.confirm()
                },
                close = { model.dialog = null },
            ) {
                Text(request.description, Modifier.verticalScroll(rememberScrollState()), style = MaterialTheme.typography.body1)
            }
        }
    }
}

@Composable
private fun PanelSlot(
    model: DesktopModel,
    current: Panel?,
    modifier: Modifier,
    floating: Boolean = false,
    overlay: PanelFocus? = null,
) {
    AnimatedContent(
        current,
        modifier = Modifier.fillMaxHeight(),
        transitionSpec = { panelTransition(floating) },
        contentAlignment = Alignment.CenterEnd,
    ) { target ->
        if (target != null) {
            val active = current == target
            // Keep one opaque surface behind the text, including while switching panels.
            val contentAlpha =
                transition.animateFloat(transitionSpec = {
                    if (targetState == EnterExitState.Visible) tween(70, delayMillis = 32) else tween(55)
                }, label = "panel-ink") { if (it == EnterExitState.Visible) 1f else 0f }
            val surface =
                modifier
                    .width(if (target == Panel.Lyrics) 372.dp else 412.dp)
                    .fillMaxHeight()
                    .panelSurface()
                    .graphicsLayer { alpha = contentAlpha.value }
                    .pointerInput(model, target) {
                        awaitPointerEventScope {
                            while (true) {
                                val event = awaitPointerEvent(PointerEventPass.Initial)
                                if (model.panel != target) event.changes.forEach { it.consume() }
                            }
                        }
                    }.then(if (active) Modifier else Modifier.clearAndSetSemantics {}.onPreviewKeyEvent { true })
            PanelBody(model, target, surface, overlay.takeIf { active })
        }
    }
}

private fun AnimatedContentTransitionScope<Panel?>.panelTransition(floating: Boolean): ContentTransform {
    if (!floating) {
        return (fadeIn(tween(115)) + slideInHorizontally { it / 6 }) togetherWith fadeOut(tween(90, delayMillis = 52)) using SizeTransform { _, _ -> tween(225) }
    }
    // A floating panel never displaces the library. Keep the whole rounded contour visible while it rises.
    if (initialState != null && targetState != null) {
        return fadeIn(tween(68)) togetherWith fadeOut(tween(70, delayMillis = 60)) using null
    }
    val origin = TransformOrigin(.88f, if ((targetState ?: initialState) == Panel.Assistant) .06f else .94f)
    val enter = scaleIn(spring(.76f, 500f), .91f, origin) + fadeIn(tween(58))
    val exit = scaleOut(tween(130), .94f, origin) + fadeOut(tween(75, delayMillis = 55))
    return enter togetherWith exit using null
}

// Keep the library's scroll, search and drill-down in place without painting it or
// receiving mouse events behind the full player.
@Composable
private fun Browser(
    model: DesktopModel,
    measurePlayer: (Int) -> Unit,
) {
    val fade = animateFloatAsState(if (model.immersive) 0f else 1f, tween(150))
    val history = rememberSaveableStateHolder()
    val page = model.page
    val density = LocalDensity.current
    var headerPixels by remember { mutableIntStateOf(0) }
    val header = rememberHeader(model)
    val library = page.destination != Destination.Settings
    val top = if (library) with(density) { headerPixels.toDp() } + 16.dp else 0.dp
    BoxWithConstraints(
        Modifier.fillMaxSize().trackHeader(header).layout { measurable, constraints ->
            val child = measurable.measure(constraints)
            layout(child.width, child.height) {
                if (fade.value > 0f) child.placeWithLayer(0, 0) { alpha = fade.value }
            }
        },
    ) {
        val compact = maxWidth < 900.dp || maxHeight < 480.dp || density.fontScale > 1.45f
        Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
            MainRail(model, compact, Modifier.zIndex(1f).padding(start = 12.dp))
            Box(Modifier.weight(1f).fillMaxHeight()) {
                CompositionLocalProvider(LocalTopSpace provides top, LocalHeader provides header, LocalBrowserWidth provides this@BoxWithConstraints.maxWidth) {
                    history.SaveableStateProvider(page.name) {
                        key(model.pageRevision) {
                            PageSurface(model, page)
                        }
                    }
                }
                if (library) FloatingHeader(model, header) { headerPixels = it }
                if (model.active != null) {
                    PlayerStrip(
                        model,
                        Modifier
                            .align(Alignment.BottomCenter)
                            .onSizeChanged { measurePlayer(it.height) }
                            .padding(12.dp)
                            .widthIn(max = 752.dp)
                            .fillMaxWidth(),
                    )
                }
            }
        }
    }
}

// Animate just the incoming content. A second live page would observe the new page's
// selection and could redirect an old menu or search to a different collection.
@Composable
private fun PageSurface(
    model: DesktopModel,
    page: Page,
) {
    val entrance = remember(page, page == Page.Online && model.cloudAlbums) { Animatable(0f) }
    LaunchedEffect(entrance) { entrance.animateTo(1f, tween(190)) }
    Box(
        Modifier.fillMaxSize().graphicsLayer {
            alpha = entrance.value
            translationY = (1f - alpha) * 8.dp.toPx()
        },
    ) {
        when (page) {
            Page.Settings -> {
                Settings(model)
            }

            Page.Buttons -> {
                Column(Modifier.fillMaxSize().padding(bottom = LocalBottomSpace.current)) {
                    SubpageBar(model, page.title) { model.back() }
                    Box(Modifier.weight(1f).padding(horizontal = 24.dp)) { SceneBoard(model) }
                }
            }

            Page.Stats -> {
                Listening(model)
            }

            Page.Online, Page.CloudLikes -> {
                Online(model)
            }

            else -> {
                Collection(model, page)
            }
        }
    }
}

@Composable
internal fun Search(
    value: String,
    change: (String) -> Unit,
    hint: String,
    modifier: Modifier = Modifier,
    model: DesktopModel? = null,
    submit: (() -> Unit)? = null,
) {
    val target = remember { FocusRequester() }
    val focus = LocalFocusManager.current
    val source = remember { MutableInteractionSource() }
    if (model?.searchRequested == true) {
        LaunchedEffect(model) {
            if (target.requestFocus()) model.searchFocused()
        }
    }
    Row(
        modifier
            .heightIn(min = 48.dp)
            .searchLens(source, value.isNotEmpty())
            .padding(start = 12.dp, end = if (value.isEmpty()) 12.dp else 0.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Rounded.Search, null, Modifier.size(22.dp), subtle)
        androidx.compose.foundation.text.BasicTextField(
            value,
            { change(it.take(256)) },
            Modifier.weight(1f).padding(horizontal = 8.dp).semantics { contentDescription = hint }.focusRequester(target).onPreviewKeyEvent {
                if (it.key != Key.Escape || it.type != KeyEventType.KeyDown || (model == null && value.isEmpty())) return@onPreviewKeyEvent false
                if (value.isNotEmpty()) {
                    change("")
                } else if (model != null) {
                    model.closeSearch()
                } else {
                    focus.clearFocus()
                }
                true
            },
            singleLine = true,
            interactionSource = source,
            cursorBrush = SolidColor(accent),
            textStyle = LocalTextStyle.current.copy(color = foreground, fontSize = 14.sp),
            keyboardOptions =
                androidx.compose.foundation.text
                    .KeyboardOptions(imeAction = androidx.compose.ui.text.input.ImeAction.Search),
            keyboardActions =
                androidx.compose.foundation.text
                    .KeyboardActions(onSearch = { submit?.invoke() }),
            decorationBox = { field ->
                Box(contentAlignment = Alignment.CenterStart) {
                    if (value.isEmpty()) Hint(hint)
                    field()
                }
            },
        )
        if (value.isNotEmpty()) {
            Spacer(Modifier.width(8.dp))
            ClearDraft(desktopText("search.clear"), 48.dp) {
                target.requestFocus()
                change("")
            }
        }
    }
}
