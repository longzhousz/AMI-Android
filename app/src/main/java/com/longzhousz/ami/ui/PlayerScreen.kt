package com.longzhousz.ami.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.longzhousz.ami.AmiViewModel
import com.longzhousz.ami.R
import com.longzhousz.ami.core.AudioQuality
import com.longzhousz.ami.core.LyricLine
import com.longzhousz.ami.core.Lyrics
import com.longzhousz.ami.core.Song
import com.longzhousz.ami.core.durationLabel
import com.longzhousz.ami.core.experience.ExperienceComponent
import com.longzhousz.ami.core.experience.ExperienceLayout
import com.longzhousz.ami.core.experience.ExperiencePage
import com.longzhousz.ami.core.experience.ExperiencePlayerProjection
import com.longzhousz.ami.core.experience.PlayerLeaf
import com.longzhousz.ami.core.experience.PlayerTransportTypes
import com.longzhousz.ami.core.experience.nativePlayerLeaf
import com.longzhousz.ami.core.experience.playerTransportTypes
import com.longzhousz.ami.core.isCloudSong
import com.longzhousz.ami.playback.PlayMode
import com.longzhousz.ami.playback.PlaybackState
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs

internal data class PlayerActions(
    val close: () -> Unit = {},
    val queue: () -> Unit = {},
    val lyricFile: () -> Unit = {},
    val favorite: () -> Unit = {},
    val seek: (Long) -> Unit = {},
    val toggle: () -> Unit = {},
    val previous: () -> Unit = {},
    val next: () -> Unit = {},
    val mode: (PlayMode) -> Unit = {},
    val translate: () -> Unit = {},
    val neteaseTranslation: () -> Unit = {},
    val retranslate: () -> Unit = translate,
    val restoreLyrics: () -> Unit = {},
    val external: Boolean = false,
    val settings: (() -> Unit)? = null,
    val canSeek: Boolean = true,
    val canPrevious: Boolean = true,
    val canNext: Boolean = true,
    val canToggle: Boolean = true,
    val canFavorite: Boolean = true,
    val diagnose: (() -> Unit)? = null,
)

private val timelineComponents = setOf("play_controls", PlayerLeaf.Timeline.type)

@Composable internal fun PlayerScreen(
    song: Song,
    model: AmiViewModel,
    onClose: () -> Unit,
    onQueue: () -> Unit,
    onLyricFile: () -> Unit,
    dragHandle: Modifier = Modifier,
    lyricsPage: MutableState<Boolean> = rememberSaveable(song.id) { mutableStateOf(false) },
    customPlayer: ExperiencePlayerProjection? = null,
    onExperienceAction: (ExperienceComponent) -> Unit = {},
    onSelectComponent: ((ExperienceComponent) -> Unit)? = null,
    layout: ExperienceLayout = ExperienceLayout(),
) {
    val playback by model.player.state.collectAsStateWithLifecycle()
    val lyrics by model.lyrics.collectAsStateWithLifecycle()
    val qualities by model.cloud.audioQuality.collectAsStateWithLifecycle()
    val likes by model.cloud.likes.collectAsStateWithLifecycle()
    LaunchedEffect(song.isCloudSong(), likes.session) { if (song.isCloudSong()) model.refreshCloudLikes() }
    val matched = lyrics.songId == song.id && lyrics.revision == song.lyricsVersion
    val document = lyrics.document.takeIf { matched }
    val detailed =
        song.copy(
            lyrics = document?.original.orEmpty(),
            lyricTranslation = document?.translated.orEmpty(),
            favorite = if (song.isCloudSong()) song.neteaseId in likes.ids else song.favorite,
        )
    val translation = lyrics.translation.takeIf { matched }
    val translating = matched && lyrics.translating
    val lyricsVisible = customPlayer?.let { it.lyricsIndex >= 0 } ?: layout.hasControl("player_lyrics")
    val timelineVisible =
        layout.hasControl("player_timeline") &&
            customPlayer?.instances?.any { it.renderable && it.component.type in timelineComponents } != false
    val clock = rememberPlaybackClock(model.player, playback, enabled = lyricsVisible || timelineVisible)
    val context = androidx.compose.ui.platform.LocalContext.current
    val diagnostics = model.cloud.playbackDiagnostics(song.id)
    PlayerContent(
        detailed,
        playback,
        translation,
        translating,
        PlayerActions(
            close = onClose,
            queue = onQueue,
            lyricFile = onLyricFile,
            favorite = { model.favorite(song) },
            seek = { if (model.player.state.value.id == song.id) model.act("player.seek") { model.player.seek(it) } },
            toggle = { model.act("player.toggle") { model.player.toggle() } },
            previous = { model.act("player.previous") { model.player.previous() } },
            next = { model.act("player.next") { model.player.next() } },
            mode = { mode -> model.act("player.mode") { model.player.mode(mode) } },
            translate = { model.translate(song) },
            neteaseTranslation = { model.showNeteaseTranslation(song) },
            retranslate = { model.translate(song, force = true) },
            restoreLyrics = { model.clearLyrics(song) },
            canFavorite = !song.isCloudSong() || (model.cloud.direct && likes.ready && song.neteaseId !in likes.pending),
            diagnose = diagnostics?.let { report -> { copyPlaybackDiagnostics(context, report) } },
        ),
        lyricPosition = { clock.value },
        dragHandle = dragHandle,
        preparedLines = document?.lines,
        lyricsReady = document != null,
        audioQuality = qualities[song.id],
        lyricsPage = lyricsPage,
        customPlayer = customPlayer,
        onExperienceAction = onExperienceAction,
        onSelectComponent = onSelectComponent,
        layout = layout,
    )
}

