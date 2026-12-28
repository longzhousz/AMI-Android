package com.longzhousz.ami.desktop

import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.*
import androidx.compose.material.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.*
import androidx.compose.material.icons.rounded.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.longzhousz.ami.acceptsPreview
import com.longzhousz.ami.core.*
import com.longzhousz.ami.core.scenes.*
import com.longzhousz.ami.motion.ActionState
import kotlinx.coroutines.*

@Composable
internal fun SceneBoard(model: DesktopModel) {
    val buttons = model.buttons
    val state by buttons.state.collectAsState()
    val form = buttons.form
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(9.dp)) {
        if (!state.ready || (state.busy && form == null)) LinearProgressIndicator(Modifier.fillMaxWidth().height(2.dp))
        state.error?.let { message ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .background(tile, RoundedCornerShape(11.dp))
                    .padding(10.dp, 6.dp)
                    .semantics { this.error(message) },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(Icons.Rounded.ErrorOutline, null, Modifier.size(18.dp))
                Text(message, color = MaterialTheme.colors.error, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
        AnimatedContent<Any?>(
            targetState = form ?: state.draft,
            modifier = Modifier.fillMaxWidth().weight(1f),
            contentKey = { if (it is SceneDraft) it.id else it },
            transitionSpec = {
                (fadeIn(tween(170)) + slideInHorizontally(tween(220)) { it / 16 }) togetherWith fadeOut(tween(100))
            },
        ) { target ->
            when (target) {
                is ButtonForm -> ButtonSettings(model, target)
                is SceneDraft -> ButtonPreview(model, target)
                else -> if (state.ready) SavedButtons(model, state.saved)
            }
        }
    }
}

@Composable
private fun SavedButtons(
    model: DesktopModel,
    saved: List<SavedScene>,
) {
    if (saved.isEmpty()) {
        Column(
            Modifier
                .fillMaxSize()
                .lens()
                .verticalScroll(rememberScrollState())
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(13.dp, Alignment.CenterVertically),
        ) {
            Box(Modifier.size(68.dp).glass(CircleShape), contentAlignment = Alignment.Center) {
                Icon(Icons.Rounded.Widgets, null, Modifier.size(34.dp), accent)
            }
            Text(desktopText("buttons.hint"), fontWeight = FontWeight.Bold, fontSize = 19.sp)
            Hint(desktopText("buttons.examples"))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Action(desktopText("buttons.new"), Icons.Rounded.Add, true, model.buttons::openForm)
                Action(desktopText("buttons.try"), Icons.Rounded.AutoAwesome) {
                    model.show(Panel.Assistant)
                    model.assistant.suggest(desktopText("buttons.sample"))
                }
            }
        }
        return
    }
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(15.dp)) {
            Action(desktopText("buttons.new"), Icons.Rounded.Add, true, model.buttons::openForm)
            Hint(desktopText("buttons.note"), Modifier.weight(1f))
        }
        LazyVerticalGrid(
            GridCells.Adaptive(286.dp),
            modifier = Modifier.fillMaxWidth().weight(1f),
            horizontalArrangement = Arrangement.spacedBy(13.dp),
            verticalArrangement = Arrangement.spacedBy(13.dp),
        ) {
            items(saved, key = { it.id }) { scene ->
                SavedButton(model, scene)
            }
        }
    }
}

