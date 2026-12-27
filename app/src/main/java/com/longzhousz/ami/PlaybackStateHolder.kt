package com.longzhousz.ami

import android.app.Application
import com.longzhousz.ami.core.CurrentLyrics
import com.longzhousz.ami.core.ErrorCode
import com.longzhousz.ami.core.ModelProvider
import com.longzhousz.ami.core.Song
import com.longzhousz.ami.core.SongLyrics
import com.longzhousz.ami.core.isCloudSong
import com.longzhousz.ami.data.AppDiagnostics
import com.longzhousz.ami.data.LibraryRepository
import com.longzhousz.ami.data.TranslationClient
import com.longzhousz.ami.data.TranslationModelCatalog
import com.longzhousz.ami.data.TranslationModelState
import com.longzhousz.ami.playback.PlaybackState
import com.longzhousz.ami.playback.PlayerConnection
import com.longzhousz.ami.playback.playNextDestination
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

class PlaybackStateHolder internal constructor(
    private val app: Application,
    private val repository: LibraryRepository,
    private val scope: CoroutineScope,
    private val message: (String?) -> Unit,
    clientFactory: (LibraryRepository, TranslationModelCatalog) -> TranslationClient,
    catalogFactory: (LibraryRepository) -> TranslationModelCatalog,
) {
    val cloud = repository.cloud
    val player = PlayerConnection(app)
    private val _playerSelection = MutableStateFlow(0)
    val playerSelection = _playerSelection.asStateFlow()
    private val _translations = MutableStateFlow<List<String>?>(null)
    val translations = _translations.asStateFlow()
    private val _translating = MutableStateFlow(false)
    val translating = _translating.asStateFlow()
    private val _hasKey = MutableStateFlow(false)
    private var keyStatusRevision = 0L
    val hasKey = _hasKey.asStateFlow()
    val translationModels = catalogFactory(repository)
    private val activeConnectionTest = MutableStateFlow<TranslationModelState?>(null)
    internal val connectionTest = activeConnectionTest.asStateFlow()
    private var connectionTestJob: Job? = null
    private val _translationStyle = MutableStateFlow(repository.prefs.getString("style", TranslationClient.DEFAULT_STYLE)!!)
    val translationStyle = _translationStyle.asStateFlow()
    private val client = clientFactory(repository, translationModels)
    private val _lyrics = MutableStateFlow(CurrentLyrics())
    val lyrics = _lyrics.asStateFlow()
    private val uiActive = MutableStateFlow(true)
    private val restoreRevision = MutableStateFlow(0)
    private var translationJob: Deferred<List<String>>? = null
    private var translationEpoch = 0L
    private var lastQueueEdit: QueueEdit? = null
    private var stateKey: LyricsKey? = null
    private var translationKey: LyricsKey? = null
    private val songSources =
        combine(repository.library, cloud.catalog) { library, online -> library to online }
            .stateIn(scope, SharingStarted.Eagerly, repository.library.value to cloud.catalog.value)
    val currentSong: StateFlow<Song?> =
        combine(player.state.map { it.id }.distinctUntilChanged(), repository.library, cloud.catalog) { id, local, online ->
            local.songsById[id] ?: online[id]
        }.distinctUntilChanged().stateIn(scope, SharingStarted.WhileSubscribed(5000), null)

    private data class LyricsKey(
        val id: String?,
        val revision: String,
        val model: String,
        val generation: Long,
        val translationRevision: Long,
        val style: String,
    )

    private data class LyricsRequest(
        val song: Song?,
        val next: Song?,
        val key: LyricsKey,
        val active: Boolean,
        val prefetch: Boolean,
        val restoreRevision: Int = 0,
    )

    fun findSong(id: String?) = repository.library.value.songsById[id] ?: cloud.catalog.value[id]

    private suspend fun loadLyrics(song: Song) = if (song.isCloudSong()) cloud.lyrics(song) else repository.lyrics.load(song)

    private fun currentKey(): LyricsKey {
        val song = findSong(player.state.value.id)
        val config = translationModels.state.value
        return LyricsKey(song?.id, song?.lyricsVersion.orEmpty(), config.cacheModel, config.generation, config.translationRevision, _translationStyle.value)
    }

    private fun publish(value: CurrentLyrics) {
        _lyrics.value = value
        _translations.value = value.translation
        _translating.value = value.translating
    }

    private fun isCurrentLyrics(
        key: LyricsKey,
        document: SongLyrics,
        epoch: Long,
    ) = translationEpoch == epoch && currentKey() == key && _lyrics.value.document === document

    fun setUiActive(active: Boolean) {
        uiActive.value = active
        repository.setUiActive(active)
        if (!active) {
            lastQueueEdit = null
            repository.lyrics.trim()
            repository.trimCloud()
            if (_lyrics.value.document
                    ?.original
                    ?.isEmpty() == true && findSong(player.state.value.id)?.hasLyrics == true
            ) {
                publish(_lyrics.value.copy(document = null))
            }
        }
    }

    fun act(
        name: String,
        block: () -> Unit,
    ) {
        tryAction(name) {
            block()
            true
        }
    }

    internal fun jumpInQueue(
        expected: PlaybackState,
        index: Int,
    ) = tryAction("player.jump") {
        if (!matchesQueue(expected, index)) return@tryAction queueChanged()
        player.jump(index)
        true
    }

    internal fun playNext(
        expected: PlaybackState,
        index: Int,
    ) = tryAction("queue.reorder") {
        if (!canEditQueue(expected, index)) return@tryAction queueChanged()
        val destination = player.state.value.playNextDestination(index) ?: return@tryAction queueChanged()
        if (index == destination) return@tryAction false
        changeQueue(index, destination)
        true
    }

    internal fun removeFromQueue(
        expected: PlaybackState,
        index: Int,
    ) = tryAction("queue.remove") {
        if (!canEditQueue(expected, index)) return@tryAction queueChanged()
        changeQueue(index, null)
        true
    }

    /** Shared by the queue sheet and the assistant. Keep only one inverse, never a playlist copy. */
    internal fun changeQueue(
        index: Int,
        destination: Int?,
    ) {
        val before = player.state.value
        val song = findSong(before.queue[index])
        val session = cloud.likes.value.session
        val origin = if (song?.isCloudSong() == true) cloud.activeQueue?.origin else null
        if (destination == null) player.removeQueueItem(index) else player.moveQueueItem(index, destination)
        val after = player.state.value
        lastQueueEdit =
            if (song == null || index == before.currentIndex || after.id != before.id || after.queueRevision == before.queueRevision) {
                null
            } else {
                QueueEdit(after.queueRevision, player.mediaSelectionRevision, session, song, origin, index, destination)
            }
    }

    internal fun undoableQueueRevision(hidden: Set<String>): Long? = lastQueueEdit?.takeIf { it.isCurrent(player, repository, hidden) }?.revision

    internal suspend fun undoQueueChange(
        revision: Long,
        hidden: Set<String>,
        isCurrent: () -> Boolean,
    ): Boolean =
        withContext(Dispatchers.Main.immediate) {
            val edit = lastQueueEdit ?: return@withContext false
            if (undoableQueueRevision(hidden) != revision || !edit.canRestore(repository.context)) return@withContext false
            ensureActive()
            if (!isCurrent() || lastQueueEdit !== edit || undoableQueueRevision(hidden) != revision || !player.queueMatches(player.state.value.queue)) return@withContext false
            tryAction("queue.undo") {
                edit.restore(player, repository.context).also { if (it) lastQueueEdit = null }
            }
        }

    private fun queueChanged(): Boolean {
        message(app.getString(R.string.queue_changed))
        return false
    }

    private fun canEditQueue(
        expected: PlaybackState,
        index: Int,
    ): Boolean = cloud.radio.value == null && expected.currentIndex != index && player.state.value.currentIndex == expected.currentIndex && matchesQueue(expected, index)

    private fun matchesQueue(
        expected: PlaybackState,
        index: Int,
    ): Boolean = index in expected.queue.indices && player.state.value.queueRevision == expected.queueRevision && player.queueMatches(expected.queue)

    internal fun tryAction(
        name: String,
        block: () -> Boolean,
    ): Boolean =
        try {
            block().also { applied ->
                if (applied) {
                    if (name == "player.play" || name == "player.jump") _playerSelection.value++
                    repository.scope.launch { repository.db.log(name, "user", "success") }
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            AppDiagnostics.errors.record(ErrorCode.PLAYER_COMMAND, failure)
            message("操作未完成，播放服务可能正在连接，请稍后重试")
            false
        }

    internal fun actForAgent(
        name: String,
        block: () -> Unit,
    ) {
        val applied =
            tryAction(name) {
                block()
                true
            }
        check(applied) { "播放器未接受此操作" }
    }

    private fun startTranslation(
        song: Song,
        force: Boolean,
        owner: CoroutineScope = scope,
    ): Deferred<List<String>>? {
        val key = currentKey()
        if (key.id != song.id) return null
        translationJob?.takeIf { it.isActive && translationKey == key }?.let { return it }
        translationJob?.cancel()
        val epoch = ++translationEpoch
        stateKey = key
        translationKey = key
        val current = _lyrics.value.takeIf { it.songId == song.id && it.revision == key.revision } ?: CurrentLyrics(song.id, key.revision)
        publish(current.copy(translating = true))
        val task =
            owner.async(start = CoroutineStart.LAZY) {
                try {
                    val summary = findSong(song.id) ?: throw CancellationException("Song removed")
                    val document = loadLyrics(summary)
                    ensureActive()
                    if (currentKey() != key || document.revision != key.revision) throw CancellationException("Lyrics changed")
                    val result = client.translate(summary.copy(lyrics = document.original, lyricTranslation = document.translated), document.lines, force)
                    ensureActive()
                    if (translationEpoch == epoch && currentKey() == key) {
                        publish(CurrentLyrics(song.id, key.revision, document, result))
                        message("翻译已保存，可离线查看")
                    }
                    result
                } finally {
                    if (translationEpoch == epoch && currentKey() == key) publish(_lyrics.value.copy(translating = false))
                }
            }
        translationJob = task
        task.start()
        return task
    }

    fun translate(
        song: Song,
        force: Boolean = false,
    ) {
        if (currentKey().id != song.id) return
        val key = currentKey()
        if (translationModels.state.value.selection
                .isBlank()
        ) {
            message("请先在翻译模型中填写推理接入点 ID")
            return
        }
        val task = startTranslation(song, force) ?: return
        scope.launch {
            try {
                task.await()
            } catch (
                e: CancellationException,
            ) {
                throw e
            } catch (e: Exception) {
                AppDiagnostics.errors.record(ErrorCode.TRANSLATION, e)
                if (currentKey() == key) message("翻译未完成，请检查密钥与网络后重试")
            }
        }
    }

    // Parsed lyric input can fail at several boundaries; keep playback and the previous translation intact.
    @Suppress("TooGenericExceptionCaught")
    fun showNeteaseTranslation(song: Song) {
        val key = currentKey()
        val document = _lyrics.value.document?.takeIf { key.id == song.id && _lyrics.value.songId == song.id && _lyrics.value.revision == key.revision } ?: return
        val session = cloud.likes.value.session
        val epoch = ++translationEpoch
        translationJob?.cancel()
        publish(_lyrics.value.copy(translating = true))
        scope.launch {
            try {
                val translated = withContext(Dispatchers.Default) { document.embeddedTranslation }
                if (isCurrentLyrics(key, document, epoch)) {
                    if (!song.isCloudSong() || cloud.likes.value.session == session) {
                        if (translated == null) message("这首歌暂无可显示的网易云译文")
                        publish(_lyrics.value.copy(translation = translated ?: _lyrics.value.translation, translating = false))
                    } else {
                        publish(_lyrics.value.copy(translating = false))
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (alignmentFailure: Exception) {
                AppDiagnostics.errors.record(ErrorCode.LYRICS_READ, alignmentFailure)
                if (isCurrentLyrics(key, document, epoch)) {
                    publish(_lyrics.value.copy(translating = false))
                    if (!song.isCloudSong() || cloud.likes.value.session == session) message("网易云译文暂时无法读取")
                }
            }
        }
    }

    fun refreshModels(force: Boolean = false) {
        val origin = translationModels.state.value
        if (!origin.provider.supportsModelList) return
        scope.launch {
            val state = translationModels.refresh(force, origin)
            if (force && state.generation == origin.generation) message(state.error ?: "模型预设已更新")
        }
    }

    fun selectTranslationModel(selection: String) {
        translationModels.select(selection)
    }

    fun setAutomaticModelUpdates(enabled: Boolean) {
        translationModels.setAutomaticUpdates(enabled)
        if (enabled) refreshModels()
    }

    fun setTranslationStyle(style: String) {
        repository.prefs
            .edit()
            .putString("style", style)
            .apply()
        _translationStyle.value = style
    }

    fun selectProvider(provider: ModelProvider) {
        if (translationModels.state.value.provider == provider) return
        translationModels.selectProvider(provider)
        _hasKey.value = false
    }

    private fun readKeyStatus() {
        val provider = translationModels.state.value.provider
        val revision = ++keyStatusRevision
        scope.launch {
            val configured = withContext(Dispatchers.IO) { repository.modelSecret(provider).configured() }
            if (keyStatusRevision == revision && translationModels.state.value.provider == provider) _hasKey.value = configured
        }
    }

    internal fun restoreModels(values: Map<String, String>) {
        val previous = translationModels.state.value
        translationModels.restore(values)
        if (previous.generation == translationModels.state.value.generation) return
        _hasKey.value = false
    }

    internal suspend fun readChatKey(origin: TranslationModelState): String? =
        repository.modelKeyMutex.withLock {
            if (origin.chatGeneration != translationModels.state.value.chatGeneration) throw CancellationException("Model configuration changed")
            repository.modelSecret(origin.provider).read()
        }

    suspend fun saveProviderKey(
        provider: ModelProvider,
        value: String,
    ): Boolean =
        repository.modelKeyMutex.withLock {
            translationModels.keyChange(provider, writing = true)
            var saved = false
            try {
                withContext(NonCancellable) {
                    withContext(Dispatchers.IO) { repository.modelSecret(provider).save(value) }
                }
                saved = true
            } catch (failure: Exception) {
                if (failure is CancellationException) throw failure
                AppDiagnostics.errors.record(ErrorCode.TRANSLATION_KEY, failure)
            } finally {
                translationModels.keyChange(provider, writing = false, saved = saved)
            }
            currentCoroutineContext().ensureActive()
            if (translationModels.state.value.provider == provider) {
                if (saved) {
                    keyStatusRevision++
                    _hasKey.value = value.isNotBlank()
                    message(if (value.isBlank()) "API Key 已删除" else "API Key 已加密保存")
                    if (value.isNotBlank() && translationModels.state.value.automaticUpdates) refreshModels(force = true)
                } else {
                    message("密钥保存失败，请重试")
                }
            }
            saved
        }

    fun testConnection() {
        val origin = translationModels.state.value
        if (activeConnectionTest.value?.sameTranslationConfiguration(origin) == true || origin.updatingKey) return
        connectionTestJob?.cancel()
        if (origin.selection.isBlank()) {
            message("请先在翻译模型中填写推理接入点 ID")
            return
        }
        activeConnectionTest.value = origin
        connectionTestJob =
            scope.launch {
                try {
                    client.testConnection(origin)
                    if (origin.sameTranslationConfiguration(translationModels.state.value)) message("${origin.provider.displayName} 翻译连接正常")
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    if (origin.sameTranslationConfiguration(translationModels.state.value)) {
                        AppDiagnostics.errors.record(ErrorCode.TRANSLATION_CONNECTION, failure)
                        message("翻译连接未完成，请检查模型、密钥与网络后重试")
                    }
                } finally {
                    activeConnectionTest.compareAndSet(origin, null)
                }
            }
    }

    init {
        scope.launch {
            translationModels.state
                .map { it.chatGeneration }
                .distinctUntilChanged()
                .collect { readKeyStatus() }
        }
        scope.launch {
            translationModels.state.collect {
                val running = activeConnectionTest.value
                if (running != null && !running.sameTranslationConfiguration(translationModels.state.value)) {
                    activeConnectionTest.value = null
                    connectionTestJob?.cancel()
                }
            }
        }
        // The online home does not need to load a large local collection into memory.
        scope.launch {
            player.state.map { it.id }.distinctUntilChanged().collect { id ->
                if (id != null && !id.startsWith("netease:")) repository.load()
            }
        }
        scope.launch {
            combine(
                player.state
                    .map {
                        Triple(it.id, it.nextId, it.advancing && it.repeat != androidx.media3.common.Player.REPEAT_MODE_ONE)
                    }.distinctUntilChanged(),
                songSources,
                translationModels.state
                    .map { Triple(it.cacheModel, it.generation, it.translationRevision) }
                    .distinctUntilChanged(),
                translationStyle,
                combine(uiActive, restoreRevision) { active, revision -> active to revision },
            ) { playback, library, selection, style, active ->
                val song = library.first.songsById[playback.first] ?: library.second[playback.first]
                val next = library.first.songsById[playback.second] ?: library.second[playback.second]
                LyricsRequest(song, next, LyricsKey(song?.id, song?.lyricsVersion.orEmpty(), selection.first, selection.second, selection.third, style), active.first, playback.third, active.second)
            }.distinctUntilChanged().collectLatest { request ->
                val key = request.key
                if (stateKey != key) {
                    stateKey = key
                    translationEpoch++
                    translationJob?.cancel()
                    publish(CurrentLyrics(key.id, key.revision))
                }
                val song = request.song
                if (!request.active || song == null) return@collectLatest
                try {
                    if (_lyrics.value.document == null) {
                        val epoch = translationEpoch
                        val document = loadLyrics(song)
                        if (!uiActive.value || currentKey() != key || document.revision != key.revision) return@collectLatest
                        val cached =
                            if (epoch == translationEpoch && document.lines.isNotEmpty()) {
                                client.cached(
                                    song,
                                    document.lines,
                                    key.model,
                                    key.style,
                                )
                            } else {
                                null
                            }
                        if (!uiActive.value || currentKey() != key) return@collectLatest
                        if (epoch == translationEpoch) {
                            publish(CurrentLyrics(song.id, key.revision, document, cached))
                        } else {
                            publish(_lyrics.value.copy(document = document))
                        }
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    AppDiagnostics.errors.record(ErrorCode.LYRICS_READ, failure)
                    if (currentKey() == key) {
                        publish(
                            CurrentLyrics(
                                song.id,
                                key.revision,
                                com.longzhousz.ami.core
                                    .SongLyrics(revision = key.revision),
                            ),
                        )
                        message("歌词暂时无法读取，音乐仍可播放")
                    }
                    return@collectLatest
                }
                // Only one neighbor, within a byte budget, and cancelled as soon as the UI stops or the track changes.
                try {
                    if (request.prefetch) {
                        delay(700) // Let the current song and opening animation settle first.
                        request.next?.takeIf { it.id != song.id }?.let { next ->
                            kotlinx.coroutines.coroutineScope {
                                launch {
                                    try {
                                        com.longzhousz.ami.ui
                                            .preparePlayerArtwork(app, next.cover)
                                    } catch (
                                        cancelled: CancellationException,
                                    ) {
                                        throw cancelled
                                    } catch (failure: Exception) {
                                        AppDiagnostics.errors.record(ErrorCode.LYRICS_PREFETCH, failure)
                                        // Optional artwork cannot affect audio/lyrics.
                                    }
                                }
                                loadLyrics(next)
                            }
                        }
                    }
                } catch (
                    cancelled: CancellationException,
                ) {
                    throw cancelled
                } catch (failure: Exception) {
                    AppDiagnostics.errors.record(ErrorCode.LYRICS_PREFETCH, failure)
                    // A failed prefetch must not interrupt the current song.
                }
            }
        }
    }

    internal suspend fun translateForBridge(
        song: Song,
        force: Boolean = false,
    ) = (startTranslation(song, force) ?: error("当前歌曲已经切换")).await()

    internal suspend fun translateForAssistant(song: Song) = kotlinx.coroutines.coroutineScope { (startTranslation(song, force = false, owner = this) ?: error("当前歌曲已经切换")).await() }

    fun reloadPersonalSettings() {
        translationEpoch++
        translationJob?.cancel()
        stateKey = null
        publish(CurrentLyrics(player.state.value.id))
        _translationStyle.value = repository.prefs.getString("style", TranslationClient.DEFAULT_STYLE)!!
        restoreRevision.value++
    }

    fun close() {
        player.release()
    }
}