internal val PlayerColors =
    darkColorScheme(
        primary = Color.White,
        onPrimary = Color(0xFF262631),
        primaryContainer = Color(0xFF424351),
        onPrimaryContainer = Color.White,
        surface = Color(0xFF252630),
        onSurface = Color.White,
        onSurfaceVariant = Color(0xFFBFC0C9),
        surfaceContainer = Color(0xFF30313D),
    )

@Composable internal fun PlayerContent(
    song: Song,
    playback: PlaybackState,
    translation: List<String>?,
    translating: Boolean,
    actions: PlayerActions,
    lyricPosition: () -> Long = { playback.position },
    dragHandle: Modifier = Modifier,
    preparedLines: List<LyricLine>? = null,
    lyricsReady: Boolean = true,
    audioQuality: AudioQuality? = null,
    lyricsPage: MutableState<Boolean> = rememberSaveable(song.id) { mutableStateOf(false) },
    customPlayer: ExperiencePlayerProjection? = null,
    onExperienceAction: (ExperienceComponent) -> Unit = {},
    onSelectComponent: ((ExperienceComponent) -> Unit)? = null,
    layout: ExperienceLayout = ExperienceLayout(),
) {
    var showTranslation by rememberSaveable { mutableStateOf(true) }
    var pendingSeek by remember(song.id) { mutableStateOf<SeekPreview?>(null) }
    var seekSerial by remember(song.id) { mutableIntStateOf(0) }
    val currentPosition by rememberUpdatedState(lyricPosition)
    LaunchedEffect(pendingSeek) {
        pendingSeek?.let { request ->
            withTimeoutOrNull(3000) { snapshotFlow { currentPosition() }.first { abs(it - request.position) < 500 } }
            if (pendingSeek === request) pendingSeek = null
        }
    }
    val displayedPosition: () -> Long = { pendingSeek?.position ?: lyricPosition() }
    val seek: (Long) -> Unit = { target ->
        pendingSeek = SeekPreview(++seekSerial, target)
        actions.seek(target)
    }
    val duration = playback.duration.takeIf { it > 0 } ?: song.duration
    val coverVisible = layout.hasControl("player_cover")
    val lyricsVisible = layout.hasControl("player_lyrics")
    val translationVisible = layout.hasControl("player_translation")
    MaterialTheme(colorScheme = PlayerColors) {
        val bottomClearance = LocalAssistantClearance.current.bottom
        val bottomEntrySpace = if (bottomClearance > 0.dp) 12.dp + bottomClearance else 0.dp
        GlassBackdropHost(
            Modifier.fillMaxSize().testTag("full-player"),
            background = { if (layout.hasControl("player_glow")) PlayerBackdrop(song.cover, dark = true) else GlassCanvas() },
        ) {
            val header: @Composable () -> Unit = {
                PlayerHeader(song, actions, translationVisible && !translation.isNullOrEmpty(), translating, dragHandle, layout) {
                    PlayerQualityInfo(song, actions.external, audioQuality, playback)
                }
            }
            val lyrics: @Composable () -> Unit = {
                PlayerLyrics(
                    PlayerStage(song, translation.takeIf { translationVisible && showTranslation }, preparedLines, lyricsReady),
                    displayedPosition,
                    seek,
                    actions.canSeek,
                    seekSerial,
                )
            }
            val onTranslation = { if (translation != null) showTranslation = !showTranslation else actions.neteaseTranslation() }
            val chooseTranslation: (Boolean) -> Unit = { netease ->
                showTranslation = true
                if (netease) actions.neteaseTranslation() else actions.translate()
            }
            val controls: @Composable (Boolean, State<Float>?, Modifier?, (() -> Unit)?, Modifier) -> Unit = { lyricsMode, progress, thumbnail, onLyrics, playButtonModifier ->
                PlayerControls(
                    song,
                    playback,
                    duration,
                    actions.copy(seek = seek),
                    lyricsMode,
                    progress,
                    thumbnail,
                    translating,
                    translation != null,
                    showTranslation,
                    onTranslation = onTranslation,
                    onChooseTranslation = { netease ->
                        if (!lyricsMode) onLyrics?.invoke()
                        chooseTranslation(netease)
                    },
                    onLyrics = onLyrics,
                    position = displayedPosition,
                    modifier = Modifier.fillMaxWidth(),
                    playButtonModifier = playButtonModifier,
                    onSelectNative = onSelectComponent.takeIf { customPlayer == null },
                    layout = layout,
                )
            }
            Box(Modifier.fillMaxSize().padding(bottom = bottomEntrySpace)) {
                when {
                    customPlayer != null -> {
                        ExperiencePlayerLayout(
                            customPlayer,
                            song,
                            duration,
                            onExperienceAction,
                            header,
                            lyrics,
                            onSelectComponent,
                            atom = { leaf, component, selection, select, showLyrics ->
                                PlayerLeafContent(
                                    leaf,
                                    component,
                                    song,
                                    playback,
                                    actions.copy(seek = seek),
                                    duration,
                                    displayedPosition,
                                    selection,
                                    select,
                                    showLyrics,
                                    translating,
                                    translation != null,
                                    showTranslation,
                                    onTranslation,
                                    onChooseTranslation = { netease ->
                                        showLyrics?.invoke()
                                        chooseTranslation(netease)
                                    },
                                )
                            },
                            controls = { showLyrics, playButtonModifier -> controls(false, null, null, showLyrics, playButtonModifier) },
                        )
                    }

                    !layout.showsPageContent(ExperiencePage.PLAYER) -> {
                        Box(Modifier.fillMaxWidth().systemBarsPadding()) { header() }
                    }

                    coverVisible && lyricsVisible -> {
                        PlayerArtworkScene(song, lyricsPage, header, lyrics) { lyricsMode, progress, thumbnail, toggle ->
                            controls(lyricsMode, progress, thumbnail, toggle, Modifier)
                        }
                    }

                    else -> {
                        PlayerSingleStage(song, coverVisible, lyricsVisible, header, lyrics) {
                            controls(lyricsVisible, null, null, null, Modifier)
                        }
                    }
                }
            }
        }
    }
}

