package com.longzhousz.ami

import android.os.SystemClock
import android.view.ViewConfiguration
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.longzhousz.ami.ui.AmiTheme
import com.longzhousz.ami.ui.AppNavigation
import com.longzhousz.ami.ui.AppNavigationTab
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class NavigationTapTest {
    @get:Rule val compose = createComposeRule()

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
