package com.longzhousz.ami.ui

import androidx.compose.runtime.saveable.listSaver
import com.longzhousz.ami.core.experience.ExperienceLayout

/** The first source is kept until this visit returns or the user chooses a different app page. */
internal data class SettingsVisit(
    val sourcePage: Int,
    val returnToPlayer: Boolean,
    val section: SettingsSection? = null,
    val revision: Int = 0,
) {
    fun open(section: SettingsSection) = copy(section = section, revision = revision + 1)

    fun returnPage(
        layout: ExperienceLayout,
        tabs: List<AppNavigationTab>,
    ): Int {
        val source =
            if (sourcePage == 6 && (!layout.hasControl("settings_content") || !layout.hasControl("settings_listening"))) {
                AppNavigationTab.SETTINGS.ordinal
            } else {
                sourcePage
            }
        return appPageAfterLayoutChange(layout, tabs, source)
    }

    fun restorePlayer(
        layout: ExperienceLayout,
        songAvailable: Boolean,
    ): Boolean =
        returnToPlayer && songAvailable &&
            (layout.hasControl("player_content") || layout.hasControl("player_close") || layout.hasControl("player_more"))

    companion object {
        val Saver =
            listSaver<SettingsVisit?, Any>(
                save = { visit -> visit?.let { listOf(it.sourcePage, it.returnToPlayer, it.section?.name.orEmpty(), it.revision) }.orEmpty() },
                restore = {
                    val page = it[0] as Int
                    val section = SettingsSection.entries.firstOrNull { section -> section.name == it[2] }
                    if (page in 0..6) SettingsVisit(page, it[1] as Boolean, section, it[3] as Int) else null
                },
            )
    }
}
