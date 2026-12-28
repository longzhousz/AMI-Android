package com.longzhousz.ami.desktop

import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ShortText
import androidx.compose.material.icons.rounded.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.*
import com.longzhousz.ami.core.LyricLine
import com.longzhousz.ami.core.Lyrics
import com.longzhousz.ami.core.Song
import com.sun.jna.Platform

@Composable
internal fun CaptionsButton(model: DesktopModel) {
    if (model.lyricsLocked) {
        Symbol(Icons.Rounded.LockOpen, desktopText("floating.unlock"), true) { model.lockLyrics(false) }
    } else {
        Symbol(Icons.Rounded.Subtitles, desktopText(if (model.desktopLyrics) "floating.close" else "floating.open"), model.desktopLyrics) {
            model.showDesktopLyrics(!model.desktopLyrics)
        }
    }
}

@Composable
internal fun ApplicationScope.MiniWindow(
    model: DesktopModel,
    cover: Cover?,
    icon: BitmapPainter,
) {
    val state = floatingState(model.options.miniAnchor, false)
    val transparent = remember { supportsTransparency() }
    Window(
        title = desktopText("floating.miniTitle"),
        onCloseRequest = { model.showMini(false) },
        icon = icon,
        undecorated = true,
        resizable = false,
        transparent = transparent,
        alwaysOnTop = model.options.pinned,
        state = state,
        onKeyEvent = model::handleKey,
    ) {
        DisposableEffect(window) {
            val keys = if (Platform.isWindows()) WindowsKeys(window, model.player) { model.systemMedia.value == MediaAvailability.Active } else null
            onDispose { keys?.close() }
        }
        CompositionLocalProvider(LocalCover provides cover) {
            Box(Modifier.fillMaxSize().clip(RoundedCornerShape(25.dp)).moveWindow(window, model::rememberMini)) {
                DesktopTheme(appearance = model.options.appearance) {
                    MiniPlayer(model)
                }
            }
        }
    }
}

@Composable
internal fun MiniPlayer(model: DesktopModel) {
    Row(
        Modifier.fillMaxSize().floatingGlass(24.dp).padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        val song = model.active
        Artwork(song, Modifier.size(94.dp), 15.dp)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.Center) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (LocalDensity.current.fontScale > 1.2f && song != null) {
                    Label(song.title + " · " + song.artist, Modifier.weight(1f), bold = true)
                } else {
                    TrackTitle(song, Modifier.weight(1f))
                }
                val pinned = model.options.pinned
                Symbol(Icons.Rounded.PushPin, desktopText(if (pinned) "floating.unpin" else "floating.pin"), pinned) { model.pinMini(!pinned) }
                Symbol(Icons.Rounded.OpenInFull, desktopText("floating.main")) { model.showMini(false) }
            }
            MiniProgress(model)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                if (song != null) Heart(model, song)
                Transport(model, mini = true)
                CaptionsButton(model)
                MuteButton(model)
            }
        }
    }
}

internal data class Caption(
    val primary: String,
    val secondary: String,
)

internal fun captionAt(
    song: Song?,
    lines: List<LyricLine>,
    translations: List<String>?,
    index: Int,
): Caption {
    if (song == null) return Caption("AMI", desktopText("floating.demo"))
    val line = lines.getOrNull(index)
    if (line == null) {
        val next = lines.firstOrNull()?.takeIf { it.time != null }?.text
        return Caption(song.title, next ?: song.artist)
    }
    val secondary =
        translations?.getOrNull(index)?.takeIf(String::isNotBlank)
            ?: lines.getOrNull(index + 1)?.takeIf { it.time != null }?.text ?: song.artist
    return Caption(line.text, secondary)
}

