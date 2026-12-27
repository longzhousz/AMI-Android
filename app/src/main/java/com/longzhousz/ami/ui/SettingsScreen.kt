package com.longzhousz.ami.ui

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.FactCheck
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.longzhousz.ami.AmiViewModel
import com.longzhousz.ami.R
import com.longzhousz.ami.core.ModelProvider
import com.longzhousz.ami.core.MotionTempo
import com.longzhousz.ami.core.experience.ExperienceLayout
import com.longzhousz.ami.core.isCloudSong
import com.longzhousz.ami.data.AgentBridge
import com.longzhousz.ami.data.AgentProtocol
import com.longzhousz.ami.data.LibraryRepository
import com.longzhousz.ami.data.ManualUpdateCheck
import com.longzhousz.ami.data.OnlineAudioCache
import com.longzhousz.ami.data.TranslationClient
import com.longzhousz.ami.motion.ActionState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun rememberRestoreBackup(model: AmiViewModel): () -> Unit {
    val restore =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) model.library.restoreData(uri)
        }
    return { restore.launch(arrayOf("application/json", "text/plain", "application/octet-stream")) }
}

// Storage and history dialogs load snapshots on entry. Restore only editors that can rebuild their content.
private val settingsDialogSaver =
    Saver<MutableState<String?>, String>(
        save = { it.value?.takeIf { route -> route in setOf("style", "provider", "model", "chatModel", "theme") } },
        restore = { mutableStateOf(it) },
    )

