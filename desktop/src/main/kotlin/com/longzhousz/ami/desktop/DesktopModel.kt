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

internal class DesktopModel(
    private val directory: File,
) {
    private val handler = CoroutineExceptionHandler { _, _ -> notice = "操作未完成，请检查文件、网络或账号权限" }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + handler)
    private val writer = Executors.newSingleThreadExecutor { Thread(it, "AMI library").apply { isDaemon = true } }.asCoroutineDispatcher()
    private val store = lazy { Library(directory) }
    private val cloudStore = lazy { CloudMusic(directory.toPath()) }
    private val cloud by cloudStore
    private val ai by lazy { DesktopAi(directory) }
    var data by mutableStateOf(LibrarySnapshot())
        private set
    var busy by mutableStateOf(false)
        private set
    var notice by mutableStateOf<String?>(null)
    var dialog by mutableStateOf<Confirmation?>(null)
    var page by mutableStateOf(Page.Library)
        private set
    var panel by mutableStateOf<Panel?>(null)
        private set
    var query by mutableStateOf("")
    var playlist by mutableStateOf<String?>(null)
    var active by mutableStateOf<Song?>(null)
        private set
    var lyrics by mutableStateOf<List<LyricLine>>(emptyList())
        private set
    var translation by mutableStateOf<List<String>?>(null)
        private set
    var translating by mutableStateOf(false)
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
    private var cloudFavorites by mutableStateOf(emptySet<String>())
    private var cloudJob: Job? = null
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
    var volume by mutableFloatStateOf(1f)
        private set

    init {
        libraryTask {
            val initial = snapshot()
            player.restore(PlaybackSnapshot(initial.queue, initial.currentIndex, initial.positionMs, initial.repeat, initial.shuffle), initial.songs)
        }
        scope.launch {
            player.state.map { it.id }.distinctUntilChanged().collectLatest { id ->
                translateJob?.cancel()
                translating = false
                translation = null
                lyrics = emptyList()
                val song = player.queue.value.firstOrNull { it.id == id }
                active = song
                if (song != null) {
                    // A missing lyric must never stop the next track from being observed.
                    try {
                        if (song.neteaseId == null) {
                            val model = aiModel
                            val loaded =
                                withContext(writer) {
                                    val original = store.value.lyrics(song)
                                    original to store.value.cachedTranslation(song, original, model)
                                }
                            lyrics = loaded.first
                            translation = loaded.second
                        } else {
                            val document = withContext(Dispatchers.IO) { cloud.lyrics(song) }
                            lyrics = document.lines
                            translation = document.embeddedTranslation
                        }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: java.io.IOException) {
                        notice = "歌词暂时不可用"
                    } catch (_: IllegalStateException) {
                        notice = "歌词暂时不可用"
                    }
                }
            }
        }
        scope.launch {
            val (configured, model) = withContext(writer) { ai.hasKey() to ai.model }
            hasKey = configured
            aiModel = model
        }
        scope.launch {
            player.state
                .map { it.error }
                .distinctUntilChanged()
                .collect { if (it != null) notice = it }
        }
    }

    private fun checkpoint(
        status: PlaybackState,
        elapsed: Long,
    ) {
        val listened = player.queue.value.getOrNull(status.currentIndex ?: -1)
        playerWrites.launch {
            val db = store.value
            val id = status.id ?: return@launch
            if (elapsed > 0 && listened?.id == id) {
                db.recordListening(listened, elapsed)
                withContext(Dispatchers.Main) {
                    if (page == Page.Stats && !busy) libraryTask {}
                }
            }
            if (status.queue.none { it.startsWith("netease:") }) {
                db.checkpoint(status.queue, id, status.position, status.currentIndex ?: -1, status.repeat, status.shuffle)
            }
        }
    }

    private fun libraryTask(
        success: String? = null,
        work: Library.() -> Unit,
    ) {
        if (busy || closing) {
            notice = "正在更新音乐库，请稍候"
            return
        }
        busy = true
        scope.launch {
            try {
                val updated =
                    runInterruptible(writer) {
                        store.value.work()
                        store.value.snapshot()
                    }
                data = updated
                if (success != null) notice = success
            } finally {
                busy = false
            }
        }
    }

    fun navigate(target: Page) {
        if (page == Page.Online && target != Page.Online) cancelCloud()
        page = target
        playlist = null
        query = ""
        if (page == Page.Stats && !busy) libraryTask {}
        if (page == Page.Online && cloudUser == null) {
            cloudCall {
                cloudUser = withContext(Dispatchers.IO) { cloud.status() }
                if (cloudUser != null) loadLists()
            }
        }
    }

    fun show(target: Panel?) {
        if (panel == Panel.Assistant && target != panel) assistant.close()
        panel = target
    }

    fun adjustVolume(value: Float) {
        volume = value
        player.volume(value)
    }

    fun scan(root: File) = libraryTask("已更新音乐库") { scan(root) }

    fun refresh() = libraryTask("已重新扫描") { rescan() }

    fun forget(root: File) {
        dialog =
            Confirmation("移除音乐目录", "仅从 AMI 移除，磁盘上的文件会保留。") {
                libraryTask("已移除目录") { removeRoot(root) }
            }
    }

    fun backup(
        file: File,
        export: Boolean,
    ) {
        if (export) {
            libraryTask("已导出个人数据") { exportBackup(file) }
        } else {
            dialog =
                Confirmation("合并个人数据", "将备份中的个人数据合并到此设备。请选择可信来源的备份文件。") {
                    libraryTask("已完成合并") { importBackup(file) }
                }
        }
    }

    fun liked(song: Song): Boolean {
        if (song.neteaseId == null) return song.id in data.favorites
        return song.neteaseId in cloudFavorites
    }

    fun favorite(
        song: Song,
        like: Boolean,
    ) {
        if (song.neteaseId == null) {
            libraryTask { setFavorite(song.id, like) }
        } else {
            val session = account
            scope.launch {
                withContext(Dispatchers.IO) { cloud.setFavorite(song, like) }
                if (session == account) cloudFavorites = cloud.favoriteIds
            }
        }
    }

    fun saveList(
        name: String,
        ids: List<String>,
    ) = libraryTask("歌单已保存") { savePlaylist(name.trim(), ids) }

    fun deleteList(name: String) {
        dialog =
            Confirmation("删除歌单", "确定删除「$name」吗？音乐文件会保留。") {
                libraryTask("歌单已删除") { deletePlaylist(name) }
                playlist = null
            }
    }

    suspend fun cover(song: Song): ByteArray? = if (song.neteaseId == null) withContext(writer) { store.value.cover(song) } else null

    fun scene(
        songs: List<Song>,
        minutes: Int,
        pinned: Set<String> = emptySet(),
        excluded: Set<String> = emptySet(),
    ) {
        if (minutes !in 1..240) return
        val session = account
        scope.launch {
            val result = arrange(songs, minutes, pinned, excluded)
            if (session == account && result.isNotEmpty()) {
                player.play(result)
            } else {
                notice = "没有找到符合条件的歌曲"
            }
        }
    }

    suspend fun ask(text: String): String = withContext(Dispatchers.IO) { ai.ask(text) }

    fun configure(
        key: String?,
        model: String,
    ) {
        scope.launch {
            hasKey =
                withContext(writer) {
                    if (key != null) ai.setKey(key)
                    ai.model = model
                    ai.hasKey()
                }
            aiModel = model
            notice = "模型设置已保存"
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
                    if (lyrics === input && model == aiModel) {
                        translation = result
                        if (song.neteaseId == null) withContext(writer) { store.value.saveTranslation(song, input, model, result) }
                    }
                } finally {
                    translating = false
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
