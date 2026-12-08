package com.longzhousz.ami.data

import android.content.Context
import android.net.Uri
import androidx.core.content.edit
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import com.longzhousz.ami.core.LibrarySnapshot
import com.longzhousz.ami.core.ModelProvider
import com.longzhousz.ami.core.MotionTempo
import com.longzhousz.ami.core.Song
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteBuffer
import java.security.MessageDigest

data class ImportState(
    val running: Boolean = false,
    val done: Int = 0,
    val total: Int = 0,
    val message: String = "",
    val errors: List<String> = emptyList(),
)

class LibraryRepository internal constructor(
    val context: Context,
    private val beforeSnapshotPublish: ((LibrarySnapshot) -> Unit)? = null,
    cloudFactory: (Context) -> CloudMusic,
) {
    constructor(context: Context) : this(context, cloudFactory = { CloudMusic(it) })

    internal val onlineCache by lazy { OnlineAudioCache(context, budget = { audioCacheLimit.value }) }
    private val cloudHolder = lazy { cloudFactory(context).also { it.clearPlaybackOnlineQueue = playback::clearOnlineQueue } }
    val cloud by cloudHolder

    fun trimCloud() {
        if (cloudHolder.isInitialized()) cloud.trim()
    }

    val db = LibraryDatabase(context)
    internal val localPlaylists = LocalPlaylistStore(db, context)
    val secrets = SecretStore(context)
    internal val modelKeyMutex = Mutex()
    internal val modelCatalog by lazy { TranslationModelCatalog(this) }
    private val providerSecrets = mutableMapOf<ModelProvider, SecretStore>()

    @Synchronized
    internal fun modelSecret(provider: ModelProvider): SecretStore = if (provider == ModelProvider.DEEPSEEK) secrets else providerSecrets.getOrPut(provider) { SecretStore(context, "model-${provider.id}") }

    val prefs = context.getSharedPreferences("ami", Context.MODE_PRIVATE)
    private val _motionTempo = MutableStateFlow(MotionTempo.fromId(prefs.getString(MotionTempo.PREFERENCE_KEY, null)) ?: MotionTempo.Default)
    val motionTempo = _motionTempo.asStateFlow()

    @Synchronized
    fun setMotionTempo(value: MotionTempo) {
        prefs.edit { putString(MotionTempo.PREFERENCE_KEY, value.id) }
        _motionTempo.value = value
    }

    val audioCacheLimit =
        MutableStateFlow(
            prefs
                .getLong("onlineCacheLimit", OnlineAudioCache.DEFAULT_BUDGET)
                .takeIf { it in OnlineAudioCache.LIMITS } ?: OnlineAudioCache.DEFAULT_BUDGET,
        )
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    val playback = PlaybackStore(db, prefs, scope)
    val listeningStats by lazy { ListeningStatsStore(db, scope) }
    val lyrics = LyricStore(db)
    private val _songs = MutableStateFlow<List<Song>>(emptyList())
    val songs = _songs.asStateFlow()
    private val _library = MutableStateFlow(LibrarySnapshot(emptyList()))
    val library = _library.asStateFlow()
    val loading = MutableStateFlow(true)
    val importState = MutableStateFlow(ImportState())
    val importLock = Mutex()
    internal val backupBusy = MutableStateFlow(false)
    internal val backupNotice = MutableStateFlow<Int?>(null)
    internal val personalDataRevision = MutableStateFlow(0L)

    @Volatile private var uiActive = false

    @Volatile private var playbackBusy = false

    @Volatile private var playbackLoading = false
    internal val canDownloadCache get() = !uiActive && !playbackBusy && !importState.value.running
    internal val canMaintainCaches get() = canDownloadCache && !playbackLoading

    fun setUiActive(active: Boolean) {
        uiActive = active
        if (!active) scheduleCacheMaintenance()
    }

    internal fun setPlaybackBusy(
        busy: Boolean,
        loading: Boolean = false,
    ) {
        val wasBusy = playbackBusy || playbackLoading
        playbackBusy = busy
        playbackLoading = loading
        if (wasBusy && !busy && !loading) scheduleCacheMaintenance()
    }

    private fun scheduleCacheMaintenance() {
        scope.launch { if (canMaintainCaches) cloud.maintainAudioCache() }
    }

    val audioDir = File(context.filesDir, "AudioCache").apply { mkdirs() }
    val coverDir = File(context.filesDir, "Covers").apply { mkdirs() }
    private val libraryRequested =
        java.util.concurrent.atomic
            .AtomicBoolean(false)

    fun setAudioCacheLimit(bytes: Long) {
        require(bytes in OnlineAudioCache.LIMITS)
        audioCacheLimit.value = bytes
        prefs.edit().putLong("onlineCacheLimit", bytes).apply()
        scope.launch { onlineCache.cleanup(System.currentTimeMillis()) }
    }

    fun load() {
        if (libraryRequested.compareAndSet(false, true)) {
            scope.launch {
                try {
                    reload()
                } finally {
                    loading.value = false
                }
            }
        }
    }

    @Synchronized fun reload() {
        // A headset, system browser or background import does not need the UI/search snapshot.
        if (!libraryRequested.get()) return
        localPlaylists.invalidate()
        val fresh = db.songSummaries()
        if (fresh != library.value.songs) {
            publishSnapshot(LibrarySnapshot(fresh))
        }
    }

    private fun publishSnapshot(snapshot: LibrarySnapshot) {
        beforeSnapshotPublish?.invoke(snapshot)
        _library.value = snapshot
        _songs.value = snapshot.songs
    }

    fun roots(): Set<String> = prefs.getStringSet("roots", emptySet())!!.toSet()

    fun lyricRoots(): Set<String> = prefs.getStringSet("lyricRoots", emptySet())!!.toSet()

    fun addLyricRoot(uri: Uri) {
        prefs.edit().putStringSet("lyricRoots", lyricRoots() + uri.toString()).apply()
        scan(afterCurrent = true)
    }

    fun forgetLyricRoot(uri: String) {
        prefs.edit().putStringSet("lyricRoots", lyricRoots() - uri).apply()
    }

    fun addRoot(uri: Uri) {
        prefs.edit().putStringSet("roots", roots() + uri.toString()).apply()
        scan(afterCurrent = true)
    }

    fun forgetRoot(uri: String) {
        prefs.edit().putStringSet("roots", roots() - uri).apply()
    }

    fun scan(afterCurrent: Boolean = false) {
        val policy = if (afterCurrent) ExistingWorkPolicy.APPEND_OR_REPLACE else ExistingWorkPolicy.KEEP
        WorkManager.getInstance(context).enqueueUniqueWork("library-import", policy, OneTimeWorkRequestBuilder<ImportWorker>().build())
    }

    fun cancelScan() {
        WorkManager.getInstance(context).cancelUniqueWork("library-import")
    }

    suspend fun favorite(song: Song) = changeFavorite(song.id) { db.toggleFavorite(song.id) }

    suspend fun setFavorite(
        id: String,
        favorite: Boolean,
    ) = changeFavorite(id) { favorite.takeIf { db.favorite(id, it) } }

    private suspend fun changeFavorite(
        id: String,
        write: () -> Boolean?,
    ) = withContext(Dispatchers.IO) {
        // Keep the SQLite result and its snapshot in the same order as reload().
        synchronized(this@LibraryRepository) {
            ensureActive()
            val favorite = write() ?: return@synchronized
            if (!libraryRequested.get()) return@synchronized
            val before = library.value
            val updated = before.withFavorite(id, favorite)
            if (updated !== before) publishSnapshot(updated)
        }
    }

    suspend fun reorder(ids: List<String>) {
        db.reorder(ids)
        reload()
    }

    suspend fun remove(song: Song) {
        db.remove(song.id)
        reload()
    }

    data class CacheInfo(
        val bytes: Long,
        val files: Int,
        val reclaimable: Long,
    )

    internal data class CleanupEstimate(
        val info: CacheInfo,
        val eligibleFiles: Int,
        internal val fingerprint: List<Byte>,
    )

    private data class CachedFile(
        val file: File,
        val bytes: Long = file.length(),
        val modifiedAt: Long = file.lastModified(),
    )

    fun cacheInfo(): CacheInfo {
        val referenced = referencedFiles()
        val files = cacheFiles()
        return CacheInfo(files.sumOf { it.length() }, files.size, files.filter { it.canonicalPath !in referenced }.sumOf { it.length() })
    }

    internal suspend fun estimateCleanup(): CleanupEstimate =
        withContext(Dispatchers.IO) {
            val (estimate, _) = cleanupPlan()
            estimate
        }

    internal suspend fun cleanEstimatedCache(
        estimate: CleanupEstimate,
        allowed: () -> Boolean,
    ): Long? =
        withContext(Dispatchers.IO) {
            importLock.withLock {
                ensureActive()
                if (!allowed() || importState.value.running) return@withLock null
                val (current, files) = cleanupPlan()
                if (current.fingerprint != estimate.fingerprint) return@withLock null
                var freed = 0L
                for (cached in files) {
                    ensureActive()
                    if (!allowed()) break
                    if (cached.file.length() == cached.bytes && cached.file.lastModified() == cached.modifiedAt && cached.file.delete()) {
                        freed += cached.bytes
                    }
                }
                freed
            }
        }

    private fun cleanupPlan(): Pair<CleanupEstimate, List<CachedFile>> {
        val referenced = referencedFiles()
        val all = cacheFiles()
        val eligible = all.filter { it.canonicalPath !in referenced }.sortedBy(File::getPath).map(::CachedFile)
        val info = CacheInfo(all.sumOf(File::length), all.size, eligible.sumOf(CachedFile::bytes))
        val digest = MessageDigest.getInstance("SHA-256")
        val numbers = ByteBuffer.allocate(2 * Long.SIZE_BYTES + Int.SIZE_BYTES)
        eligible.forEach { row ->
            val name = row.file.path.toByteArray(Charsets.UTF_8)
            numbers.clear()
            numbers.putInt(name.size).putLong(row.bytes).putLong(row.modifiedAt)
            digest.update(numbers.array())
            digest.update(name)
        }
        return CleanupEstimate(info, eligible.size, digest.digest().toList()) to eligible
    }

    private fun cacheFiles(): List<File> = listOf(audioDir, coverDir).flatMap { it.listFiles()?.toList().orEmpty() }.filter(File::isFile)

    fun cleanup(): Long {
        check(!importState.value.running) { "请等待导入完成" }
        val referenced = referencedFiles()
        var freed = 0L
        listOf(audioDir, coverDir).forEach { dir ->
            dir.listFiles()?.filter { it.isFile && it.canonicalPath !in referenced }?.forEach {
                val size = it.length()
                if (it.delete()) freed += size
            }
        }
        return freed
    }

    private fun referencedFiles(): Set<String> = db.cachedFileReferences().map { File(it).canonicalPath }.toSet()
}
