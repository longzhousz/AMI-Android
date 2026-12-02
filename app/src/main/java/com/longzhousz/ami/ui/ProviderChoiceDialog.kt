package com.longzhousz.ami.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.longzhousz.ami.core.ModelProvider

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
            LazyColumn(Modifier.heightIn(max = 480.dp).selectableGroup().testTag("model-providers")) {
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
    provider: ModelProvider,
    current: String,
    choose: (String) -> Unit,
    dismiss: () -> Unit,
) {
    var custom by rememberSaveable(provider.id) { mutableStateOf(current.takeUnless { it in provider.models }.orEmpty()) }
    var manual by rememberSaveable(provider.id) { mutableStateOf(current !in provider.models) }
    var chosen by rememberSaveable(provider.id) { mutableStateOf(current) }
    val selection = if (manual) custom.trim() else chosen
    GlassAlertDialog(
        dismiss,
        title = { Text("助手模型") },
        text = {
            LazyColumn(Modifier.heightIn(max = 480.dp).selectableGroup()) {
                item { Text(provider.displayName, style = MaterialTheme.typography.titleSmall) }
                items(provider.models, key = { it }) { id ->
                    ModelChoice(id, id, !manual && chosen == id) {
                        manual = false
                        chosen = id
                    }
                }
                item {
                    ModelChoice("手动输入模型 ID", "使用厂商控制台中的模型或推理接入点 ID", manual) { manual = true }
                    if (manual) {
                        OutlinedTextField(
                            custom,
                            { if (it.length <= 128) custom = it },
                            Modifier.fillMaxWidth(),
                            label = { Text(if (provider.models.isEmpty()) "填写推理接入点 ID" else "模型 ID") },
                            singleLine = true,
                        )
                    }
                }
                if (!provider.supportsTools) {
                    item { Text("此连接支持文字对话与翻译。", style = MaterialTheme.typography.bodySmall) }
                }
            }
        },
        confirmButton = {
            TextButton({
                choose(selection)
                dismiss()
            }, enabled = provider.acceptsModel(selection)) { Text("保存") }
        },
        dismissButton = { TextButton(dismiss) { Text("取消") } },
    )
}
