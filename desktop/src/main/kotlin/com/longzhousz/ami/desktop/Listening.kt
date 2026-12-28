package com.longzhousz.ami.desktop

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import com.longzhousz.ami.core.ListeningPeriod
import com.longzhousz.ami.core.ListeningScale
import com.longzhousz.ami.core.Song
import com.longzhousz.ami.core.listeningTimeLabel
import java.time.LocalDate
import kotlin.math.roundToInt

private val periods = ListeningScale.entries.map { it.label } + desktopText("report.all")
private val rankings = listOf(desktopText("nav.songs"), desktopText("nav.artists"))

@Composable
internal fun Listening(model: DesktopModel) {
    val period = model.period
    val report = model.report?.takeIf { it.period == period }
    var artists by rememberSaveable { mutableStateOf(false) }
    SettingsSurface(model) {
        ScrollBody(gap = 12) {
            item {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Symbol(Icons.AutoMirrored.Rounded.ArrowBack, desktopText("nav.back"), floating = true) { model.back() }
                    Text(Page.Stats.title, Modifier.weight(1f).padding(horizontal = 16.dp).semantics { heading() }, style = MaterialTheme.typography.h6)
                    SlidingTabs(periods, period?.scale?.ordinal ?: periods.lastIndex) { index ->
                        model.selectPeriod(ListeningScale.entries.getOrNull(index)?.let { ListeningPeriod(it, period?.anchor ?: LocalDate.now()) })
                    }
                }
            }
            if (period != null) item { DateRange(period, model.report?.firstDay, model::selectPeriod) }
            when {
                model.reportError -> {
                    item {
                        Section(desktopText("report.error"), Icons.Rounded.History) {
                            Action(desktopText("report.retry"), Icons.Rounded.Refresh, onClick = model::updateStats)
                        }
                    }
                }

                report == null -> {
                    item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
                }

                else -> {
                    item { ListeningSummary(report, model.data.favorites) }
                    if (report.hours.any { it > 0 }) item { Hours(report.hours) }
                    localRanks(model, report, artists) { artists = it }
                }
            }
        }
    }
}

@Composable
private fun DateRange(
    period: ListeningPeriod,
    firstDay: LocalDate?,
    select: (ListeningPeriod) -> Unit,
) {
    val today = LocalDate.now()
    val current = period.end > today
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = { select(period.move(-1)) }, enabled = firstDay != null && period.start > firstDay) {
            Icon(Icons.Rounded.ChevronLeft, desktopText("report.previous").format(period.scale.label))
        }
        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
            Text(
                period.label,
                modifier =
                    Modifier
                        .clip(CircleShape)
                        .clickable(
                            enabled = !current,
                            onClickLabel = desktopText("report.today").format(period.scale.label),
                            onClick = { select(period.copy(anchor = today)) },
                        ).padding(horizontal = 16.dp, vertical = 12.dp),
                style = MaterialTheme.typography.subtitle1,
            )
        }
        IconButton(
            onClick = { select(period.copy(anchor = period.move(1).anchor.coerceAtMost(today))) },
            enabled = !current,
        ) { Icon(Icons.Rounded.ChevronRight, desktopText("report.next").format(period.scale.label)) }
    }
}

private fun LazyListScope.localRanks(
    model: DesktopModel,
    report: ListeningWindow,
    artists: Boolean,
    toggle: (Boolean) -> Unit,
) {
    val tracks = report.tracks
    if (tracks.isEmpty()) {
        item {
            Section(desktopText("report.top"), Icons.Rounded.Headphones) {
                Hint(desktopText(if (report.total == 0L) "report.empty" else "report.noMatches"))
                Action(desktopText("report.open"), Icons.Rounded.LibraryMusic, true) { model.navigate(Page.Library) }
            }
        }
        return
    }
    item {
        Row(Modifier.padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Icon(Icons.Rounded.Headphones, null)
            Text(desktopText("report.top"), Modifier.weight(1f), style = MaterialTheme.typography.subtitle1)
            SlidingTabs(rankings, if (artists) 1 else 0) { toggle(it == 1) }
        }
    }
    if (artists) {
        itemsIndexed(report.artists) { index, (songs, millis) ->
            val first = songs.first()
            RankRow(index, first, first.artist, desktopText("report.credit").format(songs.size, first.title), millis, report.artists.first().second) {
                model.player.play(songs, 0)
            }
        }
    } else {
        itemsIndexed(tracks.take(30)) { index, song ->
            RankRow(index, song, song.title, song.artist, report.totals.getValue(song.id), report.totals.getValue(tracks.first().id)) {
                model.player.play(tracks, index)
            }
        }
    }
}

@Composable
private fun ListeningSummary(
    report: ListeningWindow,
    favorites: Set<String>,
) {
    val liked = remember(report, favorites) { favorites.sumOf { report.totals[it] ?: 0L } }
    val groups =
        listOf(
            Triple(desktopText("report.favorites"), liked, accent),
            Triple(desktopText("report.local"), report.local - liked, if (LocalTones.current.dark) gray(166) else gray(98)),
            Triple(desktopText("report.other"), report.total - report.local, if (LocalTones.current.dark) gray(98) else gray(168)),
        )
    Column(Modifier.fillMaxWidth().floatingGlass(28.dp, GlassFinish.Card).padding(22.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(18.dp)) {
            val favorite = report.tracks.firstOrNull()
            if (favorite != null) Artwork(favorite, Modifier.size(108.dp), 0.dp)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Hint(desktopText(if (report.period == null) "report.range" else "report.total"))
                Text(listeningTimeLabel(report.total), style = MaterialTheme.typography.h4)
                if (favorite != null) Label(desktopText("report.most").format(favorite.title))
                Hint(desktopText("report.matched").format(report.totals.size, report.tracks.size))
            }
            TimeRing(report.total, liked, groups)
        }
        Divider(color = edge)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            groups.forEach { (name, elapsed, color) ->
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Box(Modifier.size(8.dp).background(color, CircleShape))
                        Hint(name)
                    }
                    Text(listeningTimeLabel(elapsed), style = MaterialTheme.typography.subtitle2)
                }
            }
        }
    }
}

