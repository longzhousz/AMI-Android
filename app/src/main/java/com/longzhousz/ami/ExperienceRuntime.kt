package com.longzhousz.ami

import android.app.Application
import androidx.annotation.MainThread
import com.longzhousz.ami.core.CloudPlaylist
import com.longzhousz.ami.core.ListeningPeriod
import com.longzhousz.ami.core.ListeningScale
import com.longzhousz.ami.core.MotionTempo
import com.longzhousz.ami.core.Song
import com.longzhousz.ami.core.experience.ExperienceCatalog
import com.longzhousz.ami.core.experience.ExperienceComponent
import com.longzhousz.ami.core.experience.ExperienceLayout
import com.longzhousz.ami.core.experience.ExperienceLayoutState
import com.longzhousz.ami.core.experience.ExperienceLimits
import com.longzhousz.ami.core.experience.ExperienceOutcome
import com.longzhousz.ami.core.experience.ExperiencePage
import com.longzhousz.ami.core.experience.ExperiencePageDefaults
import com.longzhousz.ami.core.experience.ExperiencePageProjection
import com.longzhousz.ami.core.experience.PlayerLeaf
import com.longzhousz.ami.core.experience.assistantLayoutDefaults
import com.longzhousz.ami.core.experience.canNestOn
import com.longzhousz.ami.core.experience.defaultPlayerExperienceComponents
import com.longzhousz.ami.core.experience.groupStyle
import com.longzhousz.ami.core.experience.hasOnlyExperienceFields
import com.longzhousz.ami.core.experience.libraryHeader
import com.longzhousz.ami.core.experience.nativePlayerLeaf
import com.longzhousz.ami.core.experience.projectCustomPlayer
import com.longzhousz.ami.core.experience.stockSurfaceComponents
import com.longzhousz.ami.core.harness.HarnessCapability
import com.longzhousz.ami.core.harness.HarnessFailure
import com.longzhousz.ami.core.harness.MusicOperations
import com.longzhousz.ami.core.harness.PlaylistOperations
import com.longzhousz.ami.core.isCloudSong
import com.longzhousz.ami.core.jsonLong
import com.longzhousz.ami.data.ExperienceChatFailure
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate

private val libraryHeaderAreas = setOf(ExperiencePage.LIBRARY, ExperiencePage.SEARCH, ExperiencePage.SHELL)

internal data class ExperienceManagementState(
    val running: Boolean = false,
    val operation: String? = null,
    val revision: Long? = null,
    val outcome: ExperienceOutcome? = null,
)

internal data class ExperienceAlbum(
    val album: CloudPlaylist,
    val session: Long,
    val experienceId: String?,
)

