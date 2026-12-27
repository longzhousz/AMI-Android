package com.longzhousz.ami.desktop

import androidx.compose.animation.*
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.longzhousz.ami.core.*
import com.longzhousz.ami.playback.PlayMode
import kotlinx.coroutines.*

internal val glassShape = RoundedCornerShape(22.dp)

@Composable
internal fun DesktopTheme(
    vivid: Boolean = false,
    content: @Composable () -> Unit,
) {
    MaterialTheme(colors = desktopColors()) {
        Atmosphere(vivid) {
            CompositionLocalProvider(LocalContentColor provides Color.White, LocalContentAlpha provides 1f, content = content)
        }
    }
}

internal fun Modifier.glass(shape: Shape = glassShape) =
    this
        .clip(shape)
        .background(Brush.linearGradient(listOf(Color.White.copy(.095f), Color.White.copy(.032f))))
        .border(1.dp, Brush.verticalGradient(listOf(Color.White.copy(.25f), Color.White.copy(.065f), Color.White.copy(.035f), Color.White.copy(.115f))), shape)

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
                Text(label, Modifier.padding(horizontal = 10.dp, vertical = 6.dp), fontSize = 12.sp, color = Color.White)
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
    action: () -> Unit,
) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val hover by source.collectIsHoveredAsState()
    val scale =
        animateFloatAsState(
            when {
                pressed -> .85f
                hover -> 1.10f
                else -> 1f
            },
            tween(145),
        )
    Tip(label) {
        IconButton(
            onClick = action,
            modifier = Modifier.size(38.dp).pointerHoverIcon(PointerIcon.Hand).focusRing(source),
            interactionSource = source,
        ) {
            Icon(
                icon,
                label,
                tint = if (selected) ink else Color.White,
                modifier =
                    Modifier
                        .size(31.dp)
                        .background(if (selected) accent else Color.Transparent, CircleShape)
                        .padding(5.dp)
                        .graphicsLayer {
                            scaleX = scale.value
                            scaleY = scale.value
                        },
            )
        }
    }
}

