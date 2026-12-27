package com.longzhousz.ami

import android.app.Application
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import androidx.core.net.toUri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.longzhousz.ami.core.CloudTrack
import com.longzhousz.ami.core.HandoffPlan
import com.longzhousz.ami.core.HandoffRequest
import com.longzhousz.ami.core.LibrarySnapshot
import com.longzhousz.ami.core.ModelProvider
import com.longzhousz.ami.core.MotionTempo
import com.longzhousz.ami.core.Song
import com.longzhousz.ami.core.experience.ExperienceCatalog
import com.longzhousz.ami.core.harness.HarnessKernel
import com.longzhousz.ami.core.harness.HarnessProvider
import com.longzhousz.ami.core.harness.PlaylistOperations
import com.longzhousz.ami.core.isCloudSong
import com.longzhousz.ami.data.DeepSeekExperienceChatClient
import com.longzhousz.ami.data.DeepSeekHttpApi
import com.longzhousz.ami.data.ExperienceChatClient
import com.longzhousz.ami.data.ExperienceStore
import com.longzhousz.ami.data.LibraryRepository
import com.longzhousz.ami.data.QqMusicSkillsSource
import com.longzhousz.ami.data.SecretStore
import com.longzhousz.ami.data.TranslationClient
import com.longzhousz.ami.data.TranslationModelCatalog
import com.longzhousz.ami.data.agentPlaybackHarnessProvider
import com.longzhousz.ami.data.localHarnessProvider
import com.longzhousz.ami.data.neteaseHarnessProvider
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

private const val ASSISTANT_BUTTON_ENABLED = "assistantButtonEnabled"

