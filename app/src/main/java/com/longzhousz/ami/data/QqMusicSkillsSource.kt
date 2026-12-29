package com.longzhousz.ami.data

import com.longzhousz.ami.core.harness.HarnessCaller
import com.longzhousz.ami.core.harness.HarnessContext
import com.longzhousz.ami.core.harness.HarnessFailure
import com.longzhousz.ami.core.harness.HarnessObject
import com.longzhousz.ami.core.harness.HarnessOperation
import com.longzhousz.ami.core.harness.HarnessProvider
import com.longzhousz.ami.core.harness.HarnessResult
import com.longzhousz.ami.core.harness.MusicCandidate
import com.longzhousz.ami.core.harness.MusicOperations
import com.longzhousz.ami.core.harness.MusicSearch
import com.longzhousz.ami.core.harness.MusicSearchPage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException

internal const val QQ_MUSIC_SKILLS_SOURCE = com.longzhousz.ami.MusicSource.QQ_MUSIC
internal const val QQ_MUSIC_KEY_REJECTED = "qq_music_key_rejected"
internal const val QQ_MUSIC_RATE_LIMITED = "qq_music_rate_limited"
internal const val QQ_MUSIC_SEARCH_FAILED = "qq_music_search_failed"

internal data class QqMusicSongPage(
    val url: String,
)

