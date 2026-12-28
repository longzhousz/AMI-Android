package com.longzhousz.ami.desktop

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.input.nestedscroll.*
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.longzhousz.ami.core.LyricLine
import com.longzhousz.ami.core.LyricWord
import com.longzhousz.ami.core.Lyrics
import com.longzhousz.ami.core.durationLabel
import com.longzhousz.ami.playback.PlaybackState

@Composable
internal fun LyricsView(
    model: DesktopModel,
    modifier: Modifier,
    large: Boolean,
) {
    val track = model.active
    val lines = model.lyrics
    if (lines.isEmpty()) {
        Column(modifier, verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
            if (!large) Artwork(track, Modifier.fillMaxWidth(.68f).aspectRatio(1f), 16.dp)
            Icon(Icons.Rounded.Lyrics, null, Modifier.padding(top = 18.dp).size(38.dp), subtle)
            Label(desktopText("player.noLyrics"), Modifier.padding(vertical = 10.dp), bold = true)
            if (track?.neteaseId == null) Hint(desktopText("player.lrc"), Modifier.padding(horizontal = 12.dp))
        }
        return
    }
    key(track?.id, track?.lyricsVersion) {
        val state = model.player.state.collectAsState()
        val playback = controlState(state)
        val active by remember(lines, state) { derivedStateOf { Lyrics.active(lines, state.value.position) } }
        var follow by remember { mutableStateOf(true) }
        Column(modifier) {
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                val list = rememberLazyListState()
                val layout =
                    when {
                        !large -> LyricSize.Panel
                        maxHeight < 405.dp -> LyricSize.Short
                        else -> LyricSize.Full
                    }
                val timed = lines.first().time != null
                val padding = if (timed) (maxHeight * .46f - 18.dp).coerceAtLeast(0.dp) else 14.dp
                val scroll =
                    remember(timed) {
                        object : NestedScrollConnection {
                            override fun onPreScroll(
                                available: Offset,
                                source: NestedScrollSource,
                            ): Offset {
                                if (timed && available.y != 0f && source == NestedScrollSource.UserInput) follow = false
                                return Offset.Zero
                            }
                        }
                    }
                LaunchedEffect(active, follow, maxWidth, maxHeight, model.visibleTranslation) {
                    if (timed && follow) list.centerLine(active.coerceAtLeast(0))
                }
                LazyColumn(
                    Modifier
                        .fillMaxSize()
                        .nestedScroll(scroll)
                        .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                        .drawWithContent {
                            drawContent()
                            val fade = Brush.verticalGradient(0f to Color.Transparent, .075f to Color.Black, .925f to Color.Black, 1f to Color.Transparent)
                            drawRect(fade, blendMode = BlendMode.DstIn)
                        },
                    state = list,
                    contentPadding = PaddingValues(top = padding, bottom = if (timed) maxHeight / 2 else padding),
                ) {
                    itemsIndexed(lines) { index, line ->
                        val selected = active == index
                        val time = line.time
                        val jump = time != null && track?.id == playback.id && !playback.buffering
                        val description = time?.let { desktopText("player.jump").format(durationLabel(it)) }
                        val row =
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(15.dp))
                                .clickable(enabled = jump, onClickLabel = description) {
                                    if (time != null && model.lyrics === lines) {
                                        model.player.seekAt(time, playback)
                                        follow = true
                                    }
                                }.padding(horizontal = 10.dp, vertical = layout.gap.dp)
                        LyricRow(line, model.visibleTranslation?.getOrNull(index), selected, layout, state, row)
                    }
                }
            }
            Row(Modifier.fillMaxWidth().padding(start = 6.dp, top = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                if (!follow) {
                    Action(desktopText("player.follow"), Icons.Rounded.MyLocation, true) { follow = true }
                } else if (!large) {
                    TranslationButton(model)
                }
            }
        }
    }
}

private suspend fun LazyListState.centerLine(index: Int) {
    // Avoid a full document traversal when restoring a long track or jumping far ahead.
    var item = layoutInfo.visibleItemsInfo.firstOrNull { it.index == index }
    if (item == null) {
        scrollToItem(index)
        item = layoutInfo.visibleItemsInfo.firstOrNull { it.index == index } ?: return
    }
    val center = layoutInfo.viewportStartOffset + layoutInfo.viewportSize.height * .46f
    val distance = item.offset + item.size / 2f - center
    if (kotlin.math.abs(distance) >= 1) animateScrollBy(distance, tween(360, easing = FastOutSlowInEasing))
}