/** The in-app assistant has its own tool allowlist. The external bridge keeps its own caller permissions. */
internal class ExperienceRuntime(
    private val model: AmiViewModel,
    private val catalog: ExperienceCatalog,
    private val scope: CoroutineScope,
) : ExperienceChatHost {
    private val store get() = model.experiences
    private val music = ExperienceMusic(model)
    private val sceneToolsHost = ExperienceSceneTools(model.scenes, model.sceneMusic::sources, model.sceneMusic::isAvailable, model.sceneMusic::selectedRef)
    val system = ExperienceSystemTools(model)
    private val harness =
        ExperienceMusicHarness(model.harness, weeklyTracks = {
            model.repository.listeningStats
                .report(ListeningPeriod(ListeningScale.WEEK, LocalDate.now()))
                .topSongs
        }, modelGeneration = { model.translationModels.state.value.generation }, accountCurrent = ::isAccountCurrent)
    private val pageSession = ExperiencePageSession(catalog)
    private val _nativeLibraryHeaderVisible = MutableStateFlow<Boolean?>(null)
    val nativeLibraryHeaderVisible = _nativeLibraryHeaderVisible.asStateFlow()

    fun editorTypes(page: ExperiencePage) = catalog.editableTypes(page)

    fun editorPage(
        page: ExperiencePage,
        snapshot: ExperienceLayoutState,
    ) = pageSession.project(snapshot, page, nativeLibraryHeaderVisible = nativeLibraryHeaderVisible.value)

    val presentedPage: ExperiencePage get() = pageSession.presentedPage
    val presentedVisit: StateFlow<Long> = pageSession.visits

    fun reportGroupLayout(
        page: ExperiencePage,
        revision: Long,
        id: String,
        lines: Int,
        gap: Int,
        route: String? = null,
    ) {
        if (page != ExperiencePage.ASSISTANT || assistantVisible) pageSession.reportGroupLayout(page, revision, id, lines, gap, route)
    }

    private val _management = MutableStateFlow(ExperienceManagementState())
    private val _openedAlbum = MutableStateFlow<ExperienceAlbum?>(null)

    @Volatile private var assistantVisit = 0L
    private var assistantVisible = false
    val management = _management.asStateFlow()
    val openedAlbum = _openedAlbum.asStateFlow()
    val selectedComponent: StateFlow<ExperienceComponent?> = pageSession.selectedComponent
    val sourceIds: List<String> get() = catalog.sourceIds
    val sourceNames: Map<String, String> get() = catalog.sourceNames

    init {
        scope.launch { store.state.collect { pageSession.reconcileSelection(it) } }
    }

    @MainThread
    fun show(
        page: ExperiencePage,
        route: String,
        stock: List<ExperienceComponent>,
        stockOnly: Boolean = false,
        revision: Long = store.state.value.revision,
        defaults: ExperiencePageDefaults = ExperiencePageDefaults(),
        nativeLibraryHeaderVisible: Boolean? = null,
    ) {
        _nativeLibraryHeaderVisible.value = nativeLibraryHeaderVisible
        pageSession.show(page, route, stock, stockOnly, revision, defaults, playerAccess(page))
        pageSession.reconcileSelection(store.state.value)
    }

    private fun playerAccess(page: ExperiencePage): PlayerEditAccess? {
        if (page != ExperiencePage.PLAYER) return null
        val song =
            model.playback.currentSong.value
                ?.takeIf { it.id == model.player.state.value.id } ?: return null
        val cloudSong = song.isCloudSong()
        if (!store.state.value.layout
                .showsSource(if (cloudSong) "netease" else "local")
        ) {
            return null
        }
        val likes = model.cloud.likes.value
        val favorite = !cloudSong || (model.cloud.direct && likes.ready && song.neteaseId !in likes.pending)
        return PlayerEditAccess(song.id, model.player.mediaSelectionRevision, likes.session, favorite, model.assistantEnabled.value)
    }

    @MainThread
    fun selectComponent(
        page: ExperiencePage,
        component: ExperienceComponent,
    ): Boolean = model.assistantEnabled.value && pageSession.playerCurrent(playerAccess(presentedPage)) && pageSession.selectComponent(page, component, store.state.value)

    @MainThread
    fun clearSelection() = pageSession.clearSelection()

    @MainThread
    fun setAssistantVisible(visible: Boolean) {
        if (visible == assistantVisible) return
        assistantVisible = visible
        if (!visible) pageSession.clearAssistantMeasurements()
        assistantVisit++
    }

    fun hasAssistantVisit(visit: Long): Boolean = assistantVisible && visit == assistantVisit

    override fun acceptsConfirmations(origin: ExperienceChatContext): Boolean = hasAssistantVisit(origin.assistantVisit)

    @MainThread
    fun openAlbum(
        album: CloudPlaylist,
        session: Long,
        experienceId: String?,
    ) {
        if (isAccountCurrent(session) && store.state.value.activeId == experienceId) _openedAlbum.value = ExperienceAlbum(album, session, experienceId)
    }

    @MainThread
    fun closeAlbum() {
        _openedAlbum.value = null
    }

    // Native playback does not need a model prompt, a layout description or the user's other music results.
    override fun playbackContext(command: PlaybackShortcut): ExperienceChatContext {
        if (pageSession.selectedComponent.value != null) return context()
        val origin = actionOrigin()
        val layout = store.state.value.layout
        val capabilities = harness.playbackCatalog(origin.accountSession).filter { layout.showsSource(it.providerId) }
        val tools = layoutExperienceTools.filter { it.name == "playback_action" } + capabilities.mapNotNull(HarnessCapability::nativeTool)
        val local = origin.copy(capabilities = capabilities, tools = tools.associateBy(ExperienceChatTool::name))
        return if (local.supportsPlayback(command)) checkedContext(local) else context()
    }

    override fun context(): ExperienceChatContext {
        val origin = actionOrigin()
        val snapshot = store.state.value
        val projection = pageSession.project(snapshot)
        val selected = pageSession.reconcileSelection(snapshot, projection)?.id
        val capabilities = harness.catalog(origin.accountSession).filter { snapshot.layout.showsSource(it.providerId) }
        val search = harness.currentBatch(origin.accountSession, capabilities)
        val info =
            pageInfo(snapshot, projection, selected)
                .put("listeningScene", sceneToolsHost.context())
                .put("musicSearch", search?.toToolJson() ?: JSONObject.NULL)
                .put("musicSources", capabilities.musicSources())
                .put("playlists", harness.visiblePlaylists(origin.accountSession))
        val tools = toolsFor(capabilities).associateBy(ExperienceChatTool::name)
        return checkedContext(origin.copy(info = info, selectedInstanceId = selected, searchBatchId = search?.id, capabilities = capabilities, tools = tools))
    }

    private fun checkedContext(origin: ExperienceChatContext): ExperienceChatContext {
        if (!isAccountCurrent(origin.accountSession)) throw ExperienceChatFailure(ONLINE_STALE_ACCOUNT)
        if (!assistantPageCurrent(origin)) throw ExperienceChatFailure("stale_page")
        return origin
    }

    override fun hasUnsavedChanges(): Boolean = store.state.value.hasUnsavedChanges

    override val accountSessions =
        model.cloud.likes
            .map { it.session }
            .distinctUntilChanged()

    override fun isAccountCurrent(session: Long): Boolean = model.cloud.likes.value.session == session

    fun resultPage(
        batchId: String,
        number: Int,
    ) = harness.resultPage(model.cloud.likes.value.session, batchId, number)

    private fun actionOrigin() =
        ExperienceChatContext(
            pageVisit = pageSession.visit,
            accountSession = model.cloud.likes.value.session,
            info = JSONObject(),
            playbackRevision = model.player.mediaRevision,
            queueRevision = model.player.state.value.queueRevision,
            lyricTargets = music.targetsAtRequest(),
            lyricRevision = model.lyrics.value.revision,
            assistantVisit = assistantVisit,
        )

    private fun toolsFor(capabilities: List<HarnessCapability>): List<ExperienceChatTool> =
        buildList {
            val sources = capabilities.filter { it.key == MusicOperations.Search }.map(HarnessCapability::providerId)
            addAll(layoutExperienceTools)
            addAll(motionTempoTools)
            addAll(sceneTools)
            add(system.tool)
            if (sources.isNotEmpty()) add(musicSearchTool(sources))
            // The selection tool can report a stale or read-only reference even when playback is unavailable.
            add(musicPlayTool())
            val playlistSources = capabilities.filter { it.key == PlaylistOperations.ListAll }.map(HarnessCapability::providerId)
            if (playlistSources.isNotEmpty()) add(playlistTool(playlistSources))
            val workflowSources = playlistSources.filter { it in sources }
            if (workflowSources.isNotEmpty()) add(weeklyPlaylistTool(workflowSources))
            addAll(capabilities.mapNotNull(HarnessCapability::nativeTool))
        }

    override fun referenceSong(): Song? =
        store.state.value.layout
            .visibleReferenceSong(model.playback.currentSong.value)
            ?.takeIf { it.id == model.player.state.value.id }

    override suspend fun listeningBrief(
        question: ListeningQuestion,
        origin: ExperienceChatContext,
    ): ExperienceChatReceipt = system.listeningBrief(question) { current(origin) && acceptsConfirmations(origin) }

    override suspend fun prepareSelectedTrack(
        track: ChatSelectedTrack,
        origin: ExperienceChatContext,
    ): suspend () -> ExperienceChatReceipt = harness.prepareAttachment(track, origin) { isAccountCurrent(origin.accountSession) && musicContextCurrent(origin) }

    override suspend fun searchNamed(
        request: NamedTrackRequest,
        origin: ExperienceChatContext,
    ): ExperienceChatReceipt = harness.search(request.arguments(), origin.accountSession, origin.capabilities, named = request.target) { musicContextCurrent(origin) }

    override suspend fun execute(
        name: String,
        arguments: JSONObject,
        origin: ExperienceChatContext,
    ): ExperienceChatReceipt {
        handleMusicRead(name, arguments, origin)?.let { return it }
        if (name == LOAD_SKILL) return loadSkill(arguments)
        if (!toolOriginCurrent(name, origin)) return ExperienceChatReceipt("stale_page")
        return when (name) {
            FIND_SCENE_SOURCES, READ_SCENE, EDIT_SCENE -> {
                sceneToolsHost.execute(name, arguments, origin) { sceneContextCurrent(origin) }
            }

            "get_capabilities" -> {
                capabilities(arguments, origin)
            }

            READ_MOTION_TEMPO, SET_MOTION_TEMPO -> {
                motionTempo(name, arguments, origin)
            }

            "inspect_page" -> {
                inspectPage(arguments, origin)
            }

            "edit_layout" -> {
                edit(arguments, origin)
            }

            "manage_experience" -> {
                manage(arguments, origin)
            }

            "playback_action" -> {
                playback(arguments, origin)
            }

            PLAYLIST_TOOL, WEEKLY_PLAYLIST_TOOL -> {
                executePlaylist(name, arguments, origin)
            }

            SYSTEM_TOOL -> {
                system.execute(arguments, origin) { current(origin) && acceptsConfirmations(origin) }
            }

            else -> {
                executeNativeTool(name, arguments, origin)
            }
        }
    }

    private suspend fun executeNativeTool(
        name: String,
        arguments: JSONObject,
        origin: ExperienceChatContext,
    ): ExperienceChatReceipt {
        if (!assistantPageCurrent(origin)) return ExperienceChatReceipt("stale_page")
        val action = arguments.optString("action")
        val control = name == origin.playbackTool("playback_control")?.name
        val lyric = (control && action == "seek_lyric") || name == origin.playbackTool("lyric_positions")?.name
        val seek = (control && (action == "seek" || action == "seek_relative")) || lyric

        // The provider checks the batch again at submission. A successful edit advances the
        // queue revision and must still pass the harness's post-execution session check.
        if (origin.needsCurrentQueue(name, arguments) && !hasCurrentQueue(origin)) return ExperienceChatReceipt("stale_reference")

        fun sameSeekTarget() = !seek || (origin.playbackRevision == model.player.mediaRevision && (!lyric || origin.lyricRevision == model.lyrics.value.revision))
        if (!sameSeekTarget()) return ExperienceChatReceipt("stale_reference")
        return harness.executeNative(name, arguments, origin) { assistantPageCurrent(origin) && sameSeekTarget() }
    }

    private fun hasCurrentQueue(origin: ExperienceChatContext) = origin.queueRevision == model.player.state.value.queueRevision && origin.playbackRevision == model.player.mediaRevision

    private fun ExperienceChatContext.needsCurrentQueue(
        name: String,
        args: JSONObject,
    ): Boolean =
        when (name) {
            playbackTool("queue_control")?.name -> args.opt("action") == "undo" || args.opt("action") == "remove"
            playbackTool("favorite_read")?.name, playbackTool("favorite_set")?.name -> args.optString("batchId").startsWith("qb")
            else -> false
        }

    private suspend fun handleMusicRead(
        name: String,
        arguments: JSONObject,
        origin: ExperienceChatContext,
    ): ExperienceChatReceipt? {
        if (name == READ_RESULT_ALBUM) {
            return harness.albumTracks(arguments.getString("batchId"), arguments.getInt("number"), origin) { musicContextCurrent(origin) }
        }
        if (name == ONLINE_SEARCH) {
            val result = harness.search(arguments, origin.accountSession, origin.capabilities) { musicContextCurrent(origin) }
            return if (staleAssistantPage(origin)) ExperienceChatReceipt("stale_page") else result
        }
        return null
    }

    private fun motionTempo(
        name: String,
        arguments: JSONObject,
        origin: ExperienceChatContext,
    ): ExperienceChatReceipt {
        if (!assistantPageCurrent(origin)) return ExperienceChatReceipt("stale_page")
        if (name == SET_MOTION_TEMPO) {
            if (!arguments.hasOnlyExperienceFields("tempo")) return invalidArguments()
            val requested = MotionTempo.fromId(arguments.opt("tempo") as? String) ?: return invalidArguments()
            model.repository.setMotionTempo(requested)
        } else if (arguments.length() != 0) {
            return invalidArguments()
        }
        val saved = model.repository.motionTempo.value
        val code =
            when (saved) {
                MotionTempo.Default -> "motion_tempo_default"
                MotionTempo.Quick -> "motion_tempo_quick"
            }
        return ExperienceChatReceipt(code, JSONObject().put("tempo", saved.id))
    }

    private fun inspectPage(
        arguments: JSONObject,
        origin: ExperienceChatContext,
    ): ExperienceChatReceipt {
        if (!arguments.hasOnlyExperienceFields("area", "instanceId")) return invalidArguments()
        val area = arguments.editArea() ?: return invalidArguments()
        val info = pageInfo(origin, area)
        if (!arguments.has("instanceId")) return ExperienceChatReceipt("page", info)
        val id = (arguments.opt("instanceId") as? String)?.takeIf(ExperienceLimits::acceptsId) ?: return invalidArguments()
        return inspectExperienceInstance(info, id)
    }

    private suspend fun executePlaylist(
        name: String,
        arguments: JSONObject,
        origin: ExperienceChatContext,
    ): ExperienceChatReceipt {
        if (!assistantPageCurrent(origin)) return ExperienceChatReceipt("stale_page")
        val source = arguments.opt("source") as? String
        if (source != null) {
            if (!origin.capabilities.includes(source, PlaylistOperations.ListAll) ||
                (name == WEEKLY_PLAYLIST_TOOL && !origin.capabilities.includes(source, MusicOperations.Search))
            ) {
                return ExperienceChatReceipt(HarnessFailure.UNAVAILABLE)
            }
        }
        return if (name == WEEKLY_PLAYLIST_TOOL) {
            harness.executeWeeklyPlaylist(arguments, origin) { assistantPageCurrent(origin) }
        } else {
            harness.executePlaylist(arguments, origin) { assistantPageCurrent(origin) }
        }
    }

    override suspend fun prepareMutation(
        name: String,
        arguments: JSONObject,
        origin: ExperienceChatContext,
    ): suspend () -> ExperienceChatReceipt {
        if (name == ONLINE_PLAY) {
            val commit = harness.preparePlay(arguments, origin.accountSession, origin.searchBatchId) { musicContextCurrent(origin) }
            return { if (staleAssistantPage(origin)) ExperienceChatReceipt("stale_page") else commit() }
        }
        if (name != "playback_action" || arguments.length() != 1 || arguments.opt("action") != SHUFFLE_LOCAL_FAVORITES) {
            return super.prepareMutation(name, arguments, origin)
        }
        if (!current(origin)) return { ExperienceChatReceipt("stale_page") }
        val commit = music.prepareShuffle { current(origin) }
        return { if (current(origin)) commit() else ExperienceChatReceipt("stale_page") }
    }

    private suspend fun loadSkill(arguments: JSONObject): ExperienceChatReceipt {
        val name = arguments.opt("name") as? String ?: return invalidArguments()
        if (!arguments.hasOnlyExperienceFields("name") || name !in experienceSkillIds) return invalidArguments()
        val contents =
            withContext(Dispatchers.IO) {
                model
                    .getApplication<Application>()
                    .assets
                    .open("assistant-skills/$name/SKILL.md")
                    .bufferedReader()
                    .use { it.readText() }
            }
        return ExperienceChatReceipt("skill_loaded", JSONObject().put("name", name).put("instructions", contents))
    }

    fun onButton(
        page: ExperiencePage,
        component: ExperienceComponent,
        onResult: (String) -> Unit,
    ) {
        val origin = actionOrigin()
        scope.launch {
            val projection = pageSession.project(store.state.value)
            val active = projection.displayedInstances.firstOrNull { it.id == component.id }
            val receipt =
                if (projection.page == page && active == component && active.type == "action_button") {
                    runMusic(active.binding.orEmpty(), origin)
                } else {
                    ExperienceChatReceipt("stale_page")
                }
            onResult(receipt.code)
        }
    }

    @MainThread
    fun clearManagementNotice(notice: ExperienceManagementState = _management.value) {
        if (!notice.running) _management.compareAndSet(notice, ExperienceManagementState())
    }

    @MainThread
    fun manageInUi(
        operation: String,
        target: String?,
        revision: Long,
    ) {
        val visit = pageSession.visit
        val account = model.cloud.likes.value.session
        submitManagement(operation, revision) { manageLayout(operation, target, revision) { current(visit, account) } }
    }

    @MainThread
    fun deleteSavedInUi(
        id: String,
        revision: Long,
        visit: Long,
        account: Long,
    ) {
        submitManagement("delete", revision) {
            val wasActive = store.state.value.activeId == id
            store.deleteSaved(id, revision) { current(visit, account) }.also { outcome ->
                if (outcome.ok && wasActive) clearSelection()
            }
        }
    }

    @MainThread
    fun editShellInUi(
        operations: JSONArray,
        revision: Long,
        preview: Boolean = false,
        expectedVisit: Long = presentedVisit.value,
    ) = editLayoutInUi(ExperiencePage.SHELL, operations, revision, preview, expectedVisit)

    @MainThread
    fun editLayoutInUi(
        page: ExperiencePage,
        operations: JSONArray,
        revision: Long,
        preview: Boolean = false,
        expectedVisit: Long = presentedVisit.value,
    ) {
        val snapshot = store.state.value
        val projection = editorPage(page, snapshot)
        val baseline = projection.baselineFor(operations)
        val accountSession = model.cloud.likes.value.session
        submitManagement(if (page == ExperiencePage.SHELL) "edit_shell" else "edit_layout", revision) {
            when {
                store.state.value.revision != revision -> ExperienceOutcome("stale_revision", false)
                !current(expectedVisit, accountSession) || !layoutTargetCurrent(projection.virtualSelectionId) -> ExperienceOutcome("stale_page", false)
                !projection.editable -> ExperienceOutcome("page_read_only", false)
                else -> applyLayoutEdits(page, baseline, revision, operations, preview) { current(expectedVisit, accountSession) && layoutTargetCurrent(projection.virtualSelectionId) }
            }
        }
    }

    private fun submitManagement(
        operation: String,
        revision: Long,
        execute: suspend () -> ExperienceOutcome,
    ) {
        if (_management.value.running) return
        _management.value = ExperienceManagementState(running = true)
        scope.launch {
            try {
                val outcome = execute()
                val resultRevision =
                    when {
                        !outcome.ok -> store.state.value.revision

                        outcome.code == "unchanged" -> revision

                        // A mutation publishes one revision, even if a newer layout is already visible.
                        else -> revision + 1
                    }
                _management.value = ExperienceManagementState(operation = operation, revision = resultRevision, outcome = outcome)
            } finally {
                if (_management.value.running) _management.value = ExperienceManagementState()
            }
        }
    }

    private fun toolOriginCurrent(
        name: String,
        origin: ExperienceChatContext,
    ): Boolean = current(origin) && (name !in layoutToolNames || (assistantPageCurrent(origin) && layoutTargetCurrent(origin.nativeSelectionId)))

    private val ExperienceChatContext.nativeSelectionId: String? get() = selectedInstanceId.takeIf { info.optBoolean("nativeSelection") }

    private fun layoutTargetCurrent(selected: String?): Boolean = selected == null || (selected == pageSession.selectedComponent.value?.id && pageSession.playerCurrent(playerAccess(presentedPage)))

    private fun current(origin: ExperienceChatContext) = current(origin.pageVisit, origin.accountSession)

    private fun sceneContextCurrent(origin: ExperienceChatContext) = current(origin) && assistantPageCurrent(origin)

    private fun musicContextCurrent(origin: ExperienceChatContext): Boolean =
        assistantPageCurrent(origin) &&
            origin.capabilities.filter { it.key == MusicOperations.Search }.all {
                store.state.value.layout
                    .showsSource(it.providerId)
            }

    private fun assistantPageCurrent(origin: ExperienceChatContext) = origin.pageVisit == pageSession.visit && origin.assistantVisit == assistantVisit

    private fun staleAssistantPage(origin: ExperienceChatContext) = isAccountCurrent(origin.accountSession) && !assistantPageCurrent(origin)

    private fun current(
        visit: Long,
        accountSession: Long,
    ) = pageSession.visit == visit && model.cloud.likes.value.session == accountSession

    fun renderableComponents(
        page: ExperiencePage,
        components: List<ExperienceComponent>,
        layout: ExperienceLayout = store.state.value.layout,
    ): List<ExperienceComponent> =
        ExperiencePageProjection(catalog, page, layout.copy(pages = layout.pages + (page to components)), emptyList(), false)
            .displayedInstances
            .map { if (catalog.isRenderable(page, it)) it else it.copy(type = "unavailable") }

    fun projectCustomPlayer(layout: ExperienceLayout) = catalog.projectCustomPlayer(layout)

    private fun JSONObject.editArea(): ExperiencePage? = if (!has("area")) presentedPage else ExperiencePage.entries.firstOrNull { it.editable && it.id == opt("area") }

    private fun pageInfo(
        origin: ExperienceChatContext,
        area: ExperiencePage = presentedPage,
    ): JSONObject {
        val snapshot = store.state.value
        val projection = editorPage(area, snapshot)
        return pageInfo(snapshot, projection, selectedForTurn(origin, snapshot, projection))
    }

    private fun selectedForTurn(
        origin: ExperienceChatContext,
        snapshot: ExperienceLayoutState,
        projection: ExperiencePageProjection,
    ): String? =
        origin.selectedInstanceId
            ?.takeIf { projection.page == presentedPage && snapshot.ready && !snapshot.readOnly && (snapshot.activeId ?: "default") == origin.info.opt("activeExperience") }
            ?.let(projection::selectableInstance)
            ?.id

    private fun pageInfo(
        snapshot: ExperienceLayoutState,
        projection: ExperiencePageProjection,
        selectedInstanceId: String?,
    ): JSONObject =
        projection
            .describe()
            .apply {
                if (projection.page in libraryHeaderAreas) put("libraryHeader", snapshot.layout.libraryHeader(nativeLibraryHeaderVisible.value).toJson())
            }.put("presentedPage", presentedPage.id)
            .put("measuredGroups", pageSession.measuredGroups(projection, snapshot.revision))
            .put("visit", pageSession.visit)
            .put("revision", snapshot.revision)
            .put("layoutReady", snapshot.ready && !snapshot.readOnly)
            .put("selectedInstanceId", selectedInstanceId ?: JSONObject.NULL)
            .put("preview", snapshot.previewing)
            .put("dirty", snapshot.dirty)
            .put("canUndo", snapshot.canUndo)
            .put("activeExperience", snapshot.activeId ?: "default")
            .put("activeExperienceName", snapshot.saved.firstOrNull { it.id == snapshot.activeId }?.name ?: JSONObject.NULL)
            .put("experiences", JSONArray(snapshot.saved.map { JSONObject().put("id", it.id).put("name", it.name) }))

    private fun capabilities(
        arguments: JSONObject,
        origin: ExperienceChatContext,
    ): ExperienceChatReceipt {
        if (!arguments.hasOnlyExperienceFields("area", "offset")) return invalidArguments()
        val area = if (arguments.has("area")) arguments.editArea() ?: return invalidArguments() else null
        val offset = if (arguments.has("offset")) jsonLong(arguments.opt("offset")) ?: return invalidArguments() else 0L
        if (offset !in 0L..Int.MAX_VALUE.toLong() || (area == null && arguments.has("offset"))) return invalidArguments()
        val described = catalog.describe(area).catalogWindow(area, offset.toInt()) ?: return invalidArguments()
        val local = model.repository
        val online = model.cloud
        val favorites =
            local.library.value
                .search("", onlyFavorites = true, recent = false)
                .songs
        val available =
            JSONObject()
                .put("localLibraryReady", !local.loading.value)
                .put(
                    "hasLocalAlbums",
                    local.library.value.albums
                        .isNotEmpty(),
                ).put("hasLocalFavorites", favorites.isNotEmpty())
                .put("neteaseSupported", online.direct)
                .put("neteaseSignedIn", online.direct && online.configured.value)
                .put("neteaseLikesReady", online.direct && online.configured.value && online.likes.value.ready)
                .put("currentTrack", model.player.state.value.id != null)
                .put("currentLyricLine", music.targetsAtRequest()?.current != null)
        return ExperienceChatReceipt("catalog", described.put("availability", available).put("musicSources", origin.capabilities.musicSources()))
    }

    private suspend fun edit(
        arguments: JSONObject,
        origin: ExperienceChatContext,
    ): ExperienceChatReceipt {
        if (!arguments.hasOnlyExperienceFields("revision", "visit", "operations", "preview", "area")) return invalidArguments()
        val page = arguments.editArea() ?: return invalidArguments()
        val snapshot = store.state.value
        val projection = editorPage(page, snapshot)
        val revision = jsonLong(arguments.opt("revision")) ?: return invalidArguments()
        val visit = jsonLong(arguments.opt("visit")) ?: return invalidArguments()
        val operations = arguments.optJSONArray("operations") ?: return invalidArguments()
        val preview = arguments.opt("preview") as? Boolean ?: return invalidArguments()
        if (visit != origin.pageVisit) return ExperienceOutcome("stale_page", false).receipt(origin, area = page)
        if (revision != snapshot.revision) return ExperienceOutcome("stale_revision", false).receipt(origin, area = page)
        if (!projection.editable) return ExperienceOutcome("page_read_only", false).receipt(origin, area = page)
        val baseline = projection.baselineFor(operations)
        val outcome = applyLayoutEdits(page, baseline, revision, operations, preview) { toolOriginCurrent("edit_layout", origin) }
        return outcome.receipt(origin, operations, page, projection.editableInstances)
    }

    private suspend fun applyLayoutEdits(
        page: ExperiencePage,
        baseline: List<ExperienceComponent>,
        revision: Long,
        operations: JSONArray,
        preview: Boolean,
        guard: () -> Boolean,
    ): ExperienceOutcome = store.edit(page, baseline, revision, operations, preview, ::sourceEditError, guard)

    private fun sourceEditError(source: String): String? =
        when {
            source != "netease" -> null
            !model.cloud.direct -> "netease_unsupported"
            !model.cloud.configured.value -> "netease_sign_in"
            else -> null
        }

    private suspend fun manage(
        arguments: JSONObject,
        origin: ExperienceChatContext,
    ): ExperienceChatReceipt {
        val operation = arguments.opt("operation") as? String ?: return invalidArguments()
        val revision = jsonLong(arguments.opt("revision")) ?: return invalidArguments()
        val target =
            when (operation) {
                "save" -> {
                    if (!arguments.hasOnlyExperienceFields("operation", "revision", "name")) return invalidArguments()
                    if (arguments.length() == 2) null else arguments.opt("name") as? String ?: return invalidArguments()
                }

                "switch" -> {
                    if (!arguments.hasOnlyExperienceFields("operation", "revision", "id")) return invalidArguments()
                    val id = arguments.opt("id") as? String ?: return invalidArguments()
                    id.takeUnless { it == "default" }
                }

                else -> {
                    if (arguments.length() != 2) return invalidArguments()
                    null
                }
            }
        return manageLayout(operation, target, revision) { toolOriginCurrent("manage_experience", origin) }.receipt(origin)
    }

    private suspend fun manageLayout(
        operation: String,
        target: String?,
        revision: Long,
        guard: () -> Boolean,
    ): ExperienceOutcome {
        val outcome =
            when (operation) {
                "save" -> store.save(target, revision, guard)
                "switch" -> store.activate(target, revision, guard)
                "undo" -> store.undo(revision, guard)
                "cancel_preview" -> store.cancelPreview(revision, guard)
                else -> ExperienceOutcome("invalid_arguments", false)
            }
        if (outcome.code == "experience_switched") clearSelection() else pageSession.reconcileSelection(store.state.value)
        return outcome
    }

    private suspend fun playback(
        arguments: JSONObject,
        origin: ExperienceChatContext,
    ): ExperienceChatReceipt {
        val action = arguments.opt("action") as? String ?: return invalidArguments()
        if (arguments.length() != 1 || action !in musicActions) return invalidArguments()
        return runMusic(action, origin)
    }

    private suspend fun runMusic(
        action: String,
        origin: ExperienceChatContext,
    ): ExperienceChatReceipt {
        if (!current(origin)) return ExperienceChatReceipt("stale_page")
        return when (action) {
            REPLAY_CURRENT_LINE, PREVIOUS_LYRIC_LINE, NEXT_LYRIC_LINE -> music.seekLine(origin, action)
            SHUFFLE_LOCAL_FAVORITES -> music.prepareShuffle { current(origin) }.invoke()
            else -> ExperienceChatReceipt("binding_unavailable")
        }
    }

    private fun ExperienceOutcome.receipt(
        origin: ExperienceChatContext,
        operations: JSONArray? = null,
        area: ExperiencePage = presentedPage,
        before: List<ExperienceComponent> = emptyList(),
    ): ExperienceChatReceipt {
        val snapshot = store.state.value
        val projection = editorPage(area, snapshot)
        pageSession.reconcileSelection(snapshot)
        if (!current(origin)) return ExperienceChatReceipt(code, JSONObject().put("applied", ok))
        val body = pageInfo(snapshot, projection, selectedForTurn(origin, snapshot, projection))
        body.put("area", area.id)
        operationIndex?.let { body.put("operationIndex", it) }
        instanceId?.let { body.put("instanceId", it) }
        if (code == "invalid_placement" && operationIndex != null) {
            val operation = operations?.optJSONObject(operationIndex)
            val type = operation?.opt("type") as? String ?: before.firstOrNull { it.id == instanceId }?.type
            if (type != null) {
                val destinations = ExperiencePage.entries.filter { page -> catalog.editableTypes(page).any { it.id == type } }
                body.put("validAreas", JSONArray(destinations.map(ExperiencePage::id)))
                if (area in destinations && !type.canNestOn(area)) body.put("validParentIds", JSONArray().put(ExperienceLimits.ROOT))
            }
        }
        if (ok && operations != null) {
            val instances = projection.editableInstances
            val ids = instances.mapTo(HashSet(), ExperienceComponent::id)
            val added =
                operations
                    .asSequence()
                    .filter { it.opt("op") == "add" }
                    .mapNotNull { it.opt("id") as? String }
                    .filter { it in ids }
                    .distinct()
                    .toList()
            body.put("addedInstanceIds", JSONArray(added))
            body.put("changedInstanceIds", JSONArray(changedInstanceIds(before, instances)))
        }
        return ExperienceChatReceipt(code, body.put("applied", ok))
    }
}