@Suppress("CyclomaticComplexMethod") // The existing settings screen owns its section and dialog navigation.
@Composable
internal fun SettingsScreen(
    model: AmiViewModel,
    onImport: () -> Unit,
    onNotifications: () -> Unit,
    onBridgeFolder: () -> Unit,
    onLyricsFolder: () -> Unit,
    onListening: () -> Unit = {},
    onInstallUpdate: () -> Unit = {},
    settingsVisible: Boolean = true,
    layout: ExperienceLayout = ExperienceLayout(),
    initialSection: SettingsSection = SettingsSection.HOME,
    initialSectionRevision: Int = 0,
    onExitAccountsShortcut: (() -> Unit)? = null,
    onManageExperience: () -> Unit = {},
    bottomInset: Dp = 0.dp,
) {
    val repo = model.repository
    val songs by repo.songs.collectAsStateWithLifecycle()
    val importState by repo.importState.collectAsStateWithLifecycle()
    val theme by model.theme.collectAsStateWithLifecycle()
    var section by rememberSaveable(initialSection, initialSectionRevision) { mutableStateOf(initialSection) }
    var dialog by rememberSaveable(initialSection, initialSectionRevision, saver = settingsDialogSaver) { mutableStateOf<String?>(null) }
    var roots by remember { mutableStateOf(repo.roots()) }
    var lyricRoots by remember { mutableStateOf(repo.lyricRoots()) }
    var lyricCount by remember { mutableIntStateOf(0) }
    var cache by remember { mutableStateOf(LibraryRepository.CacheInfo(0, 0, 0)) }
    var logs by remember { mutableStateOf<List<String>>(emptyList()) }
    val modelState by model.translationModels.state.collectAsStateWithLifecycle()
    val style by model.translationStyle.collectAsStateWithLifecycle()
    val savedKey by model.hasKey.collectAsStateWithLifecycle()
    val configured by model.cloud.configured.collectAsStateWithLifecycle()
    val audioCacheLimit by repo.audioCacheLimit.collectAsStateWithLifecycle()
    val backupBusy by model.library.backupBusy.collectAsStateWithLifecycle()
    val exportBackup =
        rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
            if (uri != null) model.library.exportData(uri)
        }
    val restoreBackup = rememberRestoreBackup(model)
    val signIn = rememberNeteaseLogin(model)
    val scope = rememberCoroutineScope()
    val updates = (LocalContext.current.applicationContext as com.longzhousz.ami.AmiApplication).updates
    val manualUpdate by updates.manualCheck.collectAsStateWithLifecycle()
    val qqMusicAvailable = model.qqMusicKeyConfigured != null
    val showAccounts = model.cloud.direct || qqMusicAvailable
    val showHome = layout.hasControl("settings_content")
    val selectedSection = section.takeIf { it.visibleIn(layout) } ?: SettingsSection.HOME
    val selectedDialog = dialog?.takeIf { showHome && it.availableIn(selectedSection, layout, model.cloud.direct, qqMusicAvailable) }
    LaunchedEffect(section, selectedSection, dialog, selectedDialog) {
        if (section != selectedSection) section = selectedSection
        if (dialog != selectedDialog) dialog = selectedDialog
    }
    UpdatePrompt(
        updates,
        settingsVisible && selectedSection == SettingsSection.HOME && selectedDialog == null && showHome && layout.hasControl("settings_more"),
        onMessage = model::showMessage,
        onInstall = onInstallUpdate,
    )
    LaunchedEffect(selectedSection, importState.running) {
        when (selectedSection) {
            SettingsSection.LOCAL -> {
                roots = repo.roots()
            }

            SettingsSection.LYRICS -> {
                lyricCount = withContext(Dispatchers.IO) { repo.db.lyricsCount() }
                lyricRoots = repo.lyricRoots()
            }

            else -> {
                Unit
            }
        }
    }
    val exitShortcut = onExitAccountsShortcut.takeIf { selectedSection == SettingsSection.ACCOUNTS }

    val backFromSection: () -> Unit = {
        when {
            selectedDialog != null -> dialog = null
            exitShortcut != null -> exitShortcut()
            else -> section = SettingsSection.HOME
        }
    }
    BackHandler(settingsVisible && selectedSection != SettingsSection.HOME, onBack = backFromSection)
    val motion = LocalAmiMotion.current
    AnimatedContent(selectedSection, transitionSpec = { motion.page(targetState != SettingsSection.HOME) }, label = "settings-section") { current ->
        if (current != SettingsSection.HOME && !current.visibleIn(layout)) return@AnimatedContent
        val backLabel = if (current == SettingsSection.ACCOUNTS && exitShortcut != null) R.string.settings_back_source else R.string.settings_back
        SettingsMenu(current, backFromSection, backLabel, bottomInset) {
            when (current) {
                SettingsSection.HOME -> {
                    if (showHome) {
                        item {
                            ExperienceSettingsCard(onManageExperience)
                        }
                        item {
                            SettingsHome(
                                showAccounts,
                                onListening,
                                { dialog = "theme" },
                                manualUpdate == ManualUpdateCheck.CHECKING,
                                updates::checkManually,
                                { section = it },
                                layout,
                            )
                        }
                    }
                }

                SettingsSection.ACCOUNTS -> {
                    item {
                        SettingsGroup {
                            if (model.cloud.direct) {
                                SettingRow(Icons.Rounded.MusicNote, stringResource(R.string.settings_account), { dialog = "neteaseAccount" })
                            }
                            if (qqMusicAvailable) {
                                SettingRow(Icons.Rounded.MusicNote, stringResource(R.string.settings_qq_music_account), { dialog = "qqMusicKey" })
                            }
                        }
                    }
                }

                SettingsSection.ASSISTANT -> {
                    item {
                        val assistantEnabled by model.assistantEnabled.collectAsStateWithLifecycle()
                        SettingsGroup {
                            AssistantVisibilitySetting(assistantEnabled, model::setAssistantEnabled)
                            SettingRow(Icons.Rounded.Hub, "模型厂商 · ${modelState.provider.displayName}", { dialog = "provider" })
                            SettingRow(Icons.Rounded.Tune, "助手模型", {
                                model.refreshModels()
                                dialog = "chatModel"
                            })
                            SettingRow(Icons.Rounded.Key, modelState.provider.credentialLabel(), { dialog = "key" })
                            SettingRow(Icons.Rounded.AutoAwesome, stringResource(R.string.settings_model), {
                                model.refreshModels()
                                dialog = "model"
                            })
                            val connectionTest by model.playback.connectionTest.collectAsStateWithLifecycle()
                            val testing = connectionTest?.sameTranslationConfiguration(modelState) == true
                            SettingRow(
                                Icons.Rounded.NetworkCheck,
                                stringResource(if (testing) R.string.settings_testing else R.string.settings_test),
                                model::testConnection,
                                enabled = !testing && !modelState.updatingKey,
                            )
                            SettingRow(Icons.Rounded.EditNote, stringResource(R.string.settings_style), { dialog = "style" })
                            SettingRow(Icons.Rounded.SmartToy, stringResource(R.string.settings_agent), { dialog = "agent" })
                        }
                    }
                }

                SettingsSection.LYRICS -> {
                    item {
                        SettingsGroup {
                            SettingRow(Icons.Rounded.Lyrics, stringResource(R.string.settings_netease_lyrics), { dialog = "neteaseLyrics" })
                        }
                    }
                }

                SettingsSection.LOCAL -> {
                    item {
                        SettingsGroup {
                            SettingRow(Icons.Rounded.CreateNewFolder, stringResource(R.string.settings_import), onImport)
                            SettingRow(Icons.Rounded.Sync, stringResource(R.string.settings_scan), { if (roots.isNotEmpty()) repo.scan() else onImport() }, trailing = {
                                if (importState.running) CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp) else Icon(Icons.Rounded.ChevronRight, null)
                            })
                            SettingRow(Icons.Rounded.FolderOpen, stringResource(R.string.settings_folders), {
                                roots = repo.roots()
                                dialog = "roots"
                            })
                            SettingRow(Icons.Rounded.NotificationsNone, stringResource(R.string.settings_notifications), onNotifications)
                            if (importState.message.isNotEmpty() && !importState.running) SettingRow(Icons.AutoMirrored.Rounded.FactCheck, stringResource(R.string.settings_import_result), { dialog = "import" })
                        }
                    }
                    item { SettingsNote(stringResource(R.string.settings_local_info, roots.size, songs.size)) }
                }

                SettingsSection.STORAGE -> {
                    item {
                        SettingsGroup {
                            SettingRow(Icons.Rounded.LibraryMusic, stringResource(R.string.settings_cache_limit), { dialog = "audioCacheLimit" })
                            SettingRow(Icons.Rounded.Storage, stringResource(R.string.settings_cache), {
                                scope.launch {
                                    cache = withContext(Dispatchers.IO) { repo.cacheInfo() }
                                    dialog = "cache"
                                }
                            })
                            SettingRow(Icons.Rounded.Devices, stringResource(R.string.handoff_title), model::openHandoff)
                            SettingRow(Icons.Rounded.SaveAlt, stringResource(R.string.backup_title), {
                                if (!backupBusy && !importState.running) dialog = "backup"
                            })
                        }
                    }
                }

                SettingsSection.MORE -> {
                    item {
                        SettingsGroup {
                            SettingRow(Icons.Rounded.Security, stringResource(R.string.settings_privacy), { dialog = "privacy" })
                            SettingRow(Icons.Rounded.History, stringResource(R.string.settings_history), {
                                scope.launch {
                                    logs = withContext(Dispatchers.IO) { repo.db.actionLog() }
                                    dialog = "logs"
                                }
                            })
                        }
                    }
                    item {
                        Text("AMI ${com.longzhousz.ami.BuildConfig.VERSION_NAME}", Modifier.padding(start = 6.dp, top = 8.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
    GlassDialogHost(selectedDialog) { shown ->
        when (shown) {
            "backup" -> {
                GlassAlertDialog(
                    { dialog = null },
                    title = { Text(stringResource(R.string.backup_title)) },
                    text = {
                        Column(Modifier.heightIn(max = 440.dp).verticalScroll(rememberScrollState())) {
                            Text(stringResource(R.string.backup_description))
                        }
                    },
                    confirmButton = {
                        TextButton({
                            dialog = null
                            exportBackup.launch("AMI-backup-${java.time.LocalDate.now()}.json")
                        }, enabled = !backupBusy && !importState.running) { Text(stringResource(R.string.backup_export)) }
                    },
                    dismissButton = {
                        TextButton({
                            dialog = null
                            restoreBackup()
                        }, enabled = !backupBusy && !importState.running) { Text(stringResource(R.string.backup_restore)) }
                    },
                )
            }

            "audioCacheLimit" -> {
                ChoiceDialog(
                    stringResource(R.string.settings_cache_limit),
                    OnlineAudioCache.LIMITS.map { it.toString() to cacheLimitLabel(it) },
                    audioCacheLimit.toString(),
                    {
                        repo.setAudioCacheLimit(it.toLong())
                        dialog = null
                    },
                    { dialog = null },
                    description = stringResource(R.string.settings_cache_limit_info),
                )
            }

            "neteaseAccount" -> {
                GlassAlertDialog(
                    { dialog = null },
                    title = { Text(stringResource(R.string.settings_account)) },
                    text = {
                        Text(
                            if (configured) {
                                stringResource(R.string.settings_logged_in) + "\n\n" + stringResource(R.string.settings_account_actions)
                            } else {
                                stringResource(R.string.settings_sign_in_summary)
                            },
                        )
                    },
                    confirmButton = {
                        TextButton({
                            dialog = null
                            signIn()
                        }) { Text(stringResource(if (configured) R.string.settings_sign_in_again else R.string.settings_sign_in)) }
                    },
                    dismissButton = {
                        if (configured) {
                            TextButton({
                                model.disconnectCloud()
                                dialog = null
                            }) { Text(stringResource(R.string.settings_sign_out)) }
                        } else {
                            TextButton({ dialog = null }) { Text(stringResource(R.string.common_cancel)) }
                        }
                    },
                )
            }

            "neteaseLyrics" -> {
                GlassAlertDialog(
                    { dialog = null },
                    title = { Text(stringResource(R.string.settings_netease_lyrics)) },
                    text = {
                        Column(Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState())) {
                            Text("将 LrcDownload 文件夹整体导入，数字文件名无需修改。AMI 会读取 NCM 内的歌曲 ID，自动找到对应歌词。", style = MaterialTheme.typography.bodyMedium)
                            Text("网易云原目录", Modifier.padding(top = 16.dp), style = MaterialTheme.typography.labelLarge)
                            Text("Android/data/com.netease.cloudmusic/files/LrcDownload", Modifier.padding(top = 6.dp), style = MaterialTheme.typography.bodySmall)
                            Text("Android 11 及以上限制读取其他应用的 Android/data。请先用有权限的文件管理器或电脑，将 LrcDownload 复制到 Music/AMI-Lyrics 等普通文件夹，再在这里选择。", Modifier.padding(top = 12.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text("支持没有扩展名的数字文件、LRC 和网易云 JSON 缓存。原文与已有译文会保存在本机，之后可离线使用。", Modifier.padding(top = 12.dp), style = MaterialTheme.typography.bodySmall)
                            Text("没有歌曲 ID 的音频，可在播放页右上角的歌词选项中手动选择文件。", Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodySmall)
                            Text("已保存 $lyricCount 份 · 已关联 ${songs.count { it.lyricsSource.startsWith("网易云 ·") }} 首", Modifier.padding(top = 16.dp), style = MaterialTheme.typography.labelLarge)
                            lyricRoots.forEach { root ->
                                Text(Uri.decode(Uri.parse(root).lastPathSegment.orEmpty()), Modifier.padding(top = 10.dp), style = MaterialTheme.typography.bodySmall)
                                TextButton({
                                    repo.forgetLyricRoot(root)
                                    lyricRoots = repo.lyricRoots()
                                }) { Text("停止扫描此歌词文件夹") }
                            }
                            if (lyricRoots.isNotEmpty()) {
                                TextButton({
                                    repo.scan()
                                    dialog = null
                                }, enabled = !importState.running) { Text("重新扫描并匹配歌词") }
                            }
                        }
                    },
                    confirmButton = {
                        TextButton({
                            dialog = null
                            onLyricsFolder()
                        }, enabled = !importState.running) { Text("选择歌词文件夹") }
                    },
                    dismissButton = { TextButton({ dialog = null }) { Text(stringResource(R.string.common_done)) } },
                )
            }

            "key" -> {
                ModelKeyDialog(modelState.provider, savedKey, model::saveProviderKey) { dialog = null }
            }

            "model" -> {
                TranslationModelDialog(
                    modelState,
                    savedKey,
                    { model.refreshModels(force = true) },
                    model::setAutomaticModelUpdates,
                    {
                        model.selectTranslationModel(it)
                        dialog = null
                    },
                    { dialog = null },
                )
            }

            "provider" -> {
                ProviderChoiceDialog(modelState.provider, model::selectModelProvider) { dialog = null }
            }

            "chatModel" -> {
                ChatModelChoiceDialog(modelState, model::selectChatModel) { dialog = null }
            }

            "theme" -> {
                AppearanceDialog(theme, repo.motionTempo.collectAsStateWithLifecycle().value, model::setTheme, repo::setMotionTempo) { dialog = null }
            }

            "style" -> {
                var draft by rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue(style)) }
                var focused by remember { mutableStateOf(false) }
                SettingsEditorDialog(
                    dismiss = { dialog = null },
                    title = stringResource(R.string.settings_style),
                    editing = focused,
                    confirmButton = {
                        TextButton({
                            model.setTranslationStyle(draft.text)
                            dialog = null
                        }, enabled = draft.text.isNotBlank()) { Text("保存") }
                    },
                    dismissButton = { TextButton({ dialog = null }) { Text(stringResource(R.string.common_cancel)) } },
                ) { compact ->
                    TranslationStyleEditor(draft, { draft = it }, compact, { focused = it })
                }
            }

            "roots" -> {
                GlassAlertDialog({ dialog = null }, title = { Text("音乐文件夹") }, text = {
                    LazyColumn {
                        if (roots.isEmpty()) item { Text("还没有添加文件夹") }
                        roots.forEach { root ->
                            item {
                                Column(Modifier.padding(vertical = 8.dp)) {
                                    Text(Uri.decode(Uri.parse(root).lastPathSegment.orEmpty()), style = MaterialTheme.typography.bodyMedium)
                                    TextButton({
                                        repo.forgetRoot(root)
                                        roots = repo.roots()
                                    }) { Text("停止扫描此文件夹") }
                                }
                            }
                        }
                        item { Text("停止扫描后，已导入的音乐仍会保留。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    }
                }, confirmButton = {
                    TextButton({
                        dialog = null
                        onImport()
                    }) { Text("添加文件夹") }
                }, dismissButton = { TextButton({ dialog = null }) { Text(stringResource(R.string.common_done)) } })
            }

            "import" -> {
                InfoDialog("最近导入结果", importState.message + if (importState.errors.isEmpty()) "\n\n没有发现问题。" else "\n\n" + importState.errors.joinToString("\n"), { dialog = null })
            }

            "cache" -> {
                GlassAlertDialog(
                    { dialog = null },
                    title = { Text(stringResource(R.string.settings_cache)) },
                    text = {
                        Column(Modifier.heightIn(max = 440.dp).verticalScroll(rememberScrollState())) {
                            Text(stringResource(R.string.settings_cache_info, megabytes(cache.bytes), cache.files, megabytes(cache.reclaimable)))
                        }
                    },
                    confirmButton = {
                        TextButton({
                            scope.launch {
                                model.library.cleanCache()
                                dialog = null
                            }
                        }, enabled = !importState.running && cache.reclaimable > 0) { Text("清理未引用缓存") }
                    },
                    dismissButton = { TextButton({ dialog = null }) { Text(stringResource(R.string.common_close)) } },
                )
            }

            "logs" -> {
                InfoDialog(stringResource(R.string.settings_history), stringResource(R.string.settings_history_summary) + "\n\n" + logs.joinToString("\n\n").ifBlank { "还没有操作记录" }, { dialog = null })
            }

            "agent" -> {
                AgentDialog(model, onBridgeFolder, { dialog = null })
            }

            "qqMusicKey" -> {
                QqMusicKeyDialog(model) { dialog = null }
            }

            "privacy" -> {
                InfoDialog(stringResource(R.string.settings_privacy), stringResource(R.string.settings_privacy_body) + if (com.longzhousz.ami.BuildConfig.BUILD_TYPE == "cloudPreview") "\n\n电脑连接试验包的搜索、歌单和播放请求经你选择的电脑连接端发送到网易云，开放平台凭证只在电脑保存，连接码在 Android 加密保存。" else "", { dialog = null })
            }
        }
    }
}

private fun String.availableIn(
    section: SettingsSection,
    layout: ExperienceLayout,
    cloudDirect: Boolean,
    qqMusicAvailable: Boolean,
): Boolean =
    when (this) {
        "neteaseAccount" -> section == SettingsSection.ACCOUNTS && cloudDirect
        "qqMusicKey" -> section == SettingsSection.ACCOUNTS && qqMusicAvailable
        "theme" -> section == SettingsSection.HOME && layout.hasControl("settings_appearance")
        "neteaseLyrics" -> section == SettingsSection.LYRICS
        "key", "provider", "chatModel", "model", "style", "agent" -> section == SettingsSection.ASSISTANT
        "roots", "import" -> section == SettingsSection.LOCAL
        "backup", "audioCacheLimit", "cache" -> section == SettingsSection.STORAGE
        "logs", "privacy" -> section == SettingsSection.MORE
        else -> false
    }

private fun ModelProvider.credentialLabel() = if (this == ModelProvider.SPARK) "讯飞星火 APIPassword" else "$displayName API Key"

@Composable
internal fun TranslationStyleEditor(
    draft: TextFieldValue,
    onChange: (TextFieldValue) -> Unit,
    compact: Boolean,
    onFocus: (Boolean) -> Unit,
) {
    val title = stringResource(R.string.settings_style)
    val scroll = rememberScrollState()
    Column(if (compact) Modifier else Modifier.verticalScroll(scroll)) {
        if (!compact) Text("每行一个要求，越靠前优先级越高。修改风格后会生成新的翻译。", style = MaterialTheme.typography.bodySmall)
        OutlinedTextField(
            draft,
            { if (it.text.length <= 3000) onChange(it) },
            Modifier
                .fillMaxWidth()
                .padding(top = if (compact) 0.dp else 12.dp)
                .onFocusChanged { onFocus(it.isFocused) }
                .semantics { contentDescription = title },
            shape = GlassFieldShape,
            colors = glassFieldColors(),
            minLines = if (compact) 1 else 3,
            maxLines = 10,
        )
        if (!compact) TextButton({ onChange(TextFieldValue(TranslationClient.DEFAULT_STYLE)) }) { Text("恢复默认风格") }
    }
}

@Composable
internal fun ModelKeyDialog(
    provider: ModelProvider,
    savedKey: Boolean,
    persist: suspend (ModelProvider, String) -> Boolean,
    onDismiss: () -> Unit,
) {
    key(provider) {
        CredentialDialog(
            title = provider.credentialLabel(),
            label = if (provider == ModelProvider.SPARK) "粘贴该服务的 APIPassword" else stringResource(R.string.experience_key_input),
            savedKey = savedKey,
            failureMessage = "保存失败，请重试",
            persist = { persist(provider, it) },
            onDismiss = onDismiss,
        ) {
            Text(stringResource(if (savedKey) R.string.settings_saved_key else R.string.settings_key_not_saved), style = MaterialTheme.typography.titleSmall)
            Text(if (provider.supportsModelList) stringResource(R.string.settings_key_summary) else "用于${provider.displayName}的助手与歌词翻译", Modifier.padding(top = 12.dp), style = MaterialTheme.typography.bodyMedium)
            Text(stringResource(R.string.experience_key_privacy), style = MaterialTheme.typography.bodyMedium)
            Text(stringResource(R.string.settings_test_info), Modifier.padding(top = 12.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun QqMusicKeyDialog(
    model: AmiViewModel,
    onDismiss: () -> Unit,
) {
    val configured = model.qqMusicKeyConfigured ?: return
    val savedKey by configured.collectAsStateWithLifecycle()
    CredentialDialog(
        title = stringResource(R.string.settings_qq_music_skills),
        label = stringResource(R.string.experience_key_input),
        savedKey = savedKey,
        failureMessage = stringResource(R.string.settings_qq_music_save_failed),
        persist = model::saveQqMusicKey,
        onDismiss = onDismiss,
        maxLength = 256,
        fieldTag = "qq-music-key-input",
    ) { saving ->
        Text(stringResource(R.string.settings_qq_music_summary), style = MaterialTheme.typography.bodyMedium)
        TextButton(model::openQqMusicSkillsPage, enabled = !saving, modifier = Modifier.heightIn(min = 48.dp)) {
            Text(stringResource(R.string.settings_qq_music_get_key))
        }
        Text(stringResource(if (savedKey) R.string.settings_saved_key else R.string.settings_key_not_saved), style = MaterialTheme.typography.titleSmall)
    }
}

@Composable
private fun CredentialDialog(
    title: String,
    label: String,
    savedKey: Boolean,
    failureMessage: String,
    persist: suspend (String) -> Boolean,
    onDismiss: () -> Unit,
    maxLength: Int = Int.MAX_VALUE,
    fieldTag: String = "model-key-input",
    introduction: @Composable (saving: Boolean) -> Unit,
) {
    var key by remember { mutableStateOf("") }
    var state by remember { mutableStateOf(ActionState.Idle) }
    var removing by remember { mutableStateOf(false) }
    val saving = state.merged
    var focused by remember { mutableStateOf(false) }
    val dismiss = {
        key = ""
        onDismiss()
    }
    val scope = rememberCoroutineScope()
    val save: (String) -> Unit = { value ->
        // Read current state here, even for two callbacks from the same rendered frame.
        if (!state.merged) {
            removing = value.isEmpty()
            state = ActionState.Pending
            scope.launch {
                val saved =
                    try {
                        persist(value)
                    } catch (cancel: CancellationException) {
                        throw cancel
                    } catch (_: Exception) {
                        false
                    }
                if (saved) {
                    state = ActionState.Success
                    dismiss()
                } else {
                    state = ActionState.Retry
                }
            }
        }
    }
    SettingsEditorDialog(
        dismiss = { if (!saving) dismiss() },
        title = title,
        editing = focused,
        confirmButton = {
            GlassActionButton(
                stringResource(R.string.experience_key_save),
                "保存中",
                if (removing) ActionState.Idle else state,
                enabled = key.isNotBlank() && !saving,
                retry = "重新保存",
            ) { save(key) }
        },
        dismissButton = { TextButton(dismiss, enabled = !saving) { Text(stringResource(R.string.common_cancel)) } },
    ) { compact ->
        val scroll = rememberScrollState()
        Column(if (compact) Modifier else Modifier.heightIn(max = 440.dp).verticalScroll(scroll)) {
            if (!compact) introduction(saving)
            CredentialField(
                key,
                title,
                label,
                fieldTag,
                compact,
                saving,
                error = failureMessage.takeIf { state == ActionState.Retry },
                onFocus = { focused = it },
            ) {
                if (!state.merged && it.length <= maxLength) {
                    key = it
                    state = ActionState.Idle
                }
            }
            if (!compact && savedKey) {
                TextButton({ save("") }, enabled = !saving) { Text(if (removing && saving) "删除中" else stringResource(R.string.experience_key_remove)) }
            }
        }
    }
}

@Composable
private fun CredentialField(
    key: String,
    title: String,
    label: String,
    fieldTag: String,
    compact: Boolean,
    saving: Boolean,
    error: String?,
    onFocus: (Boolean) -> Unit,
    edit: (String) -> Unit,
) {
    val keyboard = LocalSoftwareKeyboardController.current
    val focus = LocalFocusManager.current
    val failed = error != null
    OutlinedTextField(
        key,
        edit,
        Modifier
            .testTag(fieldTag)
            .fillMaxWidth()
            .padding(top = if (compact) 0.dp else 12.dp)
            .onFocusChanged { onFocus(it.isFocused) }
            .then(if (compact) Modifier.semantics { contentDescription = "$title 密钥" } else Modifier),
        label = if (compact) null else ({ Text(label) }),
        enabled = !saving,
        isError = failed,
        supportingText = if (error != null && !compact) ({ Text(error) }) else null,
        shape = GlassFieldShape,
        colors = glassFieldColors(),
        trailingIcon = {
            GlassFieldClearButton(key.isNotEmpty() && !saving, "清空输入的密钥") {
                edit("")
            }
        },
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false, imeAction = ImeAction.Done),
        keyboardActions =
            KeyboardActions(onDone = {
                keyboard?.hide()
                focus.clearFocus()
            }),
        singleLine = true,
    )
}

@Composable private fun AgentDialog(
    model: AmiViewModel,
    onFolder: () -> Unit,
    onDismiss: () -> Unit,
) {
    val enabled by model.bridgeEnabled.collectAsStateWithLifecycle()
    val permissions by model.bridgePermissions.collectAsStateWithLifecycle()
    val pending by model.library.bridgePending.collectAsStateWithLifecycle()
    var token by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    GlassAlertDialog(onDismiss, title = { Text(stringResource(R.string.settings_agent)) }, text = {
        Column(Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState())) {
            Text(stringResource(R.string.settings_agent_summary), style = MaterialTheme.typography.bodyMedium)
            Text("应用在前台时，每 3 秒检查交换文件夹。请求需携带令牌，操作记录仅保存在本机。", Modifier.padding(top = 12.dp), style = MaterialTheme.typography.bodySmall)
            PermissionToggle("启用外部调用", enabled, true, model::setBridgeEnabled)
            TextButton(onFolder) {
                Icon(Icons.Rounded.FolderOpen, null)
                Spacer(Modifier.width(8.dp))
                Text("选择交换文件夹")
            }
            TextButton({ scope.launch { token = withContext(Dispatchers.IO) { model.bridge.newToken() } } }) { Text("生成 / 重置令牌") }
            token?.let { value ->
                Text("仅在此处显示一次，请妥善保存。重置后旧令牌失效。", style = MaterialTheme.typography.labelSmall)
                androidx.compose.foundation.text.selection
                    .SelectionContainer { Text(value, Modifier.padding(vertical = 8.dp), style = MaterialTheme.typography.bodySmall) }
            }
            val labels =
                mapOf(
                    "agentPlayback" to "控制播放",
                    "agentQueue" to "编排当前队列",
                    "agentReorder" to "调整曲序",
                    "agentTranslation" to "翻译与歌词",
                    "agentCache" to "读取缓存统计",
                    "agentOnline" to "读取网易云与红心",
                    "agentLibrary" to "曲库与本地红心",
                    "agentStats" to "聆听统计",
                    "agentPlaylists" to "编辑自建歌单",
                    "agentCancel" to "取消其他自动化请求",
                )
            AgentProtocol.permissionDefaults.forEach { (key, default) ->
                val allowed = permissions[key] ?: default
                PermissionToggle(labels.getValue(key), allowed, enabled) { model.setBridgePermission(key, it) }
            }
            pending.forEach { request ->
                key(request.requestId) {
                    AgentPendingRow(request) { accept ->
                        scope.launch { model.confirmBridgePending(request.requestId, accept) }
                    }
                }
            }
            Text("删除缓存、清除统计仍需确认；登录、文件夹授权、令牌、备份和 API Key 只能在这里操作。令牌不会出现在结果或日志中。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }, confirmButton = { TextButton(onDismiss) { Text(stringResource(R.string.common_done)) } })
}

@Composable
internal fun PermissionToggle(
    label: String,
    checked: Boolean,
    enabled: Boolean,
    change: (Boolean) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(checked, enabled = enabled, role = Role.Switch, onValueChange = change),
        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
    ) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        GlassSwitchThumb(checked, enabled, change)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AgentPendingRow(
    request: AgentBridge.PendingConfirmation,
    onDecision: (Boolean) -> Unit,
) {
    val action =
        when (request.action) {
            "cache.cleanupApply" -> R.string.settings_agent_confirm_cache
            "online.cache.cleanupApply" -> R.string.settings_agent_confirm_online_cache
            "stats.clear" -> R.string.settings_agent_confirm_stats
            "playlist.delete" -> R.string.settings_agent_confirm_playlist
            else -> null
        }?.let { stringResource(it) } ?: request.action
    val objectName = request.label?.let { "$action · $it" } ?: action
    Text(stringResource(R.string.settings_agent_pending, objectName), Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodyMedium)
    Text(request.requestId, style = MaterialTheme.typography.bodySmall)
    FlowRow {
        val confirm = stringResource(R.string.settings_agent_confirm_object, objectName)
        val reject = stringResource(R.string.settings_agent_reject_object, objectName)
        TextButton({ onDecision(true) }, Modifier.heightIn(min = 48.dp).semantics { contentDescription = confirm }) {
            Text(stringResource(R.string.experience_confirm))
        }
        TextButton({ onDecision(false) }, Modifier.heightIn(min = 48.dp).semantics { contentDescription = reject }) {
            Text(stringResource(R.string.settings_agent_reject))
        }
    }
}

@Composable private fun AppearanceDialog(
    theme: String,
    tempo: MotionTempo,
    onTheme: (String) -> Unit,
    onTempo: (MotionTempo) -> Unit,
    onDismiss: () -> Unit,
) {
    GlassAlertDialog(onDismiss, title = { Text(stringResource(R.string.settings_theme)) }, text = {
        Column(Modifier.heightIn(max = 440.dp).verticalScroll(rememberScrollState())) {
            Text(stringResource(R.string.settings_color_theme), style = MaterialTheme.typography.titleSmall)
            Column(Modifier.selectableGroup()) {
                listOf("system" to R.string.settings_system, "light" to R.string.settings_light, "dark" to R.string.settings_dark).forEach { (value, label) ->
                    GlassChoiceRow(stringResource(label), theme == value) { onTheme(value) }
                }
            }
            Text(stringResource(R.string.settings_motion_tempo), Modifier.padding(top = 12.dp), style = MaterialTheme.typography.titleSmall)
            Column(Modifier.selectableGroup()) {
                GlassChoiceRow(stringResource(R.string.settings_motion_default), tempo == MotionTempo.Default) { onTempo(MotionTempo.Default) }
                GlassChoiceRow(stringResource(R.string.settings_motion_quick), tempo == MotionTempo.Quick) { onTempo(MotionTempo.Quick) }
            }
        }
    }, confirmButton = { TextButton(onDismiss) { Text(stringResource(R.string.common_done)) } })
}

@Composable private fun ChoiceDialog(
    title: String,
    choices: List<Pair<String, String>>,
    selected: String,
    onChoice: (String) -> Unit,
    onDismiss: () -> Unit,
    description: String? = null,
) {
    GlassAlertDialog(onDismiss, title = { Text(title) }, text = {
        Column(Modifier.heightIn(max = 440.dp).verticalScroll(rememberScrollState()).selectableGroup()) {
            if (description != null) Text(description, Modifier.padding(bottom = 12.dp), style = MaterialTheme.typography.bodyMedium)
            choices.forEach { (value, label) ->
                GlassChoiceRow(label, selected == value) { onChoice(value) }
            }
        }
    }, confirmButton = { TextButton(onDismiss) { Text(stringResource(R.string.common_cancel)) } })
}

@Composable private fun InfoDialog(
    title: String,
    text: String,
    onDismiss: () -> Unit,
) {
    GlassAlertDialog(onDismiss, title = { Text(title) }, text = { LazyColumn(Modifier.heightIn(max = 470.dp)) { item { Text(text, style = MaterialTheme.typography.bodyMedium) } } }, confirmButton = { TextButton(onDismiss) { Text(stringResource(R.string.common_close)) } })
}

private fun megabytes(bytes: Long) = "%.1f MB".format(java.util.Locale.getDefault(), bytes / 1048576.0)

private fun cacheLimitLabel(bytes: Long) = if (bytes >= 1024L * 1024 * 1024) "${bytes / (1024L * 1024 * 1024)} GB" else "${bytes / (1024 * 1024)} MB"