@Composable
internal fun TranslationButton(
    model: DesktopModel,
    compact: Boolean = false,
    lyricsVisible: Boolean = true,
    reveal: () -> Unit = {},
) {
    val translate = {
        if (!model.hasKey) {
            model.openSetting(Setting.Assistant)
            model.show(null)
        } else {
            val song = model.active
            val lines = model.lyrics
            val selectedModel = model.aiModel
            model.dialog =
                Confirmation(desktopText("player.confirm"), desktopText("player.charge")) {
                    if (model.active == song && model.lyrics === lines && model.aiModel == selectedModel) {
                        reveal()
                        model.translate()
                    }
                }
        }
        Unit
    }
    val label =
        desktopText(
            when {
                model.translation != null -> if (lyricsVisible && model.showTranslation) "player.hideTranslation" else "player.showTranslation"
                model.hasKey -> "player.translate"
                else -> "player.configure"
            },
        )
    val act = {
        if (model.translation == null) {
            translate()
        } else {
            if (lyricsVisible || !model.showTranslation) model.toggleTranslation()
            reveal()
        }
    }
    if (compact) {
        if (model.translating) {
            Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            }
        } else {
            Symbol(Icons.Rounded.Translate, label, lyricsVisible && model.visibleTranslation != null, action = act)
        }
        return
    }
    TextButton(enabled = !model.translating, onClick = act) {
        if (model.translating) {
            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
        } else {
            Icon(Icons.Rounded.Translate, null, Modifier.size(16.dp))
        }
        Spacer(Modifier.width(7.dp))
        Text(label)
    }
}

private enum class LyricSize(
    val font: Int,
    val line: Int,
    val gap: Int,
    val translation: Int,
) {
    Panel(19, 28, 11, 14),
    Short(22, 30, 8, 15),
    Full(28, 39, 15, 17),
}

@Composable
private fun LyricRow(
    line: LyricLine,
    translation: String?,
    active: Boolean,
    size: LyricSize,
    state: State<PlaybackState>,
    modifier: Modifier,
) {
    val scale = animateFloatAsState(if (active) 1f else .91f, tween(330))
    val opacity =
        animateFloatAsState(
            if (active) {
                1f
            } else if (line.time == null) {
                .84f
            } else {
                .72f
            },
            tween(330),
        )
    Column(
        modifier.graphicsLayer {
            transformOrigin = TransformOrigin(0f, .5f)
            scaleX = scale.value
            scaleY = scale.value
            alpha = opacity.value
        },
    ) {
        val style =
            LocalTextStyle.current.copy(
                fontSize = size.font.sp,
                lineHeight = size.line.sp,
                fontWeight = FontWeight.Bold,
            )
        if (active && line.words.isNotEmpty()) {
            Box {
                Text(line.text, color = pendingLyric, style = style)
                var layout by remember(line) { mutableStateOf<TextLayoutResult?>(null) }
                Text(
                    line.text,
                    color = foreground,
                    style = style,
                    onTextLayout = { layout = it },
                    modifier =
                        Modifier.clearAndSetSemantics { }.drawWithContent {
                            val text = layout ?: return@drawWithContent
                            clipPath(text.karaoke(line.words, state.value.position)) { this@drawWithContent.drawContent() }
                        },
                )
            }
        } else {
            Text(line.text, color = foreground, style = style)
        }
        if (!translation.isNullOrBlank()) {
            Text(translation, Modifier.padding(top = 5.dp), color = foreground.copy(.9f), fontSize = size.translation.sp)
        }
    }
}

internal fun LyricWord.progressAt(time: Long): Float =
    when {
        time < start -> 0f
        time >= end -> 1f
        else -> (time - start).toFloat() / (end - start)
    }

private fun TextLayoutResult.karaoke(
    words: List<LyricWord>,
    time: Long,
): Path {
    val path = Path()
    for (word in words) {
        if (word.from < 0 || word.until !in (word.from + 1)..layoutInput.text.length) continue
        val fraction = word.progressAt(time)
        if (fraction <= 0f) continue
        if (fraction == 1f) {
            path.addPath(multiParagraph.getPathForRange(word.from, word.until))
        } else {
            val amount = (word.until - word.from) * fraction
            for (i in word.from until word.until) {
                val portion = (amount - (i - word.from)).coerceIn(0f, 1f)
                if (portion == 0f) break
                val box = getBoundingBox(i)
                val width = box.width * portion
                val rtl = getBidiRunDirection(i) == androidx.compose.ui.text.style.ResolvedTextDirection.Rtl
                val x = if (rtl) box.right - width else box.left
                path.addRect(Rect(x, box.top, x + width, box.bottom))
            }
        }
    }
    return path
}
