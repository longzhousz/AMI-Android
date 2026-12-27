package com.longzhousz.ami.desktop

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.Icon
import androidx.compose.material.Text
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.longzhousz.ami.core.Song
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.Collator
import java.util.Locale

internal enum class TrackField(
    val label: String,
) {
    Title("table.title"),
    Artist("table.artist"),
    Album("table.album"),
    Duration("table.time"),
}

internal data class TrackOrder(
    val field: TrackField,
    val descending: Boolean = false,
) {
    fun apply(songs: List<Song>): List<Song> {
        // Stable ties retain the source order, including multiple occurrences in a playlist.
        val collation = Collator.getInstance(Locale.SIMPLIFIED_CHINESE).apply { strength = Collator.SECONDARY }
        val compare: Comparator<Song> =
            when (field) {
                TrackField.Title -> compareBy(collation) { it.title }
                TrackField.Artist -> compareBy(collation) { it.artist }
                TrackField.Album -> compareBy(collation) { it.album }
                TrackField.Duration -> compareBy { it.duration }
            }
        return songs.sortedWith(if (descending) compare.reversed() else compare)
    }
}

internal fun TrackOrder?.cycle(field: TrackField): TrackOrder? =
    when {
        this?.field != field -> TrackOrder(field)
        !descending -> copy(descending = true)
        else -> null
    }

@Composable
internal fun sortedTracks(
    songs: List<Song>,
    order: TrackOrder?,
): List<Song> {
    if (order == null) return songs
    var view by remember(songs) { mutableStateOf(songs) }
    LaunchedEffect(songs, order) {
        view = withContext(Dispatchers.Default) { order.apply(songs) }
    }
    return view
}

@Composable
internal fun TableHead(
    model: DesktopModel,
    wide: Boolean,
) {
    Row(
        Modifier.fillMaxWidth().padding(start = 10.dp, end = 20.dp).height(37.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Tip(desktopText("table.reset"), Modifier.width(42.dp)) {
            Icon(
                Icons.Rounded.FormatListNumbered,
                desktopText("table.reset"),
                Modifier
                    .size(24.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .clickable { model.sortTracks(null) }
                    .padding(3.dp),
                if (model.order == null) subtle else accent,
            )
        }
        Spacer(Modifier.width(44.dp))
        Row(Modifier.weight(1f).padding(start = 5.dp)) {
            FieldButton(model, TrackField.Title)
            FieldButton(model, TrackField.Artist)
        }
        if (wide) Box(Modifier.weight(.68f)) { FieldButton(model, TrackField.Album) }
        Box(Modifier.width(70.dp)) { FieldButton(model, TrackField.Duration) }
        Spacer(Modifier.width(76.dp))
    }
}

@Composable
private fun FieldButton(
    model: DesktopModel,
    field: TrackField,
) {
    val order = model.order?.takeIf { it.field == field }
    val label = desktopText(field.label)
    val tooltip =
        desktopText(
            when {
                order == null -> "table.up"
                !order.descending -> "table.down"
                else -> "table.reset"
            },
        ).format(label)
    Tip(tooltip) {
        Row(
            Modifier
                .clip(RoundedCornerShape(9.dp))
                .clickable(onClickLabel = tooltip) { model.sortTracks(order.cycle(field)) }
                .pointerHoverIcon(PointerIcon.Hand)
                .padding(horizontal = 7.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(label, color = if (order == null) subtle else accent, fontSize = 12.sp, maxLines = 1)
            if (order != null) {
                Icon(if (order.descending) Icons.Rounded.ArrowDownward else Icons.Rounded.ArrowUpward, null, Modifier.size(14.dp), accent)
            }
        }
    }
}
