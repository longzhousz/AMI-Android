package com.longzhousz.ami.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.longzhousz.ami.R
import com.longzhousz.ami.core.durationLabel
import com.longzhousz.ami.core.experience.ExperienceLayout
import com.longzhousz.ami.core.experience.ExperiencePage
import com.longzhousz.ami.core.experience.surfaceSlots

@Composable
internal fun LibraryCollectionDetail(
    title: String,
    cover: String?,
    sleeveKey: String,
    artist: String,
    trackCount: Int?,
    duration: Long?,
    listState: LazyListState,
    bottomInset: Dp,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    coverModifier: Modifier = Modifier,
    trackListModifier: Modifier = Modifier,
    active: Boolean = true,
    padStatusBar: Boolean = true,
    actions: (@Composable RowScope.() -> Unit)? = null,
    layout: ExperienceLayout = ExperienceLayout(),
    tracks: LazyListScope.() -> Unit,
) {
    val showMetadata = layout.hasControl("album_metadata")
    val showCover = layout.hasControl("album_cover")
    val custom = ExperiencePage.ALBUM in layout.pages
    val slots = layout.surfaceSlots(ExperiencePage.ALBUM)
    Column(modifier.fillMaxSize()) {
        LibraryCollectionToolbar(title, onBack, active, padStatusBar, layout, actions, showMetadata && !custom)
        LazyColumn(
            state = listState,
            modifier = trackListModifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(start = 24.dp, end = 24.dp, bottom = bottomInset),
        ) {
            if (custom) {
                slots.forEach { slot ->
                    if (slot.type == "collection_songs") {
                        tracks()
                    } else {
                        item(key = "collection-slot:${slot.id}") {
                            when (slot.type) {
                                "collection_artwork" -> {
                                    LibraryCollectionArtwork(
                                        title,
                                        cover,
                                        sleeveKey,
                                        artist,
                                        trackCount,
                                        duration,
                                        coverModifier,
                                        showCover = true,
                                        showMetadata = false,
                                        size = slot.properties["size"],
                                    )
                                }

                                "collection_heading" -> {
                                    ExpandableHeading(
                                        title,
                                        "标题",
                                        MaterialTheme.typography.titleLarge,
                                        Modifier.fillMaxWidth().testTag("collection-heading"),
                                        titleModifier = Modifier.testTag("collection-title"),
                                        enabled = active,
                                    )
                                }

                                "collection_summary" -> {
                                    LibraryCollectionArtwork(title, cover, sleeveKey, artist, trackCount, duration, Modifier, showCover = false, showMetadata = true)
                                }

                                else -> {
                                    Text(stringResource(R.string.experience_library_component_unavailable))
                                }
                            }
                        }
                    }
                }
            } else {
                if (showCover || showMetadata) {
                    item(key = "collection-header") {
                        LibraryCollectionArtwork(title, cover, sleeveKey, artist, trackCount, duration, coverModifier, showCover, showMetadata)
                    }
                }
                if (layout.hasControl("album_content")) tracks()
            }
        }
    }
}

@Composable
private fun LibraryCollectionToolbar(
    title: String,
    onBack: () -> Unit,
    active: Boolean,
    padStatusBar: Boolean,
    layout: ExperienceLayout,
    actions: (@Composable RowScope.() -> Unit)?,
    showMetadata: Boolean,
) {
    val showBack = layout.hasControl("album_back")
    if (!showBack && !showMetadata && actions == null) {
        if (padStatusBar) {
            Spacer(
                Modifier
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top))
                    .height(LocalAssistantClearance.current.topInset.coerceAtLeast(12.dp)),
            )
        }
        return
    }
    // Keep the toolbar inside the detail scene so it cannot move the shared transition's origin.
    val minContentWidth = (if (showBack) 56.dp else 0.dp) + (if (showMetadata) 96.dp else 0.dp) + (if (actions != null) 88.dp else 0.dp)
    LibrarySceneToolbar(minContentWidth, padStatusBar) {
        if (showBack) ActionIcon(Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.experience_library_back), onBack, enabled = active)
        if (showMetadata) {
            ExpandableHeading(
                title,
                "标题",
                MaterialTheme.typography.titleLarge,
                Modifier.weight(1f).testTag("collection-heading"),
                titleModifier = Modifier.testTag("collection-title"),
                enabled = active,
            )
        } else {
            Spacer(Modifier.weight(1f))
        }
        actions?.invoke(this)
    }
}

@Composable
private fun LibraryCollectionArtwork(
    title: String,
    cover: String?,
    sleeveKey: String,
    artist: String,
    trackCount: Int?,
    duration: Long?,
    coverModifier: Modifier,
    showCover: Boolean,
    showMetadata: Boolean,
    size: String? = null,
) {
    val hasCaption = showMetadata && (artist.isNotBlank() || trackCount != null)
    if (!showCover && !hasCaption) return
    Column(Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        if (showCover) {
            Cover(
                cover,
                title,
                Modifier
                    .fillMaxWidth(
                        when (size) {
                            "small" -> .4f
                            "large" -> .94f
                            else -> .68f
                        },
                    ).widthIn(max = 280.dp)
                    .aspectRatio(1f)
                    .then(coverModifier)
                    .testTag("collection-cover"),
                sleeveKey = sleeveKey,
            )
        }
        if (hasCaption) {
            GlassCard(Modifier.padding(top = if (showCover) 12.dp else 0.dp)) {
                Column(
                    Modifier.padding(horizontal = 20.dp, vertical = 10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    if (artist.isNotBlank()) {
                        Text(artist, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
                    }
                    if (trackCount != null) {
                        val summary = if (duration != null) "$trackCount 首歌曲 · ${durationLabel(duration)}" else "$trackCount 首歌曲"
                        Text(summary, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.artworkSupportingText, textAlign = TextAlign.Center)
                    }
                }
            }
        }
    }
}
