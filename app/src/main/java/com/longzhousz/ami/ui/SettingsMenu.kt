package com.longzhousz.ami.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.longzhousz.ami.R
import com.longzhousz.ami.core.experience.ExperienceLayout

internal enum class SettingsSection(
    @StringRes val title: Int,
    private val control: String,
) {
    HOME(R.string.common_settings, "settings_content"),
    LYRICS(R.string.settings_translation_section, "settings_lyrics"),
    LOCAL(R.string.settings_local_section, "settings_local"),
    STORAGE(R.string.settings_storage_section, "settings_storage"),
    MORE(R.string.settings_more, "settings_more"),
    ;

    fun visibleIn(layout: ExperienceLayout): Boolean = layout.hasControl("settings_content") && layout.hasControl(control) && (this != LOCAL || layout.showsSource("local"))
}

@Composable
internal fun SettingsMenu(
    section: SettingsSection,
    onBack: () -> Unit,
    experienceEntrySpace: Boolean = false,
    layout: ExperienceLayout = ExperienceLayout(),
    assistant: (@Composable () -> Unit)? = null,
    content: LazyListScope.() -> Unit,
) {
    val assistantOnStart = layout.assistantAtTopStart
    val reserveOverlay = experienceEntrySpace && assistant == null
    val entryWidth = layout.assistantEntryWidth + 16.dp
    val topEntryClearance = if (reserveOverlay) layout.assistantEntryClearance() else 0.dp
    val bottomEntryClearance = if (layout.assistantAtBottom) layout.assistantEntryClearance() else 0.dp
    Column(Modifier.fillMaxSize().testTag("settings-${section.name.lowercase(java.util.Locale.ROOT)}")) {
        if (section == SettingsSection.HOME) {
            if (assistant != null) {
                Row(
                    Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 12.dp),
                    horizontalArrangement = if (assistantOnStart) Arrangement.Start else Arrangement.End,
                ) { assistant() }
            }
        } else {
            Row(
                Modifier.fillMaxWidth().padding(
                    start = if (reserveOverlay && assistantOnStart) entryWidth else 16.dp,
                    end = if (reserveOverlay && !assistantOnStart) entryWidth else 16.dp,
                    top = 12.dp,
                    bottom = 12.dp,
                ),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (assistantOnStart) assistant?.invoke()
                ActionIcon(Icons.Rounded.ArrowBack, stringResource(R.string.settings_back), onBack)
                Text(stringResource(section.title), Modifier.weight(1f), style = MaterialTheme.typography.headlineSmall)
                if (!assistantOnStart) assistant?.invoke()
            }
        }
        LazyColumn(
            Modifier.weight(1f),
            contentPadding =
                PaddingValues(
                    start = 24.dp,
                    end = 24.dp,
                    top = if (section == SettingsSection.HOME) maxOf(12.dp, topEntryClearance + 4.dp) else 0.dp,
                    bottom = 30.dp + bottomEntryClearance,
                ),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            content = content,
        )
    }
}

@Composable
internal fun SettingsHome(
    showAccount: Boolean,
    onAccount: () -> Unit,
    onListening: () -> Unit,
    onTheme: () -> Unit,
    checkingUpdates: Boolean,
    onCheckUpdates: () -> Unit,
    onSection: (SettingsSection) -> Unit,
    layout: ExperienceLayout = ExperienceLayout(),
) {
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        layout.settingsHomeGroups(showAccount).forEach { group ->
            SettingsGroup {
                group.forEach { type ->
                    when (type) {
                        "settings_account" -> {
                            SettingRow(Icons.Rounded.PersonOutline, stringResource(R.string.settings_account), onAccount)
                        }

                        "settings_listening" -> {
                            SettingRow(Icons.Rounded.Insights, stringResource(R.string.settings_listening), onListening)
                        }

                        "settings_lyrics" -> {
                            SettingRow(Icons.Rounded.Lyrics, stringResource(R.string.settings_translation_section), { onSection(SettingsSection.LYRICS) })
                        }

                        "settings_appearance" -> {
                            SettingRow(Icons.Rounded.Palette, stringResource(R.string.settings_theme), onTheme)
                        }

                        "settings_local" -> {
                            SettingRow(Icons.Rounded.LibraryMusic, stringResource(R.string.settings_local_section), { onSection(SettingsSection.LOCAL) })
                        }

                        "settings_storage" -> {
                            SettingRow(Icons.Rounded.Storage, stringResource(R.string.settings_storage_section), { onSection(SettingsSection.STORAGE) })
                        }

                        "settings_more" -> {
                            SettingRow(Icons.Rounded.SystemUpdate, stringResource(R.string.settings_check_updates), onCheckUpdates, trailing = {
                                if (checkingUpdates) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp) else Icon(Icons.Rounded.ChevronRight, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            })
                            SettingRow(Icons.Rounded.MoreHoriz, stringResource(R.string.settings_more), { onSection(SettingsSection.MORE) })
                        }
                    }
                }
            }
        }
    }
}

private val SettingsHomeGroups =
    mapOf(
        "settings_account" to 0,
        "settings_listening" to 0,
        "settings_lyrics" to 1,
        "settings_appearance" to 1,
        "settings_local" to 2,
        "settings_storage" to 2,
        "settings_more" to 2,
    )

private fun ExperienceLayout.settingsHomeGroups(showAccount: Boolean): List<List<String>> {
    val groups = mutableListOf<MutableList<String>>()
    for (component in shell) {
        val type = component.type
        val group = SettingsHomeGroups[type] ?: continue
        if (type == "settings_account" && (!showAccount || !showsSource("netease"))) continue
        if (type == "settings_local" && !showsSource("local")) continue
        val previous = groups.lastOrNull()
        if (previous != null && SettingsHomeGroups[previous.first()] == group) {
            previous.add(type)
        } else {
            groups.add(mutableListOf(type))
        }
    }
    return groups
}

@Composable
internal fun SettingsGroup(content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().liquidGlass(RoundedCornerShape(24.dp)), content = content)
}

@Composable
internal fun SettingsNote(text: String) {
    Text(text, Modifier.padding(horizontal = 6.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}
