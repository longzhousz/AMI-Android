package com.longzhousz.ami.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.longzhousz.ami.R
import com.longzhousz.ami.core.ListeningReport
import com.longzhousz.ami.core.ListeningScale
import com.longzhousz.ami.core.listeningTimeLabel
import kotlin.math.roundToInt

@Composable
internal fun ListeningOverview(report: ListeningReport) {
    val type = MaterialTheme.typography
    val colors = MaterialTheme.colorScheme
    GlassCard(Modifier.fillMaxWidth().testTag("listening-overview")) {
        Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Headphones, null, Modifier.size(22.dp), tint = colors.primary)
                val title =
                    when (report.period.scale) {
                        ListeningScale.WEEK -> R.string.listening_overview_week
                        ListeningScale.MONTH -> R.string.listening_overview_month
                        ListeningScale.YEAR -> R.string.listening_overview_year
                    }
                Text(stringResource(title), Modifier.semantics { heading() }, style = type.titleMedium)
            }
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(listeningTimeLabel(report.totalMillis), Modifier.testTag("listening-duration"), style = type.displaySmall.copy(fontFeatureSettings = "tnum"))
                report.previousMillis?.let { previous ->
                    val comparison =
                        if (previous == 0L) {
                            stringResource(R.string.listening_compare_zero)
                        } else {
                            stringResource(R.string.listening_compare_delta, ((report.totalMillis.toDouble() / previous - 1) * 100).roundToInt())
                        }
                    Text(comparison, style = type.bodySmall, color = colors.onSurfaceVariant)
                }
            }
            if (report.totalMillis > 0) {
                ListeningStory(report)
                HorizontalDivider(color = colors.outlineVariant)
                ListeningMetrics(report)
            }
        }
    }
}

@Composable
private fun ListeningStory(report: ListeningReport) {
    val revisit = report.revisitedTrack
    val track = revisit?.track ?: report.topSongs.firstOrNull() ?: return
    val story =
        if (revisit != null) {
            stringResource(if (report.incomplete) R.string.listening_story_revisit_partial else R.string.listening_story_revisit, revisit.days, track.title)
        } else {
            stringResource(if (report.incomplete) R.string.listening_story_longest_partial else R.string.listening_story_longest, track.title, listeningTimeLabel(track.millis))
        }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        key(track.key) {
            Cover(track.cover, track.title, Modifier.size(64.dp).clip(RoundedCornerShape(12.dp)).clearAndSetSemantics {}, sleeveKey = "recording:${track.key}")
        }
        Text(story, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
private fun ListeningMetrics(report: ListeningReport) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val label = MaterialTheme.typography.labelMedium
        // Fit the longest label at the user's text size; two matching rows on a regular phone.
        val cell = with(LocalDensity.current) { label.fontSize.toDp() * 6 } + 8.dp
        val columns = ((maxWidth + 12.dp) / (cell + 12.dp)).toInt().coerceIn(1, 3)
        FlowRow(
            Modifier.fillMaxWidth(),
            maxItemsInEachRow = columns,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            ListeningMetric(R.string.listening_metric_songs, stringResource(R.string.listening_song_count, report.songs), columns, Modifier.weight(1f))
            ListeningMetric(R.string.listening_metric_artists, stringResource(R.string.listening_artist_count, report.artistCount), columns, Modifier.weight(1f))
            ListeningMetric(R.string.listening_metric_albums, stringResource(R.string.listening_album_count, report.albumCount), columns, Modifier.weight(1f))
            ListeningMetric(R.string.listening_metric_active_days, stringResource(R.string.listening_days_value, report.activeDays), columns, Modifier.weight(1f))
            ListeningMetric(R.string.listening_metric_streak, stringResource(R.string.listening_days_value, report.longestStreak), columns, Modifier.weight(1f))
            ListeningMetric(R.string.listening_metric_average, listeningTimeLabel(report.activeDayAverageMillis), columns, Modifier.weight(1f))
        }
    }
}

@Composable
private fun ListeningMetric(
    @StringRes label: Int,
    value: String,
    columns: Int,
    modifier: Modifier,
) {
    FlowRow(
        modifier.semantics(mergeDescendants = true) {},
        maxItemsInEachRow = if (columns == 1) 2 else 1,
        horizontalArrangement = Arrangement.SpaceBetween,
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        Text(stringResource(label), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"))
    }
}