class AmiViewModel internal constructor(
    app: Application,
    clientFactory: (LibraryRepository, TranslationModelCatalog) -> TranslationClient,
    catalogFactory: (LibraryRepository) -> TranslationModelCatalog = { it.modelCatalog },
    experienceChatClient: ExperienceChatClient? = null,
    readExperienceKey: (suspend () -> String?)? = null,
    experienceStore: ExperienceStore? = null,
    experienceTurnRuntime: ExperienceTurnRuntime = builtInExperienceTurnRuntime(),
    harnessProviders: List<HarnessProvider> = emptyList(),
    val repository: LibraryRepository = (app as AmiApplication).repository,
) : AndroidViewModel(app) {
    constructor(app: Application) : this(app, { repository, models -> TranslationClient(repository, models) })

    val cloud = repository.cloud
    private val _message = MutableStateFlow<String?>(null)
    val message = _message.asStateFlow()
    private val initialPersonalDataRevision = repository.personalDataRevision.value
    private val _theme = MutableStateFlow(repository.prefs.getString("theme", "system")!!)
    val theme = _theme.asStateFlow()
    private val assistantEnabledState = MutableStateFlow(repository.prefs.getBoolean(ASSISTANT_BUTTON_ENABLED, false))
    internal val assistantEnabled = assistantEnabledState.asStateFlow()
    val playback = PlaybackStateHolder(app, repository, viewModelScope, ::showMessage, clientFactory, catalogFactory)
    val online = OnlineStateHolder(repository, viewModelScope, playback, ::showMessage)
    private val qqMusicSkills =
        if (BuildConfig.DEBUG || BuildConfig.BUILD_TYPE == "assistantTest") {
            QqMusicSkillsSource(SecretStore(app, "qqmusic_skills"))
        } else {
            null
        }
    internal val qqMusicKeyConfigured get() = qqMusicSkills?.configured
    internal val harness: HarnessKernel =
        HarnessKernel(
            listOfNotNull(
                PlaylistOperations.register(neteaseHarnessProvider(cloud, { online.onlineLibrary.value }, online::submitCloud), cloud.neteasePlaylists) { cloud.isAgentAccountCurrent(it.account) },
                PlaylistOperations.register(localHarnessProvider(repository, ::submitLocalHarness), repository.localPlaylists),
                agentPlaybackHarnessProvider(cloud, hiddenSources = { experiences.state.value.layout.hiddenSources }) { library.agentActions },
                qqMusicSkills?.provider,
            ) + harnessProviders,
        )
    val library = LibraryStateHolder(app, repository, viewModelScope, playback, online, harness, ::showMessage, ::restoreSettings)
    private val experienceCatalog = ExperienceCatalog(includeTrackDuration = BuildConfig.DEBUG || BuildConfig.BUILD_TYPE == "assistantTest")
    internal val experiences = ExperienceStateHolder(viewModelScope, experienceCatalog, experienceStore ?: ExperienceStore(app))
    internal val sceneMusic = SceneMusicGateway(this)
    internal val scenes =
        SceneController(
            viewModelScope,
            com.longzhousz.ami.data
                .SceneStore(app),
            sceneMusic,
        )
    internal val experienceRuntime = ExperienceRuntime(this, experienceCatalog, viewModelScope)
    internal val experienceChat =
        ExperienceChatHolder(
            viewModelScope,
            experienceRuntime,
            runtime = experienceTurnRuntime,
            modelConnection = {
                val config = playback.translationModels.state.value
                ChatModelConnection(
                    experienceChatClient ?: DeepSeekExperienceChatClient(DeepSeekHttpApi(config.provider), config.chatModel),
                    readExperienceKey ?: { playback.readChatKey(config) },
                    config.allowsChatTools(),
                )
            },
            modelGeneration = { playback.translationModels.state.value.chatGeneration },
            requestGeneration = {
                playback.translationModels.state.value
                    .run { requestRevision.takeUnless { updatingKey } }
            },
        )
    private val handoff = MutableStateFlow<HandoffRequest?>(null)
    internal val handoffDialog = handoff.asStateFlow()

    internal fun openHandoff() = receiveHandoff(null)

    internal fun receiveHandoff(request: HandoffRequest?) {
        repository.load()
        handoff.value = request ?: HandoffRequest()
    }

    internal fun closeHandoff() {
        handoff.value = null
    }

    internal fun acceptHandoff(
        plan: HandoffPlan,
        library: LibrarySnapshot,
    ): Boolean {
        if (handoff.value == null || repository.library.value !== library || !plan.current(player.state.value, library.songsById[plan.song.id])) return false
        return playback
            .tryAction("player.play") {
                player.acceptHandoff(plan, ::prepareLocalPlayback)
            }.also { if (it) closeHandoff() }
    }

    val player get() = playback.player
    val playerSelection get() = playback.playerSelection
    val lyrics get() = playback.lyrics
    val translations get() = playback.translations
    val translating get() = playback.translating
    val hasKey get() = playback.hasKey
    val translationModels get() = playback.translationModels
    val translationStyle get() = playback.translationStyle
    val onlineLibrary get() = online.onlineLibrary
    val discovering get() = online.discovering
    val bridge get() = library.bridge
    val bridgeEnabled get() = library.bridgeEnabled
    val bridgeAlbum get() = library.bridgeAlbum
    val bridgePermissions get() = library.bridgePermissions

    init {
        viewModelScope.launch {
            repository.personalDataRevision.collect { revision ->
                if (revision != initialPersonalDataRevision) {
                    _theme.value = repository.prefs.getString("theme", "system")!!
                    playback.reloadPersonalSettings()
                }
            }
        }
        viewModelScope.launch {
            translationModels.state
                .map { it.requestRevision }
                .distinctUntilChanged()
                .collect { experienceChat.modelChanged() }
        }
        viewModelScope.launch {
            combine(cloud.likes.map { it.session }, cloud.configured, experiences.state.map { it.ready to it.layout.hiddenSources }) { session, configured, layout -> Triple(session, configured, layout) }
                .distinctUntilChanged()
                .collect { scenes.refreshAccess() }
        }
        qqMusicSkills?.let { source -> viewModelScope.launch { source.load() } }
    }

    fun showMessage(value: String?) {
        _message.value = value
    }

    fun consumeMessage(value: String?) {
        _message.compareAndSet(value, null)
    }

    fun setTheme(value: String) {
        require(value in setOf("system", "light", "dark"))
        repository.prefs
            .edit()
            .putString("theme", value)
            .apply()
        _theme.value = value
    }

    internal fun setAssistantEnabled(enabled: Boolean) {
        repository.prefs
            .edit()
            .putBoolean(ASSISTANT_BUTTON_ENABLED, enabled)
            .apply()
        assistantEnabledState.value = enabled
    }

    private fun restoreSettings(values: Map<String, String>) {
        values["theme"]?.let(::setTheme)
        MotionTempo.fromId(values[MotionTempo.PREFERENCE_KEY])?.let(repository::setMotionTempo)
        values["style"]?.let(playback::setTranslationStyle)
        playback.restoreModels(values)
        experienceChat.modelChanged()
        values["onlineCacheLimit"]?.let { repository.setAudioCacheLimit(it.toLong()) }
        values["listeningScale"]?.let {
            library.setListeningScale(
                com.longzhousz.ami.core.ListeningScale
                    .valueOf(it),
            )
        }
    }

    fun setBridgeEnabled(value: Boolean) = library.setBridgeEnabled(value)

    fun setBridgePermission(
        key: String,
        allowed: Boolean,
    ) = library.setBridgePermission(key, allowed)

    fun consumeBridgeAlbum(value: String) = library.consumeBridgeAlbum(value)

    fun setUiActive(value: Boolean) = playback.setUiActive(value)

    fun findSong(id: String?) = playback.findSong(id)

    fun act(
        name: String,
        block: () -> Unit,
    ) = playback.act(name, block)

    fun resetOnlineLibrary() = online.resetOnlineLibrary()

    fun refreshOnlineLibrary() = online.refreshOnlineLibrary()

    fun refreshOnlinePlaylists() = online.refreshOnlinePlaylists()

    fun refreshOnlineAlbums() = online.refreshOnlineAlbums()

    fun disconnectCloud() = online.disconnectCloud()

    fun refreshCloudLikes(force: Boolean = false) = online.refreshCloudLikes(force)

    fun favoriteCloud(track: CloudTrack) = online.favoriteCloud(track)

    fun playCloud(
        tracks: List<CloudTrack>,
        index: Int,
    ) = online.playCloud(tracks, index)

    fun discover(
        kind: String,
        onReady: () -> Unit,
    ) = online.discover(kind, onReady)

    fun cancelCloudPreparation() = online.cancelCloudPreparation()

    fun play(
        songs: List<Song>,
        index: Int = 0,
    ) {
        prepareLocalPlayback()
        playback.act("player.play") { player.play(songs, index) }
    }

    internal fun playStoredLyric(
        song: Song,
        timeMs: Long,
    ) {
        prepareLocalPlayback()
        playback.act("player.play") { player.playFromLyric(song, timeMs) }
    }

    private fun submitLocalHarness(
        songs: List<Song>,
        index: Int,
    ): Boolean =
        playback.tryAction("player.play") {
            if (!player.canStartPlayback()) {
                false
            } else {
                prepareLocalPlayback()
                player.play(songs, index)
                true
            }
        }

    internal fun shuffleLocalFavorites(
        songs: List<Song>,
        index: Int,
    ): Boolean =
        playback.tryAction("player.play") {
            if (!player.canStartShuffle()) {
                false
            } else {
                prepareLocalPlayback()
                player.shuffle(songs, index)
                true
            }
        }

    private fun prepareLocalPlayback() {
        online.cancelCloudPreparation()
        repository.prefs
            .edit()
            .putBoolean("phoneFollowing", false)
            .apply()
    }

    fun favorite(song: Song) {
        if (song.isCloudSong()) online.favorite(song) else library.favorite(song)
    }

    fun reorder(ids: List<String>) = library.reorder(ids)

    fun remove(song: Song) = library.remove(song)

    fun clearLyrics(song: Song) = library.clearLyrics(song)

    fun importLyrics(
        id: String,
        uri: Uri,
    ) = library.importLyrics(id, uri)

    fun translate(
        song: Song,
        force: Boolean = false,
    ) = playback.translate(song, force)

    fun showNeteaseTranslation(song: Song) = playback.showNeteaseTranslation(song)

    fun refreshModels(force: Boolean = false) = playback.refreshModels(force)

    fun selectTranslationModel(selection: String) = playback.selectTranslationModel(selection)

    fun setAutomaticModelUpdates(enabled: Boolean) = playback.setAutomaticModelUpdates(enabled)

    fun setTranslationStyle(style: String) = playback.setTranslationStyle(style)

    fun selectModelProvider(provider: ModelProvider) {
        playback.selectProvider(provider)
        experienceChat.modelChanged()
    }

    fun selectChatModel(
        modelId: String,
        allowTools: Boolean,
    ) {
        translationModels.selectChatModel(modelId, allowTools)
        experienceChat.modelChanged()
    }

    suspend fun saveProviderKey(
        provider: ModelProvider,
        value: String,
    ): Boolean = playback.saveProviderKey(provider, value).also { experienceChat.modelChanged() }

    fun saveKey(value: String) {
        val provider = translationModels.state.value.provider
        viewModelScope.launch { saveProviderKey(provider, value) }
    }

    internal suspend fun saveQqMusicKey(value: String): Boolean = qqMusicSkills?.saveKey(value) == true

    internal fun openQqMusicSkillsPage() {
        openQqMusicPage("https://y.qq.com/n/ryqq_v2/qqmusic_skills")
    }

    internal fun openResultPage(
        messageId: Long,
        batchId: String,
        number: Int,
    ) {
        if (experienceChat.openResultAlbum(messageId, batchId, number)) return
        val page = if (experienceChat.canOpenResultPage(messageId, batchId, number)) experienceRuntime.resultPage(batchId, number) else null
        if (page == null) {
            showMessage(getApplication<Application>().getString(R.string.experience_search_stale))
        } else if (openQqMusicPage(page.url)) {
            experienceChat.resultPageOpened()
        }
    }

    private fun openQqMusicPage(url: String): Boolean {
        val app = getApplication<Application>()
        return try {
            app.startActivity(Intent(Intent.ACTION_VIEW, url.toUri()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            true
        } catch (_: ActivityNotFoundException) {
            showMessage(app.getString(R.string.experience_qq_music_open_failed))
            false
        }
    }

    fun testConnection() = playback.testConnection()

    suspend fun processBridge() = library.processBridge()

    suspend fun confirmBridgePending(
        requestId: String,
        accept: Boolean,
    ) = library.confirmBridgePending(requestId, accept)

    override fun onCleared() {
        playback.close()
        super.onCleared()
    }
}
