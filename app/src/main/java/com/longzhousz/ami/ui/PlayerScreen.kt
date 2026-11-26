package com.longzhousz.ami.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.longzhousz.ami.AmiViewModel
import com.longzhousz.ami.R
import com.longzhousz.ami.core.LyricLine
import com.longzhousz.ami.core.Lyrics
import com.longzhousz.ami.core.Song
import com.longzhousz.ami.core.durationLabel
import com.longzhousz.ami.core.experience.ExperienceComponent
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

@Composable internal fun PlayerScreen(
    song: Song,
    model: AmiViewModel,
    onClose: () -> Unit,
    onQueue: () -> Unit,
    onLyricFile: () -> Unit,
    dragHandle: Modifier = Modifier,
    lyricsPage: MutableState<Boolean> = rememberSaveable(song.id) { mutableStateOf(false) },
    experienceComponents: List<ExperienceComponent>? = null,
    onExperienceAction: (ExperienceComponent) -> Unit = {},
    experienceEntrySpace: Boolean = false,
    onSelectComponent: ((ExperienceComponent) -> Unit)? = null,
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
    val clock = rememberPlaybackClock(model.player, playback)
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
        audioQuality = if (song.isCloudSong()) qualities[song.id]?.label ?: stringResource(R.string.player_quality_unknown) else song.format.ifBlank { stringResource(R.string.player_quality_unknown) },
        lyricsPage = lyricsPage,
        experienceComponents = experienceComponents,
        onExperienceAction = onExperienceAction,
        experienceEntrySpace = experienceEntrySpace,
        onSelectComponent = onSelectComponent,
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
    audioQuality: String = stringResource(R.string.player_quality_unavailable),
    lyricsPage: MutableState<Boolean> = rememberSaveable(song.id) { mutableStateOf(false) },
    experienceComponents: List<ExperienceComponent>? = null,
    onExperienceAction: (ExperienceComponent) -> Unit = {},
    experienceEntrySpace: Boolean = false,
    onSelectComponent: ((ExperienceComponent) -> Unit)? = null,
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
    MaterialTheme(colorScheme = PlayerColors) {
        GlassBackdropHost(Modifier.fillMaxSize().testTag("full-player"), background = { PlayerBackdrop(song.cover, dark = true) }) {
            val header: @Composable () -> Unit = {
                PlayerHeader(song, actions, audioQuality, !translation.isNullOrEmpty(), translating, dragHandle, experienceEntrySpace)
            }
            val lyrics: @Composable () -> Unit = {
                PlayerLyrics(
                    PlayerStage(song, translation.takeIf { showTranslation }, preparedLines, lyricsReady),
                    displayedPosition,
                    seek,
                    actions.canSeek,
                    seekSerial,
                )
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
                    onTranslation = { if (translation != null) showTranslation = !showTranslation else actions.neteaseTranslation() },
                    onChooseTranslation = { netease ->
                        showTranslation = true
                        if (!lyricsMode) onLyrics?.invoke()
                        if (netease) actions.neteaseTranslation() else actions.translate()
                    },
                    onLyrics = onLyrics,
                    position = displayedPosition,
                    modifier = Modifier.fillMaxWidth(),
                    playButtonModifier = playButtonModifier,
                )
            }
            if (experienceComponents == null) {
                PlayerArtworkScene(song, lyricsPage, header, lyrics) { lyricsMode, progress, thumbnail, toggle ->
                    controls(lyricsMode, progress, thumbnail, toggle, Modifier)
                }
            } else {
                ExperiencePlayerLayout(experienceComponents, song, duration, onExperienceAction, header, lyrics, onSelectComponent) { showLyrics, playButtonModifier ->
                    controls(false, null, null, showLyrics, playButtonModifier)
                }
            }
        }
    }
}

@Composable private fun PlayerHeader(
    song: Song,
    actions: PlayerActions,
    audioQuality: String,
    translated: Boolean,
    translating: Boolean,
    dragHandle: Modifier,
    experienceEntrySpace: Boolean,
) {
    var lyricMenu by remember(song.id) { mutableStateOf(false) }
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .testTag("player-header")
            .then(dragHandle)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ActionIcon(Icons.Rounded.KeyboardArrowDown, stringResource(R.string.player_collapse), actions.close)
        Spacer(Modifier.weight(1f))
        actions.settings?.let { ActionIcon(Icons.Rounded.Tune, stringResource(R.string.common_settings), it, tint = Color.White.copy(alpha = .7f)) }
        Box {
            ActionIcon(Icons.Rounded.MoreHoriz, stringResource(R.string.player_lyrics_options), { lyricMenu = true }, tint = Color.White.copy(alpha = .7f))
            GlassDropdownMenu(lyricMenu, { lyricMenu = false }) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.player_quality, audioQuality)) },
                    onClick = {},
                    enabled = false,
                    leadingIcon = { Icon(Icons.Rounded.HighQuality, null) },
                    colors =
                        MenuDefaults.itemColors(
                            disabledTextColor = MaterialTheme.colorScheme.onSurface,
                            disabledLeadingIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        ),
                )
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
        if (experienceEntrySpace) Spacer(Modifier.width(52.dp))
    }
}

