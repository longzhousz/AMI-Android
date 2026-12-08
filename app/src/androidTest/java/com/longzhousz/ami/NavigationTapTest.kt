package com.longzhousz.ami

import android.os.SystemClock
import android.view.ViewConfiguration
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.LayoutDirection
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.longzhousz.ami.ui.AmiTheme
import com.longzhousz.ami.ui.AppNavigation
import com.longzhousz.ami.ui.AppNavigationTab
import com.longzhousz.ami.ui.LocalMotionEnabled
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class NavigationTapTest {
    @get:Rule val compose = createComposeRule()

    @Test fun dragCanReverseBetweenTabsAndCommitsOnlyOnRelease() {
        val page = mutableIntStateOf(AppNavigationTab.LIBRARY.ordinal)
        val direction = mutableStateOf(LayoutDirection.Ltr)
        val navigated = mutableListOf<Int>()
        val refreshed = mutableListOf<Int>()
        val tabs = listOf(AppNavigationTab.LIBRARY, AppNavigationTab.SETTINGS, AppNavigationTab.FAVORITES)
        compose.setContent {
            AmiTheme("light") {
                CompositionLocalProvider(LocalLayoutDirection provides direction.value, LocalMotionEnabled provides true) {
                    AppNavigation(tabs, page.intValue, {
                        page.intValue = it
                        navigated += it
                    }, { refreshed += it })
                }
            }
        }
        val strip = compose.onNodeWithTag("app-navigation")
        val library = compose.onNodeWithContentDescription("曲库")
        val favorites = compose.onNodeWithContentDescription("我喜欢")
        for (rtl in listOf(false, true)) {
            compose.runOnIdle {
                direction.value = if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr
                page.intValue = AppNavigationTab.LIBRARY.ordinal
                navigated.clear()
                refreshed.clear()
            }
            val origin = strip.fetchSemanticsNode().boundsInRoot.topLeft
            val from = library.fetchSemanticsNode().boundsInRoot.center - origin
            val to = favorites.fetchSemanticsNode().boundsInRoot.center - origin

            fun at(fraction: Float): Offset = from + (to - from) * fraction
            strip.performTouchInput {
                down(from)
                moveTo(at(.65f))
            }
            assertLensAt(origin.x + at(.65f).x)
            strip.performTouchInput { moveTo(at(.22f)) }
            assertLensAt(origin.x + at(.22f).x)
            library.assertIsSelected()
            compose.runOnIdle { assertEquals(emptyList<Int>(), navigated) }
            strip.performTouchInput { cancel() }
            library.assertIsSelected()
            compose.runOnIdle { assertEquals(emptyList<Int>(), navigated) }
            strip.performTouchInput { swipe(from, to, durationMillis = 160) }
            favorites.assertIsSelected()
            favorites.performTouchInput { click() }
            compose.runOnIdle {
                assertEquals(listOf(AppNavigationTab.FAVORITES.ordinal, AppNavigationTab.FAVORITES.ordinal), navigated)
                assertEquals(emptyList<Int>(), refreshed)
            }
        }
    }

    private fun assertLensAt(x: Float) {
        val center =
            compose
                .onNodeWithTag("app-navigation-lens", useUnmergedTree = true)
                .fetchSemanticsNode()
                .boundsInRoot.center.x
        assertEquals(x, center, 2f)
    }

    @Test fun refreshUsesTheTouchIntervalWhenNavigationDelaysDeliveryOfTheSecondTap() {
        val page = mutableIntStateOf(AppNavigationTab.SETTINGS.ordinal)
        val navigated = mutableListOf<Int>()
        val refreshed = mutableListOf<Int>()
        compose.setContent {
            AmiTheme("light") {
                AppNavigation(
                    AppNavigationTab.entries,
                    page.intValue,
                    onNavigate = { index ->
                        page.intValue = index
                        navigated += index
                        if (navigated.size == 1) SystemClock.sleep(ViewConfiguration.getDoubleTapTimeout() + 80L)
                    },
                    onRefresh = { refreshed += it },
                )
            }
        }
        compose.onNodeWithContentDescription("曲库").performTouchInput { doubleClick() }
        compose.runOnIdle {
            assertEquals(listOf(AppNavigationTab.LIBRARY.ordinal), navigated)
            assertEquals(listOf(AppNavigationTab.LIBRARY.ordinal), refreshed)
        }
    }
}
