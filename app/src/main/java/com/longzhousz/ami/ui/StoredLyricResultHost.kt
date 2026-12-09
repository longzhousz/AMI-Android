package com.longzhousz.ami.ui

import android.database.sqlite.SQLiteException
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.longzhousz.ami.AmiViewModel
import com.longzhousz.ami.R
import com.longzhousz.ami.core.Song
import com.longzhousz.ami.core.SongLyrics
import com.longzhousz.ami.data.LocalMediaAccess
import com.longzhousz.ami.data.StoredLyricHit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private data class LyricReading(
    val title: String,
    val document: SongLyrics,
    val lineIndex: Int,
)

private fun Song.stillMatches(
    hit: StoredLyricHit,
    selected: Song,
) = lyricsVersion == hit.revision && uri == selected.uri && sourceUri == selected.sourceUri

private fun isBeyondEnd(
    timeMs: Long,
    durationMs: Long,
) = durationMs > 0 && timeMs >= durationMs

@Composable
internal fun StoredLyricResultHost(
    model: AmiViewModel,
    hit: StoredLyricHit?,
    onDismiss: () -> Unit,
) {
    var reading by remember(hit) { mutableStateOf<LyricReading?>(null) }
    val dismiss by rememberUpdatedState(onDismiss)
    val missing = stringResource(R.string.stored_lyric_changed)
    val unavailable = stringResource(R.string.stored_lyric_audio_unavailable)
    LaunchedEffect(model, hit) {
        if (hit == null) return@LaunchedEffect
        val repository = model.repository
        val song = repository.library.value.songsById[hit.songId]
        try {
            val document =
                withContext(Dispatchers.IO) {
                    repository.db.songLyrics(hit.songId, includeTranslation = false).takeIf(hit::matches)
                }
            if (song == null || document == null ||
                !model.experiences.state.value.layout
                    .showsSource("local")
            ) {
                model.showMessage(missing)
            } else {
                val time = hit.timeMs
                if (time == null || isBeyondEnd(time, song.duration)) {
                    reading = LyricReading(song.title, document, hit.lineIndex)
                    return@LaunchedEffect
                }
                val readable =
                    withContext(Dispatchers.IO) {
                        val access = LocalMediaAccess(repository.context)
                        access.canRead(song.sourceUri) && access.canOpen(song.uri)
                    }
                val current =
                    repository.library.value.songsById[hit.songId]
                        ?.takeIf { it.stillMatches(hit, song) }
                if (readable && current != null &&
                    model.experiences.state.value.layout
                        .showsSource("local") && LocalMediaAccess(repository.context).hasCurrentGrants(current)
                ) {
                    model.playStoredLyric(current, time)
                } else {
                    model.showMessage(unavailable)
                }
            }
        } catch (_: SQLiteException) {
            model.showMessage(missing)
        } catch (_: SecurityException) {
            model.showMessage(unavailable)
        }
        dismiss()
    }

    GlassDialogHost(reading) { reader ->
        GlassAlertDialog(
            onDismissRequest = dismiss,
            confirmButton = { TextButton(dismiss) { Text(stringResource(R.string.stored_lyric_close)) } },
            title = { Text(reader.title) },
            text = {
                key(reader) {
                    val scroll = rememberLazyListState(initialFirstVisibleItemIndex = reader.lineIndex)
                    LazyColumn(Modifier.fillMaxWidth().heightIn(max = 440.dp), state = scroll) {
                        itemsIndexed(reader.document.lines) { index, line ->
                            val matched = index == reader.lineIndex
                            val colors = MaterialTheme.colorScheme
                            Surface(
                                modifier = Modifier.fillMaxWidth().semantics { selected = matched },
                                shape = MaterialTheme.shapes.medium,
                                color = if (matched) colors.secondaryContainer else Color.Transparent,
                            ) {
                                Text(line.text, Modifier.padding(12.dp), style = MaterialTheme.typography.bodyLarge)
                            }
                        }
                    }
                }
            },
        )
    }
}
