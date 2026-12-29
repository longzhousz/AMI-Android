package com.longzhousz.ami.desktop

import androidx.compose.animation.*
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.*
import androidx.compose.material.icons.rounded.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.longzhousz.ami.DisplayedLyricTimes
import com.longzhousz.ami.DisplayedQueue
import com.longzhousz.ami.MusicSource
import com.longzhousz.ami.core.SongBrief
import com.longzhousz.ami.core.durationLabel
import com.longzhousz.ami.core.scenes.SceneState
import com.longzhousz.ami.core.similarMusicDraft
import com.longzhousz.ami.parseMusicLookup
import com.longzhousz.ami.requestsOffline
import com.longzhousz.ami.safeMusicText

@Composable
internal fun ColumnScope.AssistantPanel(model: DesktopModel) {
    val assistant = model.assistant
    val turn = assistant.generation
    val results = assistant.results
    val advice = assistant.advice.current
    val listening = assistant.listening
    val music = assistant.music.page
    val currentMusic = music?.valid(model) == true
    val stale = results != null && !assistant.valid(results, controlState(model.player.state.collectAsState()))
    val scroll = remember(turn) { ScrollState(0) }
    Box(Modifier.weight(1f).fillMaxWidth()) {
        Column(
            Modifier.fillMaxSize().verticalScroll(scroll).padding(start = 4.dp, end = 8.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            when {
                assistant.welcome -> {
                    Shortcuts(model, turn)
                }

                advice != null -> {
                    AdviceCard(model, advice, turn)
                }

                listening != null -> {
                    AssistantListening(model, listening, turn)
                }

                music != null -> {
                    if (currentMusic) {
                        key(music) { AssistantMusicRows(assistant, music) }
                    } else {
                        Hint(desktopText("music.changed"))
                    }
                }

                results != null && stale -> {
                    Hint(desktopText("chat.stale"))
                    Action(desktopText("chat.refresh"), Icons.Rounded.Refresh) { assistant.refresh(results) }
                }

                results != null -> {
                    key(results) { ResultRows(assistant, results) }
                }

                else -> {
                    Answer(model, turn)
                }
            }
        }
        VerticalScrollbar(rememberScrollbarAdapter(scroll), Modifier.fillMaxHeight().align(Alignment.CenterEnd))
    }
    AssistantPagination(assistant, results.takeUnless { stale }, music.takeIf { currentMusic })
    AssistantInput(model, turn)
}

@Composable
private fun AssistantPagination(
    assistant: Assistant,
    results: AssistantResults?,
    music: MusicPage?,
) {
    if (results != null && (results.page.nextOffset != null || results.page.previousOffset != null)) {
        val page = results.page
        val range = desktopText("chat.range").format(results.offset + 1, page.nextOffset ?: results.count, results.count)
        PageBar(range, page.previousOffset != null, page.nextOffset != null) { assistant.more(results, it) }
    }
    if (music != null && (music.previous || music.next)) {
        val turn = assistant.generation
        val range = desktopText("chat.range").format(music.offset + 1, music.end, music.matches.items.size)
        PageBar(range, music.previous, music.next) { forward ->
            assistant.onTurn(turn) { chooseMusic(music, if (forward) "下一页" else "上一页") }
        }
    }
}

@Composable
private fun Shortcuts(
    model: DesktopModel,
    turn: Long,
) {
    val assistant = model.assistant
    var expanded by remember(turn) { mutableStateOf(false) }
    val rotation by animateFloatAsState(if (expanded) 180f else 0f, tween(220))

    fun run(command: String) = assistant.onTurn(turn) { send(command) }

    fun type(prefix: String) = assistant.onTurn(turn) { suggest(prefix) }

    Row(
        Modifier.padding(top = 12.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(Icons.Rounded.AutoAwesome, null, Modifier.size(24.dp), accent)
        Text(desktopText("chat.greeting"), style = MaterialTheme.typography.h6)
    }
    FlowRow(
        Modifier.fillMaxWidth().animateContentSize(tween(220)),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Shortcut("music.find", Icons.Rounded.Search) { type("搜一下 ") }
        Shortcut("chat.progress", Icons.Rounded.GraphicEq) { run("播放进度") }
        Shortcut("chat.playlist", Icons.AutoMirrored.Rounded.QueueMusic) { run("播放队列") }
        Shortcut("chat.time", Icons.Rounded.FavoriteBorder) { run("从我喜欢安排 30 分钟") }
        if (model.hasKey) {
            Shortcut("advice.title", Icons.Rounded.AutoAwesome) { type("AI 选歌 ") }
            val track = model.active
            val similar = remember(track?.title, track?.artist) { track?.let { similarMusicDraft(it.title, it.artist) } }
            if (similar != null) Shortcut("advice.similar", Icons.Rounded.Equalizer) { type(similar) }
        }
        Shortcut("chat.listening", Icons.Rounded.GraphicEq) { run("本周听了多久") }
        Shortcut(if (expanded) "chat.less" else "chat.more", Icons.Rounded.ExpandMore, rotation) { expanded = !expanded }
        if (expanded) {
            Shortcut("music.findAlbum", Icons.Rounded.Album) { type("找专辑 ") }
            Shortcut("chat.findTrack", Icons.AutoMirrored.Rounded.ManageSearch) { type("队列里找 ") }
            Shortcut("chat.findWords", Icons.Rounded.Lyrics) { type("歌词找 ") }
            Shortcut("chat.mini", Icons.Rounded.PictureInPictureAlt) { run("迷你播放器") }
            Shortcut("chat.lyrics", Icons.Rounded.Subtitles) { run("桌面歌词") }
            Shortcut("chat.listen", Icons.Rounded.Equalizer) { run("打开我的聆听") }
            Shortcut("handoff.title", Icons.Rounded.Devices) { run("接力播放") }
            Shortcut("buttons.title", Icons.Rounded.Widgets) { run("打开听歌按钮") }
        }
    }
    UndoOption(model, turn)
    Row(
        Modifier.fillMaxWidth().padding(top = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        val source = desktopText(if (model.activeSource == MusicSource.LOCAL) "nav.local" else "nav.cloud")
        Hint(desktopText("chat.privacy").format(source), Modifier.weight(1f))
        if (model.hasKey) {
            Action(desktopText("chat.cloud"), Icons.Rounded.AutoAwesome) { type("问 AI ") }
        } else {
            Action(desktopText("chat.configure"), Icons.Rounded.Settings) { assistant.onTurn(turn) { openAiSettings() } }
        }
    }
}

/** Rewriting a missed command always stops in the editor, including when an AI key exists. */
@Composable
private fun DraftChoices(
    model: DesktopModel,
    turn: Long,
) {
    val assistant = model.assistant
    val input = assistant.question
    val search = remember(input) { parseMusicLookup("搜一下 $input")?.takeIf { it.query == input && !it.album && it.source == null } }
    val safe = remember(input) { safeMusicText(input) && !privateText.containsMatchIn(input) }

    fun type(text: String) = assistant.onTurn(turn) { suggest(text) }

    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Shortcut("chat.modify", Icons.Rounded.Edit) { type(input) }
        if (search != null) {
            Shortcut("chat.byName", Icons.Rounded.Search) { type("搜一下《$input》") }
        }
        if (model.hasKey && safe) {
            val advice = "AI 选歌 $input"
            val ask = "问 AI $input"
            if (advice.length <= 1200) Shortcut("advice.title", Icons.Rounded.AutoAwesome) { type(advice) }
            if (ask.length <= 8000) Shortcut("chat.cloud", Icons.Rounded.AutoAwesome) { type(ask) }
        }
        Shortcut("chat.home", Icons.Rounded.Widgets) { assistant.onTurn(turn) { home() } }
    }
}

@Composable
private fun Shortcut(
    key: String,
    icon: ImageVector,
    rotation: Float = 0f,
    action: () -> Unit,
) {
    val source = remember { MutableInteractionSource() }
    val shape = MaterialTheme.shapes.small
    Row(
        Modifier
            .heightIn(min = 48.dp)
            .pointerHoverIcon(PointerIcon.Hand)
            .buttonFeedback(source)
            .clip(shape)
            .background(tile)
            .focusRing(source, shape)
            .clickable(source, LocalIndication.current, role = Role.Button, onClick = action)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(icon, null, Modifier.size(20.dp).rotate(rotation), accent)
        Text(desktopText(key), style = MaterialTheme.typography.button)
    }
}

@Composable
private fun UndoOption(
    model: DesktopModel,
    turn: Long,
) {
    val undo by model.player.undoable.collectAsState()
    if (undo != null) {
        Action(desktopText("chat.undo"), Icons.AutoMirrored.Rounded.Undo) {
            model.assistant.onTurn(turn) { send("撤销队列操作") }
        }
    }
}

@Composable
private fun ColumnScope.Question(text: String) {
    var full by remember(text) { mutableStateOf(false) }
    var clipped by remember(text) { mutableStateOf(false) }
    val shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp, bottomStart = 20.dp, bottomEnd = 6.dp)
    val toggle =
        if (full || clipped) {
            Modifier.pointerHoverIcon(PointerIcon.Hand).clickable(onClickLabel = desktopText(if (full) "nav.collapse" else "nav.expand")) { full = !full }
        } else {
            Modifier
        }
    Box(Modifier.align(Alignment.End).fillMaxWidth(.86f), contentAlignment = Alignment.CenterEnd) {
        Text(
            text,
            Modifier
                .clip(shape)
                .background(tile)
                .then(toggle)
                .animateContentSize(tween(180))
                .padding(14.dp, 10.dp)
                .semantics { stateDescription = desktopText("chat.me") },
            color = foreground,
            style = MaterialTheme.typography.body2,
            maxLines = if (full) Int.MAX_VALUE else 3,
            overflow = TextOverflow.Ellipsis,
            onTextLayout = { clipped = it.hasVisualOverflow },
        )
    }
}

@Composable
private fun ColumnScope.Answer(
    model: DesktopModel,
    turn: Long,
) {
    val assistant = model.assistant
    val question = assistant.question
    if (question.isNotEmpty()) Question(question)
    if (assistant.busy) {
        LinearProgressIndicator(Modifier.fillMaxWidth().height(2.dp))
        Hint(desktopText("chat.wait"))
        return
    }
    val scenes by model.buttons.state.collectAsState()
    val reply = assistant.replyFor(scenes.draft)
    if (reply.isNotBlank()) {
        SelectionContainer {
            Text(
                reply,
                Modifier.background(raisedPanel, RoundedCornerShape(20.dp)).padding(14.dp, 10.dp).semantics {
                    stateDescription = Panel.Assistant.title
                    liveRegion = LiveRegionMode.Polite
                },
                color = foreground,
                style = MaterialTheme.typography.body1,
            )
        }
    }
    if (assistant.unmatched) {
        DraftChoices(model, turn)
        return
    }
    val prompt = assistant.confirmation.takeUnless { assistant.draftPromptExpired(scenes.draft) }
    if (prompt != null) {
        Column(Modifier.fillMaxWidth().background(tile, RoundedCornerShape(20.dp)).padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(prompt, style = MaterialTheme.typography.subtitle1)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Action(desktopText("chat.confirm"), Icons.Rounded.Check, true) { assistant.onTurn(turn) { confirm() } }
                TextButton(onClick = { assistant.onTurn(turn) { cancel() } }, modifier = Modifier.heightIn(min = 48.dp)) { Text(desktopText("chat.cancel")) }
            }
        }
    } else {
        if (assistant.canFollowUp) {
            Action(desktopText("chat.followUp"), Icons.AutoMirrored.Rounded.Reply) { assistant.onTurn(turn) { suggest("追问 AI ") } }
        }
        AiRecovery(model, turn)
        MusicLoginAction(model, turn)
        if (model.page == Page.Buttons) ButtonShortcuts(model, turn, scenes)
        UndoOption(model, turn)
    }
}