/** Local-only identity and permissions used to invalidate an edit during a track or account change. */
internal data class PlayerEditAccess(
    val songId: String,
    val mediaSelectionRevision: Long,
    val account: Long,
    val canFavorite: Boolean,
    val assistantEnabled: Boolean,
)

/** Tracks the presented page and resolves a selected id against the latest layout. */
internal class ExperiencePageSession(
    private val catalog: ExperienceCatalog,
) {
    private var screen = Screen(ExperiencePage.OTHER, "", emptyList(), false)
    private var defaults = ExperiencePageDefaults()
    val presentedPage: ExperiencePage get() = screen.page

    fun playerCurrent(access: PlayerEditAccess?): Boolean = screen.playerAccess == access

    private var displayedRevision: Long? = null
    private val measured = mutableMapOf<Pair<ExperiencePage, String>, Pair<Int, Int>>()

    fun reportGroupLayout(
        page: ExperiencePage,
        revision: Long,
        id: String,
        lines: Int,
        gap: Int,
        route: String? = null,
    ) {
        if (displayedRevision == revision && (page == ExperiencePage.ASSISTANT || (page == screen.page && route == screen.route))) {
            measured[page to id] = lines to gap
        }
    }

    fun clearAssistantMeasurements() {
        measured.keys.removeAll { it.first == ExperiencePage.ASSISTANT }
    }

    fun measuredGroups(
        projection: ExperiencePageProjection,
        revision: Long,
    ): JSONObject =
        JSONObject().apply {
            if (displayedRevision == revision) {
                projection.displayedInstances.forEach { component ->
                    measured[projection.page to component.id]?.let { (lines, gap) ->
                        val style = component.groupStyle
                        put(
                            component.id,
                            JSONObject()
                                .put("lines", lines)
                                .put("gapDp", gap)
                                .put("sectionGapDp", style.sectionGapDp)
                                .put("surface", style.surface.id),
                        )
                    }
                }
            }
        }

    private var selection: Selection? = null
    private val _selectedComponent = MutableStateFlow<ExperienceComponent?>(null)
    val selectedComponent = _selectedComponent.asStateFlow()

    private val _visits = MutableStateFlow(0L)
    val visits = _visits.asStateFlow()
    val visit: Long get() = _visits.value

    fun show(
        page: ExperiencePage,
        route: String,
        stock: List<ExperienceComponent>,
        stockOnly: Boolean,
        revision: Long,
        defaults: ExperiencePageDefaults = ExperiencePageDefaults(),
        playerAccess: PlayerEditAccess? = null,
    ) {
        val current = Screen(page, route, stock, stockOnly, playerAccess)
        val invalidatePlayerSelection = selection?.nativeRevision != null && current.playerAccess != screen.playerAccess
        val newVisit = current.copy(playerAccess = screen.playerAccess) != screen || defaults != this.defaults || invalidatePlayerSelection
        if (newVisit || displayedRevision != revision) measured.clear()
        screen = current
        displayedRevision = revision
        if (newVisit) {
            this.defaults = defaults
            clearSelection()
            _visits.value++
        }
    }

    fun project(
        snapshot: ExperienceLayoutState,
        page: ExperiencePage = screen.page,
        virtualSelection: String? = selection?.takeIf { it.nativeRevision == snapshot.revision }?.id,
        nativeLibraryHeaderVisible: Boolean? = null,
    ): ExperiencePageProjection {
        val here = page == screen.page
        return ExperiencePageProjection(
            catalog,
            page,
            snapshot.layout,
            if (here) screen.stock else defaults.stock(page, snapshot.layout),
            here && screen.stockOnly,
            defaults.favoriteSource,
            virtualSelection.takeIf { here && page == ExperiencePage.PLAYER && page !in snapshot.layout.pages },
            nativeLibraryHeaderVisible,
        )
    }

    fun selectComponent(
        page: ExperiencePage,
        component: ExperienceComponent,
        snapshot: ExperienceLayoutState,
    ): Boolean {
        if (page != screen.page || snapshot.revision != displayedRevision || !snapshot.ready || snapshot.readOnly) return false
        val nativeLeaf = PlayerLeaf.of(component.type)?.takeIf { page == ExperiencePage.PLAYER && page !in snapshot.layout.pages }
        if (nativeLeaf != null) {
            val access = screen.playerAccess ?: return false
            if (!access.assistantEnabled || (nativeLeaf == PlayerLeaf.Favorite && !access.canFavorite)) return false
            if (snapshot.layout.nativePlayerLeaf(nativeLeaf) != component) return false
        }
        val projection = project(snapshot, page, component.id.takeIf { nativeLeaf != null })
        val instance = projection.selectableInstance(component.id) ?: return false
        if (instance != component) return false
        selection = Selection(instance.id, visit, snapshot.revision.takeIf { nativeLeaf != null })
        _selectedComponent.value = instance
        return true
    }

    fun clearSelection() {
        selection = null
        _selectedComponent.value = null
    }

    fun reconcileSelection(
        snapshot: ExperienceLayoutState,
        projection: ExperiencePageProjection? = null,
    ): ExperienceComponent? {
        val current = selection ?: return null
        val instance =
            if (current.visit == visit && snapshot.ready && !snapshot.readOnly) {
                (projection ?: project(snapshot)).selectableInstance(current.id)
            } else {
                null
            }
        if (instance == null) clearSelection() else _selectedComponent.value = instance
        return instance
    }

    private data class Screen(
        val page: ExperiencePage,
        val route: String,
        val stock: List<ExperienceComponent>,
        val stockOnly: Boolean,
        val playerAccess: PlayerEditAccess? = null,
    )

    private data class Selection(
        val id: String,
        val visit: Long,
        val nativeRevision: Long?,
    )
}

