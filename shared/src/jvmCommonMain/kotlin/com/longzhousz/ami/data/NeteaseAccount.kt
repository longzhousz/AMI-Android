package com.longzhousz.ami.data

import com.longzhousz.ami.core.*
import com.longzhousz.ami.core.harness.MusicCandidate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

interface AccountSecret {
    fun configured(): Boolean

    fun read(): String?

    fun save(value: String)
}

/** First-party account access for library reads and explicitly requested writes. */
class NeteaseAccount(
    private val secret: AccountSecret,
    private val web: NeteaseTransport = NeteaseTransport(),
    private val elapsedRealtime: () -> Long = { System.nanoTime() / 1_000_000L },
    private val desktopClient: Boolean = false,
    private val reportAudio: (NeteaseAudio) -> Unit = {},
) {
    private val authLock = Any()

    private data class StreamSource(
        val audio: NeteaseAudio,
        val duration: Long,
        val until: Long,
    )

    private val streams = LinkedHashMap<String, StreamSource>(3, .75f, true)

    private data class StreamFailure(
        val session: Long,
        val report: String,
    )

    private val failures = LinkedHashMap<String, StreamFailure>()
    private val warmLock = Any()
    private var warmedSession = -1L

    fun playbackDiagnostics(id: String): String? =
        synchronized(authLock) {
            failures[id]?.takeIf { it.session == likes.state.value.session }?.report
        }

    fun clearFailure(id: String) {
        synchronized(authLock) { failures.remove(id) }
    }

    fun forgetStream(id: String) =
        synchronized(authLock) {
            streams.remove(id)
            Unit
        }

    private var likedPlaylist: String? = null
    val likes: NeteaseLikes =
        NeteaseLikes(read = { session ->
            val auth = credentialsForSession(session)
            val rows =
                web
                    .post("song/like/get", JSONObject().put("uid", neteaseId(auth.getString("uid"))), auth.getString("cookie"))
                    .optJSONArray("ids") ?: error("红心列表暂时无法读取")
            require(rows.length() <= 100000) { "红心列表过大，暂时无法读取" }
            (0 until rows.length()).map { neteaseId(rows.optString(it)) }.toSet()
        }, write = { session, id, liked ->
            val auth = credentialsForSession(session)
            val songId = neteaseId(id)
            // The web radio endpoint answers -460 for every parameter layout, so writes go
            // through the official client endpoint that still accepts like/unlike.
            val result =
                web.postClient(
                    "song/like",
                    JSONObject().put("trackId", songId).put("like", liked),
                    auth.getString("cookie"),
                    desktop = desktopClient,
                )
            synchronized(authLock) {
                if (likes.state.value.session == session) {
                    result.optString("playlistId").takeIf { it.matches(Regex("[1-9][0-9]{0,19}")) }?.let { likedPlaylist = it }
                    synchronized(lists) {
                        lists["tracks:$likedPlaylist"]?.let { old ->
                            val ids = (if (liked) listOf(id) else emptyList()) + old.ids.filter { it != id }
                            lists["tracks:$likedPlaylist"] = PlaylistIds(System.nanoTime(), ids)
                        }
                    }
                }
            }
        })

    private fun credentialsForSession(session: Long): JSONObject =
        synchronized(authLock) {
            requireSession(session)
            credentials()
        }

    private fun requireSession(session: Long) {
        if (likes.state.value.session != session) throw CancellationException("网易云账号已变化")
    }

    private data class PlaylistIds(
        val at: Long,
        val ids: List<String>,
        val albumDuration: Long? = null,
    )

    private val lists = LinkedHashMap<String, PlaylistIds>(4, .75f, true)
    private var listsGeneration = 0L

    data class TrackAccess(
        val duration: Long,
        val canUseCachedAudio: Boolean,
    )

    private class TrackRows(
        root: JSONObject,
    ) {
        private val rights = privileges(root)
        private val byId =
            (root.optJSONArray("songs") ?: JSONArray()).let { songs ->
                (0 until songs.length()).associate { songs.getJSONObject(it).let { row -> row.optString("id") to row } }
            }

        fun access(id: String): TrackAccess? {
            val song = byId[id] ?: return null
            val privilege = rights[id] ?: return null
            if ((privilege.optString("st").toIntOrNull() ?: -1) < 0) return null
            val duration = trackDuration(song).takeIf { it > 0 } ?: return null
            return TrackAccess(duration, privilege.optInt("pl") > 0)
        }

        fun track(id: String): JSONObject =
            byId[id]?.let { NeteaseAccount.track(it, rights[id]) } ?: JSONObject()
                .put("id", id)
                .put("originalId", id)
                .put("title", "暂不可用的歌曲")
                .put("artist", "")
                .put("album", "")
                .put("duration", 0)
                .put("available", false)
    }

    fun configured() = secret.configured()

    private fun credentials(): JSONObject = secret.read()?.let(::JSONObject) ?: error("请先登录网易云音乐")

    fun accountKey(expectedSession: Long? = null): String =
        java.security.MessageDigest
            .getInstance("SHA-256")
            .digest((if (expectedSession == null) credentials() else credentialsForSession(expectedSession)).getString("uid").toByteArray())
            .joinToString("") { "%02x".format(it) }

    suspend fun loginQr(
        onQrUrl: (String) -> Unit,
        onScanned: () -> Unit,
    ): String {
        val session = likes.state.value.session
        val cookie = web.qrCookie(onQrUrl, onScanned)
        requireSession(session)
        return login(cookie, session)
    }

    suspend fun login(
        rawCookies: String,
        expectedSession: Long? = null,
    ): String =
        withContext(Dispatchers.IO) {
            val cookie = neteaseCookies(rawCookies)
            val profile = profile(web.post("w/nuser/account/get", JSONObject(), cookie))
            val caller = currentCoroutineContext()
            synchronized(authLock) {
                caller.ensureActive()
                if (expectedSession != null) requireSession(expectedSession)
                secret.save(
                    JSONObject()
                        .put("cookie", cookie)
                        .put("uid", profile.first)
                        .put("nickname", profile.second)
                        .toString(),
                )
                likedPlaylist = null
                streams.clear()
                failures.clear()
                invalidate()
                likes.reset()
            }
            profile.second
        }

    fun logout() {
        synchronized(authLock) {
            secret.save("")
            likedPlaylist = null
            streams.clear()
            failures.clear()
            invalidate()
            likes.reset()
        }
    }

    fun invalidate() =
        synchronized(lists) {
            lists.clear()
            listsGeneration++
            Unit
        }

    suspend fun request(
        path: String,
        data: JSONObject,
        expectedSession: Long? = null,
    ): JSONObject =
        withContext(Dispatchers.IO) {
            val (auth, session) =
                synchronized(authLock) {
                    if (expectedSession != null) requireSession(expectedSession)
                    credentials() to likes.state.value.session
                }
            val cookie = neteaseCookies(auth.getString("cookie"))
            when (path) {
                "status" -> {
                    val user = profile(web.post("w/nuser/account/get", JSONObject(), cookie))
                    check(user.first == auth.getString("uid")) { "网易云账号已变化，请重新登录" }
                    JSONObject().put("nickname", user.second)
                }

                "playlists" -> {
                    readPlaylists(auth.getString("uid"), cookie, session, fullCatalog = data.optBoolean("fullCatalog")) { requireSession(session) }
                }

                "albums" -> {
                    readAlbums(cookie, data.optBoolean("fullCatalog"), session)
                }

                "tracks", "albumTracks" -> {
                    browseTracks(path, data, cookie, session)
                }

                "search" -> {
                    readSearch(data.getString("query"), data.optInt("offset"), cookie)
                }

                "fm", "daily" -> {
                    val root = web.post(if (path == "fm") "v1/radio/get" else "v3/discovery/recommend/songs", JSONObject(), cookie)
                    val rows =
                        if (path == "fm") {
                            root.optJSONArray("data")
                        } else {
                            root.optJSONObject("data")?.optJSONArray("dailySongs") ?: root.optJSONArray("recommend")
                        }
                    require(rows != null && rows.length() <= 100) { "推荐暂时无法读取，请稍后重试" }
                    val rights = privileges(root)
                    JSONObject()
                        .put(
                            "tracks",
                            JSONArray().apply {
                                for (i in 0 until rows.length()) {
                                    val row = rows.getJSONObject(i)
                                    put(track(row, row.optJSONObject("privilege") ?: rights[row.optString("id")]))
                                }
                            },
                        ).put("nextOffset", rows.length())
                        .put("more", false)
                }

                "lyrics" -> {
                    readLyrics(neteaseId(data.getString("id")), cookie)
                }

                else -> {
                    error("不支持的网易云操作")
                }
            }
        }

    private suspend fun readAlbums(
        cookie: String,
        fullCatalog: Boolean,
        session: Long,
    ): JSONObject {
        val all = JSONArray()
        var offset = 0
        val seen = mutableSetOf<String>()
        do {
            requireSession(session)
            val root = web.post("album/sublist", JSONObject().put("limit", 100).put("offset", offset).put("total", true), cookie)
            val rows = if (fullCatalog) root.getJSONArray("data") else root.optJSONArray("data") ?: JSONArray()
            require(rows.length() <= 100)
            val previous = seen.size
            for (i in 0 until rows.length()) {
                val row = rows.getJSONObject(i)
                if (!fullCatalog || seen.add(neteaseId(row.optString("id")))) all.put(albumCard(row))
            }
            offset += rows.length()
            if (fullCatalog && root.optBoolean("hasMore")) check(seen.size > previous) { "专辑目录未能继续载入" }
        } while (root.optBoolean("hasMore") && (fullCatalog || (rows.length() == 100 && offset < 1000)))
        return JSONObject().put("albums", all)
    }

    private fun albumCard(row: JSONObject): JSONObject {
        val artists = row.optJSONArray("artists") ?: JSONArray()
        val artist =
            (0 until artists.length())
                .mapNotNull { artists.optJSONObject(it)?.optString("name") }
                .filter(String::isNotBlank)
                .joinToString(" / ")
                .ifBlank { row.optJSONObject("artist")?.optString("name").orEmpty() }
        return JSONObject()
            .put("id", neteaseId(row.optString("id")))
            .put("title", row.optString("name").take(200))
            .put("cover", picture(row.optString("picUrl")))
            .put("count", row.optInt("size").coerceAtLeast(0))
            .put("kind", "album")
            .put("artist", artist.take(200))
    }

    @Suppress("TooGenericExceptionCaught") // Legacy lyric fallback covers invalid, rejected and interrupted HTTP responses.
    private suspend fun readLyrics(id: String, cookie: String): JSONObject {
        val root =
            try {
                web.post(
                    "song/lyric/v1",
                    JSONObject()
                        .put("id", id)
                        .put("cp", false)
                        .put("lv", 0)
                        .put("tv", 0)
                        .put("rv", 0)
                        .put("kv", 0)
                        .put("yv", 0)
                        .put("ytv", 0)
                        .put("yrv", 0),
                    cookie,
                )
            } catch (
                cancelled: kotlinx.coroutines.CancellationException,
            ) {
                throw cancelled
            } catch (
                expired: NeteaseLoginExpired,
            ) {
                throw expired
            } catch (
                _: Exception,
            ) {
                web.post(
                    "song/lyric",
                    JSONObject()
                        .put("id", id)
                        .put("lv", -1)
                        .put("tv", -1)
                        .put("rv", -1)
                        .put("kv", -1),
                    cookie,
                )
            }
        val words =
            root
                .optJSONObject("yrc")
                ?.optString("lyric")
                .orEmpty()
                .take(500000)
        val original =
            root
                .optJSONObject("lrc")
                ?.optString("lyric")
                .orEmpty()
                .take(500000)
        return JSONObject()
            .put("original", NeteaseLyrics.playbackOriginal(original, words))
            .put("wordTimed", words)
            .put(
                "translated",
                root
                    .optJSONObject("tlyric")
                    ?.optString("lyric")
                    .orEmpty()
                    .take(500000),
            )
    }

    suspend fun search(
        query: String,
        offset: Int,
        expectedSession: Long,
        albums: Boolean = false,
    ): JSONObject =
        withContext(Dispatchers.IO) {
            val cookie = neteaseCookies(credentialsForSession(expectedSession).getString("cookie"))
            readSearch(query, offset, cookie, albums).also { requireSession(expectedSession) }
        }

    private suspend fun readSearch(
        query: String,
        offset: Int,
        cookie: String,
        albums: Boolean = false,
    ): JSONObject {
        val term = query.trim()
        require(term.length in 1..100 && offset in 0..20000)
        val root =
            web
                .post(
                    "cloudsearch/pc",
                    JSONObject()
                        .put("s", term)
                        .put("type", if (albums) 10 else 1)
                        .put("limit", 30)
                        .put("offset", offset)
                        .put("total", true),
                    cookie,
                ).optJSONObject("result") ?: JSONObject()
        val rows = root.optJSONArray(if (albums) "albums" else "songs") ?: JSONArray()
        require(rows.length() <= 30)
        return JSONObject()
            .put(
                if (albums) "albums" else "tracks",
                JSONArray().apply {
                    for (i in 0 until rows.length()) {
                        val row = rows.getJSONObject(i)
                        put(if (albums) albumCard(row) else track(row, row.optJSONObject("privilege")))
                    }
                },
            ).put("nextOffset", offset + rows.length())
            .put("more", offset + rows.length() < root.optInt(if (albums) "albumCount" else "songCount"))
    }

    private suspend fun browseTracks(
        path: String,
        data: JSONObject,
        cookie: String,
        session: Long,
    ): JSONObject {
        val id = neteaseId(data.getString("id"))
        val offset = data.optInt("offset")
        require(offset in 0..20000)
        val album = path == "albumTracks"
        val key = "$path:$id"
        val generation = synchronized(lists) { listsGeneration }
        val (listing, albumDetail) =
            cachedListing(key, session)?.let { it to null } ?: readTrackListing(id, album, cookie).also { (loaded, _) ->
                synchronized(authLock) {
                    requireSession(session)
                    synchronized(lists) {
                        if (generation == listsGeneration) {
                            lists[key] = loaded
                            while (lists.size > 4) lists.remove(lists.keys.first())
                        }
                    }
                }
            }
        return trackPage(listing, offset, album, cookie, albumDetail?.let(::TrackRows)).also { requireSession(session) }
    }

    /** Walk a collection on IO until its pages run out or the callback returns false. */
    suspend fun scanTracks(
        collection: CloudPlaylist,
        start: Int,
        session: Long,
        onPage: suspend (JSONObject) -> Boolean,
    ) {
        val id = neteaseId(collection.id)
        val cookie = neteaseCookies(credentialsForSession(session).getString("cookie"))
        val album = collection.kind == "album"
        val key = if (album) "albumTracks:$id" else "tracks:$id"
        val (listing, detail) = cachedListing(key, session)?.let { it to null } ?: readTrackListing(id, album, cookie)
        var offset = start
        while (offset < listing.ids.size) {
            currentCoroutineContext().ensureActive()
            requireSession(session)
            val albumRows = if (offset == 0) detail?.let(::TrackRows) else null
            val page = trackPage(listing, offset, album, cookie, albumRows, pageSize = if (albumRows != null) 30 else 90)
            requireSession(session)
            if (!onPage(page)) return
            offset = page.getInt("nextOffset")
        }
    }

    private fun cachedListing(
        key: String,
        session: Long,
    ): PlaylistIds? =
        synchronized(authLock) {
            requireSession(session)
            synchronized(lists) { lists[key]?.takeIf { System.nanoTime() - it.at < 120_000_000_000L } }
        }

    private suspend fun readTrackListing(
        id: String,
        album: Boolean,
        cookie: String,
    ): Pair<PlaylistIds, JSONObject?> {
        val detail = if (album) web.post("v1/album/$id", JSONObject(), cookie) else null
        val rows =
            if (detail != null) {
                detail.optJSONArray("songs") ?: JSONArray()
            } else {
                web
                    .post("v6/playlist/detail", JSONObject().put("id", id).put("n", 0).put("s", 0), cookie)
                    .optJSONObject("playlist")
                    ?.optJSONArray("trackIds") ?: error("暂时无法读取这张歌单")
            }
        require(rows.length() <= 20000) { "这张歌单过大，暂时无法载入" }
        val ids = (0 until rows.length()).map { neteaseId(rows.getJSONObject(it).optString("id")) }
        return PlaylistIds(System.nanoTime(), ids, if (album) albumTotalDuration(rows) else null) to detail
    }

    private suspend fun trackPage(
        listing: PlaylistIds,
        offset: Int,
        album: Boolean,
        cookie: String,
        albumRows: TrackRows?,
        pageSize: Int = 30,
    ): JSONObject {
        val end = (offset + pageSize).coerceAtMost(listing.ids.size)
        val ids = if (offset < end) listing.ids.subList(offset, end) else emptyList()
        val tracks = JSONArray()
        if (ids.isNotEmpty()) {
            val rows = albumRows ?: readTrackRows(ids, cookie)
            ids.forEach { tracks.put(rows.track(it)) }
        }
        val next = offset + ids.size
        return JSONObject()
            .put("tracks", tracks)
            .put("nextOffset", next)
            .put("more", next < listing.ids.size)
            .apply {
                if (album) {
                    put("albumCount", listing.ids.size)
                    put("albumDuration", listing.albumDuration)
                }
            }
    }

    private suspend fun readTrackRows(
        ids: List<String>,
        cookie: String,
    ): TrackRows = TrackRows(web.post("v3/song/detail", JSONObject().put("c", JSONArray(ids.map { JSONObject().put("id", it) }).toString()), cookie))

    private suspend fun readPlaylists(
        uid: String,
        cookie: String,
        session: Long,
        fullCatalog: Boolean = false,
        authorize: () -> Unit = {},
    ): JSONObject {
        val all = JSONArray()
        val seen = mutableSetOf<String>()
        var offset = 0
        var more = true
        while (more && (fullCatalog || offset < 1000)) {
            val root =
                web.post(
                    "user/playlist",
                    JSONObject()
                        .put("uid", neteaseId(uid))
                        .put("limit", 100)
                        .put("offset", offset)
                        .put("includeVideo", false),
                    cookie,
                    beforeSend = authorize,
                )
            authorize()
            val rows = root.getJSONArray("playlist")
            // NetEase appends the liked playlist outside `limit` on the first page; it
            // does not advance the page offset, so only normal rows count toward 100.
            val page = playlistPageCount(rows)
            require(page <= 100) { "歌单列表异常，请稍后重试" }
            val previous = seen.size
            for (i in 0 until rows.length()) {
                val row = rows.getJSONObject(i)
                if (fullCatalog && !seen.add(neteaseId(row.optString("id")))) continue
                all.put(playlistCard(row, uid, session))
            }
            offset += page
            more = root.optBoolean("more", !fullCatalog || page == 100)
            if (fullCatalog && more) check(page > 0 && seen.size > previous) { "歌单目录未能继续载入" }
            if (!fullCatalog && page != 100) break
        }
        require(fullCatalog || all.length() <= 1001) { "歌单数量过多，请稍后分批读取" }
        return JSONObject().put("playlists", all).put("more", more)
    }

    private fun playlistCard(
        row: JSONObject,
        uid: String,
        session: Long,
    ): JSONObject {
        val id = neteaseId(row.optString("id"))
        val kind =
            when {
                row.optInt("specialType") == 5 -> "liked"
                row.optJSONObject("creator")?.optString("userId") == uid -> "created"
                else -> "collected"
            }
        if (kind == "liked") synchronized(authLock) { if (likes.state.value.session == session) likedPlaylist = id }
        return JSONObject()
            .put("id", id)
            .put("title", row.optString("name").take(200))
            .put("cover", picture(row.optString("coverImgUrl")))
            .put("count", row.optInt("trackCount").coerceAtLeast(0))
            .put("kind", kind)
            .put("writable", kind == "created" && row.optInt("specialType", -1) == 0 && !row.optBoolean("subscribed"))
    }

    fun playlistSession(
        session: Long,
        authorize: () -> Unit,
        toCandidates: (JSONObject) -> List<MusicCandidate>,
    ): NeteasePlaylistSession {
        val auth = credentialsForSession(session)
        val uid = auth.getString("uid")
        val cookie = neteaseCookies(auth.getString("cookie"))
        return NeteasePlaylistSession(
            owner = uid,
            accountKey = accountKey(session),
            request = { path, data -> web.post(path, data, cookie, beforeSend = authorize) },
            list = { readPlaylists(uid, cookie, session, authorize = authorize) },
            tracks = { ids ->
                if (ids.isEmpty()) {
                    emptyList()
                } else {
                    val listing = PlaylistIds(System.nanoTime(), ids)
                    toCandidates(trackPage(listing, 0, false, cookie, null, pageSize = ids.size))
                }
            },
            authorize = authorize,
        )
    }

    fun invalidatePlaylist(
        id: String,
        session: Long,
    ) {
        synchronized(authLock) {
            if (likes.state.value.session != session) return
            synchronized(lists) {
                lists.remove("tracks:$id")
                listsGeneration++
            }
        }
    }

    suspend fun sceneTracks(
        ids: List<String>,
        session: Long,
    ): List<JSONObject> {
        val cookie = neteaseCookies(credentialsForSession(session).getString("cookie"))
        return ids
            .map(::neteaseId)
            .chunked(90)
            .flatMap { batch ->
                requireSession(session)
                val rows = readTrackRows(batch, cookie)
                batch.map { id ->
                    val track = rows.track(id)
                    track.put("available", rows.access(id) != null && track.optBoolean("available"))
                }
            }.also { requireSession(session) }
    }

    suspend fun trackAccess(
        id: String,
        expectedSession: Long,
    ): TrackAccess? =
        withContext(Dispatchers.IO) {
            val songId = neteaseId(id)
            val cookie = neteaseCookies(credentialsForSession(expectedSession).getString("cookie"))
            readTrackRows(listOf(songId), cookie).access(songId).also { requireSession(expectedSession) }
        }

    /** Resolve a fresh source for the pinned session without changing playback diagnostics. */
    suspend fun prepareAgentStream(
        id: String,
        duration: Long,
        session: Long,
        checkAccount: () -> Unit,
    ) {
        val coroutine = currentCoroutineContext()

        fun checkCurrent() {
            coroutine.ensureActive()
            checkAccount()
            requireSession(session)
        }
        runInterruptible(Dispatchers.IO) {
            checkCurrent()
            val cookie = streamCookie(credentialsForSession(session), session, ::checkCurrent)
            val requestedAt = elapsedRealtime()
            val audio =
                requestAuthorizedAudio(id, duration, cookie) { _, _, request ->
                    checkCurrent()
                    request()
                }
            checkCurrent()
            synchronized(authLock) {
                requireSession(session)
                rememberStream(id, duration, audio, requestedAt)
            }
        }
    }

    /** A few short-lived, account-bound URLs avoid re-resolving every range/seek. Never persisted. */
    fun stream(
        id: String,
        duration: Long,
    ): NeteaseAudio {
        neteaseId(id)
        val (auth, session) =
            synchronized(authLock) {
                streams[id]?.takeIf { it.duration == duration && it.until > elapsedRealtime() }?.let {
                    failures.remove(id)
                    return it.audio
                }
                credentials() to likes.state.value.session
            }
        val cookie = streamCookie(auth, session)
        val requestedAt = elapsedRealtime()
        val attempts = ArrayList<String>(8)

        fun measured(
            route: String,
            data: JSONObject,
            request: () -> JSONObject,
        ): JSONObject {
            try {
                return request().also { if (attempts.size < 8) attempts += audioAttempt(route, data.optString("level", "exhigh"), it) }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                val code =
                    when (failure) {
                        is NeteaseLoginExpired -> "login-expired"
                        is NeteaseRequestRejected -> "api-${failure.code}"
                        is java.io.IOException -> "network"
                        else -> "invalid-response"
                    }
                if (attempts.size < 8) attempts += "$route/${data.optString("level", "exhigh")}: $code"
                throw failure
            }
        }
        val audio =
            try {
                requestAuthorizedAudio(id, duration, cookie, ::measured)
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                synchronized(authLock) {
                    requireSession(session)
                    failures[id] =
                        StreamFailure(
                            session,
                            "song=$id csrf=${if (cookie.split(';').any { it.trim().startsWith("__csrf=") }) "present" else "missing"}\n" +
                                attempts.joinToString("\n"),
                        )
                    while (failures.size > 3) failures.remove(failures.keys.first())
                }
                throw failure
            }
        synchronized(authLock) {
            requireSession(session)
            failures.remove(id)
            rememberStream(id, duration, audio, requestedAt)
        }
        reportAudio(audio)
        return audio
    }

    private fun streamCookie(
        auth: JSONObject,
        session: Long,
        checkCurrent: () -> Unit = {},
    ): String {
        val original = neteaseCookies(auth.getString("cookie"))
        if (original.split(';').any { it.trim().startsWith("__csrf=") }) return original
        return synchronized(warmLock) {
            checkCurrent()
            val current = neteaseCookies(credentialsForSession(session).getString("cookie"))
            if (current.split(';').any { it.trim().startsWith("__csrf=") } || warmedSession == session) {
                return@synchronized current
            }
            val fresh = runCatching { web.preheat(current) }.getOrDefault(current)
            checkCurrent()
            synchronized(authLock) {
                requireSession(session)
                warmedSession = session
                if (fresh != current) secret.save(credentials().put("cookie", fresh).toString())
            }
            fresh
        }
    }

    private fun requestAuthorizedAudio(
        id: String,
        duration: Long,
        cookie: String,
        probe: (String, JSONObject, () -> JSONObject) -> JSONObject,
    ): NeteaseAudio =
        authorizedNeteaseAudio(
            id,
            duration,
            { data -> probe(if (desktopClient) "desktop" else "android", data) { web.blockingAudio(data, cookie, desktop = desktopClient) } },
            { path, data -> probe(if (path.endsWith("/v1")) "web" else "web-legacy", data) { web.blockingPost(path, data, cookie) } },
            desktop = if (desktopClient) null else { data -> probe("desktop", data) { web.blockingAudio(data, cookie, desktop = true) } },
        )

    // Caller holds authLock and has checked the session.
    private fun rememberStream(
        id: String,
        duration: Long,
        audio: NeteaseAudio,
        requestedAt: Long,
    ) {
        val lifetime = (audio.validForSeconds.coerceAtMost(600) - 30).coerceAtLeast(0) * 1000
        if (requestedAt + lifetime > elapsedRealtime()) {
            streams[id] = StreamSource(audio, duration, requestedAt + lifetime)
            while (streams.size > 3) streams.remove(streams.keys.first())
        }
    }

    companion object {
        fun playlistPageCount(rows: JSONArray): Int = (0 until rows.length()).count { rows.getJSONObject(it).optInt("specialType") != 5 }

        private fun profile(root: JSONObject): Pair<String, String> {
            val row = root.optJSONObject("profile") ?: error("请先在官方页面完成登录")
            return neteaseId(row.optString("userId")) to row.optString("nickname", "网易云音乐").take(100)
        }

        private fun picture(raw: String) = runCatching { cloudMediaUrl(raw, true) }.getOrNull()

        private fun privileges(root: JSONObject): Map<String, JSONObject> {
            val rows = root.optJSONArray("privileges") ?: JSONArray()
            return (0 until rows.length()).map { rows.getJSONObject(it) }.associateBy { it.optString("id") }
        }

        fun track(
            row: JSONObject,
            privilege: JSONObject? = null,
        ): JSONObject {
            val id = neteaseId(row.optString("id"))
            val album = row.optJSONObject("al") ?: row.optJSONObject("album")
            val artists = row.optJSONArray("ar") ?: row.optJSONArray("artists") ?: JSONArray()
            val artist = (0 until artists.length()).map { artists.getJSONObject(it).optString("name") }.filter { it.isNotBlank() }.joinToString(" / ")
            return JSONObject()
                .put("id", id)
                .put("originalId", id)
                .put("title", row.optString("name").take(200))
                .put("artist", artist.take(200))
                .put("album", album?.optString("name").orEmpty().take(200))
                .put("cover", picture(album?.optString("picUrl").orEmpty()))
                .put("primaryArtistId", artists.optJSONObject(0)?.optString("id"))
                .put("primaryArtistName", artists.optJSONObject(0)?.optString("name")?.take(200))
                .put("albumId", album?.optString("id"))
                .put(
                    "releaseYear",
                    album?.optLong("publishTime")?.takeIf { it > 0 }?.let {
                        java.time.Instant
                            .ofEpochMilli(it)
                            .atZone(java.time.ZoneOffset.UTC)
                            .year
                            .takeIf { year -> year in 1000..9999 }
                    },
                ).put("duration", trackDuration(row))
                .put("available", (privilege?.optInt("st", 0) ?: 0) >= 0)
        }

        private fun trackDuration(row: JSONObject) = row.optLong("dt", row.optLong("duration")).coerceIn(0, 86_400_000)

        // Album detail already returns metadata for every track, including tracks on later pages.
        private fun albumTotalDuration(rows: JSONArray): Long? {
            var total = 0L
            for (index in 0 until rows.length()) {
                val duration = trackDuration(rows.getJSONObject(index))
                if (duration == 0L) return null
                total += duration
            }
            return total
        }

        private fun hasTrial(row: JSONObject) = !row.isNull("freeTrialInfo") && row.opt("freeTrialInfo")?.toString() != "null"

        fun streamUrl(
            root: JSONObject,
            id: String,
            duration: Long,
        ): String {
            when (val code = root.optInt("code")) {
                200 -> Unit
                301, 302, 401 -> throw NeteaseLoginExpired()
                else -> throw NeteaseRequestRejected(code)
            }
            val row = audioRow(root) ?: throw NeteaseAudioUnavailable(serverCode = root.optInt("code"))
            require(row.optString("id") == neteaseId(id)) { "网易云返回了不同歌曲，请重试" }
            if (hasTrial(row) || (row.optLong("time") > 0 && duration > 0 && row.optLong("time") + 5000 < duration)) throw NeteaseAudioUnavailable(trial = true)
            val url = row.optString("url")
            val code = row.optInt("code", root.optInt("code"))
            if (code != 200 || url.isBlank() || url == "null") throw NeteaseAudioUnavailable(serverCode = code)
            return cloudMediaUrl(url)
        }
    }
}