@Composable
internal fun MusicLoginAction(
    model: DesktopModel,
    turn: Long,
) {
    val assistant = model.assistant
    if (assistant.music.loginRequired && model.cloudUser == null && !model.cloudBusy) {
        Action(desktopText("login.open"), Icons.Rounded.AccountCircle) { assistant.onTurn(turn) { openMusicLogin() } }
    }
}

@Composable
private fun ButtonShortcuts(
    model: DesktopModel,
    turn: Long,
    state: SceneState,
) {
    val buttons = model.buttons
    val draft = state.draft ?: return
    if (state.busy || buttons.form != null) return

    fun issue(command: String) {
        model.assistant.onTurn(turn) {
            if (buttons.state.value.draft === draft && buttons.form == null) send(command)
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Label(draft.spec.name + " · " + modeName(draft.spec.mode), bold = true)
        Hint(draft.spec.sources.joinToString(" · ") { it.title } + " · " + desktopText("buttons.target").format(draft.spec.targetMinutes))
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Shortcut("buttons.reroll", Icons.Rounded.Refresh) { issue("重新选曲") }
        if (draft.tracks.isEmpty()) {
            Shortcut("buttons.rules", Icons.Rounded.Tune) { issue("修改选歌条件") }
            Shortcut("buttons.goLibrary", Icons.Rounded.LibraryMusic) { issue("打开音乐库") }
            Shortcut("buttons.discard", Icons.Rounded.Close) { issue("放弃听歌草稿") }
        } else {
            Shortcut("buttons.current", Icons.Rounded.PlayArrow) { issue("播放这版") }
            Shortcut("buttons.save", Icons.Rounded.Check) { issue("保存听歌按钮") }
        }
    }
}

@Composable
private fun ResultRows(
    assistant: Assistant,
    results: AssistantResults,
) {
    when (val page = results.page) {
        is DisplayedQueue -> {
            Label(
                desktopText(if (page.query.isEmpty()) "chat.playlist" else "chat.results").format(page.query),
                color = accent,
                bold = true,
            )
            page.tracks.forEach { track ->
                val play = desktopText("chat.play").format(track.number)
                Row(
                    Modifier.resultRow(track.current, play) { assistant.activate(results, track.number) },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Label(track.number.toString(), Modifier.widthIn(min = 32.dp).padding(end = 8.dp), if (track.current) accent else subtle)
                    Column(Modifier.weight(1f)) {
                        Label(track.title, color = if (track.current) accent else foreground, bold = true)
                        if (track.subtitle.isNotBlank()) {
                            Text(track.subtitle, color = subtle, style = MaterialTheme.typography.caption, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    if (track.current) {
                        Icon(Icons.Rounded.GraphicEq, desktopText("chat.now"), Modifier.padding(horizontal = 8.dp), tint = accent)
                    } else {
                        MoreMenu(floating = false, icon = Icons.Rounded.MoreVert, label = desktopText("library.more") + " · " + track.title) { close ->
                            MenuAction(desktopText("chat.next"), Icons.AutoMirrored.Rounded.PlaylistPlay, close) {
                                assistant.activate(results, track.number, ResultAction.Next)
                            }
                            MenuAction(desktopText("chat.remove"), Icons.Rounded.RemoveCircleOutline, close) {
                                assistant.activate(results, track.number, ResultAction.Remove)
                            }
                        }
                    }
                }
            }
        }

        is DisplayedLyricTimes -> {
            Label(desktopText("chat.lyricResults").format(page.query), color = accent, bold = true)
            page.positions.forEachIndexed { index, position ->
                val number = page.offset + index + 1
                val time = durationLabel(position)
                Row(
                    Modifier.resultRow(false, desktopText("chat.jump").format(time)) { assistant.activate(results, number) },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Label(number.toString(), Modifier.widthIn(min = 32.dp).padding(end = 8.dp), subtle)
                    Column(Modifier.weight(1f)) {
                        Label(results.excerpts[index], bold = true)
                        Hint(time)
                    }
                    Icon(Icons.Rounded.PlayArrow, null, Modifier.padding(horizontal = 8.dp), tint = accent)
                }
            }
        }
    }
}

@Composable
internal fun Modifier.resultRow(
    current: Boolean,
    label: String,
    enabled: Boolean = true,
    select: () -> Unit,
): Modifier {
    val source = remember { MutableInteractionSource() }
    val shape = MaterialTheme.shapes.small
    return fillMaxWidth()
        .clip(shape)
        .then(if (current) Modifier.background(tile).semantics { selected = true } else Modifier)
        .focusRing(source, shape)
        .then(if (enabled) Modifier.pointerHoverIcon(PointerIcon.Hand).clickable(source, LocalIndication.current, onClickLabel = label, role = Role.Button, onClick = select) else Modifier.semantics { disabled() })
        .heightIn(min = 52.dp)
        .padding(start = 12.dp, end = 2.dp, top = 2.dp, bottom = 2.dp)
}

@Composable
private fun PageBar(
    range: String,
    previous: Boolean,
    next: Boolean,
    move: (Boolean) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().padding(top = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        IconButton(onClick = { move(false) }, enabled = previous) {
            Icon(Icons.Rounded.ChevronLeft, desktopText("chat.prevPage"))
        }
        Hint(range, Modifier.padding(horizontal = 12.dp))
        IconButton(onClick = { move(true) }, enabled = next) {
            Icon(Icons.Rounded.ChevronRight, desktopText("chat.nextPage"))
        }
    }
}

@Composable
private fun AssistantInput(
    model: DesktopModel,
    turn: Long,
) {
    val assistant = model.assistant
    val draft = assistant.draft
    val target = remember { FocusRequester() }
    val focus = LocalFocusManager.current
    val source = remember { MutableInteractionSource() }
    val ai = assistant.aiDraft
    val online = assistant.searchesOnline
    LaunchedEffect(assistant.focusRevision) {
        if (model.panel == Panel.Assistant && model.handoff == null && model.dialog == null) target.requestFocus()
    }

    fun submit() {
        assistant.onTurn(turn) {
            if (busy || draft.text.isBlank()) return@onTurn
            focus.clearFocus()
            this.submit()
        }
    }

    val focused by source.collectIsFocusedAsState()
    val outline by animateColorAsState(if (focused) accent else edge, tween(180))
    val shape = RoundedCornerShape(26.dp)
    val input = draft.text.toString().trimStart()
    val notice =
        when {
            ai && requestsOffline(input) -> "chat.offlinePending"
            ai && assistant.followUpDraft -> if (assistant.canFollowUp) "chat.followPending" else "chat.expired"
            ai && SongBrief.starts(input) -> "advice.pending"
            ai -> "chat.aiPending"
            online -> "music.remote"
            else -> null
        }
    AnimatedContent(notice, label = "assistant privacy notice") { text ->
        if (text != null) Hint(desktopText(text), Modifier.padding(start = 12.dp, top = 8.dp).semantics { liveRegion = LiveRegionMode.Polite })
    }
    Row(
        Modifier
            .fillMaxWidth()
            .padding(top = 8.dp)
            .background(raisedPanel.copy(alpha = .82f), shape)
            .border(1.dp, outline, shape)
            .padding(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BasicTextField(
            state = draft,
            inputTransformation = InputTransformation.maxLengthReject(8000),
            modifier =
                Modifier
                    .weight(1f)
                    .focusRequester(target)
                    .semantics { contentDescription = desktopText("chat.focus") },
            interactionSource = source,
            textStyle = MaterialTheme.typography.body1.copy(color = foreground),
            lineLimits = TextFieldLineLimits.SingleLine,
            cursorBrush = SolidColor(accent),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
            onKeyboardAction = { submit() },
            decorator = { field ->
                Box(
                    Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 12.dp, vertical = 8.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    if (draft.text.isEmpty()) {
                        Text(desktopText("chat.focus"), color = subtle, style = MaterialTheme.typography.body1, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    field()
                }
            },
        )
        if (draft.text.isNotEmpty()) {
            ClearDraft(desktopText("chat.clear"), 48.dp) { assistant.onTurn(turn) { suggest("") } }
        }
        when {
            assistant.busy -> Symbol(Icons.Rounded.Stop, desktopText("chat.stop"), true) { assistant.onTurn(turn) { cancel() } }
            draft.text.isNotBlank() -> Symbol(Icons.AutoMirrored.Rounded.Send, desktopText("chat.send"), true) { submit() }
            else -> IconButton(onClick = {}, enabled = false) { Icon(Icons.AutoMirrored.Rounded.Send, desktopText("chat.send")) }
        }
    }
}
