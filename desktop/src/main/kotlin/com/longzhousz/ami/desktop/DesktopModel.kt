package com.longzhousz.ami.desktop

import androidx.compose.runtime.*
import com.longzhousz.ami.core.*
import com.longzhousz.ami.core.scenes.*
import com.longzhousz.ami.playback.PlaybackState
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import java.io.File
import java.util.concurrent.Executors

internal enum class Page(
    val title: String,
) {
    Library("音乐库"),
    Albums("专辑"),
    Artists("艺人"),
    Likes("我喜欢"),
    Lists("歌单"),
    Buttons(desktopText("buttons.title")),
    Online("网易云音乐"),
    Stats("我的聆听"),
    Settings("设置"),
}

internal enum class Panel(
    val title: String,
) {
    Queue("播放队列"),
    Lyrics("歌词"),
    Assistant("AMI 助手"),
}

internal data class Confirmation(
    val title: String,
    val description: String,
    val confirm: () -> Unit,
)

internal fun selectTracks(
    songs: List<Song>,
    text: String,
): List<Song> {
    if (text.isBlank()) return songs
    val query = MusicQuery(text)
    return songs.filter { query.matches(it.searchDocument()) }
}

internal enum class ModelUpdate { Save, Remove }

internal class DesktopModel(
    private val directory: File,
    aiFactory: () -> DesktopAi = { DesktopAi(directory) },
) {
    private val handler = CoroutineExceptionHandler { _, _ -> notice = "操作未完成，请检查文件、网络或账号权限" }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + handler)
    private val writer = Executors.newSingleThreadExecutor { Thread(it, "AMI library").apply { isDaemon = true } }.asCoroutineDispatcher()
    private val store = lazy { Library(directory) }
    private val cloudStore = lazy { CloudMusic(directory.toPath()) }
    private val cloud by cloudStore
    private val ai by lazy(aiFactory)
    var data by mutableStateOf(LibrarySnapshot(), referentialEqualityPolicy())
        private set
    var busy by mutableStateOf(false)
        private set
    private var scanJob: Job? = null
    private val inspected = MutableStateFlow<Int?>(null)
    val scanProgress = inspected.asStateFlow()
    var currentNotice by mutableStateOf<Notice?>(null)
        private set
    var notice: String?
        get() = currentNotice?.text
        set(value) {
            currentNotice = value?.let(::Notice)
        }

    var dialog by mutableStateOf<Confirmation?>(null)
    var handoff by mutableStateOf<HandoffRequest?>(null)
        private set
    var page by mutableStateOf(Page.Library)
        private set
    var panel by mutableStateOf<Panel?>(null)
        private set
    var searchRequested by mutableStateOf(false)
        private set
    var order by mutableStateOf<TrackOrder?>(null)
        private set
    var locateId by mutableStateOf<String?>(null)
        private set
    var query by mutableStateOf("")
    var playlist by mutableStateOf<String?>(null)
    var windowRevision by mutableIntStateOf(0)
        private set
    var mini by mutableStateOf(false)
        private set
    var desktopLyrics by mutableStateOf(false)
        private set
    var lyricsLocked by mutableStateOf(false)
        private set
    var immersive by mutableStateOf(false)
        private set
    var active by mutableStateOf<Song?>(null)
        private set
    var lyrics by mutableStateOf<List<LyricLine>>(emptyList())
        private set
    var translation by mutableStateOf<List<String>?>(null)
        private set
    var translating by mutableStateOf(false)
        private set
    var modelUpdate by mutableStateOf<ModelUpdate?>(null)
        private set
    var hasKey by mutableStateOf(false)
        private set
    var aiModel by mutableStateOf(DesktopAi.models.first())
        private set
    var cloudUser by mutableStateOf<String?>(null)
        private set
    var cloudLists by mutableStateOf<List<CloudPlaylist>>(emptyList())
        private set
    var cloudPage by mutableStateOf<CloudPage?>(null)
        private set
    var cloudCollection by mutableStateOf<CloudPlaylist?>(null)
        private set
    var cloudQuery by mutableStateOf("")
        private set
    var cloudBusy by mutableStateOf(false)
        private set
    var loginUrl by mutableStateOf<String?>(null)
        private set
    var scanned by mutableStateOf(false)
        private set
    private val localLikes = mutableStateMapOf<String, Boolean>()
    private var statsJob: Job? = null
    private var cloudFavorites by mutableStateOf(emptySet<String>())
    private var cloudJob: Job? = null
    private var lyricsJob: Job? = null
    private var translateJob: Job? = null
    private var account = 0L
    private var closing = false
    private val pending = SupervisorJob()
    private val playerWrites = CoroutineScope(pending + writer + handler)
    val player =
        DesktopPlayer(
            resolve = { if (it.neteaseId != null) cloud.audioFile(it).absolutePath else it.uri },
            save = ::checkpoint,
        )
    val assistant = Assistant(this, scope)
    val buttons by lazy { DesktopButtons(this, scope, directory) }
    val sourcesReady get() = !closing && !busy && localLikes.isEmpty()
    var options by mutableStateOf(DesktopOptions())
        private set
    val volume: Float get() = options.volume
    private var saveOptions: Job? = null
    private var optionsReady by mutableStateOf(false)
    private val mediaStatus = MutableStateFlow(MediaAvailability.Idle)
    val systemMedia = mediaStatus.asStateFlow()
    var outputs by mutableStateOf<List<OutputDevice>>(emptyList())
        private set
    private var probing: Job? = null

    init {
        scope.launch {
            val saved = withContext(writer) { DesktopOptions.read(directory) }
            if (saveOptions == null) {
                options = saved
                player.volume(saved.volume)
            }
            optionsReady = true
        }
        libraryTask {
            val initial = snapshot(includeStats = false)
            player.restore(PlaybackSnapshot(initial.queue, initial.currentIndex, initial.positionMs, initial.repeat, initial.shuffle), initial.songs)
            initial
        }
        scope.launch {
            player.playback
                .map { it.song }
                .distinctUntilChanged()
                .collect(::selectSong)
        }
        scope.launch {
            val (configured, model) = withContext(writer) { ai.hasKey() to ai.model }
            hasKey = configured
            selectModel(model)
        }
        scope.launch {
            player.state
                .map { it.error }
                .distinctUntilChanged()
                .collect { if (it != null) notice = it }
        }
    }

    private fun selectSong(song: Song?) {
        active = song
        lyricsJob?.cancel()
        translateJob?.cancel()
        translating = false
        translation = null
        lyrics = emptyList()
        if (song == null) {
            if (player.state.value.id == null) immersive = false
            return
        }
        val model = aiModel
        // A slow or corrupt previous document must never delay the new track title or
        // terminate the player observer. Cancellable IO cannot publish after a new selection.
        lyricsJob =
            scope.launch {
                val (original, translated) =
                    if (song.neteaseId == null) {
                        val manual = runInterruptible(writer) { store.value.manualLyrics(song.id) }
                        val lines = runInterruptible(Dispatchers.IO) { loadLyrics(song, manual) }
                        val cached = runInterruptible(writer) { store.value.cachedTranslation(song, lines, model) }
                        lines to cached
                    } else {
                        val document = withContext(Dispatchers.IO) { cloud.lyrics(song) }
                        document.lines to document.embeddedTranslation
                    }
                ensureActive()
                lyrics = original
                translation = translated
            }
    }

    private fun selectModel(model: String) {
        if (model == aiModel) return
        aiModel = model
        active?.takeIf { it.neteaseId == null }?.let(::selectSong)
    }

    private fun checkpoint(
        status: PlaybackState,
        elapsed: Long,
    ) {
        val listened = player.snapshot.song
        playerWrites.launch {
            val db = store.value
            val id = status.id
            if (elapsed > 0 && listened != null && listened.id == id) {
                db.recordListening(listened, elapsed)
                withContext(Dispatchers.Main) {
                    if (page == Page.Stats) updateStats()
                }
            }
            if (status.queue.none { it.startsWith("netease:") }) {
                db.checkpoint(status.queue, id, status.position, status.currentIndex ?: -1, status.repeat, status.shuffle)
            }
        }
    }

    private fun libraryTask(
        success: String? = null,
        work: Library.(LibrarySnapshot) -> LibrarySnapshot,
    ) = libraryUpdate(success) { before -> runInterruptible(writer) { store.value.work(before) } }

    private fun libraryUpdate(
        success: String?,
        update: suspend CoroutineScope.(LibrarySnapshot) -> LibrarySnapshot,
    ) {
        if (busy || closing || localLikes.isNotEmpty()) {
            notice = "正在更新音乐库，请稍候"
            return
        }
        busy = true
        scope.launch {
            try {
                val before = data
                data = update(before)
                if (success != null) notice = success
            } finally {
                busy = false
                if (page == Page.Stats) updateStats()
            }
        }
    }

    private fun updateStats() {
        if (closing || busy) return
        statsJob?.cancel()
        statsJob =
            scope.launch {
                val current = data
                val totals = runInterruptible(writer) { store.value.stats(current.songs) }
                if (page == Page.Stats && current.positions === data.positions) data = data.copy(stats = totals)
            }
    }

    fun dismissNotice(old: Notice) {
        if (currentNotice === old) currentNotice = null
    }

    fun systemControls(visible: Boolean) = updateOptions(options.copy(systemMedia = visible))

    fun attachMedia(window: com.sun.jna.Pointer) {
        scope.launch {
            try {
                serveMedia(window, player, snapshotFlow { optionsReady && options.systemMedia }) { mediaStatus.value = it }
            } finally {
                mediaStatus.value = MediaAvailability.Idle
            }
        }
    }

    fun resetWindows() {
        lyricsLocked = false
        updateOptions(options.copy(miniAnchor = null, lyricsAnchor = null))
        windowRevision++
    }

    fun showMini(open: Boolean) {
        if (open) show(null)
        mini = open
    }

    fun showDesktopLyrics(open: Boolean) {
        if (!open) lyricsLocked = false
        desktopLyrics = open
    }

    fun lockLyrics(lock: Boolean) {
        if (lock && (!desktopLyrics || !canLockLyrics())) {
            notice = desktopText("floating.noLock")
            return
        }
        lyricsLocked = lock
    }

    fun pinMini(pin: Boolean) = updateOptions(options.copy(pinned = pin))

    fun lyricSize(delta: Int) = updateOptions(options.copy(captionSize = (options.captionSize + delta).coerceIn(18, 40)))

    fun secondLine(show: Boolean) = updateOptions(options.copy(secondLine = show))

    fun rememberMini(point: WindowAnchor) = updateOptions(options.copy(miniAnchor = point))

    fun rememberCaptions(point: WindowAnchor) = updateOptions(options.copy(lyricsAnchor = point))

    fun sortTracks(next: TrackOrder?) {
        order = next
        locateId = null
    }

    fun locateSong() {
        val id = player.state.value.id
        if (id == null) {
            notice = desktopText("player.choose")
        } else if (id !in data.positions) {
            show(Panel.Queue)
        } else {
            navigate(Page.Library)
            show(null)
            locateId = id
        }
    }

    fun located(id: String) {
        if (locateId == id) locateId = null
    }

    fun focusSearch() {
        mini = false
        show(null)
        immersive = false
        if (page == Page.Settings || page == Page.Stats || page == Page.Buttons || (page == Page.Online && cloudUser == null)) navigate(Page.Library)
        searchRequested = true
    }

    fun searchFocused() {
        searchRequested = false
    }

    fun showPlayer(open: Boolean) {
        mini = false
        if (open && active == null) {
            notice = desktopText("player.choose")
            return
        }
        if (open && panel == Panel.Lyrics) show(null)
        searchRequested = false
        immersive = open
    }

    fun navigate(target: Page) {
        mini = false
        sortTracks(null)
        searchRequested = false
        immersive = false
        if (page == Page.Online && target != Page.Online) cancelCloud()
        if (page == Page.Buttons && target != page) buttons.leave()
        page = target
        playlist = null
        query = ""
        if (page == Page.Stats) updateStats() else statsJob?.cancel()
        if (page == Page.Online && cloudUser == null) {
            cloudCall {
                cloudUser = withContext(Dispatchers.IO) { cloud.status() }
                if (cloudUser != null) loadLists()
            }
        }
    }

    fun openHandoff() = receiveHandoff(HandoffRequest())

    fun receiveHandoff(request: HandoffRequest) {
        if (mini) showMini(false)
        handoff = request
    }

    fun closeHandoff() {
        handoff = null
    }

    fun acceptHandoff(plan: HandoffPlan): Boolean {
        val local = data.positions[plan.song.id]?.let { data.songs.getOrNull(it) }
        if (closing || handoff == null || !plan.current(player.state.value, local)) return false
        player.acceptHandoff(plan)
        closeHandoff()
        return true
    }

    fun show(target: Panel?) {
        if (target != null) mini = false
        if (target == Panel.Lyrics) immersive = false
        if (panel == Panel.Assistant && target != panel) assistant.close()
        if (target == Panel.Assistant) {
            searchRequested = false
            assistant.focus()
        }
        panel = target
    }

    private fun updateOptions(next: DesktopOptions) {
        if (next == options || closing) return
        if (next.volume != volume) player.volume(next.volume)
        options = next
        saveOptions?.cancel()
        saveOptions =
            scope.launch {
                delay(350)
                withContext(writer) { next.write(directory) }
            }
    }

    fun adjustVolume(value: Float) = updateOptions(options.withVolume(value))

    fun toggleMute() = updateOptions(options.copy(muted = !options.muted))

    fun refreshDevices() {
        probing?.cancel()
        probing = scope.launch { audioDevices() }
    }

    suspend fun audioDevices(): List<OutputDevice> {
        val available = runInterruptible(Dispatchers.IO) { OutputDevice.available() }
        outputs = available
        return available
    }

    private fun reload(
        success: String,
        mutation: Library.() -> Unit,
    ) = libraryTask(success) {
        mutation()
        publishedSnapshot()
    }

    private fun Library.publishedSnapshot(): LibrarySnapshot {
        val updated = snapshot(includeStats = false)
        player.reconcile { id -> updated.positions[id]?.let(updated.songs::get) }
        return updated
    }

    fun scan(root: File) = scanDirectoryTree(root)

    fun refresh() = scanDirectoryTree(null)

    fun cancelScan() {
        val job = scanJob ?: return
        job.cancel()
        notice = desktopText("scan.cancelled")
    }

    private fun scanDirectoryTree(root: File?) =
        libraryUpdate(null) { before ->
            scanJob = coroutineContext.job
            inspected.value = 0
            var count = 0
            val plans =
                try {
                    val requests = runInterruptible(writer) { store.value.prepareScan(root) }
                    // Walking removable drives must not occupy the library writer or delay listening checkpoints.
                    runInterruptible(Dispatchers.IO) {
                        requests.map { request ->
                            request.read {
                                count++
                                if (count % 64 == 0) inspected.value = count
                            }
                        }
                    }
                } finally {
                    scanJob = null
                    inspected.value = null
                }
            ensureActive()
            val changed = plans.sumOf { it.changed.size }
            val removed = plans.sumOf { it.removed.size }
            if (changed == 0 && removed == 0 && plans.all { it.root.path in before.roots }) {
                notice = desktopText("scan.same")
                before
            } else {
                val updated =
                    runInterruptible(writer) {
                        store.value.commitScans(plans)
                        store.value.publishedSnapshot()
                    }
                notice = desktopText("scan.done").format(changed, removed)
                updated
            }
        }

    fun forget(root: File) {
        dialog =
            Confirmation("移除音乐目录", "仅从 AMI 移除，磁盘上的文件会保留。") {
                reload("已移除目录") { removeRoot(root) }
            }
    }

    fun backup(
        file: File,
        export: Boolean,
    ) {
        if (export) {
            libraryTask("已导出个人数据") {
                exportBackup(file)
                it
            }
        } else {
            dialog =
                Confirmation("合并个人数据", "将备份中的个人数据合并到此设备。请选择可信来源的备份文件。") {
                    reload("已完成合并") { importBackup(file) }
                }
        }
    }

    fun liked(song: Song): Boolean {
        if (song.neteaseId == null) return localLikes[song.id] ?: (song.id in data.favorites)
        return song.neteaseId in cloudFavorites
    }

    fun favorite(
        song: Song,
        like: Boolean,
    ) {
        if (song.neteaseId == null) {
            likeLocal(song.id, like)
        } else {
            val session = account
            scope.launch {
                withContext(Dispatchers.IO) { cloud.setFavorite(song, like) }
                if (session == account) cloudFavorites = cloud.favoriteIds
            }
        }
    }

    // Serialize writes per track and coalesce repeated toggles. Restore the last confirmed value on failure.
    private fun likeLocal(
        id: String,
        like: Boolean,
    ) {
        if (closing || busy || id !in data.positions) {
            notice = "曲库正在更新或歌曲已移除"
            return
        }
        if (localLikes.put(id, like) != null) return
        scope.launch {
            try {
                while (true) {
                    val desired = localLikes.getValue(id)
                    if (desired == (id in data.favorites)) break
                    withContext(writer) { store.value.setFavorite(id, desired) }
                    data = data.withFavorite(id, desired)
                }
            } finally {
                localLikes.remove(id)
            }
        }
    }

    private suspend fun availableLocal(song: Song): Boolean {
        val readable = runInterruptible(Dispatchers.IO) { song.readable() }
        return readable && sourcesReady && data.positions[song.id]?.let(data.songs::getOrNull) == song
    }

    fun undoFromPanel(revision: Long) {
        scope.launch { undoQueue(revision)?.let { notice = it } }
    }

    suspend fun undoQueue(revision: Long): String? {
        val change = player.undoable.value ?: return desktopText("queue.changed")
        if (change.from == null) {
            val available = if (change.song.neteaseId == null) availableLocal(change.song) else cloudUser != null
            if (!available) return desktopText("queue.unavailable")
        }
        if (closing || player.state.value.queueRevision != revision || player.undoable.value !== change) return desktopText("queue.changed")
        player.undoEdit(revision)
        return null
    }

    fun addFromMenu(
        song: Song,
        next: Boolean,
        expected: PlaybackState,
    ) {
        scope.launch { notice = queueSong(song, next, expected) }
    }

    suspend fun queueSong(
        song: Song,
        next: Boolean,
        expected: PlaybackState,
    ): String {
        if (!availableLocal(song)) return desktopText("queue.unavailable")
        player.enqueue(song, next, expected)?.let { return it }
        return when {
            expected.queue.isEmpty() -> desktopText("queue.first")
            next -> desktopText("queue.nextDone")
            else -> desktopText("queue.endDone")
        }
    }

    fun saveList(
        name: String,
        ids: List<String>,
    ) = libraryTask("歌单已保存") {
        savePlaylist(name.trim(), ids)
        updatedPlaylists(it)
    }

    fun deleteList(name: String) {
        dialog =
            Confirmation("删除歌单", "确定删除「$name」吗？音乐文件会保留。") {
                libraryTask("歌单已删除") {
                    deletePlaylist(name)
                    updatedPlaylists(it)
                }
                playlist = null
            }
    }

    fun scene(
        songs: List<Song>,
        minutes: Int,
        pinned: Set<String> = emptySet(),
        excluded: Set<String> = emptySet(),
    ) {
        if (minutes !in 1..240) return
        val session = account
        val library = data
        val expected = player.state.value
        scope.launch {
            val result = arrange(songs, minutes, pinned, excluded)
            if (session == account && library.sameSources(data) && result.isNotEmpty()) {
                player.replaceQueue(result, 0, expected)
            } else {
                notice = "没有找到符合条件的歌曲"
            }
        }
    }

    suspend fun ask(text: String): String = withContext(Dispatchers.IO) { ai.ask(text) }

    fun configure(
        key: String?,
        model: String,
        finished: (Boolean) -> Unit = {},
    ) {
        if (modelUpdate != null) return
        val removing = key == ""
        // Take the slot before launching. A second press may arrive before Compose redraws.
        modelUpdate = if (removing) ModelUpdate.Remove else ModelUpdate.Save
        scope.launch {
            var saved = false
            try {
                val (configured, selected, complete) =
                    withContext(writer) {
                        val success = ai.configure(key, model)
                        // The key store and model file can succeed independently.
                        Triple(ai.hasKey(), ai.model, success)
                    }
                hasKey = configured
                selectModel(selected)
                saved = complete
                notice =
                    when {
                        !complete -> if (removing) "密钥删除失败，请重试" else "设置未能全部保存，请检查密钥与目录权限"
                        removing -> "密钥已删除"
                        else -> "模型设置已保存"
                    }
            } finally {
                modelUpdate = null
                if (isActive) finished(saved)
            }
        }
    }

    fun translate() {
        if (translating || lyrics.isEmpty() || !hasKey) return
        val input = lyrics
        val song = active ?: return
        val model = aiModel
        translateJob =
            scope.launch {
                translating = true
                try {
                    val result = withContext(Dispatchers.IO) { ai.translate(input.map { it.text }) }
                    if (active == song && lyrics === input && model == aiModel) {
                        translation = result
                        if (song.neteaseId == null) withContext(writer) { store.value.saveTranslation(song, input, model, result) }
                    }
                } finally {
                    if (translateJob === coroutineContext.job) translating = false
                }
            }
    }

    private fun cloudCall(action: suspend () -> Unit) {
        cancelCloud()
        val token = account
        cloudJob =
            scope.launch {
                cloudBusy = true
                try {
                    action()
                } finally {
                    if (token == account) {
                        cloudBusy = false
                        loginUrl = null
                    }
                }
            }
    }

    fun cancelCloud() {
        cloudJob?.cancel()
        cloudJob = null
        cloudBusy = false
        loginUrl = null
        scanned = false
        account++
    }

    private suspend fun loadLists() {
        cloudFavorites = cloud.favoriteIds
        cloudLists = withContext(Dispatchers.IO) { cloud.playlists() }
    }

    fun login() =
        cloudCall {
            cloudUser = cloud.login({ loginUrl = it }, { scanned = true })
            loginUrl = null
            loadLists()
        }

    fun logout() =
        cloudCall {
            assistant.close()
            player.clearCloud()
            cloudFavorites = emptySet()
            cloudUser = null
            cloudPage = null
            cloudLists = emptyList()
            cloudCollection = null
            cloudQuery = ""
            withContext(NonCancellable + Dispatchers.IO) { cloud.logout() }
        }

    fun cloudHome(albums: Boolean = false) =
        cloudCall {
            cloudPage = null
            cloudQuery = ""
            cloudCollection = null
            if (albums) cloudLists = withContext(Dispatchers.IO) { cloud.albums() } else loadLists()
        }

    fun online(
        list: CloudPlaylist? = null,
        text: String = "",
        more: Boolean = false,
    ) = cloudCall {
        val previous = if (more) cloudPage else null
        val offset = previous?.nextOffset ?: 0
        val result =
            withContext(Dispatchers.IO) {
                if (list != null) cloud.tracks(list, offset) else cloud.search(text, offset)
            }
        cloudCollection = list
        cloudQuery = text
        cloudPage = if (previous == null) result else result.copy(songs = previous.songs + result.songs)
    }

    suspend fun shutdown() {
        if (closing) return
        closing = true
        assistant.close()
        scope.coroutineContext.job.cancelAndJoin()
        player.shutdown()
        pending.complete()
        pending.join()
        withContext(writer) {
            if (optionsReady && saveOptions != null && directory.isDirectory) {
                try {
                    options.write(directory)
                } catch (_: java.io.IOException) {
                    // Do not let a read-only directory keep the database or audio device open.
                }
            }
            if (store.isInitialized()) store.value.close()
            if (cloudStore.isInitialized()) cloud.close()
        }
        writer.close()
    }
}

internal suspend fun arrange(
    songs: List<Song>,
    minutes: Int,
    pinned: Set<String>,
    excluded: Set<String>,
): List<Song> =
    withContext(Dispatchers.Default) {
        val songsById = songs.associateBy { it.id }

        fun ref(id: String) = SceneTrackRef(SceneSource.LOCAL, id)
        val candidates = sceneCandidates(listOf(songs.map { SceneTrack(ref(it.id), it.title, it.artist, it.album, it.duration) }))
        sceneSequence(candidates, minutes, pinned.mapTo(mutableSetOf(), ::ref), excluded.mapTo(mutableSetOf(), ::ref))
            .mapNotNull { songsById[it.ref.id] }
    }
