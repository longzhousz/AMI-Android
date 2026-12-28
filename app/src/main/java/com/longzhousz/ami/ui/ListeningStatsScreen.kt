package com.longzhousz.ami.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.longzhousz.ami.R
import com.longzhousz.ami.core.*
import com.longzhousz.ami.core.experience.ExperienceLayout
import com.longzhousz.ami.core.experience.ExperiencePage
import com.longzhousz.ami.core.experience.surfaceSlots
import com.longzhousz.ami.data.ListeningStatsStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ListeningStatsScreen(
    store: ListeningStatsStore,
    onBack: () -> Unit,
    initialScale: ListeningScale = ListeningScale.MONTH,
    onScaleChanged: (ListeningScale) -> Unit = {},
    layout: ExperienceLayout = ExperienceLayout(),
    bottomInset: Dp = 0.dp,
) {
    var scaleName by rememberSaveable { mutableStateOf(initialScale.name) }
    var anchor by rememberSaveable { mutableLongStateOf(LocalDate.now().toEpochDay()) }
    val scale = ListeningScale.valueOf(scaleName)
    val period = remember(scale, anchor) { ListeningPeriod(scale, LocalDate.ofEpochDay(anchor)) }
    val today = LocalDate.now()
    val list = rememberLazyListState()
    var refresh by remember { mutableIntStateOf(0) }
    var report by remember { mutableStateOf<ListeningReport?>(null) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var dialog by remember { mutableStateOf<String?>(null) }
    var dates by remember { mutableStateOf(false) }
    var detail by remember { mutableStateOf<Pair<String, String>?>(null) }
    val visible = report?.takeIf { it.period == period }

    fun selectDate(date: LocalDate) {
        if (date.toEpochDay() == anchor) return
        anchor = date.toEpochDay()
        list.requestScrollToItem(0)
    }

    fun movePeriod(amount: Long) {
        val first = minOf(report?.firstDay ?: today, today)
        selectDate(period.move(amount).anchor.coerceIn(first, today))
    }
    val seen = remember(period) { mutableSetOf<String>() }
    LaunchedEffect(period, refresh) {
        loading = true
        error = null
        try {
            val result = store.report(period)
            report = result
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            error = "聆听记录暂时无法读取"
        } finally {
            loading = false
        }
    }
    CompositionLocalProvider(SeenCharts provides seen) {
        ListeningReportList(
            visible = visible,
            scale = scale,
            list = list,
            loading = loading,
            error = error,
            onRefresh = { if (!loading) refresh++ },
            onDetail = { title, summary -> detail = title to summary },
            layout = layout,
            bottomInset = bottomInset,
        ) {
            ListeningToolbar(onBack) { dialog = it }
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                LibrarySegments(
                    ListeningScale.entries.map { it.label },
                    scale.ordinal,
                    ListeningScale.entries.map { "listening-${it.name}" },
                ) { index ->
                    val next = ListeningScale.entries[index]
                    if (next != scale) {
                        list.requestScrollToItem(0)
                        scaleName = next.name
                        onScaleChanged(next)
                    }
                }
            }
            ListeningPeriodToolbar(period, report?.firstDay, today, ::movePeriod) { dates = true }
        }
    }
    GlassDialogHost(dates) {
        ListeningDatePicker(period.anchor, report?.firstDay ?: today, today, { dates = false }, ::selectDate)
    }
    GlassDialogHost(dialog == "info") {
        GlassAlertDialog({ dialog = null }, title = { Text("关于我的聆听") }, text = {
            Text(
                "这里统计 AMI 开始记录以来的实际播放时间。暂停、缓冲和拖动进度不计时，倍速播放十分钟仍记十分钟。\n\n在线与缓存播放合并；有可靠标识的本地歌曲也会归到同一首。合作曲优先归首位署名艺人，旧曲目信息不足时保留原署名。艺人和专辑按可识别的名称或 ID 去重，听歌日均只计算有播放的日期。\n\n上期对比按已进入的日历天数计算，本期今日仍在累计；记录不足时不作对比。记录仅保存在本机，清缓存不会清除。异常退出可能遗漏最后约十秒。",
            )
        }, confirmButton = { TextButton({ dialog = null }) { Text("知道了") } })
    }
    GlassDialogHost(dialog == "clear") {
        ClearListeningDialog(store, onDismiss = { dialog = null }) {
            list.requestScrollToItem(0)
            anchor = today.toEpochDay()
            refresh++
            dialog = null
        }
    }
    GlassDialogHost(detail) { (title, body) ->
        GlassAlertDialog({ detail = null }, title = { Text(title) }, text = { Text(body) }, confirmButton = {
            TextButton({
                detail =
                    null
            }) { Text("关闭") }
        })
    }
}

