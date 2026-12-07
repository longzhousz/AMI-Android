package com.longzhousz.ami.ui

import android.os.SystemClock
import android.view.ViewConfiguration
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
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
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.longzhousz.ami.core.experience.ExperienceComponent
import com.longzhousz.ami.core.experience.ExperienceLayout
import com.longzhousz.ami.core.experience.ExperienceSurfaceRole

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

private data class NavigationTap(
    val tab: AppNavigationTab,
    val time: Long,
    val fromPointer: Boolean,
)

@Composable
internal fun AppNavigation(
    tabs: List<AppNavigationTab>,
    page: Int,
    onNavigate: (Int) -> Unit,
    onRefresh: (Int) -> Unit,
) {
    var previousTap by remember { mutableStateOf<NavigationTap?>(null) }
    val selectedPage = page.coerceAtMost(AppNavigationTab.SETTINGS.ordinal)
    val activeIndex = tabs.indexOfFirst { it.ordinal == selectedPage }
    val presses = remember(tabs) { tabs.map { MutableInteractionSource() } }
    // Both surfaces sample the page. Painting the buttons last keeps their glyphs outside the optics.
    Box(Modifier.liquidGlass(RoundedCornerShape(32.dp), ExperienceSurfaceRole.Group)) {
        NavigationLens(activeIndex, presses)
        Row(Modifier.padding(horizontal = 8.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            tabs.forEachIndexed { index, tab ->
                val active = tab.ordinal == selectedPage
                val refreshable = tab != AppNavigationTab.SETTINGS
                var releasedAt by remember(tab) { mutableStateOf<Long?>(null) }
                IconButton(
                    onClick = {
                        val touchTime = releasedAt
                        val now = touchTime ?: SystemClock.uptimeMillis()
                        val prior = previousTap
                        val doubleTap =
                            refreshable && prior?.tab == tab && prior.fromPointer == (touchTime != null) &&
                                now - prior.time in 0L..ViewConfiguration.getDoubleTapTimeout().toLong()
                        previousTap = if (doubleTap) null else NavigationTap(tab, now, touchTime != null)
                        if (doubleTap) onRefresh(tab.ordinal) else onNavigate(tab.ordinal)
                    },
                    interactionSource = presses[index],
                    modifier =
                        Modifier
                            .size(52.dp)
                            .pointerInput(tab) {
                                awaitPointerEventScope {
                                    while (true) {
                                        val event = awaitPointerEvent(PointerEventPass.Initial)
                                        // IconButton decides whether the release is a click during the Main pass.
                                        releasedAt = event.changes.firstOrNull { it.previousPressed && !it.pressed }?.uptimeMillis
                                        awaitPointerEvent(PointerEventPass.Final)
                                        releasedAt = null
                                    }
                                }
                            }.semantics {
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
                    Icon(tab.icon, tab.label, tint = if (active) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface)
                }
            }
        }
    }
}

@Composable
private fun NavigationLens(
    activeIndex: Int,
    presses: List<MutableInteractionSource>,
) {
    val pressedIndex = presses.map { it.collectIsPressedAsState().value }.indexOfLast { it }
    val lensIndex = if (pressedIndex >= 0) pressedIndex else activeIndex
    if (lensIndex < 0) return
    val target = 8.dp + 60.dp * lensIndex
    val x by animateDpAsState(target, spring(dampingRatio = .78f, stiffness = 450f), label = "glass-tab")
    val growth by animateDpAsState(if (pressedIndex >= 0) 2.dp else 0.dp, spring(stiffness = 600f), label = "glass-tab-press")
    Box(
        Modifier
            .offset { IntOffset((x - growth).roundToPx(), (4.dp - growth).roundToPx()) }
            .size(52.dp + growth * 2)
            .liquidGlass(CircleShape, ExperienceSurfaceRole.Floating, lensMotion = {
                maxOf(growth / 2.dp, kotlin.math.abs((target - x) / 28.dp)).coerceIn(0f, 1f)
            })
            .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = .38f), CircleShape),
    )
}

internal data class AssistantClearance(
    val start: Dp = 0.dp,
    val end: Dp = 0.dp,
    val rowOffset: Dp = 0.dp,
    val topInset: Dp = 0.dp,
    val bottom: Dp = 0.dp,
)

// Pages reserve space for the app's one entry, including while their own controls are in motion.
internal val LocalAssistantClearance = compositionLocalOf { AssistantClearance() }

