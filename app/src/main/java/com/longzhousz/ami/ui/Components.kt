package com.longzhousz.ami.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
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
import com.longzhousz.ami.core.experience.ExperienceSurfaceRole
import com.longzhousz.ami.core.experience.defaultSurfaceComponents
import com.longzhousz.ami.core.isCloudSong
import java.io.File

private val CoverPalette = listOf(Color(0xFF444444), Color(0xFF707070), Color(0xFF535353), Color(0xFF898989), Color(0xFF313131))

@Composable internal fun Cover(
    path: String?,
    title: String,
    modifier: Modifier = Modifier,
    animateChanges: Boolean = false,
) {
    val trackMillis = LocalAmiMotion.current.trackMillis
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
                remember(imagePath, context, animateChanges, cacheRetry, trackMillis) {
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
                            if (trackMillis > 0 && previousPainter != null && animateChanges) {
                                transitionFactory { target, result ->
                                    // Coil normally skips cached results. The player's prewarmed next cover
                                    // still needs the same transition; shelf re-entry stays immediate.
                                    if (result is SuccessResult) {
                                        CrossfadeTransition(target, result, trackMillis)
                                    } else {
                                        Transition.Factory.NONE.create(target, result)
                                    }
                                }
                            } else if (trackMillis > 0 && previousPainter != null) {
                                crossfade(trackMillis)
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
    val motion = LocalAmiMotion.current
    val color by animateColorAsState(if (enabled) tint else tint.copy(alpha = .38f), tween(motion.millis(180, 125)), label = "icon-tint")
    val iconModifier = modifier.size(48.dp).buttonGlass(interaction, if (glass) ExperienceSurfaceRole.Floating else null, enabled)
    val content: @Composable () -> Unit = {
        AnimatedContent(icon to label, transitionSpec = { motion.iconSwap(.8f) }, label = "action-icon") { target -> Icon(target.first, target.second, tint = color) }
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

internal val LocalTrackSlots = staticCompositionLocalOf { defaultSurfaceComponents(ExperiencePage.TRACK_ROW) }

@Composable internal fun SongRow(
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
    searchDetails: String? = null,
    queue: QueueRowActions? = null,
) {
    val slots = LocalTrackSlots.current
    if (slots.isEmpty()) return
    val background by animateColorAsState(
        if (playing) MaterialTheme.colorScheme.primaryContainer.copy(alpha = .70f) else Color.Transparent,
        tween(LocalAmiMotion.current.millis(220, 150)),
        label = "track-highlight",
    )
    val rowActions = (albumTrack || queue != null) && slots.any { it.type == "row_actions" }
    val allowChat = if (queue != null) rowActions else albumTrack || searchDetails != null
    val addToChat = if (allowChat) LocalAddSongToChat.current else null
    val menu = if (enabled && (rowActions || addToChat != null)) remember(song.id, queue?.revision, queue?.currentIndex) { mutableStateOf(false) } else null
    val gesture =
        if (menu != null) {
            Modifier.combinedClickable(
                onLongClickLabel = stringResource(R.string.album_song_options),
                onLongClick = { menu.value = true },
                onClick = onPlay,
            )
        } else {
            Modifier.clickable(enabled = enabled, onClick = onPlay)
        }
    val row: @Composable () -> Unit = {
        Row(
            modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .then(if (slots.none { it.type == "row_heading" }) Modifier.semantics { contentDescription = song.title } else Modifier)
                .clip(RoundedCornerShape(14.dp))
                .background(background)
                .then(gesture)
                .padding(vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SongRowSlots(song, slots, playing, number, albumTrack, searchDetails) {
                if (!albumTrack) {
                    SongRowActions(song, enabled, showFavorite, favoriteEnabled, onFavorite, onRemove, onMenuVisibilityChange, menu.takeIf { queue != null })
                }
            }
        }
    }
    if (menu != null) {
        TrackOptionsMenu(
            menu.value,
            { menu.value = false },
            song,
            onFavorite.takeIf { rowActions && showFavorite },
            favoriteEnabled,
            onRemove.takeIf { rowActions },
            addToChat,
            kind = GlassMenuKind.Context,
            queue = queue,
            trigger = row,
        )
    } else {
        row()
    }
}

@Composable
private fun RowScope.SongRowSlots(
    song: Song,
    slots: List<ExperienceComponent>,
    playing: Boolean,
    number: Int?,
    albumTrack: Boolean,
    searchDetails: String?,
    actions: @Composable () -> Unit,
) {
    val durationUnderTitle = LocalDensity.current.fontScale >= 1.3f && slots.any { it.type == "row_heading" } && slots.any { it.type == "row_duration" }
    slots.forEach { slot ->
        key(slot.id) {
            when (slot.type) {
                "row_leading" -> {
                    SongRowLeading(song, number, playing)
                }

                "row_heading" -> {
                    TrackHeading(song, playing, albumTrack, slot.properties["artist"] != "hidden", searchDetails, durationUnderTitle, Modifier.weight(1f))
                }

                "row_duration" -> {
                    if (!durationUnderTitle) TrackDuration(song, albumTrack, searchDetails != null)
                }

                "row_actions" -> {
                    // An older layout can contain only this slot. Give its long-press target a visible name.
                    if (albumTrack && slots.size == 1) SongRowTitle(song, playing, albumTrack, wrap = searchDetails != null) else actions()
                }

                else -> {
                    Text(stringResource(R.string.experience_library_component_unavailable))
                }
            }
        }
    }
}

@Composable
private fun TrackHeading(
    song: Song,
    playing: Boolean,
    albumTrack: Boolean,
    artistVisible: Boolean,
    searchDetails: String?,
    stackDuration: Boolean,
    modifier: Modifier,
) {
    Column(modifier) {
        SongRowTitle(song, playing, albumTrack, wrap = searchDetails != null)
        val supporting =
            when {
                artistVisible -> searchDetails ?: song.artist
                searchDetails != null -> song.searchSubtitle(includeArtist = false)
                else -> ""
            }
        if (supporting.isNotBlank()) {
            Text(
                supporting,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = if (searchDetails == null) 1 else Int.MAX_VALUE,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (stackDuration) TrackDuration(song, albumTrack, searchDetails != null)
    }
}

@Composable
private fun TrackDuration(
    song: Song,
    albumTrack: Boolean,
    searching: Boolean,
) {
    if (searching && song.duration <= 0) return
    val color = if (albumTrack) MaterialTheme.colorScheme.artworkSupportingText else MaterialTheme.colorScheme.onSurfaceVariant
    Text(durationLabel(song.duration), style = MaterialTheme.typography.labelSmall, color = color)
}

@Composable
private fun SongRowTitle(
    song: Song,
    playing: Boolean,
    albumTrack: Boolean,
    wrap: Boolean = false,
) {
    val colors = MaterialTheme.colorScheme
    Text(
        song.title,
        maxLines =
            when {
                wrap -> Int.MAX_VALUE
                LocalDensity.current.fontScale >= 1.3f -> 2
                else -> 1
            },
        overflow = TextOverflow.Ellipsis,
        fontWeight = if (playing) FontWeight.SemiBold else FontWeight.Medium,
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
    queueMenu: MutableState<Boolean>?,
) {
    if (song.isCloudSong() && showFavorite) {
        ActionIcon(
            if (song.favorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
            "${song.title}：${if (song.favorite) "取消喜欢" else "加入喜欢"}",
            onFavorite,
            tint = if (song.favorite) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            enabled = enabled && favoriteEnabled,
            glass = false,
        )
    }
    if (!song.isCloudSong() && queueMenu != null) {
        ActionIcon(Icons.Rounded.MoreVert, stringResource(R.string.queue_more, song.title), { queueMenu.value = true }, glass = false)
    } else if (!song.isCloudSong()) {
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
        Box(Modifier.widthIn(min = 35.dp), contentAlignment = Alignment.Center) {
            if (playing) {
                Icon(Icons.Rounded.Equalizer, "正在播放", tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
            } else {
                Text(number.toString().padStart(2, '0'), Modifier.padding(horizontal = 4.dp), color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp, maxLines = 1)
            }
        }
    } else {
        Cover(song.cover, song.album, Modifier.size(48.dp).clip(RoundedCornerShape(8.dp)))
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
    TrackOptionsMenu(expanded, { menu = false }, song, onFavorite, favoriteEnabled = true, onRemove, onAddToChat = null, onReopen = { menu = true }) {
        ActionIcon(Icons.Rounded.MoreVert, "${song.title}的更多操作", { menu = true }, enabled = enabled, glass = false)
    }
}

@Composable fun SectionLabel(text: String) {
    Text(
        text,
        Modifier.padding(start = 4.dp, top = 20.dp, bottom = 8.dp),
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
            .heightIn(min = 56.dp)
            .clip(RoundedCornerShape(18.dp))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val colors = MaterialTheme.colorScheme
        Box(Modifier.size(32.dp).background(colors.surfaceContainerHigh, RoundedCornerShape(10.dp)), contentAlignment = Alignment.Center) {
            Icon(icon, null, tint = colors.onSurface, modifier = Modifier.size(18.dp))
        }
        Spacer(Modifier.width(12.dp))
        Text(title, Modifier.weight(1f).padding(end = 12.dp), style = MaterialTheme.typography.titleMedium)
        if (trailing != null) trailing() else Icon(Icons.Rounded.ChevronRight, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