@Composable
private fun ClearListeningDialog(
    store: ListeningStatsStore,
    onDismiss: () -> Unit,
    onCleared: () -> Unit,
) {
    var clearing by remember { mutableStateOf(false) }
    var clearError by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    GlassAlertDialog(
        { if (!clearing) onDismiss() },
        title = { Text("清除全部聆听记录？") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("周报、月报和年报将从下一次播放重新积累。歌曲、账号、缓存与译文会保留。")
                if (clearError) Text("聆听记录未能清除，请重试", Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = {
            GlassSlideToConfirm("滑动以清除记录", "正在清除…", pending = clearing, modifier = Modifier.testTag("clear-listening-records")) {
                if (clearing) return@GlassSlideToConfirm
                clearing = true
                clearError = false
                scope.launch {
                    try {
                        store.clear()
                        onCleared()
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        clearError = true
                    } finally {
                        clearing = false
                    }
                }
            }
        },
        dismissButton = { TextButton(onDismiss, enabled = !clearing) { Text("取消") } },
    )
}

private val SeenCharts = compositionLocalOf<MutableSet<String>> { mutableSetOf() }

@Composable
private fun ListeningPeriodToolbar(
    period: ListeningPeriod,
    firstDay: LocalDate?,
    today: LocalDate,
    onMove: (Long) -> Unit,
    onPickDate: () -> Unit,
) {
    val scale = period.scale
    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        ActionIcon(
            Icons.Rounded.ChevronLeft,
            "上一${scale.label}",
            { onMove(-1) },
            enabled = firstDay?.let { period.start > ListeningPeriod(scale, it).start } == true,
        )
        Column(
            Modifier
                .weight(1f)
                .heightIn(min = 48.dp)
                .clickable(role = Role.Button, onClickLabel = "选择日期", onClick = onPickDate)
                .padding(vertical = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Text(period.label, style = MaterialTheme.typography.titleMedium)
            if (today >= period.start &&
                today < period.end
            ) {
                Text("进行中", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        ActionIcon(Icons.Rounded.ChevronRight, "下一${scale.label}", { onMove(1) }, enabled = period.end <= today)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ListeningDatePicker(
    selectedDate: LocalDate,
    first: LocalDate,
    today: LocalDate,
    onDismiss: () -> Unit,
    onDate: (LocalDate) -> Unit,
) {
    val picker =
        rememberDatePickerState(
            initialSelectedDateMillis = selectedDate.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),
            yearRange = minOf(first.year, today.year)..today.year,
            selectableDates =
                object : SelectableDates {
                    override fun isSelectableDate(utcTimeMillis: Long): Boolean = Instant.ofEpochMilli(utcTimeMillis).atZone(ZoneOffset.UTC).toLocalDate() in first..today
                },
        )
    WindowGlassPanel(RoundedCornerShape(28.dp)) { panel ->
        DatePickerDialog(
            glassDialogDismiss(onDismiss),
            modifier = Modifier.glassDialogMotion().then(panel),
            colors = DatePickerDefaults.colors(containerColor = Color.Transparent),
            confirmButton = {
                TextButton({
                    picker.selectedDateMillis?.let { onDate(Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate()) }
                    onDismiss()
                }, enabled = picker.selectedDateMillis != null) { Text("查看") }
            },
            dismissButton = { TextButton(onDismiss) { Text("取消") } },
        ) {
            DatePicker(
                picker,
                title = { Text("选择日期", Modifier.padding(24.dp)) },
                headline = null,
                showModeToggle = false,
                colors = DatePickerDefaults.colors(containerColor = Color.Transparent),
            )
        }
    }
}

@Composable
private fun ListeningToolbar(
    onBack: () -> Unit,
    onDialog: (String) -> Unit,
) {
    val clearance = LocalAssistantClearance.current
    var menu by remember { mutableStateOf(false) }
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = clearance.topInset)
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
            .padding(start = clearance.start, end = clearance.end, top = 12.dp + clearance.rowOffset, bottom = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ActionIcon(Icons.AutoMirrored.Rounded.ArrowBack, "返回设置", onBack)
        Text("我的聆听", Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.headlineSmall)
        Box {
            GlassDropdownMenu(
                menu,
                { menu = false },
                kind = GlassMenuKind.Action,
                onReopen = { menu = true },
                trigger = {
                    ActionIcon(Icons.Rounded.MoreVert, "聆听选项", { menu = true })
                },
            ) {
                DropdownMenuItem({ Text("统计说明") }, {
                    menu = false
                    onDialog("info")
                })
                DropdownMenuItem({ Text("清除聆听记录") }, {
                    menu = false
                    onDialog("clear")
                })
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ListeningReportList(
    visible: ListeningReport?,
    scale: ListeningScale,
    list: LazyListState,
    loading: Boolean,
    error: String?,
    onRefresh: () -> Unit,
    onDetail: (String, String) -> Unit,
    layout: ExperienceLayout,
    bottomInset: Dp,
    header: @Composable ColumnScope.() -> Unit,
) {
    val slots = layout.surfaceSlots(ExperiencePage.LISTENING)
    // A short loading/error list must not clamp a restored position deep inside a report.
    val displayList = if (visible == null) rememberLazyListState() else list
    PullToRefreshBox(loading && visible != null, onRefresh, Modifier.fillMaxSize().testTag("listening-screen")) {
        LazyColumn(
            state = displayList,
            modifier = Modifier.fillMaxSize().testTag("listening-report"),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 28.dp + bottomInset),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item(key = "report-header") { Column(Modifier.fillMaxWidth(), content = header) }
            if (error != null) {
                item {
                    Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(error)
                        TextButton(onRefresh) { Text("重试") }
                    }
                }
            }
            if (visible == null && error == null) {
                item {
                    Box(Modifier.fillMaxWidth().heightIn(min = 120.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 3.dp)
                    }
                }
            } else if (visible != null) {
                if (visible.totalMillis == 0L) {
                    if (slots.any { it.type == "report_overview" }) item(key = "overview") { ListeningOverview(visible) }
                    item {
                        Column(Modifier.fillMaxWidth().padding(vertical = 28.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Icon(Icons.Rounded.GraphicEq, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(36.dp))
                            Text(if (visible.firstDay == null) "从下一首歌，开始积累" else "这段时间，还没有聆听记录", style = MaterialTheme.typography.titleLarge)
                            Text("以后在 AMI 听过的歌，会慢慢变成这里的日历、排行和音乐偏好。", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                } else {
                    slots.forEach { slot ->
                        item(key = "report-slot:${slot.id}") { ReportSlot(slot.type, visible, scale, onDetail) }
                    }
                }
                item(key = "footnote") {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (visible.incomplete) {
                            Text(
                                "部分聆听记录未能保存，图表可能不完整。",
                                color = MaterialTheme.colorScheme.error,
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        visible.firstDay?.let {
                            Text(
                                "从 ${it.year}.${it.monthValue}.${it.dayOfMonth} 开始记录",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Text("仅保存在此设备", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

@Composable
private fun ReportSlot(
    type: String,
    visible: ListeningReport,
    scale: ListeningScale,
    onDetail: (String, String) -> Unit,
) {
    when (type) {
        "report_overview" -> {
            ListeningOverview(visible)
        }

        "report_trend" -> {
            val peak = visible.peakDay
            val caption =
                if (peak != null) {
                    stringResource(R.string.listening_peak_day, peak.date.monthValue, peak.date.dayOfMonth, listeningTimeLabel(peak.millis))
                } else {
                    stringResource(R.string.listening_trend_caption)
                }
            ReportCard(Icons.Rounded.BarChart, "音乐的起伏", caption, visible, "trend") { progress ->
                val bars = remember(visible, scale) { reportBars(visible, scale) }
                ListeningBars(bars, progress)
            }
        }

        "report_calendar" -> {
            ReportCard(Icons.Rounded.CalendarMonth, "听过的日子", "颜色越深，音乐停留得越久", visible, "calendar") { ListeningCalendar(visible, it) }
        }

        "report_songs" -> {
            ReportCard(Icons.Rounded.MusicNote, "反复相伴的歌", "累计听得最久的十首", visible, "songs") { progress ->
                visible.topSongs.forEachIndexed { index, row ->
                    ListeningSongRank(row, index, visible.totalMillis, visible.topSongs.first().millis, progress) {
                        onDetail(row.title, "${row.subtitle}\n${listeningTimeLabel(row.millis)} · 本期 ${shareLabel(row.millis, visible.totalMillis)}")
                    }
                }
            }
        }

        "report_artists" -> {
            ReportCard(Icons.Rounded.Mic, "耳朵偏爱的声音", "歌手的聆听时长占比", visible, "artists") { progress ->
                ArtistDistribution(visible, progress)
            }
        }

        "report_albums" -> {
            ReportCard(Icons.Rounded.Album, "常驻的唱片", "陪伴时间最长的六张专辑", visible, "albums") { progress ->
                visible.albums.chunked(2).forEach { rows ->
                    Row(Modifier.fillMaxWidth().padding(bottom = 18.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        rows.forEach { row ->
                            Column(
                                Modifier.weight(1f).clickable {
                                    onDetail(
                                        row.title,
                                        "${row.subtitle}\n${listeningTimeLabel(
                                            row.millis,
                                        )} · 本期 ${shareLabel(row.millis, visible.totalMillis)}",
                                    )
                                },
                            ) {
                                Cover(row.cover, row.title, Modifier.fillMaxWidth().aspectRatio(1f), sleeveKey = row.key)
                                Text(
                                    row.title,
                                    Modifier.padding(top = 8.dp),
                                    style = MaterialTheme.typography.titleSmall,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    listeningTimeLabel(row.millis),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                RankLine(row.millis, visible.totalMillis, progress)
                            }
                        }
                        if (rows.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
            }
        }

        "report_hours" -> {
            val hour = visible.peakHour
            val caption =
                if (hour != null) {
                    stringResource(R.string.listening_peak_hour, hour, hour + 1, listeningTimeLabel(visible.peakHourMillis))
                } else {
                    stringResource(R.string.listening_hours_caption)
                }
            ReportCard(Icons.Rounded.Schedule, "音乐里的作息", caption, visible, "hours") { ListeningHours(visible.hours, it) }
        }

        "report_discovery" -> {
            ReportCard(Icons.Rounded.AutoAwesome, "初遇，也重逢", stringResource(R.string.listening_discovery_caption), visible, "discovery") { progress ->
                val portions = remember(visible) { listeningPercentages(listOf(visible.newMillis, visible.totalMillis - visible.newMillis)) }
                ListeningShare(visible.newMillis, visible.totalMillis, progress)
                DiscoveryBreakdown(
                    stringResource(R.string.listening_first_heard_count, visible.newSongs),
                    percentLabel(portions[0]),
                    MaterialTheme.colorScheme.primary,
                )
                DiscoveryBreakdown(
                    stringResource(R.string.listening_returning_count, visible.songs - visible.newSongs),
                    percentLabel(portions[1]),
                    MaterialTheme.colorScheme.tertiary,
                )
            }
        }

        "report_insight" -> {
            ListeningInsight(visible)
        }

        else -> {
            Text(stringResource(R.string.experience_library_component_unavailable))
        }
    }
}

private fun reportBars(
    visible: ListeningReport,
    scale: ListeningScale,
): List<ListeningBar> =
    if (scale == ListeningScale.YEAR) {
        visible.days.groupBy { it.date.monthValue }.map { (month, days) ->
            ListeningBar("${month}月", days.sumOf { it.millis }, days.any { it.recorded })
        }
    } else {
        val weekdays = listOf("周一", "周二", "周三", "周四", "周五", "周六", "周日")
        visible.days.map { day ->
            val label = if (scale == ListeningScale.WEEK) weekdays[day.date.dayOfWeek.value - 1] else "${day.date.dayOfMonth}日"
            ListeningBar(label, day.millis, day.recorded)
        }
    }

@Composable private fun ReportCard(
    icon: ImageVector,
    title: String,
    caption: String,
    report: ListeningReport,
    id: String,
    content: @Composable ColumnScope.(() -> Float) -> Unit,
) {
    val seen = SeenCharts.current
    val key = "${report.period}:$id"
    val duration = LocalAmiMotion.current.trackMillis
    val progress = remember(key) { Animatable(if (duration == 0 || key in seen) 1f else 0f) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(key, lifecycle, duration) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            if (seen.add(key) && duration > 0) progress.animateTo(1f, tween(duration)) else progress.snapTo(1f)
        }
    }
    Surface(
        modifier = Modifier.fillMaxWidth().testTag("listening-$id"),
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(Modifier.padding(16.dp)) {
            ListeningSectionHeading(icon, title)
            Text(
                if (report.incomplete) stringResource(R.string.listening_recorded_caption, caption) else caption,
                Modifier.padding(top = 4.dp, bottom = 16.dp),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            content { progress.value }
        }
    }
}

@Composable private fun ListeningSongRank(
    row: ListeningRank,
    index: Int,
    total: Long,
    maximum: Long,
    progress: () -> Float,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            "${index + 1}".padStart(2, '0'),
            Modifier.widthIn(min = 22.dp),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Cover(row.cover, row.title, Modifier.size(44.dp).clearAndSetSemantics {}, sleeveKey = "recording:${row.key}")
        Column(Modifier.weight(1f)) {
            Text(row.title, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(row.subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(stringResource(R.string.listening_rank_duration_share, listeningTimeLabel(row.millis), shareLabel(row.millis, total)), style = MaterialTheme.typography.labelSmall)
            RankLine(row.millis, maximum, progress)
        }
    }
}

@Composable private fun RankLine(
    value: Long,
    maximum: Long,
    progress: () -> Float,
) {
    val color = MaterialTheme.colorScheme.primary
    val neutral = MaterialTheme.colorScheme.surfaceContainerHigh
    Canvas(Modifier.fillMaxWidth().padding(top = 7.dp).height(3.dp)) {
        drawRect(neutral)
        drawRect(color, size = size.copy(width = size.width * value.toFloat() / maximum.coerceAtLeast(1) * progress()))
    }
}

@Composable private fun ArtistDistribution(
    report: ListeningReport,
    progress: () -> Float,
) {
    var selected by remember(report) { mutableIntStateOf(0) }
    val scheme = MaterialTheme.colorScheme
    val colors =
        remember(scheme, report.artists.size) {
            val last = report.artists.lastIndex.coerceAtLeast(1)
            List(report.artists.size) { index -> lerp(scheme.primary, scheme.surfaceContainerLow, .52f * index / last) }
        }
    val percentages = remember(report) { listeningPercentages(report.artists.map { it.millis }) }
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        ListeningDonut(report.artists, selected, colors, progress) { selected = it }
        // The selectable legend also carries the full value when larger text no longer fits inside the ring.
        if (LocalDensity.current.fontScale <= 1.3f) {
            Column(Modifier.width(112.dp).clearAndSetSemantics {}, horizontalAlignment = Alignment.CenterHorizontally) {
                Text(percentLabel(percentages[selected]), style = MaterialTheme.typography.headlineMedium)
                Text(report.artists[selected].title, style = MaterialTheme.typography.labelMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
    }
    Spacer(Modifier.height(16.dp))
    Column(Modifier.selectableGroup()) {
        report.artists.forEachIndexed { index, row ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(if (selected == index) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
                    .selectable(selected == index, role = Role.RadioButton) { selected = index }
                    .heightIn(min = 48.dp)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Canvas(Modifier.size(9.dp)) { drawCircle(colors[index]) }
                Text(
                    row.title,
                    Modifier.weight(1f).padding(horizontal = 10.dp),
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(percentLabel(percentages[index]), style = MaterialTheme.typography.labelLarge)
            }
        }
    }
    ChartSelection("${report.artists[selected].title} · ${listeningTimeLabel(report.artists[selected].millis)}")
}

@Composable private fun ListeningInsight(report: ListeningReport) {
    val artist = report.artists.firstOrNull()
    val night =
        report.hours
            .withIndex()
            .filter { it.index % 24 >= 22 || it.index % 24 < 6 }
            .sumOf { it.value }
    val hourlyTotal = report.hours.sum()
    val lines =
        buildList {
            if (artist != null && artist.key != "other" && artist.millis >= report.totalMillis - artist.millis) {
                add(stringResource(R.string.listening_insight_artist, shareLabel(artist.millis, report.totalMillis), artist.title))
            }
            if (hourlyTotal > 0 && night >= hourlyTotal / 4 && night > 0) {
                add(stringResource(R.string.listening_insight_night, shareLabel(night, hourlyTotal)))
            }
            if (isEmpty()) {
                val weekend = report.days.filter { it.date.dayOfWeek.value >= 6 }.sumOf { it.millis }
                if (weekend > 0) {
                    add(stringResource(R.string.listening_insight_weekend, listeningTimeLabel(weekend), shareLabel(weekend, report.totalMillis)))
                } else {
                    add(stringResource(R.string.listening_insight_weekdays, listeningTimeLabel(report.totalMillis)))
                }
            }
        }
    Column(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        ListeningSectionHeading(Icons.Rounded.Insights, stringResource(R.string.listening_insight_title))
        lines.forEach { line ->
            Text(if (report.incomplete) stringResource(R.string.listening_recorded_caption, line) else line, style = MaterialTheme.typography.bodyLarge)
        }
    }
}

@Composable
private fun DiscoveryBreakdown(
    label: String,
    share: String,
    color: Color,
) {
    FlowRow(
        Modifier.fillMaxWidth().padding(top = 12.dp).semantics(mergeDescendants = true) {},
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Canvas(Modifier.size(8.dp)) { drawCircle(color) }
            Text(label, style = MaterialTheme.typography.titleSmall)
        }
        Text(stringResource(R.string.listening_time_share, share), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun ListeningSectionHeading(
    icon: ImageVector,
    title: String,
) {
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(24.dp))
        Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
    }
}

private fun shareLabel(
    value: Long,
    total: Long,
) = percentLabel((value.toDouble() / total.coerceAtLeast(1) * 1000).roundToInt())

private fun percentLabel(tenths: Int) = if (tenths % 10 == 0) "${tenths / 10}%" else "${tenths / 10}.${tenths % 10}%"
