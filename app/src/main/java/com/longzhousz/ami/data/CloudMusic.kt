package com.longzhousz.ami.data

import android.content.Context
import android.database.sqlite.SQLiteException
import android.os.SystemClock
import android.util.AtomicFile
import android.util.LruCache
import com.longzhousz.ami.core.*
import com.longzhousz.ami.core.harness.PlaylistSummary
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URI
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

internal class StaleOnlineAccount : IllegalStateException()

internal data class NeteasePlaylistEdit(
    val session: Long,
    val playlist: PlaylistSummary,
    val deleted: Boolean,
)

/** Direct phone login by default; cloudPreview retains the older paired-PC experiment. */
class CloudMusic internal constructor(
    private val context: Context,
    val direct: Boolean,
    web: NeteaseTransport,
    cache: OnlineAudioCache? = null,
    queuePath: File = File(context.noBackupFilesDir, "netease-queue.json"),
    private val accountKeyOverride: (() -> String?)? = null,
) {
    constructor(context: Context, direct: Boolean = com.longzhousz.ami.BuildConfig.BUILD_TYPE != "cloudPreview") : this(context, direct, NeteaseTransport())

    private val account = NeteaseAccount(context, web)
    private val playlistEdits = MutableSharedFlow<NeteasePlaylistEdit>()
    internal val playlistChanges = playlistEdits.asSharedFlow()
    internal val neteasePlaylists by lazy {
        NeteasePlaylistGateway(
            openSession = { caller, checkAccess ->
                requireAgentAccount(caller.account)
                account.playlistSession(caller.account, authorize = {
                    checkAccess()
                    requireAgentAccount(caller.account)
                }) { response ->
                    page(response, cacheArtwork = false).tracks.map { it.harnessCandidate(caller.account) }
                }
            },
            creates = NeteasePlaylistCreateJournal(AtomicFile(File(context.noBackupFilesDir, "netease-playlist-receipts.json"))),
            invalidate = ::invalidateAgentPlaylist,
            publish = { session, playlist, deleted -> playlistEdits.emit(NeteasePlaylistEdit(session, playlist, deleted)) },
        )
    }
    private val audioCache by lazy { cache ?: (context.applicationContext as com.longzhousz.ami.AmiApplication).repository.onlineCache }
    private val authLock = Any()
    private val accountChanges = Mutex()
    private val agentAccountLock = Any()
    private var changingAccount = false

    @Volatile private var bypassCacheId: String? = null

    @Volatile internal var recoveringAudio: String? = null

    @Volatile internal var playbackFailure: Pair<String, String>? = null

    private fun cacheAccount(): String = synchronized(authLock) { account.accountKey().also { audioCache.switchAccount(it) } }

    private val secret = SecretStore(context, "netease-connection")
    private val queueFile = AtomicFile(queuePath)
    private val legacyQueueLock = Mutex()
    private var queueAccountRevision = 0L
    private var queueOwner: OnlineQueueOwner? = null
    internal var clearPlaybackOnlineQueue: suspend () -> Unit = {}
    private val closer = Dispatchers.IO.limitedParallelism(1)
    val configured = MutableStateFlow(if (direct) account.configured() else secret.configured())
    private val queueCatalog = MutableStateFlow<Map<String, Song>>(emptyMap())
    val catalog = queueCatalog.asStateFlow()
    val likes get() = account.likes.state
    val likesRevision = MutableStateFlow(0L)
    private val queueRadio = MutableStateFlow<String?>(null)
    val radio = queueRadio.asStateFlow()
    private val adoptedQueue = MutableStateFlow<OnlineQueue?>(null)
    internal val playbackQueue = adoptedQueue.asStateFlow()
    internal val activeQueue get() = adoptedQueue.value

    /** SHA-256 of the signed-in uid; null when this build or session has no NetEase account. */
    private fun currentAccountKey(): String? =
        if (accountKeyOverride != null) {
            accountKeyOverride.invoke()
        } else if (direct) {
            runCatching { account.accountKey() }.getOrNull()
        } else {
            null
        }

    private suspend fun clearQueue() =
        withContext(Dispatchers.IO) {
            synchronized(agentAccountLock) {
                queueAccountRevision++
                queueOwner?.revoke()
                queueOwner = null
                publishQueue(null, emptyMap())
            }
            legacyQueueLock.withLock { queueFile.delete() }
            try {
                clearPlaybackOnlineQueue()
            } catch (failure: SQLiteException) {
                // The revoked owner cannot write again. Cold recovery also verifies the account.
                AppDiagnostics.errors.record(ErrorCode.ONLINE_QUEUE, failure)
            }
        }

    private val _audioQuality = MutableStateFlow<Map<String, AudioQuality>>(emptyMap())
    val audioQuality = _audioQuality.asStateFlow()

    @Synchronized private fun rememberQuality(
        session: Long,
        value: AudioQuality,
    ) {
        if (session != likes.value.session) throw CancellationException("网易云账号已变化")
        val next = audioQuality.value.toMutableMap()
        next.remove(value.id)
        next[value.id] = value
        while (next.size > 4) next.remove(next.keys.first())
        _audioQuality.value = next
    }

    @Synchronized private fun clearQuality() {
        _audioQuality.value = emptyMap()
    }

    private val lyricCache = LinkedHashMap<String, SongLyrics>(8, .75f, true)
    private var lyricBytes = 0

    // Search/playlists keep one page per tab. Stable album metadata has a separate 1 MiB LRU;
    // it survives visiting other albums, but adds no disk files or background refresh work.
    private val albumCovers =
        object : LinkedHashMap<String, String>(512, .75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?) = size > 512
        }

    private val pages = arrayOfNulls<Pair<String, CloudTracks>>(2)
    private var pagesSession = likes.value.session
    private var favoritesPageRevision = likesRevision.value

    private data class CachedTrackPage(
        val page: CloudTracks,
        val at: Long = SystemClock.elapsedRealtime(),
    )

    private fun trackPageCache(maxBytes: Int) =
        object : LruCache<String, CachedTrackPage>(maxBytes) {
            override fun sizeOf(
                key: String,
                value: CachedTrackPage,
            ) = 128 + key.length * 2 +
                value.page.tracks.sumOf {
                    384 + 2 * (
                        it.id.length + it.originalId.length + it.title.length + it.artist.length + it.album.length +
                            (it.cover?.length ?: 0) + (it.primaryArtistId?.length ?: 0) + (it.primaryArtistName?.length ?: 0) + (it.albumId?.length ?: 0)
                    )
                }
        }

    private val albumPages = trackPageCache(1024 * 1024)
    private val searchPages = trackPageCache(6 * 1024 * 1024)
    private var searchPageGeneration = 0L

    @Synchronized fun savedPage(
        favorites: Boolean,
        key: String,
    ): CloudTracks? {
        if (pagesSession != likes.value.session) return null
        if (!favorites && key.startsWith("album:")) {
            val saved = albumPages.get(key) ?: return null
            if (SystemClock.elapsedRealtime() - saved.at < 7 * 24 * 60 * 60 * 1000L) return saved.page
            albumPages.remove(key)
            return null
        }
        return pages[if (favorites) 1 else 0]?.takeIf { it.first == key }?.second
    }

    @Synchronized fun savePage(
        favorites: Boolean,
        key: String,
        page: CloudTracks,
        session: Long = likes.value.session,
        revision: Long = likesRevision.value,
    ) {
        if (session != likes.value.session || (favorites && revision != likesRevision.value)) return
        if (pagesSession != session) clearPages()
        if (!favorites && key.startsWith("album:")) {
            albumPages.put(key, CachedTrackPage(page))
        } else {
            pages[if (favorites) 1 else 0] = key to page
            if (favorites) favoritesPageRevision = revision
        }
    }

    @Synchronized fun clearPages() {
        albumCovers.clear()
        pages.fill(null)
        albumPages.evictAll()
        clearSearchPages()
        pagesSession = likes.value.session
    }

    @Synchronized private fun clearSearchPages() {
        searchPages.evictAll()
        searchPageGeneration++
    }

    private fun invalidateAgentPlaylist(
        session: Long,
        id: String,
    ) {
        account.invalidatePlaylist(id, session)
        synchronized(this) {
            if (likes.value.session != session) return
            val key = "created:$id"
            if (pages[0]?.first == key) pages[0] = null
            val prefix = "$session:$key:"
            searchPages
                .snapshot()
                .keys
                .filter { it.startsWith(prefix) }
                .forEach(searchPages::remove)
            searchPageGeneration++
        }
    }

    suspend fun refreshLikes(force: Boolean = false) {
        if (direct && configured.value) account.likes.refresh(force)
    }

    internal suspend fun refreshLikesForAgent(session: Long) = readForAgent(session) { refreshLikes(force = true) }

    suspend fun setLike(
        originalId: String,
        liked: Boolean,
        session: Long = likes.value.session,
    ) {
        check(direct && configured.value) { "请先登录网易云音乐" }
        account.likes.set(originalId, liked, session) {
            synchronized(this@CloudMusic) {
                if (likes.value.session == session) likesRevision.value++
            }
        }
    }

    suspend fun toggleLike(song: Song) {
        val session = likes.value.session
        val track =
            activeQueue?.takeIf { isQueueOriginCurrent(it.origin) }?.tracks?.firstOrNull { "netease:${it.id}" == song.id }
                ?: error("歌曲资料尚未就绪，请重试")
        toggleLike(track, session)
    }

    suspend fun toggleLike(
        track: CloudTrack,
        session: Long = likes.value.session,
    ) {
        check(direct && configured.value) { "请先登录网易云音乐" }
        val liked = track.originalId !in likes.value.ids
        account.likes.set(track.originalId, liked, session) {
            synchronized(this@CloudMusic) {
                if (likes.value.session == session) {
                    if (pagesSession == session) {
                        pages[1]?.let { pages[1] = it.first to it.second.withLike(track, liked) }
                        if (favoritesPageRevision == likesRevision.value) favoritesPageRevision++
                    }
                    likesRevision.value++
                }
            }
        }
    }

    private fun connection(): CloudConnection {
        val saved = secret.read()?.let(::JSONObject) ?: error("请先连接电脑上的网易云连接端")
        return CloudConnection.parse(saved.getString("address"))
    }

    suspend fun connect(address: String): String =
        withContext(Dispatchers.IO) {
            check(!direct) { "请使用手机上的网易云登录页面" }
            val parsed = CloudConnection.parse(address)
            require(com.longzhousz.ami.BuildConfig.BUILD_TYPE != "release" || parsed.baseUrl.startsWith("https:")) { "正式版连接端需要 HTTPS" }
            val result = request("status", JSONObject(), parsed)
            ensureActive()
            secret.save(JSONObject().put("address", address.trim()).toString())
            configured.value = true
            result.optString("nickname", "网易云音乐")
        }

    suspend fun login(cookies: String): String =
        changeAccount {
            check(direct)
            val previousSession = likes.value.session
            val nickname =
                try {
                    account.login(cookies)
                } finally {
                    if (likes.value.session != previousSession) {
                        // Credentials already committed. Revoke the old queue even if the login screen closed.
                        withContext(NonCancellable) {
                            clearQuality()
                            clearQueue()
                            clearPages()
                            configured.value = true
                        }
                    }
                }
            currentCoroutineContext().ensureActive()
            runCatching { cacheAccount() }
            nickname
        }

    private suspend fun <T> changeAccount(change: suspend () -> T): T =
        accountChanges.withLock {
            synchronized(agentAccountLock) { changingAccount = true }
            try {
                withContext(Dispatchers.IO) { change() }
            } finally {
                synchronized(agentAccountLock) { changingAccount = false }
            }
        }

    internal fun isAgentAccountCurrent(session: Long): Boolean = synchronized(agentAccountLock) { !changingAccount && likes.value.session == session && direct && configured.value }

    internal fun requireAgentAccount(session: Long) = withAgentAccount(session) { Unit }

    /** Serialize short result and player commits with the start of account transitions. */
    internal fun <T> withAgentAccount(
        session: Long,
        commit: () -> T,
    ): T =
        synchronized(agentAccountLock) {
            if (changingAccount || likes.value.session != session) throw StaleOnlineAccount()
            if (!direct || !configured.value) throw NeteaseLoginExpired()
            commit()
        }

    fun refreshCatalog() {
        if (direct) account.invalidate()
        clearSearchPages()
    }

    internal suspend fun clearQueueForRelogin() = clearQueue()

    suspend fun disconnect() =
        changeAccount {
            clearQueue()
            if (direct) {
                synchronized(authLock) {
                    account.logout()
                    OnlineCacheWorker.cancel(context)
                    runCatching { audioCache.switchAccount(null) }
                }
            } else {
                secret.save("")
            }
            configured.value = false
            trim()
            clearPages()
            clearQuality()
        }

    suspend fun profile(): String = request("status").optString("nickname", "网易云音乐")

    suspend fun playlists(
        session: Long? = null,
        fullCatalog: Boolean = false,
    ): List<CloudPlaylist> =
        request("playlists", JSONObject().put("fullCatalog", true.takeIf { fullCatalog }), expectedSession = session).getJSONArray("playlists").let { rows ->
            require(fullCatalog || rows.length() <= 1001)
            (0 until rows.length()).map { rows.getJSONObject(it) }.map { row ->
                CloudPlaylist(id(row.getString("id")), row.getString("title").take(200), picture(row), row.optInt("count"), row.optString("kind"))
            }
        }

    suspend fun albums(
        session: Long? = null,
        fullCatalog: Boolean = false,
    ): List<CloudPlaylist> {
        check(direct)
        val rows = request("albums", JSONObject().put("fullCatalog", true.takeIf { fullCatalog }), expectedSession = session).getJSONArray("albums")
        require(fullCatalog || rows.length() <= 1000)
        return (0 until rows.length())
            .map { rows.getJSONObject(it) }
            .map(::albumCard)
            .also { albums ->
                if (session == null) synchronized(this) { albums.forEach { album -> album.cover?.let { albumCovers[album.id] = it } } }
            }
    }

    private fun albumCard(row: JSONObject) =
        CloudPlaylist(
            id(row.getString("id")),
            row.getString("title").take(200),
            picture(row),
            row.optInt("count"),
            "album",
            row.optString("artist").take(200),
        )

    internal suspend fun searchAlbums(
        query: String,
        offset: Int,
        session: Long,
    ): Pair<List<CloudPlaylist>, Boolean> =
        readForAgent(session) {
            val page = account.search(query, offset, session, albums = true)
            val rows = page.getJSONArray("albums")
            (0 until rows.length()).map { albumCard(rows.getJSONObject(it)) } to page.optBoolean("more")
        }

    suspend fun library(): CloudLibrary {
        check(direct)
        val playlists = playlists()
        return CloudLibrary(albums() + playlists.filter { it.kind == "created" }, playlists.firstOrNull { it.kind == "liked" })
    }

    internal suspend fun collectionsForAgent(
        kind: String,
        session: Long,
    ): List<CloudPlaylist> = readForAgent(session) { if (kind == "album") albums(session) else playlists(session).filter { it.kind == kind } }

    suspend fun tracks(
        collection: CloudPlaylist,
        offset: Int = 0,
    ): CloudTracks =
        if (collection.kind == "album") {
            synchronized(this) { collection.cover?.let { albumCovers[collection.id] = it } }
            page(request("albumTracks", JSONObject().put("id", id(collection.id)).put("offset", offset))).withAlbumCard(collection)
        } else {
            tracks(collection.id, offset)
        }

    internal suspend fun collectionTracksForAgent(
        collection: CloudPlaylist,
        offset: Int,
        session: Long,
    ): CloudTracks =
        readForAgent(session) {
            val album = collection.kind == "album"
            val body = JSONObject().put("id", id(collection.id)).put("offset", offset)
            val tracks = page(request(if (album) "albumTracks" else "tracks", body, expectedSession = session), cacheArtwork = false)
            if (album) tracks.withAlbumCard(collection) else tracks
        }

    internal fun requireSearchSession(session: Long) {
        if (!configured.value || likes.value.session != session) throw CancellationException("网易云账号已变化")
    }

    /** Returns the first offset requiring a request, or null when the available pages are enough. */
    internal suspend fun scanCachedSearchTracks(
        collection: CloudPlaylist,
        favorites: Boolean,
        start: Int,
        session: Long,
        onPage: suspend (CloudTracks) -> Boolean,
    ): Int? {
        requireSearchSession(session)
        val browsed =
            synchronized(this) {
                if (start == 0 && (!favorites || favoritesPageRevision == likesRevision.value)) savedPage(favorites, collection.key) else null
            }
        if (browsed != null && (!onPage(browsed) || !browsed.more)) return null
        var offset = browsed?.nextOffset ?: start
        // The red-heart page follows the live likes snapshot. Only reuse its normal browse prefix.
        while (!favorites) {
            requireSearchSession(session)
            val cached =
                synchronized(this) {
                    requireSearchSession(session)
                    searchPages
                        .get(searchPageKey(session, collection, offset))
                        ?.takeIf { SystemClock.elapsedRealtime() - it.at < 120_000L }
                        ?.page
                } ?: break
            if (!onPage(cached) || !cached.more) return null
            offset = cached.nextOffset
        }
        return offset
    }

    internal suspend fun scanCollectionTracks(
        collection: CloudPlaylist,
        favorites: Boolean,
        start: Int,
        session: Long,
        onPage: suspend (CloudTracks) -> Boolean,
    ) {
        requireSearchSession(session)
        val generation = synchronized(this) { searchPageGeneration }
        var offset = start
        account.scanTracks(collection, start, session) { response ->
            currentCoroutineContext().ensureActive()
            val read = page(response, cacheArtwork = false)
            val page = if (collection.kind == "album") read.withAlbumCard(collection) else read
            synchronized(this) {
                requireSearchSession(session)
                if (!favorites && generation == searchPageGeneration) {
                    searchPages.put(searchPageKey(session, collection, offset), CachedTrackPage(page))
                }
            }
            offset = page.nextOffset
            onPage(page)
        }
    }

    private fun searchPageKey(
        session: Long,
        collection: CloudPlaylist,
        offset: Int,
    ) = "$session:${collection.key}:$offset"

    private fun CloudTracks.withAlbumCard(collection: CloudPlaylist): CloudTracks =
        copy(
            tracks =
                tracks.map { track ->
                    if (track.albumId == null || track.albumId == collection.id) {
                        track.copy(cover = track.cover ?: collection.cover, albumId = track.albumId ?: collection.id)
                    } else {
                        track
                    }
                },
        )

    suspend fun tracks(
        playlist: String,
        offset: Int = 0,
    ) = page(request("tracks", JSONObject().put("id", id(playlist)).put("offset", offset)))

    suspend fun search(
        query: String,
        offset: Int = 0,
    ) = page(request("search", searchParameters(query, offset)))

    internal suspend fun searchForAgent(
        query: String,
        offset: Int = 0,
        session: Long,
    ): CloudTracks =
        readForAgent(session) {
            page(account.search(query.take(100), offset, session), cacheArtwork = false)
        }

    private fun searchParameters(
        query: String,
        offset: Int,
    ) = JSONObject().put("query", query.take(100)).put("offset", offset)

    @Volatile private var sceneAccount: Pair<Long, String>? = null

    internal suspend fun sceneOwner(session: Long): String =
        readForAgent(session) {
            sceneAccount?.takeIf { it.first == session }?.second ?: checkNotNull(currentAccountKey()).also { sceneAccount = session to it }
        }

    internal suspend fun sceneTracks(
        ids: List<String>,
        session: Long,
    ): List<CloudTrack> = readForAgent(session) { account.sceneTracks(ids, session).map(::track) }

    /** Prove the selected song has full audio before handing a queue to the player. */
    internal suspend fun verifyAgentTrack(
        track: CloudTrack,
        session: Long,
    ): Boolean =
        readForAgent(session) {
            if (!track.available) return@readForAgent false
            val access = account.trackAccess(track.originalId, session) ?: return@readForAgent false
            if (access.canUseCachedAudio && bypassCacheId != "netease:${track.id}") {
                val owner = account.accountKey(session)
                val cached =
                    try {
                        audioCache.get(owner, track.id, System.currentTimeMillis())
                    } catch (_: SQLiteException) {
                        null
                    }
                if (cached != null) return@readForAgent true
            }
            try {
                account.prepareAgentStream(track.originalId, access.duration, session) { requireAgentAccount(session) }
                true
            } catch (_: NeteaseAudioUnavailable) {
                false
            } catch (rejected: NeteaseRequestRejected) {
                if (rejected.code !in setOf(403, 404)) throw rejected
                false
            }
        }

    private suspend fun <T> readForAgent(
        session: Long,
        read: suspend () -> T,
    ): T =
        withContext(Dispatchers.IO) {
            requireAgentAccount(session)
            try {
                read()
            } finally {
                ensureActive()
                requireAgentAccount(session)
            }
        }

    suspend fun discovery(
        kind: String,
        session: Long? = null,
    ): List<CloudTrack> {
        require(direct && kind in setOf("fm", "daily"))
        return page(request(kind, expectedSession = session), cacheArtwork = session == null).tracks.distinctBy { it.id }.filter { it.available }
    }

    internal suspend fun discoveryForAgent(
        kind: String,
        session: Long,
    ): List<CloudTrack> = readForAgent(session) { discovery(kind, session) }

    private fun page(
        result: JSONObject,
        cacheArtwork: Boolean = true,
    ): CloudTracks {
        val rows = result.getJSONArray("tracks")
        require(rows.length() <= 500)
        return CloudTracks(
            (0 until rows.length()).map { row ->
                val track = track(rows.getJSONObject(row))
                if (cacheArtwork) {
                    synchronized(this) {
                        track.albumId?.let { albumId -> track.cover?.let { albumCovers[albumId] = it } }
                        track.copy(cover = track.cover ?: track.albumId?.let { albumCovers[it] })
                    }
                } else {
                    track
                }
            },
            result.getInt("nextOffset"),
            result.optBoolean("more"),
            albumSummary =
                result.optInt("albumCount", -1).takeIf { it >= 0 }?.let {
                    CloudAlbumSummary(it, result.optLong("albumDuration", -1L).takeIf { duration -> duration >= 0L })
                },
        )
    }

    private fun id(raw: String): String = raw.uppercase(java.util.Locale.ROOT).also { require(it.matches(Regex("[A-F0-9]{32}")) || (direct && it.matches(Regex("[1-9][0-9]{0,19}")))) { "歌曲或歌单标识无效" } }

    private fun picture(row: JSONObject) = row.optString("cover").takeIf { it.isNotBlank() && it != "null" }?.let { cloudMediaUrl(it, true) }

    private fun track(row: JSONObject): CloudTrack {
        val original = row.getString("originalId")
        require(original.matches(Regex("[0-9]{1,20}")))
        return CloudTrack(
            id(row.getString("id")),
            original,
            row.getString("title").take(200),
            row.getString("artist").take(200),
            row.getString("album").take(200),
            row.getLong("duration").coerceIn(0, 86_400_000),
            picture(row),
            row.optBoolean("available"),
            row.optString("primaryArtistId").takeIf { it.matches(Regex("[1-9][0-9]{0,19}")) },
            row.optString("primaryArtistName").takeIf { it.isNotBlank() && it != "null" }?.take(200),
            row.optString("albumId").takeIf { it.matches(Regex("[1-9][0-9]{0,19}")) },
            row.optInt("releaseYear").takeIf { it in 1000..9999 },
        )
    }

    internal suspend fun preparePlayback(
        tracks: List<CloudTrack>,
        index: Int,
        radioToken: String? = null,
        session: Long? = null,
    ): OnlineQueueSelection =
        withContext(Dispatchers.IO) {
            require(tracks[index].available)
            val selectedIndex = tracks.subList(0, index).count(CloudTrack::available)
            val available = tracks.filter(CloudTrack::available)
            val start = (selectedIndex - ONLINE_QUEUE_TRACK_LIMIT / 2).coerceIn(0, (available.size - ONLINE_QUEUE_TRACK_LIMIT).coerceAtLeast(0))
            val queue = prepareQueue(available.drop(start).take(ONLINE_QUEUE_TRACK_LIMIT), radioToken, session)
            OnlineQueueSelection(queue, selectedIndex - start)
        }

    internal suspend fun prepareQueue(
        tracks: List<CloudTrack>,
        radioToken: String? = null,
        session: Long? = null,
    ): OnlineQueue =
        withContext(Dispatchers.IO) {
            val owner = readQueueOwner(session) ?: throw NeteaseLoginExpired()
            OnlineQueue(owner, radioToken, tracks.toList()).also { it.encode() }
        }

    private fun readQueueOwner(session: Long? = null): OnlineQueueOwner? {
        val (revision, accountSession) =
            synchronized(agentAccountLock) {
                if (changingAccount) throw StaleOnlineAccount()
                if (session != null) requireAgentAccount(session)
                queueAccountRevision to likes.value.session
            }
        val accountKey = currentAccountKey()
        return synchronized(agentAccountLock) {
            if (changingAccount || queueAccountRevision != revision || likes.value.session != accountSession) throw StaleOnlineAccount()
            val previous = queueOwner
            if (previous != null && (previous.account != accountKey || previous.session != accountSession)) {
                previous.revoke()
                queueOwner = null
                publishQueue(null, emptyMap())
            }
            if (direct && accountKey == null) return@synchronized null
            queueOwner ?: OnlineQueueOwner(accountKey, accountSession).also { queueOwner = it }
        }
    }

    /** Already verified timeline items remain current until the account transition commits. */
    internal fun isQueueOriginCurrent(origin: OnlineQueueOrigin): Boolean =
        synchronized(agentAccountLock) {
            currentQueueOwner(origin) != null
        }

    internal fun canSubmitQueue(origin: OnlineQueueOrigin): Boolean =
        synchronized(agentAccountLock) {
            !changingAccount && currentQueueOwner(origin) != null
        }

    /** Invoked for the player's adopted timeline, after Media3 validates the caller. */
    internal fun adoptQueue(
        origin: OnlineQueueOrigin?,
        tracks: List<CloudTrack>,
    ): OnlineQueue? {
        val owner = synchronized(agentAccountLock) { currentQueueOwner(origin) }
        val existing = activeQueue
        val adopted =
            if (owner != null && tracks.isNotEmpty()) {
                existing?.takeIf { it.origin == origin && it.tracks == tracks } ?: OnlineQueue(owner, origin?.radio, tracks)
            } else {
                null
            }
        val songs =
            adopted
                ?.takeUnless { it === existing }
                ?.songs
                ?.associateBy(Song::id)
                .orEmpty()
        return synchronized(agentAccountLock) {
            val current = adopted?.takeIf { currentQueueOwner(it.origin) === it.owner }
            if (current !== activeQueue) publishQueue(current, songs.takeIf { current != null }.orEmpty())
            current
        }
    }

    // Caller holds agentAccountLock.
    private fun currentQueueOwner(origin: OnlineQueueOrigin?): OnlineQueueOwner? = queueOwner?.takeIf { it.active && it.token == origin?.token && it.session == likes.value.session }

    private fun publishQueue(
        queue: OnlineQueue?,
        songs: Map<String, Song>,
    ) {
        queueCatalog.value = songs
        queueRadio.value = queue?.radio
        adoptedQueue.value = queue
    }

    /** Validate the entire prospective metadata footprint without publishing the new song. */
    internal suspend fun prepareAgentQueueAddition(
        currentIds: List<String>,
        track: CloudTrack,
        session: Long,
    ): OnlineQueue? =
        withContext(Dispatchers.IO) {
            val owner = readQueueOwner(session) ?: throw NeteaseLoginExpired()
            val current = activeQueue
            if (current?.radio != null || (currentIds.isNotEmpty() && current?.owner !== owner)) return@withContext null
            if (current?.songs.orEmpty().map(Song::id) != currentIds) return@withContext null
            val occupied = current?.tracks.orEmpty()
            OnlineQueue(owner, null, occupied + track).encode()
            OnlineQueue(owner, null, listOf(track))
        }

    internal suspend fun prepareRadioAddition(
        current: OnlineQueue,
        ids: List<String>,
        candidates: List<CloudTrack>,
    ): OnlineQueue? =
        withContext(Dispatchers.IO) {
            if (current !== activeQueue || !canSubmitQueue(current.origin) || ids.size >= ONLINE_QUEUE_TRACK_LIMIT) return@withContext null
            if (current.songs.map(Song::id) != ids) return@withContext null
            val existing = current.tracks
            val seen = ids.toHashSet()
            val added = candidates.filter { it.available && "netease:${it.id}" !in seen }.distinctBy(CloudTrack::id).take(ONLINE_QUEUE_TRACK_LIMIT - existing.size)
            if (added.isEmpty()) return@withContext null
            OnlineQueue(current.owner, current.radio, existing + added).encode()
            OnlineQueue(current.owner, current.radio, added)
        }

    internal fun queueRecoveryRevision(): Long = synchronized(agentAccountLock) { queueAccountRevision }

    /** A new-format row always wins, including a tombstone or an unreadable payload. */
    internal suspend fun recoverQueue(
        ids: List<String>,
        onlinePayload: ByteArray?,
        checkpointRevision: Long = queueRecoveryRevision(),
    ): OnlineQueue? =
        withContext(Dispatchers.IO) {
            if (ids.none { it.startsWith("netease:") }) {
                if (onlinePayload != null) legacyQueueLock.withLock { queueFile.delete() }
                return@withContext null
            }
            try {
                // A failed login leaves the previous account and its durable queue usable.
                accountChanges.withLock {
                    if (checkpointRevision != queueRecoveryRevision()) return@withLock null
                    val owner = readQueueOwner()
                    if (owner == null) {
                        legacyQueueLock.withLock { queueFile.delete() }
                        return@withLock null
                    }
                    val bytes = onlinePayload ?: readLegacyQueue() ?: return@withLock null
                    val recovered = decodeQueue(owner, bytes)
                    if (onlinePayload != null && (recovered != null || onlinePayload.isEmpty())) {
                        legacyQueueLock.withLock { queueFile.delete() }
                    }
                    recovered?.takeIf { isQueueOriginCurrent(it.origin) }
                }
            } catch (_: StaleOnlineAccount) {
                null
            }
        }

    private suspend fun readLegacyQueue(): ByteArray? =
        legacyQueueLock.withLock {
            try {
                queueFile.openRead().use { it.readNBytes(ONLINE_QUEUE_BYTE_LIMIT + 1) }.takeIf { it.size <= ONLINE_QUEUE_BYTE_LIMIT }
            } catch (_: java.io.IOException) {
                null
            }
        }

    private suspend fun decodeQueue(
        owner: OnlineQueueOwner,
        bytes: ByteArray,
    ): OnlineQueue? {
        if (bytes.isEmpty() || bytes.size > ONLINE_QUEUE_BYTE_LIMIT) return null
        return try {
            val text = bytes.toString(Charsets.UTF_8)
            val root = text.takeIf { it.trimStart().startsWith('{') }?.let(::JSONObject)
            val savedAccount = root?.optString("account").orEmpty().takeIf { it.isNotBlank() }
            val radioAccount = root?.optString("radioAccount").orEmpty().takeIf { it.isNotBlank() }
            val sameAccount = if (direct) owner.account == (savedAccount ?: radioAccount) else savedAccount == null
            if (!sameAccount) {
                if (isQueueOriginCurrent(OnlineQueueOrigin(owner.token, null))) legacyQueueLock.withLock { queueFile.delete() }
                return null
            }
            val rows = root?.getJSONArray("tracks") ?: JSONArray(text)
            require(rows.length() in 1..ONLINE_QUEUE_TRACK_LIMIT)
            val tracks = (0 until rows.length()).map { row -> track(rows.getJSONObject(row)) }
            val radioToken =
                root?.optString("radio")?.takeIf {
                    it.matches(Regex("[a-f0-9-]{36}")) && owner.account != null && radioAccount == owner.account
                }
            OnlineQueue(owner, radioToken, tracks)
        } catch (_: org.json.JSONException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    suspend fun lyrics(song: Song): SongLyrics =
        withContext(Dispatchers.IO) {
            synchronized(lyricCache) { lyricCache[song.id]?.let { return@withContext it } }
            val body = request("lyrics", JSONObject().put("id", if (direct) song.neteaseId ?: id(song.id.removePrefix("netease:")) else id(song.id.removePrefix("netease:"))))
            val document = SongLyrics(body.optString("original"), body.optString("translated"), song.lyricsVersion, body.optString("wordTimed"))
            document.lines // Parse on the loader thread; lyric animation never parses a new document.
            ensureActive()
            synchronized(lyricCache) {
                if (document.estimatedBytes <= 2 * 1024 * 1024) {
                    lyricCache.remove(song.id)?.let { lyricBytes -= it.estimatedBytes }
                    lyricCache[song.id] = document
                    lyricBytes += document.estimatedBytes
                    while (lyricBytes > 2 * 1024 * 1024) {
                        val entry = lyricCache.entries.iterator()
                        lyricBytes -= entry.next().value.estimatedBytes
                        entry.remove()
                    }
                }
            }
            document
        }

    fun trim() {
        synchronized(lyricCache) {
            lyricCache.clear()
            lyricBytes = 0
        }
        clearSearchPages()
    }

    suspend fun maintainAudioCache() =
        withContext(Dispatchers.IO) {
            val app = context.applicationContext as com.longzhousz.ami.AmiApplication
            val idle = { app.repository.canMaintainCaches }
            if (!idle()) return@withContext
            android.os.Trace.beginSection("ami:cache-maintenance")
            try {
                runCatching {
                    app.maintainArtworkCache()
                    if (direct && configured.value && idle()) {
                        val key = cacheAccount()
                        val now = System.currentTimeMillis()
                        audioCache.cleanup(now, active = idle)
                        if (idle() && audioCache.candidates(key, now).isNotEmpty()) OnlineCacheWorker.enqueue(context, key)
                    }
                }
            } finally {
                android.os.Trace.endSection()
            }
        }

    suspend fun recordListen(songId: String) =
        withContext(Dispatchers.IO) {
            if (!direct || !configured.value || !songId.startsWith("netease:")) return@withContext
            runCatching {
                val key = cacheAccount()
                val id = neteaseId(songId.removePrefix("netease:"))
                val now = System.currentTimeMillis()
                if (audioCache.record(key, id, catalog.value[songId]?.duration ?: 0, now)) {
                    if (audioCache.candidates(key, now).isNotEmpty()) OnlineCacheWorker.enqueue(context, key)
                }
            }
        }

    fun protectAudio(songId: String?) {
        if (!direct) return
        val next = songId?.removePrefix("netease:")
        val changed = audioCache.playingId != next
        audioCache.playingId = next
        if (changed && audioCache.trimPending) {
            (context.applicationContext as com.longzhousz.ami.AmiApplication).repository.scope.launch {
                maintainAudioCache()
            }
        }
    }

    suspend fun discardCachedAudio(songId: String) =
        withContext(Dispatchers.IO) {
            bypassCacheId = songId
            if (direct && configured.value) runCatching { audioCache.invalidate(cacheAccount(), songId.removePrefix("netease:")) }
            synchronized(this@CloudMusic) { _audioQuality.value = audioQuality.value - songId }
        }

    internal fun forgetStream(songId: String) {
        if (direct && songId.startsWith("netease:")) account.forgetStream(songId.removePrefix("netease:"))
    }

    internal fun playbackDiagnostics(songId: String): String? = if (direct && songId.startsWith("netease:")) account.playbackDiagnostics(songId.removePrefix("netease:")) else null

    internal suspend fun fillAudioCache(
        expectedAccount: String,
        idle: () -> Boolean = { true },
    ) = withContext(Dispatchers.IO) {
        if (!direct || !configured.value || runCatching { account.accountKey() }.getOrNull() != expectedAccount) return@withContext
        val active = { idle() && audioCache.scope() == expectedAccount }
        if (!active()) return@withContext
        audioCache.cleanup(System.currentTimeMillis(), active = active)
        val coroutine = currentCoroutineContext()
        var downloaded = 0
        for (candidate in audioCache.candidates(expectedAccount, System.currentTimeMillis(), limit = 8)) {
            ensureActive()
            if (!active()) break
            try {
                val audio = account.stream(candidate.id, candidate.duration)
                audioCache.download(expectedAccount, candidate, audio, System.currentTimeMillis()) {
                    coroutine.isActive && active()
                }
                if (++downloaded >= 2) break
            } catch (cancelled: CancellationException) {
                ensureActive()
                break
            } catch (_: Exception) {
                ensureActive()
                if (!active()) break // Yielding to the UI or playback is not a network failure.
                audioCache.failed(expectedAccount, candidate.id, System.currentTimeMillis())
            }
        }
    }

    /** Called only by Media3's loader thread, including seek/retry and background playback. */
    fun resolve(
        uri: String,
        allowCache: Boolean = true,
    ): String {
        check(android.os.Looper.myLooper() != android.os.Looper.getMainLooper()) { "网络播放需在加载线程准备" }
        val parsed = URI(uri)
        require(parsed.scheme == "ami-cloud" && parsed.host == "song")
        if (direct) {
            val session = likes.value.session
            val key = id(parsed.path.removePrefix("/"))
            val cached =
                if (!allowCache || bypassCacheId == "netease:$key") {
                    null
                } else {
                    runCatching {
                        audioCache.get(cacheAccount(), key, System.currentTimeMillis())
                    }.getOrNull()
                }
            cached?.let { hit ->
                account.clearFailure(key)
                rememberQuality(session, hit.quality)
                return android.net.Uri
                    .fromFile(hit.file)
                    .toString()
            }
            val song = catalog.value["netease:$key"]
            val audio = account.stream(song?.neteaseId ?: neteaseId(key), song?.duration ?: 0)
            rememberQuality(session, AudioQuality("netease:$key", audio.level, audio.codec, audio.bitrate))
            return audio.url
        }
        val result = read("stream", JSONObject().put("id", id(parsed.path.removePrefix("/"))), connection())
        return cloudMediaUrl(result.getString("url"))
    }

    private suspend fun request(
        path: String,
        body: JSONObject = JSONObject(),
        configured: CloudConnection? = null,
        expectedSession: Long? = null,
    ): JSONObject =
        withContext(Dispatchers.IO) {
            if (direct) return@withContext account.request(path, body, expectedSession)
            val target = configured ?: connection()
            val http = URI(target.baseUrl + "/v1/" + path).toURL().openConnection() as HttpURLConnection
            suspendCancellableCoroutine { response ->
                val worker =
                    launch {
                        try {
                            response.resume(read(path, body, target, http))
                        } catch (error: Exception) {
                            response.resumeWithException(error)
                        } finally {
                            http.disconnect()
                        }
                    }
                response.invokeOnCancellation {
                    worker.cancel()
                    closer.dispatch(EmptyCoroutineContext) { runCatching { http.disconnect() } }
                }
            }
        }

    private fun read(
        path: String,
        body: JSONObject,
        target: CloudConnection,
        connection: HttpURLConnection? = null,
    ): JSONObject {
        val http = connection ?: URI(target.baseUrl + "/v1/" + path).toURL().openConnection() as HttpURLConnection
        try {
            http.connectTimeout = 7000
            http.readTimeout = 35000
            http.instanceFollowRedirects = false
            http.requestMethod = "POST"
            http.doOutput = true
            http.setRequestProperty("Authorization", "Bearer ${target.token}")
            http.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            http.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val code = http.responseCode
            if (code == 401) error("网易云连接码已失效，请重新粘贴电脑端连接地址")
            require(code in 200..299 || code == 400) { "连接端暂不可用，请确认电脑窗口已打开" }
            val stream = if (code == 400) http.errorStream else http.inputStream
            val payload =
                stream.bufferedReader(Charsets.UTF_8).use { reader ->
                    val result = StringBuilder()
                    val buffer = CharArray(4096)
                    while (true) {
                        val count = reader.read(buffer)
                        if (count < 0) break
                        require(result.length + count <= 2_000_000)
                        result.append(buffer, 0, count)
                    }
                    JSONObject(result.toString())
                }
            if (code == 400) error(payload.optString("error", "网易云连接暂不可用").take(150))
            return payload
        } finally {
            if (connection == null) http.disconnect()
        }
    }
}