@Composable
private fun SavedButton(
    model: DesktopModel,
    scene: SavedScene,
) {
    val buttons = model.buttons
    val spec = scene.spec
    val first = model.data.recording(scene.tracks.first().ref)

    fun play() {
        if (!buttons.editing &&
            buttons.state.value.saved
                .any { it === scene }
        ) {
            buttons.act(playback = true) { play(scene.id, it) }
        }
    }
    Column(
        Modifier
            .fillMaxWidth()
            .glass()
            .background(Brush.horizontalGradient(listOf(first?.sleeveTint()?.copy(.16f) ?: tile, Color.Transparent)))
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(onClickLabel = desktopText("buttons.play"), onClick = ::play)
            .padding(15.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Artwork(first, Modifier.size(60.dp), 14.dp)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Label(spec.name, bold = true)
                if (spec.mode == SceneMode.FIXED) {
                    Hint(desktopText("buttons.stats").format(scene.tracks.size, durationLabel(scene.totalDurationMs)))
                } else {
                    Hint(desktopText("buttons.target").format(spec.targetMinutes))
                }
            }
            Symbol(Icons.Rounded.PlayArrow, desktopText("buttons.play"), true, action = ::play)
        }
        Label(spec.sources.joinToString(" · ") { it.title }, color = subtle)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(modeName(spec.mode), Modifier.background(tile, CircleShape).padding(9.dp, 5.dp), color = accent, fontSize = 12.sp)
            Spacer(Modifier.weight(1f))
            Symbol(Icons.Rounded.Edit, desktopText("buttons.edit")) { buttons.edit(scene) }
            Symbol(Icons.Rounded.DeleteOutline, desktopText("buttons.delete")) { buttons.delete(scene) }
        }
    }
}

internal fun modeName(mode: SceneMode) = desktopText(if (mode == SceneMode.FIXED) "buttons.fixed" else "buttons.fresh")

@Composable
private fun ButtonSettings(
    model: DesktopModel,
    input: ButtonForm,
) {
    val buttons = model.buttons
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Column(
                Modifier
                    .width(268.dp)
                    .fillMaxHeight()
                    .glass()
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(13.dp),
            ) {
                ButtonField(input.name, "buttons.fieldName", "buttons.nameHint", 80)
                ButtonField(input.minutes, "buttons.minutes", null, 3)
                Label(desktopText("buttons.mode"), bold = true)
                ModePicker(input.mode) { input.mode = it }
                Hint(desktopText(if (input.mode == SceneMode.FIXED) "buttons.fixedNote" else "buttons.dynamicNote"))
            }
            SourcePicker(model, input, Modifier.weight(1f).fillMaxHeight())
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            TextButton(onClick = buttons::closeForm) { Text(desktopText("buttons.back")) }
            Label(input.sources.joinToString(" · ") { it.title }, Modifier.weight(1f), subtle)
            val pending by buttons.pending.collectAsState()
            val editor by buttons.state.collectAsState()
            DropAction(
                desktopText("buttons.preview"),
                desktopText("buttons.preparing"),
                if (input.spec() == pending) ActionState.Pending else ActionState.Idle,
                enabled = editor.acceptsPreview(pending),
            ) { buttons.preview(input) }
        }
    }
}

@Composable
private fun ButtonField(
    state: TextFieldState,
    label: String,
    hint: String?,
    limit: Int,
) {
    val title = desktopText(label)
    val source = remember { MutableInteractionSource() }
    val shape = RoundedCornerShape(13.dp)
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Label(title, bold = true)
        BasicTextField(
            state,
            modifier =
                Modifier
                    .fillMaxWidth()
                    .height(40.dp)
                    .glass(shape)
                    .focusRing(source, shape)
                    .semantics { contentDescription = title },
            interactionSource = source,
            inputTransformation =
                InputTransformation.maxLengthReject(limit).then {
                    if (hint == null && asCharSequence().any { !it.isDigit() }) revertAllChanges()
                },
            lineLimits = TextFieldLineLimits.SingleLine,
            cursorBrush = SolidColor(accent),
            textStyle = LocalTextStyle.current.copy(color = Color.White, fontSize = 15.sp),
            decorator = { field ->
                Box(Modifier.padding(horizontal = 11.dp), contentAlignment = Alignment.CenterStart) {
                    if (state.text.isBlank() && hint != null) Hint(desktopText(hint))
                    field()
                }
            },
        )
    }
}

