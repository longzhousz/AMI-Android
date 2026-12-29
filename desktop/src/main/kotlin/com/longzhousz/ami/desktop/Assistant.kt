package com.longzhousz.ami.desktop

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.longzhousz.ami.*
import com.longzhousz.ami.core.*
import com.longzhousz.ami.core.scenes.SceneDraft
import com.longzhousz.ami.playback.PlayMode
import com.longzhousz.ami.playback.PlaybackState
import com.longzhousz.ami.playback.playNextDestination
import com.sun.jna.Platform
import kotlinx.coroutines.*
import java.time.LocalDate

private const val HELP = "试试「搜一下《晚风》」「本周听了多久」「找专辑《夜航》」「播放队列」「把队列第三首移到第一首」「把“晚风”加入队尾」「歌词找 晚风」「从我喜欢安排 30 分钟」「打开播放页」「桌面歌词」「迷你播放器」「接力播放」「音量 60%」「输出设备」或「打开我的聆听」。「问 AI …」「追问 AI …」和「AI 选歌 …」会向模型发送要求。"
private const val NO_TRACK = "请先选择一首歌。"
private const val STALE = "播放内容已经变化，请重新下达指令。"
private const val PAGE_SIZE = 8

/** A page belongs to one request and to the exact queue and lyric document it examined. */
internal class AssistantResults(
    val page: PlaybackPage,
    val offset: Int,
    val count: Int,
    val currentIndex: Int?,
    val document: List<LyricLine>? = null,
    val excerpts: List<String> = emptyList(),
)

internal enum class ResultAction { Play, Next, Remove }