@Composable
internal fun ApplicationScope.CaptionWindow(
    model: DesktopModel,
    icon: BitmapPainter,
) {
    val state = floatingState(model.options.lyricsAnchor, true)
    val transparent = remember { supportsTransparency() }
    val locked = model.lyricsLocked
    Window(
        title = desktopText("floating.title"),
        onCloseRequest = { model.showDesktopLyrics(false) },
        icon = icon,
        undecorated = true,
        transparent = transparent,
        focusable = false,
        resizable = false,
        alwaysOnTop = true,
        state = state,
    ) {
        if (locked) {
            DisposableEffect(window) {
                val lease = lockWindow(window)
                if (lease == null) {
                    model.lockLyrics(false)
                    model.notice = desktopText("floating.failed")
                }
                onDispose { lease?.close() }
            }
        }
        MaterialTheme(colors = desktopColors()) {
            val move = if (locked) Modifier else Modifier.moveWindow(window, model::rememberCaptions)
            CaptionSurface(model, move)
        }
    }
}

@Composable
internal fun CaptionSurface(
    model: DesktopModel,
    move: Modifier,
) {
    val source = remember { MutableInteractionSource() }
    val hover by source.collectIsHoveredAsState()
    val showTools = !model.lyricsLocked && hover
    // On Windows a fully transparent pixel is not hit-testable. Keep the whole drag
    // surface reachable while unlocked, including gaps between glyphs.
    val background by animateColorAsState(
        when {
            model.lyricsLocked -> Color.Transparent
            showTools -> panel.copy(.94f)
            else -> Color.Black.copy(3f / 255f)
        },
    )
    val stroke by animateColorAsState(if (showTools) edge else Color.Transparent)
    val shape = RoundedCornerShape(22.dp)
    val player = model.player.state.collectAsState()
    val lines = model.lyrics
    val active by remember(lines, player) { derivedStateOf { Lyrics.active(lines, player.value.position) } }
    val caption = captionAt(model.active, lines, model.visibleTranslation, active)
    Box(
        Modifier
            .fillMaxSize()
            .clip(shape)
            .background(background)
            .border(1.dp, stroke, shape)
            .hoverable(source)
            .then(move),
        contentAlignment = Alignment.Center,
    ) {
        AnimatedContent(
            caption,
            transitionSpec = {
                (fadeIn(tween(230)) + slideInVertically { it / 5 }) togetherWith (fadeOut(tween(135)) + slideOutVertically { -it / 5 })
            },
            contentAlignment = Alignment.Center,
        ) { text ->
            Column(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = if (showTools) 44.dp else 0.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                CaptionLine(text.primary, model.options.captionSize, Color.White)
                if (model.options.secondLine) {
                    Spacer(Modifier.height(4.dp))
                    CaptionLine(text.secondary, (model.options.captionSize * .70f).toInt(), gray(216))
                }
            }
        }
        androidx.compose.animation.AnimatedVisibility(showTools, Modifier.align(Alignment.TopCenter), enter = fadeIn(), exit = fadeOut()) {
            CaptionTools(model)
        }
    }
}

@Composable
private fun CaptionLine(
    text: String,
    size: Int,
    color: Color,
) {
    BasicText(
        text,
        modifier = Modifier.fillMaxWidth(),
        style =
            TextStyle(
                color = color,
                textAlign = TextAlign.Center,
                fontWeight = FontWeight.Bold,
                shadow = Shadow(Color.Black, Offset(0f, 1f), 3f),
            ),
        autoSize = TextAutoSize.StepBased(minFontSize = 12.sp, maxFontSize = size.coerceAtLeast(13).sp, stepSize = 1.sp),
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
private fun CaptionTools(model: DesktopModel) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Rounded.DragIndicator, null, Modifier.padding(horizontal = 6.dp).size(19.dp), subtle)
        Hint(desktopText("floating.lyrics"))
        Spacer(Modifier.weight(1f))
        Symbol(Icons.Rounded.TextDecrease, desktopText("floating.smaller")) { model.lyricSize(-2) }
        Symbol(Icons.Rounded.TextIncrease, desktopText("floating.larger")) { model.lyricSize(2) }
        val second = model.options.secondLine
        Symbol(Icons.AutoMirrored.Rounded.ShortText, desktopText(if (second) "floating.single" else "floating.double"), second) { model.secondLine(!second) }
        if (canLockLyrics()) Symbol(Icons.Rounded.Lock, desktopText("floating.lock")) { model.lockLyrics(true) }
        Symbol(Icons.Rounded.Close, desktopText("floating.close")) { model.showDesktopLyrics(false) }
    }
}
