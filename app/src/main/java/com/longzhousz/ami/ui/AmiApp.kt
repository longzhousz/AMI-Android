package com.longzhousz.ami.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.longzhousz.ami.AmiApplication
import com.longzhousz.ami.AmiViewModel
import com.longzhousz.ami.ExperienceSystemDestination
import com.longzhousz.ami.R
import com.longzhousz.ami.core.Album
import com.longzhousz.ami.core.ListeningScale
import com.longzhousz.ami.core.Song
import com.longzhousz.ami.core.experience.EXPERIENCE_ASSISTANT
import com.longzhousz.ami.core.experience.ExperienceComponent
import com.longzhousz.ami.core.experience.ExperienceLayout
import com.longzhousz.ami.core.experience.ExperiencePage
import com.longzhousz.ami.core.experience.ExperiencePageDefaults
import com.longzhousz.ami.core.experience.ExperienceSurfaceRole
import com.longzhousz.ami.core.experience.defaultSurfaceComponents
import com.longzhousz.ami.core.experience.showsAlbumDetail
import com.longzhousz.ami.core.experience.showsSlot
import com.longzhousz.ami.core.experience.stockSurfaceComponents
import com.longzhousz.ami.core.experience.surfaceSlots
import com.longzhousz.ami.core.isCloudSong
import com.longzhousz.ami.core.showLocalFavorites
import com.longzhousz.ami.playback.PlaybackState
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay

private data class AppDestination(
    val page: Int,
    val albumKey: String?,
)

