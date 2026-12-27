package com.longzhousz.ami.desktop

import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
}

@Composable
internal fun ButtonPreview(
    model: DesktopModel,
    draft: SceneDraft,
) {
    val buttons = model.buttons
    var tab by remember(draft.id) { mutableStateOf(Selection.Sequence) }
    var query by remember(tab) { mutableStateOf("") }
    val spec = draft.spec
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(spec.name, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                val actual = desktopText("buttons.stats").format(draft.tracks.size, durationLabel(draft.totalDurationMs))
                Hint(actual + "  /  " + desktopText("buttons.target").format(spec.targetMinutes))
            }
            Box(Modifier.width(222.dp)) {
                ModePicker(spec.mode) { mode ->
                    if (mode != spec.mode) buttons.act { revise(spec.copy(mode = mode), draft.revision, it) }
                }
            }
            Action(desktopText("buttons.rules"), Icons.Rounded.Tune) {
                if (buttons.state.value.draft === draft) buttons.openForm()
            }
        }
        Row(Modifier.fillMaxWidth().height(42.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            Selection.entries.forEach { choice ->
                val count =
                    when (choice) {
                        Selection.Sequence -> draft.tracks.size
                        Selection.Pool -> draft.candidates.size
                        Selection.Required -> draft.pinned.size
                        Selection.Excluded -> draft.excluded.size
                    }
                val selected = choice == tab
                val source = remember { MutableInteractionSource() }
                val background by animateColorAsState(if (selected) accent.copy(.17f) else tile, tween(140))
                Text(
                    desktopText(choice.label) + " " + count,
                    Modifier
                        .clip(CircleShape)
                        .background(background)
                        .focusRing(source)
                        .selectable(selected, source, LocalIndication.current, role = Role.Tab) { tab = choice }
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    color = if (selected) Color.White else subtle,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                    fontSize = 13.sp,
                    maxLines = 1,
                )
            }
            if (tab == Selection.Sequence) {
                Spacer(Modifier.weight(1f))
                Action(desktopText("buttons.reroll"), Icons.Rounded.Shuffle) { buttons.act { reroll(draft.revision, it) } }
            } else {
                Search(query, { query = it }, desktopText("buttons.trackSearch"), Modifier.weight(1f))
            }
        }
        CandidateList(model, draft, tab, query, Modifier.fillMaxWidth().weight(1f))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            TextButton(onClick = { buttons.discard(draft) }) { Text(desktopText("buttons.discard")) }
            val helper = if (tab == Selection.Sequence) spec.sources.joinToString(" · ") { it.title } else desktopText("buttons.poolHint")
            Text(helper, Modifier.weight(1f), color = subtle, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (draft.tracks.isNotEmpty()) {
                ReadyActions(model, draft)
            } else if (draft.excluded.isNotEmpty() && tab != Selection.Excluded) {
                Action(desktopText("buttons.viewExcluded"), Icons.Rounded.RemoveCircleOutline, true) { tab = Selection.Excluded }
            } else if (tab != Selection.Sequence) {
                Action(desktopText("buttons.reroll"), Icons.Rounded.Refresh, true) { buttons.act { reroll(draft.revision, it) } }
            } else {
                Action(desktopText("buttons.goLibrary"), Icons.Rounded.LibraryMusic, true) { model.navigate(Page.Library) }
            }
        }
    }
}

@Composable
private fun ReadyActions(
    model: DesktopModel,
    draft: SceneDraft,
) {
    val buttons = model.buttons
    Action(desktopText("buttons.current"), Icons.Rounded.PlayArrow) { buttons.act(playback = true) { playDraft(draft.revision, it) } }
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
private fun CandidateList(
    model: DesktopModel,
    draft: SceneDraft,
    tab: Selection,
    query: String,
    modifier: Modifier,
) {
    val sequence = tab == Selection.Sequence
    val rows = if (sequence) draft.tracks else filteredCandidates(draft, tab, query)
    val list = rememberLazyListState()
    LaunchedEffect(tab, query) { list.scrollToItem(0) }
    Box(modifier.glass().padding(8.dp)) {
        if (rows.isEmpty()) {
            Hint(if (sequence) draft.emptyHint(model.data) else desktopText("buttons.searchEmpty"), Modifier.align(Alignment.Center))
        }
        LazyColumn(Modifier.fillMaxSize().padding(end = 7.dp), state = list, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            itemsIndexed(rows, key = { _, song -> song.ref.id }) { index, track ->
                Candidate(model, draft, track, index.takeIf { sequence }, Modifier.animateItem())
            }
        }
        VerticalScrollbar(rememberScrollbarAdapter(list), Modifier.align(Alignment.CenterEnd).fillMaxHeight())
    }
}

@Composable
private fun filteredCandidates(
    draft: SceneDraft,
    tab: Selection,
    query: String,
): List<SceneTrack> {
    val tracks by produceState<List<SceneTrack>>(emptyList(), draft.revision, tab, query) {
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
    val tint by animateColorAsState(if (required) accent.copy(.12f) else tile, tween(140))
    Row(
        modifier.fillMaxWidth().background(tint, RoundedCornerShape(13.dp)).padding(9.dp, 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (index != null) Label((index + 1).toString(), Modifier.width(34.dp), subtle)
        val song = remember(ref, model.data.sceneSources) { model.data.recording(ref) }
        Artwork(song, Modifier.size(36.dp))
        Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
            Label(track.title, bold = true)
            val subtitle = if (song == null) desktopText("buttons.missing") else track.artist + " · " + track.album
            Text(subtitle, color = subtle, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (track.durationMs > 0) Label(durationLabel(track.durationMs), Modifier.padding(end = 8.dp), subtle)
        if (index != null) {
            if (index > 0) {
                Symbol(Icons.Rounded.KeyboardArrowUp, desktopText("buttons.up")) { buttons.act { move(rev, index, index - 1, it) } }
            } else {
                Spacer(Modifier.width(38.dp))
            }
            if (index < draft.tracks.lastIndex) {
                Symbol(Icons.Rounded.KeyboardArrowDown, desktopText("buttons.down")) { buttons.act { move(rev, index, index + 1, it) } }
            } else {
                Spacer(Modifier.width(38.dp))
            }
            if (!required) {
                Symbol(Icons.Rounded.SwapHoriz, desktopText("buttons.swap")) { buttons.act { replace(rev, ref, guard = it) } }
            } else {
                Spacer(Modifier.width(38.dp))
            }
        }
        if (required || ref in draft.candidates) {
            Symbol(Icons.Rounded.PushPin, desktopText(if (required) "buttons.unpin" else "buttons.pin"), required) {
                buttons.act { pin(rev, ref, it) }
            }
        }
        if (excluded) {
            Symbol(Icons.Rounded.AddCircleOutline, desktopText("buttons.include"), true) { buttons.act { include(rev, ref, it) } }
        } else {
            Symbol(Icons.Rounded.RemoveCircleOutline, desktopText("buttons.exclude")) { buttons.act { exclude(rev, ref, it) } }
        }
    }
}