@Composable private fun PlayerSingleStage(
    song: Song,
    coverVisible: Boolean,
    lyricsVisible: Boolean,
    header: @Composable () -> Unit,
    lyrics: @Composable () -> Unit,
    controls: @Composable () -> Unit,
) {
    if (!coverVisible && !lyricsVisible) {
        Column(Modifier.fillMaxSize().systemBarsPadding()) {
            header()
            controls()
        }
        return
    }
    BoxWithConstraints(Modifier.fillMaxSize().systemBarsPadding()) {
        PlayerStageLayout(
            wide = maxWidth >= 560.dp && maxWidth > maxHeight,
            header = header,
            stage = { modifier ->
                BoxWithConstraints(modifier, contentAlignment = Alignment.Center) {
                    if (coverVisible) {
                        Cover(song.cover, song.album, Modifier.size(playerArtworkSide()).testTag("player-cover").playerCoverTarget(), animateChanges = true)
                    } else {
                        lyrics()
                    }
                }
            },
            controls = controls,
        )
    }
}

@Composable private fun PlayerHeader(
    song: Song,
    actions: PlayerActions,
    translated: Boolean,
    translating: Boolean,
    dragHandle: Modifier,
    layout: ExperienceLayout,
    qualityInfo: @Composable () -> Unit,
) {
    val menuHeader = qualityInfo.takeIf { layout.hasControl("player_quality") }
    val hasActions = actions.diagnose != null || translated || (!actions.external && (!song.isCloudSong() || song.manualLyrics))
    val showMore = menuHeader != null || hasActions
    val moreAvailable = showMore || actions.settings != null
    val types =
        layout.shell.map(ExperienceComponent::type).filter { it == "player_close" || (it == "player_more" && moreAvailable) }
    val clearance = LocalAssistantClearance.current
    if (types.isEmpty()) {
        Spacer(Modifier.height(clearance.topInset))
        return
    }
    val headerModifier =
        Modifier
            .fillMaxWidth()
            .heightIn(min = clearance.topInset)
            .testTag("player-header")
            .then(dragHandle)
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
            .padding(start = 16.dp + clearance.start, end = 16.dp + clearance.end, top = 12.dp + clearance.rowOffset)
    PlayerHeaderRow(types, headerModifier) { type ->
        if (type == "player_close") {
            ActionIcon(Icons.Rounded.KeyboardArrowDown, stringResource(R.string.player_collapse), actions.close)
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                actions.settings?.let { ActionIcon(Icons.Rounded.Tune, stringResource(R.string.common_settings), it, tint = Color.White.copy(alpha = .7f)) }
                if (showMore) PlayerMoreMenu(song, actions, translated, translating, hasActions, menuHeader)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PlayerHeaderRow(
    types: List<String>,
    modifier: Modifier,
    action: @Composable (String) -> Unit,
) {
    val leading = types.firstOrNull()?.takeUnless { types.size == 1 && it == "player_more" }
    val trailing = types.lastOrNull()?.takeUnless { it == leading }
    FlowRow(
        modifier,
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        if (leading != null) key(leading) { action(leading) }
        if (leading != null) Spacer(Modifier.weight(1f))
        if (trailing != null) key(trailing) { action(trailing) }
    }
}

@Composable private fun PlayerQualityInfo(
    song: Song,
    external: Boolean,
    quality: AudioQuality?,
    playback: PlaybackState,
) {
    val cloud = !external && song.isCloudSong()
    val value =
        when {
            external -> stringResource(R.string.player_quality_unavailable)
            !cloud && song.format.isBlank() -> stringResource(R.string.player_quality_local)
            !cloud -> stringResource(R.string.player_quality_local_format, song.format)
            quality != null -> quality.label
            playback.buffering && playback.error == null -> stringResource(R.string.player_quality_loading)
            else -> stringResource(R.string.player_quality_unavailable)
        }
    val colors = MaterialTheme.colorScheme
    val typography = MaterialTheme.typography
    Column(
        Modifier.padding(horizontal = 16.dp, vertical = 12.dp).semantics(mergeDescendants = true) {},
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(stringResource(R.string.player_quality), style = typography.labelMedium, color = colors.onSurfaceVariant.copy(alpha = .78f))
        Text(value, style = typography.titleMedium, color = colors.onSurface)
        if (cloud && quality != null) {
            val source = if (quality.cached) R.string.player_quality_cached else R.string.player_quality_auto
            Text(stringResource(source), style = typography.bodySmall, color = colors.onSurfaceVariant)
        }
    }
}

@Composable private fun PlayerMoreMenu(
    song: Song,
    actions: PlayerActions,
    translated: Boolean,
    translating: Boolean,
    hasActions: Boolean,
    header: (@Composable () -> Unit)?,
) {
    var lyricMenu by remember(song.id) { mutableStateOf(false) }
    Box {
        GlassDropdownMenu(
            lyricMenu,
            { lyricMenu = false },
            kind = GlassMenuKind.Action,
            onReopen = { lyricMenu = true },
            trigger = {
                ActionIcon(Icons.Rounded.MoreHoriz, stringResource(R.string.player_lyrics_options), { lyricMenu = true }, tint = Color.White.copy(alpha = .7f))
            },
        ) {
            if (header != null) {
                header()
                if (hasActions) HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.onSurface.copy(alpha = .16f))
            }
            actions.diagnose?.let { copy ->
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.player_diagnostics_copy)) },
                    onClick = {
                        lyricMenu = false
                        copy()
                    },
                    leadingIcon = { Icon(Icons.Rounded.ContentCopy, null) },
                )
            }
            if (!song.isCloudSong() && !actions.external) {
                DropdownMenuItem(text = { Text(stringResource(R.string.player_import_lyrics)) }, onClick = {
                    lyricMenu = false
                    actions.lyricFile()
                })
            }
            if (song.manualLyrics && !actions.external) {
                DropdownMenuItem(text = { Text(stringResource(R.string.player_automatic_lyrics)) }, onClick = {
                    lyricMenu = false
                    actions.restoreLyrics()
                })
            }
            if (translated) {
                DropdownMenuItem(text = { Text(stringResource(R.string.player_retranslate)) }, onClick = {
                    lyricMenu = false
                    actions.retranslate()
                }, enabled = !translating)
            }
        }
    }
}