private val layoutToolNames = setOf("inspect_page", "edit_layout", "manage_experience", "get_capabilities")

private val musicActions = setOf(REPLAY_CURRENT_LINE, PREVIOUS_LYRIC_LINE, NEXT_LYRIC_LINE, SHUFFLE_LOCAL_FAVORITES)

private fun invalidArguments() = ExperienceChatReceipt("invalid_arguments")

private fun List<HarnessCapability>.musicSources(): JSONArray =
    JSONArray(
        filter { it.key == MusicOperations.Search }.map { source ->
            JSONObject()
                .put("id", source.providerId)
                .put("label", source.providerLabel)
                .put("canPlay", any { it.providerId == source.providerId && it.key == MusicOperations.PreparePlay })
        },
    )

private fun JSONArray.asSequence() = (0 until length()).asSequence().mapNotNull(::optJSONObject)

/** Also includes siblings whose position changed and nodes removed with their group. */
private fun changedInstanceIds(
    before: List<ExperienceComponent>,
    after: List<ExperienceComponent>,
): List<String> {
    fun positions(nodes: List<ExperienceComponent>) =
        nodes
            .groupBy(ExperienceComponent::parentId)
            .values
            .flatMap { siblings -> siblings.mapIndexed { index, node -> node.id to (node to index) } }
            .toMap()
    val old = positions(before)
    val new = positions(after)
    return (old.keys + new.keys).filter { old[it] != new[it] }
}
