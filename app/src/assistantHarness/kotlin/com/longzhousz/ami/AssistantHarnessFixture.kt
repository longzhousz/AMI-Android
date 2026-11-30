package com.longzhousz.ami

import android.content.Context
import android.content.ContextWrapper
import android.database.DatabaseErrorHandler
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import com.longzhousz.ami.core.Song
import com.longzhousz.ami.data.CloudMusic
import com.longzhousz.ami.data.LibraryRepository
import com.longzhousz.ami.data.NeteaseAudio
import com.longzhousz.ami.data.NeteaseTransport
import com.longzhousz.ami.data.OnlineAudioCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URI
import java.util.concurrent.atomic.AtomicInteger
import kotlin.io.path.createTempDirectory

/** The ordinary account, search and audio-cache paths, with no sockets or real credentials. */
internal class AssistantHarnessFixture(
    private val app: AmiApplication,
    testContext: Context,
) : AutoCloseable {
    private val root = createTempDirectory(app.cacheDir.toPath(), "assistant-harness-").toFile()
    val context: Context =
        object : ContextWrapper(app) {
            override fun getNoBackupFilesDir() = File(root, "no-backup").apply { mkdirs() }

            override fun getCacheDir() = File(root, "cache").apply { mkdirs() }

            override fun getFilesDir() = File(root, "files").apply { mkdirs() }

            override fun getDatabasePath(name: String) = File(name).takeIf { it.isAbsolute } ?: File(File(root, "databases").apply { mkdirs() }, name)

            override fun openOrCreateDatabase(
                name: String,
                mode: Int,
                factory: SQLiteDatabase.CursorFactory?,
                errorHandler: DatabaseErrorHandler?,
            ) = app.openOrCreateDatabase(getDatabasePath(name).path, mode, factory, errorHandler)

            override fun getSharedPreferences(
                name: String,
                mode: Int,
            ) = app.getSharedPreferences("${root.name}-$name", mode)
        }
    private val audio = testContext.assets.open("qa-96k-24bit.flac").use { it.readBytes() }
    private val localFile = File(root, "local.flac").apply { writeBytes(audio) }
    val localSong =
        Song(
            id = "assistant-harness-local",
            uri = Uri.fromFile(localFile).toString(),
            folder = "assistant-harness",
            title = "曲库夹具",
            duration = 6_000,
            lyrics = "[00:00.200]第一句\n[00:01.000]第二句",
        )
    private val cache =
        OnlineAudioCache(context, reserve = 0, open = { address ->
            FixtureConnection(address) { _, _ -> 200 to audio }
        })

    @Volatile private var account = 801

    @Volatile var deniedTrack: String? = null
    val detailRequests = AtomicInteger()
    private val web =
        NeteaseTransport(webForm = { it }, open = { address ->
            FixtureConnection(address, ::respond)
        })
    val cloud = CloudMusic(context, direct = true, web = web, cache = cache)
    val repository = LibraryRepository(context) { cloud }

    suspend fun signIn(uid: Int = 801) {
        account = uid
        cloud.login("MUSIC_U=ami-harness-synthetic; __csrf=ami-harness")
    }

    suspend fun seedAudio() =
        withContext(Dispatchers.IO) {
            val owner = checkNotNull(cache.scope())
            val now = System.currentTimeMillis()
            for (track in tracks.filter(Track::available)) {
                if (cache.get(owner, track.id, now) != null) continue
                cache.record(owner, track.id, 6_000, now + 1)
                cache.download(
                    owner,
                    OnlineAudioCache.Candidate(track.id, 6_000),
                    NeteaseAudio("https://m7.music.126.net/ami-harness.flac", "standard", "flac", 800_000, audio.size.toLong()),
                    now + 1,
                ) { true }
                check(cache.get(owner, track.id, now + 1) != null)
            }
        }

    private fun respond(
        path: String,
        request: String,
    ): Pair<Int, ByteArray> {
        val body =
            when (path) {
                "/weapi/w/nuser/account/get" -> JSONObject().put("profile", JSONObject().put("userId", account).put("nickname", "合成账号"))
                "/weapi/cloudsearch/pc" -> search(JSONObject(request).getString("s"))
                "/weapi/v3/song/detail" -> detail(JSONObject(request))
                "/weapi/song/like/get" -> JSONObject().put("ids", JSONArray())
                "/weapi/user/playlist" -> JSONObject().put("playlist", JSONArray())
                "/weapi/album/sublist" -> JSONObject().put("data", JSONArray())
                "/weapi/song/lyric/v1" -> JSONObject().put("lrc", JSONObject().put("lyric", "[00:01.000]合成歌词"))
                else -> return 404 to byteArrayOf()
            }
        return 200 to body.put("code", 200).toString().toByteArray()
    }

    private fun search(query: String): JSONObject {
        val matches = tracks.takeIf { "晴天" in query && EMPTY_ARTIST !in query }.orEmpty()
        return JSONObject().put("result", JSONObject().put("songCount", matches.size).put("songs", JSONArray(matches.map(Track::wire))))
    }

    private fun detail(request: JSONObject): JSONObject {
        detailRequests.incrementAndGet()
        val id = JSONArray(request.getString("c")).getJSONObject(0).getString("id")
        val track = tracks.single { it.id == id }
        val allowed = track.available && id != deniedTrack
        return JSONObject()
            .put("songs", JSONArray().put(track.wire()))
            .put(
                "privileges",
                JSONArray().put(JSONObject().put("id", id).put("st", if (allowed) 0 else -200).put("pl", if (allowed) 320000 else 0)),
            )
    }

    override fun close() {
        repository.scope.cancel()
        repository.db.close()
        cache.close()
        app.deleteSharedPreferences("${root.name}-ami")
        root.deleteRecursively()
    }

    internal data class Track(
        val id: String,
        val artist: String,
        val album: String,
        val available: Boolean = true,
        val title: String = "晴天",
    ) {
        fun wire(): JSONObject =
            JSONObject()
                .put("id", id)
                .put("name", title)
                .put("dt", 6_000)
                .put("ar", JSONArray().put(JSONObject().put("name", artist)))
                .put("al", JSONObject().put("name", album))
                .put("privilege", JSONObject().put("st", if (available) 0 else -200))
    }

    private class FixtureConnection(
        address: String,
        respond: (String, String) -> Pair<Int, ByteArray>,
    ) : HttpURLConnection(URI(address).toURL()) {
        private val request = ByteArrayOutputStream()
        private val response by lazy { respond(url.path, request.toString(Charsets.UTF_8.name())) }

        override fun connect() = Unit

        override fun disconnect() = Unit

        override fun usingProxy() = false

        override fun getOutputStream() = request

        override fun getResponseCode() = response.first

        override fun getContentLengthLong() = response.second.size.toLong()

        override fun getInputStream() = response.second.inputStream()
    }

    companion object {
        const val EMPTY_ARTIST = "极夜合成乐队"
        val tracks =
            listOf(
                Track("950001", "岸边乐团", "海边现场"),
                Track("950002", "纸鸢乐团", "屋顶现场"),
                Track("950003", "松林乐团", "雨后现场", available = false),
            )
    }
}
