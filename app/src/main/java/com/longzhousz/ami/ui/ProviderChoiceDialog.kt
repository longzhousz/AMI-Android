package com.longzhousz.ami.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.longzhousz.ami.core.ModelProvider
import com.longzhousz.ami.core.TranslationModel
import com.longzhousz.ami.data.TranslationModelState

@Composable
internal fun ProviderChoiceDialog(
    current: ModelProvider,
    choose: (ModelProvider) -> Unit,
    dismiss: () -> Unit,
) {
    GlassAlertDialog(
        dismiss,
        title = { Text("模型厂商") },
        text = {
            LazyColumn(
                Modifier.heightIn(max = 480.dp).selectableGroup().testTag("model-providers"),
                state = rememberLazyListState(initialFirstVisibleItemIndex = current.ordinal),
            ) {
                items(ModelProvider.entries.toList(), key = { it.id }) { provider ->
                    ModelChoice(provider.displayName, provider.displayName, current == provider) {
                        choose(provider)
                        dismiss()
                    }
                }
            }
        },
        confirmButton = { TextButton(dismiss) { Text("取消") } },
    )
}

@Composable
internal fun ChatModelChoiceDialog(
    state: TranslationModelState,
    choose: (String, Boolean) -> Unit,
    dismiss: () -> Unit,
) {
    val provider = state.provider
    val current = state.chatModel
    val available =
        remember(provider, state.models) {
            (state.models + provider.models.map { TranslationModel(it) }).distinctBy { it.id }.filter { provider.acceptsModel(it.id) }
        }
    var chosen by rememberSaveable(provider.id) { mutableStateOf(current.takeIf { id -> available.any { it.id == id } }) }
    var manual by rememberSaveable(provider.id) { mutableStateOf(chosen == null) }
    var custom by rememberSaveable(provider.id) { mutableStateOf(if (manual) current else "") }
    val choices =
        remember(available, current, chosen) {
            // A directory refresh may remove a model the user just selected.
            val pending = chosen?.takeIf { id -> available.none { it.id == id } }?.let { TranslationModel(it) }
            (listOfNotNull(pending) + available).sortedBy { it.id != current }
        }
    val selection = if (manual) custom.trim() else chosen.orEmpty()
    val valid = provider.acceptsModel(selection)
    var toolsOverride by rememberSaveable(provider.id, selection) { mutableStateOf<Boolean?>(null) }
    val allowTools = toolsOverride ?: state.allowsChatTools(selection)
    var editing by remember { mutableStateOf(false) }
    SettingsEditorDialog(
        dismiss,
        title = "助手模型",
        editing = editing && manual,
        text = { compact ->
            LazyColumn(Modifier.heightIn(max = 480.dp).testTag("chat-model-dialog")) {
                if (!compact) {
                    item { Text(provider.displayName, style = MaterialTheme.typography.titleSmall) }
                    if (!provider.supportsTools) item { Text("此连接支持文字对话与翻译。", style = MaterialTheme.typography.bodySmall) }
                }
                item(key = -1) {
                    if (!compact) ModelChoice("手动输入模型 ID", "使用厂商控制台中的模型或推理接入点 ID", manual) { manual = true }
                    if (manual) {
                        ModelIdField(
                            custom,
                            { if (it.length <= 128) custom = it },
                            if (provider.models.isEmpty()) "填写推理接入点 ID" else "模型 ID",
                            compact,
                            { editing = it },
                        )
                    }
                }
                if (!compact) {
                    if (provider.supportsTools) {
                        item {
                            PermissionToggle("允许此模型操作 AMI", valid && allowTools, valid) { toolsOverride = it }
                            Text("仅支持文字对话的型号可关闭此项。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    items(choices, key = { it.id }) { model ->
                        ModelChoice(model.name, model.id, !manual && chosen == model.id) {
                            manual = false
                            chosen = model.id
                        }
                    }
                }
            }
        },
        confirmButton = {
            GlassButton({
                choose(selection, allowTools)
                dismiss()
            }, enabled = valid) { Text("保存") }
        },
        dismissButton = { TextButton(dismiss) { Text("取消") } },
    )
}