@Composable
internal fun Label(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = Color.White,
    bold: Boolean = false,
) {
    Text(text, modifier, color, 14.sp, fontWeight = if (bold) FontWeight.SemiBold else FontWeight.Normal, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

@Composable
internal fun Hint(
    text: String,
    modifier: Modifier = Modifier,
) {
    Text(text, modifier, color = subtle, fontSize = 12.sp, lineHeight = 19.sp)
}

@Composable
internal fun Action(
    text: String,
    icon: ImageVector,
    primary: Boolean = false,
    onClick: () -> Unit,
) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val scale = animateFloatAsState(if (pressed) .95f else 1f, tween(110))
    Button(
        onClick = onClick,
        interactionSource = source,
        modifier =
            Modifier.pointerHoverIcon(PointerIcon.Hand).focusRing(source, inverse = primary).graphicsLayer {
                scaleX = scale.value
                scaleY = scale.value
            },
        shape = CircleShape,
        elevation = null,
        colors = ButtonDefaults.buttonColors(backgroundColor = if (primary) accent else tile, contentColor = if (primary) ink else Color.White),
    ) {
        Icon(icon, null, Modifier.size(17.dp))
        Spacer(Modifier.width(7.dp))
        Text(text, maxLines = 1, fontSize = 13.sp)
    }
}

@Composable
internal fun Workspace(
    model: DesktopModel,
    resize: () -> Unit,
) {
    val currentPanel = model.panel
    val focus = LocalFocusManager.current
    val panelFocus = remember(currentPanel) { currentPanel?.let { PanelFocus() } }
    // The player remains clickable under a narrow panel. Tab from there must return to the panel.
    BoxWithConstraints(
        Modifier.fillMaxSize().padding(16.dp).onPreviewKeyEvent { panelFocus?.tab(it, focus) == true },
    ) {
        val narrow = maxWidth < 990.dp
        val sideBySide = maxWidth >= 1090.dp
        val covered = !sideBySide && currentPanel != null
        val content = rememberPanelReturn(model, covered)
        val overlay = panelFocus.takeIf { covered && model.handoff == null && model.dialog == null }
        LaunchedEffect(model.immersive, model.handoff, model.dialog) { if (overlay == null) focus.clearFocus() }
        Column(Modifier.focusRequester(content).focusGroup(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(Modifier.fillMaxWidth().weight(1f)) {
                Box(Modifier.weight(1f).fillMaxHeight()) {
                    Browser(model, narrow || currentPanel != null)
                    androidx.compose.animation.AnimatedVisibility(
                        model.immersive,
                        enter = fadeIn(tween(200)) + slideInVertically(tween(330)) { it / 7 },
                        exit = fadeOut(tween(140)) + slideOutVertically(tween(210)) { it / 8 },
                    ) {
                        Studio(model)
                    }
                }
                if (sideBySide) {
                    PanelSlot(model, currentPanel, Modifier.padding(start = 16.dp))
                }
            }
            PlayerStrip(model, resize, narrow)
        }
        if (!sideBySide) {
            AnimatedVisibility(currentPanel != null, enter = fadeIn(tween(155)), exit = fadeOut(tween(130))) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .padding(bottom = 116.dp)
                        .background(Brush.horizontalGradient(listOf(Color.Black.copy(.24f), Color.Black.copy(.58f))), glassShape)
                        .pointerInput(model) { detectTapGestures { model.show(null) } },
                )
            }
            Box(Modifier.align(Alignment.CenterEnd).padding(bottom = 116.dp)) {
                PanelSlot(model, currentPanel, Modifier, floating = true, overlay = overlay)
            }
        }
        if (model.busy || model.cloudBusy) LinearProgressIndicator(Modifier.align(Alignment.TopCenter).fillMaxWidth(.42f).height(2.dp))
        val progress by model.scanProgress.collectAsState()
        progress?.let { count ->
            Row(
                Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 116.dp)
                    .background(ink, CircleShape)
                    .padding(start = 18.dp, end = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Label(if (count == 0) desktopText("scan.check") else desktopText("scan.files").format(count))
                TextButton(onClick = model::cancelScan) { Text(desktopText("scan.stop")) }
            }
        }
        val toast = model.notice
        if (toast != null) {
            LaunchedEffect(toast) {
                delay(3600)
                if (model.notice == toast) model.notice = null
            }
            Surface(Modifier.align(Alignment.BottomCenter).padding(bottom = 115.dp), shape = CircleShape, color = raisedPanel, elevation = 10.dp) {
                Text(toast, Modifier.clickable { model.notice = null }.padding(18.dp, 10.dp), fontSize = 14.sp)
            }
        }
        model.handoff?.let { HandoffDialog(model, it) }
        model.dialog?.let { request ->
            AlertDialog(
                onDismissRequest = { model.dialog = null },
                title = { Text(request.title) },
                text = { Text(request.description) },
                confirmButton = {
                    TextButton(onClick = {
                        model.dialog = null
                        request.confirm()
                    }) { Text("确认") }
                },
                dismissButton = { TextButton(onClick = { model.dialog = null }) { Text("取消") } },
            )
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
                    .width(324.dp)
                    .fillMaxHeight()
                    .lens()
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
    compact: Boolean,
) {
    val fade = animateFloatAsState(if (model.immersive) 0f else 1f, tween(150))
    Row(
        Modifier.fillMaxSize().layout { measurable, constraints ->
            val child = measurable.measure(constraints)
            layout(child.width, child.height) {
                if (fade.value > 0f) child.placeWithLayer(0, 0) { alpha = fade.value }
            }
        },
        horizontalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        Sidebar(model, compact)
        Column(Modifier.weight(1f).fillMaxHeight().padding(top = 8.dp)) {
            Header(model)
            Spacer(Modifier.height(20.dp))
            Crossfade(model.page, Modifier.fillMaxSize()) { page ->
                when (page) {
                    Page.Settings -> Settings(model)
                    Page.Buttons -> SceneBoard(model)
                    Page.Stats -> Listening(model)
                    Page.Online -> Online(model)
                    else -> Collection(model, page)
                }
            }
        }
    }
}

internal val Page.symbol: ImageVector
    get() =
        when (this) {
            Page.Library -> Icons.Rounded.LibraryMusic
            Page.Albums -> Icons.Rounded.Album
            Page.Artists -> Icons.Rounded.Mic
            Page.Likes -> Icons.Rounded.Favorite
            Page.Lists -> Icons.Rounded.QueueMusic
            Page.Stats -> Icons.Rounded.GraphicEq
            Page.Buttons -> Icons.Rounded.Widgets
            Page.Online -> Icons.Rounded.CloudQueue
            Page.Settings -> Icons.Rounded.Settings
        }

@Composable
private fun Header(model: DesktopModel) {
    val frame = LocalFrame.current
    Row(Modifier.fillMaxWidth().height(48.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(model.page.title, fontSize = 25.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.weight(1f))
        if (model.page !in listOf(Page.Settings, Page.Stats, Page.Online, Page.Buttons)) {
            Search(model.query, { model.query = it }, "搜索歌曲、艺人、专辑", Modifier.width(242.dp), model = model)
            Symbol(Icons.Rounded.CreateNewFolder, "添加音乐目录") { chooseFolder(frame, model) }
        }
        Symbol(Icons.Rounded.Devices, desktopText("handoff.shortcut"), action = model::openHandoff)
        Action("AMI 助手", Icons.Rounded.AutoAwesome, model.panel == Panel.Assistant) {
            model.show(Panel.Assistant.takeUnless { model.panel == it })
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
            .height(42.dp)
            .liveLens(21.dp, GlassFinish.Search)
            .focusRing(source)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Rounded.Search, null, Modifier.size(19.dp), subtle)
        androidx.compose.foundation.text.BasicTextField(
            value,
            { change(it.take(256)) },
            Modifier.weight(1f).padding(horizontal = 8.dp).focusRequester(target).onPreviewKeyEvent {
                if (it.key != Key.Escape || it.type != KeyEventType.KeyDown || (model == null && value.isEmpty())) return@onPreviewKeyEvent false
                if (value.isNotEmpty()) change("") else focus.clearFocus()
                true
            },
            singleLine = true,
            interactionSource = source,
            cursorBrush = SolidColor(accent),
            textStyle = LocalTextStyle.current.copy(color = Color.White, fontSize = 14.sp),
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
        if (value.isNotEmpty()) Icon(Icons.Rounded.Close, "清空", Modifier.size(17.dp).clickable { change("") }, subtle)
    }
}
