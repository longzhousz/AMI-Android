package com.longzhousz.ami

import android.app.Application
import android.net.Uri
import com.longzhousz.ami.core.ErrorCode
import com.longzhousz.ami.core.Song
import com.longzhousz.ami.core.harness.HarnessKernel
import com.longzhousz.ami.data.AgentActions
import com.longzhousz.ami.data.AgentBridge
import com.longzhousz.ami.data.AgentPlaylists
import com.longzhousz.ami.data.AgentProtocol
import com.longzhousz.ami.data.AppDiagnostics
import com.longzhousz.ami.data.LibraryRepository
import com.longzhousz.ami.data.LyricImporter
import com.longzhousz.ami.data.OnlineQueueSelection
import com.longzhousz.ami.data.PersonalDataBackup
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File

class LibraryStateHolder internal constructor(
    private val app: Application,
    internal val repository: LibraryRepository,
    private val scope: CoroutineScope,
    private val playback: PlaybackStateHolder,
    private val online: OnlineStateHolder,
    private val harness: HarnessKernel,
    private val message: (String?) -> Unit,
    private val restoreSettings: (Map<String, String>) -> Unit,
) {
    private val player get() = playback.player
    val bridge = AgentBridge(repository)
    private val agentPlaylists =
        AgentPlaylists(harness, repository.cloud, bridge).also { actions ->
            bridge.playlistDeletionTarget = actions::deletionTarget
        }
    private val _bridgeEnabled = MutableStateFlow(repository.prefs.getBoolean("bridgeEnabled", false))
    val bridgeEnabled = _bridgeEnabled.asStateFlow()
    private val _bridgeAlbum = MutableStateFlow<String?>(null)
    val bridgeAlbum = _bridgeAlbum.asStateFlow()
    val backupBusy = repository.backupBusy.asStateFlow()
    internal val backupNotice = repository.backupNotice.asStateFlow()

    internal fun consumeBackupNotice(notice: Int) {
        repository.backupNotice.compareAndSet(notice, null)
    }

    fun exportData(uri: Uri) =
        backupOperation(ErrorCode.BACKUP_EXPORT) { checkActive ->
            withContext(Dispatchers.IO) {
                val temporary = File.createTempFile("ami-export-", ".json", app.cacheDir)
                try {
                    repository.listeningStats.withFlushedSnapshot {
                        temporary.outputStream().buffered().use { output ->
                            PersonalDataBackup(repository.db, app.cacheDir).write(output, PersonalDataBackup.settings(repository.prefs), checkActive)
                        }
                    }
                    checkActive()
                    app.contentResolver.openOutputStream(uri, "wt").use { output ->
                        checkNotNull(output)
                        temporary.inputStream().use { input ->
                            val buffer = ByteArray(32 * 1024)
                            while (true) {
                                checkActive()
                                val size = input.read(buffer)
                                if (size < 0) break
                                output.write(buffer, 0, size)
                            }
                        }
                    }
                } finally {
                    temporary.delete()
                }
            }
        }

    fun restoreData(uri: Uri) =
        backupOperation(ErrorCode.BACKUP_RESTORE) { checkActive ->
            val settings =
                withContext(Dispatchers.IO) {
                    app.contentResolver.openInputStream(uri).use { input ->
                        checkNotNull(input)
                        PersonalDataBackup(repository.db, app.cacheDir).read(input, checkActive).use { document ->
                            repository.listeningStats.withFlushedSnapshot { document.merge(checkActive) }
                            document.settings
                        }
                    }
                }
            restoreSettings(settings)
            repository.personalDataRevision.value++
            withContext(Dispatchers.IO) {
                repository.lyrics.trim()
                repository.trimCloud()
                repository.reload()
            }
        }

    @Suppress("TooGenericExceptionCaught") // SAF, JSON and SQLite failures share one user-visible boundary.
    private fun backupOperation(
        code: ErrorCode,
        action: suspend (checkActive: () -> Unit) -> Unit,
    ) {
        scope.launch {
            if (!repository.backupBusy.compareAndSet(false, true)) return@launch
            val export = code == ErrorCode.BACKUP_EXPORT
            val caller = currentCoroutineContext()
            try {
                repository.importLock.withLock {
                    // Staging, stream copies and the merge transaction poll the caller. After commit,
                    // finish applying the paired settings even if the originating window has closed.
                    withContext(NonCancellable) { action { caller.ensureActive() } }
                }
                repository.backupNotice.value = if (export) R.string.backup_exported else R.string.backup_restored
            } catch (cancelled: CancellationException) {
                repository.backupNotice.value = if (export) R.string.backup_export_cancelled else R.string.backup_restore_cancelled
                throw cancelled
            } catch (failure: Exception) {
                AppDiagnostics.errors.record(code, failure)
                repository.backupNotice.value = if (export) R.string.backup_export_failed else R.string.backup_restore_failed
            } finally {
                repository.backupBusy.value = false
            }
        }
    }

    private fun persistAction(
        name: String,
        block: suspend () -> Unit,
    ) {
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    block()
                    repository.db.log(name, "user", "success")
                }
            } catch (
                e: CancellationException,
            ) {
                throw e
            } catch (failure: Exception) {
                AppDiagnostics.errors.record(ErrorCode.LIBRARY_WRITE, failure)
                message("保存失败，请检查设备存储空间后重试")
            }
        }
    }

    fun reorder(ids: List<String>) = persistAction("album.reorderTracks") { repository.reorder(ids) }

    fun importLyrics(
        songId: String,
        uri: Uri,
    ) {
        scope.launch {
            try {
                withContext(Dispatchers.IO) { LyricImporter(app, repository).attach(songId, uri) }
                message("歌词已关联到这首歌，重新扫描后仍会保留")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AppDiagnostics.errors.record(ErrorCode.LYRICS_IMPORT, e)
                message("歌词导入失败，请检查文件格式与读取权限")
            }
        }
    }

    fun clearLyrics(song: Song) =
        persistAction("lyrics.restoreAutomatic") {
            repository.db.clearLyrics(song.id)
            repository.reload()
        }

    fun remove(song: Song) {
        player.remove(song.id)
        persistAction("library.remove") { repository.remove(song) }
    }

    internal val agentActions by lazy { AgentActions(this, playback, harness = harness) }

    suspend fun processBridge() = bridge.process(::executeBridge)

    suspend fun confirmBridgePending(
        requestId: String,
        accept: Boolean,
    ) = bridge.confirm(requestId, accept, ::executeBridge)

    private suspend fun executeBridge(
        action: String,
        payload: org.json.JSONObject,
    ): AgentBridge.ActionResult = if (AgentProtocol.isPlaylist(action)) agentPlaylists.execute(action, payload) else agentActions.execute(action, payload)

    fun favorite(song: Song) = persistAction("library.favorite") { repository.favorite(song) }

    fun setBridgeEnabled(enabled: Boolean) {
        if (_bridgeEnabled.value != enabled) bridge.invalidatePlaylistSession()
        repository.prefs
            .edit()
            .putBoolean("bridgeEnabled", enabled)
            .apply()
        _bridgeEnabled.value = enabled
    }

    private val permissionDefaults = AgentProtocol.permissionDefaults
    internal val repositoryForAgent get() = repository
    internal val contextForAgent get() = app
    private val _bridgePermissions = MutableStateFlow(permissionDefaults.mapValues { (key, default) -> repository.prefs.getBoolean(key, default) })
    val bridgePermissions = _bridgePermissions.asStateFlow()
    internal val bridgePending get() = bridge.pendingConfirmations

    fun setBridgePermission(
        key: String,
        allowed: Boolean,
    ) {
        require(key in permissionDefaults)
        if (!allowed) bridge.invalidatePlaylistSession()
        repository.prefs
            .edit()
            .putBoolean(key, allowed)
            .apply()
        _bridgePermissions.value = _bridgePermissions.value + (key to allowed)
    }

    fun setListeningScale(value: com.longzhousz.ami.core.ListeningScale) {
        repository.prefs
            .edit()
            .putString("listeningScale", value.name)
            .apply()
    }

    fun consumeBridgeAlbum(album: String) {
        _bridgeAlbum.compareAndSet(album, null)
    }

    fun setBridgeFolder(uri: Uri) {
        bridge.invalidatePlaylistSession()
        repository.prefs
            .edit()
            .putString("bridgeFolder", uri.toString())
            .apply()
        message("已选择 Agent 交换文件夹")
    }

    fun cleanCache() =
        persistAction("cache.cleanup") {
            val bytes = repository.cleanup()
            message("已清理 ${"%.1f MB".format(java.util.Locale.ROOT, bytes / 1048576.0)}")
        }

    internal fun bridgeTokenConfigured() = bridge.tokenConfigured()

    internal fun openBridgeAlbum(key: String) {
        _bridgeAlbum.value = key
    }

    internal suspend fun cleanBridgePending(): AgentBridge.ActionResult {
        val bytes =
            withContext(Dispatchers.IO) {
                currentCoroutineContext().ensureActive()
                val freed = repository.cleanup()
                currentCoroutineContext().ensureActive()
                val coroutine = currentCoroutineContext()
                repository.onlineCache.cleanup(System.currentTimeMillis(), active = { coroutine.isActive })
                freed
            }
        return AgentBridge.ActionResult(data = JSONObject().put("freedBytes", bytes))
    }

    internal fun refreshBridgeOnlineLibrary() = online.refreshOnlineLibrary()

    internal fun refreshBridgeCloudLikes() = online.refreshCloudLikes(true)

    internal suspend fun cancelBridgeCloudPreparation() = withContext(Dispatchers.Main.immediate) { online.cancelCloudPreparation() }

    internal fun submitAgentDiscovery(
        selection: OnlineQueueSelection,
        session: Long,
    ) = online.submitCloud(selection, session)

    internal fun cancelBridgeTranslation() = playback.cancelTranslation()

    internal fun bridgeRequests() = bridge.requestInfo()

    internal suspend fun clearBridgePending(): AgentBridge.ActionResult {
        withContext(Dispatchers.IO) { repository.listeningStats.clear() }
        return AgentBridge.ActionResult()
    }
}
