package com.longzhousz.ami.data

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.longzhousz.ami.core.*
import com.longzhousz.ami.ui.AmiTheme
import com.longzhousz.ami.ui.ListeningOverview
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate

@RunWith(AndroidJUnit4::class)
class ListeningOverviewTest {
    @get:Rule val compose = createComposeRule()

    @Test fun storyUsesDistinctDatesAndMetricsStayReadableAtDoubleFontSize() {
        val date = LocalDate.of(2026, 5, 12)
        val top = ListeningRank("longest", "夜色", 4_800_000)
        val repeat = ListeningRank("revisit", "雨天里还想听的那一首歌", 600_000)
        var report by mutableStateOf(
            ListeningReport(
                period = ListeningPeriod(ListeningScale.MONTH, date),
                firstDay = date,
                totalMillis = 5_400_000,
                songs = 2,
                days = listOf(ListeningDay(date, 4_800_000, true), ListeningDay(date.plusDays(1), 600_000, true)),
                topSongs = listOf(top, repeat),
                artists = emptyList(),
                albums = emptyList(),
                hours = List(168) { 0L },
                newMillis = 0,
                previousMillis = null,
                artistCount = 2,
                albumCount = 1,
                revisitedTrack = ListeningRevisit(repeat, 2),
            ),
        )
        compose.setContent {
            val density = LocalDensity.current.density
            CompositionLocalProvider(LocalDensity provides Density(density, 2f)) {
                AmiTheme(if (report.incomplete) "dark" else "light") {
                    Column(Modifier.width(320.dp).verticalScroll(rememberScrollState()).padding(horizontal = 24.dp)) {
                        ListeningOverview(report)
                    }
                }
            }
        }
        val story = compose.onNodeWithText("有 2 天，你都听了《雨天里还想听的那一首歌》。")
        story.performScrollTo().assertIsDisplayed()
        val layouts = mutableListOf<TextLayoutResult>()
        story.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        assertFalse(layouts.single().hasVisualOverflow)
        compose.onNode(hasText("听过的艺人") and hasText("2 位")).performScrollTo().assertIsDisplayed()
        compose.onNode(hasText("听过的专辑") and hasText("1 张")).performScrollTo().assertIsDisplayed()
        compose.onNode(hasText("听歌日均") and hasText("45 分钟")).performScrollTo().assertIsDisplayed()
        compose.onNodeWithContentDescription("占位封面", substring = true).assertDoesNotExist()
        compose.runOnIdle { report = report.copy(incomplete = true) }
        compose.onNodeWithText("在已记录的聆听中，有 2 天你听了《雨天里还想听的那一首歌》。").performScrollTo().assertIsDisplayed()
        compose.runOnIdle { report = report.copy(revisitedTrack = null) }
        compose.onNodeWithText("在已记录的聆听中，《夜色》累计 1 小时 20 分，是本期听得最久的歌。").performScrollTo().assertIsDisplayed()
    }
}