@Composable private fun PlayerLyrics(
    stage: PlayerStage,
    position: () -> Long,
    onSeek: (Long) -> Unit,
    canSeek: Boolean,
    seekSerial: Int,
) {
    val motion = LocalAmiMotion.current
    val latestSongId by rememberUpdatedState(stage.song.id)
    val latestPosition by rememberUpdatedState(position)
    val latestSeek by rememberUpdatedState(onSeek)
    val latestCanSeek by rememberUpdatedState(canSeek)
    AnimatedContent(
        stage,
        Modifier.fillMaxSize(),
        contentKey = { it.song.id },
        transitionSpec = { motion.track() },
        label = "player-lyrics",
    ) { visibleStage ->
        val stageLines = visibleStage.lines ?: remember(visibleStage.song.lyrics) { Lyrics.parse(visibleStage.song.lyrics) }
        val lastPosition = remember(visibleStage.song.id) { longArrayOf(0L) }
        val stageClock: () -> Long = {
            if (visibleStage.song.id == latestSongId) latestPosition().also { lastPosition[0] = it } else lastPosition[0]
        }
        if (!visibleStage.ready) {
            Box(Modifier.fillMaxSize())
        } else if (stageLines.isNotEmpty()) {
            LyricsStage(
                visibleStage.song.id,
                stageLines,
                visibleStage.translation,
                stageClock,
                { if (visibleStage.song.id == latestSongId && latestCanSeek) latestSeek(it) },
                Modifier.fillMaxSize(),
                seekEnabled = canSeek,
                seekSerial = if (visibleStage.song.id == latestSongId) seekSerial else 0,
            )
        } else {
            EmptyLyrics()
        }
    }
}

