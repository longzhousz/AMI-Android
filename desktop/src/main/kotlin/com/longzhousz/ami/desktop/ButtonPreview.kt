package com.longzhousz.ami.desktop

import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.longzhousz.ami.core.*
import com.longzhousz.ami.core.scenes.*
import kotlinx.coroutines.*

private enum class Selection(
    val label: String,
) {
    Sequence("buttons.sequence"),
    Pool("buttons.all"),
    Required("buttons.pins"),
    Excluded("buttons.excluded"),
    ;

    fun count(draft: SceneDraft): Int =
        when (this) {
            Sequence -> draft.tracks.size
            Pool -> draft.candidates.size
            Required -> draft.pinned.size
            Excluded -> draft.excluded.size
        }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ButtonPreview(
    model: DesktopModel,
    draft: SceneDraft,
) {
    var tab by remember(draft.id) { mutableStateOf(Selection.Sequence) }
    var query by remember(draft.id, tab) { mutableStateOf("") }
    val sequence = tab == Selection.Sequence
    val rows = if (sequence) draft.tracks else key(tab, query) { filteredCandidates(draft, tab, query) }
    val list = rememberLazyListState()
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val compact = maxHeight < 264.dp
        val pinned by remember(list, compact) {
            derivedStateOf { list.firstVisibleItemIndex > 0 || (compact && list.firstVisibleItemScrollOffset > 0) }
        }
        LaunchedEffect(tab, query) { list.scrollToItem(if (pinned && !compact) 1 else 0) }

        // Leave room for a full track even with enlarged type and a stacked player.
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.fillMaxWidth().weight(1f)) {
                LazyColumn(
                    Modifier.fillMaxSize().padding(end = 8.dp),
                    state = list,
                ) {
                    if (!compact) item(key = "title") { PreviewTitle(model, draft) }
                    stickyHeader(key = "controls") {
                        Box(Modifier.background(if (pinned) ink else Color.Transparent).padding(vertical = if (compact) 4.dp else 8.dp)) {
                            PreviewControls(model, draft, tab, query, { tab = it }, { query = it })
                        }
                    }
                    if (rows != null && rows.isEmpty()) {
                        item {
                            Hint(if (sequence) draft.emptyHint(model.data) else desktopText("buttons.searchEmpty"), Modifier.padding(16.dp))
                        }
                    }
                    itemsIndexed(rows.orEmpty(), key = { _, song -> song.ref.id }) { index, track ->
                        Candidate(model, draft, track, index.takeIf { sequence }, Modifier.animateItem())
                    }
                }
                VerticalScrollbar(rememberScrollbarAdapter(list), Modifier.align(Alignment.CenterEnd).fillMaxHeight())
            }
            PreviewActions(model, draft, tab, compact) { tab = it }
        }
    }
}

private val SceneDraft.summary: String
    get() {
        val actual = desktopText("buttons.stats").format(tracks.size, durationLabel(totalDurationMs))
        return actual + "  /  " + desktopText("buttons.target").format(spec.targetMinutes)
    }

@Composable
private fun CompactOptions(
    model: DesktopModel,
    draft: SceneDraft,
) {
    val buttons = model.buttons
    val spec = draft.spec
    MoreMenu(floating = false) { close ->
        SceneMode.entries.forEach { mode ->
            val selected = spec.mode == mode
            MenuAction(modeName(mode), if (selected) Icons.Rounded.Check else Icons.Rounded.RadioButtonUnchecked, close) {
                if (!selected) buttons.act { revise(spec.copy(mode = mode), draft.revision, it) }
            }
        }
        MenuAction(desktopText("buttons.rules"), Icons.Rounded.Tune, close) {
            if (buttons.state.value.draft === draft) buttons.openForm()
        }
        MenuAction(desktopText("buttons.discard"), Icons.Rounded.Close, close) { buttons.discard(draft) }
    }
}

