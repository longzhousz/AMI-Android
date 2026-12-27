package com.longzhousz.ami.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.longzhousz.ami.R
import com.longzhousz.ami.core.*
import java.time.YearMonth
import kotlin.math.atan2

internal data class ListeningBar(
    val label: String,
    val millis: Long,
    val recorded: Boolean = true,
)

@Composable internal fun ListeningBars(
    bars: List<ListeningBar>,
    progress: () -> Float,
) {
    var selected by remember(bars) { mutableIntStateOf(bars.indices.maxByOrNull { bars[it].millis } ?: 0) }
    val primary = MaterialTheme.colorScheme.primary
    val track = MaterialTheme.colorScheme.outlineVariant
    val max = bars.maxOfOrNull { it.millis }?.coerceAtLeast(1) ?: 1
    Canvas(
        Modifier
            .fillMaxWidth()
            .height(136.dp)
            .semantics {
                contentDescription = "听歌时长趋势"
                customActions =
                    bars.mapIndexed { i, bar ->
                        CustomAccessibilityAction("${bar.label}，${if (bar.recorded) listeningTimeLabel(bar.millis) else "尚未记录"}") {
                            selected = i
                            true
                        }
                    }
            }.pointerInput(bars) { detectTapGestures { selected = (it.x / size.width * bars.size).toInt().coerceIn(0, bars.lastIndex) } },
    ) {
        repeat(3) { n ->
            val y = size.height * n / 2f
            drawLine(track.copy(alpha = .5f), Offset(0f, y), Offset(size.width, y), 1.dp.toPx())
        }
        val step = size.width / bars.size
        val width = (step * .58f).coerceAtMost(28.dp.toPx())
        bars.forEachIndexed { i, bar ->
            val height = (size.height * bar.millis.toFloat() / max * progress()).coerceAtLeast(if (bar.recorded) 2.dp.toPx() else 0f)
            if (height > 0) {
                drawRoundRect(
                    if (i == selected) primary else primary.copy(alpha = .48f),
                    Offset(step * (i + .5f) - width / 2, size.height - height),
                    Size(width, height),
                    CornerRadius(3.dp.toPx()),
                )
            }
        }
    }
    Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        for (index in listOf(
            0,
            bars.lastIndex / 2,
            bars.lastIndex,
        ).distinct()) {
            Text(bars[index].label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    ChartSelection("${bars[selected].label} · ${if (bars[selected].recorded) listeningTimeLabel(bars[selected].millis) else "尚未记录"}")
}

@Composable internal fun ListeningCalendar(
    report: ListeningReport,
    progress: () -> Float,
) {
    val initialDay = remember(report) { report.days.lastOrNull { it.millis > 0 } ?: report.days.first() }
    var selectedEpoch by rememberSaveable(report.period) { mutableLongStateOf(initialDay.date.toEpochDay()) }
    val selected = remember(report, selectedEpoch) { report.days.firstOrNull { it.date.toEpochDay() == selectedEpoch } ?: initialDay }
    val maximum = report.days.maxOf { it.millis }.coerceAtLeast(1)
    val months =
        remember(report) {
            report.days
                .groupBy { YearMonth.from(it.date) }
                .values
                .toList()
        }
    if (report.period.scale == ListeningScale.YEAR) {
        var openMonth by rememberSaveable(report.period) { mutableIntStateOf(0) }
        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            months.chunked(3).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    row.forEach { days ->
                        val label = "${days.first().date.monthValue} 月"
                        Column(Modifier.weight(1f).clickable(role = Role.Button, onClickLabel = "查看每日聆听时长") { openMonth = days.first().date.monthValue }) {
                            Text(label, style = MaterialTheme.typography.labelMedium)
                            CalendarMonth(days, maximum, selected, true, progress)
                        }
                    }
                }
            }
        }
        GlassDialogHost(months.firstOrNull { it.first().date.monthValue == openMonth }) { days ->
            MonthDayPicker(days, selected, { openMonth = 0 }) {
                selectedEpoch = it.date.toEpochDay()
                openMonth = 0
            }
        }
    } else {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceAround) {
            listOf("一", "二", "三", "四", "五", "六", "日").forEach {
                Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        // A week crossing a month is still one continuous row.
        CalendarMonth(report.days, maximum, selected, false, progress, week = report.period.scale == ListeningScale.WEEK) { selectedEpoch = it.date.toEpochDay() }
    }
    Row(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.End) {
        Text("少  ", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        val color = MaterialTheme.colorScheme.primary
        for (level in 1..4) {
            Canvas(Modifier.padding(horizontal = 2.dp).size(12.dp)) {
                drawRoundRect(color.copy(alpha = level / 4f), cornerRadius = CornerRadius(2.dp.toPx()))
            }
        }
        Text("  多", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    ChartSelection("${selected.date.monthValue} 月 ${selected.date.dayOfMonth} 日 · ${if (selected.recorded) listeningTimeLabel(selected.millis) else "尚未记录"}")
}

@Composable
private fun MonthDayPicker(
    days: List<ListeningDay>,
    selected: ListeningDay,
    onDismiss: () -> Unit,
    onChoose: (ListeningDay) -> Unit,
) {
    GlassAlertDialog(
        onDismiss,
        title = { Text("${days.first().date.monthValue} 月听歌日历") },
        text = {
            val list = rememberLazyListState(initialFirstVisibleItemIndex = days.indexOf(selected).coerceAtLeast(0))
            LazyColumn(Modifier.heightIn(max = 400.dp).testTag("listening-month-days"), state = list) {
                items(days, key = { it.date.toEpochDay() }) { day ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .clickable(role = Role.Button) { onChoose(day) }
                            .padding(vertical = 8.dp),
                        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                    ) {
                        Text("${day.date.dayOfMonth} 日", Modifier.weight(1f))
                        Text(if (day.recorded) listeningTimeLabel(day.millis) else "尚未记录", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        },
        confirmButton = { TextButton(onDismiss) { Text("关闭") } },
    )
}

@Composable private fun CalendarMonth(
    days: List<ListeningDay>,
    maximum: Long,
    selected: ListeningDay,
    mini: Boolean,
    progress: () -> Float,
    week: Boolean = false,
    onSelect: ((ListeningDay) -> Unit)? = null,
) {
    val offset =
        if (week) {
            0
        } else {
            days
                .first()
                .date.dayOfWeek.value - 1
        }
    val rows = if (week) 1 else (offset + days.size + 6) / 7
    val primary = MaterialTheme.colorScheme.primary
    val selectionRing = MaterialTheme.colorScheme.onSurface
    val neutral = MaterialTheme.colorScheme.surfaceContainerHigh
    val outline = MaterialTheme.colorScheme.outlineVariant
    val hitTarget =
        if (onSelect == null) {
            Modifier
        } else {
            Modifier
                .semantics {
                    contentDescription = "${days.first().date.monthValue} 月听歌日历"
                    customActions =
                        days.map { day ->
                            CustomAccessibilityAction("${day.date}，${if (day.recorded) listeningTimeLabel(day.millis) else "尚未记录"}") {
                                onSelect(day)
                                true
                            }
                        }
                }.pointerInput(days) {
                    detectTapGestures { point ->
                        val col = (point.x / size.width * 7).toInt().coerceIn(0, 6)
                        val row = (point.y / size.height * rows).toInt().coerceIn(0, rows - 1)
                        days.getOrNull(row * 7 + col - offset)?.let(onSelect)
                    }
                }
        }
    Canvas(
        Modifier
            .fillMaxWidth()
            .height(if (mini) 74.dp else (rows * 35).dp)
            .padding(top = 6.dp)
            .then(hitTarget),
    ) {
        val width = size.width / 7
        val height = size.height / rows
        days.forEachIndexed { i, day ->
            val index = offset + i
            val position = Offset(index % 7 * width + 2.dp.toPx(), index / 7 * height + 2.dp.toPx())
            val cell = Size((width - 4.dp.toPx()).coerceAtLeast(1f), (height - 4.dp.toPx()).coerceAtLeast(1f))
            val color = if (day.millis > 0) primary.copy(alpha = (.2f + .8f * day.millis.toFloat() / maximum) * progress()) else neutral
            if (day.recorded) {
                drawRoundRect(color, position, cell, CornerRadius(2.dp.toPx()))
            } else {
                drawRoundRect(outline.copy(alpha = .6f), position, cell, CornerRadius(2.dp.toPx()), style = Stroke(1.dp.toPx()))
            }
            if (day.date == selected.date) drawRoundRect(selectionRing, position, cell, CornerRadius(2.dp.toPx()), style = Stroke(2.dp.toPx()))
        }
    }
}

@Composable internal fun ListeningHours(
    values: List<Long>,
    progress: () -> Float,
) {
    var selected by remember(values) { mutableIntStateOf(values.indices.maxByOrNull { values[it] } ?: 0) }
    val primary = MaterialTheme.colorScheme.primary
    val selectionRing = MaterialTheme.colorScheme.onSurface
    val neutral = MaterialTheme.colorScheme.surfaceContainerHigh
    val maximum = values.maxOrNull()?.coerceAtLeast(1) ?: 1
    val weekdays = listOf("周一", "周二", "周三", "周四", "周五", "周六", "周日")
    val labelStyle = MaterialTheme.typography.labelSmall
    val density = LocalDensity.current
    val axisWidth = with(density) { labelStyle.fontSize.toDp() * 2 + 6.dp }
    val chartHeight = with(density) { maxOf(18.dp, labelStyle.lineHeight.toDp() + 3.dp) * weekdays.size }
    val active = remember(values) { values.indices.filter { values[it] > 0L } }
    val byWeekday = remember(active) { active.groupBy { it / 24 } }
    val dayActions = weekdays.map { stringResource(R.string.listening_choose_weekday, it) }
    Row(Modifier.fillMaxWidth()) {
        Column(Modifier.width(axisWidth).height(chartHeight).clearAndSetSemantics {}, verticalArrangement = Arrangement.SpaceAround) {
            weekdays.forEach { Text(it, style = labelStyle, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        Canvas(
            Modifier
                .weight(1f)
                .height(chartHeight)
                .semantics {
                    contentDescription = "星期几与小时的听歌时长分布"
                    // Android has 32 action IDs. Dense reports offer weekdays and the selected day's hours.
                    customActions =
                        buildList {
                            val choices =
                                if (active.size <= 31) {
                                    active
                                } else {
                                    byWeekday.forEach { (day, hours) ->
                                        if (day != selected / 24) {
                                            add(
                                                CustomAccessibilityAction(dayActions[day]) {
                                                    selected = hours.first()
                                                    true
                                                },
                                            )
                                        }
                                    }
                                    byWeekday[selected / 24].orEmpty()
                                }
                            choices.forEach { slot ->
                                add(
                                    CustomAccessibilityAction("${weekdays[slot / 24]} ${slot % 24} 点，${listeningTimeLabel(values[slot])}") {
                                        selected = slot
                                        true
                                    },
                                )
                            }
                        }
                }.pointerInput(values) {
                    detectTapGestures { selected = (it.y / size.height * 7).toInt().coerceIn(0, 6) * 24 + (it.x / size.width * 24).toInt().coerceIn(0, 23) }
                },
        ) {
            val width = size.width / 24
            val height = size.height / 7
            values.forEachIndexed { i, ms ->
                val color = if (ms == 0L) neutral else primary.copy(alpha = (.18f + .82f * ms.toFloat() / maximum) * progress())
                val corner = CornerRadius(2.dp.toPx())
                val origin = Offset(i % 24 * width + 1.dp.toPx(), i / 24 * height + 1.dp.toPx())
                val cell = Size((width - 2.dp.toPx()).coerceAtLeast(1f), height - 2.dp.toPx())
                drawRoundRect(color, origin, cell, corner)
                if (i == selected) drawRoundRect(selectionRing, origin, cell, corner, style = Stroke(2.dp.toPx()))
            }
        }
    }
    Row(Modifier.fillMaxWidth().padding(start = axisWidth, top = 8.dp).clearAndSetSemantics {}, horizontalArrangement = Arrangement.SpaceBetween) {
        listOf("0 时", "6", "12", "18", "24").forEach {
            Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    ChartSelection("${weekdays[selected / 24]} ${selected % 24}—${selected % 24 + 1} 点 · ${listeningTimeLabel(values[selected])}")
}

@Composable internal fun ListeningDonut(
    rows: List<ListeningRank>,
    selected: Int,
    colors: List<Color>,
    progress: () -> Float,
    onSelect: (Int) -> Unit,
) {
    val total = rows.sumOf { it.millis }.coerceAtLeast(1)
    Canvas(
        Modifier
            .size(190.dp)
            .semantics { contentDescription = "歌手听歌占比环形图；下方图例可选择歌手" }
            .pointerInput(rows) {
                detectTapGestures { point ->
                    val x = point.x - size.width / 2
                    val y = point.y - size.height / 2
                    val radius = kotlin.math.sqrt(x * x + y * y)
                    if (radius < size.width * .28f || radius > size.width / 2) return@detectTapGestures
                    val angle = ((atan2(y, x) * 180 / Math.PI + 450) % 360).toFloat()
                    var end = 0f
                    for (i in rows.indices) {
                        end += rows[i].millis.toFloat() / total * 360f
                        if (angle <= end) {
                            onSelect(i)
                            break
                        }
                    }
                }
            },
    ) {
        val stroke = 25.dp.toPx()
        val inset = stroke / 2 + 3.dp.toPx()
        var start = -90f
        rows.forEachIndexed { index, row ->
            val sweep = row.millis.toFloat() / total * 360f
            val visible = (360f * progress() - (start + 90)).coerceIn(0f, sweep)
            if (visible > 1f) {
                drawArc(
                    colors[index],
                    start + 1f,
                    (visible - 2f).coerceAtLeast(.1f),
                    false,
                    Offset(inset, inset),
                    Size(size.width - inset * 2, size.height - inset * 2),
                    style = Stroke(if (index == selected) stroke + 5.dp.toPx() else stroke - 3.dp.toPx()),
                )
            }
            start += sweep
        }
    }
}

@Composable internal fun ListeningShare(
    newMillis: Long,
    totalMillis: Long,
    progress: () -> Float,
) {
    val primary = MaterialTheme.colorScheme.primary
    val old = MaterialTheme.colorScheme.tertiary
    Canvas(
        Modifier
            .fillMaxWidth()
            .height(16.dp)
            .clip(CircleShape)
            .semantics { contentDescription = "初遇与重逢的听歌时长比例" },
    ) {
        val first = size.width * newMillis.toFloat() / totalMillis.coerceAtLeast(1)
        drawRect(old.copy(alpha = .6f * progress()), size = size)
        drawRect(primary.copy(alpha = progress()), size = Size(first, size.height))
    }
}

@Composable internal fun ChartSelection(text: String) {
    Text(text, Modifier.fillMaxWidth().padding(top = 12.dp).semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}
