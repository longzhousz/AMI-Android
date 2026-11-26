package com.longzhousz.ami

import androidx.annotation.MainThread
import com.longzhousz.ami.core.experience.ExperienceCatalog
import com.longzhousz.ami.core.experience.ExperienceComponent
import com.longzhousz.ami.core.experience.ExperienceLayoutState
import com.longzhousz.ami.core.experience.ExperienceLimits
import com.longzhousz.ami.core.experience.ExperienceOutcome
import com.longzhousz.ami.core.experience.ExperiencePage
import com.longzhousz.ami.core.experience.ExperiencePageProjection
import com.longzhousz.ami.core.experience.hasOnlyExperienceFields
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

internal data class ExperienceManagementState(
    val running: Boolean = false,
    val operation: String? = null,
    val revision: Long? = null,
    val outcome: ExperienceOutcome? = null,
)

/** The in-app assistant has its own tool allowlist. The external bridge keeps its own caller permissions. */
internal class ExperienceRuntime(
    private val model: AmiViewModel,
    private val catalog: ExperienceCatalog,
    private val scope: CoroutineScope,
) : ExperienceChatHost {
    private val store get() = model.experiences
    private val music = ExperienceMusic(model)
    private val pageSession = ExperiencePageSession(catalog)
    private val _management = MutableStateFlow(ExperienceManagementState())
    val management = _management.asStateFlow()
    val selectedComponent: StateFlow<ExperienceComponent?> = pageSession.selectedComponent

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
    ) {
        pageSession.show(page, route, stock, stockOnly, revision)
        pageSession.reconcileSelection(store.state.value)
    }

    @MainThread
    fun selectComponent(
        page: ExperiencePage,
        component: ExperienceComponent,
    ): Boolean = pageSession.selectComponent(page, component, store.state.value)

    @MainThread
    fun clearSelection() = pageSession.clearSelection()

    override fun context(): ExperienceChatContext {
        val snapshot = store.state.value
        val projection = pageSession.project(snapshot)
        val selected = pageSession.reconcileSelection(snapshot, projection)?.id
        return origin(pageInfo(snapshot, projection, selected), selected)
    }

    override fun hasUnsavedChanges(): Boolean = store.state.value.hasUnsavedChanges

    private fun origin(
        info: JSONObject,
        selectedInstanceId: String? = null,
    ): ExperienceChatContext =
        ExperienceChatContext(
            pageSession.visit,
            model.cloud.likes.value.session,
            info,
            playbackRevision = model.player.mediaRevision,
            lyricLineStart = music.lineAtRequest(),
            selectedInstanceId = selectedInstanceId,
        )

    override val tools = experienceTools

    override suspend fun execute(
        name: String,
        arguments: JSONObject,
        origin: ExperienceChatContext,
    ): ExperienceChatReceipt {
        if (!current(origin)) return ExperienceChatReceipt("stale_page")
        return when (name) {
            "get_capabilities" -> capabilities(arguments)
            "inspect_page" -> if (arguments.length() == 0) ExperienceChatReceipt("page", pageInfo(origin)) else invalidArguments()
            "edit_layout" -> edit(arguments, origin)
            "manage_experience" -> manage(arguments, origin)
            "playback_action" -> playback(arguments, origin)
            else -> ExperienceChatReceipt("unknown_tool")
        }
    }

    override suspend fun prepareMutation(
        name: String,
        arguments: JSONObject,
        origin: ExperienceChatContext,
    ): suspend () -> ExperienceChatReceipt {
        if (name != "playback_action" || arguments.length() != 1 || arguments.opt("action") != SHUFFLE_LOCAL_FAVORITES) {
            return super.prepareMutation(name, arguments, origin)
        }
        if (!current(origin)) return { ExperienceChatReceipt("stale_page") }
        val commit = music.prepareShuffle { current(origin) }
        return { if (current(origin)) commit() else ExperienceChatReceipt("stale_page") }
    }

    fun onButton(
        page: ExperiencePage,
        component: ExperienceComponent,
        onResult: (String) -> Unit,
    ) {
        val origin = origin(JSONObject())
        scope.launch {
            val projection = pageSession.project(store.state.value)
            val active = projection.displayedInstances.firstOrNull { it.id == component.id }
            val receipt =
                if (projection.page == page && active == component && active.type == "action_button") {
                    runMusic(active.binding, origin)
                } else {
                    ExperienceChatReceipt("stale_page")
                }
            onResult(receipt.code)
        }
    }

    @MainThread
    fun clearManagementNotice() {
        if (!_management.value.running) _management.value = ExperienceManagementState()
    }

    @MainThread
    fun manageInUi(
        operation: String,
        target: String?,
        revision: Long,
    ) {
        if (_management.value.running) return
        _management.value = ExperienceManagementState(running = true)
        scope.launch {
            try {
                val outcome = manageLayout(operation, target, revision) { true }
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

    private fun current(origin: ExperienceChatContext) = pageSession.visit == origin.pageVisit && model.cloud.likes.value.session == origin.accountSession

    fun renderableComponents(
        page: ExperiencePage,
        components: List<ExperienceComponent>,
    ): List<ExperienceComponent> = components.map { if (catalog.isRenderable(page, it)) it else ExperienceComponent(it.id, "unavailable") }

    private fun pageInfo(origin: ExperienceChatContext): JSONObject {
        val snapshot = store.state.value
        val projection = pageSession.project(snapshot)
        return pageInfo(snapshot, projection, selectedForTurn(origin, snapshot, projection))
    }

    private fun selectedForTurn(
        origin: ExperienceChatContext,
        snapshot: ExperienceLayoutState,
        projection: ExperiencePageProjection,
    ): String? =
        origin.selectedInstanceId
            ?.takeIf { snapshot.ready && !snapshot.readOnly && (snapshot.activeId ?: "default") == origin.info.opt("activeExperience") }
            ?.let(projection::selectableInstance)
            ?.id

    private fun pageInfo(
        snapshot: ExperienceLayoutState,
        projection: ExperiencePageProjection,
        selectedInstanceId: String?,
    ): JSONObject =
        projection
            .describe()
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

    private fun capabilities(arguments: JSONObject): ExperienceChatReceipt {
        if (arguments.length() != 0) return invalidArguments()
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
                .put("currentLyricLine", music.lineAtRequest() != null)
        return ExperienceChatReceipt("catalog", catalog.describe().put("availability", available))
    }

    private suspend fun edit(
        arguments: JSONObject,
        origin: ExperienceChatContext,
    ): ExperienceChatReceipt {
        val snapshot = store.state.value
        val projection = pageSession.project(snapshot)
        if (!projection.editable) return ExperienceOutcome("page_read_only", false).receipt(origin)
        if (arguments.length() != 4) return invalidArguments()
        val revision = arguments.integer("revision") ?: return invalidArguments()
        val visit = arguments.integer("visit") ?: return invalidArguments()
        val operations = arguments.optJSONArray("operations") ?: return invalidArguments()
        val preview = arguments.opt("preview") as? Boolean ?: return invalidArguments()
        if (visit != origin.pageVisit) return ExperienceOutcome("stale_page", false).receipt(origin)
        if (revision != snapshot.revision) return ExperienceOutcome("stale_revision", false).receipt(origin)
        if (operations.length() <= ExperienceLimits.OPERATIONS && operations.asSequence().any { it.optJSONObject("properties")?.opt("source") == "netease" }) {
            if (!model.cloud.direct) return ExperienceOutcome("netease_unsupported", false).receipt(origin)
            if (!model.cloud.configured.value) return ExperienceOutcome("netease_sign_in", false).receipt(origin)
        }
        val outcome = store.edit(projection.page, projection.editableInstances, revision, operations, preview) { current(origin) }
        return outcome.receipt(origin, operations)
    }

    private suspend fun manage(
        arguments: JSONObject,
        origin: ExperienceChatContext,
    ): ExperienceChatReceipt {
        val operation = arguments.opt("operation") as? String ?: return invalidArguments()
        val revision = arguments.integer("revision") ?: return invalidArguments()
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
        return manageLayout(operation, target, revision) { current(origin) }.receipt(origin)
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
        action: String?,
        origin: ExperienceChatContext,
    ): ExperienceChatReceipt {
        if (!current(origin)) return ExperienceChatReceipt("stale_page")
        return when (action) {
            REPLAY_CURRENT_LINE -> music.replay(origin.playbackRevision, origin.lyricLineStart)
            SHUFFLE_LOCAL_FAVORITES -> music.prepareShuffle { current(origin) }.invoke()
            else -> ExperienceChatReceipt("binding_unavailable")
        }
    }

    private fun ExperienceOutcome.receipt(
        origin: ExperienceChatContext,
        operations: JSONArray? = null,
    ): ExperienceChatReceipt {
        val snapshot = store.state.value
        val projection = pageSession.project(snapshot)
        pageSession.reconcileSelection(snapshot, projection)
        if (!current(origin)) return ExperienceChatReceipt(code, JSONObject().put("applied", ok))
        val body = pageInfo(snapshot, projection, selectedForTurn(origin, snapshot, projection))
        if (ok && operations != null) {
            val ids = projection.editableInstances.mapTo(HashSet(), ExperienceComponent::id)
            val added =
                operations
                    .asSequence()
                    .filter { it.opt("op") == "add" }
                    .mapNotNull { it.opt("id") as? String }
                    .filter { it in ids }
                    .toList()
            body.put("addedInstanceIds", JSONArray(added))
        }
        return ExperienceChatReceipt(code, body.put("applied", ok))
    }
}

/** Tracks the presented page and resolves a selected id against the latest layout. */
internal class ExperiencePageSession(
    private val catalog: ExperienceCatalog,
) {
    private var screen = Screen(ExperiencePage.OTHER, "", emptyList(), false)
    private var displayedRevision: Long? = null
    private var selection: Selection? = null
    private val _selectedComponent = MutableStateFlow<ExperienceComponent?>(null)
    val selectedComponent = _selectedComponent.asStateFlow()
    var visit = 0L
        private set

    fun show(
        page: ExperiencePage,
        route: String,
        stock: List<ExperienceComponent>,
        stockOnly: Boolean,
        revision: Long,
    ) {
        val current = Screen(page, route, stock, stockOnly)
        if (current != screen) {
            screen = current
            visit++
            clearSelection()
        }
        displayedRevision = revision
    }

    fun project(snapshot: ExperienceLayoutState): ExperiencePageProjection = ExperiencePageProjection(catalog, screen.page, snapshot.layout, screen.stock, screen.stockOnly)

    fun selectComponent(
        page: ExperiencePage,
        component: ExperienceComponent,
        snapshot: ExperienceLayoutState,
    ): Boolean {
        if (page != screen.page || snapshot.revision != displayedRevision || !snapshot.ready || snapshot.readOnly) return false
        val instance = project(snapshot).selectableInstance(component.id) ?: return false
        if (instance != component) return false
        selection = Selection(instance.id, visit)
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
    )

    private data class Selection(
        val id: String,
        val visit: Long,
    )
}

private val musicActions = setOf(REPLAY_CURRENT_LINE, SHUFFLE_LOCAL_FAVORITES)

private fun invalidArguments() = ExperienceChatReceipt("invalid_arguments")

private fun JSONObject.integer(name: String): Long? =
    when (val value = opt(name)) {
        is Long -> value
        is Int -> value.toLong()
        else -> null
    }

private fun JSONArray.asSequence() = (0 until length()).asSequence().mapNotNull(::optJSONObject)
