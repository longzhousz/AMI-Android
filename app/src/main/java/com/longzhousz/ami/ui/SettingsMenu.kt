package com.longzhousz.ami.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.longzhousz.ami.R
import com.longzhousz.ami.core.experience.ExperienceLayout
import com.longzhousz.ami.core.experience.ExperiencePage
import com.longzhousz.ami.core.experience.ExperienceSpacing
import com.longzhousz.ami.core.experience.surfaceSlots

internal enum class SettingsSection(
    @param:StringRes val title: Int,
    private val control: String?,
) {
    HOME(R.string.common_settings, "settings_content"),
    ACCOUNTS(R.string.settings_account_section, "settings_account"),
    ASSISTANT(R.string.settings_assistant_section, null),
    LYRICS(R.string.settings_translation_section, "settings_lyrics"),
    LOCAL(R.string.settings_local_section, "settings_local"),
    STORAGE(R.string.settings_storage_section, "settings_storage"),
    MORE(R.string.settings_more, "settings_more"),
    ;

    fun visibleIn(layout: ExperienceLayout): Boolean = layout.hasControl("settings_content") && (control == null || layout.hasControl(control)) && (this != LOCAL || layout.showsSource("local"))
}

@Composable
internal fun SettingsMenu(
    section: SettingsSection,
    onBack: () -> Unit,
    @StringRes backLabel: Int = R.string.settings_back,
    bottomInset: Dp,
    content: LazyListScope.() -> Unit,
) {
    val clearance = LocalAssistantClearance.current
    Column(
        Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)).testTag("settings-${section.name.lowercase(java.util.Locale.ROOT)}"),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (section != SettingsSection.HOME) {
            Row(
                Modifier
                    .widthIn(max = 680.dp)
                    .fillMaxWidth()
                    .padding(start = 16.dp + clearance.start, end = 16.dp + clearance.end, top = 12.dp + clearance.rowOffset, bottom = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ActionIcon(Icons.AutoMirrored.Rounded.ArrowBack, stringResource(backLabel), onBack)
                Text(stringResource(section.title), Modifier.weight(1f), style = MaterialTheme.typography.headlineSmall)
            }
        }
        LazyColumn(
            Modifier.widthIn(max = 680.dp).fillMaxWidth().weight(1f),
            contentPadding =
                PaddingValues(
                    start = 24.dp,
                    end = 24.dp,
                    top = if (section == SettingsSection.HOME) maxOf(12.dp, clearance.topInset) else 0.dp,
                    bottom = 30.dp + bottomInset,
                ),
            verticalArrangement = Arrangement.spacedBy(ExperienceSpacing.Compact.sectionDp.dp),
            content = content,
        )
    }
}

@Composable
internal fun SettingsHome(
    showAccounts: Boolean,
    onListening: () -> Unit,
    onTheme: () -> Unit,
    checkingUpdates: Boolean,
    onCheckUpdates: () -> Unit,
    onSection: (SettingsSection) -> Unit,
    layout: ExperienceLayout = ExperienceLayout(),
) {
    Column(verticalArrangement = Arrangement.spacedBy(ExperienceSpacing.Compact.sectionDp.dp)) {
        layout.settingsHomeGroups(showAccounts).forEach { group ->
            SettingsGroup {
                group.forEachIndexed { index, type ->
                    if (index > 0) SettingsDivider()
                    when (type) {
                        "unavailable" -> {
                            Text(stringResource(R.string.experience_library_component_unavailable), Modifier.padding(16.dp))
                        }

                        "settings_account" -> {
                            SettingRow(Icons.Rounded.PersonOutline, stringResource(R.string.settings_account_section), { onSection(SettingsSection.ACCOUNTS) })
                        }

                        ASSISTANT_SETTINGS -> {
                            SettingRow(Icons.Rounded.AutoAwesome, stringResource(R.string.settings_assistant_section), { onSection(SettingsSection.ASSISTANT) })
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
                            SettingsDivider()
                            SettingRow(Icons.Rounded.MoreHoriz, stringResource(R.string.settings_more), { onSection(SettingsSection.MORE) })
                        }
                    }
                }
            }
        }
    }
}

private const val ASSISTANT_SETTINGS = "settings_assistant"

private val SettingsHomeGroups =
    mapOf(
        "settings_account" to 0,
        ASSISTANT_SETTINGS to 0,
        "settings_listening" to 0,
        "settings_lyrics" to 1,
        "settings_appearance" to 1,
        "settings_local" to 2,
        "settings_storage" to 2,
        "settings_more" to 2,
    )

private fun ExperienceLayout.settingsHomeGroups(showAccounts: Boolean): List<List<String>> {
    val entries = surfaceSlots(ExperiencePage.SETTINGS).map { it.type.replaceFirst("section_", "settings_") }
    val groups = mutableListOf<MutableList<String>>()
    for (type in entries) {
        val group = SettingsHomeGroups[type]
        if (group == null) {
            groups.add(mutableListOf("unavailable"))
            continue
        }
        if (type == "settings_account" && !showAccounts) continue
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
private fun SettingsDivider() {
    HorizontalDivider(Modifier.padding(start = 62.dp, end = 18.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = .52f))
}

@Composable
internal fun ExperienceSettingsCard(onOpen: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(28.dp)
    GlassCard(Modifier.fillMaxWidth()) {
        Row(
            Modifier
                .fillMaxWidth()
                .clip(shape)
                .background(Brush.linearGradient(listOf(colors.primaryContainer.copy(alpha = .76f), colors.tertiaryContainer.copy(alpha = .32f))))
                .clickable(role = Role.Button, onClick = onOpen)
                .heightIn(min = 86.dp)
                .padding(horizontal = 20.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Rounded.EditNote, null, Modifier.size(38.dp), tint = colors.onSurface)
            Text(stringResource(R.string.experience_manage), Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
            Icon(Icons.Rounded.ChevronRight, null, Modifier.size(22.dp), tint = colors.onSurfaceVariant)
        }
    }
}

@Composable
internal fun AssistantVisibilitySetting(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .clip(RoundedCornerShape(18.dp))
            .testTag("settings-assistant-toggle")
            .toggleable(checked, role = Role.Switch, onValueChange = onCheckedChange)
            .padding(horizontal = 18.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(stringResource(R.string.settings_assistant_toggle), Modifier.weight(1f).padding(end = 12.dp), style = MaterialTheme.typography.titleMedium)
        GlassSwitchThumb(checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
internal fun SettingsGroup(content: @Composable ColumnScope.() -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        color = colors.surfaceContainerLow,
        contentColor = colors.onSurface,
        border = BorderStroke(1.dp, colors.outlineVariant.copy(alpha = .55f)),
    ) {
        Column(Modifier.fillMaxWidth(), content = content)
    }
}

@Composable
internal fun SettingsNote(text: String) {
    Text(text, Modifier.padding(horizontal = 6.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}