@Composable private fun PlayerLyrics(
    stage: PlayerStage,
    position: () -> Long,
    onSeek: (Long) -> Unit,
    canSeek: Boolean,
    seekSerial: Int,
) {
    val latestSongId by rememberUpdatedState(stage.song.id)
    val latestPosition by rememberUpdatedState(position)
    val latestSeek by rememberUpdatedState(onSeek)
    val latestCanSeek by rememberUpdatedState(canSeek)
    AnimatedContent(
        stage,
        Modifier.fillMaxSize(),
        contentKey = { it.song.id },
        transitionSpec = { AmiMotion.track() },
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

@OptIn(ExperimentalMaterial3Api::class)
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
) {
    BoxWithConstraints(modifier) {
        val horizontal = if (maxWidth < 360.dp) 16.dp else 28.dp
        val contentWidth = maxWidth - horizontal * 2
        Column(Modifier.fillMaxWidth().padding(horizontal = horizontal).padding(bottom = 6.dp)) {
            Row(Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                if (thumbnail != null) {
                    Box(thumbnail)
                    Spacer(Modifier.width(12.dp))
                }
                AnimatedContent(
                    song.title to song.artist,
                    Modifier.weight(1f).graphicsLayer {
                        translationX = -60.dp.toPx() * (1f - (artworkProgress?.value ?: 1f))
                    },
                    transitionSpec = { AmiMotion.track() },
                    label = "player-track",
                ) { track ->
                    ExpandableTrackHeading(song.id, track.first, track.second)
                }
                if (!actions.external) {
                    ActionIcon(
                        if (song.favorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                        if (song.favorite) stringResource(R.string.player_unlike) else stringResource(R.string.player_like),
                        actions.favorite,
                        tint = if (song.favorite) FavoriteRed else Color.White.copy(alpha = .55f),
                        enabled = actions.canFavorite,
                        glass = false,
                    )
                }
            }
            PlayerTimeline(song.id, duration, playback.buffering, position, actions.seek, actions.canSeek)
            PlayerTransport(playback, actions, compact = contentWidth < 300.dp, wrap = artworkProgress == null && contentWidth < 264.dp, playButtonModifier = playButtonModifier)
            Row(
                Modifier.fillMaxWidth().padding(top = 2.dp, bottom = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(32.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (onLyrics != null) {
                    val label =
                        when {
                            artworkProgress == null -> R.string.experience_player_show_lyrics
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
                TranslationControl(song, translating, translated, showTranslation, onTranslation, onChooseTranslation)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PlayerTransport(
    playback: PlaybackState,
    actions: PlayerActions,
    compact: Boolean,
    wrap: Boolean,
    playButtonModifier: Modifier,
) {
    val buttons: @Composable () -> Unit = {
        PlayerModeControl(actions.external, PlayMode.from(playback.shuffle, playback.repeat), actions.mode)
        TransportButton(
            Icons.Rounded.SkipPrevious,
            stringResource(R.string.player_previous),
            actions.previous,
            enabled = actions.canPrevious,
            size = if (compact) 48.dp else 56.dp,
            iconSize = 34.dp,
        )
        TransportButton(
            if (playback.playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
            if (playback.playing) stringResource(R.string.player_pause) else stringResource(R.string.player_play),
            actions.toggle,
            modifier = playButtonModifier,
            enabled = actions.canToggle,
            primary = true,
            size = if (compact) 72.dp else 80.dp,
            iconSize = 40.dp,
        )
        TransportButton(
            Icons.Rounded.SkipNext,
            stringResource(R.string.player_next),
            actions.next,
            enabled = actions.canNext,
            size = if (compact) 48.dp else 56.dp,
            iconSize = 34.dp,
        )
        TransportButton(
            if (actions.external) Icons.Rounded.OpenInNew else Icons.Rounded.QueueMusic,
            if (actions.external) stringResource(R.string.player_open_netease) else stringResource(R.string.player_queue),
            actions.queue,
            tint = Color.White.copy(alpha = .65f),
        )
    }
    val modifier = Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 10.dp).testTag("player-transport")
    if (wrap) {
        FlowRow(
            modifier,
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(4.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) { buttons() }
    } else {
        Row(modifier, horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) { buttons() }
    }
}

@Composable
private fun PlayerModeControl(
    external: Boolean,
    mode: PlayMode,
    onMode: (PlayMode) -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    if (external) {
        Spacer(Modifier.size(48.dp))
    } else {
        Box {
            TransportButton(mode.icon(), stringResource(R.string.player_mode, mode.label), { menu = true }, tint = Color.White.copy(alpha = .65f))
            GlassDropdownMenu(menu, { menu = false }) {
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
private fun TranslationControl(
    song: Song,
    translating: Boolean,
    translated: Boolean,
    showTranslation: Boolean,
    onTranslation: () -> Unit,
    onChooseTranslation: (Boolean) -> Unit,
) {
    var menu by remember(song.id) { mutableStateOf(false) }
    Box {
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
        GlassDropdownMenu(menu, { menu = false }) {
            DropdownMenuItem(text = { Text(stringResource(R.string.player_translation_ai)) }, onClick = {
                menu = false
                onChooseTranslation(false)
            }, enabled = !translating, leadingIcon = { Icon(Icons.Rounded.AutoAwesome, null) })
            DropdownMenuItem(text = { Text(stringResource(R.string.player_translation_netease)) }, onClick = {
                menu = false
                onChooseTranslation(true)
            }, leadingIcon = { Icon(Icons.Rounded.LibraryMusic, null) })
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
@Composable private fun TransportButton(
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
    val scale = animateFloatAsState(if (pressed) .92f else 1f, spring(dampingRatio = .75f, stiffness = 600f), label = "transport-press")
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
        AnimatedContent(icon to label, transitionSpec = {
            (fadeIn(tween(140)) + scaleIn(tween(180), initialScale = .85f)) togetherWith
                (fadeOut(tween(100)) + scaleOut(tween(140), targetScale = .85f))
        }, label = "transport-icon") { target ->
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
private fun PlayerTimeline(
    songId: String,
    duration: Long,
    buffering: Boolean,
    position: () -> Long,
    onSeek: (Long) -> Unit,
    seekEnabled: Boolean = true,
) {
    var seeking by remember(songId) { mutableStateOf<Float?>(null) }
    val interaction = remember { MutableInteractionSource() }
    val dragged by interaction.collectIsDraggedAsState()
    val pressed by interaction.collectIsPressedAsState()
    val thumbSize by animateDpAsState(if (dragged || pressed) 13.dp else 6.dp, spring(dampingRatio = .9f, stiffness = 500f), label = "seek-thumb")
    val trackSize by animateDpAsState(if (dragged || pressed) 5.dp else 3.dp, spring(dampingRatio = .9f, stiffness = 500f), label = "seek-track")
    val displayed = (seeking ?: position().toFloat()).coerceIn(0f, duration.coerceAtLeast(1).toFloat())
    val colors = SliderDefaults.colors(thumbColor = Color.White, activeTrackColor = Color.White.copy(alpha = .8f), inactiveTrackColor = Color.White.copy(alpha = .15f))
    Column {
        Slider(
            value = displayed,
            onValueChange = { seeking = it },
            onValueChangeFinished = {
                seeking?.toLong()?.let(onSeek)
                seeking = null
            },
            valueRange = 0f..duration.coerceAtLeast(1).toFloat(),
            enabled = duration > 0 && seekEnabled,
            colors = colors,
            interactionSource = interaction,
            thumb = {
                Box(Modifier.width(16.dp).fillMaxHeight(), contentAlignment = Alignment.Center) {
                    Box(Modifier.size(thumbSize).background(Color.White.copy(alpha = if (duration > 0) 1f else .3f), CircleShape))
                }
            },
            track = {
                SliderDefaults.Track(
                    it,
                    Modifier.height(trackSize),
                    enabled = duration > 0 && seekEnabled,
                    colors = colors,
                    drawStopIndicator = null,
                    thumbTrackGapSize = 0.dp,
                    trackInsideCornerSize = 0.dp,
                )
            },
            modifier = Modifier.fillMaxWidth().height(40.dp).testTag("playback-seek"),
        )
        Row(Modifier.fillMaxWidth()) {
            Text(durationLabel(displayed.toLong()), fontSize = 11.sp, color = Color.White.copy(alpha = .45f))
            Spacer(Modifier.weight(1f))
            if (buffering) {
                Text(stringResource(R.string.player_buffering), fontSize = 10.sp, color = Color.White.copy(alpha = .4f))
                Spacer(Modifier.weight(1f))
            }
            Text(durationLabel(duration), fontSize = 11.sp, color = Color.White.copy(alpha = .45f))
        }
    }
}
