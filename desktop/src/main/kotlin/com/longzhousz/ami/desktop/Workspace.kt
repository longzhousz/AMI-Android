package com.longzhousz.ami.desktop

import androidx.compose.animation.*
import androidx.compose.foundation.*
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.longzhousz.ami.core.*
import com.longzhousz.ami.playback.PlayMode
import kotlinx.coroutines.*

internal val accent = Color(0xFFFF927D)
internal val subtle = Color(0xFFB2BED3)
internal val ink = Color(0xFF131B2A)
internal val tile = Color.White.copy(.065f)
internal val edge = Color.White.copy(.115f)
internal val glassShape = RoundedCornerShape(22.dp)

@Composable
internal fun DesktopTheme(content: @Composable () -> Unit) {
    val tint = LocalCover.current?.tint
    val glow by animateColorAsState(
        tint?.copy(alpha = .28f) ?: Color(0x44395195),
        animationSpec =
            androidx.compose.animation.core
                .tween(550),
    )
    MaterialTheme(colors = darkColors(primary = accent, secondary = accent, surface = Color(0xFF212A3D), background = ink)) {
        Box(Modifier.fillMaxSize().background(Brush.linearGradient(listOf(Color(0xFF19263F), ink, Color(0xFF292238))))) {
            Canvas(Modifier.matchParentSize()) {
                drawRect(Brush.radialGradient(listOf(glow, Color.Transparent), Offset(size.width * .14f, 0f), size.width * .63f))
                drawRect(Brush.radialGradient(listOf(Color(0x32D4746A), Color.Transparent), Offset(size.width, size.height), size.height * .95f))
            }
            CompositionLocalProvider(LocalContentColor provides Color.White, LocalContentAlpha provides 1f, content = content)
        }
    }
}

internal fun Modifier.glass(shape: Shape = glassShape) =
    this
        .clip(shape)
        .background(Brush.linearGradient(listOf(Color.White.copy(.095f), Color.White.copy(.032f))))
        .border(1.dp, Brush.verticalGradient(listOf(Color.White.copy(.25f), Color.White.copy(.065f), Color.White.copy(.035f), Color.White.copy(.115f))), shape)

@Composable
internal fun Symbol(
    icon: ImageVector,
    label: String,
    selected: Boolean = false,
    action: () -> Unit,
) {
    IconButton(onClick = action, modifier = Modifier.size(38.dp)) {
        Icon(icon, label, tint = if (selected) accent else Color.White, modifier = Modifier.size(21.dp))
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
    Button(
        onClick = onClick,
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
    BoxWithConstraints(Modifier.fillMaxSize().padding(16.dp)) {
        val narrow = maxWidth < 990.dp
        val sideBySide = maxWidth >= 1090.dp
        val currentPanel = model.panel
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                Sidebar(model, narrow || currentPanel != null)
                Column(Modifier.weight(1f).fillMaxHeight().padding(top = 8.dp)) {
                    Header(model)
                    Spacer(Modifier.height(20.dp))
                    Crossfade(model.page, Modifier.fillMaxSize()) { page ->
                        when (page) {
                            Page.Settings -> Settings(model)
                            Page.Stats -> Listening(model)
                            Page.Online -> Online(model)
                            else -> Collection(model, page)
                        }
                    }
                }
                AnimatedVisibility(currentPanel != null && sideBySide, enter = expandHorizontally() + fadeIn(), exit = shrinkHorizontally() + fadeOut()) {
                    PanelBody(model, Modifier.width(324.dp).fillMaxHeight().glass())
                }
            }
            PlayerStrip(model, resize, narrow)
        }
        if (currentPanel != null && !sideBySide) {
            Box(
                Modifier
                    .fillMaxSize()
                    .padding(bottom = 111.dp)
                    .background(Color.Black.copy(.38f), glassShape)
                    .clickable { model.show(null) },
            )
            PanelBody(
                model,
                Modifier
                    .align(Alignment.CenterEnd)
                    .width(325.dp)
                    .fillMaxHeight()
                    .padding(bottom = 111.dp)
                    .background(Color(0xFF1D263B), glassShape)
                    .glass(),
            )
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
            Surface(Modifier.align(Alignment.BottomCenter).padding(bottom = 115.dp), shape = CircleShape, color = Color(0xFF37465E), elevation = 10.dp) {
                Text(toast, Modifier.clickable { model.notice = null }.padding(18.dp, 10.dp), fontSize = 14.sp)
            }
        }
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

internal val Page.symbol: ImageVector
    get() =
        when (this) {
            Page.Library -> Icons.Rounded.LibraryMusic
            Page.Albums -> Icons.Rounded.Album
            Page.Artists -> Icons.Rounded.Mic
            Page.Likes -> Icons.Rounded.Favorite
            Page.Lists -> Icons.Rounded.QueueMusic
            Page.Stats -> Icons.Rounded.GraphicEq
            Page.Online -> Icons.Rounded.CloudQueue
            Page.Settings -> Icons.Rounded.Settings
        }

@Composable
private fun Sidebar(
    model: DesktopModel,
    compact: Boolean,
) {
    Column(
        Modifier
            .width(if (compact) 70.dp else 178.dp)
            .fillMaxHeight()
            .glass()
            .padding(10.dp),
    ) {
        Row(Modifier.padding(start = 6.dp, top = 10.dp, bottom = 20.dp), verticalAlignment = Alignment.CenterVertically) {
            Image(remember { iconBitmap() }, "AMI", Modifier.size(38.dp))
            if (!compact) Text("AMI", Modifier.padding(start = 12.dp), fontSize = 22.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp)
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Page.entries.filterNot { it == Page.Settings }.forEach {
                if (it == Page.Likes || it == Page.Online) Divider(Modifier.padding(8.dp), color = edge)
                NavRow(it, model, compact)
            }
        }
        NavRow(Page.Settings, model, compact)
    }
}

@Composable
private fun NavRow(
    page: Page,
    model: DesktopModel,
    compact: Boolean,
) {
    val selected = model.page == page
    val color by animateColorAsState(if (selected) Color.White.copy(.16f) else Color.Transparent)
    Row(
        Modifier
            .fillMaxWidth()
            .height(45.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(color)
            .clickable { model.navigate(page) }
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(page.symbol, page.title, Modifier.size(22.dp), if (selected) accent else subtle)
        if (!compact) Label(page.title, Modifier.padding(start = 14.dp), if (selected) Color.White else subtle, selected)
    }
}

@Composable
private fun Header(model: DesktopModel) {
    val frame = LocalFrame.current
    Row(Modifier.fillMaxWidth().height(48.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(model.page.title, fontSize = 25.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.weight(1f))
        if (model.page !in listOf(Page.Settings, Page.Stats, Page.Online)) {
            Search(model.query, { model.query = it }, "搜索歌曲、艺人、专辑", Modifier.width(242.dp))
            Symbol(Icons.Rounded.CreateNewFolder, "添加音乐目录") { chooseFolder(frame, model) }
        }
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
    submit: (() -> Unit)? = null,
) {
    Row(modifier.height(42.dp).glass(CircleShape).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Rounded.Search, null, Modifier.size(19.dp), subtle)
        androidx.compose.foundation.text.BasicTextField(
            value,
            { change(it.take(256)) },
            Modifier.weight(1f).padding(horizontal = 8.dp),
            singleLine = true,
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
