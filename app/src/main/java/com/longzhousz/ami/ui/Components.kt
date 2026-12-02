package com.longzhousz.ami.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import coil.imageLoader
import coil.memory.MemoryCache
import coil.request.ImageRequest
import coil.request.SuccessResult
import coil.transition.CrossfadeTransition
import coil.transition.Transition
import com.longzhousz.ami.R
import com.longzhousz.ami.core.Song
import com.longzhousz.ami.core.durationLabel
import com.longzhousz.ami.core.experience.ExperienceComponent
import com.longzhousz.ami.core.experience.ExperiencePage
import com.longzhousz.ami.core.experience.defaultSurfaceComponents
import com.longzhousz.ami.core.isCloudSong
import java.io.File

private val CoverPalette = listOf(Color(0xFF7489B8), Color(0xFF8C9A86), Color(0xFFB58C82), Color(0xFF8D86A6), Color(0xFF789D9E))

@Composable internal fun Cover(
    path: String?,
    title: String,
    modifier: Modifier = Modifier,
    animateChanges: Boolean = false,
) {
    val imagePath =
        com.longzhousz.ami.data.ArtworkDownloader
            .sharedUrl(path) ?: path
    val context = LocalContext.current
    var previousImage by remember { mutableStateOf<MemoryCache.Key?>(null) }
    var previousPainter by remember { mutableStateOf<Painter?>(null) }
    var failed by remember(imagePath) { mutableStateOf(false) }
    var cacheRetry by remember(imagePath) { mutableIntStateOf(0) }
    val latestPath by rememberUpdatedState(imagePath)
    val cachedPainter =
        remember(imagePath, context) {
            imagePath?.takeIf { it.startsWith("https://") }?.let { url ->
                (
                    context.imageLoader.memoryCache
                        ?.get(MemoryCache.Key(url))
                        ?.bitmap
                        ?: (context.applicationContext as? com.longzhousz.ami.AmiApplication)?.artwork?.preview(url)
                )?.let { BitmapPainter(it.asImageBitmap()) }
            }
        }
    val artwork = (context.applicationContext as? com.longzhousz.ami.AmiApplication)?.artwork
    // Only failed visible covers observe later successes; successful rows never subscribe.
    if (failed && imagePath != null && artwork != null) {
        val revision by artwork.revision.collectAsStateWithLifecycle()
        LaunchedEffect(imagePath, revision) {
            artwork.preview(imagePath)?.let {
                previousPainter = BitmapPainter(it.asImageBitmap())
                previousImage = MemoryCache.Key(imagePath)
                cacheRetry = 1
                failed = false
            }
        }
    }
    val color = CoverPalette[(title.hashCode().toLong().let { if (it < 0) -it else it } % CoverPalette.size).toInt()]
    val fallback = imagePath == null || failed
    val placeholder = if (fallback) Modifier.background(Brush.linearGradient(listOf(color.copy(alpha = 0.65f), color))) else Modifier
    Box(modifier.then(placeholder), contentAlignment = Alignment.Center) {
        if (fallback) {
            Canvas(Modifier.fillMaxSize().padding(18.dp).semantics { contentDescription = "《$title》占位封面" }) {
                val radius = size.minDimension * .43f
                drawCircle(Color.White.copy(alpha = .17f), radius)
                drawCircle(
                    Color.White.copy(alpha = .13f),
                    radius * .72f,
                    style =
                        androidx.compose.ui.graphics.drawscope
                            .Stroke(radius * .02f),
                )
                drawCircle(
                    Color.White.copy(alpha = .14f),
                    radius * .55f,
                    style =
                        androidx.compose.ui.graphics.drawscope
                            .Stroke(radius * .02f),
                )
                drawCircle(Color.White.copy(alpha = .6f), radius * .2f)
                drawCircle(color, radius * .055f)
                drawLine(
                    Color.White.copy(alpha = .2f),
                    Offset(size.width * .2f, size.height * .8f),
                    Offset(size.width * .8f, size.height * .2f),
                    radius * .025f,
                )
            }
        }
        if (imagePath != null) {
            // Draw synchronously on re-entry, even before AsyncImage's first request frame.
            // A tiny preview covers a full-bitmap eviction without holding the whole shelf in RAM.
            val retained = previousPainter ?: cachedPainter
            if (retained != null && !failed) Image(retained, null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
            // One request and one retained painter. Fade only after decoding succeeds, so a slow
            // request cannot fade the old image into an empty frame; memory hits remain immediate.
            val request =
                remember(imagePath, context, animateChanges, cacheRetry) {
                    ImageRequest
                        .Builder(context)
                        .data(
                            if (imagePath.startsWith("https://")) {
                                com.longzhousz.ami.data.ArtworkDownloader
                                    .originalUrl(path) ?: imagePath
                            } else {
                                File(imagePath)
                            },
                        ).apply { if (imagePath.startsWith("https://")) memoryCacheKey(imagePath) }
                        .placeholderMemoryCacheKey(previousImage ?: imagePath.takeIf { it.startsWith("https://") }?.let { MemoryCache.Key(it) })
                        .apply {
                            if (previousPainter != null && animateChanges) {
                                transitionFactory { target, result ->
                                    // Coil normally skips cached results. The player's prewarmed next cover
                                    // still needs the same transition; shelf re-entry stays immediate.
                                    if (result is SuccessResult) {
                                        CrossfadeTransition(target, result, AmiMotion.TRACK_MILLIS)
                                    } else {
                                        Transition.Factory.NONE.create(target, result)
                                    }
                                }
                            } else if (previousPainter != null) {
                                crossfade(AmiMotion.TRACK_MILLIS)
                            } else {
                                crossfade(false)
                            }
                        }.build()
                }
            // A new painter starts independently; cancellation of a slow old request must not
            // block the current cover. The retained placeholder stays outside this keyed scope.
            key(imagePath, cacheRetry) {
                AsyncImage(
                    request,
                    "《$title》封面",
                    Modifier.fillMaxSize(),
                    contentScale = ContentScale.Fit,
                    placeholder = retained,
                    onSuccess = {
                        if (imagePath == latestPath) {
                            previousImage = it.result.memoryCacheKey
                            previousPainter = it.painter
                            failed = false
                        }
                    },
                    onError = {
                        if (imagePath == latestPath) {
                            val preview = (context.applicationContext as? com.longzhousz.ami.AmiApplication)?.artwork?.preview(imagePath)
                            if (preview != null) {
                                previousPainter = BitmapPainter(preview.asImageBitmap())
                                previousImage = MemoryCache.Key(imagePath)
                                cacheRetry = 1
                                failed = false
                            } else {
                                failed = true
                            }
                        }
                    },
                )
            }
        }
    }
}

@Composable fun ActionIcon(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    tint: Color = MaterialTheme.colorScheme.onSurface,
    enabled: Boolean = true,
    modifier: Modifier = Modifier,
    glass: Boolean = true,
    onLongClick: (() -> Unit)? = null,
    onLongClickLabel: String? = null,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale = animateFloatAsState(if (pressed) .86f else 1f, spring(dampingRatio = .72f, stiffness = 700f), label = "icon-press")
    val color by animateColorAsState(if (enabled) tint else tint.copy(alpha = .38f), tween(180), label = "icon-tint")
    val iconModifier =
        modifier
            .size(48.dp)
            .graphicsLayer {
                scaleX = scale.value
                scaleY = scale.value
            }.then(if (glass) Modifier.liquidGlass(CircleShape) else Modifier)
    val content: @Composable () -> Unit = {
        AnimatedContent(icon to label, transitionSpec = {
            (fadeIn(tween(140)) + scaleIn(tween(180), initialScale = .8f)) togetherWith
                (fadeOut(tween(100)) + scaleOut(tween(140), targetScale = .8f))
        }, label = "action-icon") { target -> Icon(target.first, target.second, tint = color) }
    }
    if (onLongClick == null) {
        IconButton(onClick, iconModifier, enabled = enabled, interactionSource = interaction) { content() }
    } else {
        Box(
            iconModifier.clip(CircleShape).combinedClickable(
                interactionSource = interaction,
                indication = ripple(),
                enabled = enabled,
                role = Role.Button,
                onLongClickLabel = onLongClickLabel,
                onLongClick = onLongClick,
                onClick = onClick,
            ),
            contentAlignment = Alignment.Center,
        ) { content() }
    }
}

internal val FavoriteRed = Color(0xFFEE4865)

internal val LocalTrackSlots = staticCompositionLocalOf { defaultSurfaceComponents(ExperiencePage.TRACK_ROW) }

@Composable fun SongRow(
    song: Song,
    playing: Boolean,
    onPlay: () -> Unit,
    onFavorite: () -> Unit,
    onRemove: (() -> Unit)? = null,
    number: Int? = null,
    modifier: Modifier = Modifier,
    favoriteEnabled: Boolean = true,
    showFavorite: Boolean = true,
    enabled: Boolean = true,
    onMenuVisibilityChange: ((Boolean) -> Unit)? = null,
    albumTrack: Boolean = false,
) {
    val slots = LocalTrackSlots.current
    if (slots.isEmpty()) return
    val background by animateColorAsState(
        if (playing) MaterialTheme.colorScheme.primary.copy(alpha = .08f) else Color.Transparent,
        tween(220),
        label = "track-highlight",
    )
    val addToChat = if (albumTrack) LocalAddSongToChat.current else null
    val rowActions = albumTrack && slots.any { it.type == "row_actions" }
    val albumMenu = if (enabled && (rowActions || addToChat != null)) remember(song.id) { mutableStateOf(false) } else null
    val gesture =
        if (albumMenu != null) {
            Modifier.combinedClickable(
                onLongClickLabel = stringResource(R.string.album_song_options),
                onLongClick = { albumMenu.value = true },
                onClick = onPlay,
            )
        } else {
            Modifier.clickable(enabled = enabled, onClick = onPlay)
        }
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .then(if (slots.none { it.type == "row_heading" }) Modifier.semantics { contentDescription = song.title } else Modifier)
            .background(background)
            .then(gesture)
            .padding(vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SongRowSlots(song, slots, playing, number, albumTrack) {
            if (!albumTrack) SongRowActions(song, enabled, showFavorite, favoriteEnabled, onFavorite, onRemove, onMenuVisibilityChange)
        }
        if (albumMenu?.value == true) {
            TrackOptionsMenu(
                true,
                { albumMenu.value = false },
                song,
                onFavorite.takeIf { rowActions && showFavorite },
                favoriteEnabled,
                onRemove.takeIf { rowActions },
                addToChat,
            )
        }
    }
}

@Composable
private fun RowScope.SongRowSlots(
    song: Song,
    slots: List<ExperienceComponent>,
    playing: Boolean,
    number: Int?,
    albumTrack: Boolean,
    actions: @Composable () -> Unit,
) {
    slots.forEach { slot ->
        key(slot.id) {
            when (slot.type) {
                "row_leading" -> {
                    SongRowLeading(song, number, playing)
                }

                "row_heading" -> {
                    Column(Modifier.weight(1f)) {
                        SongRowTitle(song, playing, albumTrack)
                        if (slot.properties["artist"] != "hidden") {
                            Text(
                                song.artist,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }

                "row_duration" -> {
                    val color = if (albumTrack) MaterialTheme.colorScheme.artworkSupportingText else MaterialTheme.colorScheme.onSurfaceVariant
                    Text(durationLabel(song.duration), style = MaterialTheme.typography.labelSmall, color = color)
                }

                "row_actions" -> {
                    // An older layout can contain only this slot. Give its long-press target a visible name.
                    if (albumTrack && slots.size == 1) SongRowTitle(song, playing, albumTrack) else actions()
                }

                else -> {
                    Text(stringResource(R.string.experience_library_component_unavailable))
                }
            }
        }
    }
}

@Composable
private fun SongRowTitle(
    song: Song,
    playing: Boolean,
    albumTrack: Boolean,
) {
    val colors = MaterialTheme.colorScheme
    Text(
        song.title,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        fontWeight = FontWeight.Medium,
        color =
            when {
                !playing -> colors.onSurface
                albumTrack -> colors.onPrimaryContainer
                else -> colors.primary
            },
    )
}

@Composable
private fun SongRowActions(
    song: Song,
    enabled: Boolean,
    showFavorite: Boolean,
    favoriteEnabled: Boolean,
    onFavorite: () -> Unit,
    onRemove: (() -> Unit)?,
    onMenuVisibilityChange: ((Boolean) -> Unit)?,
) {
    if (song.isCloudSong() && showFavorite) {
        ActionIcon(
            if (song.favorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
            "${song.title}：${if (song.favorite) "取消喜欢" else "加入喜欢"}",
            onFavorite,
            tint = if (song.favorite) FavoriteRed else MaterialTheme.colorScheme.onSurfaceVariant,
            enabled = enabled && favoriteEnabled,
            glass = false,
        )
    }
    if (!song.isCloudSong()) {
        LocalSongOptions(song, onFavorite, onRemove, enabled, onMenuVisibilityChange)
    }
}

@Composable
private fun SongRowLeading(
    song: Song,
    number: Int?,
    playing: Boolean,
) {
    if (number != null) {
        Box(Modifier.width(35.dp), contentAlignment = Alignment.Center) {
            if (playing) {
                Icon(Icons.Rounded.Equalizer, "正在播放", tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
            } else {
                Text("%02d".format(java.util.Locale.ROOT, number), color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
            }
        }
    } else {
        Cover(song.cover, song.album, Modifier.size(50.dp))
        Spacer(Modifier.width(12.dp))
    }
}

@Composable
private fun LocalSongOptions(
    song: Song,
    onFavorite: () -> Unit,
    onRemove: (() -> Unit)?,
    enabled: Boolean,
    onMenuVisibilityChange: ((Boolean) -> Unit)?,
) {
    var menu by remember { mutableStateOf(false) }
    val expanded = menu && enabled
    if (expanded && onMenuVisibilityChange != null) {
        val onVisibilityChange by rememberUpdatedState(onMenuVisibilityChange)
        DisposableEffect(Unit) {
            onVisibilityChange(true)
            onDispose { onVisibilityChange(false) }
        }
    }
    Box {
        ActionIcon(Icons.Rounded.MoreVert, "${song.title}的更多操作", { menu = true }, enabled = enabled, glass = false)
        TrackOptionsMenu(expanded, { menu = false }, song, onFavorite, favoriteEnabled = true, onRemove, onAddToChat = null)
    }
}

@Composable fun SectionLabel(text: String) {
    Text(
        text,
        Modifier.padding(start = 4.dp, top = 18.dp, bottom = 10.dp),
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable fun SettingRow(
    icon: ImageVector,
    title: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
    trailing: @Composable (() -> Unit)? = null,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .clip(RoundedCornerShape(18.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(32.dp), contentAlignment = Alignment.Center) {
            Icon(icon, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
        }
        Spacer(Modifier.width(12.dp))
        Text(title, Modifier.weight(1f).padding(end = 12.dp), style = MaterialTheme.typography.titleMedium)
        if (trailing != null) trailing() else Icon(Icons.Rounded.ChevronRight, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
