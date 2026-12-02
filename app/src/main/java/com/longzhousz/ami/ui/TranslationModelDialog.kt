package com.longzhousz.ami.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.longzhousz.ami.core.ModelProvider
import com.longzhousz.ami.core.TranslationModel
import com.longzhousz.ami.core.TranslationModels
import com.longzhousz.ami.data.TranslationModelState

@Composable
internal fun TranslationModelDialog(
    state: TranslationModelState,
    hasKey: Boolean,
    refresh: () -> Unit,
    automaticUpdates: (Boolean) -> Unit,
    select: (String) -> Unit,
    dismiss: () -> Unit,
) {
    var selection by rememberSaveable(state.provider.id) {
        mutableStateOf(state.selection.takeIf { id -> id.startsWith("auto:") || state.models.any { it.id == id } })
    }
    var updates by rememberSaveable(state.provider.id) { mutableStateOf(state.automaticUpdates) }
    var manual by rememberSaveable(state.provider.id) { mutableStateOf(!state.selection.startsWith("auto:")) }
    var custom by rememberSaveable(state.provider.id) { mutableStateOf(state.selection.takeUnless { it.startsWith("auto:") }.orEmpty()) }
    val choices =
        remember(state.models, state.selection, selection) {
            val pending = selection?.takeIf { id -> state.provider.acceptsModel(id) && state.models.none { it.id == id } }?.let { TranslationModel(it) }
            (listOfNotNull(pending) + state.models).sortedBy { it.id != state.selection }
        }
    val selected = selection ?: custom.trim()
    val validSelection =
        if (state.provider == ModelProvider.DEEPSEEK && selection?.startsWith("auto:") == true) {
            runCatching { TranslationModels.resolve(selected, state.models) }.isSuccess
        } else {
            state.provider.acceptsModel(selected)
        }
    var editing by remember { mutableStateOf(false) }
    SettingsEditorDialog(
        dismiss,
        title = "翻译模型",
        editing = editing && manual && selection == null,
        text = { compact ->
            LazyColumn(Modifier.heightIn(max = 520.dp).selectableGroup().testTag("translation-model-dialog")) {
                if (!compact && state.provider.supportsModelList) {
                    item {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .testTag("automatic-model-updates")
                                .toggleable(updates, role = Role.Switch, onValueChange = { updates = it }),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f).padding(end = 8.dp)) {
                                Text("自动更新预设", style = MaterialTheme.typography.titleSmall)
                                Text("保存密钥后，前台每天检查一次", style = MaterialTheme.typography.bodySmall)
                            }
                            Switch(updates, null)
                        }
                        TextButton(refresh, enabled = hasKey && !state.refreshing, contentPadding = PaddingValues(vertical = 8.dp)) {
                            if (state.refreshing) {
                                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                                Spacer(Modifier.width(8.dp))
                            }
                            Text(if (state.refreshing) "正在获取官方列表…" else "立即更新预设")
                        }
                        if (!hasKey) {
                            Text(
                                "保存 ${state.provider.displayName} API Key 后可获取官方列表。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        state.error?.let {
                            Text(
                                it,
                                Modifier.padding(bottom = 8.dp),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                        HorizontalDivider(Modifier.padding(vertical = 8.dp))
                    }
                }
                if (!compact && state.provider == ModelProvider.DEEPSEEK) {
                    item {
                        listOf(TranslationModels.AUTO_FLASH to "自动跟随最新 Flash", TranslationModels.AUTO_PRO to "自动跟随最新 Pro").forEach { (id, label) ->
                            val target = runCatching { TranslationModels.resolve(id, state.models) }.getOrNull()
                            ModelChoice(label, target?.name ?: "官方列表暂未提供此系列", selection == id, target != null) { selection = id }
                        }
                    }
                }
                if (!compact) item { TextButton({ manual = !manual }) { Text(if (manual) "收起手动选择" else "手动选择") } }
                if (manual) {
                    item(key = -1) {
                        if (!compact) ModelChoice("手动输入模型 ID", "保留你的选择，不随预设刷新而切换", selection == null) { selection = null }
                        if (selection == null) {
                            ModelIdField(
                                custom,
                                { custom = it },
                                if (state.provider.models.isEmpty()) "填写推理接入点 ID" else "模型 ID",
                                compact,
                                { editing = it },
                                Modifier.testTag("custom-model-id"),
                                isError = custom.isNotBlank() && !state.provider.acceptsModel(custom.trim()),
                                hint = "使用${state.provider.displayName}支持的模型 ID",
                            )
                        }
                    }
                    if (!compact) {
                        items(choices, key = { it.id }) { model ->
                            ModelChoice(model.name, model.id, selection == model.id) {
                                selection = model.id
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton({
                automaticUpdates(updates)
                select(selected)
            }, enabled = validSelection) { Text("保存") }
        },
        dismissButton = { TextButton(dismiss) { Text("取消") } },
    )
}

@Composable
internal fun ModelChoice(
    title: String,
    subtitle: String,
    selected: Boolean,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = onClick)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected, null, enabled = enabled)
        Column(Modifier.weight(1f).padding(start = 10.dp)) {
            Text(
                title,
                style = MaterialTheme.typography.bodyLarge,
                color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (subtitle != title) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
