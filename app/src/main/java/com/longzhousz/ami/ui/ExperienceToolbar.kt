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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.longzhousz.ami.R
import com.longzhousz.ami.core.experience.EXPERIENCE_ASSISTANT
import com.longzhousz.ami.core.experience.ExperienceComponent
import com.longzhousz.ami.core.experience.ExperienceLayout

internal val ExperienceLayout.toolbarAssistantPosition: String?
    get() = shell.firstOrNull { it.type == EXPERIENCE_ASSISTANT }?.properties?.get("position")

internal fun librarySearchControl(favorites: Boolean): String = if (favorites) "favorites_search" else "library_search"

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ExperienceToolbar(
    layout: ExperienceLayout,
    modifier: Modifier = Modifier,
    sourceSelector: (@Composable () -> Unit)? = null,
    search: (@Composable () -> Unit)? = null,
    discover: (@Composable () -> Unit)? = null,
    globalSearch: (@Composable () -> Unit)? = null,
    assistant: (@Composable () -> Unit)? = null,
    visibility: Transition<Boolean>? = null,
    searchControl: String = "library_search",
) {
    val assistantAtStart = assistant != null && layout.toolbarAssistantPosition == "top_start"
    val assistantInOrder = layout.toolbarAssistantPosition == "toolbar"
    val selector = sourceSelector.takeIf { layout.hasControl("source_switch") }
    val slots = mapOf(searchControl to search, "discover" to discover, "discover_search" to globalSearch, EXPERIENCE_ASSISTANT to assistant.takeIf { assistantInOrder })
    if (assistant == null && (visibility?.hasVisibleContent == false || (selector == null && slots.values.all { it == null }))) return

    val assistantAtEnd = !assistantAtStart && !assistantInOrder && assistant != null
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
        if (assistantAtStart) assistant?.invoke()
        FlowRow(
            Modifier.weight(1f),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            if (selector != null) LibraryToolbarSlot(visibility, selector)
            layout.shell.forEach { component ->
                val content = slots[component.type]
                if (content != null) {
                    key(component.id) {
                        LibraryToolbarSlot(visibility.takeUnless { component.type == EXPERIENCE_ASSISTANT }, content)
                    }
                }
            }
        }
        if (assistantAtEnd) assistant?.invoke()
    }
}

@Composable
private fun LibraryToolbarSlot(
    visibility: Transition<Boolean>?,
    content: @Composable () -> Unit,
) {
    if (visibility == null) content() else LibraryFloatingToolbar(visibility, content = content)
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
