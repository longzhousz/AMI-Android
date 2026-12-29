package com.longzhousz.ami.desktop

import com.longzhousz.ami.MusicLookup
import com.longzhousz.ami.core.CloudPlaylist
import com.longzhousz.ami.core.Song
import com.longzhousz.ami.core.SongLyrics
import com.longzhousz.ami.core.cloudPicture
import com.longzhousz.ami.core.cloudTrack
import com.longzhousz.ami.core.isCloudSong
import com.longzhousz.ami.core.neteaseId
import com.longzhousz.ami.data.AccountSecret
import com.longzhousz.ami.data.NeteaseAccount
import com.longzhousz.ami.data.NeteaseTransport
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.nio.file.Path

internal data class CloudPage(
    val songs: List<Song>,
    val nextOffset: Int,
    val more: Boolean,
)

/** Desktop owns its sign-in and temporary media. No phone credentials or paired-PC server are used. */
internal class CloudMusic(
    directory: Path,
    secret: AccountSecret = WindowsSecret(directory.resolve("netease.dpapi")),
    transport: NeteaseTransport = NeteaseTransport(),
    private val cache: CloudAudioCache = CloudAudioCache(directory.resolve("cloud-cache")),
) : AutoCloseable {
    private val account = NeteaseAccount(secret, transport, desktopClient = true)
    val likes = account.likes.state.asStateFlow()
    private val session get() = likes.value.session

    suspend fun status(): String? {
        if (!withContext(Dispatchers.IO) { account.configured() }) return null
        val expected = session
        val name = account.request("status", JSONObject(), expected).getString("nickname")
        loadFavorites(expected)
        return name
    }

    suspend fun loginWeb(browser: LoginBrowser): String? {
        val expected = session
        return browser.open { cookies ->
            checkSession(expected)
            account.login(cookies, expected)
        }
    }

    suspend fun prepareLibrary() {
        val expected = session
        withContext(Dispatchers.IO) { cache.clear() }
        loadFavorites(expected)
    }

    suspend fun logout() {
        withContext(Dispatchers.IO) {
            account.logout()
            cache.clear()
        }
    }

    private fun checkSession(expected: Long) {
        if (session != expected) throw CancellationException("网易云账号已变化")
    }

    private suspend fun loadFavorites(expected: Long) {
        checkSession(expected)
        // A temporary failure reading hearts does not invalidate a verified login.
        runCatching { account.likes.refresh() }.onFailure { if (it is CancellationException) throw it }
        checkSession(expected)
    }

    suspend fun refreshFavorites() = account.likes.refresh(force = true)

    val favoriteIds: Set<String> get() = account.likes.state.value.ids

    fun isFavorite(song: Song): Boolean = song.isCloudSong() && song.neteaseId?.let { it in account.likes.state.value.ids } == true

    suspend fun setFavorite(
        song: Song,
        liked: Boolean,
    ) {
        val expected = session
        val id = song.cloudId()
        if (!account.likes.state.value.ready) refreshFavorites()
        account.likes.set(id, liked, expected)
    }

    suspend fun playlists(): List<CloudPlaylist> = catalog("playlists")

    suspend fun albums(): List<CloudPlaylist> = catalog("albums")

    private suspend fun catalog(kind: String): List<CloudPlaylist> {
        val expected = session
        val rows = account.request(kind, JSONObject().put("fullCatalog", true), expected).getJSONArray(kind)
        checkSession(expected)
        return List(rows.length()) { index -> collection(rows.getJSONObject(index)) }
    }

    private fun collection(row: JSONObject) =
        CloudPlaylist(
            neteaseId(row.getString("id")),
            row.getString("title"),
            cloudPicture(row),
            row.getInt("count"),
            row.getString("kind"),
            row.optString("artist"),
        )

    /** Preserve unavailable versions in search results so an ordinal never shifts to another recording. */
    suspend fun lookup(
        request: MusicLookup,
        expected: Long,
    ): MusicMatches {
        val result = account.search(request.query, 0, expected, request.album)
        checkSession(expected)
        return result.matches(request.album)
    }

    suspend fun albumMatches(
        album: CloudPlaylist,
        expected: Long,
    ): MusicMatches {
        val result = account.request("albumTracks", JSONObject().put("id", neteaseId(album.id)).put("offset", 0), expected)
        checkSession(expected)
        return result.matches(albums = false)
    }

    private fun JSONObject.matches(albums: Boolean): MusicMatches {
        val rows = getJSONArray(if (albums) "albums" else "tracks")
        val matches =
            List(rows.length()) { index ->
                val row = rows.getJSONObject(index)
                if (albums) {
                    MusicHit.OnlineAlbum(collection(row))
                } else {
                    val track = cloudTrack(row)
                    MusicHit.Track(track.song(), track.available)
                }
            }
        return MusicMatches(matches, optBoolean("more"))
    }

    suspend fun tracks(
        playlist: CloudPlaylist,
        offset: Int = 0,
    ): CloudPage =
        page(
            if (playlist.kind == "album") "albumTracks" else "tracks",
            JSONObject().put("id", neteaseId(playlist.id)),
            offset,
        )

    suspend fun search(
        query: String,
        offset: Int = 0,
    ): CloudPage = page("search", JSONObject().put("query", query), offset)

    private suspend fun page(
        path: String,
        data: JSONObject,
        offset: Int,
    ): CloudPage {
        val expected = session
        val result = account.request(path, data.put("offset", offset), expected)
        checkSession(expected)
        val rows = result.getJSONArray("tracks")
        val songs =
            (0 until rows.length()).mapNotNull { index ->
                cloudTrack(rows.getJSONObject(index)).takeIf { it.available }?.song()
            }
        val next = result.getInt("nextOffset")
        return CloudPage(songs, next, next > offset && next <= 20_000 && result.optBoolean("more"))
    }

    suspend fun lyrics(song: Song): SongLyrics {
        val expected = session
        val result = account.request("lyrics", JSONObject().put("id", song.cloudId()), expected)
        checkSession(expected)
        return SongLyrics(
            original = result.optString("original"),
            translated = result.optString("translated"),
            revision = song.lyricsVersion,
            wordTimed = result.optString("wordTimed"),
        )
    }

    suspend fun audioFile(song: Song): File = cache.resolve(account, song.cloudId(), session)

    override fun close() = cache.close()

    private fun Song.cloudId(): String {
        require(isCloudSong() && id == "netease:$neteaseId" && uri == "ami-cloud://song/$neteaseId")
        return neteaseId(requireNotNull(neteaseId))
    }
}