/** Keep the most recent visible model reply only until another turn starts. */
internal class Assistant(
    private val model: DesktopModel,
    private val scope: CoroutineScope,
) {
    var aiIssue by mutableStateOf<AiIssue?>(null)
        private set
    private var answer by mutableStateOf<MusicAnswer?>(null)
    val canFollowUp get() = answer != null
    val followUpDraft get() = aiPrefix.find(draft.text.toString().trimStart())?.groupValues?.get(1) == "追问"
    var question by mutableStateOf("")
        private set
    var reply by mutableStateOf(HELP)
        private set
    val welcome: Boolean get() = !busy && reply == HELP && answer == null
    var unmatched by mutableStateOf(false)
        private set
    var busy by mutableStateOf(false)
        private set
    var confirmation by mutableStateOf<String?>(null)
        private set

    private val player get() = model.player
    private val state get() = player.snapshot.state
    private val buttonCommands = ButtonCommands(model, this)
    val music = AssistantMusic(model, this)
    val advice = DesktopAdvice(model)
    private var previewId: String? = null
    private var proposedRevision: Long? = null
    private var pending: (suspend () -> String)? = null
    private var job: Job? = null

    var listening by mutableStateOf<ListeningBrief?>(null)
        private set
    var results by mutableStateOf<AssistantResults?>(null)
        private set
    var draft by mutableStateOf(TextFieldState())
        private set
    var focusRevision by mutableStateOf(0L)
        private set
    var generation by mutableStateOf(0L)
        private set

    fun onTurn(
        expected: Long,
        action: Assistant.() -> Unit,
    ) {
        if (model.panel == Panel.Assistant && generation == expected) action()
    }

    fun focus() {
        focusRevision++
    }

    val aiDraft: Boolean
        get() {
            val value = draft.text.toString().trimStart()
            return (aiPrefix.containsMatchIn(value) || SongBrief.starts(value)) && Handoff.request(value) == null
        }

    val searchesOnline: Boolean
        get() {
            val input = draft.text.toString().trim()
            if (input.length !in 2..160 || model.cloudUser == null || aiDraft) return false
            if (parsePlaybackShortcut(input, results?.page) != null) return false
            val lookup = parseMusicLookup(input)
            val source = if (lookup != null) lookup.source else (explicitNamedTrackRequest(input) ?: return false).source
            return (source ?: model.activeSource) == MusicSource.NETEASE
        }

    fun chooseMusic(
        displayed: MusicPage,
        command: String,
    ) {
        if (displayed !== music.page) return
        sendChoice(command)
    }

    private fun readyForChoice(): Boolean {
        if (busy || model.panel != Panel.Assistant) return false
        if (draft.text.isBlank()) return true
        model.notice = desktopText("chat.keep")
        focus()
        return false
    }

    private fun sendChoice(command: String) {
        if (readyForChoice()) send(command)
    }

    fun openAiSettings() {
        if (readyForChoice()) model.openSetting(Setting.Assistant)
    }

    fun askForMore(displayed: SongAdvice) {
        if (advice.current !== displayed || displayed.songs.isEmpty() || !readyForChoice()) return
        reset()
        question = desktopText("advice.another")
        execute { advice.request(displayed.another(), displayed) }
    }

    fun chooseRecent(displayed: SongAdvice) {
        if (advice.current !== displayed || !displayed.canPickRecent || !readyForChoice()) return
        reset()
        question = desktopText("advice.recent")
        execute {
            val local = model.listeningBrief(recentReferenceQuestion)
            currentCoroutineContext().ensureActive()
            advice.restore(if (local == null) displayed else displayed.brief.recentChoices(local))
            if (local == null) desktopText("chat.listeningError") else ""
        }
    }

    fun searchSuggestion(
        displayed: SongAdvice,
        index: Int,
        source: String,
    ) {
        if (advice.current !== displayed || model.activeSource != source || !readyForChoice()) return
        val song = displayed.songs.getOrNull(index) ?: return
        searchFromCard(song.lookup(source), MusicCard.Guide(displayed))
    }

    fun searchRank(
        displayed: ListeningBrief,
        index: Int,
        source: String,
    ) {
        if (listening !== displayed || model.activeSource != source || !readyForChoice()) return
        val request = displayed.rankLookup(index, source) ?: return
        searchFromCard(request, MusicCard.Chart(displayed))
    }

    private fun searchFromCard(
        request: MusicLookup,
        parent: MusicCard,
    ) {
        reset()
        question = request.query
        execute {
            try {
                music.search(request, parent = parent)
            } finally {
                if (currentCoroutineContext().isActive && music.page == null) restoreCard(parent)
            }
        }
    }

    private fun restoreCard(parent: MusicCard) {
        when (parent) {
            is MusicCard.Guide -> advice.restore(parent.page)
            is MusicCard.Chart -> listening = parent.brief
        }
    }

    fun backToCard(displayed: MusicPage) {
        val parent = displayed.parent ?: return
        if (displayed !== music.page || !readyForChoice()) return
        reset()
        question = ""
        reply = ""
        restoreCard(parent)
    }

    fun openMusicLogin() {
        if (!music.loginRequired || model.cloudUser != null || model.cloudBusy || !readyForChoice()) return
        model.show(null)
        model.navigate(Page.Online)
    }

    fun followListening(
        displayed: ListeningBrief,
        command: String,
    ) {
        if (displayed !== listening || command !in displayed.question.followUps) return
        sendChoice(command)
    }

    fun suggest(command: String) {
        if (command.isNotEmpty() && draft.text.isNotBlank()) {
            model.notice = desktopText("chat.keep")
            focus()
            return
        }
        draft.setTextAndPlaceCursorAtEnd(command)
        focus()
    }

    fun submit() {
        if (draft.text.isBlank() || busy) return
        val text = draft.text.toString()
        if (aiPrefix.matches(text.trimStart())) {
            model.notice = desktopText("chat.addQuestion")
            focus()
            return
        }
        draft = TextFieldState()
        send(text)
    }

    fun activate(
        displayed: AssistantResults,
        number: Int,
        action: ResultAction = ResultAction.Play,
    ) {
        if (busy || displayed !== results) return
        if (action == ResultAction.Play) {
            question = ""
            reset()
            reply = pick(displayed, number)
            return
        }
        val page = displayed.page as? DisplayedQueue ?: return
        if (page.tracks.none { it.number == number }) return
        question = ""
        reset()
        reply = if (!valid(displayed)) STALE else select(number, if (action == ResultAction.Next) "play_next" else "remove", page.batchId)
    }

    fun more(
        displayed: AssistantResults,
        forward: Boolean,
    ) {
        if (busy || displayed !== results) return
        val offset = if (forward) displayed.page.nextOffset else displayed.page.previousOffset
        if (offset == null) return
        send(if (forward) "下一页" else "上一页")
    }

    fun refresh(displayed: AssistantResults) {
        if (busy || displayed !== results) return
        val page = displayed.page
        when {
            page is DisplayedLyricTimes -> send("歌词找 " + page.query)
            page.query.isNotEmpty() -> send("队列里找 " + page.query)
            else -> send("播放队列")
        }
    }

    fun send(text: String) {
        val input = text.trim()
        if (input.isEmpty()) return
        if ((listening != null || advice.current != null) && displayedTrackNumber(input) != null) {
            reply = desktopText("chat.chooseVersion")
            return
        }
        val previous = results
        val found = music.page
        val previousQuestion = listening?.question
        val visibleAnswer = answer
        reset()
        val handoff = Handoff.request(input)
        if (handoff != null) {
            question = desktopText("handoff.title")
            model.receiveHandoff(handoff)
            reply = desktopText("handoff.about")
            return
        }
        if (containsCredential(input)) return rejectQuestion("chat.private")
        val ai = aiPrefix.find(input)
        val brief = SongBrief.from(input)
        if ((brief != null || ai != null) && requestsOffline(input)) return rejectQuestion("chat.offline")
        if (brief != null) {
            question = if (brief.valid) input else desktopText("advice.title")
            execute { advice.request(brief) }
            return
        }
        if (containsPrivateMusicTerms(input)) return rejectQuestion("music.private")
        question = input
        execute {
            val stats = if (ai == null) parseListeningQuestion(input, previousQuestion) else null
            when {
                ai != null -> discuss(input, ai, visibleAnswer)
                stats != null -> readListening(stats)
                else -> respond(input, previous, found)
            }
        }
    }

    private fun rejectQuestion(label: String) {
        question = ""
        reply = desktopText(label)
    }

    private suspend fun discuss(
        input: String,
        prefix: MatchResult,
        visible: MusicAnswer?,
    ): String {
        val prompt = input.substring(prefix.value.length)
        if (prompt.isBlank()) return desktopText("chat.addQuestion")
        val previous = if (prefix.groupValues[1] == "追问") visible ?: throw AiFailure(AiIssue.EXPIRED) else null
        val result = model.discuss(prompt, previous)
        currentCoroutineContext().ensureActive()
        answer = result
        return result.text
    }

    // Only failed questions arrive here. Strip the follow-up marker, preserving the user's words.
    fun editQuestion(): String = question.removePrefix("追")

    private suspend fun readListening(question: ListeningQuestion): String {
        val brief = model.listeningBrief(question) ?: return desktopText("chat.listeningError")
        currentCoroutineContext().ensureActive()
        listening = brief
        return brief.headline
    }

    private fun execute(action: suspend () -> String) {
        val turn = generation
        busy = true
        job =
            scope.launch {
                try {
                    val result = action()
                    if (generation == turn) reply = result
                } catch (cancelled: CancellationException) {
                    if (generation == turn) reply = desktopText("chat.interrupted")
                    throw cancelled
                } catch (failure: AiFailure) {
                    if (generation == turn) {
                        aiIssue = failure.issue
                        if (failure.issue == AiIssue.PRIVATE) {
                            question = ""
                            advice.clear()
                        }
                        reply = desktopText(failure.issue.label)
                    }
                } catch (_: IllegalArgumentException) {
                    if (generation == turn) reply = "请检查输入内容后重试。"
                } catch (_: IllegalStateException) {
                    if (generation == turn) reply = "暂时无法完成，请检查设置和账号。"
                } catch (_: java.io.IOException) {
                    if (generation == turn) reply = "请求失败，请检查网络后重试。"
                } finally {
                    if (generation == turn) busy = false
                }
            }
    }

    private fun reset() {
        generation++
        job?.cancel()
        job = null
        busy = false
        pending = null
        previewId = null
        proposedRevision = null
        confirmation = null
        aiIssue = null
        answer = null
        unmatched = false
        listening = null
        results = null
        music.clear()
        advice.clear()
    }

    fun cancel() {
        val previous = music.returnPage
        reset()
        reply = previous?.let(music::resume) ?: "已取消。"
    }

    fun close() {
        home()
        draft = TextFieldState()
    }

    fun home() {
        reset()
        question = ""
        reply = HELP
    }

    fun confirm() {
        val action = pending ?: return
        reset()
        execute(action)
    }

    fun preview(draft: SceneDraft): String {
        previewId = draft.id
        return replyFor(draft)
    }

    fun replyFor(draft: SceneDraft?): String {
        if (draftPromptExpired(draft)) return desktopText("buttons.noChange")
        val id = previewId ?: return reply
        if (draft == null || draft.id != id) return desktopText("buttons.noChange")
        if (model.buttons.form != null) return desktopText("buttons.editReady")
        if (draft.tracks.isEmpty()) return draft.emptyHint(model.data)
        return desktopText("buttons.ready").format(draft.spec.name, draft.tracks.size, durationLabel(draft.totalDurationMs))
    }

    fun draftPromptExpired(draft: SceneDraft?): Boolean = proposedRevision?.let { draft?.revision != it || model.buttons.form != null } ?: false

    fun propose(
        title: String,
        expected: PlaybackState,
        draftRevision: Long? = null,
        action: suspend () -> String,
    ): String {
        proposedRevision = draftRevision
        confirmation = title
        pending = {
            if (!sameTrack(expected)) STALE else action()
        }
        return "请确认这次操作。"
    }

    private fun sameTrack(expected: PlaybackState) = expected.sameSelection(state)

    private suspend fun respond(
        input: String,
        previous: AssistantResults?,
        found: MusicPage?,
    ): String {
        val request = input.removePrefix("请").trim()
        when (request) {
            "打开播放页", "展开播放页", "沉浸播放" -> {
                if (model.active == null) return NO_TRACK
                model.showPlayer(true)
                return desktopText("player.opened")
            }

            "收起播放页", "关闭播放页" -> {
                model.showPlayer(false)
                return desktopText("player.closed")
            }
        }
        if (Platform.isWindows()) {
            if (request == "关闭系统媒体控制") {
                model.systemControls(false)
                return desktopText("media.disabled")
            }
            if (request == "开启系统媒体控制") {
                return propose(desktopText("media.confirm"), state) {
                    model.systemControls(true)
                    desktopText("media.enabled")
                }
            }
        }
        windowCommand(request)?.let { return it }
        tableCommand(request)?.let { return it }
        model.queueCommand(request)?.let { return it }
        val shortcut = parsePlaybackShortcut(input, previous?.page)
        return when (shortcut) {
            PlaybackShortcut.Help -> HELP
            PlaybackShortcut.UndoQueue -> undo()
            is PlaybackShortcut.Current -> describe(shortcut)
            is PlaybackShortcut.Control -> control(shortcut)
            is PlaybackShortcut.Favorite -> favorite(shortcut.liked)
            is PlaybackShortcut.Line -> line(shortcut)
            is PlaybackShortcut.Lyric -> lyricSearch(shortcut.query, shortcut.occurrence)
            is PlaybackShortcut.Queue -> queueSearch(shortcut.query)
            is PlaybackShortcut.Select -> select(shortcut.number, shortcut.action)
            is PlaybackShortcut.Pick -> if (previous != null && previous.page === shortcut.page) pick(previous, shortcut.number) else STALE
            is PlaybackShortcut.Page -> turnPage(previous, shortcut)
            null -> local(input, found)
        }
    }

    private fun windowCommand(request: String): String? {
        when (request) {
            "迷你播放器", "打开迷你播放器", "切换到迷你播放器" -> {
                model.showMini(true)
            }

            "打开桌面歌词", "桌面歌词", "显示桌面歌词" -> {
                model.showDesktopLyrics(true)
            }

            "关闭桌面歌词", "隐藏桌面歌词" -> {
                model.showDesktopLyrics(false)
            }

            "锁定桌面歌词" -> {
                if (!canLockLyrics()) return desktopText("floating.noLock")
                model.showDesktopLyrics(true)
                model.lockLyrics(true)
            }

            "解锁桌面歌词" -> {
                model.lockLyrics(false)
            }

            "放大桌面歌词" -> {
                model.lyricSize(2)
            }

            "缩小桌面歌词" -> {
                model.lyricSize(-2)
            }

            "双行桌面歌词" -> {
                model.secondLine(true)
            }

            "单行桌面歌词" -> {
                model.secondLine(false)
            }

            "迷你窗口置顶" -> {
                model.pinMini(true)
            }

            "取消迷你窗口置顶" -> {
                model.pinMini(false)
            }

            "找回悬浮窗" -> {
                model.resetWindows()
            }

            else -> {
                return null
            }
        }
        return desktopText("floating.done")
    }

    private fun tableCommand(request: String): String? {
        if (request == "定位当前歌曲" || request == "定位当前曲目") {
            if (state.id == null) return NO_TRACK
            model.locateSong()
            return ""
        }
        if (request == "恢复音乐库顺序") {
            if (!model.hasLocalMusic) return desktopText("nav.importFirst")
            model.navigate(Page.Library)
            return desktopText("table.sorted")
        }
        val field = TrackField.entries.firstOrNull { request == "音乐库按" + desktopText(it.label) + "排序" } ?: return null
        if (!model.hasLocalMusic) return desktopText("nav.importFirst")
        model.navigate(Page.Library)
        model.sortTracks(TrackOrder(field))
        return desktopText("table.sorted")
    }

    private suspend fun describe(target: PlaybackShortcut.Current): String {
        val playback = player.snapshot
        val song = playback.song ?: return NO_TRACK
        val now = playback.state
        return when (target) {
            PlaybackShortcut.Current.Progress -> {
                "${song.title} · ${song.artist}\n${durationLabel(now.position)} / ${durationLabel(now.duration)}"
            }

            PlaybackShortcut.Current.Quality -> {
                song.format.ifBlank { "没有可用的音质信息。" }
            }

            PlaybackShortcut.Current.QueueTime -> {
                val tracks = playback.tracks
                val timing =
                    withContext(Dispatchers.Default) {
                        val byId = tracks.associateBy(Song::id)
                        QueueRows(now.queue, null).timing(now.currentIndex, byId::get)
                    } ?: return "部分歌曲缺少时长。"
                val remaining = timing.remainingMs(now.position) ?: return STALE
                "总时长 ${queueTimeLabel(timing.totalMs)}，按队列顺序还剩 ${queueTimeLabel(remaining)}。"
            }
        }
    }

    private fun control(cmd: PlaybackShortcut.Control): String {
        val now = state
        if (now.id == null) return NO_TRACK
        when (cmd.action) {
            "pause" -> {
                player.pause()
            }

            "resume" -> {
                player.resume()
            }

            "previous" -> {
                player.previous()
            }

            "next" -> {
                player.next()
            }

            "mode" -> {
                player.mode(
                    when (cmd.mode) {
                        "one" -> PlayMode.One
                        "shuffle" -> PlayMode.Shuffle
                        else -> PlayMode.Loop
                    },
                )
            }

            "seek" -> {
                return seek(cmd.positionMs)
            }

            "seek_relative" -> {
                return seek(relativeSeekTarget(now.position, now.duration, cmd.offsetMs ?: 0))
            }

            else -> {
                return HELP
            }
        }
        return "已发送播放指令。"
    }

    private fun seek(position: Long?): String {
        if (position == null || position !in 0 until state.duration || state.buffering) return "现在无法跳到这个位置。"
        player.seek(position)
        return "跳至 ${durationLabel(position)}。"
    }

    private fun line(command: PlaybackShortcut.Line): String {
        if (model.active?.id != state.id) return STALE
        val hit = lyricTargets(model.lyrics, state.position, state.duration) ?: return "当前没有可定位的歌词。"
        return seek(
            when (command) {
                PlaybackShortcut.Line.Previous -> hit.previous
                PlaybackShortcut.Line.Replay -> hit.current
                PlaybackShortcut.Line.Next -> hit.next
            },
        )
    }

    private fun favorite(liked: Boolean?): String {
        val playback = player.snapshot
        val song = playback.song ?: return NO_TRACK
        val now = playback.state
        val before = model.liked(song)
        if (liked == null || liked == before) return if (before) "已在我喜欢中。" else "还没有收藏。"
        val action = if (liked) "收藏" else "取消收藏"
        return propose("$action「${song.title}」", now) {
            if (model.busy || model.liked(song) != before) {
                "收藏状态有变，请重新检查。"
            } else {
                model.favorite(song, liked)
                "已提交$action。"
            }
        }
    }

    private fun undo(): String {
        val now = state
        if (!player.canUndo) return "没有可撤销的队列操作。"
        return propose("撤销上次队列调整", now) {
            model.undoQueue(now.queueRevision) ?: "已请求撤销队列调整。"
        }
    }

    private fun select(
        number: Int,
        action: String,
        batch: String? = null,
    ): String {
        val (now, tracks) = player.snapshot
        if (batch != null && batch != now.queueRevision.toString()) return STALE
        val index = number - 1
        val song = tracks.getOrNull(index) ?: return "队列里没有这一首。"
        if (song.id != now.queue.getOrNull(index)) return STALE
        if (action == "jump") {
            player.jumpAt(index, now.queueRevision)
            return "切到「${song.title}」。"
        }
        val next = action == "play_next"
        if (index == now.currentIndex) return "不能移动或移除正在播放的歌曲。"
        if (next && now.playNextDestination(index) == null) return "请先切换到列表循环。"
        if (next && now.playNextDestination(index) == index) return "这首歌已经排在下一首。"
        val title = if (next) "把「${song.title}」排到下一首" else "从队列移除第${number}首「${song.title}」"
        return propose(title, now) {
            if (next && state.playNextDestination(index) == null) {
                STALE
            } else {
                player.edit(index, next, now)
                desktopText("queue.added")
            }
        }
    }

    private suspend fun queueSearch(
        term: String,
        offset: Int = 0,
    ): String {
        val (now, tracks) = player.snapshot
        val matches =
            withContext(Dispatchers.Default) {
                searchQueue(tracks.size, term, offset, PAGE_SIZE) { tracks[it].searchDocument() }
            }
        if (!sameTrack(now)) return STALE
        val rows = matches.indices.map { QueueReplyTrack(it + 1, tracks[it].title, it == now.currentIndex, tracks[it].artist) }
        if (rows.isEmpty()) return if (term.isBlank()) "播放队列为空。" else "队列中没有匹配的歌曲。"
        val next = matches.nextOffset.takeIf { it < matches.count }
        val page = DisplayedQueue(now.queueRevision.toString(), rows, term, previousOffset(offset), next)
        results = AssistantResults(page, offset, matches.count, now.currentIndex)
        return rows.joinToString("\n") { it.displayText() } + if (next != null) "\n说「下一页」继续查看。" else ""
    }

    private suspend fun lyricSearch(
        term: String,
        occurrence: Int? = null,
        offset: Int = 0,
    ): String {
        val now = state
        val lines = model.lyrics
        if (model.active?.id != now.id || lines.isEmpty()) return "暂无可搜索的歌词。"
        val result =
            withContext(Dispatchers.Default) {
                findLyricPositions(lines, term, now.duration, occurrence?.minus(1) ?: offset, if (occurrence == null) PAGE_SIZE else 1)
            }
        if (!sameTrack(now) || model.lyrics !== lines) return STALE
        if (result.hits.isEmpty()) return "没找到这个歌词位置。"
        if (occurrence != null) return seek(result.hits.first().timeMs)
        val times = result.hits.map { it.timeMs }
        val next = (offset + times.size).takeIf { it < result.count }
        val displayed = DisplayedLyricTimes(term, times, now.queueRevision, lyricKey(), offset, previousOffset(offset), next)
        results = AssistantResults(displayed, offset, result.count, now.currentIndex, lines, result.hits.map { lines[it.line].text })
        return times.indices.joinToString("\n") { displayed.label(it) } + if (next != null) "\n说「下一页」继续查看。" else ""
    }

    private fun previousOffset(offset: Int) = (offset - PAGE_SIZE).takeIf { it >= 0 }

    private fun lyricKey(now: PlaybackState = state) = "${now.currentIndex}:${now.id}:${model.active?.lyricsVersion}"

    fun valid(
        result: AssistantResults,
        now: PlaybackState = state,
    ): Boolean {
        if (result.currentIndex != now.currentIndex) return false
        return when (val displayed = result.page) {
            is DisplayedQueue -> {
                displayed.batchId == now.queueRevision.toString()
            }

            is DisplayedLyricTimes -> {
                displayed.playbackRevision == now.queueRevision &&
                    displayed.lyricRevision == lyricKey(now) && result.document === model.lyrics
            }
        }
    }

    private suspend fun turnPage(
        previous: AssistantResults?,
        cmd: PlaybackShortcut.Page,
    ): String {
        if (previous == null || cmd.lyrics != (previous.page is DisplayedLyricTimes)) return "请先搜索歌词或查看队列。"
        if (!valid(previous)) return STALE
        val offset = previous.page.offsetFor(cmd) ?: return "这一页已经到头了。".also { results = previous }
        return if (cmd.lyrics) lyricSearch(previous.page.query, offset = offset) else queueSearch(previous.page.query, offset)
    }

    private fun pick(
        result: AssistantResults,
        number: Int,
    ): String {
        if (!valid(result)) return STALE
        return when (val displayed = result.page) {
            is DisplayedQueue -> if (displayed.tracks.any { it.number == number }) select(number, "jump", displayed.batchId) else "请使用当前页显示的队列序号。"
            is DisplayedLyricTimes -> if (displayed.shows(number)) seek(displayed.positions[number - displayed.offset - 1]) else "请使用这一页的歌词序号。"
        }
    }

    private suspend fun local(
        input: String,
        found: MusicPage?,
    ): String {
        val request = input.removePrefix("请").trim()
        buttonCommands.handle(request)?.let { return it }
        displayCommand(request)?.let { return it }
        if (request == "停止扫描") {
            if (model.scanProgress.value == null) return desktopText("scan.none")
            model.cancelScan()
            return desktopText("scan.cancelled")
        }
        if (request == "重扫音乐库") {
            if (model.data.roots.isEmpty() || model.busy) return desktopText("scan.notReady")
            return propose(desktopText("scan.confirm"), state) {
                model.refresh()
                desktopText("scan.requested")
            }
        }
        outputCommand(request)?.let { return it }
        if (request in setOf("收藏这首歌", "收藏当前歌曲")) return favorite(true)
        if (request == "取消收藏这首歌") return favorite(false)
        music.request(input, found)?.let { return it }
        timed.matchEntire(request)?.let { return plan(it) }
        if (request in setOf("快捷指令", "你能做什么", "你能做什么？", "帮助", "你会什么", "使用帮助")) return HELP
        unmatched = true
        return desktopText("chat.unmatched")
    }

    private fun displayCommand(request: String): String? {
        if (request == "显示助手入口" || request == "隐藏助手入口") {
            model.assistantShortcut(request == "显示助手入口")
            return "已$request。"
        }
        val title =
            request
                .removePrefix("打开")
                .removePrefix("切换到")
                .removePrefix("切到")
                .trim()
        if (request != title) {
            Appearance.entries.firstOrNull { it.label == title.removeSuffix("主题") }?.let {
                model.appearance(it)
                return "外观已设为${it.label}。" + desktopText("settings.themeHint")
            }
            Setting.entries.firstOrNull { it.label == title }?.let {
                model.openSetting(it)
                return "已打开$title。"
            }
        }
        when (title) {
            desktopText("nav.library") -> {
                model.openTab(Destination.Library)
            }

            desktopText("nav.songs") -> {
                if (!model.hasLocalMusic) return desktopText("nav.importFirst")
                model.navigate(Page.Library)
            }

            desktopText("nav.likes") -> {
                model.openTab(Destination.Likes)
            }

            "歌词" -> {
                model.show(Panel.Lyrics)
                return ""
            }

            else -> {
                val page = Page.entries.firstOrNull { it.title == title } ?: return reportCommand(request)
                if (!model.hasLocalMusic && (page == Page.Library || page == Page.Artists)) return desktopText("nav.importFirst")
                model.navigate(page)
            }
        }
        return "已打开$title。"
    }

    private fun reportCommand(request: String): String? {
        val name = request.removePrefix("查看").removePrefix("打开").trim()
        val scale =
            when (name) {
                "本周聆听" -> ListeningScale.WEEK
                "本月聆听" -> ListeningScale.MONTH
                "今年聆听" -> ListeningScale.YEAR
                "累计聆听" -> null
                else -> return null
            }
        model.openReport(scale?.let { ListeningPeriod(it, LocalDate.now()) })
        return "已打开$name。"
    }

    private suspend fun outputCommand(request: String): String? {
        if (request == "当前音量") return "音量 ${model.options.volumeLabel}。"
        volume.matchEntire(request)?.let {
            val number = it.groupValues[1].ifEmpty { it.groupValues[2] }
            val value = commandNumber(number)?.takeIf { it in 0..100 } ?: return "音量范围是 0 到 100。"
            model.adjustVolume(value / 100f)
            return "音量 $value%。"
        }
        if (request in setOf("静音", "取消静音", "恢复音量")) {
            if (model.options.muted != (request == "静音")) model.toggleMute()
            return desktopText(if (model.options.muted) "audio.silent" else "audio.resumed")
        }
        if (request in setOf("输出设备", "当前输出设备", "音频输出")) {
            val current = player.device.value?.title ?: desktopText("audio.default")
            val names = model.audioDevices().joinToString("\n") { it.title }
            return listOf(desktopText("audio.current") + " · " + current, names, desktopText("audio.help")).filter { it.isNotEmpty() }.joinToString("\n")
        }
        if (!request.startsWith("输出切换到")) return null
        val label = request.removePrefix("输出切换到").trim()
        val next = if (label == desktopText("audio.default")) null else model.audioDevices().singleOrNull { it.title == label } ?: return desktopText("audio.missing")
        return propose(desktopText("audio.prompt") + "「$label」", state) {
            player.switchOutput(next)
            desktopText("audio.request")
        }
    }

    private fun LibrarySnapshot.sceneSongs(source: String): List<Song> =
        when {
            source == "我喜欢" || source == "收藏" -> {
                songs.filter { it.id in favorites }
            }

            source.startsWith("专辑") -> {
                songs.filter { it.album == source.drop(2).trim('「', '」') }
            }

            source.startsWith("歌单") -> {
                val songsById = songs.associateBy { it.id }
                playlists[source.drop(2).trim('「', '」')]?.mapNotNull(songsById::get).orEmpty()
            }

            else -> {
                songs
            }
        }

    private suspend fun plan(request: MatchResult): String {
        val (source, length, pin, skip) = request.destructured
        val minutes = listeningMinutes(length) ?: return desktopText("buttons.timeRange")
        val library = model.data
        val songs = withContext(Dispatchers.Default) { library.sceneSongs(source) }

        fun matching(title: String) = songs.filter { it.title.equals(title, ignoreCase = true) && it.duration > 0 }.mapTo(mutableSetOf(), Song::id)
        val pinned = if (pin.isEmpty()) emptySet() else matching(pin)
        val excluded = if (skip.isEmpty()) emptySet() else matching(skip)
        if (pin.isNotEmpty() && pinned.size != 1) return "请指定来源中唯一的必选曲。"
        if (skip.isNotEmpty() && excluded.isEmpty()) return "没有找到要排除的歌曲。"
        if (pinned.any { it in excluded }) return "必选曲和排除曲不能相同。"
        if (songs.isEmpty()) return library.noSceneTracks(source == "我喜欢" || source == "收藏")
        val tracks = arrange(songs, minutes, pinned, excluded)
        if (tracks.isEmpty()) return "没有找到符合条件且有时长的歌曲。"
        return replace(tracks, library)
    }

    private fun replace(
        tracks: List<Song>,
        library: LibrarySnapshot,
    ): String {
        val summary = if (tracks.size == 1) "「${tracks.single().title}」" else "${tracks.size} 首歌，约 ${queueTimeLabel(tracks.sumOf { it.duration })}"
        val expected = state
        return propose("替换队列并播放$summary", expected) {
            if (model.data !== library) {
                "音乐库已更新，请重新选择。"
            } else {
                player.replaceQueue(tracks, 0, expected)
                "已请求播放$summary。"
            }
        }
    }

    private companion object {
        val aiPrefix = Regex("""^(追问|问)\s*AI(?:\s+|$)""", RegexOption.IGNORE_CASE)
        val volume = Regex("""(?:将|把)?音量\s*(?:设为|调到|调至)?\s*(?:百分之\s*($COMMAND_NUMBER)|($COMMAND_NUMBER)\s*[%％]?)""")
        val timed = Regex("""(?:从(我喜欢|收藏|音乐库|曲库|(?:专辑|歌单)「[^」]+」)\s*)?(?:安排|选歌|排歌|听)\s*($LISTENING_TIME)(?:的歌|音乐)?(?:[，, ]*必选「([^」]{1,100})」)?(?:[，, ]*排除「([^」]{1,100})」)?""")
    }
}
