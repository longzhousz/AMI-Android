package com.longzhousz.ami.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.longzhousz.ami.R
import com.longzhousz.ami.core.CloudTrack
import com.longzhousz.ami.core.Song
import com.longzhousz.ami.core.experience.ExperienceComponent
import com.longzhousz.ami.core.sleeveKey

/** A single orderly mosaic, fading into the page. Only the already-loaded prefix is requested. */
@Composable internal fun FavoritesHero(
    tracks: List<CloudTrack>,
    showHeading: Boolean = true,
) {
    FavoritesArtwork(tracks.map { FavoriteCover(it.id, it.cover, it.title, it.sleeveKey()) }, showHeading)
}

@Composable internal fun LocalFavoriteArtwork(songs: List<Song>) {
    FavoritesArtwork(songs.take(30).map { FavoriteCover(it.id, it.cover, it.title, it.sleeveKey()) }, false)
}

private data class FavoriteCover(
    val id: String,
    val cover: String?,
    val title: String,
    val sleeveKey: String,
)

@Composable
private fun FavoritesArtwork(
    tracks: List<FavoriteCover>,
    showHeading: Boolean,
) {
    val base = MaterialTheme.colorScheme.background
    val dark = MaterialTheme.colorScheme.isDark
    BoxWithConstraints(Modifier.fillMaxWidth().testTag("favorites-hero")) {
        val width = maxWidth
        val height = (width * .9f + WindowInsets.statusBars.asPaddingValues().calculateTopPadding()).coerceIn(330.dp, 420.dp)
        Box(Modifier.fillMaxWidth().height(height).clipToBounds()) {
            val artwork = if (showHeading) rememberGlassLayer() else null
            Box(artwork?.capture(Modifier.matchParentSize()) ?: Modifier.matchParentSize()) {
                val columns =
                    when {
                        tracks.size > 18 -> 6
                        tracks.size > 9 -> 5
                        tracks.size > 3 -> 4
                        else -> tracks.size.coerceAtLeast(1)
                    }
                val edge = width / columns * 1.18f
                Column(
                    Modifier
                        .align(Alignment.TopCenter)
                        .offset(y = (-24).dp)
                        .requiredSize(edge * columns, edge * ((tracks.size + columns - 1) / columns))
                        .graphicsLayer { rotationZ = -9f }
                        .testTag("favorites-album-wall")
                        .clearAndSetSemantics { contentDescription = "最近喜欢的 ${tracks.size} 首歌曲封面" },
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    tracks.chunked(columns).forEach { row ->
                        Row {
                            row.forEach { track -> Cover(track.cover, track.title, Modifier.size(edge).testTag("favorite-wall-${track.id}"), sleeveKey = track.sleeveKey) }
                        }
                    }
                }
                Canvas(Modifier.fillMaxSize()) {
                    if (dark) drawRect(Color.Black.copy(alpha = .08f))
                    drawRect(
                        Brush.verticalGradient(
                            0f to (if (dark) Color.Black.copy(alpha = .42f) else base.copy(alpha = .78f)),
                            (if (dark) .4f else .14f) to Color.Transparent,
                            .64f to base.copy(alpha = if (dark) .30f else .35f),
                            .9f to base.copy(alpha = .95f),
                            1f to base,
                        ),
                    )
                }
            }
            if (artwork != null) {
                CompositionLocalProvider(LocalGlassBackdrop provides artwork) {
                    GlassCard(Modifier.align(Alignment.BottomStart).padding(start = 24.dp, bottom = 24.dp)) {
                        Text(
                            "我喜欢",
                            Modifier.padding(horizontal = 22.dp, vertical = 10.dp),
                            style = MaterialTheme.typography.headlineLarge,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }
        }
    }
}

internal fun LazyListScope.favoriteSlots(
    slots: List<ExperienceComponent>,
    heading: String,
    artwork: @Composable () -> Unit,
    tracks: LazyListScope.() -> Unit,
) {
    slots.forEach { slot ->
        when (slot.type) {
            "favorite_artwork" -> item(key = "favorite-slot:${slot.id}") { artwork() }
            "favorite_heading" -> item(key = "favorite-slot:${slot.id}") { Text(heading, Modifier.padding(24.dp), style = MaterialTheme.typography.headlineMedium) }
            "favorite_songs" -> tracks()
            else -> item(key = "favorite-slot:${slot.id}") { Text(stringResource(R.string.experience_library_component_unavailable)) }
        }
    }
}
