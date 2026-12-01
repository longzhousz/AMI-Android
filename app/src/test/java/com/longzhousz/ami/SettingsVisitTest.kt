package com.longzhousz.ami

import com.longzhousz.ami.core.experience.ExperienceComponent
import com.longzhousz.ami.core.experience.ExperienceLayout
import com.longzhousz.ami.core.experience.ExperiencePage
import com.longzhousz.ami.ui.AppNavigationTab
import com.longzhousz.ami.ui.SettingsSection
import com.longzhousz.ami.ui.SettingsVisit
import com.longzhousz.ami.ui.appNavigationTabs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsVisitTest {
    @Test
    fun repeatedShortcutsKeepTheFirstSourceAndOnlyReplaceTheTarget() {
        val visit = SettingsVisit(1, returnToPlayer = true).open(SettingsSection.ACCOUNTS).open(SettingsSection.ASSISTANT).open(SettingsSection.ACCOUNTS)
        assertEquals(SettingsVisit(1, true, SettingsSection.ACCOUNTS, revision = 3), visit)
        val layout = ExperienceLayout()
        assertEquals(1, visit.returnPage(layout, appNavigationTabs(layout)))
        assertTrue(visit.restorePlayer(layout, songAvailable = true))
        assertFalse(visit.restorePlayer(layout, songAvailable = false))
    }

    @Test
    fun unreachableSourcesUseTheExistingNavigationFallback() {
        val layout = shell("bottom_navigation", "navigation_library", "library_content")
        val visit = SettingsVisit(AppNavigationTab.FAVORITES.ordinal, returnToPlayer = true).open(SettingsSection.ACCOUNTS)
        assertEquals(AppNavigationTab.LIBRARY.ordinal, visit.returnPage(layout, appNavigationTabs(layout)))
        assertFalse(visit.restorePlayer(layout, songAvailable = true))
        assertEquals(AppNavigationTab.LIBRARY.ordinal, SettingsVisit(6, false).returnPage(layout, appNavigationTabs(layout)))
    }

    @Test
    fun emptyLayoutKeepsThePagePositionAvailableToTheRecoveryControls() {
        val layout = shell()
        val visit = SettingsVisit(0, false).open(SettingsSection.ACCOUNTS)
        assertEquals(0, visit.returnPage(layout, appNavigationTabs(layout)))
    }

    private fun shell(vararg controls: String) = ExperienceLayout(mapOf(ExperiencePage.SHELL to controls.map { ExperienceComponent(it, it) }))
}
