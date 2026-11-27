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
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.longzhousz.ami.R
import com.longzhousz.ami.core.durationLabel
import com.longzhousz.ami.core.experience.ExperienceLayout

@Composable
internal fun LibraryCollectionDetail(
    title: String,
    cover: String?,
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
    experienceEntrySpace: Boolean = false,
    actions: (@Composable RowScope.() -> Unit)? = null,
    layout: ExperienceLayout = ExperienceLayout(),
    assistant: (@Composable () -> Unit)? = null,
    tracks: LazyListScope.() -> Unit,
) {
    val showMetadata = layout.hasControl("album_metadata")
    val showCover = layout.hasControl("album_cover")
    Column(modifier.fillMaxSize()) {
        LibraryCollectionToolbar(title, onBack, active, padStatusBar, experienceEntrySpace, layout, actions, assistant)
        LazyColumn(
            state = listState,
            modifier = trackListModifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(start = 24.dp, end = 24.dp, bottom = bottomInset),
        ) {
            if (showCover || showMetadata) {
                item(key = "collection-header") {
                    LibraryCollectionArtwork(title, cover, artist, trackCount, duration, coverModifier, showCover, showMetadata)
                }
            }
            if (layout.hasControl("album_content")) tracks()
        }
    }
}

@Composable
private fun LibraryCollectionToolbar(
    title: String,
    onBack: () -> Unit,
    active: Boolean,
    padStatusBar: Boolean,
    experienceEntrySpace: Boolean,
    layout: ExperienceLayout,
    actions: (@Composable RowScope.() -> Unit)?,
    assistant: (@Composable () -> Unit)?,
) {
    val showBack = layout.hasControl("album_back")
    val showMetadata = layout.hasControl("album_metadata")
    val entry = assistant.takeIf { active }
    val assistantAtStart = entry != null && layout.toolbarAssistantPosition == "top_start"
    val fallbackEntrySpace = if (experienceEntrySpace && entry == null) LibraryExperienceEntryWidth else 0.dp
    val insets = if (padStatusBar) Modifier.statusBarsPadding().padding(top = 12.dp) else Modifier
    if (!showBack && !showMetadata && actions == null && entry == null) {
        Spacer(insets)
        return
    }
    // Keep the toolbar inside the detail scene so it cannot move the shared transition's origin.
    Row(
        Modifier
            .fillMaxWidth()
            .then(insets)
            .padding(
                start =
                    if (assistantAtStart) {
                        16.dp
                    } else if (showBack) {
                        8.dp
                    } else {
                        24.dp
                    },
                end = 16.dp + fallbackEntrySpace,
                bottom = 12.dp,
            ).testTag("collection-toolbar"),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (assistantAtStart) entry?.invoke()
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
        if (!assistantAtStart) entry?.invoke()
    }
}

@Composable
private fun LibraryCollectionArtwork(
    title: String,
    cover: String?,
    artist: String,
    trackCount: Int?,
    duration: Long?,
    coverModifier: Modifier,
    showCover: Boolean,
    showMetadata: Boolean,
) {
    val hasCaption = showMetadata && (artist.isNotBlank() || trackCount != null)
    if (!showCover && !hasCaption) return
    Column(Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        if (showCover) {
            Cover(
                cover,
                title,
                Modifier
                    .fillMaxWidth(.68f)
                    .widthIn(max = 280.dp)
                    .aspectRatio(1f)
                    .then(coverModifier)
                    .testTag("collection-cover"),
            )
        }
        if (hasCaption) {
            val style = MaterialTheme.typography.bodySmall
            val color = MaterialTheme.colorScheme.onSurfaceVariant
            if (artist.isNotBlank()) {
                Text(artist, Modifier.padding(top = if (showCover) 12.dp else 0.dp), style = style, color = color)
            }
            if (trackCount != null) {
                val summary = if (duration != null) "$trackCount 首歌曲 · ${durationLabel(duration)}" else "$trackCount 首歌曲"
                val top =
                    if (artist.isNotBlank()) {
                        4.dp
                    } else if (showCover) {
                        12.dp
                    } else {
                        0.dp
                    }
                Text(summary, Modifier.padding(top = top), style = style, color = color)
            }
        }
    }
}