@Composable
private fun TimeRing(
    total: Long,
    liked: Long,
    groups: List<Triple<String, Long, Color>>,
) {
    Box(Modifier.size(100.dp), contentAlignment = Alignment.Center) {
        val base = edge
        Canvas(Modifier.fillMaxSize().padding(6.dp)) {
            val ring = Stroke(9.dp.toPx())
            drawCircle(base, style = ring)
            if (total == 0L) return@Canvas
            var start = -90f
            val separate = groups.count { it.second > 0L } > 1
            for ((_, ms, color) in groups) {
                val sweep = ms.toFloat() / total * 360f
                val gap = if (separate) minOf(2.5f, sweep / 4f) else 0f
                drawArc(color, start + gap / 2, sweep - gap, false, style = ring)
                start += sweep
            }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(Icons.Rounded.Favorite, desktopText("report.favorites"), Modifier.size(19.dp), accent)
            Label(if (total > 0) (liked.toDouble() / total * 100).roundToInt().toString() + "%" else "—", bold = true)
        }
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun Hours(hours: List<Long>) {
    val peak = hours.indices.maxBy { hours[it] }
    val maximum = hours[peak].coerceAtLeast(1L).toFloat()
    val source = remember { MutableInteractionSource() }
    var pointer by remember(hours) { mutableStateOf<Int?>(null) }
    var keyboard by remember(hours) { mutableStateOf<Int?>(null) }
    val inspect: AwaitPointerEventScope.(PointerEvent) -> Unit = { event ->
        val position = event.changes.first().position
        pointer = (position.x * hours.size / size.width).toInt().coerceIn(hours.indices)
    }
    val selected = pointer ?: keyboard
    val current = selected ?: peak
    val time = listeningTimeLabel(hours[current])
    val title = desktopText("report.hours")
    val caption =
        if (selected == null) {
            desktopText("report.peak").format(peak, time)
        } else {
            desktopText("report.hour").format(current, current + 1, time)
        }
    Section(title, Icons.Rounded.Schedule) {
        Hint(caption)
        val bar = accent
        val muted = edge
        Canvas(
            Modifier
                .fillMaxWidth()
                .height(74.dp)
                .semantics {
                    contentDescription = title
                    stateDescription = caption
                    progressBarRangeInfo = ProgressBarRangeInfo(current.toFloat(), 0f..23f, 22)
                    setProgress {
                        if (!it.isFinite()) return@setProgress false
                        pointer = null
                        keyboard = it.roundToInt().coerceIn(hours.indices)
                        true
                    }
                }.onPointerEvent(PointerEventType.Enter, onEvent = inspect)
                .onPointerEvent(PointerEventType.Move, onEvent = inspect)
                .onPointerEvent(PointerEventType.Exit) { pointer = null }
                .onFocusChanged { if (!it.isFocused) keyboard = null }
                .onKeyEvent { event ->
                    if (event.type != KeyEventType.KeyDown || event.isCtrlPressed) return@onKeyEvent false
                    keyboard =
                        when (event.key) {
                            Key.DirectionLeft -> (current - 1).coerceAtLeast(0)
                            Key.DirectionRight -> (current + 1).coerceAtMost(hours.lastIndex)
                            Key.MoveHome -> 0
                            Key.MoveEnd -> hours.lastIndex
                            else -> return@onKeyEvent false
                        }
                    pointer = null
                    true
                }.focusRing(source, MaterialTheme.shapes.small)
                .focusable(interactionSource = source),
        ) {
            val step = size.width / hours.size
            val width = step * .62f
            hours.forEachIndexed { index, ms ->
                val h = maxOf(3.dp.toPx(), size.height * (ms / maximum))
                drawRoundRect(
                    when {
                        index == selected -> bar
                        ms == 0L -> muted
                        selected != null -> bar.copy(.40f)
                        else -> bar
                    },
                    Offset((index + .5f) * step - width / 2, size.height - h),
                    Size(width, h),
                    CornerRadius(minOf(h, width) / 2),
                )
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            for (hour in 0..24 step 6) Hint(hour.toString().padStart(2, '0') + ":00")
        }
    }
}

@Composable
private fun RankRow(
    index: Int,
    song: Song,
    title: String,
    subtitle: String,
    millis: Long,
    maximum: Long,
    play: () -> Unit,
) {
    val fraction by animateFloatAsState(millis.toFloat() / maximum.coerceAtLeast(1), tween(320))
    Row(
        Modifier
            .fillMaxWidth()
            .panelSurface()
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(onClickLabel = desktopText("report.play").format(title), onClick = play)
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Label((index + 1).toString().padStart(2, '0'), color = if (index < 3) accent else subtle, bold = true)
        Artwork(song, Modifier.size(48.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Label(title, bold = true)
            Label(subtitle, color = subtle)
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(3.dp)
                    .clip(CircleShape)
                    .background(edge),
            ) {
                Box(Modifier.fillMaxWidth(fraction).fillMaxHeight().background(accent))
            }
        }
        Label(listeningTimeLabel(millis), color = subtle)
        Icon(Icons.Rounded.PlayArrow, null, Modifier.size(24.dp), accent)
    }
}
