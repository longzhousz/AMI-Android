package com.longzhousz.ami

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.longzhousz.ami.ui.AmiTheme
import com.longzhousz.ami.ui.ListeningHours
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ListeningHoursAccessibilityTest {
    @get:Rule val compose = createComposeRule()

    @Test fun aDenseHeatmapExposesAnyActiveSlotInTwoActionsAtLargeFontScale() {
        val hours = List(168) { if (it >= 6 * 24 && it % 24 < 7) 0L else 60_000L }
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                AmiTheme("dark") {
                    Column(Modifier.width(240.dp)) { ListeningHours(hours) { 1f } }
                }
            }
        }
        val chart = compose.onNodeWithContentDescription("星期几与小时的听歌时长分布")

        fun choose(label: String) {
            val actions = chart.fetchSemanticsNode().config[SemanticsActions.CustomActions]
            assertTrue(actions.size <= 31)
            compose.runOnIdle { assertTrue(actions.single { it.label == label }.action()) }
        }
        compose.onNodeWithText("周一 0—1 点 · 1 分钟").assertIsDisplayed()
        choose("查看周日的时段")
        compose.onNodeWithText("周日 7—8 点 · 1 分钟").assertIsDisplayed()
        choose("周日 23 点，1 分钟")
        compose.onNodeWithText("周日 23—24 点 · 1 分钟").assertIsDisplayed()
    }
}
