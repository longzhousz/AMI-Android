package com.longzhousz.ami.ui

import androidx.compose.animation.core.Transition
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.longzhousz.ami.R
import com.longzhousz.ami.core.experience.ExperienceComponent
import com.longzhousz.ami.core.experience.ExperienceLayout
import com.longzhousz.ami.core.experience.ExperienceSpacing

internal fun librarySearchControl(favorites: Boolean): String = if (favorites) "favorites_search" else "library_search"

internal val AssistantClearance.libraryRowOffsetBelowEntry: Dp
    get() = (topInset - 12.dp).coerceAtLeast(0.dp)

@Composable
internal fun ExperienceToolbar(
    layout: ExperienceLayout,
    modifier: Modifier = Modifier,
    sourceSelector: (@Composable () -> Unit)? = null,
    search: (@Composable () -> Unit)? = null,
    discover: (@Composable () -> Unit)? = null,
    globalSearch: (@Composable () -> Unit)? = null,
    visibility: Transition<Boolean>? = null,
    searchControl: String = "library_search",
) {
    val selector = sourceSelector.takeIf { layout.hasControl("source_switch") }
    val slots = mapOf(searchControl to search, "discover" to discover, "discover_search" to globalSearch)
    val actions = layout.shell.mapNotNull { component -> slots[component.type]?.let { component.id to it } }
    if (visibility?.hasVisibleContent == false || (selector == null && actions.isEmpty())) return

    val content: @Composable () -> Unit = {
        LibraryToolbarActions(modifier, selector, actions.size) {
            actions.forEach { (id, action) -> key(id) { action() } }
        }
    }
    if (visibility == null) content() else LibraryFloatingToolbar(visibility, content = content)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LibraryToolbarActions(
    modifier: Modifier,
    selector: (@Composable () -> Unit)?,
    actionCount: Int,
    actions: @Composable FlowRowScope.() -> Unit,
) {
    val actionGap = ExperienceSpacing.Compact.groupDp.dp
    val clearance = LocalAssistantClearance.current
    Layout(
        content = {
            if (selector != null) Box { selector() }
            if (actionCount > 0) {
                FlowRow(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(actionGap, Alignment.End),
                    verticalArrangement = Arrangement.spacedBy(actionGap),
                    itemVerticalAlignment = Alignment.CenterVertically,
                    content = actions,
                )
            }
        },
        modifier = modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)).padding(horizontal = 16.dp),
    ) { measurables, constraints ->
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val source = measurables.firstOrNull()?.takeIf { selector != null }?.measure(loose)
        val sourceWidth = source?.width ?: 0
        val sourceHeight = source?.height ?: 0
        val iconWidth = 48.dp.roundToPx()
        val gap = actionGap.roundToPx()
        val insetStart = clearance.start.roundToPx()
        val sideWidth = (loose.maxWidth - insetStart - clearance.end.roundToPx()).coerceAtLeast(0)
        // Measure the switch at its natural width so its second tab cannot be squeezed to a remnant.
        val belowEntry = sideWidth < maxOf(sourceWidth, iconWidth)
        val start = if (belowEntry) 0 else insetStart
        val rowWidth = if (belowEntry) loose.maxWidth else sideWidth
        val top = (if (belowEntry) clearance.libraryRowOffsetBelowEntry else clearance.rowOffset).roundToPx()
        val actionWidth = actionCount * (iconWidth + gap) - gap
        val shareLine = source != null && sourceWidth + gap + actionWidth <= rowWidth
        val actionsStart = if (shareLine) sourceWidth + gap else 0
        val actionRow = measurables.lastOrNull()?.takeIf { actionCount > 0 }?.measure(loose.copy(maxWidth = rowWidth - actionsStart))
        val actionsHeight = actionRow?.height ?: 0
        val lineHeight = maxOf(sourceHeight, actionsHeight)
        val actionsTop =
            if (shareLine) {
                (lineHeight - actionsHeight) / 2
            } else if (source != null) {
                sourceHeight + gap
            } else {
                0
            }
        val sourceTop = if (shareLine) (lineHeight - sourceHeight) / 2 else 0
        val controlsBottom = top + maxOf(sourceTop + sourceHeight, actionsTop + actionsHeight)
        val height = maxOf(controlsBottom, (clearance.libraryRowOffsetBelowEntry - 8.dp).roundToPx())
        layout(constraints.maxWidth, height.coerceIn(constraints.minHeight, constraints.maxHeight)) {
            source?.placeRelative(start, top + sourceTop)
            actionRow?.placeRelative(start + actionsStart, top + actionsTop)
        }
    }
}

@Composable
internal fun LibrarySceneToolbar(
    minContentWidth: Dp,
    padStatusBar: Boolean = true,
    content: @Composable RowScope.() -> Unit,
) {
    val clearance = LocalAssistantClearance.current.takeIf { padStatusBar } ?: AssistantClearance()
    val safeEdges = if (padStatusBar) WindowInsetsSides.Top + WindowInsetsSides.Horizontal else WindowInsetsSides.Horizontal
    BoxWithConstraints(
        Modifier
            .fillMaxWidth()
            .windowInsetsPadding(WindowInsets.safeDrawing.only(safeEdges))
            .padding(start = 16.dp, end = 16.dp, top = if (padStatusBar) 12.dp else 0.dp, bottom = 12.dp)
            .testTag("collection-toolbar"),
    ) {
        val belowEntry = maxWidth - clearance.start - clearance.end < minContentWidth
        Row(
            Modifier
                .fillMaxWidth()
                .padding(
                    start = if (belowEntry) 0.dp else clearance.start,
                    end = if (belowEntry) 0.dp else clearance.end,
                    top = if (belowEntry) clearance.libraryRowOffsetBelowEntry else clearance.rowOffset,
                ).heightIn(min = maxOf(48.dp, clearance.libraryRowOffsetBelowEntry - 8.dp)),
            horizontalArrangement = Arrangement.spacedBy(ExperienceSpacing.Compact.groupDp.dp),
            verticalAlignment = Alignment.CenterVertically,
            content = content,
        )
    }
}

@Composable
internal fun ExperienceActionButton(
    component: ExperienceComponent,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    Button(
        onClick = onClick,
        modifier = modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp).liquidGlass(CircleShape),
        enabled = enabled,
        shape = CircleShape,
        colors =
            ButtonDefaults.buttonColors(
                containerColor = Color.Transparent,
                contentColor = MaterialTheme.colorScheme.onSurface,
                disabledContainerColor = Color.Transparent,
            ),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Text(component.properties["label"].orEmpty().ifBlank { stringResource(R.string.experience_library_action) }, textAlign = TextAlign.Center)
    }
}