@Composable
internal fun ModePicker(
    mode: SceneMode,
    select: (SceneMode) -> Unit,
) {
    Row(Modifier.fillMaxWidth().glass(CircleShape).padding(3.dp)) {
        SceneMode.entries.forEach { choice ->
            val selected = choice == mode
            val source = remember { MutableInteractionSource() }
            val bg by animateColorAsState(if (selected) accent else Color.Transparent, tween(165))
            Box(
                Modifier
                    .weight(1f)
                    .height(32.dp)
                    .clip(CircleShape)
                    .background(bg)
                    .focusRing(source, inverse = selected)
                    .selectable(selected, source, LocalIndication.current, role = Role.RadioButton) { select(choice) },
                contentAlignment = Alignment.Center,
            ) {
                Text(modeName(choice), color = if (selected) ink else Color.White, fontSize = 13.sp)
            }
        }
    }
}

private fun SceneSourceRef.sameSource(other: SceneSourceRef) = kind == other.kind && id == other.id && source == other.source && owner == other.owner

@Composable
private fun SourcePicker(
    model: DesktopModel,
    input: ButtonForm,
    modifier: Modifier,
) {
    val data = model.data
    val sources by produceState<List<SceneSourceRef>?>(null, data.sceneSources) {
        value = model.buttons.controller.sources(SceneSource.LOCAL)
    }
    var query by remember { mutableStateOf("") }
    val chosen = input.sources.toList()
    val rows by produceState<List<SceneSourceRef>>(emptyList(), sources, query, chosen) {
        val all = sources.orEmpty()
        value =
            withContext(Dispatchers.Default) {
                val search = MusicQuery(query)
                val missing = chosen.filterNot { original -> all.any(original::sameSource) }
                val matches = if (query.isBlank()) all else all.filter { search.matches(MusicQuery.normalize(data.sceneSources.description(it))) }
                missing + matches
            }
    }
    Column(modifier.glass().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Label(desktopText("buttons.sourceCount").format(chosen.size), bold = true)
        Search(query, { query = it }, desktopText("buttons.search"), Modifier.fillMaxWidth())
        if (sources == null) {
            Hint(desktopText("buttons.loading"))
        } else if (rows.isEmpty()) {
            Hint(desktopText("buttons.searchEmpty"))
        }
        val scroll = rememberLazyListState()
        LaunchedEffect(query) { scroll.scrollToItem(0) }
        Box(Modifier.weight(1f)) {
            LazyColumn(Modifier.fillMaxSize().padding(end = 7.dp), state = scroll, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                items(rows, key = { it.kind.name + it.id }) { source ->
                    val active = chosen.firstOrNull(source::sameSource)
                    val missing = active != null && sources?.none(source::sameSource) == true
                    SourceItem(source, active != null, missing) {
                        when {
                            active != null -> input.sources.remove(active)
                            input.sources.size >= 24 -> model.notice = desktopText("buttons.sourceLimit")
                            input.sources.none(source::sameSource) -> input.sources.add(source)
                        }
                    }
                }
            }
            VerticalScrollbar(rememberScrollbarAdapter(scroll), Modifier.fillMaxHeight().align(Alignment.CenterEnd))
        }
    }
}

@Composable
private fun SourceItem(
    source: SceneSourceRef,
    selected: Boolean,
    missing: Boolean,
    toggle: () -> Unit,
) {
    val icon =
        when (source.kind) {
            SceneSourceKind.ALBUM -> Icons.Rounded.Album
            SceneSourceKind.PLAYLIST -> Icons.AutoMirrored.Rounded.QueueMusic
            SceneSourceKind.FAVORITES -> Icons.Rounded.Favorite
        }
    val type =
        when (source.kind) {
            SceneSourceKind.ALBUM -> "buttons.album"
            SceneSourceKind.PLAYLIST -> "buttons.playlist"
            SceneSourceKind.FAVORITES -> "buttons.local"
        }
    val background by animateColorAsState(if (selected) accent.copy(.15f) else tile, tween(130))
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(background)
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(onClick = toggle)
            .padding(12.dp, 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(11.dp),
    ) {
        Icon(icon, null, Modifier.size(20.dp), if (selected) accent else subtle)
        Label(source.title, Modifier.weight(1f), bold = selected)
        Hint(desktopText(if (missing) "buttons.unavailable" else type))
        Icon(if (selected) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked, null, Modifier.size(19.dp), if (selected) accent else subtle)
    }
}
