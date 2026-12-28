package com.longzhousz.ami.desktop

import androidx.compose.animation.*
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.*
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.longzhousz.ami.artwork.AlbumSleeve
import com.longzhousz.ami.core.CloudPlaylist
import com.longzhousz.ami.core.Song
import com.longzhousz.ami.core.sleeveKey

internal data class ShelfItem(
    val id: String,
    val title: String,
    val subtitle: String,
    val song: Song? = null,
    val cloud: CloudPlaylist? = null,
)

@Composable
internal fun Artwork(
    song: Song?,
    modifier: Modifier,
    radius: Dp = 10.dp,
    thumbnail: Boolean = radius < 12.dp,
) {
    val image = coverFor(song, thumbnail)?.image
    val key = remember(song) { song?.sleeveKey()?.hashCode() ?: 0 }
    ArtworkImage(image, key, if (radius > 0.dp) modifier.clip(RoundedCornerShape(radius)) else modifier.clipToBounds())
}

@Composable
private fun ArtworkImage(
    image: ImageBitmap?,
    key: Int,
    modifier: Modifier,
) {
    if (image == null) {
        AlbumSleeve(key, modifier)
    } else {
        Image(image, null, modifier, contentScale = ContentScale.Crop)
    }
}

@Composable
internal fun ShelfCover(
    item: ShelfItem,
    modifier: Modifier,
) {
    if (item.song != null) {
        Artwork(item.song, modifier, 0.dp, thumbnail = false)
    } else {
        ArtworkImage(playlistCover(item.cloud?.cover), item.id.hashCode(), modifier)
    }
}

// Both sources follow the same cover between the shelf and its detail, including a quick reversal.
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
internal fun Shelf(
    items: List<ShelfItem>,
    current: ShelfItem?,
    open: (ShelfItem) -> Unit,
    grid: LazyGridState = rememberLazyGridState(),
    leading: (@Composable () -> Unit)? = null,
    detail: @Composable (ShelfItem, Modifier) -> Unit,
) {
    SharedTransitionLayout(Modifier.fillMaxSize()) {
        AnimatedContent(
            current,
            contentKey = { it?.id },
            transitionSpec = {
                (fadeIn(tween(200, 55)) togetherWith fadeOut(tween(140))).apply { targetContentZIndex = 1f }
            },
        ) { selected ->
            val visibility = this

            @Composable
            fun flight(id: String) =
                Modifier.sharedElement(
                    rememberSharedContentState(id),
                    animatedVisibilityScope = visibility,
                    boundsTransform = { _, _ -> spring(.9f, 320f) },
                )
            if (selected == null) {
                ShelfGrid(items, grid, leading) { entry ->
                    ShelfCard(entry, flight(entry.id)) { open(entry) }
                }
            } else {
                detail(selected, flight(selected.id))
            }
        }
    }
}

@Composable
private fun ShelfGrid(
    entries: List<ShelfItem>,
    grid: LazyGridState,
    leading: (@Composable () -> Unit)?,
    card: @Composable (ShelfItem) -> Unit,
) {
    ObserveTop(grid)
    val top = LocalTopSpace.current
    val bottom = LocalBottomSpace.current
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val size =
            when {
                maxWidth >= 1440.dp -> 210.dp
                maxWidth >= 980.dp -> 190.dp
                else -> 160.dp
            }
        LazyVerticalGrid(
            GridCells.Adaptive(size),
            Modifier.fillMaxSize(),
            state = grid,
            contentPadding = PaddingValues(start = 24.dp, end = 24.dp, top = top, bottom = bottom + 12.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            if (leading != null) item(span = { GridItemSpan(maxLineSpan) }) { Box { leading() } }
            items(entries, key = { it.id }) { item -> card(item) }
        }
        VerticalScrollbar(rememberScrollbarAdapter(grid), Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(top = top, bottom = 12.dp))
    }
}

@Composable
private fun ShelfCard(
    item: ShelfItem,
    cover: Modifier,
    open: () -> Unit,
) {
    val source = remember { MutableInteractionSource() }
    val hover by source.collectIsHoveredAsState()
    val shape = RoundedCornerShape(bottomStart = 18.dp, bottomEnd = 18.dp)
    val surface = if (LocalTones.current.dark) gray(0x18) else Color.White
    val background by animateColorAsState(if (hover) raisedPanel else surface, tween(140))
    Column(
        Modifier
            .fillMaxWidth()
            .focusRing(source, shape)
            .clip(shape)
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(source, LocalIndication.current, onClickLabel = desktopText("library.view"), onClick = open),
    ) {
        ShelfCover(item, Modifier.fillMaxWidth().aspectRatio(1f).then(cover))
        Column(
            Modifier.fillMaxWidth().background(background).padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(item.title, style = MaterialTheme.typography.subtitle1, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(item.subtitle, style = MaterialTheme.typography.caption, color = subtle, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
internal fun FavoriteWall(songs: List<Song>) {
    val tracks = remember(songs) { songs.take(30) }
    val base = ink
    val description = desktopText("library.recentCovers")
    BoxWithConstraints(Modifier.fillMaxWidth().clipToBounds()) {
        val height = (maxWidth * .32f).coerceIn(230.dp, 332.dp)
        val columns = (maxWidth / 160.dp).toInt().coerceIn(3, 10).coerceAtMost(tracks.size.coerceAtLeast(1))
        val side = maxWidth * 1.18f / columns
        val rows = (tracks.size + columns - 1) / columns
        Box(Modifier.fillMaxWidth().height(height)) {
            Column(
                Modifier
                    .align(Alignment.TopCenter)
                    .offset(y = (-28).dp)
                    .requiredSize(side * columns, side * rows)
                    .graphicsLayer { rotationZ = -9f }
                    .clearAndSetSemantics { contentDescription = description },
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                tracks.chunked(columns).forEach { row ->
                    Row { row.forEach { song -> Artwork(song, Modifier.size(side), 0.dp) } }
                }
            }
            Box(
                Modifier.matchParentSize().background(
                    Brush.verticalGradient(
                        0f to Color.Black.copy(.34f),
                        .36f to Color.Black.copy(.08f),
                        .68f to base.copy(.48f),
                        1f to base,
                    ),
                ),
            )
            Text(
                desktopText("nav.likes"),
                Modifier
                    .align(Alignment.BottomStart)
                    .padding(start = 24.dp, bottom = 16.dp)
                    .floatingGlass(28.dp)
                    .padding(horizontal = 22.dp, vertical = 10.dp),
                style = MaterialTheme.typography.h4,
            )
        }
    }
}
