package com.longzhousz.ami.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.longzhousz.ami.R
import com.longzhousz.ami.core.LYRIC_QUERY_LIMIT
import com.longzhousz.ami.core.LyricLine
import com.longzhousz.ami.core.LyricPosition
import com.longzhousz.ami.core.durationLabel
import com.longzhousz.ami.core.experience.ExperienceLayout
import com.longzhousz.ami.core.findLyricPositions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun lyricSearchAction(
    open: MutableState<Boolean>,
    layout: ExperienceLayout,
    actions: PlayerActions,
    lines: List<LyricLine>,
    duration: Long,
    cover: String?,
    onSeek: (Long) -> Unit,
): (() -> Unit)? {
    val first = lines.firstOrNull()?.time
    if (!layout.hasControl("player_more") || actions.external || !actions.canSeek || first == null || first !in 0 until duration) {
        if (open.value) SideEffect { open.value = false }
        return null
    }
    if (open.value) {
        PlayerLyricSearch(lines, duration, cover.takeIf { layout.hasControl("player_glow") }, { open.value = false }, onSeek)
    }
    return { open.value = true }
}

@Composable
private fun PlayerLyricSearch(
    lines: List<LyricLine>,
    duration: Long,
    cover: String?,
    onDismiss: () -> Unit,
    onSeek: (Long) -> Unit,
) {
    PlayerListSheet("lyric-search", cover, onDismiss) { close, closing ->
        var input by rememberSaveable { mutableStateOf("") }
        val focus = remember { FocusRequester() }
        val manager = LocalFocusManager.current
        LaunchedEffect(Unit) { focus.requestFocus() }
        Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ActionIcon(Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.library_search_collapse), close)
                LibrarySearchField(
                    input,
                    { input = it.take(LYRIC_QUERY_LIMIT).dropLastWhile(Char::isHighSurrogate) },
                    focus,
                    stringResource(R.string.player_lyric_hint),
                    "lyric-search-input",
                    Modifier.weight(1f),
                ) { manager.clearFocus() }
            }
            val query = input.trim()
            key(lines, duration, query) {
                if (query.isEmpty()) {
                    SearchEmpty(stringResource(R.string.player_lyric_search_help))
                } else {
                    val matches by produceState<List<LyricPosition>?>(null) {
                        value = withContext(Dispatchers.Default) { findLyricPositions(lines, query, duration).hits }
                    }
                    LyricResults(matches, lines, query, closing) { time ->
                        manager.clearFocus()
                        onSeek(time)
                        close()
                    }
                }
            }
        }
    }
}

@Composable
private fun LyricResults(
    hits: List<LyricPosition>?,
    lines: List<LyricLine>,
    query: String,
    closing: Boolean,
    onSeek: (Long) -> Unit,
) {
    when {
        hits == null -> {
            LinearProgressIndicator(Modifier.fillMaxWidth())
        }

        hits.isEmpty() -> {
            SearchEmpty(stringResource(R.string.player_lyric_empty))
        }

        else -> {
            LazyColumn(Modifier.fillMaxSize().testTag("lyric-search-results"), contentPadding = PaddingValues(bottom = 24.dp)) {
                item { SearchGroupHeading(stringResource(R.string.player_lyric_count, hits.size)) }
                items(hits, key = { it.line }) { hit ->
                    val time = durationLabel(hit.timeMs)
                    val text = lines[hit.line].text
                    val style = SpanStyle(fontWeight = FontWeight.Bold, background = MaterialTheme.colorScheme.primary.copy(alpha = .2f))
                    val excerpt =
                        remember(hit, text, query, style) {
                            buildAnnotatedString {
                                val prefix = (hit.matchStart - 12).coerceAtLeast(0)
                                val start = if (prefix > 0 && text[prefix].isLowSurrogate()) prefix - 1 else prefix
                                if (start > 0) append("…")
                                append(text, start, hit.matchStart)
                                val mark = length
                                val end = hit.matchStart + query.length
                                append(text, hit.matchStart, end)
                                addStyle(style, mark, length)
                                val limit = end + minOf(100, text.length - end)
                                val until = if (limit < text.length && text[limit].isLowSurrogate()) limit - 1 else limit
                                append(text, end, until)
                                if (until < text.length) append("…")
                            }
                        }
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .testTag("lyric-hit-" + hit.line)
                            .clickable(!closing, stringResource(R.string.player_lyric_go, time), Role.Button) { onSeek(hit.timeMs) }
                            .heightIn(min = 56.dp)
                            .padding(vertical = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(time, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(excerpt, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, maxLines = 3, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}