@Composable
private fun PreviewTitle(
    model: DesktopModel,
    draft: SceneDraft,
) {
    val buttons = model.buttons
    val spec = draft.spec
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Tip(spec.name) {
                Text(spec.name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.subtitle1)
            }
            Hint(draft.summary)
        }
        val modes = SceneMode.entries.map(::modeName)
        Box(Modifier.width(tabWidth(modes) * modes.size + 8.dp)) {
            ModePicker(spec.mode) { mode ->
                if (mode != spec.mode) buttons.act { revise(spec.copy(mode = mode), draft.revision, it) }
            }
        }
        Symbol(Icons.Rounded.Tune, desktopText("buttons.rules"), floating = true) {
            if (buttons.state.value.draft === draft) buttons.openForm()
        }
    }
}

@Composable
private fun PreviewControls(
    model: DesktopModel,
    draft: SceneDraft,
    tab: Selection,
    query: String,
    select: (Selection) -> Unit,
    change: (String) -> Unit,
) {
    val buttons = model.buttons
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val labels = Selection.entries.map { desktopText(it.label) + " " + it.count(draft) }
        val full = tabWidth(labels) * labels.size + 8.dp <= maxWidth - 232.dp
        val titles = if (full) labels else Selection.entries.map { desktopText(if (it == Selection.Pool) "buttons.pool" else it.label) }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            SlidingTabs(titles, tab.ordinal) { select(Selection.entries[it]) }
            if (tab == Selection.Sequence) {
                Spacer(Modifier.weight(1f))
                Action(desktopText("buttons.reroll"), Icons.Rounded.Shuffle) { buttons.act { reroll(draft.revision, it) } }
            } else {
                Search(query, change, desktopText("buttons.trackSearch"), Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun PreviewActions(
    model: DesktopModel,
    draft: SceneDraft,
    tab: Selection,
    compact: Boolean,
    select: (Selection) -> Unit,
) {
    val buttons = model.buttons
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        if (compact) {
            CompactOptions(model, draft)
        } else {
            TextButton(onClick = { buttons.discard(draft) }, modifier = Modifier.heightIn(min = 48.dp)) { Text(desktopText("buttons.discard")) }
        }
        val helper =
            if (tab == Selection.Sequence) {
                draft.spec.sources.joinToString(" · ") { it.title }
            } else {
                desktopText(tab.label) + " " + tab.count(draft) + " · " + desktopText("buttons.poolHint")
            }
        val description = if (compact) draft.spec.name + " · " + draft.summary else helper
        Tip(if (compact) description + " · " + helper else helper, Modifier.weight(1f)) {
            Text(description, color = subtle, style = MaterialTheme.typography.caption, maxLines = if (compact) 1 else 2, overflow = TextOverflow.Ellipsis)
        }
        if (draft.tracks.isNotEmpty()) {
            ReadyActions(model, draft, compact)
        } else if (draft.excluded.isNotEmpty() && tab != Selection.Excluded) {
            Action(desktopText("buttons.viewExcluded"), Icons.Rounded.RemoveCircleOutline, true) { select(Selection.Excluded) }
        } else if (tab != Selection.Sequence) {
            Action(desktopText("buttons.reroll"), Icons.Rounded.Refresh, true) { buttons.act { reroll(draft.revision, it) } }
        } else {
            Action(desktopText("buttons.goLibrary"), Icons.Rounded.LibraryMusic, true) { model.navigate(Page.Library) }
        }
    }
}

@Composable
private fun ReadyActions(
    model: DesktopModel,
    draft: SceneDraft,
    compact: Boolean,
) {
    val buttons = model.buttons
    val play = { buttons.act(playback = true) { playDraft(draft.revision, it) } }
    if (compact) {
        Symbol(Icons.Rounded.PlayArrow, desktopText("buttons.current"), action = play)
    } else {
        Action(desktopText("buttons.current"), Icons.Rounded.PlayArrow, onClick = play)
    }
    Action(desktopText("buttons.save"), Icons.Rounded.Check, true) {
        if (buttons.state.value.draft === draft) {
            buttons.act {
                val success = save(draft.revision, it)
                if (success) model.notice = desktopText("buttons.savedNotice")
                success
            }
        }
    }
}

@Composable
private fun filteredCandidates(
    draft: SceneDraft,
    tab: Selection,
    query: String,
): List<SceneTrack>? {
    val tracks by produceState<List<SceneTrack>?>(null, draft.revision) {
        value =
            withContext(Dispatchers.Default) {
                val input =
                    when (tab) {
                        Selection.Sequence -> {
                            draft.tracks
                        }

                        Selection.Pool -> {
                            draft.candidates.values
                        }

                        Selection.Required -> {
                            draft.tracks.filter { it.ref in draft.pinned }
                        }

                        Selection.Excluded -> {
                            draft.excluded.map { ref ->
                                draft.candidates[ref] ?: SceneTrack(ref, desktopText("buttons.missingTitle"), "", "", 0)
                            }
                        }
                    }
                if (query.isBlank()) return@withContext input.toList()
                val search = MusicQuery(query)
                input.filter { track ->
                    ensureActive()
                    search.matches(MusicQuery.normalize(track.title + " " + track.artist + " " + track.album))
                }
            }
    }
    return tracks
}

@Composable
private fun Candidate(
    model: DesktopModel,
    draft: SceneDraft,
    track: SceneTrack,
    index: Int?,
    modifier: Modifier,
) {
    val buttons = model.buttons
    val rev = draft.revision
    val ref = track.ref
    val required = ref in draft.pinned
    val excluded = ref in draft.excluded
    val tint by animateColorAsState(if (required) tile else Color.Transparent, tween(140))
    Row(
        modifier.fillMaxWidth().background(tint, RoundedCornerShape(16.dp)).padding(horizontal = 12.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (index != null) Label((index + 1).toString(), Modifier.widthIn(min = 36.dp).padding(end = 8.dp), subtle)
        val song = remember(ref, model.data.sceneSources) { model.data.recording(ref) }
        Artwork(song, Modifier.size(48.dp))
        val subtitle = if (song == null) desktopText("buttons.missing") else track.artist + " · " + track.album
        Tip(track.title + " · " + subtitle, Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Column {
                Text(track.title, style = MaterialTheme.typography.subtitle1, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(subtitle, style = MaterialTheme.typography.caption, color = subtle, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (track.durationMs > 0) Label(durationLabel(track.durationMs), Modifier.padding(end = 8.dp), subtle)
        if (index != null) {
            Box(Modifier.size(48.dp)) {
                if (!required) {
                    Symbol(Icons.Rounded.SwapHoriz, desktopText("buttons.swap")) { buttons.act { replace(rev, ref, guard = it) } }
                }
            }
        }
        if (required || ref in draft.candidates) {
            Symbol(Icons.Rounded.PushPin, desktopText(if (required) "buttons.unpin" else "buttons.pin"), required) {
                buttons.act { pin(rev, ref, it) }
            }
        }
        if (index != null) {
            key(rev) {
                MoreMenu(floating = false, icon = Icons.Rounded.MoreVert, label = desktopText("library.more") + " · " + track.title) { close ->
                    if (index > 0) {
                        MenuAction(desktopText("buttons.up"), Icons.Rounded.KeyboardArrowUp, close) { buttons.act { move(rev, index, index - 1, it) } }
                    }
                    if (index < draft.tracks.lastIndex) {
                        MenuAction(desktopText("buttons.down"), Icons.Rounded.KeyboardArrowDown, close) { buttons.act { move(rev, index, index + 1, it) } }
                    }
                    MenuAction(desktopText("buttons.exclude"), Icons.Rounded.RemoveCircleOutline, close) { buttons.act { exclude(rev, ref, it) } }
                }
            }
        } else if (excluded) {
            Symbol(Icons.Rounded.AddCircleOutline, desktopText("buttons.include"), true) { buttons.act { include(rev, ref, it) } }
        } else {
            Symbol(Icons.Rounded.RemoveCircleOutline, desktopText("buttons.exclude")) { buttons.act { exclude(rev, ref, it) } }
        }
    }
}