/** The QQ Music key and reference lifetime are independent of the NetEase account. */
internal class QqMusicSkillsSource(
    private val isKeyStored: () -> Boolean,
    private val readKey: () -> String?,
    private val writeKey: (String) -> Unit,
    private val client: QqMusicSkillsClient = QqMusicSkillsClient(),
) {
    constructor(store: SecretStore) : this(store::configured, store::read, store::save)

    private class Access(
        val generation: Long,
        val enabled: Boolean,
    ) {
        val idPrefix = "$generation:"
    }

    private val credentialChanges = Mutex()
    private val _configured = MutableStateFlow(false)
    val configured = _configured.asStateFlow()

    @Volatile private var access: Access? = null

    val provider =
        HarnessProvider(
            QQ_MUSIC_SKILLS_SOURCE,
            "QQ 音乐",
            listOf(HarnessOperation(MusicOperations.Search, available = ::canSearch, handler = ::search)),
            canReference = { context, tracks ->
                val current = access
                context.caller == HarnessCaller.Assistant && current?.enabled == true &&
                    tracks.all { it.id.startsWith(current.idPrefix) }
            },
        )

    suspend fun load() {
        withContext(Dispatchers.IO) {
            credentialChanges.withLock {
                if (access == null) {
                    val stored = storage(false, isKeyStored)
                    updateAccess(stored)
                    _configured.value = stored
                }
            }
        }
    }

    suspend fun saveKey(raw: String): Boolean {
        val key = raw.trim()
        if (key.isNotEmpty() && !key.isQqMusicKey()) return false
        return withContext(Dispatchers.IO) {
            credentialChanges.withLock {
                storage(false) {
                    writeKey(key)
                    updateAccess(key.isNotEmpty())
                    _configured.value = key.isNotEmpty()
                    true
                }
            }
        }
    }

    private fun canSearch(context: HarnessContext): Boolean = context.caller == HarnessCaller.Assistant && access?.enabled == true

    private suspend fun search(
        context: HarnessContext,
        request: MusicSearch,
    ): HarnessResult<MusicSearchPage> {
        val query = request.query.trim()
        if (query.length !in 1..100) return HarnessResult.Failed(HarnessFailure.INVALID_ARGUMENTS)
        val authorized = access?.takeIf(Access::enabled) ?: return HarnessResult.Failed(HarnessFailure.UNAVAILABLE)
        val key =
            withContext(Dispatchers.IO) {
                credentialChanges.withLock {
                    if (access === authorized) storage(null, readKey)?.takeIf(String::isQqMusicKey) else null
                }
            }
        searchFailure(context, authorized)?.let { return HarnessResult.Failed(it) }
        if (key == null) return rejectKey(authorized)

        return try {
            val response =
                client.search(key, query, request.offset) {
                    searchFailure(context, authorized)?.let { throw QqMusicSkillsFailure(it) }
                }
            searchFailure(context, authorized)?.let { return HarnessResult.Failed(it) }
            HarnessResult.Complete(response.candidates(context, authorized, request))
        } catch (error: QqMusicSkillsFailure) {
            searchFailure(context, authorized)?.let { return HarnessResult.Failed(it) }
            if (error.code == QQ_MUSIC_KEY_REJECTED) rejectKey(authorized) else HarnessResult.Failed(error.code)
        } catch (_: IOException) {
            HarnessResult.Failed(searchFailure(context, authorized) ?: QQ_MUSIC_SEARCH_FAILED)
        } catch (_: JSONException) {
            HarnessResult.Failed(searchFailure(context, authorized) ?: QQ_MUSIC_SEARCH_FAILED)
        }
    }

    private fun searchFailure(
        context: HarnessContext,
        authorized: Access,
    ): String? =
        when {
            !context.isCurrent() -> HarnessFailure.STALE_CONTEXT
            context.caller != HarnessCaller.Assistant || !context.allows(QQ_MUSIC_SKILLS_SOURCE, MusicOperations.Search.name) -> HarnessFailure.FORBIDDEN
            access !== authorized -> HarnessFailure.STALE_REFERENCE
            else -> null
        }

    private suspend fun rejectKey(authorized: Access): HarnessResult.Failed =
        credentialChanges.withLock {
            if (access !== authorized) return@withLock HarnessResult.Failed(HarnessFailure.STALE_REFERENCE)
            updateAccess(enabled = false)
            HarnessResult.Failed(QQ_MUSIC_KEY_REJECTED)
        }

    private fun updateAccess(enabled: Boolean) {
        access = Access((access?.generation ?: 0L) + 1L, enabled)
    }

    private fun JSONObject.candidates(
        context: HarnessContext,
        authorized: Access,
        request: MusicSearch,
    ): MusicSearchPage {
        val songs = optJSONArray("songs") ?: throw QqMusicSkillsFailure(QQ_MUSIC_SEARCH_FAILED)
        val tracks =
            (0 until songs.length())
                .asSequence()
                .mapNotNull { songs.optJSONObject(it)?.toCandidate(context, authorized) }
                .distinctBy { it.target.id }
                .take(request.limit.coerceAtMost(10))
                .toList()
        if (songs.length() > 0 && tracks.isEmpty()) throw QqMusicSkillsFailure(QQ_MUSIC_SEARCH_FAILED)
        val more = opt("hasMore") == true
        return MusicSearchPage(tracks, if (more) request.offset + 1 else request.offset, more)
    }

    private fun JSONObject.toCandidate(
        context: HarnessContext,
        authorized: Access,
    ): MusicCandidate? {
        val songMid = (opt("songMid") as? String)?.takeIf(qqMusicSongMid::matches) ?: return null
        val title = (opt("songName") as? String)?.take(160)?.trim()?.takeIf(String::isNotEmpty) ?: return null
        val artist = (opt("singerName") as? String)?.take(160)?.trim().orEmpty()
        return MusicCandidate(
            HarnessObject(QQ_MUSIC_SKILLS_SOURCE, MusicOperations.TRACK_TYPE, authorized.idPrefix + songMid, context.account),
            title,
            artist,
            album = "",
            available = true,
            native = QqMusicSongPage(officialSongPage(songMid, opt("songH5Url") as? String)),
        )
    }

    @Suppress("TooGenericExceptionCaught") // Keystore and file failures cross a fixed-result boundary.
    private fun <T> storage(
        onFailure: T,
        action: () -> T,
    ): T =
        try {
            action()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            onFailure
        }
}

private val qqMusicSongMid = Regex("[A-Za-z0-9]{1,32}")

private fun String.isQqMusicKey() = length in 5..256 && startsWith("qmk-") && all { it in '!'..'~' }

private fun officialSongPage(
    songMid: String,
    supplied: String?,
): String {
    val fallback = "https://i2.y.qq.com/a/song/$songMid"
    val page = supplied?.substringBefore('?')?.substringBefore('#') ?: return fallback
    return when (page) {
        "https://y.qq.com/n/ryqq/songDetail/$songMid", "https://y.qq.com/n/ryqq_v2/songDetail/$songMid" -> page
        else -> fallback
    }
}
