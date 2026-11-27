package com.longzhousz.ami.ui

import android.os.SystemClock
import android.view.ViewConfiguration
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.longzhousz.ami.core.experience.ExperienceComponent
import com.longzhousz.ami.core.experience.ExperienceLayout

internal enum class AppNavigationTab(
    val type: String,
    val content: String,
    val label: String,
    val icon: ImageVector,
) {
    LIBRARY("navigation_library", "library_content", "曲库", Icons.Rounded.LibraryMusic),
    FAVORITES("navigation_favorites", "favorites_content", "我喜欢", Icons.Rounded.FavoriteBorder),
    SETTINGS("navigation_settings", "settings_content", "设置", Icons.Rounded.Tune),
}

internal fun appNavigationTabs(layout: ExperienceLayout): List<AppNavigationTab> =
    if (layout.hasControl("bottom_navigation")) {
        layout.shell.mapNotNull { component -> AppNavigationTab.entries.firstOrNull { it.type == component.type } }
    } else {
        emptyList()
    }

internal fun appPageAfterLayoutChange(
    layout: ExperienceLayout,
    tabs: List<AppNavigationTab>,
    page: Int,
): Int {
    if (page !in 0..2 || tabs.any { it.ordinal == page }) return page
    if (tabs.isNotEmpty()) return tabs.first().ordinal
    if (layout.hasControl(AppNavigationTab.entries[page].content)) return page
    return AppNavigationTab.entries.firstOrNull { layout.hasControl(it.content) }?.ordinal ?: page
}

@Composable
internal fun AppNavigation(
    tabs: List<AppNavigationTab>,
    page: Int,
    onNavigate: (Int) -> Unit,
    onRefresh: (Int) -> Unit,
) {
    var lastNavPage by remember { mutableIntStateOf(-1) }
    var lastNavTap by remember { mutableLongStateOf(0L) }
    val selectedPage = page.coerceAtMost(AppNavigationTab.SETTINGS.ordinal)
    val activeIndex = tabs.indexOfFirst { it.ordinal == selectedPage }
    GlassSurface(shape = RoundedCornerShape(32.dp), prominent = true) {
        if (activeIndex >= 0) {
            val indicator by animateDpAsState(8.dp + 60.dp * activeIndex, spring(dampingRatio = .78f, stiffness = 450f), label = "glass-tab")
            Box(Modifier.offset(x = indicator, y = 4.dp).size(52.dp).liquidGlass(CircleShape))
        }
        Row(Modifier.padding(horizontal = 8.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            tabs.forEach { tab ->
                val active = tab.ordinal == selectedPage
                val refreshable = tab != AppNavigationTab.SETTINGS
                IconButton(
                    onClick = {
                        val now = SystemClock.uptimeMillis()
                        val doubleTap = refreshable && lastNavPage == tab.ordinal && now - lastNavTap <= ViewConfiguration.getDoubleTapTimeout()
                        lastNavPage = if (doubleTap) -1 else tab.ordinal
                        lastNavTap = now
                        if (doubleTap) onRefresh(tab.ordinal) else onNavigate(tab.ordinal)
                    },
                    modifier =
                        Modifier.size(52.dp).semantics {
                            selected = active
                            if (refreshable) {
                                customActions =
                                    listOf(
                                        CustomAccessibilityAction("刷新${tab.label}") {
                                            onRefresh(tab.ordinal)
                                            true
                                        },
                                    )
                            }
                        },
                ) {
                    Icon(tab.icon, tab.label, tint = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
internal fun BoxScope.FloatingExperienceEntry(
    assistant: ExperienceComponent,
    bottomObstruction: Dp,
    onOpen: () -> Unit,
) {
    val position = assistant.properties["position"]
    val bottom = position == "bottom_start" || position == "bottom_end"
    val start = position == "top_start" || position == "bottom_start"
    val alignment =
        when (position) {
            "top_start" -> Alignment.TopStart
            "bottom_start" -> Alignment.BottomStart
            "bottom_end" -> Alignment.BottomEnd
            else -> Alignment.TopEnd
        }
    val verticalInset = if (bottom) WindowInsetsSides.Bottom else WindowInsetsSides.Top
    val horizontalInset = if (start) WindowInsetsSides.Start else WindowInsetsSides.End
    ExperienceEntry(
        onOpen,
        Modifier.align(alignment).windowInsetsPadding(WindowInsets.safeDrawing.only(verticalInset + horizontalInset)).padding(
            start = if (start) 16.dp else 0.dp,
            end = if (!start) 16.dp else 0.dp,
            top = if (bottom) 0.dp else 12.dp,
            bottom = if (bottom) bottomObstruction + 12.dp else 0.dp,
        ),
        assistant,
    )
}
