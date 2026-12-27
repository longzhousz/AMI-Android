package com.longzhousz.ami.desktop

import androidx.compose.animation.*
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.longzhousz.ami.DisplayedLyricTimes
import com.longzhousz.ami.DisplayedQueue
import com.longzhousz.ami.core.durationLabel
import com.longzhousz.ami.core.scenes.SceneState

@Composable
internal fun ColumnScope.AssistantPanel(model: DesktopModel) {
    val assistant = model.assistant
    val turn = assistant.generation
    val results = assistant.results
    val stale = results != null && !assistant.valid(results, controlState(model.player.state.collectAsState()))
    val scroll = remember(turn) { ScrollState(0) }
    Box(Modifier.weight(1f).fillMaxWidth()) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(scroll).padding(end = 7.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            when {
                assistant.welcome -> {
                    Shortcuts(model, turn)
                }

                results != null && stale -> {
                    Hint(desktopText("chat.stale"))
                    Action(desktopText("chat.refresh"), Icons.Rounded.Refresh) { assistant.refresh(results) }
                }

                results != null -> {
                    ResultRows(assistant, results)
                }

                else -> {
                    Answer(model, turn)
                }
            }
        }
        VerticalScrollbar(rememberScrollbarAdapter(scroll), Modifier.fillMaxHeight().align(Alignment.CenterEnd))
    }
    if (results != null && !stale && (results.page.nextOffset != null || results.page.previousOffset != null)) PageBar(assistant, results)
    AssistantInput(model, turn)
}

@Composable
private fun Shortcuts(
    model: DesktopModel,
    turn: Long,
) {
    val assistant = model.assistant

    fun run(command: String) = assistant.onTurn(turn) { send(command) }

    fun type(prefix: String) = assistant.onTurn(turn) { suggest(prefix) }

    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Rounded.OfflineBolt, null, Modifier.size(16.dp), accent)
        Label(desktopText("chat.local"), Modifier.padding(start = 6.dp).weight(1f), accent, true)
        Hint("Ctrl + J")
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Shortcut("chat.playlist", Icons.AutoMirrored.Rounded.QueueMusic) { run("播放队列") }
        Shortcut("chat.progress", Icons.Rounded.GraphicEq) { run("播放进度") }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Shortcut("chat.findTrack", Icons.AutoMirrored.Rounded.ManageSearch) { type("队列里找 ") }
        Shortcut("chat.findWords", Icons.Rounded.Lyrics) { type("歌词找 ") }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Shortcut("chat.mini", Icons.Rounded.PictureInPictureAlt) { run("迷你播放器") }
        Shortcut("chat.lyrics", Icons.Rounded.Subtitles) { run("桌面歌词") }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Shortcut("chat.listen", Icons.Rounded.Equalizer) { run("打开我的聆听") }
        Shortcut("handoff.title", Icons.Rounded.Devices) { run("接力播放") }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Shortcut("chat.time", Icons.Rounded.FavoriteBorder) { run("从我喜欢安排 30 分钟") }
        Shortcut("buttons.title", Icons.Rounded.Widgets) { run("打开听歌按钮") }
    }
    UndoOption(model, turn)
    Divider(color = edge)
    Hint(desktopText("chat.privacy"))
    Action(desktopText("chat.cloud"), Icons.Rounded.AutoAwesome) { type("问 AI ") }
}

@Composable
private fun RowScope.Shortcut(
    key: String,
    icon: ImageVector,
    action: () -> Unit,
) {
    Row(
        Modifier
            .weight(1f)
            .height(46.dp)
            .glass(RoundedCornerShape(15.dp))
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(onClick = action)
            .padding(horizontal = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, Modifier.size(19.dp), accent)
        Label(desktopText(key), Modifier.padding(start = 7.dp))
    }
}

@Composable
private fun UndoOption(
    model: DesktopModel,
    turn: Long,
) {
    if (model.player.undoable
            .collectAsState()
            .value != null
    ) {
        Action(desktopText("chat.undo"), Icons.AutoMirrored.Rounded.Undo) {
            model.assistant.onTurn(turn) { send("撤销队列操作") }
        }
    }
}

