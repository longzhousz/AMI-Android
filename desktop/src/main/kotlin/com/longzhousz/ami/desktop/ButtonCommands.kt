package com.longzhousz.ami.desktop

import com.longzhousz.ami.COMMAND_NUMBER
import com.longzhousz.ami.commandNumber
import com.longzhousz.ami.core.Song
import com.longzhousz.ami.core.scenes.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

/** Explicit local commands. Selecting a named source produces a draft, never a replacement queue. */
internal class ButtonCommands(
    private val model: DesktopModel,
    private val assistant: Assistant,
) {
    private val buttons get() = model.buttons
    private val state get() = buttons.state.value
    private val playback get() = model.player.state.value

    suspend fun handle(request: String): String? {
        val text = request.replace('“', '「').replace('”', '」')
        if (text in navigation) return open(text)
        val creation = createCommand.matchEntire(text)
        val saved = savedCommand.matchEntire(text)
        val track = trackCommand.matchEntire(text)
        val revision = revisionCommand.matchEntire(text)
        if (creation == null && saved == null && track == null && revision == null && text !in draftCommands) return null
        buttons.state.first { it.ready }
        if (!model.sourcesReady || state.busy) return desktopText("buttons.busy")
        if (creation != null) return create(creation)
        if (saved != null) return savedButton(saved)
        val draft = state.draft?.takeIf { buttons.form == null } ?: return desktopText("buttons.noDraft")
        return when {
            track != null -> change(draft, track)
            revision != null -> reviseDraft(draft, revision)
            else -> draftCommand(draft, text)
        }
    }

    private fun open(text: String): String {
        model.navigate(Page.Buttons)
        if (text != "新建听歌按钮") return desktopText("buttons.commandHelp")
        if (buttons.editing) return desktopText("buttons.exists")
        buttons.openForm()
        return desktopText("buttons.newReady")
    }

    private suspend fun reviseDraft(
        draft: SceneDraft,
        command: MatchResult,
    ): String {
        val (title, index, minutes, name) = command.destructured
        if (title.isNotEmpty()) {
            val item =
                draft.tracks.withIndex().singleOrNull { it.value.title.equals(title, ignoreCase = true) }
                    ?: return desktopText("buttons.choiceMissing")
            val number = commandNumber(index)?.takeIf { it in 1..draft.tracks.size } ?: return desktopText("buttons.draftNumber")
            return updateButtons { move(draft.revision, item.index, number - 1, it) }
        }
        val next =
            if (minutes.isNotEmpty()) {
                draft.spec.copy(targetMinutes = listeningMinutes(minutes) ?: return desktopText("buttons.timeRange"))
            } else {
                if (!buttons.unique(name.trim())) return desktopText("buttons.duplicate")
                draft.spec.copy(name = name.trim())
            }
        next.problem()?.let { return it }
        return updateButtons { revise(next, draft.revision, it) }
    }

    private suspend fun create(command: MatchResult): String {
        if (buttons.editing) return desktopText("buttons.exists")
        val (from, minutes, pin, skip, rawName) = command.destructured
        val name = rawName.removeSurrounding("「", "」").trim()
        if (name.isBlank() || '「' in name || '」' in name) return desktopText("buttons.invalid")
        if (!buttons.unique(name)) return desktopText("buttons.duplicate")
        val library = model.data
        val available = buttons.controller.sources(SceneSource.LOCAL)
        val sources = resolveSources(from, available) ?: return desktopText("buttons.sourceMissing")
        val spec = SceneSpec(name, sources, listeningMinutes(minutes) ?: return desktopText("buttons.timeRange"))
        spec.problem()?.let { return it }
        val picks =
            withContext(Dispatchers.Default) {
                val songs = if (pin.isEmpty() && skip.isEmpty()) emptyList() else sources.flatMap(library.sceneSources::songs)
                matchChoices(songs, pin, skip)
            } ?: return desktopText("buttons.choiceMissing")
        if (!library.sameSources(model.data) || buttons.editing) return desktopText("buttons.noChange")
        return updateButtons { begin(spec, picks.first, picks.second, it) }
    }

    private fun resolveSources(
        from: String,
        available: List<SceneSourceRef>,
    ): List<SceneSourceRef>? {
        var offset = 0
        val result = mutableListOf<SceneSourceRef>()
        while (offset < from.length) {
            val match = sourcePattern.matchAt(from, offset) ?: return null
            val title = match.groupValues[2]
            val kind =
                when (match.groupValues[1]) {
                    "专辑" -> SceneSourceKind.ALBUM
                    "歌单" -> SceneSourceKind.PLAYLIST
                    else -> SceneSourceKind.FAVORITES
                }
            val entry = available.singleOrNull { it.kind == kind && (title.isEmpty() || it.title.equals(title, ignoreCase = true)) } ?: return null
            result.add(entry)
            offset = match.range.last + 1
        }
        return result
    }

    private fun matchChoices(
        songs: List<Song>,
        pin: String,
        skip: String,
    ): Pair<Set<SceneTrackRef>, Set<SceneTrackRef>>? {
        fun resolve(title: String): Set<SceneTrackRef>? {
            if (title.isEmpty()) return emptySet()
            val hits = songs.filter { it.duration > 0 && it.title.equals(title, ignoreCase = true) }.distinctBy { it.id }
            return hits.singleOrNull()?.let { setOf(it.sceneRef()) }
        }
        val pinned = resolve(pin) ?: return null
        val excluded = resolve(skip) ?: return null
        return (pinned to excluded).takeIf { pinned.none(excluded::contains) }
    }

    private suspend fun savedButton(command: MatchResult): String {
        val (action, name) = command.destructured
        val target = state.saved.singleOrNull { it.spec.name.equals(name, ignoreCase = true) } ?: return desktopText("buttons.ambiguous")
        if (action == "编辑") {
            if (buttons.editing) return desktopText("buttons.exists")
            return updateButtons { edit(target.id, it) }
        }
        val remove = action == "删除"
        val prompt = desktopText(if (remove) "buttons.deletePrompt" else "buttons.playPrompt").format(name)
        val library = model.data
        return assistant.propose(prompt, playback) {
            when {
                !library.sameSources(model.data) || state.saved.none { it === target } -> desktopText("buttons.noChange")
                remove && buttons.editing -> desktopText("buttons.exists")
                remove -> updateButtons("buttons.removed") { delete(target.id, it) }
                else -> updateButtons("buttons.playing", true) { play(target.id, it) }
            }
        }
    }

    private suspend fun change(
        draft: SceneDraft,
        command: MatchResult,
    ): String {
        val (choice, title) = command.destructured
        val matches =
            withContext(Dispatchers.Default) {
                draft.candidates.values.singleOrNull { it.title.equals(title, ignoreCase = true) }
            }
        val ref = matches?.ref ?: return desktopText("buttons.choiceMissing")
        return updateButtons {
            when (choice) {
                "排除" -> {
                    exclude(draft.revision, ref, it)
                }

                "取消排除" -> {
                    include(draft.revision, ref, it)
                }

                "换掉" -> {
                    replace(draft.revision, ref, guard = it)
                }

                else -> {
                    val shouldPin = !choice.startsWith("取消")
                    if ((ref in draft.pinned) == shouldPin) true else pin(draft.revision, ref, it)
                }
            }
        }
    }

    private suspend fun draftCommand(
        draft: SceneDraft,
        command: String,
    ): String {
        if (command == "重新选曲") return updateButtons { reroll(draft.revision, it) }
        if (command == "修改选歌条件") {
            model.navigate(Page.Buttons)
            buttons.openForm()
            return desktopText("buttons.editReady")
        }
        if (draft.tracks.isEmpty() && command != "放弃听歌草稿") return assistant.preview(draft)
        val mode =
            when (command) {
                "固定保存听歌按钮" -> SceneMode.FIXED
                "每次重选保存听歌按钮" -> SceneMode.DYNAMIC
                else -> draft.spec.mode
            }
        val prompt =
            when (command) {
                "播放这版" -> desktopText("buttons.playDraftPrompt").format(draft.spec.name)
                "放弃听歌草稿" -> desktopText("buttons.discardPrompt")
                else -> desktopText("buttons.savedConfirm").format(draft.spec.name, modeName(mode))
            }
        val library = model.data
        return assistant.propose(prompt, playback, draft.revision) {
            if (!library.sameSources(model.data) || state.draft !== draft || buttons.form != null) {
                desktopText("buttons.noChange")
            } else {
                when (command) {
                    "播放这版" -> updateButtons("buttons.playing", true) { playDraft(draft.revision, it) }
                    "放弃听歌草稿" -> updateButtons("buttons.discarded") { cancel(it) }
                    else -> updateButtons("buttons.savedNotice") { save(draft.revision, mode, it) }
                }
            }
        }
    }

    private suspend fun updateButtons(
        success: String? = null,
        play: Boolean = false,
        action: ButtonAction,
    ): String {
        val generation = assistant.generation
        val valid = { model.panel == Panel.Assistant && generation == assistant.generation }
        if (!buttons.perform(play, valid, action)) return state.error ?: desktopText("buttons.noChange")
        if (success != null) return desktopText(success)
        val draft = state.draft ?: return desktopText("buttons.noDraft")
        model.navigate(Page.Buttons)
        return assistant.preview(draft)
    }

    private companion object {
        val navigation = setOf("打开听歌按钮", "听歌按钮", "我的听歌按钮", "查看听歌按钮", "新建听歌按钮")
        val revisionCommand = Regex("""(?:把「([^」]{1,100})」移到第\s*($COMMAND_NUMBER)\s*首|(?:把时长)?(?:改成|改为)\s*($LISTENING_TIME)|(?:听歌按钮)?改名为「([^」]{1,80})」)""")
        val createCommand = Regex("""(?:从|用)(.{1,480}?)\s*(?:安排|选歌|排歌|排|听)\s*($LISTENING_TIME)(?:的歌|音乐)?(?:[，, ]*必[选听]「([^」]{1,100})」)?(?:[，, ]*排除「([^」]{1,100})」)?[，, ]*(?:叫|取名|命名为)\s*(.{1,82})""")
        val sourcePattern = Regex("""\s*(?:(专辑|歌单)「([^」]{1,128})」|我喜欢|本地收藏|收藏)\s*(?:[和、+](?=.)|$)""")
        val savedCommand = Regex("""(播放|编辑|删除)(?:听歌)?按钮\s*「([^」]{1,80})」""")
        val trackCommand = Regex("""(?:在草稿中)?(必选|必听|取消必听|取消必选|排除|取消排除|换掉)\s*「([^」]{1,100})」""")
        val draftCommands = setOf("修改选歌条件", "重新选曲", "保存听歌按钮", "固定保存听歌按钮", "每次重选保存听歌按钮", "播放这版", "放弃听歌草稿")
    }
}