/** User-initiated support copy; the report is an allowlist, never a raw exception/response. */
internal fun copyPlaybackDiagnostics(
    context: android.content.Context,
    report: String,
) {
    val device = "${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}".replace('\n', ' ').take(80)
    val text =
        "AMI ${com.longzhousz.ami.BuildConfig.VERSION_NAME}\nAndroid ${android.os.Build.VERSION.RELEASE} (API ${android.os.Build.VERSION.SDK_INT})\n$device\n$report" +
            com.longzhousz.ami.data.AppDiagnostics.errors
                .recent()
                .takeIf { it.isNotEmpty() }
                ?.let { "\n\n$it" }
                .orEmpty()
    context
        .getSystemService(android.content.ClipboardManager::class.java)
        .setPrimaryClip(android.content.ClipData.newPlainText("AMI 播放诊断", text))
}

private data class PlayerStage(
    val song: Song,
    val translation: List<String>?,
    val lines: List<LyricLine>?,
    val ready: Boolean,
)

@Composable private fun EmptyLyrics() {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text(stringResource(R.string.player_no_lyrics), color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

private val PlayerTrackTypes = setOf("player_title", "player_favorite")
private val PlayerToolTypes = setOf("player_lyrics_toggle", "player_translation")

private enum class PlayerControlSection { Track, Timeline, Transport, Tools }

@Composable
private fun PlayerControls(
    song: Song,
    playback: PlaybackState,
    duration: Long,
    actions: PlayerActions,
    showLyrics: Boolean,
    artworkProgress: State<Float>?,
    thumbnail: Modifier?,
    translating: Boolean,
    translated: Boolean,
    showTranslation: Boolean,
    onTranslation: () -> Unit,
    onChooseTranslation: (Boolean) -> Unit,
    onLyrics: (() -> Unit)?,
    position: () -> Long,
    modifier: Modifier,
    playButtonModifier: Modifier,
    onSelectNative: ((ExperienceComponent) -> Unit)?,
    layout: ExperienceLayout,
) {
    val types =
        layout.shell.mapNotNull { component ->
            when {
                component.type == "player_favorite" && actions.external -> null
                component.type == "player_lyrics_toggle" && onLyrics == null -> null
                else -> component.type
            }
        }
    val track = types.filter { it in PlayerTrackTypes }
    val transport = layout.playerTransportTypes()
    val tools = types.filter { it in PlayerToolTypes }
    val sections =
        buildList {
            if (thumbnail != null && track.isEmpty()) add(PlayerControlSection.Track)
            for (type in types) {
                val section =
                    when (type) {
                        in PlayerTrackTypes -> PlayerControlSection.Track
                        "player_timeline" -> PlayerControlSection.Timeline
                        "player_transport" -> PlayerControlSection.Transport.takeIf { transport.isNotEmpty() }
                        in PlayerToolTypes -> PlayerControlSection.Tools
                        else -> null
                    }
                if (section != null && section !in this) add(section)
            }
        }
    if (sections.isEmpty()) return
    val selection: @Composable (String) -> Modifier = { type -> nativePlayerSelection(type, layout, actions, onSelectNative) }

    BoxWithConstraints(modifier) {
        val horizontal = if (maxWidth < 360.dp) 16.dp else 24.dp
        val contentWidth = (maxWidth - horizontal * 2).coerceIn(0.dp, 440.dp)
        Column(
            Modifier
                .align(Alignment.Center)
                .padding(horizontal = horizontal)
                .width(contentWidth)
                .padding(bottom = 6.dp),
        ) {
            sections.forEach { section ->
                key(section) {
                    when (section) {
                        PlayerControlSection.Track -> {
                            PlayerTrackHeader(song, actions, artworkProgress, thumbnail, track, selection("player_favorite"))
                        }

                        PlayerControlSection.Timeline -> {
                            PlayerTimeline(song.id, duration, playback.buffering, position, actions.seek, seekEnabled = actions.canSeek)
                        }

                        PlayerControlSection.Transport -> {
                            PlayerTransport(playback, actions, contentWidth, playButtonModifier, transport, selection)
                        }

                        PlayerControlSection.Tools -> {
                            PlayerTools(
                                tools,
                                song,
                                showLyrics,
                                artworkProgress != null,
                                translating,
                                translated,
                                showTranslation,
                                onTranslation,
                                onChooseTranslation,
                                onLyrics,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun nativePlayerSelection(
    type: String,
    layout: ExperienceLayout,
    actions: PlayerActions,
    onSelect: ((ExperienceComponent) -> Unit)?,
): Modifier {
    if (onSelect == null || actions.external) return Modifier
    val leaf =
        when (type) {
            PlayerLeaf.Favorite.shellControl -> PlayerLeaf.Favorite.takeIf { actions.canFavorite }
            PlayerLeaf.Previous.shellControl -> PlayerLeaf.Previous.takeIf { actions.canPrevious }
            PlayerLeaf.Play.shellControl -> PlayerLeaf.Play.takeIf { actions.canToggle }
            PlayerLeaf.Next.shellControl -> PlayerLeaf.Next.takeIf { actions.canNext }
            else -> null
        } ?: return Modifier
    val component = remember(layout, leaf) { layout.nativePlayerLeaf(leaf) } ?: return Modifier
    return Modifier.selectExperienceComponent(
        R.string.experience_player_select_component,
        { onSelect(component) },
        focusKey = "player:${component.id}",
        hasControlFocus = true,
    )
}

@Composable
private fun PlayerTrackHeader(
    song: Song,
    actions: PlayerActions,
    artworkProgress: State<Float>?,
    thumbnail: Modifier?,
    types: List<String>,
    favoriteModifier: Modifier,
) {
    val motion = LocalAmiMotion.current
    Row(
        Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 5.dp),
        horizontalArrangement = if (thumbnail == null) Arrangement.End else Arrangement.Start,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (thumbnail != null) {
            Box(thumbnail)
            if ("player_title" in types) Spacer(Modifier.width(12.dp)) else Spacer(Modifier.weight(1f))
        }
        types.forEach { type ->
            key(type) {
                when (type) {
                    "player_title" -> {
                        AnimatedContent(
                            song.title to song.artist,
                            Modifier.weight(1f).graphicsLayer {
                                translationX = -60.dp.toPx() * (1f - (artworkProgress?.value ?: 1f))
                            },
                            transitionSpec = { motion.track() },
                            label = "player-track",
                        ) { track ->
                            ExpandableTrackHeading(song.id, track.first, track.second)
                        }
                    }

                    "player_favorite" -> {
                        PlayerFavorite(song, actions, favoriteModifier)
                    }
                }
            }
        }
    }
}

@Composable
private fun PlayerTools(
    types: List<String>,
    song: Song,
    showLyrics: Boolean,
    artworkScene: Boolean,
    translating: Boolean,
    translated: Boolean,
    showTranslation: Boolean,
    onTranslation: () -> Unit,
    onChooseTranslation: (Boolean) -> Unit,
    onLyrics: (() -> Unit)?,
) {
    Box(Modifier.fillMaxWidth().padding(vertical = 4.dp), contentAlignment = Alignment.Center) {
        GlassSurface(shape = CircleShape) {
            Row(
                Modifier.padding(horizontal = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                types.forEach { type ->
                    key(type) {
                        when (type) {
                            "player_lyrics_toggle" -> {
                                if (onLyrics != null) {
                                    val label =
                                        when {
                                            !artworkScene -> R.string.experience_player_show_lyrics
                                            showLyrics -> R.string.player_switch_cover
                                            else -> R.string.player_switch_lyrics
                                        }
                                    ActionIcon(
                                        if (showLyrics) Icons.Rounded.Album else Icons.Rounded.Lyrics,
                                        stringResource(label),
                                        onLyrics,
                                        tint = Color.White.copy(alpha = .65f),
                                        glass = false,
                                    )
                                }
                            }

                            "player_translation" -> {
                                TranslationControl(song, translating, translated, showTranslation, onTranslation, onChooseTranslation)
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PlayerTransport(
    playback: PlaybackState,
    actions: PlayerActions,
    width: Dp,
    playButtonModifier: Modifier,
    types: List<String>,
    selection: @Composable (String) -> Modifier,
) {
    val compact = width < 300.dp
    val skipSize = if (compact) 48.dp else 56.dp
    val playSize = if (compact) 72.dp else 80.dp
    val buttonWidth =
        types.fold(0.dp) { total, type ->
            total +
                when (type) {
                    "player_previous", "player_next" -> skipSize
                    "player_play" -> playSize
                    else -> 48.dp
                }
        }
    val fullRow = types.size == PlayerTransportTypes.size
    val buttons: @Composable () -> Unit = {
        types.forEach { type ->
            key(type) {
                val modifier = if (type == "player_play") playButtonModifier else Modifier
                PlayerTransportControl(type, playback, actions, skipSize, playSize, modifier.then(selection(type)))
            }
        }
    }
    val modifier = Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 4.dp).testTag("player-transport")
    val gap = if (fullRow) 0.dp else 8.dp
    if (width < buttonWidth + gap * (types.size - 1)) {
        FlowRow(
            modifier,
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(4.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) { buttons() }
    } else {
        val arrangement = if (fullRow) Arrangement.SpaceBetween else Arrangement.spacedBy(gap, Alignment.CenterHorizontally)
        Row(modifier, horizontalArrangement = arrangement, verticalAlignment = Alignment.CenterVertically) { buttons() }
    }
}

@Composable
internal fun PlayerModeControl(
    external: Boolean,
    mode: PlayMode,
    onMode: (PlayMode) -> Unit,
    modifier: Modifier = Modifier,
) {
    var menu by remember { mutableStateOf(false) }
    if (external) {
        Spacer(Modifier.size(48.dp))
    } else {
        Box {
            GlassDropdownMenu(
                menu,
                { menu = false },
                kind = GlassMenuKind.Select,
                onReopen = { menu = true },
                trigger = {
                    TransportButton(mode.icon(), stringResource(R.string.player_mode, mode.label), { menu = true }, modifier, tint = Color.White.copy(alpha = .65f))
                },
            ) {
                PlayMode.entries.forEach { option ->
                    DropdownMenuItem(
                        text = { Text(option.label) },
                        leadingIcon = { Icon(option.icon(), null) },
                        trailingIcon = { if (mode == option) Icon(Icons.Rounded.Check, stringResource(R.string.player_current_mode)) },
                        onClick = {
                            menu = false
                            onMode(option)
                        },
                    )
                }
            }
        }
    }
}

@Composable
internal fun TranslationControl(
    song: Song,
    translating: Boolean,
    translated: Boolean,
    showTranslation: Boolean,
    onTranslation: () -> Unit,
    onChooseTranslation: (Boolean) -> Unit,
    onSelectComponent: (() -> Unit)? = null,
) {
    var menu by remember(song.id) { mutableStateOf(false) }
    Box {
        GlassDropdownMenu(
            menu,
            { menu = false },
            kind = GlassMenuKind.Select,
            onReopen = { menu = true },
            trigger = {
                ActionIcon(
                    Icons.Rounded.Translate,
                    if (translated) {
                        if (showTranslation) stringResource(R.string.player_hide_translation) else stringResource(R.string.player_show_translation)
                    } else {
                        stringResource(R.string.player_translate)
                    },
                    { if (!translating) onTranslation() },
                    enabled = song.lyrics.isNotBlank(),
                    tint = Color.White.copy(alpha = if (translating || (translated && !showTranslation)) .35f else .65f),
                    glass = false,
                    onLongClick = { menu = true },
                    onLongClickLabel = stringResource(R.string.player_translation_sources),
                )
            },
        ) {
            DropdownMenuItem(text = { Text(stringResource(R.string.player_translation_ai)) }, onClick = {
                menu = false
                onChooseTranslation(false)
            }, enabled = !translating, leadingIcon = { Icon(Icons.Rounded.AutoAwesome, null) })
            DropdownMenuItem(text = { Text(stringResource(R.string.player_translation_netease)) }, onClick = {
                menu = false
                onChooseTranslation(true)
            }, leadingIcon = { Icon(Icons.Rounded.LibraryMusic, null) })
            if (onSelectComponent != null) {
                DropdownMenuItem(text = { Text(stringResource(R.string.experience_player_select_component)) }, onClick = {
                    menu = false
                    onSelectComponent()
                })
            }
        }
    }
}

private fun PlayMode.icon(): ImageVector =
    when (this) {
        PlayMode.Loop -> Icons.Rounded.Repeat
        PlayMode.One -> Icons.Rounded.RepeatOne
        PlayMode.Shuffle -> Icons.Rounded.Shuffle
    }

/** A single solid primary button; the four supporting controls have no individual frames. */
@Composable internal fun TransportButton(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    primary: Boolean = false,
    size: Dp = 48.dp,
    iconSize: Dp = 24.dp,
    tint: Color = Color.White,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val motion = LocalAmiMotion.current
    val scale = animateFloatAsState(if (motion.enabled && pressed) .92f else 1f, motion.springSpec(.75f, 600f, 1000f), label = "transport-press")
    val surface =
        if (primary) {
            Modifier
                .shadow(14.dp, CircleShape, ambientColor = Color.Black.copy(alpha = .14f), spotColor = Color.Black.copy(alpha = .20f))
                .background(Color.White.copy(alpha = if (enabled) .94f else .30f), CircleShape)
        } else {
            Modifier
        }
    IconButton(
        onClick,
        modifier
            .size(size)
            .graphicsLayer {
                scaleX = scale.value
                scaleY = scale.value
            }.then(surface),
        enabled = enabled,
        interactionSource = interaction,
    ) {
        AnimatedContent(icon to label, transitionSpec = { motion.iconSwap(.85f) }, label = "transport-icon") { target ->
            Icon(
                target.first,
                target.second,
                Modifier.size(iconSize),
                tint = (if (primary) Color(0xFF202431) else tint).copy(alpha = if (enabled) (if (primary) 1f else tint.alpha) else .28f),
            )
        }
    }
}

private data class SeekPreview(
    val serial: Int,
    val position: Long,
)

/** Frame-clock reads stop here: artwork, buttons and the library never observe each tick. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PlayerTimeline(
    songId: String,
    duration: Long,
    buffering: Boolean,
    position: () -> Long,
    onSeek: (Long) -> Unit,
    modifier: Modifier = Modifier,
    seekEnabled: Boolean = true,
) {
    var seeking by remember(songId) { mutableStateOf<Float?>(null) }
    val interaction = remember { MutableInteractionSource() }
    val dragged by interaction.collectIsDraggedAsState()
    val focused by interaction.collectIsFocusedAsState()
    var pressed by remember(songId) { mutableStateOf(false) }
    val motion = LocalAmiMotion.current
    val pressure = animateFloatAsState(if (motion.enabled && (dragged || pressed)) 1f else 0f, motion.springSpec(.82f, 560f, 890f), label = "seek-lens")
    val rail = rememberLayerBackdrop()
    val lensBackdrop = rememberGlassBackdropOver(LocalGlassBackdrop.current, rail)
    val end = duration.coerceAtLeast(1).toFloat()
    val displayed = (seeking ?: position().toFloat()).coerceIn(0f, end)
    val enabled = duration > 0 && seekEnabled
    val thumbWidth = 40.dp
    Column {
        Slider(
            value = displayed,
            onValueChange = { seeking = it },
            onValueChangeFinished = {
                seeking?.toLong()?.let(onSeek)
                seeking = null
            },
            valueRange = 0f..end,
            enabled = enabled,
            interactionSource = interaction,
            thumb = {
                Box(Modifier.size(thumbWidth, 48.dp), contentAlignment = Alignment.Center) {
                    val amount = pressure.value.coerceIn(0f, 1f)
                    // The distance from a damped follower grows with drag speed and decays
                    // when the finger pauses. Only the lens changes shape, never the input.
                    val stretch =
                        if (dragged && motion.enabled) {
                            val fraction = displayed / end
                            val follower by animateFloatAsState(fraction, motion.springSpec(1f, 600f, 900f), label = "seek-motion")
                            1f + (abs(fraction - follower) * 3f).coerceAtMost(.18f)
                        } else {
                            1f
                        }
                    CompositionLocalProvider(LocalInsideGlass provides false) {
                        Box(
                            Modifier
                                .requiredSize((16.dp + 24.dp * amount) * stretch, (13.dp + 13.dp * amount) / stretch)
                                .liquidGlass(CircleShape, backdrop = lensBackdrop, lensMotion = { pressure.value.coerceIn(0f, 1f) })
                                .background(Color.White.copy(alpha = if (enabled) .82f * (1f - amount) else .28f), CircleShape)
                                .then(if (focused) Modifier.border(2.dp, Color.White, CircleShape) else Modifier)
                                .testTag("playback-seek-lens"),
                        )
                    }
                }
            },
            track = {
                // Capture the complete uninterrupted rail. Slider places the thumb above it.
                Box(Modifier.fillMaxWidth().height(48.dp).layerBackdrop(rail), contentAlignment = Alignment.CenterStart) {
                    val track = Modifier.fillMaxWidth().height(4.dp).clip(CircleShape)
                    Box(track.background(Color.White.copy(alpha = if (enabled) .24f else .12f))) {
                        Box(Modifier.fillMaxWidth(displayed / end).fillMaxHeight().background(Color(0xFF81BDFF).copy(alpha = if (enabled) 1f else .38f)))
                    }
                }
            },
            modifier =
                modifier.fillMaxWidth().height(48.dp).testTag("playback-seek").pointerInput(songId, enabled) {
                    if (!enabled) return@pointerInput
                    // Material 3 emits a drag interaction only after slop. Observe the initial
                    // contact without consuming it, so holding a stationary thumb opens it too.
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        pressed = true
                        try {
                            do {
                                val event = awaitPointerEvent(PointerEventPass.Initial)
                            } while (event.changes.any { it.id == down.id && it.pressed })
                        } finally {
                            pressed = false
                        }
                    }
                },
        )
        val labelColor = lerp(MaterialTheme.colorScheme.onSurfaceVariant, MaterialTheme.colorScheme.onSurface, .8f)
        Row(Modifier.fillMaxWidth()) {
            Text(durationLabel(displayed.toLong()), fontSize = 11.sp, color = labelColor)
            Spacer(Modifier.weight(1f))
            if (buffering) {
                Text(stringResource(R.string.player_buffering), fontSize = 10.sp, color = labelColor)
                Spacer(Modifier.weight(1f))
            }
            Text(durationLabel(duration), fontSize = 11.sp, color = labelColor)
        }
    }
}