@Composable
private fun ColumnScope.Answer(
    model: DesktopModel,
    turn: Long,
) {
    val assistant = model.assistant
    val question = assistant.question
    if (question.isNotEmpty()) {
        Text(
            question,
            Modifier.align(Alignment.End).background(tile, glassShape).padding(13.dp, 9.dp),
            color = accent,
            fontSize = 14.sp,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
        )
    }
    if (assistant.busy) {
        LinearProgressIndicator(Modifier.fillMaxWidth().height(2.dp))
        Hint(desktopText("chat.wait"))
        return
    }
    val scenes by model.buttons.state.collectAsState()
    SelectionContainer {
        Text(assistant.replyFor(scenes.draft), lineHeight = 24.sp, fontSize = 15.sp)
    }
    val prompt = assistant.confirmation.takeUnless { assistant.draftPromptExpired(scenes.draft) }
    if (prompt != null) {
        Column(Modifier.fillMaxWidth().glass().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(prompt, lineHeight = 22.sp, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Action(desktopText("chat.confirm"), Icons.Rounded.Check, true) { assistant.onTurn(turn) { confirm() } }
                TextButton(onClick = { assistant.onTurn(turn) { cancel() } }) { Text(desktopText("chat.cancel")) }
            }
        }
    } else {
        if (model.page == Page.Buttons) ButtonShortcuts(model, turn, scenes)
        UndoOption(model, turn)
        TextButton(onClick = { assistant.onTurn(turn) { home() } }) {
            Icon(Icons.Rounded.Widgets, null, Modifier.size(17.dp))
            Text(desktopText("chat.home"), Modifier.padding(start = 6.dp))
        }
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
    Label(draft.spec.name + " · " + modeName(draft.spec.mode), color = accent)
    if (draft.tracks.isEmpty()) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Shortcut("buttons.reroll", Icons.Rounded.Refresh) { issue("重新选曲") }
            Shortcut("buttons.rules", Icons.Rounded.Tune) { issue("修改选歌条件") }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Shortcut("buttons.goLibrary", Icons.Rounded.LibraryMusic) { issue("打开音乐库") }
            Shortcut("buttons.discard", Icons.Rounded.Close) { issue("放弃听歌草稿") }
        }
        return
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Shortcut("buttons.reroll", Icons.Rounded.Shuffle) { issue("重新选曲") }
        Shortcut("buttons.current", Icons.Rounded.PlayArrow) { issue("播放这版") }
    }
    Row { Shortcut("buttons.save", Icons.Rounded.Check) { issue("保存听歌按钮") } }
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
                    Label(track.number.toString(), Modifier.width(29.dp), if (track.current) accent else subtle)
                    Column(Modifier.weight(1f)) {
                        Label(track.title, color = if (track.current) accent else Color.White, bold = true)
                        if (track.subtitle.isNotBlank()) {
                            Text(track.subtitle, color = subtle, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    if (track.current) {
                        Icon(Icons.Rounded.GraphicEq, desktopText("chat.now"), Modifier.padding(horizontal = 8.dp), tint = accent)
                    } else {
                        Symbol(Icons.AutoMirrored.Rounded.PlaylistPlay, desktopText("chat.next")) {
                            assistant.activate(results, track.number, ResultAction.Next)
                        }
                        Symbol(Icons.Rounded.RemoveCircleOutline, desktopText("chat.remove")) {
                            assistant.activate(results, track.number, ResultAction.Remove)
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
                    Label(number.toString(), Modifier.width(32.dp), subtle)
                    Column(Modifier.weight(1f)) {
                        Label(results.excerpts[index], bold = true)
                        Text(time, fontSize = 12.sp, color = accent)
                    }
                    Icon(Icons.Rounded.PlayArrow, null, Modifier.padding(horizontal = 8.dp), tint = accent)
                }
            }
        }
    }
}

private fun Modifier.resultRow(
    current: Boolean,
    label: String,
    select: () -> Unit,
): Modifier =
    fillMaxWidth()
        .clip(RoundedCornerShape(13.dp))
        .background(if (current) accent.copy(alpha = .13f) else tile)
        .pointerHoverIcon(PointerIcon.Hand)
        .clickable(onClickLabel = label, onClick = select)
        .heightIn(min = 49.dp)
        .padding(start = 9.dp, end = 2.dp, top = 4.dp, bottom = 4.dp)

@Composable
private fun PageBar(
    assistant: Assistant,
    results: AssistantResults,
) {
    val page = results.page
    val range = desktopText("chat.range").format(results.offset + 1, page.nextOffset ?: results.count, results.count)
    Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
        TextButton(onClick = { assistant.more(results, false) }, enabled = page.previousOffset != null) {
            Icon(Icons.Rounded.ChevronLeft, null, Modifier.size(16.dp))
            Text(desktopText("chat.prevPage"), fontSize = 12.sp)
        }
        Hint(range)
        TextButton(onClick = { assistant.more(results, true) }, enabled = page.nextOffset != null) {
            Text(desktopText("chat.nextPage"), fontSize = 12.sp)
            Icon(Icons.Rounded.ChevronRight, null, Modifier.size(16.dp))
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
    val focused by source.collectIsFocusedAsState()
    val ai = assistant.aiDraft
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

    AnimatedVisibility(ai) { Hint(desktopText("chat.aiPending")) }
    Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        BasicTextField(
            state = draft,
            inputTransformation = InputTransformation.maxLengthReject(8000),
            modifier =
                Modifier
                    .weight(1f)
                    .focusRequester(target)
                    .heightIn(min = 44.dp)
                    .glass(CircleShape)
                    .border(1.dp, if (focused) accent.copy(.62f) else Color.Transparent, CircleShape),
            interactionSource = source,
            textStyle = LocalTextStyle.current.copy(color = Color.White, fontSize = 14.sp),
            lineLimits = TextFieldLineLimits.SingleLine,
            cursorBrush = SolidColor(accent),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
            onKeyboardAction = { submit() },
            decorator = { field ->
                Row(Modifier.padding(horizontal = 11.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(if (ai) Icons.Rounded.AutoAwesome else Icons.Rounded.Bolt, desktopText("chat.focus"), Modifier.size(18.dp), if (ai) accent else subtle)
                    Box(Modifier.weight(1f).padding(horizontal = 7.dp), contentAlignment = Alignment.CenterStart) {
                        if (draft.text.isEmpty()) Hint(desktopText("chat.input"))
                        field()
                    }
                    if (draft.text.isNotEmpty()) {
                        Icon(
                            Icons.Rounded.Close,
                            desktopText("chat.clear"),
                            Modifier
                                .size(23.dp)
                                .clip(CircleShape)
                                .clickable { assistant.onTurn(turn) { suggest("") } }
                                .padding(3.dp),
                            subtle,
                        )
                    }
                }
            },
        )
        if (assistant.busy) {
            Symbol(Icons.Rounded.Stop, desktopText("chat.stop"), true) { assistant.onTurn(turn) { cancel() } }
        } else {
            Symbol(Icons.AutoMirrored.Rounded.Send, desktopText("chat.send"), draft.text.isNotBlank()) { submit() }
        }
    }
}
