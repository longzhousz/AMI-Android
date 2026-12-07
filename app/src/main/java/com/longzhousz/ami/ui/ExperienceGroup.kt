package com.longzhousz.ami.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.unit.dp
import com.longzhousz.ami.core.experience.ExperienceComponent
import com.longzhousz.ami.core.experience.ExperienceSurfaceRole
import com.longzhousz.ami.core.experience.groupStyle

/** Measurements are ephemeral. The caller associates each callback with its page visit and revision. */
internal val LocalExperienceGroupReport = staticCompositionLocalOf<(String, Int, Int) -> Unit> { { _, _, _ -> } }

private val LocalStyledGroup = staticCompositionLocalOf { false }

private object GroupChild

private fun groupShape(role: ExperienceSurfaceRole) =
    RoundedCornerShape(
        when (role) {
            ExperienceSurfaceRole.Panel -> 32.dp
            ExperienceSurfaceRole.Floating -> 24.dp
            ExperienceSurfaceRole.Group -> 20.dp
            else -> 16.dp
        },
    )

/** Arrange visible siblings in document order. A gap between groups follows that pair across a line break. */
@Composable
internal fun ExperienceGroup(
    group: ExperienceComponent,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val style = remember(group.properties) { group.groupStyle }
    val inStyledGroup = LocalStyledGroup.current
    // The original card used one opaque container and one inset even when cards were nested.
    val role = if (inStyledGroup && group.properties["surface"] == "card") ExperienceSurfaceRole.Plain else style.surface
    val report = LocalExperienceGroupReport.current
    val lastReport = remember(group, report) { intArrayOf(-1) }
    WithGlassSurface(modifier.layoutId(GroupChild), groupShape(role), role) { surface ->
        val inset = if (role == ExperienceSurfaceRole.Plain) Modifier else Modifier.padding(12.dp)
        Layout(
            content = { CompositionLocalProvider(LocalStyledGroup provides (inStyledGroup || role != ExperienceSurfaceRole.Plain), content = content) },
            modifier = surface.then(inset).semantics { isTraversalGroup = true },
        ) { children, constraints ->
            val gap = style.gapDp.dp.roundToPx()
            val sectionGap = style.sectionGapDp.dp.roundToPx()
            val available = constraints.copy(minWidth = 0, minHeight = 0)
            val lines = mutableListOf<GroupLine>()
            var previousGroup = false
            for (child in children) {
                val measured = child.measure(available)
                val isGroup = child.layoutId === GroupChild
                val before = if (previousGroup && isGroup) sectionGap else gap
                val line = lines.lastOrNull()
                if (group.type == "column" || line == null || line.width + before + measured.width > constraints.maxWidth) {
                    lines += GroupLine(measured, if (line == null) 0 else before)
                } else {
                    line.append(measured, before)
                }
                previousGroup = isGroup
            }
            val width = constraints.constrainWidth(lines.maxOfOrNull { it.width } ?: 0)
            val height = constraints.constrainHeight(lines.sumOf { it.before + it.height })
            layout(width, height) {
                var y = 0
                for (line in lines) {
                    y += line.before
                    val remaining = width - line.width
                    val start =
                        when (group.properties["align"]) {
                            "center" -> remaining / 2
                            "end" -> remaining
                            else -> 0
                        }
                    for ((item, x) in line.items) {
                        item.placeRelative(start + x, y + (line.height - item.height) / 2)
                    }
                    y += line.height
                }
                if (lastReport[0] != lines.size) {
                    lastReport[0] = lines.size
                    report(group.id, lines.size, style.gapDp)
                }
            }
        }
    }
}

private class GroupLine(
    first: Placeable,
    val before: Int,
) {
    val items = mutableListOf(first to 0)
    var width = first.width
        private set
    var height = first.height
        private set

    fun append(
        item: Placeable,
        gap: Int,
    ) {
        val x = width + gap
        items += item to x
        width = x + item.width
        height = maxOf(height, item.height)
    }
}
