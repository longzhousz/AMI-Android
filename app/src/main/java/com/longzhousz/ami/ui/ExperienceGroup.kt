package com.longzhousz.ami.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.unit.dp
import com.longzhousz.ami.core.experience.ExperienceComponent

/** Measurements are ephemeral. The caller associates each callback with its page visit and revision. */
internal val LocalExperienceGroupReport = staticCompositionLocalOf<(String, Int, Int) -> Unit> { { _, _, _ -> } }

private val LocalExperienceCard = staticCompositionLocalOf { false }

/** Arrange direct children in document order and report the same lines that were actually placed. */
@Composable
internal fun ExperienceGroup(
    group: ExperienceComponent,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val gap =
        when (group.properties["gap"]) {
            "tight" -> 4
            "compact" -> 8
            "section" -> 24
            else -> 12
        }
    val align = group.properties["align"]
    val report = LocalExperienceGroupReport.current
    val lastReport = remember(group, report) { intArrayOf(-1) }
    val inCard = LocalExperienceCard.current
    val drawCard = !inCard && group.properties["surface"] == "card"
    val surface =
        if (drawCard) {
            Modifier.background(MaterialTheme.colorScheme.surfaceContainer, MaterialTheme.shapes.large).padding(12.dp)
        } else {
            Modifier
        }
    Layout(
        content = { CompositionLocalProvider(LocalExperienceCard provides (inCard || drawCard), content = content) },
        modifier = modifier.then(surface).semantics { isTraversalGroup = true },
    ) { children, constraints ->
        val spacing = gap.dp.roundToPx()
        val available = constraints.copy(minWidth = 0, minHeight = 0)
        val lines = mutableListOf<GroupLine>()
        for (child in children) {
            val measured = child.measure(available)
            val line = lines.lastOrNull()
            if (group.type == "column" || line == null || line.width + spacing + measured.width > constraints.maxWidth) {
                lines += GroupLine(measured)
            } else {
                line.append(measured, spacing)
            }
        }
        val width = constraints.constrainWidth(lines.maxOfOrNull { it.width } ?: 0)
        val height = constraints.constrainHeight(lines.sumOf { it.height } + (lines.size - 1).coerceAtLeast(0) * spacing)
        layout(width, height) {
            var y = 0
            for (line in lines) {
                val remaining = width - line.width
                var x =
                    when (align) {
                        "center" -> remaining / 2
                        "end" -> remaining
                        else -> 0
                    }
                for (item in line.items) {
                    item.placeRelative(x, y + (line.height - item.height) / 2)
                    x += item.width + spacing
                }
                y += line.height + spacing
            }
            if (lastReport[0] != lines.size) {
                lastReport[0] = lines.size
                report(group.id, lines.size, gap)
            }
        }
    }
}

private class GroupLine(
    first: Placeable,
) {
    val items = mutableListOf(first)
    var width = first.width
        private set
    var height = first.height
        private set

    fun append(
        item: Placeable,
        spacing: Int,
    ) {
        items += item
        width += item.width + spacing
        height = maxOf(height, item.height)
    }
}