private enum class AssistantAnchor(
    val alignment: Alignment,
    val edge: WindowInsetsSides,
    val bottom: Boolean = false,
) {
    TOP_END(Alignment.TopEnd, WindowInsetsSides.End),
    TOP_START(Alignment.TopStart, WindowInsetsSides.Start),
    TOP_CENTER(Alignment.TopCenter, WindowInsetsSides.Horizontal),
    BOTTOM_END(Alignment.BottomEnd, WindowInsetsSides.End, bottom = true),
    BOTTOM_START(Alignment.BottomStart, WindowInsetsSides.Start, bottom = true),
}

private val ExperienceComponent.anchor: AssistantAnchor
    get() =
        when (properties["position"]) {
            "top_start" -> AssistantAnchor.TOP_START
            "bottom_start" -> AssistantAnchor.BOTTOM_START
            "bottom_end" -> AssistantAnchor.BOTTOM_END
            "toolbar" -> AssistantAnchor.TOP_CENTER
            else -> AssistantAnchor.TOP_END
        }

@Composable
internal fun assistantClearance(
    assistant: ExperienceComponent,
    measured: IntSize,
): AssistantClearance {
    val anchor = assistant.anchor
    val density = LocalDensity.current
    val insets = WindowInsets.safeDrawing
    val layoutDirection = LocalLayoutDirection.current
    val labeled = !assistant.properties["label"].isNullOrBlank()
    val width =
        with(density) {
            if (measured.width > 0) {
                measured.width.toDp()
            } else if (labeled) {
                148.dp
            } else {
                48.dp
            }
        }
    val height = with(density) { if (measured.height > 0) measured.height.toDp() else 48.dp }
    val windowWidth = LocalWindowInfo.current.containerSize.width
    val safeWidth = with(density) { (windowWidth - insets.getLeft(density, layoutDirection) - insets.getRight(density, layoutDirection)).toDp() }
    val spaceBelow = height + 8.dp
    if (anchor.bottom) return AssistantClearance(bottom = spaceBelow)
    val topInset = 12.dp + spaceBelow
    // Once the remaining row cannot fit two standard targets, secondary controls use the next row.
    if (anchor == AssistantAnchor.TOP_CENTER || safeWidth < 32.dp + width + 8.dp + 104.dp) {
        return AssistantClearance(rowOffset = spaceBelow, topInset = topInset)
    }
    return if (anchor == AssistantAnchor.TOP_START) {
        AssistantClearance(start = width + 8.dp, topInset = topInset)
    } else {
        AssistantClearance(end = width + 8.dp, topInset = topInset)
    }
}

/** Only currently composed targets are registered, keyed by page and instance across moves. */
internal class AssistantReturnFocus {
    val targets = mutableMapOf<String, FocusRequester>()
    var origin: String? = null
    var pending by mutableStateOf(false)
}

internal val LocalAssistantReturnFocus = staticCompositionLocalOf<AssistantReturnFocus?> { null }

@Composable
internal fun BoxScope.FloatingExperienceEntry(
    assistant: ExperienceComponent,
    onOpen: () -> Unit,
    onSizeChanged: (IntSize) -> Unit = {},
) {
    val anchor = assistant.anchor
    val vertical = if (anchor.bottom) WindowInsetsSides.Bottom else WindowInsetsSides.Top
    Box(
        Modifier.align(anchor.alignment).windowInsetsPadding(WindowInsets.safeDrawing.only(vertical + anchor.edge)).padding(
            start = if (anchor.edge == WindowInsetsSides.Start) 16.dp else 0.dp,
            end = if (anchor.edge == WindowInsetsSides.End) 16.dp else 0.dp,
            top = if (anchor.bottom) 0.dp else 12.dp,
            bottom = if (anchor.bottom) 12.dp else 0.dp,
        ),
    ) {
        val entry = remember { FocusRequester() }
        val focus = LocalAssistantReturnFocus.current
        if (focus != null && focus.pending && LocalWindowInfo.current.isWindowFocused) {
            LaunchedEffect(focus, entry) {
                val target = focus.origin?.let(focus.targets::get)
                if (target?.requestFocus(FocusDirection.Enter) != true) entry.requestFocus(FocusDirection.Enter)
                focus.origin = null
                focus.pending = false
            }
        }
        ExperienceEntry(onOpen, Modifier.onSizeChanged(onSizeChanged).focusRequester(entry).focusProperties { canFocus = true }, assistant)
    }
}