private val loadingExperienceLayout = ExperienceLayout(mapOf(ExperiencePage.SHELL to emptyList()))
private val defaultSettingsLayout = ExperienceLayout()

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AmiApp(
    model: AmiViewModel,
    onImport: () -> Unit,
    onNotifications: () -> Unit,
    onBridgeFolder: () -> Unit,
    onLyricsFolder: () -> Unit,
    onLyricFile: (Song) -> Unit,
    initialPage: Int = 0,
    onInstallUpdate: () -> Unit = {},
) {
    val theme by model.theme.collectAsStateWithLifecycle()
    val assistantEnabled by model.assistantEnabled.collectAsStateWithLifecycle()
    var fullPlayer by rememberSaveable { mutableStateOf(false) }
    var page by rememberSaveable { mutableIntStateOf(if (initialPage == 3 && model.cloud.direct) 0 else initialPage.coerceIn(0, 6)) }
    val library by model.repository.library.collectAsStateWithLifecycle()
    val cloudConfigured by model.cloud.configured.collectAsStateWithLifecycle()
    val loading by model.repository.loading.collectAsStateWithLifecycle()
    val experience by model.experiences.state.collectAsStateWithLifecycle()
    val layout = if (experience.ready) experience.layout else loadingExperienceLayout
    val trackSlots = remember(layout) { layout.surfaceSlots(ExperiencePage.TRACK_ROW) }
    val localVisible = layout.showsSource("local")
    val neteaseVisible = layout.showsSource("netease")
    val libraryNetworkSearchAvailable = localVisible && neteaseVisible && cloudConfigured && layout.hasControl("discover") && layout.hasControl("discover_search")
    var assistantRequested by rememberSaveable { mutableStateOf(false) }
    var layoutManagerOpen by rememberSaveable { mutableStateOf(false) }
    val assistantOpen = assistantEnabled && assistantRequested && !layoutManagerOpen
    var settingsVisit by rememberSaveable(stateSaver = SettingsVisit.Saver) { mutableStateOf<SettingsVisit?>(null) }
    val settingsShortcut = settingsVisit?.section
    var settingsRecoveryOpen by rememberSaveable { mutableStateOf(false) }
    val hasLibraryLayout = ExperiencePage.LIBRARY in layout.pages
    var originalLibrary by rememberSaveable(experience.activeId, hasLibraryLayout) { mutableStateOf(false) }
    var favoritesSource by rememberSaveable { mutableStateOf<String?>(null) }
    val hasLocalMusic = library.songs.isNotEmpty()
    val sourceSwitchVisible = localVisible && neteaseVisible && layout.hasControl("source_switch")
    val localFavoritesSelected = localVisible && (!neteaseVisible || showLocalFavorites(model.cloud.direct, hasLocalMusic, loading, cloudConfigured, favoritesSource))
    val immersiveFavorites = page == 1 && model.cloud.direct && neteaseVisible && !localFavoritesSelected && layout.showsSlot(ExperiencePage.FAVORITES, "favorite_artwork", "netease")
    val darkTheme = resolveDarkTheme(theme)
    var playerOverStatusBar by remember { mutableStateOf(false) }
    var playerOverNavigationBar by remember { mutableStateOf(false) }
    val motionTempo by model.repository.motionTempo.collectAsStateWithLifecycle()
    AmiTheme(
        theme,
        motionTempo = motionTempo,
        statusBarImmersive = (immersiveFavorites && darkTheme) || (fullPlayer && playerOverStatusBar),
        navigationBarImmersive = (immersiveFavorites && darkTheme) || (fullPlayer && playerOverNavigationBar),
    ) {
        val focus = LocalFocusManager.current
        val assistantFocus = remember { AssistantReturnFocus() }
        val onlineLikes by model.cloud.likes.collectAsStateWithLifecycle()
        val assistantReading = rememberAssistantReadingState("${model.experienceChat.sessionId}:${onlineLikes.session}")
        val albumOrder by model.online.albumOrder.collectAsStateWithLifecycle()
        val playback by model.player.state.collectAsStateWithLifecycle()
        val selection by model.playerSelection.collectAsStateWithLifecycle()
        val importing by model.repository.importState.collectAsStateWithLifecycle()
        val message by model.message.collectAsStateWithLifecycle()
        val handoff by model.handoffDialog.collectAsStateWithLifecycle()
        val backupNotice by model.library.backupNotice.collectAsStateWithLifecycle()
        val songsById = library.songsById
        val albumsByKey = library.albumsByKey
        var librarySource by rememberSaveable { mutableStateOf("local") }
        var networkQuery by key(model.cloud, onlineLikes.session) { rememberSaveable(stateSaver = LibraryNetworkQuery.Saver) { mutableStateOf(null) } }
        val localSelected = (networkQuery == null || !libraryNetworkSearchAvailable) && localVisible && (!neteaseVisible || (hasLocalMusic && librarySource == "local"))
        var albumKey by rememberSaveable { mutableStateOf<String?>(null) }
        val localAlbumList = key(albumKey) { rememberLazyListState() }
        var stockOnlineDetail by remember { mutableStateOf<String?>(null) }
        var stockLocalAlbums by remember { mutableStateOf(true) }
        val experienceAlbum by model.experienceRuntime.openedAlbum.collectAsStateWithLifecycle()
        var queueRequested by rememberSaveable { mutableStateOf(false) }
        var removeRequest by remember { mutableStateOf<Song?>(null) }
        var miniBounds by remember { mutableStateOf<Rect?>(null) }
        var miniCoverBounds by remember { mutableStateOf<Rect?>(null) }
        var playerLift by remember { mutableStateOf<MiniPlayerLift?>(null) }
        LaunchedEffect(fullPlayer) { if (!fullPlayer) playerLift = null }
        val pageState = rememberSaveableStateHolder()
        val onlineDetailStateKey = "experience-online-detail"

        fun closeExperienceAlbum() {
            model.experienceRuntime.closeAlbum()
            pageState.removeState(onlineDetailStateKey)
        }
        val selectedSong by model.playback.currentSong.collectAsStateWithLifecycle()
        val current = selectedSong?.takeIf { if (it.isCloudSong()) neteaseVisible else localVisible }
        val queueAvailable = layout.showsPageContent(ExperiencePage.PLAYER) && layout.hasControl("player_transport") && layout.hasControl("player_queue") && current != null
        val queue = queueRequested && queueAvailable
        val removalAvailable = localVisible && (layout.hasControl("library_content") || layout.hasControl("album_content") || layout.hasControl("favorites_content"))
        val remove = removeRequest.takeIf { removalAvailable }
        val showMiniPlayer = current != null && layout.hasControl("mini_player")
        val configuredTabs = remember(layout) { appNavigationTabs(layout) }
        val hasSettingsTab = AppNavigationTab.SETTINGS in configuredTabs
        val hasSettingsContent = layout.showsPageContent(ExperiencePage.SETTINGS)
        val recoverSettings = experience.ready && !assistantEnabled && (!hasSettingsTab || !hasSettingsContent)
        val tabs = if (recoverSettings && !hasSettingsTab) configuredTabs + AppNavigationTab.SETTINGS else configuredTabs
        LaunchedEffect(page, recoverSettings) {
            // Keep the recovery settings open while the user finishes configuring the enabled assistant.
            if (page == 2 && recoverSettings) settingsRecoveryOpen = true
            if (page != 2 && page != 6) settingsRecoveryOpen = false
        }
        val settingsLayout =
            if (settingsShortcut != null || (!hasSettingsContent && (recoverSettings || settingsRecoveryOpen))) {
                defaultSettingsLayout
            } else {
                layout
            }
        // Survives sheet disposal, but every new track starts on its original artwork.
        val lyricsPage = rememberSaveable(playback.id, selection) { mutableStateOf(false) }
        val customLibrary =
            remember(layout, originalLibrary) {
                if (originalLibrary) {
                    null
                } else {
                    layout.pages[ExperiencePage.LIBRARY]?.let {
                        model.experienceRuntime.renderableComponents(ExperiencePage.LIBRARY, it)
                    }
                }
            }
        val customPlayer = remember(layout) { model.experienceRuntime.projectCustomPlayer(layout) }
        val albumDetailAvailable = layout.showsAlbumDetail()
        val openLocalAlbum: (Album) -> Unit = { if (albumDetailAvailable) albumKey = it.key }
        val onlineShelf = customLibrary?.any { it.type == "album_shelf" && it.contentSource == "netease" } == true
        val onlineAlbum =
            experienceAlbum?.takeIf {
                albumDetailAvailable && neteaseVisible && onlineShelf && cloudConfigured && it.session == onlineLikes.session && it.experienceId == experience.activeId
            }
        val atOriginalLibrary = page == 0 && originalLibrary && hasLibraryLayout
        val showCustomReturn = atOriginalLibrary && layout.hasControl("return_to_custom_library")
        val assistant = if (assistantEnabled) layout.shell.first { it.type == EXPERIENCE_ASSISTANT } else null
        var assistantSize by remember(assistant?.properties?.get("label")) { mutableStateOf(IntSize.Zero) }
        val clearance = if (assistant == null) AssistantClearance() else assistantClearance(assistant, assistantSize)
        val density = LocalDensity.current
        var chromeHeight by remember(tabs, showMiniPlayer, showCustomReturn) { mutableIntStateOf(0) }
        val controlsInset = if (chromeHeight == 0 && clearance.bottom == 0.dp) 0.dp else with(density) { chromeHeight.toDp() } + clearance.bottom + 24.dp
        var localLibraryRefresh by rememberSaveable { mutableIntStateOf(0) }
        var localFavoritesRefresh by rememberSaveable { mutableIntStateOf(0) }
        var onlineLibraryRefresh by rememberSaveable { mutableIntStateOf(0) }
        var onlineFavoritesRefresh by rememberSaveable { mutableIntStateOf(0) }
        val settingsCoveringContent = settingsVisit != null && (page == 2 || page == 6)
        val selectedAlbum = albumsByKey[albumKey].takeIf { albumDetailAvailable && localVisible && !settingsCoveringContent }
        val localAlbumInline = (page == 0 && localSelected && customLibrary == null) || (page == 1 && localFavoritesSelected)
        val showingStockOnlineLibrary = page == 0 && neteaseVisible && !localSelected && customLibrary == null && cloudConfigured
        val onlineDetail = onlineAlbum?.album?.key ?: stockOnlineDetail?.takeIf { albumDetailAvailable && showingStockOnlineLibrary }
        val searchVisit = remember { SearchResultVisit() }
        var searchPage by key(onlineLikes.session) { rememberSaveable { mutableIntStateOf(-1) } }
        val searchAvailable = page in 0..1 && model.cloud.direct && (localVisible || neteaseVisible) && layout.hasControl(librarySearchControl(page == 1))
        val unifiedSearchOpen = searchPage == page && searchAvailable
        val unifiedAlbumVisit = remember(unifiedSearchOpen, onlineLikes.session) { SearchResultVisit() }
        val searchAlbumRoute = unifiedAlbumVisit.activeRoute.takeIf { unifiedSearchOpen }
        LaunchedEffect(page, searchAvailable) {
            if (page in 0..1 && !searchAvailable && searchPage == page) searchPage = -1
        }
        val experiencePage =
            when {
                queue -> ExperiencePage.QUEUE
                else -> assistantPage(fullPlayer && current != null, searchAlbumRoute != null || selectedAlbum != null || (page == 0 && onlineDetail != null), page, searchVisit.activeRoute != null)
            }
        val experienceRoute =
            when (experiencePage) {
                ExperiencePage.SEARCH -> {
                    searchVisit.activeRoute.orEmpty()
                }

                ExperiencePage.ALBUM -> {
                    searchAlbumRoute ?: selectedAlbum?.key?.let { "local:$it" } ?: "netease:$onlineDetail"
                }

                ExperiencePage.LIBRARY -> {
                    if (localSelected) {
                        "local"
                    } else if (neteaseVisible) {
                        "netease"
                    } else {
                        "library"
                    }
                }

                else -> {
                    experiencePage.id
                }
            }
        val nativeLibraryHeader = remember { mutableStateOf(false) }
        val onLibrarySurface = experiencePage == ExperiencePage.LIBRARY || experiencePage == ExperiencePage.SEARCH
        val headerVisible = nativeLibraryHeader.value.takeIf { page == 0 && localSelected && customLibrary == null && onLibrarySurface }
        val pageDefaults = ExperiencePageDefaults(localSelected && stockLocalAlbums && !loading, lyricsPage.value, if (localFavoritesSelected) "local" else "netease")
        val stockComponents = pageDefaults.stock(experiencePage, layout)
        SideEffect {
            model.experienceRuntime.show(
                experiencePage,
                experienceRoute,
                stockComponents,
                stockOnly = atOriginalLibrary && experiencePage == ExperiencePage.LIBRARY,
                revision = experience.revision,
                defaults = pageDefaults,
                nativeLibraryHeaderVisible = headerVisible,
            )
        }
        LaunchedEffect(experience.ready, localVisible, neteaseVisible, albumDetailAvailable, libraryNetworkSearchAvailable) {
            if (!experience.ready) return@LaunchedEffect
            if (!libraryNetworkSearchAvailable) networkQuery = null
            if (!localVisible || !albumDetailAvailable) albumKey = null
            if (!neteaseVisible || !albumDetailAvailable) stockOnlineDetail = null
        }
        LaunchedEffect(experience.ready, experienceAlbum, onlineAlbum) {
            if (experience.ready && experienceAlbum != null && onlineAlbum == null) closeExperienceAlbum()
        }
        LaunchedEffect(cloudConfigured) {
            if (!cloudConfigured) stockOnlineDetail = null
        }
        val bridgeAlbum by model.bridgeAlbum.collectAsStateWithLifecycle()
        val bridgeEnabled by model.bridgeEnabled.collectAsStateWithLifecycle()
        val lifecycle = LocalLifecycleOwner.current.lifecycle
        LaunchedEffect(model, lifecycle) {
            try {
                lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                    model.setUiActive(true)
                    try {
                        awaitCancellation()
                    } finally {
                        model.setUiActive(false)
                    }
                }
            } finally {
                model.setUiActive(false)
            }
        }
        LaunchedEffect(bridgeAlbum) {
            bridgeAlbum?.let {
                if (localVisible && albumDetailAvailable) albumKey = it
                model.consumeBridgeAlbum(it)
            }
        }
        LaunchedEffect(bridgeEnabled, lifecycle) {
            if (bridgeEnabled) {
                lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                    while (true) {
                        model.processBridge()
                        delay(3000)
                    }
                }
            }
        }
        val snackbar = remember { SnackbarHostState() }
        val contentBackdrop = rememberGlassLayer()
        val playerBackdrop = if (experience.ready && fullPlayer && current != null) rememberGlassLayer(popupBackground = contentBackdrop) else null
        val floatingColors = if (immersiveFavorites && darkTheme) FavoritesColors else MaterialTheme.colorScheme
        LaunchedEffect(current?.id, selectedSong?.id, loading) {
            if (current == null && (!loading || selectedSong != null)) {
                fullPlayer = false
                queueRequested = false
            }
        }
        LaunchedEffect(experience.ready, queueAvailable, removalAvailable) {
            if (experience.ready && !queueAvailable) queueRequested = false
            if (!removalAvailable) removeRequest = null
        }
        LaunchedEffect(message) {
            message?.let {
                snackbar.showSnackbar(it)
                model.consumeMessage(it)
            }
        }
        val context = LocalContext.current
        val resources = LocalResources.current
        LaunchedEffect(backupNotice) {
            backupNotice?.let {
                snackbar.showSnackbar(resources.getString(it))
                model.library.consumeBackupNotice(it)
            }
        }

        fun pressExperienceButton(
            page: ExperiencePage,
            component: ExperienceComponent,
        ) = model.experienceRuntime.onButton(page, component) { model.showMessage(resources.getString(experienceStatus(it))) }

        fun selectForAssistant(page: ExperiencePage): ((ExperienceComponent) -> Unit)? {
            if (!assistantEnabled || !experience.writable) return null
            return { component ->
                if (model.experienceRuntime.selectComponent(page, component)) {
                    assistantFocus.pending = false
                    focus.clearFocus()
                    assistantRequested = true
                }
            }
        }

        fun closeAssistant(restoreFocus: Boolean = false) {
            assistantFocus.pending = restoreFocus
            if (!restoreFocus) assistantFocus.origin = null
            model.experienceRuntime.clearSelection()
            model.experienceRuntime.setAssistantVisible(false)
            assistantRequested = false
        }

        LaunchedEffect(assistantEnabled) {
            if (!assistantEnabled) closeAssistant()
        }
        LaunchedEffect(playback.id, playback.error) {
            playback.error?.let { error ->
                val report = playback.id?.let(model.cloud::playbackDiagnostics)
                val result =
                    snackbar.showSnackbar(
                        error,
                        actionLabel = if (report != null) "复制诊断" else null,
                        withDismissAction = report != null,
                        duration = if (report != null) SnackbarDuration.Long else SnackbarDuration.Short,
                    )
                if (result == SnackbarResult.ActionPerformed && report != null) copyPlaybackDiagnostics(context, report)
            }
        }
        BackHandler(selectedAlbum != null && !fullPlayer && !queue) { albumKey = null }
        BackHandler(atOriginalLibrary && selectedAlbum == null && onlineDetail == null && !fullPlayer && !queue) { originalLibrary = false }
        val homePage =
            configuredTabs.firstOrNull { it == AppNavigationTab.LIBRARY }?.ordinal
                ?: configuredTabs.firstOrNull()?.ordinal
                ?: 0.takeIf { layout.hasControl("library_content") }
        if (homePage != null) {
            BackHandler(page in 1..2 && page != homePage && selectedAlbum == null && !fullPlayer && !queue) { page = homePage }
        }
        BackHandler(page >= 4 && selectedAlbum == null && !fullPlayer && !queue) { page = 2 }
        LaunchedEffect(page) {
            if (page in 0..1 || page in 4..5) model.repository.load()
            if (page in 4..5) {
                librarySource = "local"
                page = 0
            }
        }

        fun refreshLocalLibrary() {
            if (model.repository.roots().isNotEmpty()) model.repository.scan() else model.showMessage("请先添加音乐文件夹")
        }

        fun navigate(index: Int) {
            if (index != 2) {
                settingsVisit = null
                settingsRecoveryOpen = false
            }
            page = index
            albumKey = null
            closeExperienceAlbum()
            originalLibrary = false
            focus.clearFocus()
        }

        fun openSettingsVisit(section: SettingsSection? = null) {
            val source = settingsVisit ?: SettingsVisit(page, returnToPlayer = playerBackdrop != null)
            settingsVisit =
                if (section == null) {
                    source
                } else {
                    pageState.removeState(section.name)
                    source.open(section)
                }
            queueRequested = false
            fullPlayer = false
            page = 2
            focus.clearFocus()
        }

        // A restored account page can outlive the first (empty) library and player snapshots.
        val returnFromSettings: () -> Unit = returnToSource@{
            val visit = settingsVisit ?: return@returnToSource
            settingsVisit = null
            settingsRecoveryOpen = false
            val destination = visit.returnPage(layout, configuredTabs)
            if (destination == visit.sourcePage) {
                if (!loading && albumKey?.let(albumsByKey::containsKey) == false) albumKey = null
                page = destination
                focus.clearFocus()
            } else {
                navigate(destination)
            }
            queueRequested = false
            fullPlayer = visit.restorePlayer(layout, songAvailable = current != null)
        }

        val openAccounts = { openSettingsVisit(SettingsSection.ACCOUNTS) }

        val refreshTab: (Int) -> Unit = { index ->
            searchPage = -1
            navigate(index)
            when (index) {
                0 -> if (localSelected) localLibraryRefresh++ else onlineLibraryRefresh++
                1 -> if (localFavoritesSelected) localFavoritesRefresh++ else onlineFavoritesRefresh++
            }
        }
        val keepSettingsOpen = page == 2 && (settingsVisit != null || recoverSettings || settingsRecoveryOpen)
        LaunchedEffect(experience.ready, configuredTabs, page, layout, keepSettingsOpen) {
            if (experience.ready && !keepSettingsOpen) {
                val next = appPageAfterLayoutChange(layout, configuredTabs, page)
                if (next != page) navigate(next)
            }
        }
        BackHandler(settingsVisit != null && page == 2 && !fullPlayer && !queue, onBack = returnFromSettings)
        AssistantSystemNavigation(
            model,
            assistantOpen,
            onImport,
            onCloseAssistant = { closeAssistant() },
            onOpenAccounts = openAccounts,
            onUpdate = {
                openSettingsVisit(SettingsSection.HOME)
                model.getApplication<AmiApplication>().updates.checkManually()
            },
        )
        val openAssistant = {
            assistantFocus.origin = null
            assistantFocus.pending = false
            if (settingsRecoveryOpen && settingsShortcut == null) {
                settingsRecoveryOpen = false
                settingsVisit = null
            }
            model.experienceRuntime.clearSelection()
            focus.clearFocus()
            assistantRequested = true
        }
        val statsVisible = settingsLayout.hasControl("settings_content") && settingsLayout.hasControl("settings_listening")
        val motion = LocalAmiMotion.current
        val activeDestination = AppDestination(page, selectedAlbum?.key?.takeUnless { localAlbumInline })
        val renderedRevision = experience.revision
        val libraryGroupReport =
            remember(experienceRoute, renderedRevision, pageDefaults) {
                { id: String, lines: Int, gap: Int -> model.experienceRuntime.reportGroupLayout(ExperiencePage.LIBRARY, renderedRevision, id, lines, gap, experienceRoute) }
            }
        val playerGroupReport =
            remember(experienceRoute, renderedRevision, pageDefaults) {
                { id: String, lines: Int, gap: Int -> model.experienceRuntime.reportGroupLayout(ExperiencePage.PLAYER, renderedRevision, id, lines, gap, experienceRoute) }
            }
        CompositionLocalProvider(
            LocalGlassBackdrop provides contentBackdrop,
            LocalHomeSceneController provides model.scenes,
            LocalAddSongToChat provides rememberAlbumChatAction(model, assistantEnabled, onlineLikes.session),
            LocalSendSearchGroup provides rememberSearchGroupAction(model, assistantEnabled, onlineLikes.session, openAssistant),
            LocalAssistantClearance provides clearance,
            LocalAssistantReturnFocus provides assistantFocus,
            LocalExperienceGroupReport provides libraryGroupReport,
            LocalTrackSlots provides trackSlots,
            LocalSearchResultVisit provides searchVisit,
            LocalSearchAlbumVisit provides unifiedAlbumVisit.takeIf { unifiedSearchOpen },
            LocalOpenLibrarySearch provides if (searchAvailable) ({ searchPage = page }) else null,
            LocalNativeLibraryHeader provides nativeLibraryHeader,
        ) {
            Box(Modifier.fillMaxSize()) {
                GlassBackdropHost(contentBackdrop.capture(Modifier.fillMaxSize()), background = {
                    MaterialTheme(colorScheme = floatingColors) { GlassCanvas() }
                }) {
                    CompositionLocalProvider(
                        LocalVisualsActive provides !fullPlayer,
                        LocalWindowGlassBackdrop provides contentBackdrop.takeIf { page == 2 || page == 6 },
                    ) {
                        Scaffold(
                            modifier = if (fullPlayer) Modifier.clearAndSetSemantics {} else Modifier,
                            containerColor = Color.Transparent,
                            contentWindowInsets = WindowInsets.systemBars.only(WindowInsetsSides.Bottom),
                        ) { padding ->
                            // The viewport extends behind the floating controls. Only the end
                            // of the list needs to clear them and the system navigation strip.
                            val bottom = padding.calculateBottomPadding()
                            val floatingInset = controlsInset + bottom
                            Column(Modifier.fillMaxSize().navigationEdge(bottom, floatingColors.background)) {
                                GlassDisclosure(importing.running && localVisible && layout.hasControl("library_import")) {
                                    GlassCard(
                                        Modifier
                                            .fillMaxWidth()
                                            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top))
                                            .padding(start = 16.dp, end = 16.dp, top = 8.dp + clearance.topInset, bottom = 8.dp),
                                    ) {
                                        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                                Text(importing.message, Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                                                if (importing.total > 0) Text("${importing.done}/${importing.total}", style = MaterialTheme.typography.labelSmall)
                                                TextButton({ model.repository.cancelScan() }) { Text(stringResource(R.string.common_cancel)) }
                                            }
                                            if (importing.total > 0) {
                                                LinearProgressIndicator(progress = { importing.done.toFloat() / importing.total }, modifier = Modifier.fillMaxWidth())
                                            } else {
                                                LinearProgressIndicator(Modifier.fillMaxWidth())
                                            }
                                        }
                                    }
                                }
                                AnimatedContent(activeDestination, Modifier.weight(1f), transitionSpec = {
                                    motion.page(if (targetState.page != initialState.page) targetState.page > initialState.page else targetState.albumKey != null)
                                }, label = "app-destination") { destination ->
                                    val album = albumsByKey[destination.albumKey].takeIf { localVisible }
                                    Box(Modifier.fillMaxSize().then(if ((model.cloud.direct && destination.page in 0..1 && album == null) || album != null) Modifier else Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top)))) {
                                        when {
                                            !experience.ready -> {
                                                Unit
                                            }

                                            unifiedSearchOpen && destination.page == page -> {
                                                pageState.SaveableStateProvider("unified-$page-${onlineLikes.session}") {
                                                    UnifiedLibrarySearch(
                                                        model,
                                                        layout,
                                                        library,
                                                        page == 1,
                                                        floatingInset,
                                                        onClose = {
                                                            searchPage = -1
                                                            pageState.removeState("unified-$page-${onlineLikes.session}")
                                                        },
                                                        onLogin = openAccounts,
                                                        onRemove = { removeRequest = it },
                                                    )
                                                }
                                            }

                                            destination.albumKey != null && album == null -> {
                                                Unit
                                            }

                                            album != null -> {
                                                val active = destination == activeDestination
                                                GlassBackdropHost(Modifier.fillMaxSize(), background = {
                                                    if (layout.showsSlot(ExperiencePage.ALBUM, "collection_artwork")) PlayerBackdrop(album.cover) else GlassCanvas()
                                                }) {
                                                    LocalAlbumDetail(
                                                        album,
                                                        playback.id,
                                                        { albumKey = null },
                                                        onPlay = { list, index -> model.play(list, index) },
                                                        onFavorite = model::favorite,
                                                        onRemove = { removeRequest = it },
                                                        onReorder = model::reorder,
                                                        bottomInset = floatingInset,
                                                        modifier = if (active) Modifier else Modifier.clearAndSetSemantics {},
                                                        active = active,
                                                        layout = layout,
                                                        albumList = localAlbumList,
                                                    )
                                                }
                                            }

                                            destination.page == 2 -> {
                                                val settingsKey = settingsShortcut?.name ?: "settings"
                                                pageState.SaveableStateProvider(settingsKey) {
                                                    val colors = MaterialTheme.colorScheme
                                                    MaterialTheme(colorScheme = if (darkTheme) colors.copy(primary = Color.White, onSurfaceVariant = Color.White.copy(alpha = .72f)) else colors) {
                                                        SettingsScreen(
                                                            model,
                                                            onImport,
                                                            onNotifications,
                                                            onBridgeFolder,
                                                            onLyricsFolder,
                                                            onManageExperience = { layoutManagerOpen = true },
                                                            onListening = { page = 6 },
                                                            onInstallUpdate = onInstallUpdate,
                                                            settingsVisible = page == 2 && !fullPlayer && !queue && selectedAlbum == null && remove == null && !assistantOpen,
                                                            layout = settingsLayout,
                                                            bottomInset = floatingInset,
                                                            initialSection = settingsShortcut ?: SettingsSection.HOME,
                                                            initialSectionRevision = settingsVisit?.revision ?: 0,
                                                            onExitAccountsShortcut = if (settingsShortcut == SettingsSection.ACCOUNTS) returnFromSettings else null,
                                                        )
                                                    }
                                                }
                                            }

                                            destination.page == 6 && statsVisible -> {
                                                ListeningStatsScreen(
                                                    model.repository.listeningStats,
                                                    { page = 2 },
                                                    ListeningScale.entries.firstOrNull { it.name == model.repository.prefs.getString("listeningScale", "MONTH") } ?: ListeningScale.MONTH,
                                                    {
                                                        model.library.setListeningScale(it)
                                                    },
                                                    settingsLayout,
                                                    bottomInset = floatingInset,
                                                )
                                            }

                                            destination.page in 0..1 && !localVisible && !neteaseVisible -> {
                                                Unit
                                            }

                                            destination.page == 1 && !localFavoritesSelected && model.cloud.direct && !cloudConfigured && loading -> {
                                                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                                            }

                                            destination.page == 1 && localFavoritesSelected -> {
                                                pageState.SaveableStateProvider("local-favorites") {
                                                    LocalLibraryScreen(
                                                        library,
                                                        loading,
                                                        importing.running,
                                                        playback.id,
                                                        floatingInset,
                                                        selectedAlbum = selectedAlbum,
                                                        onCloud = { favoritesSource = "cloud" },
                                                        onRefresh = ::refreshLocalLibrary,
                                                        refreshRequest = localFavoritesRefresh,
                                                        onAlbum = openLocalAlbum,
                                                        onBack = { albumKey = null },
                                                        onPlay = { list, index -> model.play(list, index) },
                                                        onFavorite = model::favorite,
                                                        onRemove = { removeRequest = it },
                                                        onReorder = model::reorder,
                                                        favorites = true,
                                                        showSourceSwitch = sourceSwitchVisible && cloudConfigured,
                                                        active = destination.page == page,
                                                        layout = layout,
                                                        albumList = localAlbumList,
                                                    )
                                                }
                                            }

                                            destination.page == 0 && customLibrary != null -> {
                                                if (onlineAlbum != null) {
                                                    pageState.SaveableStateProvider(onlineDetailStateKey) {
                                                        OnlineLibraryScreen(
                                                            model,
                                                            favorites = false,
                                                            onLogin = openAccounts,
                                                            bottomInset = floatingInset,
                                                            active = page == 0,
                                                            openedAlbum = onlineAlbum.album,
                                                            openedAlbumSession = onlineAlbum.session,
                                                            onCloseOpenedAlbum = ::closeExperienceAlbum,
                                                            layout = layout,
                                                        )
                                                    }
                                                } else {
                                                    pageState.SaveableStateProvider("experience-library") {
                                                        ExperienceLibraryScreen(
                                                            model,
                                                            customLibrary,
                                                            floatingInset,
                                                            active = page == 0,
                                                            refreshRequest = localLibraryRefresh + onlineLibraryRefresh,
                                                            onLocalAlbum = openLocalAlbum,
                                                            onNeteaseAlbum = { if (albumDetailAvailable) model.experienceRuntime.openAlbum(it, onlineLikes.session, experience.activeId) },
                                                            onAction = { pressExperienceButton(ExperiencePage.LIBRARY, it) },
                                                            onSelectComponent = selectForAssistant(ExperiencePage.LIBRARY),
                                                            onDefaultLibrary = { originalLibrary = true },
                                                            onImport = onImport,
                                                            onLogin = openAccounts,
                                                            layout = layout,
                                                        )
                                                    }
                                                }
                                            }

                                            !model.cloud.direct && neteaseVisible && destination.page in 0..3 &&
                                                layout.hasControl(if (destination.page == 1) "favorites_content" else "library_content") -> {
                                                CloudMusicScreen(model)
                                            }

                                            destination.page !in 0..1 -> {
                                                Unit
                                            }

                                            destination.page == 0 && loading && layout.hasControl("library_content") -> {
                                                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                                            }

                                            destination.page == 0 && localSelected -> {
                                                pageState.SaveableStateProvider("local-library") {
                                                    LocalLibraryScreen(
                                                        library,
                                                        loading,
                                                        importing.running,
                                                        playback.id,
                                                        floatingInset,
                                                        selectedAlbum = selectedAlbum,
                                                        onCloud = { librarySource = "cloud" },
                                                        onRefresh = ::refreshLocalLibrary,
                                                        refreshRequest = localLibraryRefresh,
                                                        onAlbum = openLocalAlbum,
                                                        onBack = { albumKey = null },
                                                        onPlay = { list, index -> model.play(list, index) },
                                                        onFavorite = model::favorite,
                                                        onRemove = { removeRequest = it },
                                                        onReorder = model::reorder,
                                                        active = destination.page == page,
                                                        showSourceSwitch = sourceSwitchVisible,
                                                        onPresentation = { stockLocalAlbums = it },
                                                        onNetworkSearch =
                                                            if (libraryNetworkSearchAvailable) {
                                                                { term, albums -> networkQuery = LibraryNetworkQuery(term, albums) }
                                                            } else {
                                                                null
                                                            },
                                                        layout = layout,
                                                        albumList = localAlbumList,
                                                    )
                                                }
                                            }

                                            neteaseVisible -> {
                                                pageState.SaveableStateProvider("online-${destination.page}") {
                                                    OnlineLibraryScreen(
                                                        model,
                                                        destination.page == 1,
                                                        openAccounts,
                                                        floatingInset,
                                                        onImport =
                                                            if (destination.page == 0 && localVisible && layout.hasControl("library_import")) {
                                                                (
                                                                    {
                                                                        librarySource = "local"
                                                                        onImport()
                                                                    }
                                                                )
                                                            } else {
                                                                null
                                                            },
                                                        sourceSelector =
                                                            when {
                                                                destination.page == 0 && sourceSwitchVisible && (hasLocalMusic || cloudConfigured) -> {
                                                                    {
                                                                        LibrarySourceSwitch(
                                                                            false,
                                                                            { librarySource = "local" },
                                                                            {},
                                                                            showLocal = hasLocalMusic,
                                                                            albumOrder = albumOrder,
                                                                            onAlbumOrder = model.online::selectAlbumOrder,
                                                                        )
                                                                    }
                                                                }

                                                                destination.page == 1 && sourceSwitchVisible && hasLocalMusic && cloudConfigured -> {
                                                                    { LibrarySourceSwitch(false, { favoritesSource = "local" }, {}) }
                                                                }

                                                                else -> {
                                                                    null
                                                                }
                                                            },
                                                        fromLocal = networkQuery.takeIf { destination.page == 0 && libraryNetworkSearchAvailable },
                                                        onReturnLocal = { networkQuery = null },
                                                        refreshRequest = if (destination.page == 1) onlineFavoritesRefresh else onlineLibraryRefresh,
                                                        active = destination.page == page,
                                                        onDetailChanged = { if (destination.page == 0) stockOnlineDetail = it },
                                                        layout = layout,
                                                        onOpenPlayer = {
                                                            if (page == 0) {
                                                                focus.clearFocus()
                                                                playerOverStatusBar = false
                                                                playerOverNavigationBar = false
                                                                fullPlayer = true
                                                            }
                                                        },
                                                    )
                                                }
                                            }

                                            else -> {
                                                Unit
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                if (playerBackdrop == null && !queue) {
                    GlassSnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = controlsInset))
                }
                MaterialTheme(colorScheme = floatingColors) {
                    Column(
                        Modifier
                            .align(Alignment.BottomCenter)
                            .navigationBarsPadding()
                            .padding(start = 12.dp, end = 12.dp, bottom = 12.dp + clearance.bottom)
                            .onSizeChanged { chromeHeight = it.height }
                            .then(if (fullPlayer) Modifier.clearAndSetSemantics {} else Modifier),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        if (showCustomReturn && !fullPlayer) {
                            GlassButton({ originalLibrary = false }) { Text(stringResource(R.string.experience_back_to_layout)) }
                        }
                        if (showMiniPlayer) {
                            val miniClock = rememberPlaybackClock(model.player, playback, !fullPlayer && !queue && layout.hasControl("mini_progress"))
                            val openPlayer = {
                                focus.clearFocus()
                                playerOverStatusBar = false
                                playerOverNavigationBar = false
                                fullPlayer = true
                            }
                            MiniPlayer(
                                current,
                                playback,
                                position = { miniClock.longValue },
                                layout = layout,
                                modifier = Modifier.padding(horizontal = 12.dp).graphicsLayer { alpha = if (fullPlayer) 0f else 1f },
                                onBounds = { miniBounds = it },
                                onCoverBounds = { miniCoverBounds = it },
                                liftHandle =
                                    Modifier.liftMiniPlayer(miniBounds?.top ?: 0f) {
                                        playerLift = it
                                        openPlayer()
                                    },
                                onOpen = openPlayer,
                                onToggle = { model.act("player.toggle") { model.player.toggle() } },
                                onNext = { model.act("player.next") { model.player.next() } },
                            )
                        }
                        if (showMiniPlayer && tabs.isNotEmpty()) Spacer(Modifier.height(8.dp))
                        if (tabs.isNotEmpty()) {
                            AppNavigation(tabs, page, onNavigate = { index ->
                                when {
                                    index == 2 && page == 2 && settingsVisit != null -> Unit
                                    index == 2 && recoverSettings && page != 2 -> openSettingsVisit()
                                    else -> navigate(index)
                                }
                            }, onRefresh = refreshTab)
                        }
                    }
                }
                if (current != null && playerBackdrop != null) {
                    PlayerSheet(
                        miniBounds.takeIf { showMiniPlayer },
                        { fullPlayer = false },
                        lift = playerLift,
                        miniCover = miniCoverBounds,
                        sharedCover = { Cover(current, it) },
                        onSystemBars = { status, navigation ->
                            playerOverStatusBar = status
                            playerOverNavigationBar = navigation
                        },
                        collapsedContent = {
                            if (showMiniPlayer) {
                                MaterialTheme(colorScheme = floatingColors) {
                                    MiniPlayer(
                                        current,
                                        playback,
                                        position = { playback.position },
                                        layout = layout,
                                        onOpen = {},
                                        onToggle = {},
                                        onNext = {},
                                    )
                                }
                            }
                        },
                    ) { close, dragHandle ->
                        Box(Modifier.fillMaxSize()) {
                            Box(playerBackdrop.capture(Modifier.matchParentSize())) {
                                CompositionLocalProvider(
                                    LocalVisualsActive provides !queue,
                                    LocalExperienceGroupReport provides playerGroupReport,
                                    LocalWindowGlassBackdrop provides playerBackdrop,
                                ) {
                                    PlayerScreen(
                                        current,
                                        model,
                                        close,
                                        { queueRequested = true },
                                        { onLyricFile(current) },
                                        dragHandle,
                                        lyricsPage,
                                        customPlayer = customPlayer,
                                        onExperienceAction = { pressExperienceButton(ExperiencePage.PLAYER, it) },
                                        onSelectComponent = selectForAssistant(ExperiencePage.PLAYER),
                                        layout = layout,
                                    )
                                }
                            }
                            CompositionLocalProvider(LocalGlassBackdrop provides playerBackdrop) {
                                if (!queue) GlassSnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 64.dp + clearance.bottom))
                            }
                        }
                    }
                }
                if (queue) {
                    AppPlaybackQueue(model, playback, current?.cover, library, onlineLikes, layout, snackbar) { queueRequested = false }
                }
                GlassDialogHost(handoff) { request ->
                    key(request) {
                        CompositionLocalProvider(LocalGlassBackdrop provides (playerBackdrop ?: contentBackdrop)) {
                            HandoffDialog(model, request)
                        }
                    }
                }
                GlassDialogHost(remove) { song ->
                    GlassAlertDialog(
                        { removeRequest = null },
                        title = { Text("从曲库移除？") },
                        text = { Text("《${song.title}》将从 AMI 曲库和播放队列中移除。原始音频会保留，重新扫描可再次导入。") },
                        confirmButton = {
                            TextButton({
                                if (removeRequest?.id == song.id) {
                                    removeRequest = null
                                    model.remove(song)
                                }
                            }) { Text("移除") }
                        },
                        dismissButton = { TextButton({ removeRequest = null }) { Text("取消") } },
                    )
                }
                if (layoutManagerOpen) {
                    ExperienceAssistantPanel(
                        model,
                        assistantReading,
                        onlineLikes.session,
                        onOpenSettings = { layoutManagerOpen = false },
                        onDismiss = { layoutManagerOpen = false },
                        manageOnly = true,
                    )
                }
                if (assistant != null && !queue && remove == null) {
                    MaterialTheme(colorScheme = if (playerBackdrop != null) PlayerColors else floatingColors) {
                        CompositionLocalProvider(LocalGlassBackdrop provides (playerBackdrop ?: contentBackdrop)) {
                            if (assistantOpen) {
                                ExperienceAssistantPanel(
                                    model,
                                    assistantReading,
                                    onlineLikes.session,
                                    onOpenSettings = {
                                        closeAssistant()
                                        openSettingsVisit(SettingsSection.ASSISTANT)
                                    },
                                    onDismiss = { closeAssistant(restoreFocus = true) },
                                )
                            } else if (!layoutManagerOpen) {
                                FloatingExperienceEntry(assistant, onOpen = openAssistant, onSizeChanged = { assistantSize = it })
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun Modifier.navigationEdge(
    inset: Dp,
    color: Color,
): Modifier {
    if (inset <= 0.dp) return this
    return drawWithCache {
        val height = (inset + 12.dp).toPx().coerceAtMost(size.height)
        val top = Offset(0f, size.height - height)
        val edge = Size(size.width, height)
        val fade = Brush.verticalGradient(listOf(color.copy(alpha = 0f), color), startY = top.y, endY = size.height)
        onDrawWithContent {
            drawContent()
            drawRect(fade, top, edge)
        }
    }
}

@Composable
private fun AssistantSystemNavigation(
    model: AmiViewModel,
    assistantOpen: Boolean,
    onImport: () -> Unit,
    onCloseAssistant: () -> Unit,
    onOpenAccounts: () -> Unit,
    onUpdate: () -> Unit,
) {
    val runtime = model.experienceRuntime
    val system = runtime.system
    val request by system.navigation.collectAsStateWithLifecycle()
    val restore = rememberRestoreBackup(model)
    LaunchedEffect(request) {
        val launch = request ?: return@LaunchedEffect
        if (!system.consumeNavigation(launch) || !assistantOpen || !runtime.hasAssistantVisit(launch.assistantVisit)) return@LaunchedEffect
        onCloseAssistant()
        when (launch.destination) {
            ExperienceSystemDestination.Login -> onOpenAccounts()
            ExperienceSystemDestination.Import -> onImport()
            ExperienceSystemDestination.BackupRestore -> restore()
            ExperienceSystemDestination.Handoff -> model.receiveHandoff(launch.handoff)
            ExperienceSystemDestination.Update -> onUpdate()
        }
    }
}

private fun assistantPage(
    player: Boolean,
    album: Boolean,
    tab: Int,
    searching: Boolean,
): ExperiencePage =
    when {
        player -> ExperiencePage.PLAYER
        album -> ExperiencePage.ALBUM
        searching && tab in 0..1 -> ExperiencePage.SEARCH
        tab == 0 -> ExperiencePage.LIBRARY
        tab == 1 -> ExperiencePage.FAVORITES
        tab == 6 -> ExperiencePage.LISTENING
        tab >= 2 -> ExperiencePage.SETTINGS
        else -> ExperiencePage.OTHER
    }

@Composable internal fun MiniPlayer(
    song: Song,
    playback: PlaybackState,
    position: () -> Long,
    onOpen: () -> Unit,
    onToggle: () -> Unit,
    onNext: () -> Unit,
    layout: ExperienceLayout,
    onBounds: (Rect) -> Unit = {},
    onCoverBounds: (Rect) -> Unit = {},
    liftHandle: Modifier = Modifier,
    modifier: Modifier = Modifier,
) {
    val motion = LocalAmiMotion.current
    val showProgress = layout.hasControl("mini_progress")
    val duration = playback.duration.takeIf { it > 0 } ?: song.duration
    GlassSurface(
        modifier
            .fillMaxWidth()
            .onGloballyPositioned { onBounds(it.boundsInRoot()) }
            .testTag("mini-player")
            .clip(RoundedCornerShape(20.dp))
            .clickable(onClick = onOpen),
        shape = RoundedCornerShape(20.dp),
        role = ExperienceSurfaceRole.Group,
    ) {
        Row(Modifier.padding(start = 8.dp, end = 6.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f).then(liftHandle), verticalAlignment = Alignment.CenterVertically) {
                val flight = LocalPlayerCoverFlight.current
                Cover(
                    song,
                    Modifier
                        .size(46.dp)
                        .onGloballyPositioned { onCoverBounds(it.boundsInRoot()) }
                        .graphicsLayer { alpha = if (flight?.moving == true) 0f else 1f }
                        .clip(RoundedCornerShape(9.dp)),
                )
                Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                    AnimatedContent(song.title to song.artist, transitionSpec = { motion.page(true) }, label = "mini-track") { track ->
                        Column {
                            Text(track.first, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(track.second, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    if (showProgress) {
                        LinearProgressIndicator(
                            progress = { if (duration > 0) (position().toFloat() / duration).coerceIn(0f, 1f) else 0f },
                            modifier =
                                Modifier
                                    .padding(top = 3.dp)
                                    .fillMaxWidth()
                                    .height(3.dp)
                                    .clip(RoundedCornerShape(50)),
                            color = MaterialTheme.colorScheme.primary,
                            trackColor = MaterialTheme.colorScheme.onSurface.copy(alpha = .14f),
                            drawStopIndicator = {},
                        )
                    }
                }
            }
            if (playback.buffering) CircularProgressIndicator(Modifier.size(24.dp).padding(4.dp), strokeWidth = 2.dp)
            Row(
                Modifier.background(MaterialTheme.colorScheme.onSurface.copy(alpha = .07f), RoundedCornerShape(50)),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                layout.shell.forEach { component ->
                    when (component.type) {
                        "mini_play" -> ActionIcon(if (playback.playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, if (playback.playing) "暂停" else "播放", onToggle, glass = false)
                        "mini_next" -> ActionIcon(Icons.Rounded.SkipNext, "下一首", onNext, glass = false)
                    }
                }
            }
        }
    }
}
